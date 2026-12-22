package com.drdisagree.teledrive.domain.usecase

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.files.LocalCleanup
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.testing.unused
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeUpSpaceUseCaseTest {

    private class Files(private val all: List<DriveFile>, private val tree: Map<String, List<String>>) :
        FileRepository by unused() {
        val unkept = mutableListOf<String>()
        val unkeptFolders = mutableListOf<String>()
        val deleted = mutableListOf<String>()

        override suspend fun fileIdsInTree(folderId: String) = tree[folderId].orEmpty()
        override suspend fun filesByIds(ids: List<String>) = all.filter { it.id in ids }
        override suspend fun setFilesAvailableOffline(ids: List<String>, available: Boolean) {
            if (!available) unkept += ids
        }

        override suspend fun setFolderAvailableOffline(id: String, available: Boolean) {
            if (!available) unkeptFolders += id
        }

        override suspend fun deleteLocalCopy(ids: List<String>): AppResult<LocalCleanup> {
            deleted += ids
            return AppResult.Success(LocalCleanup(ids.size))
        }
    }

    private class Transfers : TransferRepository by unused() {
        val canceled = mutableListOf<String>()
        override suspend fun cancelForFiles(fileIds: List<String>) {
            canceled += fileIds
        }
    }

    private fun file(id: String, state: BackupState, local: Boolean, remote: Boolean, kept: Boolean = false) =
        DriveFile(
            id = id, folderId = null, name = id, sizeBytes = 1, mimeType = "x/y",
            category = FileCategory.OTHER, localPath = if (local) "C:/$id" else null,
            contentHash = null, chatId = if (remote) 1L else null,
            messageId = if (remote) 1L else null, remoteFileId = null, remoteUniqueId = null,
            backupState = state, isHidden = false, isArchived = false, isFavorite = false,
            isAvailableOffline = kept, isEncrypted = false, width = null, height = null,
            durationMs = null, trashedAt = null, createdAt = 0, modifiedAt = 0, addedAt = 0
        )

    private val safe = file("safe", BackupState.BACKED_UP, local = true, remote = true, kept = true)
    private val cloud = file("cloud", BackupState.BACKED_UP, local = false, remote = true)
    private val going = file("going", BackupState.UPLOADING, local = true, remote = false)

    @Test
    fun `a kept folder is un-kept and its local copies are removed, the cloud is not touched`() = runBlocking {
        val files = Files(listOf(safe, cloud), mapOf("folder" to listOf("safe", "cloud")))
        val transfers = Transfers()

        val result = FreeUpSpaceUseCase(files, transfers)(emptyList(), listOf("folder"))

        assertTrue(result is FreeUpSpaceUseCase.Result.Done)
        assertEquals(listOf("safe"), files.deleted)
        assertEquals(listOf("safe"), files.unkept)
        assertEquals(listOf("folder"), files.unkeptFolders)
        assertEquals(listOf("safe"), transfers.canceled)
    }

    @Test
    fun `nothing changes while a file in the folder is still uploading`() = runBlocking {
        val files = Files(listOf(safe, going), mapOf("folder" to listOf("safe", "going")))
        val transfers = Transfers()

        val result = FreeUpSpaceUseCase(files, transfers)(emptyList(), listOf("folder"))

        assertEquals(FreeUpSpaceUseCase.Result.Blocked(1), result)
        assertTrue(files.deleted.isEmpty())
        assertTrue(files.unkept.isEmpty())
        assertTrue(files.unkeptFolders.isEmpty())
        assertTrue(transfers.canceled.isEmpty())
    }

    @Test
    fun `files already only in the cloud need nothing`() = runBlocking {
        val files = Files(listOf(cloud), emptyMap())

        val result = FreeUpSpaceUseCase(files, Transfers())(listOf("cloud"), emptyList())

        assertEquals(FreeUpSpaceUseCase.Result.NothingToFree, result)
        assertTrue(files.deleted.isEmpty())
    }
}
