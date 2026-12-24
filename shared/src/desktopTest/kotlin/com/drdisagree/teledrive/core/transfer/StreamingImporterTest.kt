package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.telegram.RemoteDocument
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramUploadEvent
import com.drdisagree.teledrive.data.local.entity.FolderEntity
import com.drdisagree.teledrive.data.remote.telegram.ManifestCodec
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.data.repository.FakeSettings
import com.drdisagree.teledrive.data.repository.FakeStoragePaths
import com.drdisagree.teledrive.data.repository.FolderPathResolver
import com.drdisagree.teledrive.data.repository.SyncHarness
import com.drdisagree.teledrive.domain.model.UserPreferences
import com.drdisagree.teledrive.testing.unused
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingImporterTest {

    private val harness = SyncHarness()
    private val database = harness.database
    private val workDir: File = Files.createTempDirectory("streaming").toFile()
    // FakeStoragePaths gives every test its own temp filesDir (the journal lives in it) and cacheDir.
    private val paths = FakeStoragePaths()
    private val key = ByteArray(32) { (it * 3).toByte() }
    private val telegram = RecordingTelegram()
    private val segments = listOf(
        Random(1).nextBytes(5_000),
        Random(2).nextBytes(4_096),
        Random(3).nextBytes(1_234)
    )
    private val whole = segments.fold(ByteArray(0)) { acc, part -> acc + part }

    @After
    fun tearDown() {
        harness.close()
        workDir.deleteRecursively()
    }

    @Test
    fun `plain copy is indexed with size hash and parts and the segments are gone`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1))
        val files = segmentFiles()
        val session = importer.begin("movie.bin", null)
        files.forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        session.finish(whole.size.toLong(), 5L) {}

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals("movie.bin", row.name)
        assertEquals(null, row.folderId)
        assertEquals(whole.size.toLong(), row.sizeBytes)
        assertEquals(sha256(whole), row.contentHash)
        assertEquals(3, row.partCount)
        assertFalse(row.isEncrypted)
        val parts = database.filePartDao().partsOf(session.fileId).sortedBy { it.partIndex }
        assertEquals(listOf(0, 1, 2), parts.map { it.partIndex })
        assertEquals(segments.map { it.size.toLong() }, parts.map { it.plainSize })
        assertTrue(files.none { it.exists() })
        assertTrue(telegram.uploads.size == 3)
        assertArrayEquals(whole, telegram.uploads.fold(ByteArray(0)) { acc, u -> acc + u.bytes })
        segments.forEachIndexed { i, s -> assertArrayEquals(s, telegram.uploads[i].bytes) }
        // Every caption was corrected with the final part count.
        telegram.uploads.forEach { upload ->
            val manifest = harness.codec.decode(telegram.editedCaptions.getValue(upload.messageId))!!
            assertEquals(3, manifest.partCount)
            assertEquals(sha256(whole), manifest.contentHash)
        }
    }

    @Test
    fun `plainOffset follows the 512 MiB part size not the segment size`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1))
        val session = importer.begin("a.bin", null)
        segmentFiles().forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        val parts = database.filePartDao().partsOf(session.fileId).sortedBy { it.partIndex }
        // Only checks what the production code promises: offsets are index * PART_SIZE.
        assertEquals(parts.indices.map { FileParts.offsetOf(it) }, parts.map { it.plainOffset })
        session.abort()
    }

    @Test
    fun `encrypted copy is not sent as plain text and decrypts back with the plain hash`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1, encryptFiles = true, keyBackupCreated = true))
        val session = importer.begin("secret.bin", null)
        segmentFiles().forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        session.finish(whole.size.toLong(), 5L) {}

        val row = database.fileDao().byId(session.fileId)!!
        assertTrue(row.isEncrypted)
        assertEquals(sha256(whole), row.contentHash)
        telegram.uploads.forEachIndexed { i, u ->
            assertFalse(u.bytes.contentEquals(segments[i]))
            assertFalse(u.bytes.size == segments[i].size && u.bytes.contentEquals(segments[i]))
        }
        val decrypted = ByteArrayOutputStream()
        telegram.uploads.forEach {
            StreamCrypto().decryptStream(key, ByteArrayInputStream(it.bytes), decrypted)
        }
        assertArrayEquals(whole, decrypted.toByteArray())
        val caption = telegram.editedCaptions.getValue(telegram.uploads[0].messageId)
        assertTrue(harness.codec.isEncryptedManifest(caption) || caption.startsWith("tde1:"))
    }

    @Test
    fun `encryption is skipped when the key backup was not created`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1, encryptFiles = true, keyBackupCreated = false))
        val session = importer.begin("open.bin", null)
        segmentFiles().forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        session.finish(whole.size.toLong(), 5L) {}

        assertFalse(database.fileDao().byId(session.fileId)!!.isEncrypted)
        assertArrayEquals(whole, telegram.uploads.fold(ByteArray(0)) { acc, u -> acc + u.bytes })
    }

    @Test
    fun `retarget before finish renames the entry and the captions`() = runBlocking {
        database.folderDao().upsert(
            FolderEntity(id = "fold", chatId = 1, parentId = null, name = "Games", createdAt = 1, modifiedAt = 1)
        )
        val importer = importer(UserPreferences(storageChatId = 1))
        val session = importer.begin("old.bin", null)
        segmentFiles().take(2).forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        session.retarget("new.bin", "fold")
        session.finish((segments[0].size + segments[1].size).toLong(), 5L) {}

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals("new.bin", row.name)
        assertEquals("fold", row.folderId)
        assertEquals(2, telegram.editedCaptions.size)
        telegram.editedCaptions.values.forEach {
            val manifest = harness.codec.decode(it)!!
            assertEquals("new.bin", manifest.name)
            assertEquals("fold", manifest.folderId)
            assertEquals("Games", manifest.folderPath)
        }
    }

    @Test
    fun `abort removes remote messages and part rows and orphans reports them before`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1))
        val session = importer.begin("cut.bin", null)
        segmentFiles().take(2).forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        val sent = telegram.uploads.map { it.messageId }

        assertEquals(setOf(session.fileId), database.filePartDao().orphans().map { it.fileId }.toSet())
        assertEquals(2, database.filePartDao().orphans().size)

        session.abort()

        assertEquals(sent.toSet(), telegram.deleted.toSet())
        assertTrue(database.filePartDao().partsOf(session.fileId).isEmpty())
        assertTrue(database.filePartDao().orphans().isEmpty())
    }

    @Test
    fun `cleanOrphans drops abandoned copies but keeps the live ones`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val dead = importer(prefs).begin("dead.bin", null)
        dead.upload(0, segmentFiles()[0], segments[0].size.toLong())
        val deadMessages = telegram.uploads.map { it.messageId }

        val fresh = importer(prefs)
        val live = fresh.begin("live.bin", null)
        live.upload(0, segmentFiles()[1], segments[1].size.toLong())
        val liveMessage = telegram.uploads.last().messageId
        assertEquals(2, database.filePartDao().orphans().size)

        fresh.cleanOrphans()

        assertTrue(database.filePartDao().partsOf(dead.fileId).isEmpty())
        assertEquals(deadMessages, telegram.deleted)
        assertEquals(1, database.filePartDao().partsOf(live.fileId).size)
        assertFalse(liveMessage in telegram.deleted)
        assertNotNull(database.filePartDao().partsOf(live.fileId).single().messageId)

        // The live one still finishes normally afterwards.
        live.finish(segments[1].size.toLong(), 5L) {}
        assertNotNull(database.fileDao().byId(live.fileId))
    }

    @Test
    fun `cleanOrphans deletes stale scratch parts but keeps indexed and live ones`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val importer = importer(prefs)
        val done = importer.begin("done.bin", null)
        done.upload(0, segmentFiles()[0], segments[0].size.toLong())
        done.finish(segments[0].size.toLong(), 5L) {}
        val live = importer.begin("live.bin", null)

        val scratch = File(paths.cacheDir, "parts").apply { mkdirs() }
        val stale = File(scratch, "ghost-id.0.part").apply { writeBytes(byteArrayOf(1)) }
        val indexed = File(scratch, "${done.fileId}.1.part").apply { writeBytes(byteArrayOf(2)) }
        val running = File(scratch, "${live.fileId}.0.part").apply { writeBytes(byteArrayOf(3)) }

        importer.cleanOrphans()

        assertFalse(stale.exists())
        assertTrue(indexed.exists())
        assertTrue(running.exists())
    }

    // ---- resuming after the app closed ----

    private val journalDir = File(paths.filesDir, "stream-journal")
    private val scratchDir = File(paths.cacheDir, "parts")

    private fun journalOf(id: String) = File(journalDir, "$id.journal")

    private fun scratchOf(id: String) =
        scratchDir.listFiles().orEmpty().filter { it.name.startsWith("$id.") }

    private fun seg(index: Int, file: File) =
        PendingSegment(index, file.absolutePath, segments[index].size.toLong())

    /**
     * A copy that sent segments 0 and 1, then closed with segment 2 still on the disk, and whose
     * app died before finishing. Returns the session and the pending segment file.
     */
    private suspend fun closedCopy(
        prefs: UserPreferences,
        name: String = "movie.bin",
        folderId: String? = null,
        replacesId: String? = null
    ): Pair<StreamingImporter.Session, File> {
        val session = importer(prefs).begin(name, folderId)
        val files = segmentFiles()
        session.upload(0, files[0], segments[0].size.toLong())
        session.upload(1, files[1], segments[1].size.toLong())
        session.markComplete(whole.size.toLong(), 5L, replacesId, listOf(seg(2, files[2])))
        return session to files[2]
    }

    private suspend fun resume(
        importer: StreamingImporter,
        beforeInsert: suspend (String?) -> Unit = {},
        onDone: (String?) -> Unit = {}
    ) = importer.resumeAll(beforeInsert, onDone)

    private fun assertNothingLeft(id: String, vararg files: File) {
        // The listing, not exists(): for some milliseconds after a rename Windows can still answer
        // that the old name exists, although it is no longer in the folder.
        assertEquals(emptyList<String>(), journalDir.list().orEmpty().filter { it.startsWith("$id.") })
        assertTrue(scratchOf(id).isEmpty())
        files.forEach { assertFalse(it.exists()) }
    }

    @Test
    fun `closed copy is finished by a new importer and the hash survives`() = runBlocking {
        database.folderDao().upsert(
            FolderEntity(id = "fold", chatId = 1, parentId = null, name = "Games", createdAt = 1, modifiedAt = 1)
        )
        val prefs = UserPreferences(storageChatId = 1)
        val (session, last) = closedCopy(prefs, "movie.bin", "fold")
        assertTrue(journalOf(session.fileId).exists())
        assertEquals(2, telegram.uploads.size)

        val done = mutableListOf<String?>()
        resume(importer(prefs), onDone = { done += it })

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals("movie.bin", row.name)
        assertEquals("fold", row.folderId)
        assertEquals(whole.size.toLong(), row.sizeBytes)
        assertEquals(sha256(whole), row.contentHash)
        assertEquals(3, row.partCount)
        assertFalse(row.isEncrypted)
        assertEquals(listOf<String?>("fold"), done)
        assertEquals(3, database.filePartDao().partsOf(session.fileId).size)
        assertEquals(3, telegram.uploads.size)
        segments.forEachIndexed { i, s -> assertArrayEquals(s, telegram.uploads[i].bytes) }
        telegram.uploads.forEach {
            val manifest = harness.codec.decode(telegram.editedCaptions.getValue(it.messageId))!!
            assertEquals(3, manifest.partCount)
            assertEquals("fold", manifest.folderId)
            assertEquals(sha256(whole), manifest.contentHash)
        }
        assertNothingLeft(session.fileId, last)
    }

    @Test
    fun `closed encrypted copy is finished by a new importer and decrypts back`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1, encryptFiles = true, keyBackupCreated = true)
        val (session, last) = closedCopy(prefs, "secret.bin")

        resume(importer(prefs))

        val row = database.fileDao().byId(session.fileId)!!
        assertTrue(row.isEncrypted)
        assertEquals(sha256(whole), row.contentHash)
        assertEquals(whole.size.toLong(), row.sizeBytes)
        assertEquals(3, row.partCount)
        assertEquals(3, telegram.uploads.size)
        val decrypted = ByteArrayOutputStream()
        telegram.uploads.forEach { StreamCrypto().decryptStream(key, ByteArrayInputStream(it.bytes), decrypted) }
        assertArrayEquals(whole, decrypted.toByteArray())
        assertNothingLeft(session.fileId, last)
    }

    @Test
    fun `a part prepared but not sent is sent once by the new importer`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val session = importer(prefs).begin("movie.bin", null)
        val files = segmentFiles()
        session.upload(0, files[0], segments[0].size.toLong())
        // The app dies while part 1 is being sent: a cancellation is not retried.
        telegram.failures = Int.MAX_VALUE
        telegram.failure = { kotlinx.coroutines.CancellationException("process killed") }
        try {
            session.upload(1, files[1], segments[1].size.toLong())
            org.junit.Assert.fail("the upload should have failed")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        telegram.failures = 0
        assertEquals(1, telegram.uploads.size)
        assertEquals(1, scratchOf(session.fileId).size)
        assertFalse(files[1].exists())
        assertEquals(1, database.filePartDao().partsOf(session.fileId).size)

        session.markComplete(whole.size.toLong(), 5L, null, listOf(seg(2, files[2])))
        resume(importer(prefs))

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals(sha256(whole), row.contentHash)
        assertEquals(3, row.partCount)
        val parts = database.filePartDao().partsOf(session.fileId).sortedBy { it.partIndex }
        assertEquals(listOf(0, 1, 2), parts.map { it.partIndex })
        assertEquals(3, telegram.uploads.size)
        assertEquals(3, telegram.uploads.map { it.messageId }.distinct().size)
        segments.forEachIndexed { i, s -> assertArrayEquals(s, telegram.uploads[i].bytes) }
        assertTrue(telegram.deleted.isEmpty())
        assertNothingLeft(session.fileId, files[2])
    }

    @Test
    fun `a closed copy keeps retrying a failing network until it works`() = runBlocking {
        val session = importer(UserPreferences(storageChatId = 1)).begin("movie.bin", null)
        val files = segmentFiles()
        session.persistent = true
        telegram.failures = 3
        val started = System.currentTimeMillis()
        session.upload(0, files[0], segments[0].size.toLong())
        println("persistent retry took ${System.currentTimeMillis() - started} ms")

        assertEquals(4, telegram.attempts)
        assertEquals(1, telegram.uploads.size)
        assertArrayEquals(segments[0], telegram.uploads[0].bytes)
        assertEquals(1, session.uploadedParts)
        assertTrue(scratchOf(session.fileId).isEmpty())
        session.abort()
    }

    @Test
    fun `an open copy gives up after the attempts and keeps the part files`() = runBlocking {
        val session = importer(UserPreferences(storageChatId = 1)).begin("movie.bin", null)
        val files = segmentFiles()
        telegram.failures = Int.MAX_VALUE
        val started = System.currentTimeMillis()
        try {
            session.upload(0, files[0], segments[0].size.toLong())
            org.junit.Assert.fail("the upload should have failed")
        } catch (e: java.io.IOException) {
            assertEquals("network down", e.message)
        }
        println("non persistent failure took ${System.currentTimeMillis() - started} ms")
        assertEquals(3, telegram.attempts)
        // The prepared file stays (and the journal knows it); nothing was indexed.
        val scratch = scratchOf(session.fileId)
        assertEquals(1, scratch.size)
        assertTrue(journalOf(session.fileId).exists())
        assertEquals(0, session.uploadedParts)
        assertTrue(database.filePartDao().partsOf(session.fileId).isEmpty())
    }

    @Test
    fun `a copy that never closed is dropped with its parts and journal`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val dead = importer(prefs).begin("dead.bin", null)
        val files = segmentFiles()
        dead.upload(0, files[0], segments[0].size.toLong())
        val sent = telegram.uploads.map { it.messageId }
        val strayScratch = File(scratchDir, "${dead.fileId}.1.part").apply { writeBytes(byteArrayOf(1, 2)) }
        assertTrue(journalOf(dead.fileId).exists())

        importer(prefs).cleanOrphans()

        assertEquals(sent, telegram.deleted)
        assertTrue(database.filePartDao().partsOf(dead.fileId).isEmpty())
        assertFalse(strayScratch.exists())
        assertNothingLeft(dead.fileId)
    }

    @Test
    fun `a copy marked incomplete again is cleaned like one that never closed`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (session, last) = closedCopy(prefs)
        val sent = telegram.uploads.map { it.messageId }
        session.markIncomplete()
        assertFalse(session.persistent)

        val fresh = importer(prefs)
        assertEquals(emptySet<String>(), fresh.protectedPaths())
        fresh.cleanOrphans()

        assertEquals(sent, telegram.deleted)
        assertTrue(database.filePartDao().partsOf(session.fileId).isEmpty())
        assertNothingLeft(session.fileId)
        // The segment file belongs to the writer, which still owns it.
        assertTrue(last.exists())
        // And a resume has nothing to do.
        resume(fresh)
        assertEquals(null, database.fileDao().byId(session.fileId))
    }

    @Test
    fun `protectedPaths lists the segments of closed copies`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (_, last) = closedCopy(prefs)
        assertEquals(setOf(last.absolutePath), importer(prefs).protectedPaths())
    }

    @Test
    fun `an unreadable journal protects everything and nothing is deleted`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (session, last) = closedCopy(prefs)
        val badId = java.util.UUID.randomUUID().toString()
        val bad = journalOf(badId).apply { writeBytes(Random(77).nextBytes(300)) }
        val badBytes = bad.readBytes()
        val badScratch = File(scratchDir, "$badId.0.part").apply { writeBytes(byteArrayOf(9, 9)) }

        val fresh = importer(prefs)
        assertEquals(null, fresh.protectedPaths())
        fresh.cleanOrphans()

        assertTrue(last.exists())
        assertTrue(journalOf(session.fileId).exists())
        assertEquals(1, scratchOf(badId).size)
        assertTrue(badScratch.exists())
        assertArrayEquals(badBytes, bad.readBytes())
        assertTrue(telegram.deleted.isEmpty())

        resume(fresh)

        assertTrue(bad.exists())
        assertArrayEquals(badBytes, bad.readBytes())
        assertTrue(badScratch.exists())
        assertTrue(telegram.deleted.isEmpty())
    }

    @Test
    fun `a closed copy with a missing or damaged segment is left alone`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (missing, missingFile) = closedCopy(prefs, "missing.bin")
        val (damaged, damagedFile) = closedCopy(prefs, "damaged.bin")
        val (good, goodFile) = closedCopy(prefs, "good.bin")
        assertTrue(missingFile.delete())
        damagedFile.writeBytes(ByteArray(10))
        val sent = telegram.uploads.size

        val done = mutableListOf<String?>()
        resume(importer(prefs), onDone = { done += it })

        assertEquals(1, done.size)
        assertEquals(null, database.fileDao().byId(missing.fileId))
        assertEquals(null, database.fileDao().byId(damaged.fileId))
        assertTrue(journalOf(missing.fileId).exists())
        assertTrue(journalOf(damaged.fileId).exists())
        assertEquals(2, database.filePartDao().partsOf(missing.fileId).size)
        assertEquals(2, database.filePartDao().partsOf(damaged.fileId).size)
        assertEquals(10, damagedFile.length())
        assertTrue(telegram.deleted.isEmpty())
        // The healthy one was finished.
        assertEquals(sha256(whole), database.fileDao().byId(good.fileId)!!.contentHash)
        assertNothingLeft(good.fileId, goodFile)
        assertEquals(sent + 1, telegram.uploads.size)
        // A later cleanOrphans does not touch the kept ones either.
        importer(prefs).cleanOrphans()
        assertTrue(journalOf(missing.fileId).exists())
        assertTrue(journalOf(damaged.fileId).exists())
        assertTrue(damagedFile.exists())
        assertTrue(telegram.deleted.isEmpty())
    }

    @Test
    fun `resume runs beforeInsert with the replaced id after every part is up and before indexing`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (session, _) = closedCopy(prefs, "movie.bin", null, replacesId = "old-id")
        val events = mutableListOf<String>()

        resume(
            importer(prefs),
            beforeInsert = { replaces ->
                events += "before:$replaces:uploads=${telegram.uploads.size}" +
                    ":parts=${database.filePartDao().partsOf(session.fileId).size}" +
                    ":indexed=${database.fileDao().byId(session.fileId) != null}"
            },
            onDone = { events += "done:$it" }
        )

        assertEquals(listOf("before:old-id:uploads=3:parts=3:indexed=false", "done:null"), events)
        assertNotNull(database.fileDao().byId(session.fileId))
    }

    private suspend fun insertEntry(id: String, name: String, size: Long) {
        database.fileDao().upsert(
            com.drdisagree.teledrive.data.local.entity.FileEntity(
                id = id, folderId = null, name = name, sizeBytes = size, mimeType = "application/octet-stream",
                category = com.drdisagree.teledrive.domain.model.FileCategory.OTHER, localPath = null,
                contentHash = null, chatId = 1, messageId = 1, remoteFileId = "r", remoteUniqueId = "u",
                backupState = com.drdisagree.teledrive.domain.model.BackupState.BACKED_UP,
                createdAt = 1, modifiedAt = 1, addedAt = 1
            )
        )
    }

    @Test
    fun `finish keeps the original name when a partial entry with the same id and name exists`() = runBlocking {
        val importer = importer(UserPreferences(storageChatId = 1))
        val session = importer.begin("movie.bin", null)
        insertEntry(session.fileId, "movie.bin", 0)
        segmentFiles().forEachIndexed { i, f -> session.upload(i, f, segments[i].size.toLong()) }
        session.finish(whole.size.toLong(), 5L) {}

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals("movie.bin", row.name)
        assertEquals(whole.size.toLong(), row.sizeBytes)
        assertEquals(sha256(whole), row.contentHash)
    }

    @Test
    fun `resume with a partial entry of the same id still finishes the copy`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (session, last) = closedCopy(prefs)
        insertEntry(session.fileId, "movie.bin", 0)

        resume(importer(prefs))

        val row = database.fileDao().byId(session.fileId)!!
        assertEquals("movie.bin", row.name)
        assertEquals(whole.size.toLong(), row.sizeBytes)
        assertEquals(sha256(whole), row.contentHash)
        assertEquals(3, row.partCount)
        assertEquals(3, telegram.uploads.size)
        assertNothingLeft(session.fileId, last)
    }

    @Test
    fun `resume with a full size entry only cleans the leftovers without sending again`() = runBlocking {
        val prefs = UserPreferences(storageChatId = 1)
        val (session, last) = closedCopy(prefs)
        insertEntry(session.fileId, "movie.bin", whole.size.toLong())
        val sent = telegram.uploads.size

        resume(importer(prefs))

        assertEquals(sent, telegram.uploads.size)
        assertEquals(whole.size.toLong(), database.fileDao().byId(session.fileId)!!.sizeBytes)
        assertNothingLeft(session.fileId, last)
    }

    private var segmentCounter = 0

    private fun segmentFiles(): List<File> = segments.map {
        File(workDir, "seg${segmentCounter++}.tmp").apply { writeBytes(it) }
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun importer(prefs: UserPreferences): StreamingImporter {
        val settings = FakeSettings(prefs)
        val keys = object : WrappedKeyRepository {
            override fun getOrCreate(name: String, sizeBytes: Int) = key
            override fun wasRecreated(name: String) = false
            override fun get(name: String) = key
            override fun exists(name: String) = true
            override fun store(name: String, key: ByteArray) = Unit
        }
        val codec = ManifestCodec(StreamCrypto(), keys)
        val dispatchers = object : DispatcherProvider {
            override val main = Dispatchers.Unconfined
            override val io = Dispatchers.IO
            override val default = Dispatchers.Default
        }
        val icons = ApkIconUploader(unused(), unused(), StreamCrypto(), unused(), unused())
        val uploader = PartUploader(
            paths, telegram, database.filePartDao(), codec, StreamCrypto(), keys,
            unused(), dispatchers, icons
        )
        val channel = ActiveChannel(settings)
        return StreamingImporter(
            uploader, telegram, database.fileDao(), database.filePartDao(), codec, settings, channel,
            FolderPathResolver(database.folderDao(), channel, database.folderTombstoneDao()), paths
        )
    }

    private class Upload(val fileName: String, val bytes: ByteArray, val messageId: Long)

    /** Keeps the exact bytes sent (FakeTelegram reads them as text, which would mangle ciphertext). */
    private class RecordingTelegram : TelegramClient by unused() {
        val uploads = mutableListOf<Upload>()
        val editedCaptions = mutableMapOf<Long, String>()
        val deleted = mutableListOf<Long>()
        private var next = 100L

        /** How many of the next upload calls throw (Int.MAX_VALUE: all of them). */
        var failures = 0
        var failure: () -> Throwable = { java.io.IOException("network down") }
        var attempts = 0

        override fun uploadDocument(
            chatId: Long,
            localPath: String,
            fileName: String,
            mimeType: String,
            caption: String,
            thumbnailPath: String?
        ): Flow<TelegramUploadEvent> {
            attempts++
            if (failures > 0) {
                if (failures != Int.MAX_VALUE) failures--
                throw failure()
            }
            val bytes = File(localPath).readBytes()
            val id = next++
            uploads += Upload(fileName, bytes, id)
            return flowOf(
                TelegramUploadEvent.Completed(
                    RemoteDocument(
                        chatId = chatId, messageId = id, remoteFileId = "r$id", uniqueFileId = "u$id",
                        fileName = fileName, mimeType = mimeType, sizeBytes = bytes.size.toLong(),
                        caption = caption, dateSeconds = 1
                    )
                )
            )
        }

        override suspend fun editCaption(chatId: Long, messageId: Long, caption: String) {
            editedCaptions[messageId] = caption
        }

        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) {
            deleted += messageIds
        }
    }
}
