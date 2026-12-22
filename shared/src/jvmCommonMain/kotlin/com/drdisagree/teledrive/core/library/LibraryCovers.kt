package com.drdisagree.teledrive.core.library

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface CoverResult {
    data class Found(val url: String) : CoverResult
    data object NotFound : CoverResult

    /** No answer from the network: try again later. */
    data object Offline : CoverResult
}

fun interface CoverResolver {
    fun cover(system: String, fileName: String): CoverResult

    companion object {
        val NONE = CoverResolver { _, _ -> CoverResult.NotFound }
    }
}

/** Box art from the public Libretro thumbnails, found the way `capa_libretro` finds it. */
class LibretroCovers(
    private val get: (String, String) -> Pair<Int, String>? = ::httpCall
) : CoverResolver {

    private val indexes = HashMap<String, Map<String, String>>()

    override fun cover(system: String, fileName: String): CoverResult {
        if (system in ArcadeNames.SYSTEMS) return arcadeCover(system, fileName)
        val folder = SYSTEMS[system] ?: return CoverResult.NotFound
        val dir = folder.replace(' ', '_')
        var base = LibraryScanner.stripExtension(fileName)
        APELIDOS[system]?.let { map ->
            val key = titleKey(base)
            map.entries.firstOrNull { titleKey(it.key) == key }?.let { base = it.value }
        }
        val offline = CoverResult.Offline
        if (!base.contains("(")) {
            when (val idx = index(folder)) {
                null -> return offline
                else -> idx[titleKey(base)]?.let { return CoverResult.Found("$BASE/$dir/master/Named_Boxarts/${quote(it)}") }
            }
        }
        val names = linkedSetOf(base)
        val noRevision = Regex("\\s*\\((v[\\d.]+|Rev [^)]*)\\)", RegexOption.IGNORE_CASE).replace(base, "")
        names += noRevision
        val title = Regex("(?U)\\s*[\\(\\[].*$").replace(base, "")
        for (r in listOf("USA", "USA, Europe", "World", "Europe", "Japan, USA", "Japan, Europe", "Japan")) {
            names += "$title ($r)"
        }
        for (n in names) {
            val file = Regex("[&*/:`<>?\\\\|\"]").replace(n, "_") + ".png"
            val url = "$BASE/$dir/master/Named_Boxarts/${quote(file)}"
            val answer = get("HEAD", url) ?: return offline
            val (code, type) = answer
            if (code in 200..299 && type.startsWith("image/")) return CoverResult.Found(url)
        }
        val idx = index(folder) ?: return offline
        return idx[titleKey(base)]?.let { CoverResult.Found("$BASE/$dir/master/Named_Boxarts/${quote(it)}") }
            ?: CoverResult.NotFound
    }

    private fun arcadeCover(system: String, fileName: String): CoverResult {
        val key = titleKey(ArcadeNames.titleOf(system, fileName))
        for (set in (ARCADE_SETS[system] ?: emptyList()) + listOf("FBNeo - Arcade Games", "MAME")) {
            val idx = index(set) ?: return CoverResult.Offline
            idx[key]?.let { return CoverResult.Found("$BASE/${set.replace(' ', '_')}/master/Named_Boxarts/${quote(it)}") }
        }
        return CoverResult.NotFound
    }

    private fun index(folder: String): Map<String, String>? {
        indexes[folder]?.let { return it }
        val url = "https://api.github.com/repos/libretro-thumbnails/${folder.replace(' ', '_')}" +
            "/git/trees/master:Named_Boxarts"
        val (code, body) = get("GET", url) ?: return null
        if (code !in 200..299) return emptyMap<String, String>().also { indexes[folder] = it }
        val names = runCatching {
            Json.parseToJsonElement(body).jsonObject["tree"]!!.jsonArray.map { it.jsonObject }
                .filter {
                    it["path"]!!.jsonPrimitive.content.endsWith(".png") &&
                        it["mode"]?.jsonPrimitive?.content != "120000"
                }.map { it["path"]!!.jsonPrimitive.content }
        }.getOrNull() ?: return null
        val order = listOf("(usa", "world", "europe", "japan")
        val sorted = names.sortedWith(
            compareBy<String>({ n -> order.indexOfFirst { n.lowercase().contains(it) }.let { if (it < 0) 9 else it } },
                { it.count { c -> c == '(' } }, { it })
        )
        val map = LinkedHashMap<String, String>()
        for (n in sorted) map.putIfAbsent(titleKey(n.dropLast(4)), n)
        indexes[folder] = map
        return map
    }

    companion object {
        const val BASE = "https://raw.githubusercontent.com/libretro-thumbnails"

        val SYSTEMS = mapOf(
            "nes" to "Nintendo - Nintendo Entertainment System", "gb" to "Nintendo - Game Boy",
            "gbc" to "Nintendo - Game Boy Color", "gba" to "Nintendo - Game Boy Advance",
            "snes" to "Nintendo - Super Nintendo Entertainment System", "n64" to "Nintendo - Nintendo 64",
            "nds" to "Nintendo - Nintendo DS", "gc" to "Nintendo - GameCube", "wii" to "Nintendo - Wii",
            "megadrive" to "Sega - Mega Drive - Genesis", "mastersystem" to "Sega - Master System - Mark III",
            "gamegear" to "Sega - Game Gear", "saturn" to "Sega - Saturn", "dreamcast" to "Sega - Dreamcast",
            "psx" to "Sony - PlayStation", "ps2" to "Sony - PlayStation 2",
            "psp" to "Sony - PlayStation Portable", "ps3" to "Sony - PlayStation 3",
            "xbox" to "Microsoft - Xbox", "atari2600" to "Atari - 2600", "atari5200" to "Atari - 5200",
            "atari7800" to "Atari - 7800", "atarijaguar" to "Atari - Jaguar",
            "colecovision" to "Coleco - ColecoVision", "sega32x" to "Sega - 32X",
            "pcengine" to "NEC - PC Engine - TurboGrafx 16", "supergrafx" to "NEC - PC Engine SuperGrafx",
            "atarilynx" to "Atari - Lynx", "fds" to "Nintendo - Family Computer Disk System",
            "sg-1000" to "Sega - SG-1000", "virtualboy" to "Nintendo - Virtual Boy",
            "ngp" to "SNK - Neo Geo Pocket", "ngpc" to "SNK - Neo Geo Pocket Color",
            "pokemini" to "Nintendo - Pokemon Mini", "atarist" to "Atari - ST",
            "n3ds" to "Nintendo - Nintendo 3DS", "wiiu" to "Nintendo - Wii U",
            "ps4" to "Sony - PlayStation 4", "psvita" to "Sony - PlayStation Vita",
            "xbox360" to "Microsoft - Xbox 360"
        )
        private val ARCADE_SETS = mapOf("neogeo" to listOf("SNK - Neo Geo"), "atomiswave" to listOf("Atomiswave"))
        private val APELIDOS = mapOf(
            "nes" to mapOf(
                "The Legend of Zelda II - The Adventure of Link" to "Zelda II - The Adventure of Link",
                "G.I. Joe" to "G.I. Joe - A Real American Hero",
                "Hudson's Adventure Island II" to "Adventure Island II",
                "Takahashi Meijin no Bouken Shima IV" to "Takahashi Meijin no Bouken Jima IV",
                "The Adventures of Captain Comic" to "Captain Comic - The Adventure",
                "Transformers Tatakae! Chou Robotto Seimeitai - Convoy no Nazo" to "Transformers - Comvoy no Nazo"
            )
        )
        private val ROMANS = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")

        /** `chave_titulo`: the title without tags, articles, accents and punctuation. */
        fun titleKey(name: String): String = titleWords(name).joinToString("")

        fun titleWords(name: String): List<String> {
            val cut = Regex("(?U)\\s*[\\(\\[].*$").replace(name, "")
            val decomposed = Normalizer.normalize(cut, Normalizer.Form.NFKD)
            val text = decomposed.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
                .lowercase().replace("'", "").replace("_", " ")
            var words = Regex("[a-z0-9]+").findAll(text).map { it.value }
                .filter { it != "the" && it != "and" }.map { ROMANS[it] ?: it }.toList()
            if (words.size > 1) {
                words = if (words.first() == "a") words.drop(1) else if (words.last() == "a") words.dropLast(1) else words
            }
            return words
        }

        /** Python's `urllib.parse.quote`: everything but letters, digits and `_.-~/` is escaped. */
        fun quote(text: String): String {
            val out = StringBuilder()
            for (b in text.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt().toChar()
                if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_.-~/") out.append(c)
                else out.append("%%%02X".format(b.toInt() and 0xff))
            }
            return out.toString()
        }

        /** (status, content-type or body); null when the network did not answer. */
        fun httpCall(method: String, url: String): Pair<Int, String>? = try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "biblioteca-jogos/1")
            val code = c.responseCode
            if (method == "HEAD") code to (c.contentType ?: "")
            else code to (if (code in 200..299) c.inputStream.bufferedReader().readText() else "")
        } catch (e: IOException) {
            null
        }
    }
}
