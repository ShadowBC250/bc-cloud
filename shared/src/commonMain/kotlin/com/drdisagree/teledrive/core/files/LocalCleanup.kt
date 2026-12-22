package com.drdisagree.teledrive.core.files

data class LocalCleanup(
    val deletedCount: Int,
    val consentRequest: DeleteConsentRequest? = null,
    val keptOffline: Int = 0,
    /** The user's own files that were only unlinked, not deleted: they take the same space as before. */
    val unlinkedCount: Int = 0
)
