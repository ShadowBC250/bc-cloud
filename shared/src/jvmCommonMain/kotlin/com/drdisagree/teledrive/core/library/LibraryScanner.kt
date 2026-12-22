package com.drdisagree.teledrive.core.library

import java.text.Normalizer

/** One file of the library, with the path relative to its system folder (`/` separators). */
data class LibraryFile(
    val path: String,
    val size: Long,
    val sha256: String?,
    /** Uploaded for good: backed up and with a message in the channel. */
    val ready: Boolean = true,
    val failed: Boolean = false
) {
    val name: String get() = path.substringAfterLast('/')
}

/** What the scanner found: a game (one file, several files, or a whole folder) or a doubt about it. */
data class LibraryItem(
    val name: String,
    /** Path of the main file, or of the folder, relative to the system folder. */
    val relative: String,
    val isFolder: Boolean,
    val files: List<LibraryFile>,
    val reasons: List<String>
) {
    val size: Long get() = files.sumOf { it.size }
}

data class LibraryScan(val items: List<LibraryItem>, val ignored: Map<String, Int>)

/**
 * The grouping rules of `tools/biblioteca/teledrive_biblioteca.py` (`varrer_sistema`), which is the
 * reference: the same games, the same doubts, in the same order. Works on a list of paths instead of
 * a disk, so the cloud tree in the database can be scanned without reading anything.
 */
object LibraryScanner {

    val GAME_EXT = setOf(
        "nes", "fds", "unf", "sfc", "smc", "fig", "swc", "gb", "gbc", "gba", "nds", "3ds", "cia", "cci",
        "3dsx", "n64", "z64", "v64", "ndd", "md", "gen", "smd", "sms", "gg", "sg", "32x", "68k", "pce",
        "sgx", "chd", "iso", "cso", "cue", "gdi", "cdi", "ccd", "img", "mdf", "nrg", "pbp", "m3u",
        "zip", "7z", "rar", "rvz", "wbfs", "wad", "gcm", "gcz", "ciso", "nsp", "xci", "nsz", "xcz",
        "xex", "zar", "pkg", "vpk", "ws", "wsc", "ngp", "ngc", "a26", "a52", "a78", "st", "stx", "msa",
        "lnx", "jag", "j64", "vb", "vboy", "nfd", "dsk", "adf", "adz", "dms", "ipf", "tap", "tzx",
        "d64", "t64", "prg", "crt", "mx1", "mx2", "rom", "col", "int", "vec", "bin", "min", "pc2",
        "sg1000", "cas", "t88", "d88", "hdf", "hdi", "fdi", "dim", "xdf", "z80", "sna", "p", "81"
    )

    /** Pictures, videos, saves, texts and launchers: never games, never a warning. */
    val SUPPORT_EXT = setOf(
        "png", "jpg", "jpeg", "gif", "bmp", "webp", "mp4", "mkv", "avi", "mp3", "ogg", "wav", "flac",
        "txt", "nfo", "html", "htm", "bat", "sh", "srm", "sav", "state", "cfg", "ini", "ips", "ups",
        "bps", "xml", "db", "dat", "url", "lnk", "pdf", "log", "sub", "idx", "tmp",
        "desktop", "appimage"
    )
    private val FOLDER_GAME_EXT = setOf(".ps3dir")
    private val CONTAINER_FOLDERS = setOf("pt-br")
    private val SUPPORT_FOLDERS = setOf(
        "media", "mappings", "manuals", "manuais", "images", "covers", "snaps", "saves", "states",
        "screenshots"
    )
    private val DISC_SYSTEMS = setOf("psx", "saturn", "dreamcast", "segacd", "pcenginecd")

    /** Parts of a disc: alone they are not a game until the whole copy has settled. */
    val PART_EXT = setOf("bin", "img", "raw", "mdf", "sub", "ccd")

    const val R_STRANGE_EXT = "extensao_estranha"
    const val R_FOLDER = "pasta"
    const val R_REPEATED = "nome_repetido"
    const val R_LOOSE_DISC = "disco_solto"
    const val R_UNKNOWN_SYSTEM = "sistema_desconhecido"
    const val R_INCOMPLETE = "incompleto"
    const val R_EMPTY = "vazio"
    const val R_BIOS = "bios"
    const val R_SEVERAL = "varios_arquivos"

    val BLOCKING = setOf(R_STRANGE_EXT, R_FOLDER, R_REPEATED, R_LOOSE_DISC)
    val FIXED = setOf(R_UNKNOWN_SYSTEM, R_INCOMPLETE, R_EMPTY, R_BIOS)

    fun norm(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

    /** Python's `Path.suffix`: the last dot, unless it is the first or the last character. */
    fun suffix(name: String): String {
        val i = name.lastIndexOf('.')
        return if (i > 0 && i < name.length - 1) name.substring(i) else ""
    }

    private val TITLE_EXT = Regex("\\.[A-Za-z0-9]{1,5}$")

    fun stripExtension(name: String): String = TITLE_EXT.replace(name, "")

    private val SLUG_EXT = Regex("\\.[a-z0-9]{1,5}$")
    private val SLUG_JUNK = Regex("[^a-z0-9]+")

    fun slug(text: String): String {
        val cleaned = SLUG_JUNK.replace(SLUG_EXT.replace(text.lowercase(), ""), "-").trim('-')
        return cleaned.take(80).ifEmpty { "jogo" }
    }

    private class Dir {
        val dirs = sortedMapOf<String, Dir>()
        val dirNames = mutableMapOf<String, String>()
        val files = mutableListOf<LibraryFile>()
    }

    private fun tree(files: List<LibraryFile>): Dir {
        val root = Dir()
        for (f in files) {
            val parts = f.path.split('/')
            var node = root
            for (segment in parts.dropLast(1)) {
                val key = segment.lowercase() + "\u0000" + segment
                node.dirNames[key] = segment
                node = node.dirs.getOrPut(key) { Dir() }
            }
            node.files += f
        }
        return root
    }

    private fun hidden(name: String) =
        name.startsWith(".") || name.lowercase() in setOf("thumbs.db", "desktop.ini")

    /** Files below [dir], recursively, in the order of Windows paths (case-insensitive). */
    private fun allBelow(dir: Dir): List<LibraryFile> {
        val out = mutableListOf<LibraryFile>()
        fun go(d: Dir) {
            out += d.files
            d.dirs.values.forEach(::go)
        }
        go(dir)
        return out.sortedBy { it.path.lowercase().split('/').joinToString("\u0001") }
    }

    private val CUE_REF = Regex("^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val GDI_REF = Regex(
        "(?:\"([^\"]+)\"|(\\S+\\.(?:bin|raw|iso)))\\s+\\d+\\s*$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
    )

    fun scan(
        system: String?,
        files: List<LibraryFile>,
        readText: (LibraryFile) -> String?
    ): LibraryScan {
        val ignored = linkedMapOf<String, Int>()
        fun ignore(key: String) {
            ignored[key] = (ignored[key] ?: 0) + 1
        }

        val byPath = files.associateBy { norm(it.path) }
        val loose = mutableListOf<LibraryFile>()
        val folders = mutableListOf<Pair<String, Dir>>()

        fun walk(dir: Dir, prefix: String) {
            val entries = mutableListOf<Triple<String, Dir?, LibraryFile?>>()
            dir.dirs.forEach { (key, d) -> entries += Triple(dir.dirNames.getValue(key), d, null) }
            dir.files.forEach { entries += Triple(it.name, null, it) }
            entries.sortBy { it.first.lowercase() }
            for ((name, sub, file) in entries) {
                if (hidden(name)) continue
                if (sub != null) {
                    val n = norm(name)
                    when {
                        n in CONTAINER_FOLDERS -> walk(sub, "$prefix$name/")
                        n in SUPPORT_FOLDERS -> ignore("[pasta] $name")
                        else -> folders += "$prefix$name" to sub
                    }
                } else if (file != null) loose += file
            }
        }
        walk(tree(files), "")

        val items = mutableListOf<LibraryItem>()
        val consumed = mutableSetOf<String>()

        fun refs(main: LibraryFile): Pair<List<LibraryFile>, List<String>> {
            val text = readText(main) ?: return emptyList<LibraryFile>() to listOf(main.name)
            val names = when (main.name.substringAfterLast('.', "").lowercase().let { ".$it" }) {
                ".cue" -> CUE_REF.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
                ".gdi" -> GDI_REF.findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
                ".m3u" -> text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim() }
                else -> emptyList()
            }
            val parent = main.path.substringBeforeLast('/', "")
            val found = mutableListOf<LibraryFile>()
            val missing = mutableListOf<String>()
            for (n in names) {
                val parts = (if (parent.isEmpty()) emptyList() else parent.split('/')).toMutableList()
                var outside = false
                for (seg in n.replace('\\', '/').split('/')) {
                    when (seg) {
                        "", "." -> {}
                        ".." -> if (parts.isEmpty()) outside = true else parts.removeAt(parts.lastIndex)
                        else -> parts += seg
                    }
                }
                val target = if (outside) null else byPath[norm(parts.joinToString("/"))]
                if (target != null) found += target else missing += n
            }
            return found to missing
        }

        fun item(origin: String, members: List<LibraryFile>, folder: Boolean, reasons: List<String>) =
            LibraryItem(origin.substringAfterLast('/'), origin, folder, members, reasons)

        for (ext in listOf(".m3u", ".cue", ".gdi")) {
            for (p in loose) {
                if (!p.name.lowercase().endsWith(ext) || suffix(p.name).lowercase() != ext || p.path in consumed) continue
                val (found, missing0) = refs(p)
                val missing = missing0.toMutableList()
                val extras = mutableListOf<LibraryFile>()
                for (a in found) {
                    val sx = suffix(a.name).lowercase()
                    if (sx == ".cue" || sx == ".gdi") {
                        val (sub, subMissing) = refs(a)
                        extras += a
                        extras += sub
                        missing += subMissing
                    } else extras += a
                }
                val members = (listOf(p) + extras.distinctBy { it.path }.filter { it.path != p.path })
                val reasons = mutableListOf<String>()
                if (members.size > 1) reasons += R_SEVERAL
                if (missing.isNotEmpty()) reasons += R_INCOMPLETE
                items += item(p.path, members, false, reasons)
                consumed += members.map { it.path }
            }
        }
        for (p in loose) {
            if (p.path in consumed) continue
            val ext = suffix(p.name).removePrefix(".").lowercase()
            if (ext in SUPPORT_EXT || p.name.startsWith("_LEIA-ME", ignoreCase = true)) {
                ignore(".$ext")
                continue
            }
            val reasons = mutableListOf<String>()
            when {
                p.size == 0L -> reasons += R_EMPTY
                ArcadeNames.title(system, p.name) == "" -> reasons += R_BIOS
                ext !in GAME_EXT && ext !in systemExtensions(system) -> reasons += R_STRANGE_EXT
                ext == "bin" && system in DISC_SYSTEMS -> reasons += R_LOOSE_DISC
            }
            items += item(p.path, listOf(p), false, reasons)
        }
        for ((path, dir) in folders) {
            val inside = allBelow(dir)
            if (inside.isEmpty()) {
                ignore("[pasta vazia] ${path.substringAfterLast('/')}")
                continue
            }
            val gameFolder = suffix(path.substringAfterLast('/')).lowercase() in FOLDER_GAME_EXT
            items += item(path, inside, true, if (gameFolder) emptyList() else listOf(R_FOLDER))
        }

        val repeated = items.groupBy { slug(it.name) }.filterValues { it.size > 1 }.values.flatten().toSet()
        val finished = items.map { i ->
            var reasons = i.reasons
            if (i in repeated) reasons = reasons + R_REPEATED
            if (system == null) reasons = reasons + R_UNKNOWN_SYSTEM
            if (reasons === i.reasons) i else i.copy(reasons = reasons)
        }.sortedBy { it.relative.lowercase() }
        return LibraryScan(finished, ignored)
    }

    private fun systemExtensions(system: String?): Set<String> =
        system?.let { LibrarySystems.byCode[it]?.extensions } ?: emptySet()

    // --- the part of the title that a cover lookup and the catalog both use ------------------------

    private val REGIONS = mapOf(
        "usa" to "US", "us" to "US", "europe" to "EU", "eu" to "EU", "japan" to "JP", "jp" to "JP",
        "brazil" to "BR", "br" to "BR", "world" to "WORLD", "korea" to "KR", "spain" to "ES",
        "france" to "FR", "germany" to "DE", "italy" to "IT", "china" to "CN", "asia" to "AS"
    )
    private val TAGS = Regex("\\(([^)]*)\\)")
    private val BR_WORD = Regex("(?U)\\bbr\\b")
    private val AFTER_TITLE = Regex("(?U)\\s*[\\(\\[].*$")
    private val TRAILING_ARTICLE = Regex(",\\s*(the|a|an|o|a|os|as)$", RegexOption.IGNORE_CASE)
    private val LEADING_ARTICLE = Regex("^(the|a|an)\\s+", RegexOption.IGNORE_CASE)

    class NameMeta(val sortTitle: String, val regions: List<String>?, val portuguese: Boolean)

    /** `metadados_do_nome`: regions by the No-Intro tags, and PT-BR by tag, folder or `BR` word. */
    fun nameMeta(name: String, fullPath: String): NameMeta {
        val tags = TAGS.findAll(name).flatMap { it.groupValues[1].split(",").asSequence() }
            .map { it.trim().lowercase() }.toList()
        val regions = tags.mapNotNull { REGIONS[it] }.toSortedSet().toList()
        val pt = "BR" in regions || "pt-br" in fullPath.lowercase() || BR_WORD.containsMatchIn(name.lowercase())
        val base = AFTER_TITLE.replace(stripExtension(name), "").trim()
        var sort = TRAILING_ARTICLE.replace(base, "")
        sort = LEADING_ARTICLE.replace(sort, "").lowercase()
        return NameMeta(sort.ifEmpty { base.lowercase() }, regions.ifEmpty { null }, pt)
    }
}
