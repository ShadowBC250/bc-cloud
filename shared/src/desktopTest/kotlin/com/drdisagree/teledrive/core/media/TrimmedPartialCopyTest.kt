package com.drdisagree.teledrive.core.media

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramException
import com.drdisagree.teledrive.core.telegram.TelegramFileInfo
import com.drdisagree.teledrive.testing.unused
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The cache trim deleted the partial file, but TDLib still reports its bytes as downloaded. */
class TrimmedPartialCopyTest {

    private val bytes = ByteArray(4096) { it.toByte() }

    private inner class Telegram(val broken: Boolean = false) :
        TelegramClient by unused() {
        var onDisk = false
        var prefix = bytes.size.toLong()
        val forgotten = mutableListOf<String>()

        private fun info() = TelegramFileInfo(
            fileId = 7,
            sizeBytes = bytes.size.toLong(),
            localPath = "/gone/temp/7",
            isDownloadingCompleted = false,
            isDownloadingActive = false,
            downloadOffset = 0,
            downloadedPrefixSize = prefix
        )

        override suspend fun resolveFile(remoteFileId: String) = info()
        override suspend fun getFileInfo(fileId: Int) = info()

        override suspend fun requestFileRange(fileId: Int, offset: Long, limit: Long) {
            onDisk = !broken
            prefix = bytes.size.toLong()
        }

        override suspend fun readFilePart(fileId: Int, offset: Long, count: Long): ByteArray {
            if (!onDisk) throw TelegramException(400, "Failed to read the file")
            return bytes.copyOfRange(offset.toInt(), (offset + count).toInt())
        }

        override suspend fun deleteLocalCopy(remoteFileId: String) {
            forgotten += remoteFileId
            prefix = 0
        }

        override fun fileUpdates(fileId: Int): Flow<TelegramFileInfo> = emptyFlow()
        override suspend fun cancelFileDownload(fileId: Int) = Unit
    }

    @Test
    fun `a whole file is downloaded again`() = runBlocking {
        val telegram = Telegram()
        assertArrayEquals(bytes.copyOfRange(0, 512), TelegramMediaByteSource(telegram, "remote").read(0, 512))
        assertEquals(listOf("remote"), telegram.forgotten)
    }

    @Test
    fun `a split part is downloaded again`() = runBlocking {
        val telegram = Telegram()
        val parts = listOf(MediaPart("part", 0, bytes.size.toLong()))
        val source = PartedMediaByteSource(telegram, StreamCrypto(), parts, false, null)
        assertArrayEquals(bytes.copyOfRange(512, 1536), source.read(512, 1024))
        assertEquals(listOf("part"), telegram.forgotten)
    }

    @Test
    fun `it is tried only once`() {
        val telegram = Telegram(broken = true)
        assertThrows(TelegramException::class.java) {
            runBlocking { TelegramMediaByteSource(telegram, "remote").read(0, 512) }
        }
        assertEquals(1, telegram.forgotten.size)
    }
}
