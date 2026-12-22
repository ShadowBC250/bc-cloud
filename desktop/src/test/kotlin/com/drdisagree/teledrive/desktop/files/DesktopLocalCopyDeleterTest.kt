package com.drdisagree.teledrive.desktop.files

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Freeing space must never delete the user's own files: only the app's copies. */
class DesktopLocalCopyDeleterTest {

    private val base = Files.createTempDirectory("deleter").toFile()
    private val app = File(base, "TeleDrive").apply { mkdirs() }
    private val collection = File(base, "colecao/roms/nes").apply { mkdirs() }
    private val deleter = DesktopLocalCopyDeleter { listOf(app) }

    @After fun clean() { base.deleteRecursively() }

    private fun file(dir: File, name: String) = File(dir, name).apply { writeBytes(ByteArray(10)) }

    @Test
    fun deletesTheAppsOwnCopy() {
        val copy = file(File(app, "files/import").apply { mkdirs() }, "a.nes")
        assertTrue(deleter.ownsPath(copy.path))
        assertEquals(1, deleter.delete(listOf(copy.path)).deletedCount)
        assertFalse(copy.exists())
    }

    @Test
    fun neverDeletesAFileOutsideTheAppFolders() {
        val rom = file(collection, "Excitebike (USA).nes")
        assertFalse(deleter.ownsPath(rom.path))
        assertEquals(0, deleter.delete(listOf(rom.path)).deletedCount)
        assertTrue(rom.exists())
    }

    @Test
    fun dotDotCannotStepOutOfTheAppFolder() {
        val rom = file(collection, "b.nes")
        val sneaky = File(app, "../colecao/roms/nes/b.nes").path
        assertFalse(deleter.ownsPath(sneaky))
        deleter.delete(listOf(sneaky))
        assertTrue(rom.exists())
    }

    @Test
    fun aPrefixLookalikeFolderIsNotTheAppFolder() {
        val other = file(File(base, "TeleDriveOther").apply { mkdirs() }, "c.nes")
        assertFalse(deleter.ownsPath(other.path))
        deleter.delete(listOf(other.path))
        assertTrue(other.exists())
    }

    @Test
    fun aLinkInsideTheAppFolderToAUserFileIsNotDeleted() {
        val rom = file(collection, "d.nes")
        val link = File(app, "link.nes")
        val made = runCatching { Files.createSymbolicLink(link.toPath(), rom.toPath()) }.isSuccess
        assumeTrue("symbolic links need a privilege on this machine", made)
        assertFalse(deleter.ownsPath(link.path))
        deleter.delete(listOf(link.path))
        assertTrue(rom.exists())
    }

    @Test
    fun aLinkedAppFolderStillCountsAsTheApp() {
        val realApp = File(base, "real-app").apply { mkdirs() }
        val linkedApp = File(base, "linked-app")
        val made = runCatching { Files.createSymbolicLink(linkedApp.toPath(), realApp.toPath()) }.isSuccess
        assumeTrue("symbolic links need a privilege on this machine", made)
        val copy = file(realApp, "e.nes")
        val viaLink = DesktopLocalCopyDeleter { listOf(linkedApp) }
        assertTrue(viaLink.ownsPath(copy.path))
    }

    /** A Windows junction needs no privilege, unlike a symbolic link. */
    private fun junction(link: File, target: File): Boolean {
        if (!System.getProperty("os.name").startsWith("Windows", true)) return false
        val p = ProcessBuilder("cmd", "/c", "mklink", "/J", link.absolutePath, target.absolutePath)
            .redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        return p.waitFor() == 0 && link.exists()
    }

    @Test
    fun aJunctionInsideTheAppFolderToTheCollectionIsNotTheApp() {
        val rom = file(collection, "f.nes")
        val link = File(app, "colecao-link")
        assumeTrue("junctions are a Windows thing", junction(link, collection))
        val viaLink = File(link, "f.nes")
        assertTrue(viaLink.exists())
        assertFalse(deleter.ownsPath(viaLink.path))
        assertEquals(0, deleter.delete(listOf(viaLink.path)).deletedCount)
        assertTrue(rom.exists())
        link.delete() // removes only the junction
    }
}
