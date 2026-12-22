package com.drdisagree.teledrive.core.files

/** Asks for platform consent where deleting requires it. */
interface LocalCopyDeleter {

    fun delete(paths: List<String>): LocalCleanup

    fun needsUserConsent(): Boolean

    fun isGone(path: String): Boolean

    /**
     * Whether the file at [path] is the app's own copy. One that is not (the user's original file,
     * sent in place) is never deleted: freeing space only forgets it.
     */
    fun ownsPath(path: String): Boolean = true
}
