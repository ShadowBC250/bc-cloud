package com.drdisagree.teledrive.core.transfer

import com.drdisagree.teledrive.core.common.SafeLog
import com.drdisagree.teledrive.core.crypto.CryptoKeys
import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.dispatchers.DispatcherProvider
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.HashAccumulator
import com.drdisagree.teledrive.core.media.ThumbnailStore
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.core.telegram.TelegramUploadEvent
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.data.local.entity.FileEntity
import com.drdisagree.teledrive.data.local.entity.FilePartEntity
import com.drdisagree.teledrive.data.remote.telegram.ManifestCodec
import com.drdisagree.teledrive.data.remote.telegram.RemoteFileManifest
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** Lets the owner of a copy sent in parts record where each part stands, durably. */
interface SegmentCheckpoint {
    /** The part's bytes are in their own flushed file and the hash includes them. */
    fun prepared(part: PreparedPart)

    /** The part is on Telegram and indexed; its file is about to be deleted. */
    fun uploaded(index: Int)

    /** Bytes of part [index] sent so far, for display only. */
    fun progress(index: Int, sentBytes: Long) {}
}

/**
 * Each part is sent and deleted before the next is built, so encryption never needs room for a
 * second copy, and recorded parts are skipped, so an interrupted upload resumes.
 */
class PartUploader(
    private val storagePaths: AppStoragePaths,
    private val telegramClient: TelegramClient,
    private val filePartDao: FilePartDao,
    private val manifestCodec: ManifestCodec,
    private val streamCrypto: StreamCrypto,
    private val wrappedKeyRepository: WrappedKeyRepository,
    private val thumbnailStore: ThumbnailStore,
    private val dispatchers: DispatcherProvider,
    private val apkIconUploader: ApkIconUploader
) {

    fun upload(
        entity: FileEntity,
        source: File,
        chatId: Long,
        manifest: RemoteFileManifest,
        encrypt: Boolean,
        thumbnailPath: String? = null
    ): Flow<PartUploadEvent> = flow {
        val totalSize = source.length()
        val partCount = FileParts.countFor(totalSize)
        val done = filePartDao.partsOf(entity.id)
            .filter { it.messageId != null }
            .associateBy { it.partIndex }
            .toMutableMap()

        var uploadedBefore = done.values.sumOf { it.plainSize }
        emit(PartUploadEvent.Progress(uploadedBefore))

        val hasher = if (done.isEmpty()) HashAccumulator() else null

        for (index in 0 until partCount) {
            if (done.containsKey(index)) continue

            val plainOffset = FileParts.offsetOf(index)
            val plainSize = FileParts.sizeOf(index, totalSize)
            val scratch = File(scratchDir(), "${entity.id}.${index}.part")

            try {
                if (encrypt) emit(PartUploadEvent.Sealing(index))
                withContext(dispatchers.io) {
                    writePart(source, plainOffset, plainSize, scratch, encrypt, hasher)
                }
                if (encrypt) emit(PartUploadEvent.PartDone(index, partCount))

                val iconFileId = if (index == 0) {
                    apkIconUploader.uploadIconIfApk(entity, chatId, encrypt)
                } else null

                val partManifest = manifest.copy(
                    version = RemoteFileManifest.PART_VERSION,
                    partCount = partCount,
                    partIndex = index,
                    partOffset = plainOffset,
                    partSize = plainSize,
                    iconFileId = if (index == 0) iconFileId ?: manifest.iconFileId else null
                )
                val partName = if (encrypt) {
                    FileParts.nameFor(entity.id, index)
                } else {
                    FileParts.nameFor(entity.name, index)
                }

                var stored: FilePartEntity? = null
                val alreadySent = uploadedBefore
                telegramClient.uploadDocument(
                    chatId = chatId,
                    localPath = scratch.absolutePath,
                    fileName = partName,
                    mimeType = if (encrypt) OCTET_STREAM else entity.mimeType,
                    caption = manifestCodec.encode(partManifest, encrypt),
                    thumbnailPath = if (index == 0) thumbnailPath else null
                ).collect { event ->
                    when (event) {
                        is TelegramUploadEvent.Started -> Unit
                        is TelegramUploadEvent.Progress -> {
                            val within = event.transferredBytes
                                .coerceAtMost(plainSize)
                            emit(PartUploadEvent.Progress(alreadySent + within))
                        }

                        is TelegramUploadEvent.Completed -> {
                            val document = event.document
                            stored = FilePartEntity(
                                fileId = entity.id,
                                partIndex = index,
                                chatId = document.chatId,
                                messageId = document.messageId,
                                remoteFileId = document.remoteFileId,
                                remoteUniqueId = document.uniqueFileId,
                                plainOffset = plainOffset,
                                plainSize = plainSize,
                                storedSize = scratch.length(),
                                uploadedAt = System.currentTimeMillis()
                            )
                        }
                    }
                }

                val part = stored ?: error("Part ${index + 1} did not finish")
                filePartDao.upsert(part)
                done[index] = part
                uploadedBefore += plainSize
                emit(PartUploadEvent.Progress(uploadedBefore))
                emit(PartUploadEvent.PartDone(index, partCount))
            } finally {
                withContext(NonCancellable + dispatchers.io) { scratch.delete() }
            }
        }

        emit(PartUploadEvent.Completed(done.values.sortedBy { it.partIndex }, hasher?.result()))
    }

    /**
     * Sends one finished segment of a file still being written, as part [index]. [segment] holds
     * exactly that part's plaintext; the bytes are hashed in file order through [hasher], so parts
     * must arrive in order.
     *
     * The segment is turned into the file that goes up (sealed when encrypting) and flushed to
     * the disk; only then does [checkpoint] hear about it and the segment get deleted. Nothing is
     * deleted on failure: while [persistent] says so, a failed send is retried for as long as it
     * takes, and otherwise the error goes up and the owner decides.
     */
    suspend fun uploadSegment(
        fileId: String,
        displayName: String,
        mimeType: String,
        segment: File,
        plainSize: Long,
        index: Int,
        chatId: Long,
        manifest: RemoteFileManifest,
        encrypt: Boolean,
        hasher: HashAccumulator,
        persistent: () -> Boolean = { false },
        checkpoint: SegmentCheckpoint? = null
    ): FilePartEntity {
        val scratch = File(scratchDir(), "$fileId.$index.part")
        val storedSize = withContext(dispatchers.io) {
            writePart(segment, 0, plainSize, scratch, encrypt, hasher)
            fsyncFile(scratch)
            scratch.length()
        }
        checkpoint?.prepared(PreparedPart(index, scratch.absolutePath, storedSize, plainSize))
        withContext(NonCancellable + dispatchers.io) { deleteWhenFree(segment) }
        return sendPrepared(
            fileId, displayName, mimeType, scratch, plainSize, index, chatId, manifest, encrypt,
            persistent, checkpoint
        )
    }

    /** Sends a part that was already prepared before the app closed. */
    suspend fun uploadPrepared(
        fileId: String,
        displayName: String,
        mimeType: String,
        prepared: PreparedPart,
        chatId: Long,
        manifest: RemoteFileManifest,
        encrypt: Boolean,
        persistent: () -> Boolean = { true },
        checkpoint: SegmentCheckpoint? = null
    ): FilePartEntity = sendPrepared(
        fileId, displayName, mimeType, File(prepared.path), prepared.plainSize, prepared.index,
        chatId, manifest, encrypt, persistent, checkpoint
    )

    private suspend fun sendPrepared(
        fileId: String,
        displayName: String,
        mimeType: String,
        sendable: File,
        plainSize: Long,
        index: Int,
        chatId: Long,
        manifest: RemoteFileManifest,
        encrypt: Boolean,
        persistent: () -> Boolean,
        checkpoint: SegmentCheckpoint?
    ): FilePartEntity {
        val plainOffset = FileParts.offsetOf(index)
        val storedSize = sendable.length()
        // The real total is unknown until the copy ends; the captions are corrected then.
        val partManifest = manifest.copy(
            version = RemoteFileManifest.PART_VERSION,
            partCount = maxOf(2, index + 2),
            partIndex = index,
            partOffset = plainOffset,
            partSize = plainSize
        )
        val partName = if (encrypt) FileParts.nameFor(fileId, index)
        else FileParts.nameFor(displayName, index)

        var attempt = 0
        while (true) {
            try {
                var stored: FilePartEntity? = null
                telegramClient.uploadDocument(
                    chatId = chatId,
                    localPath = sendable.absolutePath,
                    fileName = partName,
                    mimeType = if (encrypt) OCTET_STREAM else mimeType,
                    caption = manifestCodec.encode(partManifest, encrypt),
                    thumbnailPath = null
                ).collect { event ->
                    if (event is TelegramUploadEvent.Progress) {
                        checkpoint?.progress(index, event.transferredBytes.coerceAtMost(plainSize))
                    }
                    if (event is TelegramUploadEvent.Completed) {
                        val document = event.document
                        stored = FilePartEntity(
                            fileId = fileId,
                            partIndex = index,
                            chatId = document.chatId,
                            messageId = document.messageId,
                            remoteFileId = document.remoteFileId,
                            remoteUniqueId = document.uniqueFileId,
                            plainOffset = plainOffset,
                            plainSize = plainSize,
                            storedSize = storedSize,
                            uploadedAt = System.currentTimeMillis()
                        )
                    }
                }
                val part = stored ?: error("Part ${index + 1} did not finish")
                filePartDao.upsert(part)
                checkpoint?.uploaded(index)
                withContext(NonCancellable + dispatchers.io) { deleteWhenFree(sendable) }
                return part
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                attempt++
                if (attempt >= SEGMENT_ATTEMPTS && !persistent()) throw e
                SafeLog.w(TAG, "Part ${index + 1} failed; retry $attempt", e)
                kotlinx.coroutines.delay(minOf(SEGMENT_RETRY_DELAY_MS * attempt, SEGMENT_MAX_DELAY_MS))
            }
        }
    }

    /** TDLib (or a scanner) can hold a sent file open for a moment; a kept one eats the disk. */
    private suspend fun deleteWhenFree(file: File) {
        repeat(DELETE_ATTEMPTS) {
            if (!file.exists() || file.delete()) return
            kotlinx.coroutines.delay(DELETE_RETRY_DELAY_MS)
        }
        if (file.exists()) SafeLog.w(TAG, "Could not delete ${file.name}")
    }

    suspend fun discardParts(fileId: String) {
        val parts = filePartDao.partsOf(fileId)
        for ((chatId, group) in parts.groupBy { it.chatId }) {
            if (chatId == null) continue
            val messageIds = group.mapNotNull { it.messageId }
            if (messageIds.isEmpty()) continue
            runCatching { telegramClient.deleteMessages(chatId, messageIds) }
                .onFailure { SafeLog.w(TAG, "Could not drop ${messageIds.size} orphan parts", it) }
        }
        filePartDao.deleteFor(listOf(fileId))
    }

    private fun writePart(
        source: File,
        plainOffset: Long,
        plainSize: Long,
        target: File,
        encrypt: Boolean,
        hasher: HashAccumulator?
    ) {
        target.parentFile?.mkdirs()
        source.inputStream().use { input ->
            skipExactly(input, plainOffset)
            val ranged = RangeInputStream(input, plainSize)
            val hashed = hasher?.wrap(ranged) ?: ranged
            target.outputStream().buffered().use { output ->
                if (encrypt) {
                    val key = wrappedKeyRepository.getOrCreate(CryptoKeys.CONTENT)
                    streamCrypto.encryptStream(key, hashed, output)
                } else {
                    hashed.copyTo(output)
                }
            }
        }
    }

    private fun skipExactly(input: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped <= 0) {
                if (input.read() == -1) return
                remaining--
            } else {
                remaining -= skipped
            }
        }
    }

    /** Part files waiting to be sent, named `<fileId>.<index>.part`. */
    fun scratchParts(): List<File> =
        scratchDir().listFiles { f -> f.name.endsWith(".part") }.orEmpty().toList()

    private fun scratchDir(): File = File(storagePaths.cacheDir, SCRATCH_DIR).apply { mkdirs() }

    private companion object {
        const val TAG = "PartUploader"
        const val SCRATCH_DIR = "parts"
        const val OCTET_STREAM = "application/octet-stream"
        const val SEGMENT_ATTEMPTS = 3
        const val DELETE_ATTEMPTS = 60
        const val DELETE_RETRY_DELAY_MS = 500L
        const val SEGMENT_RETRY_DELAY_MS = 5_000L
        const val SEGMENT_MAX_DELAY_MS = 60_000L
    }
}
