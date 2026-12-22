package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTotals
import com.drdisagree.teledrive.domain.model.TransferType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTransferTrackerTest {

    private var now = 1_000_000L
    private val tracker = StreamTransferTracker { now }

    @Test
    fun `an upload shows name, progress, speed and time left`() {
        tracker.uploadStarted("f1", "Game.iso", now, 0, 0)
        tracker.uploadTotal("f1", 1_000)
        assertEquals(0, tracker.snapshot().single().speedBytesPerSecond)

        now += 1_000
        tracker.uploadProgress("f1", 200)
        val task = tracker.snapshot().single()
        assertEquals("Game.iso", task.displayName)
        assertEquals(TransferType.UPLOAD, task.type)
        assertEquals(TransferState.RUNNING, task.state)
        assertEquals(0.2f, task.progress, 0.001f)
        assertEquals(200L, task.speedBytesPerSecond)
        assertEquals(4L, task.etaSeconds)
        assertTrue(StreamTransferTracker.isStreamId(task.id))
    }

    @Test
    fun `size grows with what was written while the total is unknown`() {
        tracker.uploadStarted("f1", "a", now, 0, 0)
        tracker.uploadTotal("f1", 300)
        tracker.uploadTotal("f1", 500)
        tracker.uploadProgress("f1", 100)
        assertEquals(500L, tracker.snapshot().single().sizeBytes)
    }

    @Test
    fun `rename and finish are followed`() {
        tracker.uploadStarted("f1", "tmp", now, 0, 10)
        tracker.uploadRenamed("f1", "Final.bin")
        assertEquals("Final.bin", tracker.snapshot().single().displayName)
        tracker.uploadFinished("f1")
        assertTrue(tracker.snapshot().isEmpty())
    }

    @Test
    fun `a stalled upload stops showing a speed`() {
        tracker.uploadStarted("f1", "a", now, 0, 1_000)
        tracker.snapshot()
        now += 1_000
        tracker.uploadProgress("f1", 500)
        assertEquals(500L, tracker.snapshot().single().speedBytesPerSecond)
        now += 10_000
        assertEquals(0L, tracker.snapshot().single().speedBytesPerSecond)
    }

    @Test
    fun `reads from Telegram appear as downloads and vanish when idle or done`() {
        tracker.downloadRead("g", "Zelda.nes", 4_000, 1_000)
        val task = tracker.snapshot().single()
        assertEquals(TransferType.DOWNLOAD, task.type)
        assertEquals(0.25f, task.progress, 0.001f)

        now += 1_000
        tracker.downloadRead("g", "Zelda.nes", 4_000, 3_000)
        assertEquals(2_000L, tracker.snapshot().single().speedBytesPerSecond)

        now += 9_000
        assertTrue(tracker.snapshot().isEmpty())
    }

    @Test
    fun `a finished read lingers briefly then goes`() {
        tracker.downloadRead("g", "a", 100, 100)
        assertEquals(1, tracker.snapshot().size)
        now += 4_000
        assertNull(tracker.snapshot().firstOrNull())
    }

    @Test
    fun `a large copy counts in the totals of the queue`() {
        tracker.uploadStarted("f1", "Game.rvz", now, 0, 1_000)
        tracker.snapshot()
        now += 1_000
        tracker.uploadProgress("f1", 400)
        val alone = TransferTotals().plus(tracker.snapshot())
        assertEquals(TransferTotals(active = 1, totalBytes = 1_000, doneBytes = 400, bytesPerSecond = 400), alone)
        val queue = TransferTotals(active = 2, totalBytes = 50, doneBytes = 10, bytesPerSecond = 5)
        assertEquals(TransferTotals(3, 1_050, 410, 405), queue.plus(tracker.snapshot()))
        assertEquals(queue, queue.plus(emptyList()))
    }
}
