package com.drdisagree.teledrive.core.media

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramFileInfo
import com.drdisagree.teledrive.testing.unused
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Against a Telegram that, like TDLib, gives every byte to the file asked for last. */
class StreamTurnTest {

    private class Remote(val bytes: ByteArray, val dead: Boolean = false) {
        var offset = 0L
        var prefix = 0L
        var active = false
    }

    private class OneAtATimeTelegram(val files: List<Remote>) : TelegramClient by unused() {
        private var latest = -1

        @Synchronized
        fun tick() {
            val f = files.getOrNull(latest)?.takeIf { it.active && !it.dead } ?: return
            f.prefix = minOf(f.prefix + STEP, f.bytes.size - f.offset)
            if (f.offset + f.prefix >= f.bytes.size) f.active = false
        }

        @Synchronized
        private fun info(id: Int) = files[id].let {
            TelegramFileInfo(
                fileId = id, sizeBytes = it.bytes.size.toLong(), localPath = null, isDownloadingCompleted = false,
                isDownloadingActive = it.active, downloadOffset = it.offset, downloadedPrefixSize = it.prefix
            )
        }

        override suspend fun resolveFile(remoteFileId: String) = info(remoteFileId.toInt())
        override suspend fun getFileInfo(fileId: Int) = info(fileId)

        @Synchronized
        private fun request(id: Int, offset: Long) {
            val f = files[id]
            if (offset !in f.offset..f.offset + f.prefix) {
                f.offset = offset
                f.prefix = 0
            }
            f.active = f.offset + f.prefix < f.bytes.size
            latest = id
        }

        override suspend fun requestFileRange(fileId: Int, offset: Long, limit: Long) = request(fileId, offset)

        override suspend fun readFilePart(fileId: Int, offset: Long, count: Long): ByteArray {
            val i = info(fileId)
            check(offset >= i.downloadOffset && offset + count <= i.downloadOffset + i.downloadedPrefixSize)
            return files[fileId].bytes.copyOfRange(offset.toInt(), (offset + count).toInt())
        }

        override fun fileUpdates(fileId: Int): Flow<TelegramFileInfo> = emptyFlow()

        @Synchronized
        private fun cancel(id: Int) {
            files[id].active = false
        }

        override suspend fun cancelFileDownload(fileId: Int) = cancel(fileId)
    }

    private fun file(size: Int, seed: Int, dead: Boolean = false) = Remote(Random(seed).nextBytes(size), dead)

    private fun <T> withTelegram(vararg files: Remote, body: suspend CoroutineScope.(OneAtATimeTelegram, StreamTurn) -> T): T =
        runBlocking(Dispatchers.Default) {
            val telegram = OneAtATimeTelegram(files.toList())
            val ticker = launch { while (true) { telegram.tick(); delay(1) } }
            try {
                withTimeout(20_000) {
                    body(telegram, StreamTurn(telegram, holdMs = 60, yieldMs = 150, stallMs = 600, pollMs = 5))
                }
            } finally {
                ticker.cancelAndJoin()
            }
        }

    private suspend fun digest(source: MediaByteSource, size: Int): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffered = BufferedMediaByteSource(source, CHUNK)
        var at = 0L
        while (at < size) {
            val chunk = buffered.read(at, CHUNK)
            check(chunk.isNotEmpty())
            sha.update(chunk)
            at += chunk.size
        }
        buffered.close()
        return sha.digest()
    }

    private fun sha(f: Remote) = MessageDigest.getInstance("SHA-256").digest(f.bytes)

    @Test
    fun `three files read together all arrive whole`() {
        val files = listOf(file(3_000_000, 1), file(2_500_001, 2), file(2_000_003, 3))
        withTelegram(*files.toTypedArray()) { telegram, turn ->
            val read = files.indices.map { i ->
                async { digest(TelegramMediaByteSource(telegram, "$i", turn), files[i].bytes.size) }
            }.awaitAll()
            files.forEachIndexed { i, f -> assertArrayEquals(sha(f), read[i]) }
        }
    }

    @Test
    fun `a file in parts arrives whole while another is read`() {
        val files = listOf(file(1_000_000, 1), file(700_001, 2), file(1_500_000, 3))
        withTelegram(*files.toTypedArray()) { telegram, turn ->
            val parts = listOf(MediaPart("0", 0, 1_000_000), MediaPart("1", 1_000_000, 700_001))
            val split = async { digest(PartedMediaByteSource(telegram, StreamCrypto(), parts, false, null, turn), 1_700_001) }
            val single = async { digest(TelegramMediaByteSource(telegram, "2", turn), 1_500_000) }
            val whole = MessageDigest.getInstance("SHA-256").digest(files[0].bytes + files[1].bytes)
            assertArrayEquals(whole, split.await())
            assertArrayEquals(sha(files[2]), single.await())
        }
    }

    @Test
    fun `a small read does not wait for a large one to end`() {
        val large = file(40_000_000, 1)
        val small = file(20_000, 2)
        withTelegram(large, small) { telegram, turn ->
            val reading = launch { digest(TelegramMediaByteSource(telegram, "0", turn), large.bytes.size) }
            delay(200)
            withTimeout(1_500) {
                assertArrayEquals(sha(small), digest(TelegramMediaByteSource(telegram, "1", turn), small.bytes.size))
            }
            assertTrue(reading.isActive)
            reading.cancelAndJoin()
        }
    }

    @Test
    fun `a new reader interrupts a long one and long ones take turns`() {
        val files = List(4) { file(30_000_000, it) }
        withTelegram(*files.toTypedArray()) { telegram, _ ->
            val turn = StreamTurn(telegram, holdMs = 400, yieldMs = 800, stallMs = 5_000, pollMs = 5)
            val at = LongArray(3)
            val long = (0..2).map { i ->
                launch { while (true) { turn.await(i, at[i], 50_000); at[i] += 50_000 } }
            }
            delay(600)
            val start = System.nanoTime()
            turn.await(3, 0, 20_000, urgent = true)
            assertTrue((System.nanoTime() - start) / 1_000_000 < 250)
            turn.release(3)
            delay(2_500)
            long.forEach { it.cancelAndJoin() }
            assertTrue(at.toList().toString(), at.all { it > 0 })
        }
    }

    @Test
    fun `a file Telegram does not deliver fails alone and lets the others through`() {
        val dead = file(1_000_000, 1, dead = true)
        val fine = file(3_000_000, 2)
        withTelegram(dead, fine) { telegram, turn ->
            val stuck = async { runCatching { digest(TelegramMediaByteSource(telegram, "0", turn), 1_000_000) } }
            delay(20)
            assertArrayEquals(sha(fine), digest(TelegramMediaByteSource(telegram, "1", turn), fine.bytes.size))
            if (stuck.await().exceptionOrNull() !is StreamStalledException) fail("expected a stall")
        }
    }

    @Test
    fun `a large file that was already far ahead still gives way to a new reader`() {
        val large = file(40_000_000, 1).apply { prefix = 12_000_000 }
        val split = file(40_000_000, 2).apply { prefix = 12_000_000 }
        val small = List(2) { file(20_000, 3 + it) }
        withTelegram(large, split, small[0], small[1]) { telegram, _ ->
            val parts = listOf(MediaPart("1", 0, 40_000_000))
            listOf<(StreamTurn) -> MediaByteSource>(
                { TelegramMediaByteSource(telegram, "0", it) },
                { PartedMediaByteSource(telegram, StreamCrypto(), parts, false, null, it) }
            ).forEachIndexed { i, open ->
                val turn = StreamTurn(telegram, holdMs = 5_000, yieldMs = 6_000, stallMs = 9_000, pollMs = 5)
                val source = open(turn)
                val reading = launch { digest(source, 40_000_000) }
                delay(300)
                withTimeout(1_500) {
                    val read = digest(TelegramMediaByteSource(telegram, "${2 + i}", turn), 20_000)
                    assertArrayEquals(sha(small[i]), read)
                }
                assertTrue(reading.isActive)
                reading.cancelAndJoin()
                source.close()
            }
        }
    }

    @Test
    fun `cancelling one reader hands the turn over`() {
        val files = listOf(file(40_000_000, 1), file(2_000_000, 2))
        withTelegram(*files.toTypedArray()) { telegram, turn ->
            val source = TelegramMediaByteSource(telegram, "0", turn)
            val cancelled = launch { digest(source, files[0].bytes.size) }
            val other = async { digest(TelegramMediaByteSource(telegram, "1", turn), files[1].bytes.size) }
            delay(50)
            cancelled.cancelAndJoin()
            source.close()
            assertArrayEquals(sha(files[1]), other.await())
        }
    }

    private companion object {
        const val STEP = 20_000L
        const val CHUNK = 100_000
    }
}
