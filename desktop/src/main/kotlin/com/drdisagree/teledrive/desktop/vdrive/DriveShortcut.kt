package com.drdisagree.teledrive.desktop.vdrive

import com.drdisagree.teledrive.presentation.platform.LibraryDrive
import java.awt.Desktop

/** "Abrir T:" in the window: names the mounted drive and opens it in Explorer. Only reads. */
class DriveShortcut(private val drive: VirtualDriveManager) : LibraryDrive {

    override val label: String?
        get() = drive.mountPoint?.toString()?.trimEnd('\\', '/')?.takeIf { it.isNotEmpty() }

    override fun open(): Boolean {
        val path = drive.mountPoint ?: return false
        return runCatching {
            if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                ProcessBuilder("explorer.exe", path.toString()).start()
            } else {
                Desktop.getDesktop().open(path.toFile())
            }
        }.isSuccess
    }

    override fun reveal(relativePath: String): Boolean {
        val root = drive.mountPoint ?: return false
        val target = root.resolve(relativePath.replace('/', java.io.File.separatorChar))
        return runCatching {
            if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                ProcessBuilder(revealCommand(target.toString())).start()
            } else {
                Desktop.getDesktop().open(target.parent.toFile())
            }
        }.isSuccess
    }

    companion object {
        /**
         * Explorer wants quotes around the path only: with the switch inside them (what Java does to
         * one "/select,C:\\a b" argument) it opens Documents instead.
         */
        fun revealCommand(path: String): List<String> = listOf("explorer.exe", "/select,", "\"$path\"")
    }
}
