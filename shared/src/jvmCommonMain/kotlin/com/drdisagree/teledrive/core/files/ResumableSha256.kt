package com.drdisagree.teledrive.core.files

import java.security.MessageDigest

/**
 * SHA-256 whose running state can be saved and restored, so a hash that was being built across
 * the parts of a large copy survives the app being closed. The JDK digest cannot do that.
 */
class ResumableSha256 private constructor(saved: ByteArray?) : MessageDigest("SHA-256") {

    constructor() : this(null)

    private val h = INITIAL.copyOf()
    private val block = ByteArray(BLOCK)
    private var blockLen = 0
    private var total = 0L
    private val w = IntArray(64)

    init {
        if (saved != null) {
            require(saved.size == STATE_SIZE) { "Bad SHA-256 state" }
            var p = 0
            for (i in 0 until 8) {
                h[i] = readInt(saved, p)
                p += 4
            }
            for (i in 0 until 8) total = (total shl 8) or (saved[p++].toLong() and 0xff)
            blockLen = saved[p++].toInt() and 0xff
            require(blockLen < BLOCK) { "Bad SHA-256 state" }
            System.arraycopy(saved, p, block, 0, BLOCK)
        }
    }

    /** The state after everything hashed so far: 8 words, the length, and the unfinished block. */
    fun state(): ByteArray {
        val out = ByteArray(STATE_SIZE)
        var p = 0
        for (i in 0 until 8) {
            writeInt(out, p, h[i])
            p += 4
        }
        for (i in 7 downTo 0) out[p++] = (total ushr (i * 8)).toByte()
        out[p++] = blockLen.toByte()
        System.arraycopy(block, 0, out, p, BLOCK)
        return out
    }

    override fun engineUpdate(input: Byte) {
        block[blockLen++] = input
        total++
        if (blockLen == BLOCK) {
            compress(block, 0)
            blockLen = 0
        }
    }

    override fun engineUpdate(input: ByteArray, offset: Int, len: Int) {
        var pos = offset
        var left = len
        total += len
        if (blockLen > 0) {
            val take = minOf(BLOCK - blockLen, left)
            System.arraycopy(input, pos, block, blockLen, take)
            blockLen += take
            pos += take
            left -= take
            if (blockLen == BLOCK) {
                compress(block, 0)
                blockLen = 0
            }
        }
        while (left >= BLOCK) {
            compress(input, pos)
            pos += BLOCK
            left -= BLOCK
        }
        if (left > 0) {
            System.arraycopy(input, pos, block, 0, left)
            blockLen = left
        }
    }

    override fun engineDigest(): ByteArray {
        val bits = total * 8
        val padLen = if (blockLen < 56) 56 - blockLen else 120 - blockLen
        val pad = ByteArray(padLen + 8)
        pad[0] = 0x80.toByte()
        for (i in 0 until 8) pad[padLen + i] = (bits ushr (56 - i * 8)).toByte()
        val keep = total
        engineUpdate(pad, 0, pad.size)
        total = keep
        val out = ByteArray(32)
        for (i in 0 until 8) writeInt(out, i * 4, h[i])
        engineReset()
        return out
    }

    override fun engineReset() {
        INITIAL.copyInto(h)
        blockLen = 0
        total = 0
    }

    private fun compress(data: ByteArray, off: Int) {
        for (i in 0 until 16) w[i] = readInt(data, off + i * 4)
        for (i in 16 until 64) {
            val s0 = Integer.rotateRight(w[i - 15], 7) xor Integer.rotateRight(w[i - 15], 18) xor (w[i - 15] ushr 3)
            val s1 = Integer.rotateRight(w[i - 2], 17) xor Integer.rotateRight(w[i - 2], 19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]
        var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0 until 64) {
            val s1 = Integer.rotateRight(e, 6) xor Integer.rotateRight(e, 11) xor Integer.rotateRight(e, 25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = hh + s1 + ch + K[i] + w[i]
            val s0 = Integer.rotateRight(a, 2) xor Integer.rotateRight(a, 13) xor Integer.rotateRight(a, 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d
        h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }

    companion object {
        /** A digest that carries on from a state saved by [state]. */
        fun restore(state: ByteArray): ResumableSha256 = ResumableSha256(state)

        private const val BLOCK = 64
        private const val STATE_SIZE = 32 + 8 + 1 + BLOCK

        private fun readInt(b: ByteArray, p: Int): Int =
            ((b[p].toInt() and 0xff) shl 24) or ((b[p + 1].toInt() and 0xff) shl 16) or
                ((b[p + 2].toInt() and 0xff) shl 8) or (b[p + 3].toInt() and 0xff)

        private fun writeInt(b: ByteArray, p: Int, v: Int) {
            b[p] = (v ushr 24).toByte()
            b[p + 1] = (v ushr 16).toByte()
            b[p + 2] = (v ushr 8).toByte()
            b[p + 3] = v.toByte()
        }

        private val INITIAL = intArrayOf(
            0x6a09e667L.toInt(), 0xbb67ae85L.toInt(), 0x3c6ef372L.toInt(), 0xa54ff53aL.toInt(),
            0x510e527fL.toInt(), 0x9b05688cL.toInt(), 0x1f83d9abL.toInt(), 0x5be0cd19L.toInt()
        )

        private val K = intArrayOf(
            0x428a2f98L.toInt(), 0x71374491L.toInt(), 0xb5c0fbcfL.toInt(), 0xe9b5dba5L.toInt(),
            0x3956c25bL.toInt(), 0x59f111f1L.toInt(), 0x923f82a4L.toInt(), 0xab1c5ed5L.toInt(),
            0xd807aa98L.toInt(), 0x12835b01L.toInt(), 0x243185beL.toInt(), 0x550c7dc3L.toInt(),
            0x72be5d74L.toInt(), 0x80deb1feL.toInt(), 0x9bdc06a7L.toInt(), 0xc19bf174L.toInt(),
            0xe49b69c1L.toInt(), 0xefbe4786L.toInt(), 0x0fc19dc6L.toInt(), 0x240ca1ccL.toInt(),
            0x2de92c6fL.toInt(), 0x4a7484aaL.toInt(), 0x5cb0a9dcL.toInt(), 0x76f988daL.toInt(),
            0x983e5152L.toInt(), 0xa831c66dL.toInt(), 0xb00327c8L.toInt(), 0xbf597fc7L.toInt(),
            0xc6e00bf3L.toInt(), 0xd5a79147L.toInt(), 0x06ca6351L.toInt(), 0x14292967L.toInt(),
            0x27b70a85L.toInt(), 0x2e1b2138L.toInt(), 0x4d2c6dfcL.toInt(), 0x53380d13L.toInt(),
            0x650a7354L.toInt(), 0x766a0abbL.toInt(), 0x81c2c92eL.toInt(), 0x92722c85L.toInt(),
            0xa2bfe8a1L.toInt(), 0xa81a664bL.toInt(), 0xc24b8b70L.toInt(), 0xc76c51a3L.toInt(),
            0xd192e819L.toInt(), 0xd6990624L.toInt(), 0xf40e3585L.toInt(), 0x106aa070L.toInt(),
            0x19a4c116L.toInt(), 0x1e376c08L.toInt(), 0x2748774cL.toInt(), 0x34b0bcb5L.toInt(),
            0x391c0cb3L.toInt(), 0x4ed8aa4aL.toInt(), 0x5b9cca4fL.toInt(), 0x682e6ff3L.toInt(),
            0x748f82eeL.toInt(), 0x78a5636fL.toInt(), 0x84c87814L.toInt(), 0x8cc70208L.toInt(),
            0x90befffaL.toInt(), 0xa4506cebL.toInt(), 0xbef9a3f7L.toInt(), 0xc67178f2L.toInt()
        )
    }
}
