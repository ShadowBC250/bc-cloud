package com.drdisagree.teledrive.data.local.entity

import com.drdisagree.teledrive.domain.model.BackupState

/** One file under Biblioteca/roms with what the window shows about it (see FileDao.observeLibraryGames). */
data class LibraryGameRow(
    val id: String,
    val system: String,
    val path: String,
    val size: Long,
    val messageId: Long?,
    val backupState: BackupState,
    val onPc: Boolean,
    val addedAt: Long,
    val localPath: String? = null
)
