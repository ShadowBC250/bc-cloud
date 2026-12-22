package com.drdisagree.teledrive.core.transfer

import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.Properties

/** Flushes a file's data to the disk itself, so a power cut or a killed process cannot lose it. */
fun fsyncFile(file: File) {
    FileChannel.open(file.toPath(), StandardOpenOption.WRITE).use { it.force(true) }
}

/** A part whose bytes are already in their own file, ready to send. */
data class PreparedPart(val index: Int, val path: String, val storedSize: Long, val plainSize: Long)

/** A segment of the copy that is still on the disk, waiting to be prepared and sent. */
data class PendingSegment(val index: Int, val path: String, val plainSize: Long)

/**
 * What it takes to finish a copy sent in parts after the app was closed: where the remaining
 * bytes are, the hash so far and the index entry to create. Written atomically and flushed, so a
 * half-written journal never replaces a good one.
 */
class StreamJournal(val file: File) {
    var complete = false
    var fileId = ""
    var name = ""
    var folderId: String? = null
    var replacesId: String? = null
    var startedAt = 0L
    var modifiedAt = 0L
    var totalSize = 0L
    var chatId: Long? = null
    var encrypt = false

    /** Parts already hashed (sent or prepared) and the hash state after them. */
    var hashedParts = 0
    var hashState: ByteArray? = null
    var inflight: PreparedPart? = null
    var pending: List<PendingSegment> = emptyList()

    @Synchronized
    fun save() {
        val props = Properties()
        props["complete"] = complete.toString()
        props["fileId"] = fileId
        props["name"] = name
        folderId?.let { props["folderId"] = it }
        replacesId?.let { props["replacesId"] = it }
        props["startedAt"] = startedAt.toString()
        props["modifiedAt"] = modifiedAt.toString()
        props["totalSize"] = totalSize.toString()
        chatId?.let { props["chatId"] = it.toString() }
        props["encrypt"] = encrypt.toString()
        props["hashedParts"] = hashedParts.toString()
        hashState?.let { props["hashState"] = Base64.getEncoder().encodeToString(it) }
        inflight?.let { props["inflight"] = "${it.index}\t${it.storedSize}\t${it.plainSize}\t${it.path}" }
        pending.forEachIndexed { n, s -> props["seg.$n"] = "${s.index}\t${s.plainSize}\t${s.path}" }

        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            OutputStreamWriter(out, Charsets.UTF_8).let { w ->
                props.store(w, null)
                w.flush()
            }
            out.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun delete() {
        file.delete()
        File(file.parentFile, file.name + ".tmp").delete()
    }

    companion object {
        const val EXTENSION = ".journal"

        /** Null when the file cannot be read; the caller must then leave everything alone. */
        fun load(file: File): StreamJournal? = try {
            val props = Properties()
            InputStreamReader(file.inputStream(), Charsets.UTF_8).use { props.load(it) }
            val j = StreamJournal(file)
            j.complete = props.getProperty("complete") == "true"
            j.fileId = props.getProperty("fileId") ?: return null
            if (j.fileId != file.name.removeSuffix(EXTENSION)) return null
            j.name = props.getProperty("name") ?: return null
            j.folderId = props.getProperty("folderId")
            j.replacesId = props.getProperty("replacesId")
            j.startedAt = props.getProperty("startedAt").toLong()
            j.modifiedAt = props.getProperty("modifiedAt").toLong()
            j.totalSize = props.getProperty("totalSize").toLong()
            j.chatId = props.getProperty("chatId")?.toLong()
            j.encrypt = props.getProperty("encrypt") == "true"
            j.hashedParts = props.getProperty("hashedParts").toInt()
            j.hashState = props.getProperty("hashState")?.let { Base64.getDecoder().decode(it) }
            j.inflight = props.getProperty("inflight")?.split('\t', limit = 4)?.let {
                PreparedPart(it[0].toInt(), it[3], it[1].toLong(), it[2].toLong())
            }
            val segs = ArrayList<PendingSegment>()
            var n = 0
            while (true) {
                val raw = props.getProperty("seg.$n") ?: break
                val f = raw.split('\t', limit = 3)
                segs += PendingSegment(f[0].toInt(), f[2], f[1].toLong())
                n++
            }
            j.pending = segs
            j
        } catch (_: Exception) {
            null
        }
    }
}
