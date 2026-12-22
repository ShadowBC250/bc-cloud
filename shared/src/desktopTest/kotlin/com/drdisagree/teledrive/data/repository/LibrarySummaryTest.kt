package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.data.local.entity.LibrarySystemRow
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.LibraryCatalog
import com.drdisagree.teledrive.domain.model.LibrarySummaryBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySummaryTest {

    private val harness = SyncHarness()
    private val db = harness.database

    @After
    fun tearDown() = harness.close()

    private fun folder(id: String, name: String, parent: String?, trashed: Long? = null) =
        FolderEntity(id, TEST_CHAT, parent, name, trashedAt = trashed, createdAt = 1, modifiedAt = 1)

    private fun file(id: String, folder: String?, size: Long, trashed: Long? = null, name: String = id, message: Long? = null) =
        FileEntity(
            id = id, folderId = folder, name = name, sizeBytes = size,
            mimeType = "application/octet-stream", category = FileCategory.OTHER,
            localPath = null, contentHash = null, chatId = TEST_CHAT, messageId = message,
            remoteFileId = null, remoteUniqueId = null, backupState = BackupState.NONE,
            trashedAt = trashed, createdAt = 1, modifiedAt = 1, addedAt = 1
        )

    @Test
    fun `query counts files in subfolders, skips trash and other Biblioteca folders`() = runBlocking {
        val folders = db.folderDao()
        val files = db.fileDao()
        folders.upsert(folder("lib", "Biblioteca", null))
        folders.upsert(folder("roms", "roms", "lib"))
        folders.upsert(folder("nes", "nes", "roms"))
        folders.upsert(folder("ptbr", "PT-BR", "nes"))
        folders.upsert(folder("psx", "psx", "roms"))
        folders.upsert(folder("elsewhere", "Teste", null))
        folders.upsert(folder("other", "Biblioteca", "elsewhere"))
        folders.upsert(folder("other-roms", "roms", "other"))
        folders.upsert(folder("other-nes", "nes", "other-roms"))
        files.upsert(file("a", "nes", 100, message = 1))
        files.upsert(file("b", "ptbr", 50))
        files.upsert(file("gone", "nes", 999, trashed = 5))
        files.upsert(file("c", "psx", 7))
        files.upsert(file("x", "other-nes", 1000))

        val rows = files.observeLibrarySystems(TEST_CHAT).first().sortedBy { it.name }
        assertEquals(
            listOf(
                LibrarySystemRow("nes", "nes", 2, 150, cloudBytes = 100),
                LibrarySystemRow("psx", "psx", 1, 7)
            ),
            rows
        )
    }

    @Test
    fun `no library means no rows`() = runBlocking {
        db.folderDao().upsert(folder("f", "Fotos", null))
        assertTrue(db.fileDao().observeLibrarySystems(TEST_CHAT).first().isEmpty())
    }

    @Test
    fun `games come from the catalog even when a game has several files`() {
        val catalog = LibraryCatalog.parse(
            """{"jogos":[
                {"id":"psx/a","sistema":"psx","plataforma":"Playstation"},
                {"id":"psx/a","sistema":"psx"},
                {"id":"nes/b","sistema":"nes","plataforma":"Nes"}
            ]}"""
        )!!
        val summary = LibrarySummaryBuilder.build(
            listOf(
                LibrarySystemRow("1", "psx", 3, 3_000),
                LibrarySystemRow("2", "nes", 1, 10),
                LibrarySystemRow("3", "zzz", 0, 0)
            ),
            catalog
        )
        assertEquals(listOf("NES", "PlayStation 1"), summary.systems.map { it.name })
        assertEquals(listOf(1, 1), summary.systems.map { it.games })
        assertEquals(3, summary.systems.last().files)
    }

    @Test
    fun `a system the list does not have shows its files, not zero games`() {
        val catalog = LibraryCatalog.parse("""{"jogos":[{"id":"nes/b","sistema":"nes"}]}""")!!
        val summary = LibrarySummaryBuilder.build(
            listOf(LibrarySystemRow("1", "nes", 1, 10, 10), LibrarySystemRow("2", "atari2600", 5, 50, 20)),
            catalog
        )
        val atari = summary.systems.single { it.id == "atari2600" }
        assertNull(atari.games)
        assertEquals(5, atari.files)
        assertEquals(30L, summary.cloudBytes)
        assertEquals(60L, summary.totalBytes)
    }

    @Test
    fun `without a catalog games are unknown and bad json is rejected`() {
        val summary = LibrarySummaryBuilder.build(listOf(LibrarySystemRow("1", "snes", 4, 40)), null)
        assertNull(summary.systems.single().games)
        assertEquals("SNES", summary.systems.single().name)
        assertNull(LibraryCatalog.parse("not json"))
        assertNull(LibraryCatalog.parse("{}"))
    }
}
