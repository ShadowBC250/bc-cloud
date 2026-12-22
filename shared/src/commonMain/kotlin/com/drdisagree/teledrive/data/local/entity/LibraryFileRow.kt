package com.drdisagree.teledrive.data.local.entity

import com.drdisagree.teledrive.domain.model.BackupState

/** A file inside a system folder of the library; [path] is relative to that folder. */
data class LibraryFileRow(
    val system: String,
    val path: String,
    val size: Long,
    val contentHash: String?,
    val backupState: BackupState,
    val messageId: Long?
)
