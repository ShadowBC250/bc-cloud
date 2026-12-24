package com.drdisagree.teledrive.core.media

import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramException
import com.drdisagree.teledrive.core.telegram.TelegramFileInfo
import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Telegram delivered nothing of the range for the whole time its reader held the turn. */
class StreamStalledException(message: String) : IOException(message)

/**
 * Decides which file read straight from Telegram is downloading. TDLib gives everything to the file
 * asked for last and nothing to the others, so a reader waiting on an older request would wait for
 * nothing. Here only one file downloads at a time. Readers take turns of [holdMs] in order of arrival,
 * and one that has just started (a list, a cover, the head of a file) goes ahead of the long reads.
 *
 * Waiting for the turn never counts as a stall; only time spent holding it does.
 */
class StreamTurn(
    private val client: TelegramClient,
    private val holdMs: Long = 8_000,
    private val yieldMs: Long = 10_000,
    private val stallMs: Long = 30_000,
    private val pollMs: Long = 200,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private val turn = Mutex()
    private class Reader(val fileId: Int, val urgent: Boolean)

    /** Readers without their data yet, in order of arrival. */
    private val line = ConcurrentLinkedQueue<Reader>()

    @Volatile private var holder: Int? = null
    @Volatile private var heldSince = 0L
    @Volatile private var holderUrgent = false

    /**
     * Returns once [count] bytes from [position] can be read from TDLib's copy of the file. An
     * [urgent] reader interrupts the ones that are not.
     */
    suspend fun await(fileId: Int, position: Long, count: Long, urgent: Boolean = false) {
        if (covers(client.getFileInfo(fileId), position, count)) return
        val me = Reader(fileId, urgent)
        line.add(me)
        try {
            var held = 0L
            while (true) {
                val served = turn.withLock {
                    if (covers(client.getFileInfo(fileId), position, count)) return
                    val mine = mayGo(me)
                    if (mine) {
                        val start = clock()
                        if (serve(me, position, count, stallMs - held)) return
                        held += clock() - start
                    }
                    mine
                }
                if (held >= stallMs) {
                    throw StreamStalledException("No data from Telegram for $held ms")
                }
                if (!served) delay(pollMs.milliseconds)
            }
        } finally {
            line.remove(me)
        }
    }

    /**
     * Waits for the range and reads it. The cache trim can delete the partial file of a download while
     * TDLib still reports its bytes as present, and every read of them then fails. The partial copy is
     * dropped, once, so that the range is downloaded again. [forget] drops it.
     */
    suspend fun read(
        fileId: Int,
        position: Long,
        count: Long,
        urgent: Boolean = false,
        forget: suspend () -> Unit
    ): ByteArray {
        await(fileId, position, count, urgent)
        try {
            return client.readFilePart(fileId, position, count)
        } catch (failure: TelegramException) {
            val info = client.getFileInfo(fileId)
            // A finished file may be the user's own; and a range no longer reported only needs the wait.
            if (info.isDownloadingCompleted) throw failure
            if (covers(info, position, count)) forget()
        }
        await(fileId, position, count, urgent)
        return client.readFilePart(fileId, position, count)
    }

    private suspend fun mayGo(me: Reader): Boolean {
        val other = holder
        val inTime = other != null && clock() - heldSince < holdMs
        if (other == me.fileId && inTime && (me.urgent || !urgentWaits(me))) return true
        if (other != null && other != me.fileId && inTime && !(me.urgent && !holderUrgent) && isDownloading(other)) {
            return false
        }
        return (line.firstOrNull { it.urgent } ?: line.firstOrNull()) === me
    }

    private fun urgentWaits(me: Reader) = line.any { it !== me && it.urgent && it.fileId != me.fileId }

    /** Starts [next] early when [current] is complete and nobody else needs the turn. */
    suspend fun preload(current: Int, next: Int) {
        if (line.isNotEmpty() || !turn.tryLock()) return
        try {
            val other = holder
            if (other != null && other != current && isDownloading(other)) return
            take(next, urgent = false)
            client.requestFileRange(next, 0, 0)
        } finally {
            turn.unlock()
        }
    }

    /** The reader is done with the file: whoever waits does not have to wait for its time to end. */
    suspend fun release(fileId: Int) {
        if (holder == fileId) holder = null
        client.cancelFileDownload(fileId)
    }

    private suspend fun serve(me: Reader, position: Long, count: Long, leftMs: Long): Boolean {
        val fileId = me.fileId
        val other = holder
        var info = client.getFileInfo(fileId)
        if (other != fileId) {
            if (other != null) runCatching { client.cancelFileDownload(other) }
            take(fileId, me.urgent)
            client.requestFileRange(fileId, position, 0)
        } else {
            if (clock() - heldSince >= holdMs) take(fileId, me.urgent) else holderUrgent = me.urgent
            if (!reaches(info, position)) client.requestFileRange(fileId, position, 0)
        }
        val start = clock()
        while (true) {
            withTimeoutOrNull(pollMs.milliseconds) {
                client.fileUpdates(fileId).firstOrNull { covers(it, position, count) }
                    ?: delay(pollMs.milliseconds)
            }
            info = client.getFileInfo(fileId)
            if (covers(info, position, count)) return true
            if (!me.urgent && urgentWaits(me)) return false
            val spent = clock() - start
            if (spent >= leftMs || (spent >= yieldMs && line.size > 1)) {
                // Out of its time without data: the next one in line may take the turn at once.
                heldSince = clock() - holdMs
                return false
            }
            // Another reader of the same file may have closed it, which cancels the download.
            if (!reaches(info, position)) client.requestFileRange(fileId, position, 0)
        }
    }

    private fun take(fileId: Int, urgent: Boolean) {
        holder = fileId
        holderUrgent = urgent
        heldSince = clock()
    }

    private suspend fun isDownloading(fileId: Int): Boolean =
        runCatching { client.getFileInfo(fileId) }.getOrNull()?.isDownloadingActive == true

    /** The running download will get to [position] without being asked again. */
    private fun reaches(info: TelegramFileInfo, position: Long): Boolean =
        info.isDownloadingActive &&
            position >= info.downloadOffset &&
            position <= info.downloadOffset + info.downloadedPrefixSize

    private fun covers(info: TelegramFileInfo, position: Long, count: Long): Boolean {
        if (info.isDownloadingCompleted) return info.hasLocalCopy
        val start = info.downloadOffset
        return position >= start && position + count <= start + info.downloadedPrefixSize
    }

    companion object {
        /** A reader is [urgent] until it has read this much, waiting or not: enough for a list or a cover. */
        const val URGENT_BYTES = 8L * 1024 * 1024

        private val turns = WeakHashMap<TelegramClient, StreamTurn>()

        /** One turn for everything that streams through the same client. */
        fun of(client: TelegramClient): StreamTurn =
            synchronized(turns) { turns.getOrPut(client) { StreamTurn(client) } }
    }
}
