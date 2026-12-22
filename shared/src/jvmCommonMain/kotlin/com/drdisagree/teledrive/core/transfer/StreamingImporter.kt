package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.HashAccumulator
import com.drdisagree.teledrive.core.files.MimeTypes
import com.drdisagree.teledrive.core.files.ResumableSha256
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FilePartEntity
import com.drdisagree.teledrive.data.remote.telegram.ManifestCodec
import com.drdisagree.teledrive.data.remote.telegram.RemoteFileManifest
import com.drdisagree.teledrive.data.repository.ActiveChannel
import com.drdisagree.teledrive.data.repository.FileBase
import com.drdisagree.teledrive.data.repository.FolderPathResolver
import com.drdisagree.teledrive.data.repository.freeNameIn
import com.drdisagree.teledrive.domain.model.BackupState
import com.drdisagree.teledrive.domain.model.FileCategory
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first

/**
 * Sends a file to Telegram while it is still being written, one 512 MiB part at a time, so a
 * 100 GB copy never needs more than a couple of parts on the local disk. The index entry is only
 * created once the last part is up, because the size and hash are not known before.
 *
 * Once the copy has closed, the rest of the work is kept in a journal on the disk: the app can
 * be closed or killed and the next start finishes the upload. A copy that never closed is not
 * kept (its source is still where it was), and its parts are removed.
 */
class StreamingImporter(
    private val partUploader: PartUploader,
    private val telegramClient: TelegramClient,
    private val fileDao: FileDao,
    private val filePartDao: FilePartDao,
    private val manifestCodec: ManifestCodec,
    private val settingsRepository: SettingsRepository,
    private val activeChannel: ActiveChannel,
    private val folderPathResolver: FolderPathResolver,
    storagePaths: AppStoragePaths,
    private val tracker: StreamTransferTracker = StreamTransferTracker()
) {

    private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val journalDir = File(storagePaths.filesDir, JOURNAL_DIR)

    fun begin(name: String, folderId: String?): Session =
        Session(UUID.randomUUID().toString(), name, folderId, System.currentTimeMillis())
            .also { live.add(it.fileId) }

    private fun journalFiles(): List<File> =
        journalDir.listFiles { f -> f.name.endsWith(StreamJournal.EXTENSION) }.orEmpty().toList()

    private fun idOf(journal: File) = journal.name.removeSuffix(StreamJournal.EXTENSION)

    /**
     * The files the drive must not delete at start-up: the remaining segments of copies that will
     * be resumed. Null when a journal cannot be read, meaning nothing may be deleted.
     */
    fun protectedPaths(): Set<String>? {
        val paths = HashSet<String>()
        for (file in journalFiles()) {
            val journal = StreamJournal.load(file) ?: return null
            if (journal.complete) {
                journal.pending.forEach { paths += File(it.path).absolutePath }
                journal.inflight?.let { paths += File(it.path).absolutePath }
            }
        }
        return paths
    }

    /**
     * Drops what copies that never closed left behind (parts on Telegram, part files). Copies
     * whose journal says they closed are not touched; neither is anything with a journal that
     * cannot be read.
     */
    suspend fun cleanOrphans() {
        val keep = HashSet<String>()
        for (file in journalFiles()) {
            val id = idOf(file)
            if (id in live) {
                keep += id
                continue
            }
            val journal = StreamJournal.load(file)
            if (journal == null || journal.complete) {
                keep += id
                continue
            }
            runCatching { partUploader.discardParts(id) }
                .onFailure { SafeLog.w(TAG, "Could not drop parts of an unfinished copy", it) }
            deleteScratchOf(id)
            journal.delete()
            SafeLog.d(TAG, "dropped an unfinished copy")
        }
        val orphans = filePartDao.orphans().filter { it.fileId !in live && it.fileId !in keep }
        for ((fileId, parts) in orphans.groupBy { it.fileId }) {
            runCatching { partUploader.discardParts(fileId) }
                .onFailure { SafeLog.w(TAG, "Could not drop orphan parts of $fileId", it) }
            SafeLog.d(TAG, "dropped ${parts.size} orphan parts")
        }
        // A copy cut short also leaves the part it was sending in the scratch folder (up to
        // 512 MiB). Only files with an index entry belong to a transfer that can still resume.
        val scratch = partUploader.scratchParts()
        val known = fileDao.byIds(scratch.map { it.name.substringBefore('.') }.distinct())
            .mapTo(HashSet()) { it.id }
        scratch.filter {
            val id = it.name.substringBefore('.')
            id !in known && id !in live && id !in keep
        }.forEach { if (it.delete()) SafeLog.d(TAG, "dropped stale ${it.name}") }
    }

    private fun deleteScratchOf(fileId: String) {
        partUploader.scratchParts().filter { it.name.substringBefore('.') == fileId }
            .forEach { it.delete() }
    }

    /**
     * Finishes the copies that closed before the app did. Nothing is deleted when a copy cannot
     * be finished (a missing file, the network down): its journal stays for the next start.
     * [beforeInsert] gets the id of the file the copy replaces, if any, once the new bytes are
     * safe; [onDone] says which folder gained a file.
     */
    suspend fun resumeAll(
        beforeInsert: suspend (replacesId: String?) -> Unit,
        onDone: (folderId: String?) -> Unit
    ) {
        for (file in journalFiles()) {
            val id = idOf(file)
            if (id in live) continue
            val journal = StreamJournal.load(file)
            if (journal == null) {
                SafeLog.w(TAG, "A copy journal cannot be read; its data was left untouched")
                continue
            }
            if (!journal.complete) continue
            live.add(id)
            try {
                resumeOne(journal, beforeInsert)
                onDone(journal.folderId)
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Throwable) {
                SafeLog.e(TAG, "Could not finish the copy of ${journal.name}; kept for the next start", e)
                tracker.uploadFinished(id)
                live.remove(id)
            }
        }
    }

    private suspend fun resumeOne(journal: StreamJournal, beforeInsert: suspend (String?) -> Unit) {
        val id = journal.fileId
        // A sync can list the first part on its own as a partial entry with this id; only an
        // entry of the full size means the copy was indexed.
        if (fileDao.byIds(listOf(id)).any { it.sizeBytes == journal.totalSize }) {
            // Indexed before the journal was removed: only the leftovers remain.
            deleteScratchOf(id)
            journal.pending.forEach { File(it.path).delete() }
            journal.delete()
            live.remove(id)
            return
        }
        val done = filePartDao.partsOf(id).filter { it.messageId != null }.sortedBy { it.partIndex }
        check(done.indices.all { done[it].partIndex == it }) { "Uploaded parts are not contiguous" }
        val inflight = journal.inflight?.takeIf { it.index >= done.size }
        check(done.size + (if (inflight != null) 1 else 0) >= journal.hashedParts) {
            "Part state does not match the hash"
        }
        if (inflight != null) {
            check(File(inflight.path).let { it.isFile && it.length() == inflight.storedSize }) {
                "The prepared part ${inflight.index} is missing"
            }
        }
        val pending = journal.pending.filter { it.index >= journal.hashedParts }.sortedBy { it.index }
        pending.forEachIndexed { n, seg ->
            check(seg.index == journal.hashedParts + n) { "Segments are not contiguous" }
            check(File(seg.path).let { it.isFile && it.length() == seg.plainSize }) {
                "Segment ${seg.index} is missing or damaged"
            }
        }
        val session = Session(id, journal.name, journal.folderId, journal.startedAt, journal, done)
        session.persistent = true
        if (inflight != null) session.uploadPrepared(inflight)
        for (seg in pending) session.upload(seg.index, File(seg.path), seg.plainSize)
        session.finish(journal.totalSize, journal.modifiedAt) { beforeInsert(journal.replacesId) }
    }

    inner class Session internal constructor(
        val fileId: String,
        name: String,
        folderId: String?,
        private val startedAt: Long,
        restored: StreamJournal? = null,
        restoredParts: List<FilePartEntity> = emptyList()
    ) : SegmentCheckpoint {
        /** A copy can be renamed or moved while it is still being written; the last target wins. */
        @Volatile private var name: String = name
        @Volatile private var folderId: String? = folderId

        private val journal = restored ?: StreamJournal(File(journalDir, fileId + StreamJournal.EXTENSION))
        private val journalLock = Any()
        private val hasher: HashAccumulator = HashAccumulator(
            journal.hashState?.let { ResumableSha256.restore(it) } ?: ResumableSha256()
        )
        private val parts = restoredParts.toMutableList()
        private var chatId: Long? = journal.chatId
        private var encrypt = journal.encrypt

        /** Plain bytes of the parts already on Telegram; display only. */
        @Volatile private var doneBytes = restoredParts.sumOf { it.plainSize }

        init {
            tracker.uploadStarted(fileId, name, startedAt, doneBytes, restored?.totalSize ?: 0)
        }

        /** What has been written so far and the size the copy announced, for display only. */
        fun reportSize(written: Long, announced: Long) =
            tracker.uploadTotal(fileId, if (announced > 0) announced else written)

        override fun progress(index: Int, sentBytes: Long) =
            tracker.uploadProgress(fileId, doneBytes + sentBytes)

        /** True once the copy closed: a failed send is then retried for as long as it takes. */
        @Volatile
        var persistent = false

        val uploadedParts: Int get() = parts.size

        /** The copy was renamed or moved before it finished: the index and the captions follow. */
        fun retarget(newName: String, newFolderId: String?) {
            name = newName
            folderId = newFolderId
            tracker.uploadRenamed(fileId, newName)
        }

        /** Parts must come in order: the hash is built as they pass. */
        suspend fun upload(index: Int, segment: File, plainSize: Long) {
            check(index == parts.size) { "Part $index sent out of order" }
            val chat = resolveChat()
            parts += partUploader.uploadSegment(
                fileId, name, MimeTypes.fromFileName(name), segment, plainSize, index, chat,
                manifestFor(), encrypt, hasher, { persistent }, this
            )
            doneBytes = parts.sumOf { it.plainSize }
            tracker.uploadProgress(fileId, doneBytes)
        }

        internal suspend fun uploadPrepared(prepared: PreparedPart) {
            check(prepared.index == parts.size) { "Part ${prepared.index} sent out of order" }
            val chat = chatId ?: resolveChat()
            parts += partUploader.uploadPrepared(
                fileId, name, MimeTypes.fromFileName(name), prepared, chat, manifestFor(), encrypt,
                { persistent }, this
            )
            doneBytes = parts.sumOf { it.plainSize }
            tracker.uploadProgress(fileId, doneBytes)
        }

        private suspend fun resolveChat(): Long = chatId ?: run {
            val prefs = settingsRepository.preferences.first()
            encrypt = prefs.encryptFiles && prefs.keyBackupCreated
            (activeChannel.id() ?: telegramClient.ensureStorageChat(prefs.storageChatId))
                .also { chatId = it }
        }

        private suspend fun manifestFor() = RemoteFileManifest(
            fileId = fileId, name = name, folderPath = folderPathResolver.pathOf(folderId),
            folderId = folderId, mimeType = MimeTypes.fromFileName(name), sizeBytes = 0,
            encrypted = encrypt, createdAt = startedAt, modifiedAt = System.currentTimeMillis()
        )

        override fun prepared(part: PreparedPart) {
            synchronized(journalLock) {
                fillIdentity()
                journal.hashedParts = part.index + 1
                journal.hashState = hasher.snapshot()
                journal.inflight = part
                journal.pending = journal.pending.filter { it.index > part.index }
                journal.save()
            }
        }

        override fun uploaded(index: Int) {
            synchronized(journalLock) {
                if (journal.inflight?.index == index) journal.inflight = null
                journal.save()
            }
        }

        private fun fillIdentity() {
            journal.fileId = fileId
            journal.name = name
            journal.folderId = folderId
            journal.startedAt = startedAt
            journal.chatId = chatId
            journal.encrypt = encrypt
        }

        /**
         * The copy closed with every byte on the disk: from now on it survives the app. The
         * caller flushed [segments] first.
         */
        fun markComplete(
            totalSize: Long,
            modifiedAt: Long,
            replacesId: String?,
            segments: List<PendingSegment>
        ) {
            synchronized(journalLock) {
                fillIdentity()
                journal.complete = true
                journal.totalSize = totalSize
                journal.modifiedAt = modifiedAt
                journal.replacesId = replacesId
                journal.pending = segments.filter { it.index >= journal.hashedParts && File(it.path).exists() }
                journal.save()
                persistent = true
            }
        }

        /** More was written after the copy closed: it is not complete any more. */
        fun markIncomplete() {
            synchronized(journalLock) {
                persistent = false
                if (journal.complete) {
                    journal.complete = false
                    journal.save()
                }
            }
        }

        /** Index the finished file; [beforeInsert] runs once the bytes are safe and before it is listed. */
        suspend fun finish(totalSize: Long, modifiedAt: Long, beforeInsert: suspend () -> Unit) {
            val chat = chatId ?: error("Nothing was uploaded")
            val hash = hasher.result()
            val mime = MimeTypes.fromFileName(name)
            val base = RemoteFileManifest(
                version = RemoteFileManifest.PART_VERSION,
                fileId = fileId, name = name, folderPath = folderPathResolver.pathOf(folderId),
                folderId = folderId, mimeType = mime, sizeBytes = totalSize, contentHash = hash,
                encrypted = encrypt, createdAt = startedAt, modifiedAt = modifiedAt,
                partCount = if (parts.size > 1) parts.size else 0
            )
            for (part in parts) {
                val messageId = part.messageId ?: continue
                val caption = manifestCodec.encode(
                    if (parts.size == 1) base else base.copy(
                        partIndex = part.partIndex,
                        partOffset = part.plainOffset,
                        partSize = part.plainSize
                    ),
                    encrypt
                )
                runCatching { telegramClient.editCaption(part.chatId ?: chat, messageId, caption) }
                    .onFailure { SafeLog.w(TAG, "Could not correct the caption of part ${part.partIndex}", it) }
            }
            beforeInsert()
            // A copy that ended up as one part is a plain file, not a split one.
            if (parts.size == 1) filePartDao.deleteFor(listOf(fileId))
            val first = parts.first()
            val freeName = fileDao.freeNameIn(folderId, name, excludeId = fileId)
            val now = System.currentTimeMillis()
            fileDao.upsert(
                FileEntity(
                    id = fileId,
                    chatId = chat,
                    folderId = folderId,
                    name = freeName,
                    sizeBytes = totalSize,
                    mimeType = mime,
                    category = FileCategory.fromMimeType(mime),
                    localPath = null,
                    contentHash = hash,
                    messageId = first.messageId,
                    remoteFileId = first.remoteFileId,
                    remoteUniqueId = first.remoteUniqueId,
                    backupState = BackupState.BACKED_UP,
                    isEncrypted = encrypt,
                    partCount = if (parts.size > 1) parts.size else 0,
                    createdAt = startedAt,
                    modifiedAt = modifiedAt,
                    addedAt = now,
                    remoteBase = FileBase.of(base.copy(name = freeName)).toText()
                )
            )
            journal.delete()
            deleteScratchOf(fileId)
            live.remove(fileId)
            tracker.uploadFinished(fileId)
        }

        /** Stops showing the copy as moving; its data and journal stay for the next start. */
        fun forget() = tracker.uploadFinished(fileId)

        /** Forgets the copy and removes what already went up. */
        suspend fun abort() {
            try {
                partUploader.discardParts(fileId)
            } finally {
                journal.delete()
                deleteScratchOf(fileId)
                live.remove(fileId)
                tracker.uploadFinished(fileId)
            }
        }

    }

    private companion object {
        const val TAG = "StreamingImporter"
        const val JOURNAL_DIR = "stream-journal"
    }
}
