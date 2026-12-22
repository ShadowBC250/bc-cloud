package com.drdisagree.teledrive.core.library

import java.util.zip.GZIPInputStream

/**
 * Arcade files have code names (`avsp.zip`) that the emulator needs, so the real title comes from the
 * MAME table (`tools/biblioteca/arcade_nomes.tsv.gz`, copied as a resource; an empty title is a BIOS).
 * Read only when an arcade system is looked at.
 */
object ArcadeNames {
    val SYSTEMS = setOf(
        "arcade", "atomiswave", "cps1", "cps2", "cps3", "fbneo", "mame", "model2", "model3",
        "naomi", "naomi2", "neogeo"
    )

    private val table: Map<String, String> by lazy {
        val stream = ArcadeNames::class.java.getResourceAsStream("/library/arcade_nomes.tsv.gz")
            ?: return@lazy emptyMap()
        GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).useLines { lines ->
            val map = HashMap<String, String>(50_000)
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab >= 0) map.putIfAbsent(line.substring(0, tab), line.substring(tab + 1))
            }
            map
        }
    }

    private val VERSION = Regex("-\\d[a-z]$")
    private val FROM_PAREN = Regex("\\s*\\(.*$")
    private val ALT_TITLE = Regex("^([^(]+?) / [^(]*?(?=\\s*(\\(|$))")

    /** The real title; "" for a BIOS; null when it is not arcade or the code is unknown. */
    fun title(system: String?, fileName: String): String? {
        if (system !in SYSTEMS) return null
        val code = LibraryScanner.stripExtension(fileName).lowercase()
        if (code.startsWith("uni-bios")) return ""
        var name = table[code]
        val version = VERSION.find(code)
        if (name == null && version != null) {
            // "mslug5-5a" is another version of "mslug5"
            table[code.substring(0, version.range.first)]?.takeIf { it.isNotEmpty() }?.let {
                name = FROM_PAREN.replace(it, "") + " (versao ${version.value.substring(1)})"
            }
        }
        // "Fatal Fury / Garou Densetsu (NGM-033)" -> "Fatal Fury (NGM-033)"
        return name?.takeIf { it.isNotEmpty() }?.let { ALT_TITLE.replace(it, "$1") } ?: name
    }

    /** `titulo_do_arquivo`: the arcade title, else the file name without its extension. */
    fun titleOf(system: String?, fileName: String): String =
        title(system, fileName)?.ifEmpty { null } ?: LibraryScanner.stripExtension(fileName)
}
