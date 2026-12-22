package com.drdisagree.teledrive.desktop.vdrive

import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * A copy that is whole on the disk but not in the TeleDrive index yet. Written (and flushed)
 * before the writer is told its last write is done, so a program that deletes its source right
 * after, or a crash, cannot lose the file: the next start finishes the import.
 */
internal class SmallRecord(
    val id: String,
    val name: String,
    val folderId: String?,
    val replacesId: String?,
    val size: Long,
    val modifiedAt: Long,
    val tmpPath: String
) {
    fun save(dir: File) {
        val props = Properties()
        props["id"] = id
        props["name"] = name
        folderId?.let { props["folderId"] = it }
        replacesId?.let { props["replacesId"] = it }
        props["size"] = size.toString()
        props["modifiedAt"] = modifiedAt.toString()
        props["tmpPath"] = tmpPath
        dir.mkdirs()
        val target = File(dir, id + EXTENSION)
        val tmp = File(dir, id + EXTENSION + ".tmp")
        FileOutputStream(tmp).use { out ->
            OutputStreamWriter(out, Charsets.UTF_8).let { w ->
                props.store(w, null)
                w.flush()
            }
            out.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val EXTENSION = ".rec"

        fun delete(dir: File, id: String) {
            File(dir, id + EXTENSION).delete()
            File(dir, id + EXTENSION + ".tmp").delete()
        }

        /** Null when the file cannot be read; the caller then leaves everything alone. */
        fun load(file: File): SmallRecord? = try {
            val p = Properties()
            InputStreamReader(file.inputStream(), Charsets.UTF_8).use { p.load(it) }
            val id = p.getProperty("id") ?: return null
            if (id != file.name.removeSuffix(EXTENSION)) return null
            SmallRecord(
                id, p.getProperty("name") ?: return null, p.getProperty("folderId"),
                p.getProperty("replacesId"), p.getProperty("size").toLong(),
                p.getProperty("modifiedAt").toLong(), p.getProperty("tmpPath") ?: return null
            )
        } catch (_: Exception) {
            null
        }

        fun files(dir: File): List<File> =
            dir.listFiles { f -> f.name.endsWith(EXTENSION) }.orEmpty().toList()
    }
}
