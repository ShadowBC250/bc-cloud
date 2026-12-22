package com.drdisagree.teledrive.core.library

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/** Something in the library that needs the user: where, and why (a code the screen turns into text). */
data class LibraryWarning(val subject: String, val reason: String)

class LibraryEngineInput(
    /** System folder name -> its files, paths relative to that folder. */
    val systems: Map<String, List<LibraryFile>>,
    /** System folders that exist in the cloud, even when empty. */
    val folders: Set<String>,
    /** `catalogo.json` as read from the cloud; null when there is none. */
    val catalogText: String?,
    /** The folder has been quiet and nothing is uploading: doubts can be reported, folders listed. */
    val settled: Boolean,
    /** The cloud tree is fully loaded, so a missing file really is a deleted one. */
    val allowRemovals: Boolean,
    /** A missing catalog may be created from scratch (only when that is certain). */
    val allowCreate: Boolean,
    val readText: (system: String, file: LibraryFile) -> String?,
    val covers: CoverResolver,
    /** Games added while offline that still have no cover. */
    val coverRetry: Set<String> = emptySet(),
    val now: () -> String = { CatalogJson.now() }
)

class LibraryPlan(
    /** The new `catalogo.json`; null when nothing has to be written. */
    val newCatalog: String?,
    val added: List<String>,
    val removed: List<String>,
    val warnings: List<LibraryWarning>,
    /** Items that wait for an upload to finish. */
    val pending: Int,
    /** Why nothing was written although something changed. */
    val blocked: String?,
    /** Games still without a cover because the network failed. */
    val coverRetry: Set<String>,
    val total: Int
)

/**
 * Decides what the catalog should say about the cloud tree. Pure: no disk, no network of its own, so it
 * can be tested against the Python tool with the same files. The service around it only supplies the
 * tree and writes the result.
 */
object LibraryCatalogEngine {
    const val B_NO_CATALOG = "sem_catalogo"
    const val B_BAD_CATALOG = "catalogo_ilegivel"
    const val B_MASS_REMOVAL = "remocao_em_massa"
    const val B_DUPLICATE_IDS = "ids_repetidos"

    const val W_UNKNOWN_SYSTEM = "sistema_desconhecido"
    const val W_PARTIAL_GAME = "jogo_incompleto"
    const val W_SYSTEM_MISSING = "pasta_ausente"
    const val W_UPLOAD_FAILED = "envio_falhou"
    const val W_NO_HASH = "sem_hash"

    private val DOUBT = LibraryScanner.BLOCKING + LibraryScanner.FIXED

    fun plan(input: LibraryEngineInput): LibraryPlan {
        val parsed: JsonObject = try {
            when (input.catalogText) {
                null -> if (input.allowCreate) CatalogJson.empty(input.now()) else return blocked(B_NO_CATALOG)
                else -> CatalogJson.parse(input.catalogText)
            }
        } catch (e: Exception) {
            return blocked(B_BAD_CATALOG)
        }
        val catalog = parsed
        val existingGames: List<JsonObject> = try {
            CatalogJson.games(catalog)
        } catch (e: Exception) {
            return blocked(B_BAD_CATALOG)
        }

        val warnings = mutableListOf<LibraryWarning>()
        var pending = 0
        val present = HashSet<String>()
        for ((sys, files) in input.systems) for (f in files) present += LibraryScanner.norm("roms/$sys/${f.path}")

        // Games whose files are all gone from the cloud are gone from the list; half-gone ones stay.
        val removed = mutableListOf<String>()
        var games = existingGames
        if (input.allowRemovals) {
            games = existingGames.filter { game ->
                val paths = CatalogJson.paths(game)
                val here = paths.count { LibraryScanner.norm(it) in present }
                val system = game["sistema"]?.jsonPrimitive?.content ?: ""
                when {
                    paths.isEmpty() || here == paths.size -> true
                    here > 0 -> {
                        if (input.settled) warnings += LibraryWarning(CatalogJson.id(game), W_PARTIAL_GAME)
                        true
                    }
                    system !in input.folders -> {
                        if (input.settled) warnings += LibraryWarning(system, W_SYSTEM_MISSING)
                        true
                    }
                    else -> {
                        removed += CatalogJson.id(game)
                        false
                    }
                }
            }
        }
        if (removed.size * 2 > existingGames.size && existingGames.isNotEmpty()) {
            return LibraryPlan(null, emptyList(), emptyList(), warnings, 0, B_MASS_REMOVAL, input.coverRetry, existingGames.size)
        }

        val covered = HashSet<String>()
        games.forEach { g -> CatalogJson.paths(g).forEach { covered += LibraryScanner.norm(it) } }
        val taken = games.map { CatalogJson.id(it) }.toMutableSet()
        val added = mutableListOf<JsonObject>()
        val retry = LinkedHashSet<String>()
        val stamp = input.now()

        for (sys in input.systems.keys.sorted()) {
            val files = input.systems.getValue(sys)
            if (files.isEmpty()) continue
            val known = LibrarySystems.isKnown(sys)
            val scan = LibraryScanner.scan(if (known) sys else null, files) { input.readText(sys, it) }
            if (!known) {
                if (scan.items.isNotEmpty() && input.settled) warnings += LibraryWarning("roms/$sys", W_UNKNOWN_SYSTEM)
                continue
            }
            for (item in scan.items) {
                val principal = LibraryScanner.norm("roms/$sys/${item.relative}")
                val listed = if (item.isFolder) item.files.any { LibraryScanner.norm("roms/$sys/${it.path}") in covered }
                else principal in covered
                if (listed) continue
                val subject = "roms/$sys/${item.relative}"
                val doubts = item.reasons.filter { it in DOUBT }
                if (doubts.isNotEmpty()) {
                    // A BIOS is not a game and not a problem: it is skipped without a word.
                    if (doubts == listOf(LibraryScanner.R_BIOS)) continue
                    if (input.settled) warnings += LibraryWarning(subject, doubts.sorted().joinToString(","))
                    else pending++
                    continue
                }
                val risky = item.isFolder ||
                    (item.files.size == 1 && LibraryScanner.suffix(item.name).removePrefix(".").lowercase() in LibraryScanner.PART_EXT)
                if (!input.settled && risky) {
                    pending++
                    continue
                }
                if (item.files.any { it.failed }) {
                    if (input.settled) warnings += LibraryWarning(subject, W_UPLOAD_FAILED) else pending++
                    continue
                }
                if (item.files.any { !it.ready }) {
                    pending++
                    continue
                }
                if (item.files.any { it.sha256 == null }) {
                    if (input.settled) warnings += LibraryWarning(subject, W_NO_HASH)
                    pending++
                    continue
                }
                val sizes = item.files.map { it.size }.sorted()
                val hashes = item.files.map { it.sha256!! }.sorted()
                val duplicate = (games + added).any { g ->
                    CatalogJson.sizes(g).sorted() == sizes && CatalogJson.hashes(g).sorted() == hashes
                }
                if (duplicate) continue

                val id = freeId("$sys/${LibraryScanner.slug(item.name)}", item, sys, taken)
                var cover: String? = null
                when (val r = input.covers.cover(sys, item.name)) {
                    is CoverResult.Found -> cover = r.url
                    CoverResult.NotFound -> {}
                    CoverResult.Offline -> retry += id
                }
                val cloud = item.files.map { "roms/$sys/${it.path}" }
                val real = ArcadeNames.title(sys, item.name)?.ifEmpty { null }
                added += CatalogJson.game(
                    id, ArcadeNames.titleOf(sys, item.name), sys, item, cloud, cover, stamp, real ?: item.name
                )
                taken += id
                cloud.forEach { covered += LibraryScanner.norm(it) }
            }
        }

        // Covers that could not be fetched before, tried again now.
        var patched = false
        val oldRetry = input.coverRetry
        val patchedGames = games.map { g ->
            val id = CatalogJson.id(g)
            if (id !in oldRetry) return@map g
            val capa = g["capa"]
            if (capa != null && capa !is JsonNull) return@map g
            val sys = g["sistema"]!!.jsonPrimitive.content
            val name = g["titulo"]!!.jsonPrimitive.content + "." + (g["formato"]?.jsonPrimitive?.content ?: "")
            when (val r = input.covers.cover(sys, name)) {
                is CoverResult.Found -> {
                    patched = true
                    JsonObject(LinkedHashMap<String, JsonElement>(g).also { it["capa"] = JsonPrimitive(r.url) })
                }
                CoverResult.NotFound -> g
                CoverResult.Offline -> g.also { retry += id }
            }
        }

        if (added.isEmpty() && removed.isEmpty() && !patched) {
            return LibraryPlan(null, emptyList(), emptyList(), warnings, pending, null, retry, existingGames.size)
        }
        val result = patchedGames + added
        if (result.map { CatalogJson.id(it) }.toSet().size != result.size) {
            return LibraryPlan(null, emptyList(), emptyList(), warnings, pending, B_DUPLICATE_IDS, retry, existingGames.size)
        }
        if (existingGames.isNotEmpty() && result.size * 2 < existingGames.size) {
            return LibraryPlan(null, emptyList(), emptyList(), warnings, pending, B_MASS_REMOVAL, retry, existingGames.size)
        }
        val text = CatalogJson.encode(CatalogJson.withGames(catalog, result, stamp))
        return LibraryPlan(text, added.map { CatalogJson.id(it) }, removed, warnings, pending, null, retry, result.size)
    }

    private fun blocked(reason: String) =
        LibraryPlan(null, emptyList(), emptyList(), emptyList(), 0, reason, emptySet(), 0)

    /** `id_livre`: the plain id, then with the extension, then with the folder, then a number. */
    private fun freeId(base: String, item: LibraryItem, system: String, taken: Set<String>): String {
        val ext = LibraryScanner.suffix(item.name).removePrefix(".").lowercase().ifEmpty { "pasta" }
        val parent = if ("/" in item.relative) LibraryScanner.slug(item.relative.substringBeforeLast('/')) else ""
        val options = listOf(base, "$base-$ext") + if (parent.isNotEmpty()) listOf("$base-$ext-$parent") else emptyList()
        options.firstOrNull { it !in taken }?.let { return it }
        var n = 2
        while ("$base-$n" in taken) n++
        return "$base-$n"
    }
}
