package com.drdisagree.teledrive.desktop.files

import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.files.LocalCleanup
import com.drdisagree.teledrive.core.files.LocalCopyDeleter
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * Deletes only files the app itself wrote: its data folder and its download folder (…/TeleDrive).
 * A file the user picked to send is used in place, without a copy, so its local path is the user's
 * own file (a ROM of the collection, say): that one is never deleted, only unlinked by the caller.
 */
class DesktopLocalCopyDeleter(private val roots: () -> List<File>) : LocalCopyDeleter {

    constructor(storagePaths: AppStoragePaths, settingsRepository: SettingsRepository) : this({
        val configured = runCatching { runBlocking { settingsRepository.preferences.first() }.downloadDirectory }.getOrNull()
        val downloads = File(configured?.let(::File) ?: File(System.getProperty("user.home"), "Downloads"), "TeleDrive")
        listOf(storagePaths.filesDir.parentFile ?: storagePaths.filesDir, storagePaths.cacheDir, downloads)
    })

    override fun ownsPath(path: String): Boolean = isInside(path, roots())

    override fun delete(paths: List<String>): LocalCleanup {
        val roots = roots()
        var deleted = 0
        for (path in paths) {
            if (!isInside(path, roots)) continue
            val file = File(path)
            if (!file.exists() || file.delete()) deleted++
        }
        return LocalCleanup(deletedCount = deleted)
    }

    override fun needsUserConsent(): Boolean = false

    override fun isGone(path: String): Boolean = !File(path).exists()

    companion object {
        /** Resolves "..", links and case before comparing, so no path can step out of a root. */
        fun isInside(path: String, roots: List<File>): Boolean {
            val target = real(File(path).toPath()) ?: return false
            return roots.any { root -> real(root.toPath())?.let { target != it && target.startsWith(it) } == true }
        }

        private fun real(path: Path): Path? = runCatching {
            val abs = path.toAbsolutePath().normalize()
            if (Files.exists(abs)) abs.toRealPath()
            else abs.parent?.let { parent -> real(parent)?.resolve(abs.fileName) } ?: abs
        }.getOrNull()
    }
}
