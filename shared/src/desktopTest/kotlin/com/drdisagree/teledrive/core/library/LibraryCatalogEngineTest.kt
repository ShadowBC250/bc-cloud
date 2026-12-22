package com.drdisagree.teledrive.core.library

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCatalogEngineTest {

    private fun hash(seed: String) = seed.padEnd(64, '0').take(64).lowercase().map { if (it in "0123456789abcdef") it else 'a' }.joinToString("")

    private fun file(path: String, seed: String = path, size: Long = 10, ready: Boolean = true) =
        LibraryFile(path, size, hash(seed.filter { it.isLetterOrDigit() }), ready)

    private fun input(
        systems: Map<String, List<LibraryFile>>,
        catalog: String? = null,
        settled: Boolean = true,
        removals: Boolean = true,
        create: Boolean = true,
        texts: Map<String, String> = emptyMap(),
        covers: CoverResolver = CoverResolver.NONE,
        retry: Set<String> = emptySet(),
        folders: Set<String> = systems.keys
    ) = LibraryEngineInput(
        systems = systems, folders = folders, catalogText = catalog, settled = settled,
        allowRemovals = removals, allowCreate = create,
        readText = { sys, f -> texts["$sys/${f.path}"] }, covers = covers, coverRetry = retry,
        now = { "2026-01-01T00:00:00+00:00" }
    )

    private fun ids(text: String) = CatalogJson.games(CatalogJson.parse(text)).map(CatalogJson::id)

    private fun built(systems: Map<String, List<LibraryFile>>): String =
        LibraryCatalogEngine.plan(input(systems)).newCatalog!!

    @Test
    fun `a game only enters when every file has finished uploading`() {
        val half = LibraryCatalogEngine.plan(input(mapOf("nes" to listOf(file("A (USA).nes", ready = false)))))
        assertNull(half.newCatalog)
        assertEquals(1, half.pending)
        val done = LibraryCatalogEngine.plan(input(mapOf("nes" to listOf(file("A (USA).nes")))))
        assertEquals(listOf("nes/a-usa"), ids(done.newCatalog!!))
    }

    @Test
    fun `cue and bin are one game and wait for the last file`() {
        val cue = file("G.cue")
        val texts = mapOf("psx/G.cue" to "FILE \"G.bin\" BINARY\n")
        val waiting = LibraryCatalogEngine.plan(
            input(mapOf("psx" to listOf(cue, file("G.bin", ready = false))), texts = texts)
        )
        assertNull(waiting.newCatalog)
        val whole = LibraryCatalogEngine.plan(input(mapOf("psx" to listOf(cue, file("G.bin"))), texts = texts))
        val game = CatalogJson.games(CatalogJson.parse(whole.newCatalog!!)).single()
        assertEquals(listOf("roms/psx/G.cue", "roms/psx/G.bin"), CatalogJson.paths(game))
    }

    @Test
    fun `a cue whose bin has not arrived is pending while copying and a warning once settled`() {
        val systems = mapOf("psx" to listOf(file("G.cue")))
        val texts = mapOf("psx/G.cue" to "FILE \"G.bin\" BINARY\n")
        val copying = LibraryCatalogEngine.plan(input(systems, settled = false, texts = texts))
        assertNull(copying.newCatalog)
        assertTrue(copying.warnings.isEmpty())
        assertEquals(1, copying.pending)
        val settled = LibraryCatalogEngine.plan(input(systems, settled = true, texts = texts))
        assertNull(settled.newCatalog)
        assertEquals(listOf(LibraryWarning("roms/psx/G.cue", "incompleto")), settled.warnings)
    }

    @Test
    fun `folders and loose bins wait until the copy has settled`() {
        val systems = mapOf(
            "ps3" to listOf(file("God.ps3dir/PS3_GAME/EBOOT.BIN"), file("God.ps3dir/PARAM.SFO")),
            "nes" to listOf(file("Part.bin"))
        )
        val copying = LibraryCatalogEngine.plan(input(systems, settled = false))
        assertNull(copying.newCatalog)
        assertEquals(2, copying.pending)
        val settled = LibraryCatalogEngine.plan(input(systems, settled = true))
        assertEquals(listOf("nes/part", "ps3/god-ps3dir"), ids(settled.newCatalog!!))
    }

    @Test
    fun `deleting a game removes it and renaming replaces it`() {
        val before = built(
            mapOf("nes" to listOf(file("A.nes"), file("B.nes"), file("C.nes")))
        )
        val deleted = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("A.nes"), file("B.nes"))), catalog = before)
        )
        assertEquals(listOf("nes/c"), deleted.removed)
        assertEquals(listOf("nes/a", "nes/b"), ids(deleted.newCatalog!!))

        val renamed = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("A.nes"), file("B.nes"), file("C.nes").copy(path = "Cee.nes"))), catalog = before)
        )
        assertEquals(listOf("nes/c"), renamed.removed)
        assertEquals(listOf("nes/cee"), renamed.added)
        assertEquals(listOf("nes/a", "nes/b", "nes/cee"), ids(renamed.newCatalog!!))
    }

    @Test
    fun `nothing is removed while the cloud tree is not fully loaded`() {
        val before = built(mapOf("nes" to listOf(file("A.nes"), file("B.nes"))))
        val plan = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("A.nes"))), catalog = before, removals = false)
        )
        assertTrue(plan.removed.isEmpty())
        assertNull(plan.newCatalog)
    }

    @Test
    fun `games of a system folder that is missing are kept with a warning`() {
        val before = built(mapOf("nes" to listOf(file("A.nes")), "psx" to listOf(file("P.iso"))))
        val plan = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("A.nes"))), catalog = before, folders = setOf("nes"))
        )
        assertTrue(plan.removed.isEmpty())
        assertEquals(listOf(LibraryWarning("psx", "pasta_ausente")), plan.warnings)
    }

    @Test
    fun `a game with only some of its files gone stays and is reported`() {
        val systems = mapOf("psx" to listOf(file("G.cue"), file("G.bin")))
        val texts = mapOf("psx/G.cue" to "FILE \"G.bin\" BINARY\n")
        val before = LibraryCatalogEngine.plan(input(systems, texts = texts)).newCatalog!!
        val plan = LibraryCatalogEngine.plan(
            input(mapOf("psx" to listOf(file("G.cue"))), catalog = before, texts = texts)
        )
        assertTrue(plan.removed.isEmpty())
        assertTrue(plan.warnings.any { it.reason == "jogo_incompleto" })
    }

    @Test
    fun `a list with less than half of the games is never written`() {
        val all = (1..6).map { file("G$it.nes") }
        val before = built(mapOf("nes" to all))
        val plan = LibraryCatalogEngine.plan(input(mapOf("nes" to all.take(2)), catalog = before))
        assertNull(plan.newCatalog)
        assertEquals(LibraryCatalogEngine.B_MASS_REMOVAL, plan.blocked)
        val fine = LibraryCatalogEngine.plan(input(mapOf("nes" to all.take(4)), catalog = before))
        assertNotNull(fine.newCatalog)
        assertEquals(2, fine.removed.size)
    }

    @Test
    fun `a missing list is created only when allowed, an unreadable one is never replaced`() {
        val systems = mapOf("nes" to listOf(file("A.nes")))
        assertEquals(LibraryCatalogEngine.B_NO_CATALOG, LibraryCatalogEngine.plan(input(systems, create = false)).blocked)
        assertNotNull(LibraryCatalogEngine.plan(input(systems, create = true)).newCatalog)
        val bad = LibraryCatalogEngine.plan(input(systems, catalog = "{not json"))
        assertNull(bad.newCatalog)
        assertEquals(LibraryCatalogEngine.B_BAD_CATALOG, bad.blocked)
    }

    @Test
    fun `the same content is not listed twice and a second pass writes nothing`() {
        val systems = mapOf(
            "nes" to listOf(file("A.nes", seed = "same"), file("Copy of A.nes", seed = "same"))
        )
        val first = LibraryCatalogEngine.plan(input(systems))
        assertEquals(1, ids(first.newCatalog!!).size)
        val again = LibraryCatalogEngine.plan(input(systems, catalog = first.newCatalog))
        assertNull(again.newCatalog)
        assertTrue(again.added.isEmpty())
    }

    @Test
    fun `what the engine does not know about stays in the catalog`() {
        val existing = """
{
  "versao": 1,
  "atualizado": "2025-01-01T00:00:00+00:00",
  "colecao": "minha",
  "jogos": [
    {
      "id": "nes/old",
      "titulo": "Old",
      "sistema": "nes",
      "campo_novo": [1, 2],
      "arquivos": [
        {
          "caminho": "roms/nes/Old.nes",
          "tamanho": 10,
          "sha256": "${hash("old")}"
        }
      ]
    }
  ]
}"""
        val plan = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("Old.nes"), file("New.nes"))), catalog = existing)
        )
        val root = CatalogJson.parse(plan.newCatalog!!)
        assertEquals("minha", root["colecao"]!!.jsonPrimitive.content)
        val old = CatalogJson.games(root).first { CatalogJson.id(it) == "nes/old" }
        assertEquals(2, old["campo_novo"]!!.jsonArray.size)
        assertEquals(2, CatalogJson.games(root).size)
    }

    @Test
    fun `doubtful things are reported with a reason and never listed`() {
        val systems = mapOf(
            "nes" to listOf(file("Odd.xyz"), file("Empty.nes", size = 0), file("_LEIA-ME.txt"), file("Fine.nes")),
            "amiga" to listOf(file("Game.adf"), file("run.sh"), file("start.desktop")),
            "naoexiste" to listOf(file("X.rom"))
        )
        val plan = LibraryCatalogEngine.plan(input(systems))
        assertEquals(listOf("amiga/game", "nes/fine"), ids(plan.newCatalog!!))
        val reasons = plan.warnings.associate { it.subject to it.reason }
        assertEquals("extensao_estranha", reasons["roms/nes/Odd.xyz"])
        assertEquals("vazio", reasons["roms/nes/Empty.nes"])
        assertEquals("sistema_desconhecido", reasons["roms/naoexiste"])
        assertFalse(reasons.keys.any { it.contains("LEIA") || it.endsWith(".sh") || it.endsWith(".desktop") })
    }

    @Test
    fun `no hash means the game waits, and a failed upload is reported`() {
        val noHash = LibraryFile("A.nes", 10, null, ready = true)
        val plan = LibraryCatalogEngine.plan(input(mapOf("nes" to listOf(noHash))))
        assertNull(plan.newCatalog)
        assertTrue(plan.warnings.any { it.reason == "sem_hash" })
        val failed = LibraryCatalogEngine.plan(input(mapOf("nes" to listOf(file("B.nes").copy(ready = false, failed = true)))))
        assertTrue(failed.warnings.any { it.reason == "envio_falhou" })
    }

    @Test
    fun `without internet the game enters without a cover and the cover is tried again later`() {
        val offline = CoverResolver { _, _ -> CoverResult.Offline }
        val first = LibraryCatalogEngine.plan(input(mapOf("nes" to listOf(file("A (USA).nes"))), covers = offline))
        assertTrue(CatalogJson.games(CatalogJson.parse(first.newCatalog!!)).single()["capa"] is kotlinx.serialization.json.JsonNull)
        assertEquals(setOf("nes/a-usa"), first.coverRetry)
        val online = CoverResolver { _, _ -> CoverResult.Found("https://example.test/a.png") }
        val second = LibraryCatalogEngine.plan(
            input(mapOf("nes" to listOf(file("A (USA).nes"))), catalog = first.newCatalog, covers = online, retry = first.coverRetry)
        )
        val game = CatalogJson.games(CatalogJson.parse(second.newCatalog!!)).single()
        assertEquals("https://example.test/a.png", game["capa"]!!.jsonPrimitive.content)
        assertTrue(second.added.isEmpty())
    }

    @Test
    fun `json is written like python does`() {
        val text = CatalogJson.encode(
            kotlinx.serialization.json.buildJsonObject {
                put("a", "Ã©\"\\\n\t\u0001")
                put("lista", kotlinx.serialization.json.buildJsonArray { })
                put("vazio", kotlinx.serialization.json.buildJsonObject { })
            }
        )
        assertEquals("{\n  \"a\": \"Ã©\\\"\\\\\\n\\t\\u0001\",\n  \"lista\": [],\n  \"vazio\": {}\n}", text)
    }
}
