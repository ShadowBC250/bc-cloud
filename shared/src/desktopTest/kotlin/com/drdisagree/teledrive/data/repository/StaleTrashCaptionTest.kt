package com.drdisagree.teledrive.data.repository

import com.drdisagree.teledrive.core.publish.PublishOutboxDrainer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Files trashed before their upload finished kept a caption that lists them as live. The device
 * that trashed them republishes those captions at start-up; the other devices then follow.
 */
class StaleTrashCaptionTest {

    private val windows = SyncHarness()
    private val bc250 = SyncHarness()
    private val files = windows.database.fileDao()

    @After
    fun tearDown() {
        windows.close()
        bc250.close()
    }

    @Test
    fun `a trashed file whose caption still lists it as live is republished at start`() =
        runBlocking {
            val liveCaption = windows.caption(manifest("old", "catalogo.json", size = 2_081))
            val trashedCaption = windows.caption(
                manifest("done", "Metroid (USA).nes", size = 131_088).copy(trashedAt = 4_000)
            )
            windows.telegram.documents = listOf(
                document(20, liveCaption, size = 2_081),
                document(21, trashedCaption, size = 131_088)
            )
            windows.newSync().fullResync()
            // The state the lost publish left behind: trashed here, live in the caption.
            files.moveToTrash(listOf("old"), 5_000)
            assertEquals(4_000L, files.byId("done")!!.trashedAt)

            // A sync alone never brings the file back, but never fixes the caption either.
            windows.newSync().fullResync()
            assertEquals(5_000L, files.byId("old")!!.trashedAt)
            assertFalse(files.byId("old")!!.pendingPublish)

            windows.newSync().syncOnStart()

            assertTrue(files.byId("old")!!.pendingPublish)
            assertFalse(files.byId("done")!!.pendingPublish)
            assertTrue(windows.scheduler.kicks > 0)

            drainer(windows).drain(isStopped = { false })

            val republished = windows.telegram.editedCaptions.getValue(20L)
            assertEquals(5_000L, windows.codec.decode(republished)!!.trashedAt)
            assertFalse(21L in windows.telegram.editedCaptions)
            assertFalse(files.byId("old")!!.pendingPublish)

            // Once published it is not queued again.
            windows.telegram.documents = listOf(
                document(20, republished, size = 2_081),
                document(21, trashedCaption, size = 131_088)
            )
            val kicks = windows.scheduler.kicks
            windows.newSync().syncOnStart()
            assertFalse(files.byId("old")!!.pendingPublish)
            assertEquals(5_000L, files.byId("old")!!.trashedAt)
            assertEquals(kicks, windows.scheduler.kicks)
        }

    @Test
    fun `another device moves the file to its trash when the corrected caption arrives`() =
        runBlocking {
            val liveCaption = bc250.caption(manifest("old", "catalogo.json", size = 2_081))
            bc250.telegram.documents = listOf(document(20, liveCaption, size = 2_081))
            bc250.newSync().fullResync()
            val other = bc250.database.fileDao()
            assertNull(other.byId("old")!!.trashedAt)

            val corrected = bc250.caption(
                manifest("old", "catalogo.json", size = 2_081).copy(trashedAt = 5_000)
            )
            bc250.telegram.documents = listOf(document(20, corrected, size = 2_081))
            bc250.newSync().fullResync()

            val row = other.byId("old")!!
            assertEquals(5_000L, row.trashedAt)
            assertNull(row.folderId)
            assertFalse("following another device is never published back", row.pendingPublish)
        }

    private fun drainer(harness: SyncHarness) = PublishOutboxDrainer(
        fileDao = harness.database.fileDao(),
        folderDao = harness.database.folderDao(),
        pendingDeleteDao = harness.database.pendingDeleteDao(),
        telegramClient = harness.telegram,
        manifestPublisher = FileManifestPublisher(
            harness.telegram, harness.codec, harness.folderPaths, harness.database.filePartDao()
        ),
        folderStateSynchronizer = harness.folderState,
        tombstoneDao = harness.database.folderTombstoneDao(),
        database = harness.database
    )
}
