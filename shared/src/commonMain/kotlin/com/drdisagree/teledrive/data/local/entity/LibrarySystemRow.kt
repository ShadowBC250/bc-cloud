package com.drdisagree.teledrive.data.local.entity

/** One game system folder under Biblioteca/roms with everything inside it, subfolders included. */
data class LibrarySystemRow(
    val folderId: String,
    val name: String,
    val files: Int,
    val bytes: Long,
    /** Only the files that reached the cloud (they have a message). */
    val cloudBytes: Long = 0
)
