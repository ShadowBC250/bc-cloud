package com.drdisagree.teledrive.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileSituationTest {

    private fun file(
        id: String = "f",
        state: BackupState = BackupState.BACKED_UP,
        local: String? = null,
        remote: Boolean = true,
        offline: Boolean = false
    ) = DriveFile(
        id = id, folderId = null, name = id, sizeBytes = 10, mimeType = "x/y",
        category = FileCategory.OTHER, localPath = local, contentHash = null,
        chatId = if (remote) 1L else null, messageId = if (remote) 2L else null,
        remoteFileId = null, remoteUniqueId = null, backupState = state, isHidden = false,
        isArchived = false, isFavorite = false, isAvailableOffline = offline, isEncrypted = false,
        width = null, height = null, durationMs = null, trashedAt = null,
        createdAt = 1, modifiedAt = 1, addedAt = 1
    )

    @Test
    fun `each situation is told apart`() {
        assertEquals(FileSituation.CLOUD_ONLY, FileSituation.of(file()))
        assertEquals(FileSituation.ON_COMPUTER, FileSituation.of(file(local = "C:/a")))
        assertEquals(FileSituation.KEPT, FileSituation.of(file(local = "C:/a", offline = true)))
        assertEquals(FileSituation.DOWNLOADING, FileSituation.of(file(offline = true)))
        assertEquals(
            FileSituation.UPLOADING,
            FileSituation.of(file(state = BackupState.UPLOADING, remote = false, local = "C:/a"))
        )
        assertEquals(
            FileSituation.UPLOADING,
            FileSituation.of(file(state = BackupState.QUEUED, remote = false))
        )
        assertEquals(
            FileSituation.UPLOAD_FAILED,
            FileSituation.of(file(state = BackupState.FAILED, remote = false, local = "C:/a"))
        )
        assertEquals(
            FileSituation.ONLY_HERE,
            FileSituation.of(file(state = BackupState.NONE, remote = false, local = "C:/a"))
        )
    }

    @Test
    fun `freeing space lists local and kept copies that are safe in the cloud`() {
        val plan = FreeUpSpace.plan(
            listOf(
                file("local", local = "C:/a"),
                file("kept", local = "C:/b", offline = true),
                file("pending-download", offline = true),
                file("cloud")
            )
        )
        assertTrue(plan.allowed)
        assertEquals(listOf("local", "kept", "pending-download"), plan.ids)
    }

    @Test
    fun `freeing space is refused while any upload is not finished`() {
        val plan = FreeUpSpace.plan(
            listOf(
                file("done", local = "C:/a"),
                file("going-up", state = BackupState.UPLOADING, remote = false, local = "C:/b"),
                file("waiting", state = BackupState.QUEUED, remote = false)
            )
        )
        assertFalse(plan.allowed)
        assertEquals(2, plan.blocked)
    }

    @Test
    fun `a local-only file counts as blocked and nothing else is blocked by cloud-only files`() {
        val onlyHere = FreeUpSpace.plan(
            listOf(file("x", state = BackupState.NONE, remote = false, local = "C:/a"))
        )
        assertFalse(onlyHere.allowed)
        assertEquals(1, onlyHere.blocked)

        val nothing = FreeUpSpace.plan(listOf(file("cloud")))
        assertFalse(nothing.allowed)
        assertEquals(0, nothing.blocked)
    }
}
