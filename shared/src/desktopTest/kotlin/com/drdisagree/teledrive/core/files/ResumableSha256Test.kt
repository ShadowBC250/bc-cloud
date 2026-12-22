package com.drdisagree.teledrive.core.files

import java.security.MessageDigest
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumableSha256Test {

    private fun reference(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    /** Feeds [bytes] in pieces of irregular sizes (1..[maxPiece]). */
    private fun feed(digest: MessageDigest, bytes: ByteArray, from: Int, to: Int, random: Random, maxPiece: Int) {
        var pos = from
        while (pos < to) {
            val n = minOf(random.nextInt(1, maxPiece + 1), to - pos)
            if (n == 1 && random.nextBoolean()) digest.update(bytes[pos]) else digest.update(bytes, pos, n)
            pos += n
        }
    }

    @Test
    fun `matches the JDK digest for sizes around the block and padding limits`() {
        for (size in listOf(0, 1, 55, 56, 63, 64, 65, 119, 120, 1000)) {
            val data = Random(size).nextBytes(size)
            val digest = ResumableSha256()
            feed(digest, data, 0, size, Random(size + 7), 70)
            assertArrayEquals("size $size", reference(data), digest.digest())
        }
    }

    @Test
    fun `matches the JDK digest in one update too`() {
        for (size in listOf(0, 1, 55, 56, 63, 64, 65, 119, 120, 1000)) {
            val data = Random(size + 100).nextBytes(size)
            val digest = ResumableSha256()
            digest.update(data)
            assertArrayEquals("size $size", reference(data), digest.digest())
        }
    }

    @Test
    fun `matches the JDK digest for 1 MiB in irregular pieces`() {
        val data = Random(42).nextBytes(1 shl 20)
        val digest = ResumableSha256()
        feed(digest, data, 0, data.size, Random(43), 5_000)
        assertArrayEquals(reference(data), digest.digest())
    }

    @Test
    fun `state saved midway and restored gives the same final hash`() {
        val data = Random(9).nextBytes(10_000)
        // Includes cuts on a block boundary and in the middle of a block.
        for (cut in listOf(0, 1, 63, 64, 65, 100, 128, 1000, 4097, 9999, 10_000)) {
            val first = ResumableSha256()
            feed(first, data, 0, cut, Random(cut), 90)
            val saved = first.state()
            val resumed = ResumableSha256.restore(saved)
            feed(resumed, data, cut, data.size, Random(cut + 1), 90)
            assertArrayEquals("cut $cut", reference(data), resumed.digest())
            // The original keeps working after its state was read.
            feed(first, data, cut, data.size, Random(cut + 2), 90)
            assertArrayEquals("original, cut $cut", reference(data), first.digest())
        }
    }

    @Test
    fun `state can be saved and restored several times`() {
        val data = Random(5).nextBytes(3_000)
        var digest = ResumableSha256()
        var pos = 0
        val random = Random(6)
        while (pos < data.size) {
            val n = minOf(random.nextInt(1, 200), data.size - pos)
            digest.update(data, pos, n)
            pos += n
            digest = ResumableSha256.restore(digest.state())
        }
        assertArrayEquals(reference(data), digest.digest())
    }

    @Test
    fun `accumulator snapshot restores into the same hash`() {
        val data = Random(11).nextBytes(777)
        val acc = HashAccumulator(ResumableSha256())
        acc.wrap(data.copyOfRange(0, 300).inputStream()).readBytes()
        val snapshot = acc.snapshot()!!
        val resumed = HashAccumulator(ResumableSha256.restore(snapshot))
        resumed.wrap(data.copyOfRange(300, 777).inputStream()).readBytes()
        assertEquals(reference(data).joinToString("") { "%02x".format(it) }, resumed.result())
    }
}
