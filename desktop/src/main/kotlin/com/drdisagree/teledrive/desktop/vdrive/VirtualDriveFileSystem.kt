package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.common.AppResult
import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.media.BufferedMediaByteSource
import com.drdisagree.teledrive.core.media.MediaByteSource
import com.drdisagree.teledrive.core.media.MediaSourceFactory
import com.drdisagree.teledrive.core.media.StreamStalledException
import com.drdisagree.teledrive.core.transfer.FileParts
import com.drdisagree.teledrive.core.transfer.StreamTransferTracker
import com.drdisagree.teledrive.core.transfer.StreamingImporter
import com.drdisagree.teledrive.core.transfer.fsyncFile
import com.drdisagree.teledrive.domain.model.DriveFile
import com.drdisagree.teledrive.domain.model.DriveFolder
import com.drdisagree.teledrive.domain.model.FileQuerySpec
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.cryptomator.jfuse.api.DirFiller
import org.cryptomator.jfuse.api.Errno
import org.cryptomator.jfuse.api.FileInfo
import org.cryptomator.jfuse.api.FuseConfig
import org.cryptomator.jfuse.api.FuseConnInfo
import org.cryptomator.jfuse.api.FuseOperations
import org.cryptomator.jfuse.api.Stat
import org.cryptomator.jfuse.api.Statvfs
import org.cryptomator.jfuse.api.TimeSpec

/**
 * Presents the active TeleDrive drive as a mounted filesystem (WinFsp on Windows, FUSE on Linux).
 *
 * Reads come from the local copy when there is one and otherwise stream from Telegram through the
 * same byte sources the media player uses, so split and encrypted files read transparently.
 * Writes land in a scratch file; when the last handle closes, the file is imported into the drive
 * and queued for upload exactly like a file added from the app. Deletes go to the TeleDrive trash.
 *
 * A file that has been created but is still empty stays a local placeholder, because Explorer's
 * "New > Text document" creates an empty file and renames it before anything is written.
 */
class VirtualDriveFileSystem(
    private val errno: Errno,
    private val fileRepository: FileRepository,
    private val transferRepository: TransferRepository,
    private val trashRepository: TrashRepository,
    private val mediaSourceFactory: MediaSourceFactory,
    private val stagingDir: File,
    private val scratchDir: File,
    private val streamingImporter: StreamingImporter? = null,
    private val transferTracker: StreamTransferTracker? = null
) : FuseOperations {

    /** Runs the uploads of copies that are sent while they are still being written. */
    private val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class Listing(
        val folders: List<DriveFolder>,
        val files: List<DriveFile>,
        val loadedAt: Long
    )

    private sealed interface Node {
        data object Root : Node
        data class Folder(val folder: DriveFolder) : Node
        data class RemoteFile(val file: DriveFile) : Node
        data class Pending(val pending: PendingFile) : Node
    }

    /** A file being written through the drive that is not in the TeleDrive index yet. */
    private class PendingFile(
        @Volatile var path: String,
        @Volatile var folderId: String?,
        @Volatile var name: String,
        /** The bytes on disk: the scratch file, then the staged copy while it is committed. */
        @Volatile var temp: File,
        /** The indexed file this one replaces once it is committed. */
        @Volatile var replacesId: String?
    ) {
        /**
         * Set while the file is being imported. It stays listed until the import lands in the
         * index, so a program checking right after closing it never sees it vanish.
         */
        @Volatile var committing = false
        @Volatile var dirty = false
        @Volatile var modifiedAt = System.currentTimeMillis()
        val createdAt = System.currentTimeMillis()
        var openHandles = 0

        /** Written from scratch (created or truncated to zero), so it may be sent in parts. */
        @Volatile var streamable = false

        /** Names this copy's durable record and its staged file. */
        val recId: String = UUID.randomUUID().toString()

        /** A record of this copy is on the disk: it can be finished after a crash. */
        @Volatile var recorded = false

        /** The full size the copy announced before writing, or 0. */
        @Volatile var announced = 0L
        val coverage = Coverage()
        @Volatile var stream: SegmentedWriter? = null

        fun size(): Long = stream?.size ?: temp.length()

        /** Drops the local bytes, and what already went up if the copy was sent in parts. */
        fun discard() {
            recorded = false
            val writer = stream
            if (writer != null) writer.abort() else temp.delete()
        }
    }

    private sealed class Handle {
        class Read(@Volatile var file: DriveFile) : Handle() {
            var local: RandomAccessFile? = null
            var remote: MediaByteSource? = null

            /** A source reads one range at a time; reads of other files do not wait for this one. */
            val remoteLock = Mutex()
        }

        class Write(val pending: PendingFile, val raf: RandomAccessFile) : Handle() {
            /** Once the copy is sent in segments this handle's file is not used; free it for deletion. */
            fun releaseRaf() = runCatching { raf.close() }
        }

        class LocalRead(val raf: RandomAccessFile) : Handle()
    }

    private val recordDir = File(stagingDir.parentFile, "vdrive-pending")

    private val listings = ConcurrentHashMap<String, Listing>()
    private val listingGeneration = AtomicLong()
    private val pending = ConcurrentHashMap<String, PendingFile>()
    private val handles = ConcurrentHashMap<Long, Handle>()
    private val nextHandle = AtomicLong(1)

    override fun errno(): Errno = errno

    override fun supportedOperations(): Set<FuseOperations.Operation> = setOf(
        FuseOperations.Operation.INIT,
        FuseOperations.Operation.GET_ATTR,
        FuseOperations.Operation.OPEN_DIR,
        FuseOperations.Operation.READ_DIR,
        FuseOperations.Operation.RELEASE_DIR,
        FuseOperations.Operation.OPEN,
        FuseOperations.Operation.CREATE,
        FuseOperations.Operation.READ,
        FuseOperations.Operation.WRITE,
        FuseOperations.Operation.TRUNCATE,
        FuseOperations.Operation.FLUSH,
        FuseOperations.Operation.FSYNC,
        FuseOperations.Operation.RELEASE,
        FuseOperations.Operation.MKDIR,
        FuseOperations.Operation.RMDIR,
        FuseOperations.Operation.UNLINK,
        FuseOperations.Operation.RENAME,
        FuseOperations.Operation.STATFS,
        FuseOperations.Operation.UTIMENS,
        FuseOperations.Operation.CHMOD,
        FuseOperations.Operation.CHOWN,
        FuseOperations.Operation.ACCESS
    )

    override fun init(conn: FuseConnInfo, cfg: FuseConfig?) {
        scratchDir.mkdirs()
        stagingDir.mkdirs()
        // Nothing is open yet, so any scratch file left by an earlier run is garbage, except the
        // segments of copies that closed and are finished from their journal. If a journal cannot
        // be read, nothing is deleted.
        val importer = streamingImporter
        val records = SmallRecord.files(recordDir).map { SmallRecord.load(it) }
        val keep: Set<String>? = if (records.any { it == null }) null else {
            val streamed = if (importer == null) emptySet() else importer.protectedPaths()
            streamed?.plus(records.filterNotNull().map { File(it.tmpPath).absolutePath })
        }
        if (keep != null) {
            scratchDir.listFiles { f -> f.name.startsWith("seg-") || f.name.startsWith("w-") }
                ?.filter { it.absolutePath !in keep }
                ?.forEach { it.delete() }
        }
        Thread({
            runBlocking {
                runCatching { recoverSmall(records.filterNotNull()) }
                    .onFailure { e -> SafeLog.w(TAG, "recovering copies failed", e) }
            }
        }, "vdrive-recover").apply {
            isDaemon = true
            start()
        }
        importer?.let {
            Thread({
                runBlocking {
                    runCatching { it.cleanOrphans() }
                        .onFailure { e -> SafeLog.w(TAG, "orphan cleanup failed", e) }
                    runCatching {
                        it.resumeAll(
                            beforeInsert = { replacesId -> replacesId?.let { id -> trash(id) } },
                            onDone = { folderId -> invalidate(folderId) }
                        )
                    }.onFailure { e -> SafeLog.w(TAG, "resuming copies failed", e) }
                }
            }, "vdrive-resume").apply {
                isDaemon = true
                start()
            }
        }
    }

    // ---- Metadata -------------------------------------------------------------------------

    override fun getattr(path: String, stat: Stat, fi: FileInfo?): Int = guard("getattr", path) {
        when (val node = resolve(path)) {
            null -> -errno.enoent()
            Node.Root -> {
                fillDir(stat, System.currentTimeMillis(), System.currentTimeMillis())
                0
            }

            is Node.Folder -> {
                fillDir(stat, node.folder.modifiedAt, node.folder.createdAt)
                0
            }

            is Node.RemoteFile -> {
                fillFile(stat, node.file.sizeBytes, node.file.modifiedAt, node.file.createdAt)
                0
            }

            is Node.Pending -> {
                val p = node.pending
                fillFile(stat, p.size(), p.modifiedAt, p.createdAt)
                0
            }
        }
    }

    override fun opendir(path: String, fi: FileInfo): Int = guard("opendir", path) {
        when (resolve(path)) {
            null -> -errno.enoent()
            Node.Root, is Node.Folder -> 0
            else -> -errno.enotdir()
        }
    }

    override fun readdir(
        path: String,
        filler: DirFiller,
        offset: Long,
        fi: FileInfo,
        flags: Int
    ): Int = guard("readdir", path) {
        val folderId = when (val node = resolve(path)) {
            Node.Root -> null
            is Node.Folder -> node.folder.id
            null -> return@guard -errno.enoent()
            else -> return@guard -errno.enotdir()
        }
        val listing = listing(folderId)
        filler.fill(".")
        filler.fill("..")
        val seen = HashSet<String>()
        listing.folders.forEach { folder ->
            if (seen.add(folder.name.lowercase())) {
                filler.fill(folder.name) { fillDir(it, folder.modifiedAt, folder.createdAt) }
            }
        }
        val shadowed = pending.values.mapNotNullTo(HashSet()) { it.replacesId }
        listing.files.forEach { file ->
            if (file.id !in shadowed && seen.add(file.name.lowercase())) {
                filler.fill(file.name) {
                    fillFile(it, file.sizeBytes, file.modifiedAt, file.createdAt)
                }
            }
        }
        pending.values.filter { it.folderId == folderId }.forEach { p ->
            if (seen.add(p.name.lowercase())) {
                filler.fill(p.name) { fillFile(it, p.size(), p.modifiedAt, p.createdAt) }
            }
        }
        0
    }

    override fun statfs(path: String, statvfs: Statvfs): Int {
        statvfs.setBsize(BLOCK_SIZE)
        statvfs.setFrsize(BLOCK_SIZE)
        statvfs.setBlocks(REPORTED_CAPACITY / BLOCK_SIZE)
        statvfs.setBfree(REPORTED_CAPACITY / BLOCK_SIZE)
        statvfs.setBavail(REPORTED_CAPACITY / BLOCK_SIZE)
        statvfs.setNameMax(255)
        return 0
    }

    override fun access(path: String, mask: Int): Int =
        if (resolve(path) == null) -errno.enoent() else 0

    override fun utimens(path: String, atime: TimeSpec, mtime: TimeSpec, fi: FileInfo?): Int = 0

    override fun chmod(path: String, mode: Int, fi: FileInfo?): Int = 0

    override fun chown(path: String, uid: Int, gid: Int, fi: FileInfo?): Int = 0

    // ---- File contents --------------------------------------------------------------------

    override fun open(path: String, fi: FileInfo): Int = guard("open", path) {
        val flags = fi.openFlags
        val writing = StandardOpenOption.WRITE in flags || StandardOpenOption.APPEND in flags
        val truncate = StandardOpenOption.TRUNCATE_EXISTING in flags
        when (val node = resolve(path)) {
            null -> -errno.enoent()
            Node.Root, is Node.Folder -> -errno.eisdir()
            is Node.Pending -> {
                val p = node.pending
                when {
                    // Being handed to the upload queue: readable, but no longer writable.
                    p.committing && writing -> return@guard -errno.eacces()
                    p.committing && p.stream != null -> return@guard -errno.eacces()
                    p.committing -> fi.fh = register(Handle.LocalRead(openRaf(p.temp, "r")))
                    else -> openWrite(fi, p, truncate)
                }
                0
            }

            is Node.RemoteFile -> {
                if (writing) {
                    val p = materialize(path, node.file, copyContent = !truncate)
                    openWrite(fi, p, truncate)
                } else {
                    val handle = Handle.Read(node.file)
                    fi.fh = register(handle)
                }
                0
            }
        }
    }

    override fun create(path: String, mode: Int, fi: FileInfo): Int = guard("create", path) {
        val (parentId, name) = parentOf(path) ?: return@guard -errno.enoent()
        val existing = resolve(path)
        if (existing is Node.Folder) return@guard -errno.eisdir()
        val p = when (existing) {
            is Node.Pending -> existing.pending
            is Node.RemoteFile -> materialize(path, existing.file, copyContent = false)
            else -> PendingFile(path, parentId, name, newScratchFile(), replacesId = null)
                .also { pending[key(path)] = it }
        }
        openWrite(fi, p, truncate = true)
        p.dirty = true
        0
    }

    override fun read(
        path: String,
        buf: ByteBuffer,
        count: Long,
        offset: Long,
        fi: FileInfo
    ): Int = guard("read", path) {
        when (val handle = handles[fi.fh]) {
            null -> -errno.ebadf()
            is Handle.Write -> {
                val bytes = handle.pending.stream?.read(offset, count)
                    ?: readRaf(handle.raf, offset, count)
                buf.put(bytes)
                bytes.size
            }

            is Handle.Read -> {
                val bytes = readFile(handle, offset, count)
                buf.put(bytes)
                bytes.size
            }

            is Handle.LocalRead -> {
                val bytes = readRaf(handle.raf, offset, count)
                buf.put(bytes)
                bytes.size
            }
        }
    }

    override fun write(
        path: String,
        buf: ByteBuffer,
        count: Long,
        offset: Long,
        fi: FileInfo
    ): Int = guard("write", path) {
        val handle = handles[fi.fh] as? Handle.Write ?: return@guard -errno.ebadf()
        val bytes = ByteArray(count.toInt())
        buf.get(bytes)
        val p = handle.pending
        val writer = p.stream ?: startStreamingIf(p, offset + bytes.size)
        if (writer != null) {
            handle.releaseRaf()
            writer.write(offset, bytes)
        } else {
            unrecord(p)
            synchronized(handle.raf) {
                handle.raf.seek(offset)
                handle.raf.write(bytes)
            }
            p.coverage.add(offset, offset + bytes.size)
            // The write that completes the announced size makes the copy durable before it
            // returns: a move deletes its source right after the last write, not after a flush.
            val total = p.announced
            if (total > 0 && !p.recorded && p.coverage.covers(0, total) && handle.raf.length() == total) {
                synchronized(handle.raf) { handle.raf.fd.sync() }
                record(p)
            }
        }
        handle.pending.dirty = true
        handle.pending.modifiedAt = System.currentTimeMillis()
        bytes.size
    }

    override fun truncate(path: String, size: Long, fi: FileInfo?): Int = guard("truncate", path) {
        val handle = fi?.let { handles[it.fh] } as? Handle.Write
        if (handle != null) {
            val p = handle.pending
            // Overwriting an existing file arrives as a truncate to zero rather than an open
            // with the truncate flag; it starts a copy from scratch just the same.
            if (size == 0L && p.stream == null) {
                p.coverage.clear()
                p.streamable = true
            }
            val writer = p.stream ?: startStreamingIf(p, size)
            if (writer != null) {
                writer.truncate(size)
            } else {
                unrecord(p)
                synchronized(handle.raf) { handle.raf.setLength(size) }
                if (size > 0) p.announced = size
            }
            p.dirty = true
            return@guard 0
        }
        when (val node = resolve(path)) {
            null -> -errno.enoent()
            Node.Root, is Node.Folder -> -errno.eisdir()
            is Node.Pending -> {
                if (node.pending.committing) return@guard -errno.eacces()
                node.pending.stream?.let { it.truncate(size); node.pending.dirty = true; return@guard 0 }
                openRaf(node.pending.temp, "rw").use { it.setLength(size) }
                node.pending.dirty = true
                commitIfIdle(node.pending)
                0
            }

            is Node.RemoteFile -> {
                if (size == node.file.sizeBytes) return@guard 0
                val p = materialize(path, node.file, copyContent = size > 0)
                openRaf(p.temp, "rw").use { it.setLength(size) }
                p.dirty = true
                commitIfIdle(p)
                0
            }
        }
    }

    /**
     * The copy is whole and closing: have its remaining bytes and journal on the disk before the
     * caller is told it is done, so a move that deletes its source right after cannot lose it.
     */
    override fun flush(path: String, fi: FileInfo): Int = guard("flush", path) {
        val handle = handles[fi.fh] as? Handle.Write ?: return@guard 0
        persistStream(handle.pending)
        0
    }

    private fun persistStream(p: PendingFile) {
        if (p.committing) return
        val writer = p.stream
        if (writer != null) {
            writer.persist(p.modifiedAt, p.replacesId)
            return
        }
        persistSmall(p)
    }

    private fun persistSmall(p: PendingFile) {
        if (p.recorded || !p.dirty || p.temp.length() == 0L) return
        fsyncFile(p.temp)
        record(p)
    }

    private fun record(p: PendingFile) {
        SmallRecord(
            p.recId, p.name, p.folderId, p.replacesId, p.temp.length(), p.modifiedAt,
            p.temp.absolutePath
        ).save(recordDir)
        p.recorded = true
    }

    /** More was written, or the copy was dropped: its record no longer describes it. */
    private fun unrecord(p: PendingFile) {
        if (!p.recorded) return
        p.recorded = false
        SmallRecord.delete(recordDir, p.recId)
    }

    override fun fsync(path: String, datasync: Int, fi: FileInfo): Int = 0

    override fun release(path: String, fi: FileInfo): Int = guard("release", path) {
        when (val handle = handles.remove(fi.fh)) {
            is Handle.Read -> {
                runCatching { handle.local?.close() }
                runCatching { handle.remote?.close() }
            }

            is Handle.LocalRead -> runCatching { handle.raf.close() }

            is Handle.Write -> {
                runCatching { handle.raf.close() }
                val p = handle.pending
                val last = synchronized(p) { --p.openHandles == 0 }
                if (last) {
                    runCatching { persistStream(p) }
                        .onFailure { SafeLog.e(TAG, "could not make ${p.name} durable", it) }
                }
                commitIfIdle(p)
            }

            null -> Unit
        }
        0
    }

    // ---- Namespace changes ----------------------------------------------------------------

    override fun mkdir(path: String, mode: Int): Int = guard("mkdir", path) {
        val (parentId, name) = parentOf(path) ?: return@guard -errno.enoent()
        if (resolve(path) != null) return@guard -errno.eexist()
        val result = io { fileRepository.createFolder(parentId, name) }
        invalidate(parentId)
        if (result is AppResult.Success) 0 else -errno.eio()
    }

    override fun rmdir(path: String): Int = guard("rmdir", path) {
        val folder = (resolve(path) as? Node.Folder)?.folder ?: return@guard -errno.enoent()
        val contents = listing(folder.id)
        val hasPending = pending.values.any { it.folderId == folder.id }
        if (contents.folders.isNotEmpty() || contents.files.isNotEmpty() || hasPending) {
            return@guard -errno.enotempty()
        }
        val result = io { trashRepository.moveFolderToTrash(folder.id) }
        invalidate(folder.parentId, folder.id)
        if (result is AppResult.Success) 0 else -errno.eio()
    }

    override fun unlink(path: String): Int = guard("unlink", path) {
        when (val node = resolve(path)) {
            null -> -errno.enoent()
            Node.Root, is Node.Folder -> -errno.eisdir()
            is Node.Pending -> {
                val p = node.pending
                if (p.committing) return@guard -errno.eacces()
                pending.remove(key(p.path))
                discardPending(p)
                p.replacesId?.let { id -> io { trash(id) } }
                invalidate(p.folderId)
                0
            }

            is Node.RemoteFile -> {
                val result = io { trash(node.file.id) }
                invalidate(node.file.folderId)
                if (result is AppResult.Success) 0 else -errno.eio()
            }
        }
    }

    override fun rename(oldpath: String, newpath: String, flags: Int): Int =
        guard("rename", "$oldpath -> $newpath") {
            val source = resolve(oldpath) ?: return@guard -errno.enoent()
            val (newParentId, newName) = parentOf(newpath) ?: return@guard -errno.enoent()
            val sameEntry = segments(oldpath).joinToString("/")
                .equals(segments(newpath).joinToString("/"), ignoreCase = true)

            if (!sameEntry) {
                when (val target = resolve(newpath)) {
                    null -> Unit
                    is Node.Folder, Node.Root -> return@guard -errno.eexist()
                    is Node.RemoteFile -> {
                        io { trash(target.file.id) }
                        invalidate(target.file.folderId)
                    }

                    is Node.Pending -> {
                        if (target.pending.committing) return@guard -errno.eacces()
                        pending.remove(key(target.pending.path))
                        discardPending(target.pending)
                    }
                }
            }

            when (source) {
                Node.Root -> -errno.einval()
                is Node.Pending -> {
                    val p = source.pending
                    if (p.committing) return@guard -errno.eacces()
                    pending.remove(key(p.path))
                    p.path = newpath
                    p.folderId = newParentId
                    p.name = newName
                    p.stream?.retarget(newName, newParentId)
                    pending[key(newpath)] = p
                    if (p.recorded) runCatching { record(p) }
                    0
                }

                is Node.RemoteFile -> {
                    val file = source.file
                    if (file.folderId != newParentId) {
                        val moved = io { fileRepository.moveFiles(listOf(file.id), newParentId) }
                        if (moved !is AppResult.Success) return@guard -errno.eio()
                    }
                    if (file.name != newName) {
                        val renamed = io { fileRepository.renameFile(file.id, newName) }
                        if (renamed !is AppResult.Success) return@guard -errno.eio()
                    }
                    invalidate(file.folderId, newParentId)
                    0
                }

                is Node.Folder -> {
                    val folder = source.folder
                    if (newParentId == folder.id || isInside(newParentId, folder.id)) {
                        return@guard -errno.einval()
                    }
                    if (folder.parentId != newParentId) {
                        val moved = io { fileRepository.moveFolder(folder.id, newParentId) }
                        if (moved !is AppResult.Success) return@guard -errno.eio()
                    }
                    if (folder.name != newName) {
                        val renamed = io { fileRepository.renameFolder(folder.id, newName) }
                        if (renamed !is AppResult.Success) return@guard -errno.eio()
                    }
                    invalidate(folder.parentId, newParentId, folder.id)
                    0
                }
            }
        }

    // ---- Internals ------------------------------------------------------------------------

    private fun openWrite(fi: FileInfo, p: PendingFile, truncate: Boolean) {
        // Checked and counted under the same lock commitIfIdle takes, so a commit can never move
        // the file away between this check and the handle opening.
        val raf = synchronized(p) {
            if (p.committing) throw IOException("${p.name} is being handed to the upload queue")
            openRaf(p.temp, "rw").also { p.openHandles++ }
        }
        if (truncate) {
            if (p.stream != null) throw IOException("${p.name} is already being sent to Telegram")
            synchronized(raf) { raf.setLength(0) }
            p.coverage.clear()
            p.streamable = true
            p.dirty = true
        }
        fi.fh = register(Handle.Write(p, raf))
    }

    /**
     * Antivirus scanners briefly lock files they just saw created; retry instead of failing the
     * caller's open with "in use by another process".
     */
    private fun openRaf(file: File, mode: String): RandomAccessFile {
        var attempt = 0
        while (true) {
            try {
                return RandomAccessFile(file, mode)
            } catch (e: java.io.FileNotFoundException) {
                if (!file.exists() || ++attempt >= OPEN_RETRIES) throw e
                Thread.sleep(OPEN_RETRY_DELAY_MS)
            }
        }
    }

    /** Turns an indexed file into a writable local file that replaces it on commit. */
    private fun materialize(path: String, file: DriveFile, copyContent: Boolean): PendingFile {
        pending[key(path)]?.let { return it }
        val temp = newScratchFile()
        if (copyContent && file.sizeBytes > 0) {
            val local = file.localPath?.let(::File)?.takeIf { it.isFile && it.length() == file.sizeBytes }
            if (local != null) {
                Files.copy(local.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } else {
                val handle = Handle.Read(file)
                try {
                    temp.outputStream().use { out ->
                        var position = 0L
                        while (position < file.sizeBytes) {
                            val chunk = readFile(handle, position, COPY_CHUNK)
                            if (chunk.isEmpty()) throw IOException("Telegram stream ended early")
                            out.write(chunk)
                            position += chunk.size
                        }
                    }
                } finally {
                    runCatching { handle.remote?.close() }
                }
            }
        }
        val p = PendingFile(path, file.folderId, file.name, temp, replacesId = file.id)
        pending[key(path)] = p
        return p
    }

    /** Imports a finished file into the drive and queues its upload. */
    private fun commitIfIdle(p: PendingFile) {
        synchronized(p) {
            if (p.openHandles > 0 || p.committing) return
            if (!p.dirty) {
                if (p.replacesId != null) {
                    pending.remove(key(p.path), p)
                    p.temp.delete()
                }
                return
            }
            // Empty files stay local placeholders until something is written into them.
            if (p.stream == null && p.temp.length() == 0L) return
            p.committing = true
        }

        p.stream?.let { writer ->
            commitStreamed(p, writer)
            return
        }

        // The record is normally written by the last write or the flush; this covers the rest.
        runCatching { persistSmall(p) }
            .onFailure { SafeLog.e(TAG, "could not make ${p.name} durable", it) }
        val extension = p.name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
        val staged = File(stagingDir, "vdrive-${p.recId}" + (extension?.let { ".$it" } ?: ""))
        stagingDir.mkdirs()
        try {
            Files.move(p.temp.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            Files.copy(p.temp.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
            p.temp.delete()
        }
        p.temp = staged
        if (commitToIndex(p.folderId, p.name, p.replacesId, staged)) {
            finishCommit(p)
        } else {
            retryCommit(p, staged)
        }
    }

    /** Only now does the copy leave the pending list: the indexed copy is listed from here on. */
    private fun finishCommit(p: PendingFile) {
        SmallRecord.delete(recordDir, p.recId)
        invalidate(p.folderId)
        pending.remove(key(p.path), p)
    }

    /** The import failed: the bytes and the record stay, and the import is tried again. */
    private fun retryCommit(p: PendingFile, staged: File) {
        Thread({
            while (true) {
                Thread.sleep(COMMIT_RETRY_MS)
                if (commitToIndex(p.folderId, p.name, p.replacesId, staged)) {
                    finishCommit(p)
                    return@Thread
                }
            }
        }, "vdrive-import-retry").apply {
            isDaemon = true
            start()
        }
    }

    private fun discardPending(p: PendingFile) {
        SmallRecord.delete(recordDir, p.recId)
        p.discard()
    }

    /** Finishes the imports that were cut short by the app closing. */
    private suspend fun recoverSmall(records: List<SmallRecord>) {
        for (rec in records) {
            val extension = rec.name.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
            val staged = stagingDir.listFiles { f -> f.name.startsWith("vdrive-${rec.id}") }
                ?.firstOrNull()
                ?: File(stagingDir, "vdrive-${rec.id}" + (extension?.let { ".$it" } ?: ""))
            val tmp = File(rec.tmpPath)
            try {
                if (!staged.exists()) {
                    if (!tmp.exists()) {
                        // Imported and already uploaded: nothing is left to do.
                        SmallRecord.delete(recordDir, rec.id)
                        continue
                    }
                    if (tmp.length() != rec.size) {
                        SafeLog.w(TAG, "${rec.name} changed after it was recorded; left untouched")
                        continue
                    }
                    stagingDir.mkdirs()
                    try {
                        Files.move(tmp.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: IOException) {
                        Files.copy(tmp.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        tmp.delete()
                    }
                }
                if (commitToIndex(rec.folderId, rec.name, rec.replacesId, staged)) {
                    SmallRecord.delete(recordDir, rec.id)
                    invalidate(rec.folderId)
                }
            } catch (e: Exception) {
                SafeLog.e(TAG, "could not finish importing ${rec.name}; kept for the next start", e)
            }
        }
    }

    /**
     * The parts are already on Telegram except the last; finishing can take a while, so it runs
     * off the caller's thread while the file stays listed.
     */
    private fun commitStreamed(p: PendingFile, writer: SegmentedWriter) {
        Thread({
            try {
                writer.finish(p.modifiedAt) { p.replacesId?.let { trash(it) } }
                SafeLog.d(TAG, "streamed upload of ${p.name} finished")
            } catch (e: Throwable) {
                SafeLog.e(TAG, "streamed upload of ${p.name} failed", e)
            } finally {
                invalidate(p.folderId)
                pending.remove(key(p.path), p)
            }
        }, "vdrive-finish").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Past the first part a copy no longer fits the one-local-file model: it is cut into segments
     * that go up and are deleted as they fill.
     */
    private fun startStreamingIf(p: PendingFile, end: Long): SegmentedWriter? {
        val importer = streamingImporter ?: return null
        if (!p.streamable || end <= FileParts.PART_SIZE) return null
        synchronized(p) {
            p.stream?.let { return it }
            if (p.committing) return null
            val session = importer.begin(p.name, p.folderId)
            return SegmentedWriter(
                dir = scratchDir,
                first = p.temp,
                session = session,
                coverage = p.coverage,
                initialSize = p.temp.length(),
                scope = streamScope,
                open = { openRaf(it, "rw") },
                identity = { p.modifiedAt to p.replacesId }
            ).also { p.stream = it }
        }
    }

    /**
     * Imports the file and queues its upload; the version it replaces goes to the trash only once
     * the new one is in the index. Importing again is harmless, so a failure keeps everything
     * and the caller tries once more.
     */
    private fun commitToIndex(folderId: String?, name: String, replacesId: String?, staged: File): Boolean =
        try {
            io {
                when (val result = fileRepository.importLocalFile(staged.absolutePath, folderId, name)) {
                    is AppResult.Success -> {
                        val file = result.value
                        if (!file.hasRemoteCopy) transferRepository.enqueueUpload(file.id)
                        if (replacesId != null && replacesId != file.id) {
                            val trashed = trash(replacesId)
                            if (trashed is AppResult.Success && file.name != name) {
                                fileRepository.renameFile(file.id, name)
                            }
                        }
                        SafeLog.d(TAG, "queued upload for $name")
                        true
                    }

                    is AppResult.Failure -> {
                        SafeLog.w(TAG, "import failed for $name: ${result.error}")
                        false
                    }
                }
            }
        } catch (e: Exception) {
            SafeLog.e(TAG, "import failed for $name", e)
            false
        }

    /**
     * Moves a file to the TeleDrive trash and drops its upload if it has not gone out yet: a
     * replaced or deleted version never needs to reach Telegram.
     */
    private suspend fun trash(fileId: String): AppResult<Unit> {
        transferRepository.cancelForFiles(listOf(fileId))
        return trashRepository.moveFilesToTrash(listOf(fileId))
    }

    private fun readFile(handle: Handle.Read, offset: Long, count: Long): ByteArray {
        val file = handle.file
        if (offset >= file.sizeBytes || count <= 0) return ByteArray(0)
        val want = minOf(count, file.sizeBytes - offset).toInt()

        var local = openLocal(handle)
        if (local == null && file.remoteFileId == null) {
            // Opened while the upload was still queued: once it finishes the staged copy is gone
            // and the file has Telegram ids this handle's snapshot lacks.
            refresh(handle)
            local = openLocal(handle)
        }
        if (local != null) return readRaf(local, offset, want.toLong())

        // The byte sources were written for media streaming, where a stalled range is tolerable.
        // Here a stall would fail the whole read, so a stalled download is reopened and asked
        // for again instead. TDLib keeps what it already downloaded, so a retry resumes.
        var attempt = 0
        while (true) {
            try {
                return readRemote(handle, offset, want)
            } catch (e: StreamStalledException) {
                attempt++
                io {
                    handle.remoteLock.withLock {
                        runCatching { handle.remote?.close() }
                        handle.remote = null
                    }
                }
                if (attempt > REMOTE_RETRIES) {
                    throw IOException("Telegram download of ${file.name} stalled at $offset", e)
                }
                SafeLog.w(TAG, "download of ${file.name} stalled at $offset; retry $attempt")
            }
        }
    }

    private fun openLocal(handle: Handle.Read): RandomAccessFile? {
        handle.local?.let { return it }
        val file = handle.file
        val path = file.localPath?.let(::File)?.takeIf { it.isFile && it.length() == file.sizeBytes }
            ?: return null
        return try {
            RandomAccessFile(path, "r").also { handle.local = it }
        } catch (_: IOException) {
            null // deleted between the check and the open
        }
    }

    private fun refresh(handle: Handle.Read) {
        io { fileRepository.getFile(handle.file.id) }?.let { handle.file = it }
    }

    private fun readRemote(handle: Handle.Read, offset: Long, want: Int): ByteArray = io {
        handle.remoteLock.withLock {
            val source = handle.remote
                ?: mediaSourceFactory.sourceFor(handle.file)
                    ?.let { BufferedMediaByteSource(it, REMOTE_CHUNK) }
                    ?.also { handle.remote = it }
                ?: throw IOException("${handle.file.name} has no readable copy")
            val out = ByteArrayOutputStream(want)
            var position = offset
            while (out.size() < want) {
                val chunk = source.read(position, want - out.size())
                if (chunk.isEmpty()) break
                out.write(chunk)
                position += chunk.size
            }
            transferTracker?.downloadRead(
                handle.file.id, handle.file.name, handle.file.sizeBytes, position
            )
            out.toByteArray()
        }
    }

    private fun readRaf(raf: RandomAccessFile, offset: Long, count: Long): ByteArray =
        synchronized(raf) {
            val available = raf.length() - offset
            if (available <= 0) return ByteArray(0)
            val bytes = ByteArray(minOf(count, available).toInt())
            raf.seek(offset)
            raf.readFully(bytes)
            bytes
        }

    private fun resolve(path: String): Node? {
        pending[key(path)]?.let { return Node.Pending(it) }
        val parts = segments(path)
        if (parts.isEmpty()) return Node.Root
        var parentId: String? = null
        parts.forEachIndexed { index, name ->
            val listing = listing(parentId)
            val folder = listing.folders.firstOrNull { it.name.equals(name, ignoreCase = true) }
            if (folder != null) {
                if (index == parts.lastIndex) return Node.Folder(folder)
                parentId = folder.id
                return@forEachIndexed
            }
            if (index == parts.lastIndex) {
                return listing.files.firstOrNull { it.name.equals(name, ignoreCase = true) }
                    ?.let { Node.RemoteFile(it) }
            }
            return null
        }
        return null
    }

    /** The folder id that would hold [path] (null for the drive root) and the entry name. */
    private fun parentOf(path: String): Pair<String?, String>? {
        val parts = segments(path)
        if (parts.isEmpty()) return null
        val parentPath = parts.dropLast(1).joinToString("/", prefix = "/")
        val parentId = when (val parent = resolve(parentPath)) {
            Node.Root -> null
            is Node.Folder -> parent.folder.id
            else -> return null
        }
        return parentId to parts.last()
    }

    private fun isInside(folderId: String?, ancestorId: String): Boolean {
        var current = folderId
        var guard = 0
        while (current != null && guard++ < MAX_DEPTH) {
            if (current == ancestorId) return true
            current = io { fileRepository.getFolder(current!!) }?.parentId
        }
        return false
    }

    private fun listing(folderId: String?): Listing {
        val cacheKey = folderId ?: ROOT_KEY
        val now = System.currentTimeMillis()
        listings[cacheKey]?.takeIf { now - it.loadedAt < LISTING_TTL_MS }?.let { return it }
        val generationAtStart = listingGeneration.get()
        val fresh = io {
            val folders = fileRepository.observeFolders(
                parentId = folderId,
                showHidden = true,
                showArchived = true
            ).first()
            val files = fileRepository.observeFiles(
                FileQuerySpec(
                    folderId = folderId,
                    filterByFolder = true,
                    showHidden = true,
                    showArchived = true
                )
            ).first()
            Listing(folders, files, now)
        }
        // A change that landed while this listing loaded may be missing from it; serve it this
        // once but do not cache it.
        if (listingGeneration.get() == generationAtStart) listings[cacheKey] = fresh
        return fresh
    }

    private fun invalidate(vararg folderIds: String?) {
        listingGeneration.incrementAndGet()
        folderIds.forEach { listings.remove(it ?: ROOT_KEY) }
    }

    /** True while T: has a file open that streams from Telegram. */
    fun hasRemoteReads(): Boolean = handles.values.any { it is Handle.Read && it.remote != null }

    private fun register(handle: Handle): Long =
        nextHandle.getAndIncrement().also { handles[it] = handle }

    private fun newScratchFile(): File {
        scratchDir.mkdirs()
        return File(scratchDir, "w-${UUID.randomUUID()}.tmp").also { it.createNewFile() }
    }

    private fun fillDir(stat: Stat, modifiedAt: Long, createdAt: Long) {
        stat.setMode(Stat.S_IFDIR or 0b111_101_101)
        stat.setNLink(2)
        stat.setSize(0)
        setTimes(stat, modifiedAt, createdAt)
    }

    private fun fillFile(stat: Stat, size: Long, modifiedAt: Long, createdAt: Long) {
        stat.setMode(Stat.S_IFREG or 0b110_100_100)
        stat.setNLink(1)
        stat.setSize(size)
        setTimes(stat, modifiedAt, createdAt)
    }

    private fun setTimes(stat: Stat, modifiedAt: Long, createdAt: Long) {
        val modified = Instant.ofEpochMilli(modifiedAt)
        stat.mTime().set(modified)
        stat.cTime().set(modified)
        stat.aTime().set(modified)
        runCatching { stat.birthTime().set(Instant.ofEpochMilli(createdAt)) }
    }

    private inline fun guard(op: String, path: String, block: () -> Int): Int =
        try {
            block()
        } catch (e: Throwable) {
            SafeLog.e(TAG, "$op failed for $path", e)
            -errno.eio()
        }

    private fun <T> io(block: suspend () -> T): T = runBlocking(Dispatchers.IO) { block() }

    private companion object {
        const val TAG = "VirtualDrive"
        const val ROOT_KEY = "\u0000root"
        const val LISTING_TTL_MS = 2_000L
        const val BLOCK_SIZE = 4096L
        const val REPORTED_CAPACITY = 1L shl 50 // 1 PiB: Telegram storage has no fixed size
        const val REMOTE_CHUNK = 1 shl 20
        const val REMOTE_RETRIES = 8
        const val OPEN_RETRIES = 20
        const val OPEN_RETRY_DELAY_MS = 100L
        const val COPY_CHUNK = 1L shl 20
        const val COMMIT_RETRY_MS = 30_000L
        const val MAX_DEPTH = 256

        fun segments(path: String): List<String> =
            path.replace('\\', '/').split('/').filter { it.isNotEmpty() }

        fun key(path: String): String = segments(path).joinToString("/").lowercase()
    }
}
