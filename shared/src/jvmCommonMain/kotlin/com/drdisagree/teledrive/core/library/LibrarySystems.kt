package com.drdisagree.teledrive.core.library

data class LibrarySystem(val code: String, val name: String, val extensions: Set<String>)

object LibrarySystems {
    val byCode: Map<String, LibrarySystem> = LibrarySystemTable.rows.associate { row ->
        val (code, name, ext) = row.split("|")
        code to LibrarySystem(code, name, ext.split(",").filter { it.isNotEmpty() }.toSet())
    }

    /** Folders under `roms` that hold games: the ES-DE table plus every code the Python tool knew. */
    fun isKnown(code: String): Boolean =
        code in byCode || code in LibrarySystemTable.PYTHON_PLATFORM_NAMES

    /** The `plataforma` field, as the Python tool writes it: its label, else the folder code. */
    fun platformLabel(code: String): String =
        LibrarySystemTable.PYTHON_PLATFORM_NAMES[code] ?: code
}
