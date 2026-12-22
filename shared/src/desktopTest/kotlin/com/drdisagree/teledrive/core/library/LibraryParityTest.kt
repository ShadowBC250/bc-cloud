package com.drdisagree.teledrive.core.library

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The Python tool (`tools/biblioteca/teledrive_biblioteca.py`) is the reference: the same files must
 * give the same catalog, byte for byte, and the same doubts.
 */
class LibraryParityTest {

    private val fixed = "2026-01-01T00:00:00+00:00"

    private fun repoRoot(): File? {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "tools/biblioteca/teledrive_biblioteca.py").isFile) return dir
            dir = dir.parentFile
        }
        return null
    }

    private fun sha(f: File): String =
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private val driver = """
import sys, json, re, importlib.util
from pathlib import Path
spec = importlib.util.spec_from_file_location('tb', sys.argv[1]); tb = importlib.util.module_from_spec(spec); spec.loader.exec_module(tb)
FIX = '$fixed'
tb.agora = lambda: FIX
root = Path(sys.argv[2])
class E:
    def sha_origem(self, p): return tb.sha256_arquivo(p)
class Cat: jogos = []
cat = Cat(); cat.jogos = []
ocupados = set(); pulados = []
for sysdir in sorted(p for p in (root/'roms').iterdir() if p.is_dir()):
    sis = sysdir.name
    r = tb.varrer_sistema(sysdir, sis)
    for item in r['itens']:
        base_id = f"{sis}/{tb.slug(item['nome'])}"
        bloqueio = set(item['motivos']) & (tb.MOTIVOS_FIXOS | tb.MOTIVOS_BLOQUEIAM)
        if bloqueio:
            pulados.append(f"roms/{sis}/{item['relativo']}|{','.join(sorted(bloqueio))}")
            continue
        dup, _ = tb.achar_duplicado(item, cat, E(), None)
        if dup: continue
        jid = tb.id_livre(base_id, item, ocupados)
        registro = [{"caminho": "roms/" + sis + "/" + a.relative_to(sysdir).as_posix(), "tamanho": a.stat().st_size, "sha256": tb.sha256_arquivo(a)} for a in item['arquivos']]
        titulo = tb.titulo_do_arquivo(sis, item["nome"])
        cat.jogos.append(tb.montar_jogo(jid, titulo, sis, item['origem'], registro, item['tamanho'], None, tipo=item['tipo']))
        ocupados.add(jid)
cat.jogos.sort(key=lambda j: (j["sistema"], j["titulo"].lower()))
out = {"versao": 1, "atualizado": FIX, "jogos": cat.jogos}
sys.stdout.buffer.write(json.dumps({"catalogo": json.dumps(out, ensure_ascii=False, indent=2), "pulados": sorted(pulados)}).encode('utf-8'))
"""

    private fun runPython(root: File, script: File): Pair<String, List<String>>? {
        val py = listOf("python", "python3").firstOrNull {
            runCatching { ProcessBuilder(it, "-c", "print(1)").start().waitFor(10, TimeUnit.SECONDS) }.getOrDefault(false)
        } ?: return null
        val tmp = Files.createTempFile("parity", ".py").toFile().apply { writeText(driver) }
        try {
            val p = ProcessBuilder(py, "-X", "utf8", tmp.path, script.path, root.path)
                .redirectErrorStream(false).start()
            val out = p.inputStream.readBytes().toString(Charsets.UTF_8)
            val err = p.errorStream.readBytes().toString(Charsets.UTF_8)
            p.waitFor(60, TimeUnit.SECONDS)
            check(p.exitValue() == 0) { "python failed: $err" }
            val json = kotlinx.serialization.json.Json.parseToJsonElement(out).let { it as kotlinx.serialization.json.JsonObject }
            val cat = (json["catalogo"] as kotlinx.serialization.json.JsonPrimitive).content
            val skipped = (json["pulados"] as kotlinx.serialization.json.JsonArray)
                .map { (it as kotlinx.serialization.json.JsonPrimitive).content }
            return cat to skipped
        } finally {
            tmp.delete()
        }
    }

    private fun write(root: File, path: String, text: String = path) {
        File(root, path).apply { parentFile.mkdirs() }.writeText(text)
    }

    private fun tree(root: File, sys: String): List<LibraryFile> {
        val base = File(root, "roms/$sys")
        return base.walkTopDown().filter { it.isFile }.map {
            LibraryFile(it.relativeTo(base).invariantSeparatorsPath, it.length(), sha(it))
        }.toList()
    }

    @Test
    fun `same files give the same catalog as the python tool`() {
        val repo = repoRoot()
        assumeTrue("python tool not found", repo != null)
        val script = File(repo, "tools/biblioteca/teledrive_biblioteca.py")
        val root = Files.createTempDirectory("biblioteca-").toFile()
        try {
            // nes: plain, PT-BR container, region tags, articles, repeated names, a support folder
            write(root, "roms/nes/Super Mario Bros. (USA).nes", "mario")
            write(root, "roms/nes/Legend of Zelda, The (USA).nes", "zelda")
            write(root, "roms/nes/PT-BR/Mega Man 2 [BR].nes", "megaman")
            write(root, "roms/nes/PT-BR/Contra (Brazil).nes", "contra")
            write(root, "roms/nes/Duplicado (USA).nes", "mario")
            write(root, "roms/nes/media/cover.png", "png")
            write(root, "roms/nes/_LEIA-ME.txt", "readme")
            write(root, "roms/nes/.hidden", "x")
            write(root, "roms/nes/Strange.xyz", "strange")
            write(root, "roms/nes/Empty (USA).nes", "")
            write(root, "roms/nes/Same Name.nes", "a")
            write(root, "roms/nes/Same Name.zip", "b")
            // psx: cue+bin, m3u with two discs, loose bin, missing file in a cue
            write(root, "roms/psx/Game One (USA).cue", "FILE \"Game One (USA).bin\" BINARY\r\n  TRACK 01 MODE2/2352\r\n")
            write(root, "roms/psx/Game One (USA).bin", "disc one data")
            write(root, "roms/psx/Two (USA) (Disc 1).cue", "FILE \"Two (USA) (Disc 1).bin\" BINARY\n")
            write(root, "roms/psx/Two (USA) (Disc 1).bin", "two one")
            write(root, "roms/psx/Two (USA) (Disc 2).cue", "FILE \"Two (USA) (Disc 2).bin\" BINARY\n")
            write(root, "roms/psx/Two (USA) (Disc 2).bin", "two two")
            write(root, "roms/psx/Two (USA).m3u", "Two (USA) (Disc 1).cue\nTwo (USA) (Disc 2).cue\n")
            write(root, "roms/psx/Loose.bin", "loose")
            write(root, "roms/psx/Broken.cue", "FILE \"gone.bin\" BINARY\n")
            // dreamcast gdi
            write(root, "roms/dreamcast/Shenmue (USA).gdi", "3\n1 0 4 2352 \"track01.bin\" 0\n2 450 0 2352 \"track02.raw\" 0\n3 45000 4 2352 track03.bin 0\n")
            write(root, "roms/dreamcast/track01.bin", "t1")
            write(root, "roms/dreamcast/track02.raw", "t2")
            write(root, "roms/dreamcast/track03.bin", "t3")
            // ps3: folder games
            write(root, "roms/ps3/God of War.ps3dir/PS3_GAME/USRDIR/EBOOT.BIN", "eboot")
            write(root, "roms/ps3/God of War.ps3dir/PS3_GAME/PARAM.SFO", "sfo")
            write(root, "roms/ps3/Plain Folder/data.bin", "plain")
            write(root, "roms/ps3/Empty Folder/.keep", "")
            // arcade: a coded name gets its real title, a BIOS is skipped, an unknown code keeps its name
            write(root, "roms/cps2/avsp.zip", "avsp rom")
            write(root, "roms/neogeo/mslug.zip", "mslug rom")
            write(root, "roms/neogeo/neogeo.zip", "bios")
            write(root, "roms/neogeo/unknowncode.zip", "other")
            write(root, "roms/neogeo/uni-bios_4_0.rom", "unibios")
            write(root, "roms/neogeo/mslug5-5a.zip", "mslug5 alt")
            write(root, "roms/neogeo/mslug5.zip", "mslug5")
            write(root, "roms/neogeo/garou.zip", "garou")
            write(root, "roms/neogeo/fatfury1.zip", "ff1")
            write(root, "roms/neogeo/3countb.zip", "3cb")
            // snes with accents and quotes in names
            write(root, "roms/snes/Pokémon: Edição \"Azul\" (Brazil).sfc", "poke")
            write(root, "roms/snes/Final Fantasy III (USA).sfc", "ff3")

            val (pyCatalog, pySkipped) = runPython(root, script)!!
            val input = LibraryEngineInput(
                systems = File(root, "roms").listFiles()!!.filter { it.isDirectory }.associate { it.name to tree(root, it.name) },
                folders = emptySet(), catalogText = null, settled = true, allowRemovals = true, allowCreate = true,
                readText = { sys, f -> File(root, "roms/$sys/${f.path}").readText() },
                covers = CoverResolver.NONE, now = { fixed }
            )
            val plan = LibraryCatalogEngine.plan(input)
            assertEquals(pyCatalog, plan.newCatalog)
            val skipped = plan.warnings.map { "${it.subject}|${it.reason}" }.sorted()
            assertEquals(pySkipped.filterNot { it.endsWith("|bios") }, skipped)
        } finally {
            root.deleteRecursively()
        }
    }
}
