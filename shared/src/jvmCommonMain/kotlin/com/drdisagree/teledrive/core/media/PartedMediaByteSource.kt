package com.drdisagree.teledrive.core.media

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.telegram.TelegramClient
import java.io.IOException
import kotlinx.coroutines.runBlocking

/**
 * A seek fetches only the part holding the position, and the next part starts buffering before the
 * current one ends.
 */
class PartedMediaByteSource(
    private val telegramClient: TelegramClient,
    private val streamCrypto: StreamCrypto,
    private val parts: List<MediaPart>,
    private val encrypted: Boolean,
    private val contentKey: ByteArray?,
    private val turn: StreamTurn = StreamTurn.of(telegramClient)
) : MediaByteSource {

    private var open: OpenPart? = null
    private var preloaded: Int = -1
    private var asked = 0L
    private var frameIndex: Int = -1
    private var frame: ByteArray? = null

    private val totalSize: Long = parts.sumOf { it.plainSize }

    override suspend fun size(): Long = totalSize

    override suspend fun read(position: Long, count: Int): ByteArray {
        val part = parts.firstOrNull {
            position < it.plainOffset + it.plainSize && position >= it.plainOffset
        } ?: return ByteArray(0)
        val within = position - part.plainOffset
        val available = part.plainSize - within
        val toRead = minOf(count.toLong(), available).toInt()
        if (toRead <= 0) return ByteArray(0)
        asked += toRead

        val active = openPart(part)
        preloadNext(part, within, active.fileId)
        return if (encrypted) {
            readEncrypted(active, within, toRead)
        } else {
            readPlain(active, within, toRead)
        }
    }

    private suspend fun readPlain(active: OpenPart, within: Long, count: Int): ByteArray {
        readDownloaded(active.fileId, within, count.toLong())?.let { return it }
        await(active.fileId, within, count.toLong())
        return telegramClient.readFilePart(active.fileId, within, count.toLong())
    }

    private suspend fun readDownloaded(
        fileId: Int,
        position: Long,
        count: Long
    ): ByteArray? = runCatching {
        telegramClient.readFilePart(fileId, position, count).takeIf { it.isNotEmpty() }
    }.getOrNull()

    private suspend fun readEncrypted(active: OpenPart, within: Long, count: Int): ByteArray {
        val key = contentKey ?: throw IOException("Encryption key missing")
        val salt = active.salt ?: throw IOException("Encrypted part has no header")
        val wanted = streamCrypto.frameIndexOf(within)

        if (wanted != frameIndex) {
            val start = streamCrypto.frameStart(wanted)
            if (start >= active.storedSize) return ByteArray(0)
            val span = minOf(
                streamCrypto.frameStoredSize(StreamCrypto.CHUNK_SIZE).toLong(),
                active.storedSize - start
            )
            val sealed = readDownloaded(active.fileId, start, span) ?: run {
                await(active.fileId, start, span)
                telegramClient.readFilePart(active.fileId, start, span)
            }
            frame = streamCrypto.decryptFrame(key, salt, wanted, sealed)
            frameIndex = wanted
        }

        val plain = frame ?: return ByteArray(0)
        val insideFrame = (within % StreamCrypto.CHUNK_SIZE).toInt()
        if (insideFrame >= plain.size) return ByteArray(0)
        val take = minOf(count, plain.size - insideFrame)
        return plain.copyOfRange(insideFrame, insideFrame + take)
    }

    private suspend fun openPart(part: MediaPart): OpenPart {
        val index = parts.indexOf(part)
        open?.takeIf { it.index == index }?.let { return it }

        val remoteFileId = part.remoteFileId
        val info = telegramClient.resolveFile(remoteFileId)
        val salt = if (encrypted) {
            val headerSize = streamCrypto.headerSize().toLong()
            await(info.fileId, 0, headerSize)
            streamCrypto.saltOf(telegramClient.readFilePart(info.fileId, 0, headerSize))
        } else {
            null
        }

        open?.let { previous ->
            runCatching { turn.release(previous.fileId) }
        }
        frameIndex = -1
        frame = null
        return OpenPart(part, index, info.fileId, info.sizeBytes, salt).also { open = it }
    }

    private suspend fun preloadNext(part: MediaPart, within: Long, activeFileId: Int) {
        val nextIndex = parts.indexOf(part) + 1
        val next = parts.getOrNull(nextIndex) ?: return
        if (preloaded == nextIndex) return
        if (part.plainSize - within > PRELOAD_MARGIN) return
        // Both downloads run at the same priority, so starting the next part early starves the
        // tail of the current one until the next is nearly done, and a read waiting on that tail
        // times out. Preload only once the current part is complete.
        val active = runCatching { telegramClient.getFileInfo(activeFileId) }.getOrNull()
        if (active == null || !active.isDownloadingCompleted) return

        val remoteFileId = next.remoteFileId
        runCatching {
            val info = telegramClient.resolveFile(remoteFileId)
            turn.preload(activeFileId, info.fileId)
            preloaded = nextIndex
        }
    }

    private suspend fun await(fileId: Int, position: Long, count: Long) {
        turn.await(fileId, position, count, urgent = asked <= StreamTurn.URGENT_BYTES)
    }

    override fun close() {
        open?.let { active ->
            runCatching { runBlocking { turn.release(active.fileId) } }
        }
        open = null
        frame = null
        frameIndex = -1
        preloaded = -1
    }

    private companion object {
        const val PRELOAD_MARGIN = 8L * 1024 * 1024
    }
}
