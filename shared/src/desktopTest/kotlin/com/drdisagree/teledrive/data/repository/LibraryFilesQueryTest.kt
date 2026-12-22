package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryFilesQueryTest {

    private val harness = SyncHarness()
    private val db = harness.database

    @After
    fun tearDown() = harness.close()

    private fun folder(id: String, name: String, parent: String?, trashed: Long? = null) =
        FolderEntity(id, TEST_CHAT, parent, name, trashedAt = trashed, createdAt = 1, modifiedAt = 1)

    private fun file(
        id: String, folder: String?, name: String, state: BackupState = BackupState.BACKED_UP,
        trashed: Long? = null, hash: String? = "h-$id"
    ) = FileEntity(
        id = id, folderId = folder, name = name, sizeBytes = 5, mimeType = "application/octet-stream",
        category = FileCategory.OTHER, localPath = null, contentHash = hash, chatId = TEST_CHAT,
        messageId = if (state == BackupState.BACKED_UP) 9 else null, remoteFileId = null,
        remoteUniqueId = null, backupState = state, trashedAt = trashed, createdAt = 1, modifiedAt = 1, addedAt = 1
    )

    @Test
    fun `lists files with their path under the system folder, skipping trash and other trees`() = runBlocking {
        val folders = db.folderDao()
        val files = db.fileDao()
        folders.upsert(folder("lib", "Biblioteca", null))
        folders.upsert(folder("roms", "roms", "lib"))
        folders.upsert(folder("nes", "nes", "roms"))
        folders.upsert(folder("ptbr", "PT-BR", "nes"))
        folders.upsert(folder("deep", "Game.ps3dir", "nes"))
        folders.upsert(folder("deeper", "USRDIR", "deep"))
        folders.upsert(folder("old", "Lixo", "nes", trashed = 3))
        folders.upsert(folder("elsewhere", "Teste", null))
        folders.upsert(folder("other", "Biblioteca", "elsewhere"))
        folders.upsert(folder("other-roms", "roms", "other"))
        folders.upsert(folder("other-nes", "nes", "other-roms"))
        files.upsert(file("a", "nes", "A.nes"))
        files.upsert(file("b", "ptbr", "B.nes", state = BackupState.UPLOADING, hash = null))
        files.upsert(file("c", "deeper", "EBOOT.BIN"))
        files.upsert(file("gone", "nes", "Gone.nes", trashed = 5))
        files.upsert(file("in-trashed-folder", "old", "X.nes"))
        files.upsert(file("x", "other-nes", "Other.nes"))
        files.upsert(file("catalog", "lib", "catalogo.json"))

        val rows = files.observeLibraryFiles(TEST_CHAT).first()
        assertEquals(
            listOf("nes/A.nes", "nes/Game.ps3dir/USRDIR/EBOOT.BIN", "nes/PT-BR/B.nes"),
            rows.map { "${it.system}/${it.path}" }
        )
        val b = rows.single { it.path == "PT-BR/B.nes" }
        assertEquals(BackupState.UPLOADING, b.backupState)
        assertEquals(null, b.messageId)
        assertEquals(null, b.contentHash)
    }
}
