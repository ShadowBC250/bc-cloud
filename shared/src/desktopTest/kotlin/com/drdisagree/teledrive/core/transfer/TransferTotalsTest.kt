package com.drdisagree.teledrive.core.transfer

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.drdisagree.teledrive.data.local.database.TeleDriveDatabase
import com.drdisagree.teledrive.data.local.entity.TransferEntity
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferType
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The strip's totals cover the whole queue, not a page of it, and "done" never goes back. */
class TransferTotalsTest {

    private val dbFile = File.createTempFile("teledrive-totals", ".db")
    private val database: TeleDriveDatabase = Room.databaseBuilder<TeleDriveDatabase>(name = dbFile.absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
    private val transfers = database.transferDao()

    @After
    fun tearDown() {
        database.close()
        dbFile.delete()
    }

    private fun task(i: Int, state: TransferState, done: Long = 0, speed: Long = 0, created: Long = 100L + i, completed: Long? = null) =
        TransferEntity(
            id = "t$i", type = TransferType.UPLOAD, fileId = null, displayName = "t$i", localPath = null,
            chatId = null, messageId = null, remoteFileId = null, sizeBytes = 10, transferredBytes = done,
            state = state, speedBytesPerSecond = speed, createdAt = created, updatedAt = created, completedAt = completed
        )

    @Test
    fun addsUpTheWholeQueueBeyondAPage() = runBlocking {
        transfers.upsertAll((1..450).map { task(it, TransferState.QUEUED) } + task(0, TransferState.RUNNING, done = 4, speed = 2))
        val t = transfers.observeTotals().first()
        assertEquals(451, t.active)
        assertEquals(4510L, t.totalBytes)
        assertEquals(4L, t.doneBytes)
        assertEquals(2L, t.bytesPerSecond)
    }

    @Test
    fun doneDoesNotGoBackWhenAFileFinishes() = runBlocking {
        transfers.upsertAll(listOf(task(1, TransferState.RUNNING, done = 9), task(2, TransferState.QUEUED)))
        val before = transfers.observeTotals().first()
        transfers.upsert(task(1, TransferState.COMPLETED, done = 10, completed = 500))
        val after = transfers.observeTotals().first()
        assertEquals(before.totalBytes, after.totalBytes)
        assertEquals(10L, after.doneBytes)
        assertEquals(1, after.active)
        // older finished work, from before this batch, stays out
        transfers.upsert(task(3, TransferState.COMPLETED, done = 10, created = 1, completed = 50))
        assertEquals(after, transfers.observeTotals().first())
    }
}
