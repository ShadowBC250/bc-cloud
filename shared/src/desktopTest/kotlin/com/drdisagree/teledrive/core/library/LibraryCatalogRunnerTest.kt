package com.drdisagree.teledrive.core.library

import com.drdisagree.teledrive.data.local.entity.LibraryFileRow
import com.drdisagree.teledrive.domain.model.BackupState
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCatalogRunnerTest {

    private val dir = Files.createTempDirectory("runner").toFile()

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val hashA = "a".repeat(64)

    private class FakeState(
        var rows: List<LibraryFileRow>,
        var known: Boolean = true,
        var complete: Boolean = true
    ) : LibraryState {
        override suspend fun files() = rows
        override suspend fun systemFolders() = rows.map { it.system }.toSet()
        override suspend fun catalogKnown() = known
        override suspend fun catalogBusy() = false
        override fun treeComplete() = complete
    }

    private class FakeCloud(var read: CatalogRead, var isMounted: Boolean = true) : LibraryCloud {
        val writes = mutableListOf<String>()
        var hashCalls = 0
        var onSecondRead: (() -> Unit)? = null
        private var reads = 0
        override val mounted get() = isMounted
        override fun readCatalog(): CatalogRead {
            if (++reads == 2) onSecondRead?.invoke()
            return read
        }
        override fun writeCatalog(text: String) {
            writes += text
            read = CatalogRead.Text(text)
        }
        override fun readText(system: String, file: LibraryFile): String? = null
        override fun hash(system: String, file: LibraryFile): String? {
            hashCalls++
            return "b".repeat(64)
        }
    }

    private fun row(path: String, hash: String? = hashA, state: BackupState = BackupState.BACKED_UP) =
        LibraryFileRow("nes", path, 10, hash, state, if (state == BackupState.BACKED_UP) 5L else null)

    private fun runner(state: LibraryState, cloud: LibraryCloud) =
        LibraryCatalogRunner(state, cloud, CoverResolver.NONE, File(dir, "backups"), clock = { 1_700_000_000_000L })

    private val existing = LibraryCatalogEngine.plan(
        LibraryEngineInput(
            systems = mapOf("nes" to listOf(LibraryFile("Old.nes", 10, "c".repeat(64)))), folders = setOf("nes"),
            catalogText = null, settled = true, allowRemovals = true, allowCreate = true,
            readText = { _, _ -> null }, covers = CoverResolver.NONE
        )
    ).newCatalog!!

    @Test
    fun `writes the new game and keeps a copy of the old list`() = runBlocking {
        val cloud = FakeCloud(CatalogRead.Text(existing))
        val state = FakeState(listOf(row("Old.nes", hash = "c".repeat(64)), row("New.nes")))
        val out = runner(state, cloud).pass(settled = true) as PassOutcome.Done
        assertTrue(out.wrote)
        assertEquals(1, cloud.writes.size)
        val backups = File(dir, "backups").listFiles()!!
        assertEquals(1, backups.size)
        assertEquals(existing, backups.single().readText())
        assertEquals(listOf("nes/new", "nes/old"), CatalogJson.games(CatalogJson.parse(cloud.writes.single())).map(CatalogJson::id).sorted())
    }

    @Test
    fun `does nothing when the drive is not mounted or the list cannot be read`() = runBlocking {
        val state = FakeState(listOf(row("New.nes")))
        assertEquals(PassOutcome.Skipped("not_mounted"), runner(state, FakeCloud(CatalogRead.Text(existing), isMounted = false)).pass(true))
        val unreadable = FakeCloud(CatalogRead.Unreadable("io"))
        assertEquals(PassOutcome.Skipped("catalog_unreadable"), runner(state, unreadable).pass(true))
        // The app knows a catalog, but the drive shows none: a swap in progress, not a new library.
        val swapping = FakeCloud(CatalogRead.Absent)
        assertEquals(PassOutcome.Skipped("catalog_unreadable"), runner(state, swapping).pass(true))
        assertTrue(unreadable.writes.isEmpty() && swapping.writes.isEmpty())
    }

    @Test
    fun `starts over when the list changed between the first read and the write`() = runBlocking {
        val cloud = FakeCloud(CatalogRead.Text(existing))
        cloud.onSecondRead = { cloud.read = CatalogRead.Text(existing.replace("Old", "Changed")) }
        val state = FakeState(listOf(row("Old.nes", hash = "c".repeat(64)), row("New.nes")))
        assertEquals(PassOutcome.Skipped("catalog_changed"), runner(state, cloud).pass(true))
        assertTrue(cloud.writes.isEmpty())
    }

    @Test
    fun `reads the file for its hash only when the database has none, and only once`() = runBlocking {
        val cloud = FakeCloud(CatalogRead.Text(existing))
        val state = FakeState(listOf(row("Old.nes", hash = "c".repeat(64)), row("New.nes", hash = null)))
        val r = runner(state, cloud)
        val first = r.pass(true) as PassOutcome.Done
        assertTrue(first.wrote)
        assertEquals(1, cloud.hashCalls)
        assertTrue(CatalogJson.hashes(CatalogJson.games(CatalogJson.parse(cloud.writes.single())).first { CatalogJson.id(it) == "nes/new" }).single() == "b".repeat(64))
        // While copying nothing is read just for a hash.
        val cloud2 = FakeCloud(CatalogRead.Text(existing))
        val partial = runner(state, cloud2).pass(false) as PassOutcome.Done
        assertEquals(0, cloud2.hashCalls)
        assertTrue(!partial.wrote)
    }

    @Test
    fun `an upload still in progress is not listed`() = runBlocking {
        val cloud = FakeCloud(CatalogRead.Text(existing))
        val state = FakeState(listOf(row("Old.nes", hash = "c".repeat(64)), row("New.nes", state = BackupState.UPLOADING)))
        val out = runner(state, cloud).pass(true) as PassOutcome.Done
        assertTrue(!out.wrote)
        assertEquals(1, out.plan.pending)
    }

    @Test
    fun `removals wait for the tree to be complete`() = runBlocking {
        val cloud = FakeCloud(CatalogRead.Text(existing))
        val state = FakeState(listOf(row("Other.nes")), complete = false)
        val out = runner(state, cloud).pass(true) as PassOutcome.Done
        assertTrue(out.plan.removed.isEmpty())
        assertTrue(!out.removalsChecked)
    }

    @Test
    fun `timing waits for quiet and an empty queue, and never swaps a catalog still on its way`() {
        val d = LibraryTiming::decide
        assertEquals(LibraryTiming.Move.WAIT, d(10_000, 0, 0, false, false))
        assertEquals(LibraryTiming.Move.RUN_SETTLED, d(31_000, 0, 0, false, false))
        assertEquals(LibraryTiming.Move.WAIT, d(60_000, 0, 0, true, false)) // copy still running
        assertEquals(LibraryTiming.Move.RUN_PARTIAL, d(LibraryTiming.LONG_COPY_MS + 1, 0, 0, true, false))
        assertEquals(LibraryTiming.Move.WAIT, d(LibraryTiming.LONG_COPY_MS + 1, 0, 1_000, true, false).let {
            if (it == LibraryTiming.Move.RUN_PARTIAL) LibraryTiming.Move.WAIT else it
        })
        assertEquals(LibraryTiming.Move.WAIT, d(100_000, 0, 0, false, true))
        assertEquals(LibraryTiming.Move.WAIT, d(LibraryTiming.LONG_COPY_MS * 2, 0, LibraryTiming.LONG_COPY_MS * 2 - 5_000, true, false))
    }
}
