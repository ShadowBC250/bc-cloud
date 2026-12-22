package com.drdisagree.teledrive.presentation.library

import com.drdisagree.teledrive.core.files.ImportSource
import com.drdisagree.teledrive.core.library.LibrarySystems

/**
 * What a send into the game library keeps: the same rule the collection count uses. Text, images,
 * metadata and saves stay out; a file right inside a system folder must have one of that system's
 * extensions; files inside a game's own folder (discs, tracks) only lose the clearly-not-game ones;
 * nothing goes loose into roms itself. Sends anywhere else are not filtered.
 */
object LibraryUploadFilter {

    /** Metadata, media and saves that collections keep beside the ROMs. */
    private val NOT_GAMES = setOf(
        "txt", "xml", "nfo", "jpg", "jpeg", "png", "gif", "bmp", "webp", "md", "ini", "cfg", "db", "dat",
        "pdf", "html", "url", "lnk", "srm", "sav", "state", "auto", "oops", "rtc", "mcr", "mcd"
    ) + (0..9).map { "st$it" } + (0..9).map { "ss$it" }

    /**
     * The filter for a send into the folder at [path] (folder names from the root), or null when the
     * folder is not in the game library.
     */
    fun forFolder(path: List<String>): ((ImportSource) -> Boolean)? {
        if (path.size < 2 || path[0] != "Biblioteca" || !path[1].equals("roms", true)) return null
        val system = path.getOrNull(2)
        val depth = path.size - 3 // folders below the system folder
        return { source ->
            val inner = source.relativeFolder.split('/').filter(String::isNotEmpty)
            if (system == null) {
                // into roms: only whole system folders, never loose files
                inner.isNotEmpty() && keeps(name(source), inner.first(), atSystemTop = inner.size == 1)
            } else {
                keeps(name(source), system, atSystemTop = depth <= 0 && inner.isEmpty())
            }
        }
    }

    fun keeps(fileName: String, systemCode: String, atSystemTop: Boolean): Boolean {
        if (fileName.startsWith(".") || fileName.equals("_LEIA-ME.txt", true)) return false
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in NOT_GAMES) return false
        if (!atSystemTop) return true
        val accepted = LibrarySystems.byCode[systemCode.lowercase()]?.extensions.orEmpty()
        return accepted.isEmpty() || ext in accepted
    }

    private fun name(source: ImportSource): String =
        source.reference.replace('\\', '/').substringAfterLast('/')
}
