package com.drdisagree.teledrive.presentation.library

import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferTask
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.presentation.shell.TransfersPanelViewModel
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FicharioRulesTest {

    private fun task(id: String, state: TransferState, priority: Int = 0, created: Long = 0) = TransferTask(
        id = id, type = TransferType.UPLOAD, fileId = "f$id", displayName = "$id.nes", sizeBytes = 10,
        transferredBytes = 0, state = state, priority = priority, errorMessage = null, speedBytesPerSecond = 0,
        createdAt = created, updatedAt = created, completedAt = null
    )

    private fun file(state: BackupState, messageId: Long?) = DriveFile(
        id = "f1", folderId = null, name = "a.nes", sizeBytes = 10, mimeType = "x", category = FileCategory.entries.first(),
        localPath = null, contentHash = null, chatId = 1, messageId = messageId, remoteFileId = null, remoteUniqueId = null,
        backupState = state, isHidden = false, isArchived = false, isFavorite = false, isEncrypted = false, width = null,
        height = null, durationMs = null, trashedAt = null, createdAt = 0, modifiedAt = 0, addedAt = 0
    )

    @Test
    fun failedUploadOfFileAlreadySentIsNotAProblem() {
        val failed = task("1", TransferState.FAILED)
        assertTrue(TransfersPanelViewModel.isStaleFailure(failed, file(BackupState.BACKED_UP, 42)))
        assertFalse(TransfersPanelViewModel.isStaleFailure(failed, file(BackupState.FAILED, null)))
        assertFalse(TransfersPanelViewModel.isStaleFailure(failed, file(BackupState.BACKED_UP, null)))
        assertFalse(TransfersPanelViewModel.isStaleFailure(failed, null))
    }

    @Test
    fun aTaskInTwoSectionsShowsOnce() {
        val moving = task("1", TransferState.RUNNING)
        val state = TransfersPanelViewModel.build(
            TransfersPanelViewModel.Sections(
                active = listOf(moving, task("2", TransferState.QUEUED)),
                paused = listOf(moving.copy(state = TransferState.PAUSED)),
                failed = listOf(moving.copy(state = TransferState.FAILED)),
                done = emptyList(),
                activeCount = 2
            )
        )
        assertEquals(listOf("1", "2"), state.rows.map { it.task.id })
    }

    @Test
    fun queuePlaceFollowsPriorityThenAge() {
        val q = listOf(task("old", TransferState.QUEUED, 0, 1), task("new", TransferState.QUEUED, 0, 5), task("vip", TransferState.QUEUED, 9, 9))
        assertEquals(listOf("vip", "old", "new"), q.sortedWith(TransfersPanelViewModel.QUEUE_ORDER).map { it.id })
    }

    @Test
    fun collectionCountsKnownSystemsOnlyAndNeverOpensFiles() = runBlocking {
        val root = Files.createTempDirectory("colecao").toFile()
        try {
            File(root, "roms/nes").mkdirs()
            File(root, "roms/nes/a.nes").writeBytes(ByteArray(100))
            File(root, "roms/nes/b.zip").writeBytes(ByteArray(50))
            File(root, "roms/nes/gamelist.xml").writeText("x")
            File(root, "roms/psx/Game (Disc)").mkdirs()
            File(root, "roms/psx/Game (Disc)/d.bin").writeBytes(ByteArray(1000))
            File(root, "roms/media/x").mkdirs()
            val found = CollectionScan.scan(root).associateBy { it.code }
            assertEquals(setOf("nes", "psx"), found.keys)
            assertEquals(2, found.getValue("nes").games)
            assertEquals(151L, found.getValue("nes").bytes)
            assertEquals(1, found.getValue("psx").games)
            assertEquals(1000L, found.getValue("psx").bytes)
        } finally {
            root.deleteRecursively()
        }
    }
}
