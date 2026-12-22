package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTask
import com.drdisagree.teledrive.domain.model.TransferType
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * What the virtual drive moves outside the transfer queue: copies sent in parts while they are
 * still being written, and files read straight from Telegram. It only watches: nothing here
 * changes how a copy is sent, resumed or checked. The Transfers screen shows its entries next to
 * the queue's, with name, progress, speed and time left.
 */
class StreamTransferTracker(private val clock: () -> Long = System::currentTimeMillis) {

    private class Entry(
        val id: String,
        val type: TransferType,
        val fileId: String,
        val startedAt: Long
    ) {
        @Volatile var name: String = ""
        @Volatile var total: Long = 0
        @Volatile var done: Long = 0
        @Volatile var lastActivity: Long = startedAt
        val ticker = ProgressTicker()
        var speed: Long = 0
        var ticking = false
    }

    private val entries = ConcurrentHashMap<String, Entry>()

    fun uploadStarted(fileId: String, name: String, startedAt: Long, uploaded: Long, total: Long) {
        val entry = Entry(uploadId(fileId), TransferType.UPLOAD, fileId, startedAt)
        entry.name = name
        entry.done = uploaded
        entry.total = total
        entry.lastActivity = clock()
        entries[entry.id] = entry
    }

    fun uploadRenamed(fileId: String, name: String) {
        entries[uploadId(fileId)]?.name = name
    }

    /** The size the copy announced, or what has been written so far while it is unknown. */
    fun uploadTotal(fileId: String, total: Long) {
        entries[uploadId(fileId)]?.let { if (total > it.total) it.total = total }
    }

    fun uploadProgress(fileId: String, uploadedBytes: Long) {
        entries[uploadId(fileId)]?.let {
            if (uploadedBytes > it.done) it.done = uploadedBytes
            it.lastActivity = clock()
        }
    }

    fun uploadFinished(fileId: String) {
        entries.remove(uploadId(fileId))
    }

    /** A read served from Telegram reached [endOffset] of [total]. Local reads are not reported. */
    fun downloadRead(fileId: String, name: String, total: Long, endOffset: Long) {
        val now = clock()
        val entry = entries.getOrPut(downloadId(fileId)) {
            Entry(downloadId(fileId), TransferType.DOWNLOAD, fileId, now)
        }
        entry.name = name
        entry.total = total
        if (endOffset > entry.done) entry.done = endOffset
        entry.lastActivity = now
    }

    /** Current entries, with speeds measured since the last call. Idle reads are dropped. */
    @Synchronized
    fun snapshot(): List<TransferTask> {
        val now = clock()
        val result = ArrayList<TransferTask>()
        for (entry in entries.values.sortedBy { it.startedAt }) {
            if (entry.type == TransferType.DOWNLOAD &&
                (now - entry.lastActivity > READ_IDLE_MS || entry.done >= entry.total)
            ) {
                if (now - entry.lastActivity > FINISHED_READ_LINGER_MS || entry.done < entry.total) {
                    entries.remove(entry.id, entry)
                    continue
                }
            }
            if (!entry.ticking) {
                entry.ticker.start(entry.done, now)
                entry.ticking = true
            } else {
                entry.ticker.tick(entry.done, now)?.let { entry.speed = it }
            }
            // A stalled reading must not keep showing the last speed.
            val idle = now - entry.lastActivity > STALL_MS
            val total = maxOf(entry.total, entry.done)
            result += TransferTask(
                id = entry.id,
                type = entry.type,
                fileId = null,
                displayName = entry.name,
                sizeBytes = total,
                transferredBytes = entry.done,
                state = TransferState.RUNNING,
                priority = 0,
                errorMessage = null,
                speedBytesPerSecond = if (idle) 0 else entry.speed,
                createdAt = entry.startedAt,
                updatedAt = entry.lastActivity,
                completedAt = null
            )
        }
        return result
    }

    /** Fresh snapshots every second, for as long as someone collects. */
    val tasks: Flow<List<TransferTask>> = flow {
        while (true) {
            emit(snapshot())
            delay(REFRESH_MS)
        }
    }

    companion object {
        const val ID_PREFIX = "vdrive:"
        private const val REFRESH_MS = 1_000L
        private const val STALL_MS = 5_000L
        private const val READ_IDLE_MS = 8_000L
        private const val FINISHED_READ_LINGER_MS = 3_000L

        fun isStreamId(id: String) = id.startsWith(ID_PREFIX)
        private fun uploadId(fileId: String) = "${ID_PREFIX}up:$fileId"
        private fun downloadId(fileId: String) = "${ID_PREFIX}down:$fileId"
    }
}
