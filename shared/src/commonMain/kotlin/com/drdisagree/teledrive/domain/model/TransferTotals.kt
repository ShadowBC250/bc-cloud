package com.drdisagree.teledrive.domain.model

/**
 * The whole queue added up in the database, not a page of it: what is moving or waiting, plus what
 * finished since the oldest of those was queued, so "done" never goes back when a file completes.
 */
data class TransferTotals(
    val active: Int = 0,
    val totalBytes: Long = 0,
    val doneBytes: Long = 0,
    val bytesPerSecond: Long = 0,
    /** Small files that finished in the last minute: they end before their own speed is measured. */
    val smallLastMinute: Long = 0
) {
    val speed: Long get() = if (bytesPerSecond > 0) bytesPerSecond else smallLastMinute / 60

    /** Adds what the virtual drive moves in parts, which never enters the queue. */
    fun plus(streams: List<TransferTask>): TransferTotals = if (streams.isEmpty()) this else copy(
        active = active + streams.size,
        totalBytes = totalBytes + streams.sumOf { it.sizeBytes },
        doneBytes = doneBytes + streams.sumOf { it.transferredBytes.coerceAtMost(it.sizeBytes) },
        bytesPerSecond = bytesPerSecond + streams.sumOf { it.speedBytesPerSecond }
    )
}
