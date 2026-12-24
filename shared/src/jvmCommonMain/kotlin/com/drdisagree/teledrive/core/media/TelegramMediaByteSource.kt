package com.drdisagree.teledrive.core.media

import com.drdisagree.teledrive.core.telegram.TelegramClient
import kotlinx.coroutines.runBlocking

class TelegramMediaByteSource(
    private val telegramClient: TelegramClient,
    private val remoteFileId: String,
    private val turn: StreamTurn = StreamTurn.of(telegramClient)
) : MediaByteSource {

    private var fileId: Int = 0
    private var totalSize: Long = -1
    private var asked = 0L

    override suspend fun size(): Long {
        resolve()
        return totalSize
    }

    override suspend fun read(position: Long, count: Int): ByteArray {
        resolve()
        val toRead = minOf(count.toLong(), totalSize - position)
        if (toRead <= 0) return ByteArray(0)
        val urgent = asked < StreamTurn.URGENT_BYTES
        asked += toRead
        readDownloaded(fileId, position, toRead)?.let { return it }
        turn.await(fileId, position, toRead, urgent)
        return telegramClient.readFilePart(fileId, position, toRead)
    }

    private suspend fun readDownloaded(
        fileId: Int,
        position: Long,
        count: Long
    ): ByteArray? = runCatching {
        telegramClient.readFilePart(fileId, position, count).takeIf { it.isNotEmpty() }
    }.getOrNull()

    private suspend fun resolve() {
        if (totalSize >= 0) return
        val info = telegramClient.resolveFile(remoteFileId)
        fileId = info.fileId
        totalSize = info.sizeBytes
    }

    override fun close() {
        if (fileId != 0) {
            runCatching { runBlocking { turn.release(fileId) } }
        }
    }
}
