package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.common.AppError
import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.media.MediaSourceFactory
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.util.Collections
import org.cryptomator.jfuse.api.Errno
import org.cryptomator.jfuse.api.FuseConnInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDriveSmallFilesTest {

    private val root: File = Files.createTempDirectory("vdrive-small").toFile()
    private val staging = File(root, "imports")
    private val scratch = File(root, "scratch")
    private val recordDir = File(root, "vdrive-pending")

    /** Every call the fakes receive, in order. */
    private val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val importedPaths: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val importArgs: MutableList<Triple<String, String?, String?>> =
        Collections.synchronizedList(mutableListOf())

    /** What the import of the next call returns; the last entry repeats. */
    private var importResults: List<(String) -> AppResult<DriveFile>> = listOf { path -> ok(path, "file-1") }

    /** What the staged file looked like when the import ran. */
    private val stagedAtImport: MutableList<Pair<Boolean, String>> = Collections.synchronizedList(mutableListOf())
    private var importCount = 0

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // ---- 1 --------------------------------------------------------------------------------

    @Test
    fun `recovery imports the scratch copy named in a valid record and drops the record`() {
        val rec = record("rec1", "notes.txt", "folder-9", null, "hello")
        val tmp = scratchFile("w-aaa.tmp", "hello")
        rec(rec, tmp)

        initAndWait()

        val staged = File(staging, "vdrive-rec1.txt")
        assertEquals(1, importedPaths.size)
        assertEquals(staged.absolutePath, importedPaths[0])
        assertEquals(Triple(staged.absolutePath, "folder-9", "notes.txt"), importArgs[0])
        // The bytes were on disk, under the staged name, at the moment of the import.
        assertEquals(true to "hello", stagedAtImport[0])
        assertEquals(listOf("import", "enqueue:file-1"), calls.toList())
        assertFalse(File(recordDir, "rec1.rec").exists())
        // The scratch file moved to imports instead of being deleted at init.
        assertFalse(tmp.exists())
        assertTrue(staged.exists())
    }

    // ---- 2 --------------------------------------------------------------------------------

    @Test
    fun `the replaced version goes to the trash only after the import`() {
        rec(record("rec2", "doc.txt", null, "old-1", "new"), scratchFile("w-bbb.tmp", "new"))
        importResults = listOf { path -> ok(path, "file-2", name = "doc.txt") }

        initAndWait()

        val order = calls.toList()
        assertEquals(listOf("import", "enqueue:file-2", "cancel:old-1", "trash:old-1"), order)
        assertFalse(File(recordDir, "rec2.rec").exists())
    }

    @Test
    fun `a name that came back with a suffix is renamed after the trash`() {
        rec(record("rec2b", "doc.txt", null, "old-1", "new"), scratchFile("w-bbb.tmp", "new"))
        importResults = listOf { path -> ok(path, "file-3", name = "doc (1).txt") }

        initAndWait()

        assertEquals(
            listOf("import", "enqueue:file-3", "cancel:old-1", "trash:old-1", "rename:file-3:doc.txt"),
            calls.toList()
        )
        assertFalse(File(recordDir, "rec2b.rec").exists())
    }

    @Test
    fun `no rename when the old version could not be trashed or the name is right`() {
        rec(record("rec2c", "doc.txt", null, "old-1", "new"), scratchFile("w-bbb.tmp", "new"))
        importResults = listOf { path -> ok(path, "file-4", name = "doc.txt") }

        initAndWait()

        assertFalse(calls.any { it.startsWith("rename") })
    }

    // ---- 3 --------------------------------------------------------------------------------

    @Test
    fun `running the recovery twice does not duplicate the file or its queue entry`() {
        val staged = File(staging, "vdrive-rec3.txt").also {
            staging.mkdirs()
            it.writeText("data")
        }
        val r = record("rec3", "a.txt", null, null, "data")
        importResults = listOf { path -> ok(path, "same-file") }

        r.save(recordDir)
        initAndWait()
        // The same record still on the disk (the app closed before it was removed).
        r.save(recordDir)
        initAndWait()

        assertEquals(listOf(staged.absolutePath, staged.absolutePath), importedPaths.toList())
        // Both imports saw the one staged file and resolved to the one drive entry.
        val enqueued = calls.filter { it.startsWith("enqueue") }.toSet()
        assertEquals(setOf("enqueue:same-file"), enqueued)
        assertEquals(listOf(true to "data", true to "data"), stagedAtImport.toList())
        assertEquals(1, staging.listFiles()!!.size)
        assertFalse(File(recordDir, "rec3.rec").exists())
    }

    @Test
    fun `a record with no file anywhere is removed without importing`() {
        record("rec3b", "gone.txt", null, null, "xx")
            .let { SmallRecord(it.id, it.name, null, null, it.size, 1L, File(scratch, "w-missing.tmp").absolutePath) }
            .save(recordDir)

        initAndWait()

        assertTrue(importedPaths.isEmpty())
        assertTrue(calls.isEmpty())
        assertFalse(File(recordDir, "rec3b.rec").exists())
    }

    // ---- 4 --------------------------------------------------------------------------------

    @Test
    fun `a failed import keeps the file and the record and the next try finishes it`() {
        val r = record("rec4", "big.txt", null, null, "payload")
        rec(r, scratchFile("w-ddd.tmp", "payload"))
        importResults = listOf(
            { AppResult.Failure(AppError.NetworkUnavailable) },
            { path -> ok(path, "file-5") }
        )

        initAndWait()

        val staged = File(staging, "vdrive-rec4.txt")
        assertEquals(1, importedPaths.size)
        assertTrue(staged.exists())
        assertEquals("payload", staged.readText())
        assertTrue(File(recordDir, "rec4.rec").exists())
        assertFalse(calls.any { it.startsWith("enqueue") || it.startsWith("trash") })

        // The next start picks the record up again.
        initAndWait()

        assertEquals(2, importedPaths.size)
        assertEquals(staged.absolutePath, importedPaths[1])
        assertTrue(calls.contains("enqueue:file-5"))
        assertFalse(File(recordDir, "rec4.rec").exists())
    }

    // ---- 5 --------------------------------------------------------------------------------

    @Test
    fun `an unreadable record stops init from deleting any scratch file`() {
        recordDir.mkdirs()
        File(recordDir, "junk.rec").writeText("\u0000\u0001 not a record")
        val orphan = scratchFile("w-orphan.tmp", "x")
        val seg = scratchFile("seg-orphan", "y")

        initAndWait()

        assertTrue(orphan.exists())
        assertTrue(seg.exists())
        assertTrue(File(recordDir, "junk.rec").exists())
        assertTrue(importedPaths.isEmpty())
    }

    @Test
    fun `with every record readable an unrecorded scratch file is deleted and a recorded one is kept`() {
        val kept = scratchFile("w-kept.tmp", "kept")
        // Size mismatch keeps the file where it is, so only the init-time cleanup is observed.
        record("rec5", "k.txt", null, null, "kept-but-longer").also { rec(it, kept) }
        val orphan = scratchFile("w-orphan.tmp", "x")
        val seg = scratchFile("seg-orphan", "y")

        initAndWait()

        assertFalse(orphan.exists())
        assertFalse(seg.exists())
        assertTrue(kept.exists())
    }

    // ---- 6 --------------------------------------------------------------------------------

    @Test
    fun `a record whose size differs from the file does not import and deletes nothing`() {
        val tmp = scratchFile("w-eee.tmp", "short")
        record("rec6", "m.txt", null, null, "this is longer than the file").also { rec(it, tmp) }

        initAndWait()

        assertTrue(importedPaths.isEmpty())
        assertTrue(tmp.exists())
        assertEquals("short", tmp.readText())
        assertTrue(File(recordDir, "rec6.rec").exists())
        assertTrue(staging.listFiles().orEmpty().isEmpty())
    }

    // ---- Helpers --------------------------------------------------------------------------

    private fun record(id: String, name: String, folderId: String?, replacesId: String?, content: String) =
        SmallRecord(id, name, folderId, replacesId, content.toByteArray().size.toLong(), 1L, "")

    /** Saves [r] pointing at [tmp]. */
    private fun rec(r: SmallRecord, tmp: File) {
        SmallRecord(r.id, r.name, r.folderId, r.replacesId, r.size, r.modifiedAt, tmp.absolutePath)
            .save(recordDir)
    }

    private fun scratchFile(name: String, content: String): File {
        scratch.mkdirs()
        return File(scratch, name).also { it.writeText(content) }
    }

    private fun ok(path: String, id: String, name: String? = null): AppResult<DriveFile> =
        AppResult.Success(driveFile(id, name ?: File(path).name))

    private fun driveFile(id: String, name: String) = DriveFile(
        id = id, folderId = null, name = name, sizeBytes = 0, mimeType = "text/plain",
        category = FileCategory.DOCUMENT, localPath = null, contentHash = null, chatId = null,
        messageId = null, remoteFileId = null, remoteUniqueId = null, backupState = BackupState.NONE,
        isHidden = false, isArchived = false, isFavorite = false, isEncrypted = false,
        width = null, height = null, durationMs = null, trashedAt = null,
        createdAt = 0, modifiedAt = 0, addedAt = 0
    )

    /** Builds a fresh filesystem, runs init the way jfuse would and waits for the recovery thread. */
    private fun initAndWait() {
        val fs = VirtualDriveFileSystem(
            errno = errno(),
            fileRepository = fileRepository(),
            transferRepository = transferRepository(),
            trashRepository = trashRepository(),
            mediaSourceFactory = MediaSourceFactory(
                unused<TelegramClient>(), StreamCrypto(), unused<WrappedKeyRepository>(), unused<FilePartDao>()
            ),
            stagingDir = staging,
            scratchDir = scratch
        )
        fs.init(unused<FuseConnInfo>(), null)
        val deadline = System.currentTimeMillis() + 5_000
        // A thread that has just been started can be missing from the thread dump for a moment.
        Thread.sleep(200)
        while (System.currentTimeMillis() < deadline) {
            val alive = Thread.getAllStackTraces().keys.any { it.name == "vdrive-recover" && it.isAlive }
            if (!alive) break
            Thread.sleep(20)
        }
        assertFalse(
            "recovery thread still running",
            Thread.getAllStackTraces().keys.any { it.name == "vdrive-recover" && it.isAlive }
        )
    }

    private fun fileRepository(): FileRepository = fake { name, args ->
        when (name) {
            "importLocalFile" -> {
                val path = args[0] as String
                importedPaths += path
                importArgs += Triple(path, args[1] as String?, args[2] as String?)
                val f = File(path)
                stagedAtImport += f.exists() to (if (f.exists()) f.readText() else "")
                calls += "import"
                val result = importResults[minOf(importCount, importResults.lastIndex)]
                importCount++
                result(path)
            }

            "renameFile" -> {
                calls += "rename:${args[0]}:${args[1]}"
                AppResult.Success(Unit)
            }

            else -> throw UnsupportedOperationException(name)
        }
    }

    private fun transferRepository(): TransferRepository = fake { name, args ->
        when (name) {
            "enqueueUpload" -> {
                calls += "enqueue:${args[0]}"
                AppResult.Success("job")
            }

            "cancelForFiles" -> {
                calls += "cancel:${(args[0] as List<*>).joinToString(",")}"
                Unit
            }

            else -> throw UnsupportedOperationException(name)
        }
    }

    private fun trashRepository(): TrashRepository = fake { name, args ->
        when (name) {
            "moveFilesToTrash" -> {
                calls += "trash:${(args[0] as List<*>).joinToString(",")}"
                AppResult.Success(Unit)
            }

            else -> throw UnsupportedOperationException(name)
        }
    }

    private fun errno(): Errno = unused()

    /**
     * Suspend functions arrive with the Continuation as the last argument and are answered directly,
     * which is valid because the fakes never suspend.
     */
    private inline fun <reified T : Any> fake(crossinline handler: (String, List<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            handler(method.name, args?.toList().orEmpty())
        } as T

    private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java)
    ) { _, method, _ -> throw UnsupportedOperationException(method.name) } as T
}
