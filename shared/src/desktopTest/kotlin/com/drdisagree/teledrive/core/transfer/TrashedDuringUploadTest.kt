package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.FileImporter
import com.drdisagree.teledrive.core.media.MediaPart
import com.drdisagree.teledrive.core.media.ThumbnailStore
import com.drdisagree.teledrive.core.publish.PublishOutboxDrainer
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramUploadEvent
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.data.local.entity.TransferEntity
import com.drdisagree.teledrive.data.repository.FileManifestPublisher
import com.drdisagree.teledrive.data.repository.SyncHarness
import com.drdisagree.teledrive.data.repository.TEST_CHAT
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.model.TransferState
import com.drdisagree.teledrive.domain.model.TransferType
import com.drdisagree.teledrive.testing.unused
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A replaced version goes to the trash as soon as the new one is indexed, often before its own
 * upload has finished. Its caption must still end up saying it is in the trash, or every other
 * device lists it as a live file.
 */
class TrashedDuringUploadTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val files = database.fileDao()
    private val workDir: File = Files.createTempDirectory("trashed-upload").toFile()
    private val source = File(workDir, "catalogo.json").apply { writeText("{\"jogos\":[]}") }
    private val captions = mutableListOf<String>()
    private var duringUpload: suspend () -> Unit = {}

    @After
    fun tearDown() {
        harness.close()
        workDir.deleteRecursively()
    }

    @Test
    fun `a file trashed before its upload starts is uploaded with a trashed caption`() =
        runBlocking {
            record()
            trash()

            assertEquals(TransferOutcome.Completed, executor().execute(transfer()))

            val sent = harness.codec.decode(captions.single())!!
            assertEquals(TRASHED_AT, sent.trashedAt)
            assertEquals("games", sent.folderId)
            val row = files.byId("f1")!!
            assertEquals(TRASHED_AT, row.trashedAt)
            assertNull(row.folderId)
        }

    @Test
    fun `a file trashed while it uploads has its caption corrected afterwards`() =
        runBlocking {
            record()
            duringUpload = { trash() }

            assertEquals(TransferOutcome.Completed, executor().execute(transfer()))

            val row = files.byId("f1")!!
            assertTrue("the trash must be published once the message exists", row.pendingPublish)
            assertTrue(harness.scheduler.kicks > 0)

            drainer().drain(isStopped = { false })

            val published = harness.codec.decode(
                harness.telegram.editedCaptions.getValue(row.messageId!!)
            )!!
            assertEquals(TRASHED_AT, published.trashedAt)
            assertEquals("games", published.folderId)
            assertFalse(files.byId("f1")!!.pendingPublish)
        }

    /** What the trash does, followed by the outbox running while the file has no message yet. */
    private suspend fun trash() {
        files.moveToTrash(listOf("f1"), TRASHED_AT)
        files.markPendingPublish(listOf("f1"))
        drainer().drain(isStopped = { false })
    }

    private suspend fun record() {
        database.folderDao().upsert(
            FolderEntity(
                id = "games", chatId = TEST_CHAT, parentId = null, name = "Jogos",
                createdAt = 1, modifiedAt = 1, changedAt = 1
            )
        )
        files.upsert(
            FileEntity(
                id = "f1",
                folderId = "games",
                name = "catalogo.json",
                sizeBytes = source.length(),
                mimeType = "application/json",
                category = FileCategory.DOCUMENT,
                localPath = source.absolutePath,
                contentHash = null,
                chatId = TEST_CHAT,
                messageId = null,
                remoteFileId = null,
                remoteUniqueId = null,
                backupState = BackupState.QUEUED,
                createdAt = 1,
                modifiedAt = 1,
                addedAt = 1
            )
        )
        database.transferDao().upsert(
            TransferEntity(
                id = "t1",
                type = TransferType.UPLOAD,
                fileId = "f1",
                displayName = "catalogo.json",
                localPath = null,
                chatId = TEST_CHAT,
                messageId = null,
                remoteFileId = null,
                sizeBytes = source.length(),
                state = TransferState.RUNNING,
                createdAt = 1,
                updatedAt = 1
            )
        )
    }

    private suspend fun transfer() = database.transferDao().byId("t1")!!

    private fun drainer() = PublishOutboxDrainer(
        fileDao = files,
        folderDao = database.folderDao(),
        pendingDeleteDao = database.pendingDeleteDao(),
        telegramClient = harness.telegram,
        manifestPublisher = FileManifestPublisher(
            harness.telegram, harness.codec, harness.folderPaths, database.filePartDao()
        ),
        folderStateSynchronizer = harness.folderState,
        tombstoneDao = database.folderTombstoneDao(),
        database = database
    )

    private fun executor(): TransferExecutor {
        val fake = harness.telegram
        val telegram = object : TelegramClient by fake {
            override fun uploadDocument(
                chatId: Long,
                localPath: String,
                fileName: String,
                mimeType: String,
                caption: String,
                thumbnailPath: String?
            ): Flow<TelegramUploadEvent> = flow {
                captions += caption
                duringUpload()
                emitAll(fake.uploadDocument(chatId, localPath, fileName, mimeType, caption, thumbnailPath))
            }
        }
        val thumbnails = object : ThumbnailStore {
            override suspend fun thumbnailBytes(fileId: String): ByteArray? = null
            override suspend fun uploadThumbnailFile(fileId: String): File? = null
            override suspend fun storeFromDecrypted(fileId: String, plain: File) = Unit
            override suspend fun storeFromStream(
                fileId: String,
                parts: List<MediaPart>,
                encrypted: Boolean
            ) = Unit
        }
        val importer = object : FileImporter by unused() {
            override fun isStaged(path: String) = false
        }
        val paths = object : AppStoragePaths by unused() {
            override val filesDir: File = workDir
            override val cacheDir: File = workDir
        }
        val dispatchers = object : DispatcherProvider {
            override val main = Dispatchers.Unconfined
            override val io = Dispatchers.IO
            override val default = Dispatchers.Default
        }
        val icons = ApkIconUploader(unused(), unused(), StreamCrypto(), unused(), unused())
        return TransferExecutor(
            messages = namedErrorMessages(),
            storagePaths = paths,
            telegramClient = telegram,
            transferDao = database.transferDao(),
            fileDao = files,
            backupDao = database.backupDao(),
            manifestCodec = harness.codec,
            folderPathResolver = harness.folderPaths,
            thumbnailStore = thumbnails,
            streamCrypto = StreamCrypto(),
            wrappedKeyRepository = unused(),
            downloadWriter = unused(),
            fileImporter = importer,
            settingsRepository = harness.settings,
            filePartDao = database.filePartDao(),
            partUploader = PartUploader(
                paths, telegram, database.filePartDao(), harness.codec, StreamCrypto(), unused(),
                thumbnails, dispatchers, icons
            ),
            partDownloader = PartDownloader(
                telegram, database.filePartDao(), StreamCrypto(), unused(), dispatchers
            ),
            apkIconUploader = icons,
            localCopyDeleter = unused(),
            uploadVerifier = UploadVerifier(telegram, StreamCrypto(), unused()),
            publishScheduler = harness.scheduler
        )
    }

    private companion object {
        const val TRASHED_AT = 5_000L
    }
}
