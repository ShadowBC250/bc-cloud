package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.transfer.FileParts
import com.drdisagree.teledrive.core.transfer.PendingSegment
import com.drdisagree.teledrive.core.transfer.fsyncFile
import com.drdisagree.teledrive.core.transfer.StreamingImporter
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.TreeMap
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** The byte ranges written so far, merged, so out-of-order writes are not mistaken for gaps. */
internal class Coverage {
    private val map = TreeMap<Long, Long>()

    @Synchronized
    fun add(start: Long, end: Long) {
        if (end <= start) return
        var s = start
        var e = end
        val lower = map.floorEntry(s)
        if (lower != null && lower.value >= s) {
            s = lower.key
            e = maxOf(e, lower.value)
        }
        while (true) {
            val next = map.ceilingEntry(s) ?: break
            if (next.key > e) break
            e = maxOf(e, next.value)
            map.remove(next.key)
        }
        map[s] = e
    }

    @Synchronized
    fun covers(start: Long, end: Long): Boolean {
        val entry = map.floorEntry(start) ?: return false
        return entry.value >= end
    }

    @Synchronized
    fun clear() = map.clear()
}

/**
 * Holds a file being copied in as 512 MiB segments and hands each one to the uploader as soon as
 * it is complete, then deletes it. The queue has no buffer, so a writer that outruns the upload
 * waits, and the disk holds about two segments at most.
 */
internal class SegmentedWriter(
    private val dir: File,
    first: File,
    private val session: StreamingImporter.Session,
    private val coverage: Coverage,
    initialSize: Long,
    scope: CoroutineScope,
    private val open: (File) -> RandomAccessFile,
    /** The modified time and the file this copy replaces, read when the copy becomes durable. */
    private val identity: () -> Pair<Long, String?> = { System.currentTimeMillis() to null }
) {
    private companion object {
        const val SYNC_EVERY = 32L * 1024 * 1024
    }

    private val segSize = FileParts.PART_SIZE
    private val files = HashMap<Int, File>().apply { put(0, first) }
    private val rafs = HashMap<Int, RandomAccessFile>()
    private val submitLock = Any()
    private val queue = Channel<Triple<Int, File, Long>>(Channel.RENDEZVOUS)

    @Volatile
    var size = initialSize
        private set

    @Volatile
    private var submitted = 0

    @Volatile
    private var failure: Throwable? = null

    /** The copy closed and its remaining bytes and journal are on the disk. */
    @Volatile
    private var persisted = false

    /** The full size the copy announced before writing (Explorer and CopyFile do), or 0. */
    @Volatile
    private var announced = 0L

    private var unsynced = 0L

    private val worker = scope.launch {
        try {
            for ((index, file, plain) in queue) session.upload(index, file, plain)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure = e
            queue.close(e)
        }
    }

    fun write(offset: Long, bytes: ByteArray) {
        failFast()
        if (persisted) {
            persisted = false
            session.markIncomplete()
        }
        var pos = 0
        var at = offset
        while (pos < bytes.size) {
            val index = (at / segSize).toInt()
            val inside = at - index * segSize
            val count = minOf((bytes.size - pos).toLong(), segSize - inside).toInt()
            synchronized(this) {
                if (index < submitted) throw IOException("Segment ${index + 1} was already sent")
                val raf = rafs.getOrPut(index) { open(fileOf(index)) }
                raf.seek(inside)
                raf.write(bytes, pos, count)
            }
            pos += count
            at += count
        }
        synchronized(this) { size = maxOf(size, offset + bytes.size) }
        session.reportSize(size, announced)
        coverage.add(offset, offset + bytes.size)
        submitReady()
        syncIfDue(bytes.size)
        // The write that completes an announced size makes the copy durable before it returns:
        // Windows may delete the source right after its last write, long before a flush is done.
        val total = announced
        if (!persisted && total > 0 && size == total && coverage.covers(0, total)) {
            val (modifiedAt, replacesId) = identity()
            persist(modifiedAt, replacesId)
        }
    }

    /** Keeps what is not yet flushed small, so the final flush is quick. */
    private fun syncIfDue(written: Int) {
        synchronized(this) {
            unsynced += written
            if (unsynced < SYNC_EVERY) return
            unsynced = 0
            rafs.values.forEach { it.fd.sync() }
        }
    }

    fun read(offset: Long, count: Long): ByteArray {
        val want = minOf(count, size - offset).coerceAtLeast(0).toInt()
        val out = ByteArray(want)
        var pos = 0
        var at = offset
        while (pos < want) {
            val index = (at / segSize).toInt()
            val inside = at - index * segSize
            val n = minOf((want - pos).toLong(), segSize - inside).toInt()
            synchronized(this) {
                if (index < submitted) throw IOException("Segment ${index + 1} was already sent")
                val file = files[index]
                if (file != null) {
                    val raf = rafs.getOrPut(index) { open(file) }
                    val available = (raf.length() - inside).coerceIn(0, n.toLong()).toInt()
                    if (available > 0) {
                        raf.seek(inside)
                        raf.readFully(out, pos, available)
                    }
                }
            }
            pos += n
            at += n
        }
        return out
    }

    fun retarget(name: String, folderId: String?) = session.retarget(name, folderId)

    /** Sets the length without allocating it: a copy may announce its full size up front. */
    fun truncate(newSize: Long) {
        synchronized(this) {
            if (newSize < submitted.toLong() * segSize) {
                throw IOException("Cannot shrink below data that was already sent")
            }
            size = newSize
            if (newSize > 0) announced = newSize
        }
        session.reportSize(size, announced)
        submitReady()
    }

    private fun fileOf(index: Int): File = files.getOrPut(index) {
        dir.mkdirs()
        File(dir, "seg-${UUID.randomUUID()}.tmp")
    }

    private fun failFast() {
        failure?.let { throw IOException("The upload to Telegram failed", it) }
    }

    private fun submitReady() {
        synchronized(submitLock) {
            while (true) {
                val item = synchronized(this) {
                    val index = submitted
                    val end = (index + 1L) * segSize
                    if (end > size || !coverage.covers(index * segSize, end)) return@synchronized null
                    rafs.remove(index)?.let {
                        it.fd.sync()
                        it.close()
                    }
                    val file = files[index] ?: return@synchronized null
                    submitted = index + 1
                    Triple(index, file, segSize)
                } ?: return
                send(item)
            }
        }
    }

    private fun send(item: Triple<Int, File, Long>) {
        try {
            runBlocking { queue.send(item) }
        } catch (e: Throwable) {
            throw IOException("The upload to Telegram failed", failure ?: e)
        }
    }

    /**
     * Called when the copy closes. Puts the last segments in their files, flushes everything that
     * is still on the disk and records it, so the upload finishes even if the app does not. Does
     * nothing (false) while bytes are missing: such a copy is not whole and its source stays.
     */
    fun persist(modifiedAt: Long, replacesId: String?): Boolean {
        if (persisted) return true
        synchronized(submitLock) {
            val total = size
            if (total <= 0 || !coverage.covers(0, total)) return false
            val last = ((total - 1) / segSize).toInt()
            val items = ArrayList<PendingSegment>()
            synchronized(this) {
                for (index in 0..last) {
                    val plain = minOf(segSize, total - index.toLong() * segSize)
                    if (index < submitted) {
                        files[index]?.takeIf { it.exists() }?.let { items += PendingSegment(index, it.absolutePath, plain) }
                        continue
                    }
                    rafs.remove(index)?.close()
                    val f = fileOf(index)
                    open(f).use { it.setLength(plain) }
                    items += PendingSegment(index, f.absolutePath, plain)
                }
            }
            for (item in items) {
                try {
                    fsyncFile(File(item.path))
                } catch (_: java.nio.file.NoSuchFileException) {
                    // Sent in the meantime: the journal drops it.
                }
            }
            session.markComplete(total, modifiedAt, replacesId, items)
            persisted = true
            return true
        }
    }

    /** Sends what is left, waits for the uploads and indexes the file. */
    fun finish(modifiedAt: Long, beforeInsert: suspend () -> Unit) {
        try {
            submitReady()
            synchronized(submitLock) {
                val total = size
                while (submitted.toLong() * segSize < total) {
                    val index = submitted
                    val plain = minOf(segSize, total - index * segSize)
                    val file = synchronized(this) {
                        rafs.remove(index)?.close()
                        val f = fileOf(index)
                        open(f).use { it.setLength(plain) }
                        submitted = index + 1
                        f
                    }
                    send(Triple(index, file, plain))
                }
            }
            queue.close()
            runBlocking { worker.join() }
            failFast()
            runBlocking { session.finish(size, modifiedAt, beforeInsert) }
            cleanup()
        } catch (e: Throwable) {
            if (persisted) {
                // The copy closed: its data stays and the next start finishes it.
                session.forget()
                synchronized(this) {
                    rafs.values.forEach { runCatching { it.close() } }
                    rafs.clear()
                }
            } else {
                abort()
            }
            throw e
        }
    }

    /** Stops the copy: the parts already on Telegram are removed in the background. */
    fun abort() {
        worker.cancel()
        queue.close()
        cleanup()
        Thread({ runBlocking { runCatching { session.abort() } } }, "vdrive-abort").apply {
            isDaemon = true
            start()
        }
    }

    private fun cleanup() {
        synchronized(this) {
            rafs.values.forEach { runCatching { it.close() } }
            rafs.clear()
            files.values.forEach { it.delete() }
            files.clear()
        }
    }
}
