package com.drdisagree.teledrive.domain.model

/** Where a file's bytes are, in the words the Files screen uses. */
enum class FileSituation {
    CLOUD_ONLY,
    ON_COMPUTER,
    KEPT,
    DOWNLOADING,
    UPLOADING,
    UPLOAD_FAILED,
    ONLY_HERE;

    companion object {
        fun of(file: DriveFile): FileSituation = when {
            file.backupState == BackupState.QUEUED || file.backupState == BackupState.UPLOADING ->
                UPLOADING

            !file.hasRemoteCopy && file.backupState == BackupState.FAILED -> UPLOAD_FAILED
            !file.hasRemoteCopy -> ONLY_HERE
            file.isAvailableOffline && file.hasLocalCopy -> KEPT
            file.isAvailableOffline -> DOWNLOADING
            file.hasLocalCopy -> ON_COMPUTER
            else -> CLOUD_ONLY
        }
    }
}

/**
 * "Free up space" only removes copies on this computer and never touches the cloud, and only
 * once every file involved is fully uploaded: one file still going up refuses the whole action.
 */
object FreeUpSpace {

    data class Plan(
        /** Files that are safe in the cloud and have something to free or un-keep. */
        val ids: List<String>,
        /** Files whose upload has not finished. */
        val blocked: Int
    ) {
        val allowed: Boolean get() = blocked == 0 && ids.isNotEmpty()
    }

    fun plan(files: List<DriveFile>): Plan {
        val safe = files.filter { it.hasRemoteCopy && it.backupState == BackupState.BACKED_UP }
        val safeIds = safe.mapTo(HashSet()) { it.id }
        val blocked = files.count { it.id !in safeIds && (it.hasLocalCopy || it.isUploadInProgress) }
        val ids = safe.filter { it.hasLocalCopy || it.isAvailableOffline }.map { it.id }
        return Plan(ids, blocked)
    }

    private val DriveFile.isUploadInProgress: Boolean
        get() = backupState == BackupState.QUEUED || backupState == BackupState.UPLOADING
}
