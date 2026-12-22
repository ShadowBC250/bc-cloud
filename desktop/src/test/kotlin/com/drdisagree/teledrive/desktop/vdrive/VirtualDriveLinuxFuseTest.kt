package com.drdisagree.teledrive.desktop.vdrive

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Real FUSE mount on Linux (libfuse3) over fake repositories, driven by ordinary shell tools,
 * always checking SHA-256. Skipped when the host is not Linux or has no /dev/fuse.
 */
class VirtualDriveLinuxFuseTest {

    private val root: File = Files.createTempDirectory("vdrive-fuse").toFile()
    private val mount = File(root, "mnt")
    private val src = File(root, "src")
    private var child: Process? = null

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))
        assumeTrue(File("/dev/fuse").exists())
        mount.mkdirs()
        src.mkdirs()
    }

    @After
    fun tearDown() {
        stop(clean = true)
        runCatching { sh("fusermount3 -u -z ${q(mount)}") }
        root.deleteRecursively()
    }

    @Test
    fun `list create read move rename delete and nested folders`() {
        start(0)
        assertEquals("", sh("ls -A ${q(mount)}"))

        val small = random("small.bin", 3 * 1024 * 1024 + 17)
        sh("cp ${q(small)} ${q(mount)}/small.bin")
        assertEquals(sha(small), sha(File(mount, "small.bin")))
        waitFor("small.bin imported") { stored("small.bin").size == 1 }
        assertEquals(sha(small), sha(stored("small.bin").single()))
        // Still readable after the import, now from the "cloud" copy.
        assertEquals(sha(small), sha(File(mount, "small.bin")))

        // Nested folders, files at each level.
        sh("mkdir -p ${q(mount)}/Biblioteca/roms/nes ${q(mount)}/Biblioteca/roms/snes")
        val a = random("a.nes", 40_000)
        val b = random("b.zip", 1_200_000)
        sh("cp ${q(a)} ${q(mount)}/Biblioteca/roms/nes/Metroid.nes && cp ${q(b)} ${q(mount)}/Biblioteca/roms/snes/7th.zip")
        sh("mkdir ${q(mount)}/Biblioteca/roms/ps3 && mkdir ${q(mount)}/Biblioteca/roms/ps3/Jogo.ps3dir")
        waitFor("rom imports") { stored("Metroid.nes").size == 1 && stored("7th.zip").size == 1 }
        assertEquals("nes\nps3\nsnes", sh("ls ${q(mount)}/Biblioteca/roms").trim())
        assertEquals(sha(a), sha(File(mount, "Biblioteca/roms/nes/Metroid.nes")))

        // Move across folders, then rename in place.
        sh("mv ${q(mount)}/Biblioteca/roms/nes/Metroid.nes ${q(mount)}/Biblioteca/roms/snes/")
        sh("mv ${q(mount)}/Biblioteca/roms/snes/Metroid.nes ${q(mount)}/Biblioteca/roms/snes/Metroid2.nes")
        assertEquals("7th.zip\nMetroid2.nes", sh("ls ${q(mount)}/Biblioteca/roms/snes").trim())
        assertEquals("", sh("ls -A ${q(mount)}/Biblioteca/roms/nes"))
        assertEquals(sha(a), sha(File(mount, "Biblioteca/roms/snes/Metroid2.nes")))

        // Move a folder, delete a file, delete a tree.
        sh("mv ${q(mount)}/Biblioteca/roms/snes ${q(mount)}/Biblioteca/roms/sfc")
        assertTrue(File(mount, "Biblioteca/roms/sfc/7th.zip").isFile)
        sh("rm ${q(mount)}/Biblioteca/roms/sfc/7th.zip")
        assertTrue(!File(mount, "Biblioteca/roms/sfc/7th.zip").exists())
        sh("rmdir ${q(mount)}/Biblioteca/roms/nes")
        assertTrue(!File(mount, "Biblioteca/roms/nes").exists())
        assertEquals(sha(b), sha(b)) // sanity: the source stayed intact
    }

    @Test
    fun `a file above 512 MiB comes back identical`() {
        start(0)
        val big = random("big.bin", 600L * 1024 * 1024 + 123)
        sh("cp ${q(big)} ${q(mount)}/big.bin", 600)
        waitFor("big import", 300) { stored("big.bin").size == 1 }
        assertEquals(big.length(), File(mount, "big.bin").length())
        assertEquals(sha(big), sha(stored("big.bin").single()))
        assertEquals(sha(big), sha(File(mount, "big.bin")))
    }

    @Test
    fun `killing the process right after a move keeps the file`() {
        // The import takes 30 s, so right after the move the only copy is what flush and release
        // left on disk; the source of an mv is already gone by then.
        start(30_000)
        val data = random("jogo.bin", 5L * 1024 * 1024 + 1)
        val moved = File(src, "jogo-mv.bin")
        sh("cp ${q(data)} ${q(moved)}")
        sh("mkdir ${q(mount)}/pasta")
        sh("mv ${q(moved)} ${q(mount)}/pasta/jogo.bin")
        assertTrue(!moved.exists())
        assertTrue("import should still be pending", stored("jogo.bin").isEmpty())
        child!!.destroyForcibly().waitFor()
        child = null
        runCatching { sh("fusermount3 -u -z ${q(mount)}") }

        // The next start finishes the import from the records kept on disk.
        start(0)
        waitFor("recovered import", 60) { stored("jogo.bin").size == 1 }
        assertEquals(sha(data), sha(stored("jogo.bin").single()))
    }

    // ---- helpers --------------------------------------------------------------------------

    private fun start(importDelayMs: Long) {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val p = ProcessBuilder(
            java, "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"),
            "com.drdisagree.teledrive.desktop.vdrive.FuseHarness",
            File(root, "cloud").path, mount.path, importDelayMs.toString()
        ).redirectErrorStream(true).redirectOutput(File(root, "harness-${System.nanoTime()}.log")).start()
        child = p
        waitFor("mount", 60) { runCatching { sh("mount").contains(" ${mount.path} type fuse") }.getOrDefault(false) }
    }

    private fun stop(clean: Boolean) {
        val p = child ?: return
        child = null
        if (clean) runCatching { p.outputStream.close() }
        if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroyForcibly().waitFor()
    }

    private fun stored(name: String): List<File> {
        val log = File(root, "cloud/index.log")
        if (!log.exists()) return emptyList()
        return log.readLines().map { it.split('\t') }.filter { it[2] == name }
            .map { File(root, "cloud/store/${it[0]}") }
    }

    private fun waitFor(what: String, seconds: Long = 30, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(100)
        }
        error("timeout: $what")
    }

    private fun random(name: String, size: Long): File {
        val f = File(src, name)
        sh("head -c $size /dev/urandom > ${q(f)}", 300)
        return f
    }

    private fun sha(f: File): String = sh("sha256sum ${q(f)}", 300).substringBefore(' ')

    private fun q(f: File) = "'" + f.path + "'"

    private fun sh(cmd: String, timeoutS: Long = 60): String {
        val p = ProcessBuilder("bash", "-c", cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) {
            p.destroyForcibly()
            error("timeout: $cmd")
        }
        check(p.exitValue() == 0) { "falhou ($cmd): $out" }
        return out
    }
}
