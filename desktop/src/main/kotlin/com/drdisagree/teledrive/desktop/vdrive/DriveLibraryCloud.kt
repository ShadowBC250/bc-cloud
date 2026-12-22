package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.core.library.CatalogRead
import com.drdisagree.teledrive.core.library.LibraryCloud
import com.drdisagree.teledrive.core.library.LibraryFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * The library as the virtual drive shows it (`T:\Biblioteca`). The catalog goes in exactly like the
 * Python tool puts it: written outside the drive first, then copied over in one go, so the drive only
 * sees a finished file.
 */
class DriveLibraryCloud(
    private val drive: VirtualDriveManager,
    private val root: File = File("T:\\Biblioteca")
) : LibraryCloud {

    override val mounted: Boolean get() = drive.isMounted && root.parentFile?.isDirectory == true

    private val catalog get() = File(root, "catalogo.json")

    override fun readCatalog(): CatalogRead {
        // While the catalog is replaced it vanishes for a few seconds; a missing file is read again.
        repeat(ATTEMPTS) { attempt ->
            try {
                if (catalog.isFile) return CatalogRead.Text(catalog.readText(Charsets.UTF_8))
                if (!File(root, "roms").isDirectory) return CatalogRead.Absent
            } catch (e: IOException) {
                if (attempt == ATTEMPTS - 1) return CatalogRead.Unreadable(e.message ?: "io")
            }
            if (attempt < ATTEMPTS - 1) Thread.sleep(WAIT_MS)
        }
        return if (catalog.exists()) CatalogRead.Unreadable("not readable") else CatalogRead.Absent
    }

    override fun writeCatalog(text: String) {
        val temp = File.createTempFile("catalogo", ".json")
        try {
            temp.writeText(text, Charsets.UTF_8)
            temp.inputStream().use { input -> FileOutputStream(catalog).use { input.copyTo(it) } }
        } finally {
            temp.delete()
        }
    }

    override fun readText(system: String, file: LibraryFile): String? = try {
        File(root, "roms/$system/${file.path}").takeIf { it.isFile && it.length() <= MAX_TEXT }?.readText()
    } catch (e: IOException) {
        null
    }

    override fun hash(system: String, file: LibraryFile): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        File(root, "roms/$system/${file.path}").inputStream().use { input ->
            val buffer = ByteArray(BLOCK)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    } catch (e: IOException) {
        null
    }

    private companion object {
        const val ATTEMPTS = 4
        const val WAIT_MS = 2_000L
        const val MAX_TEXT = 1L shl 20
        const val BLOCK = 4 * 1024 * 1024
    }
}
