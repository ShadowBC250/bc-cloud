package com.drdisagree.teledrive.presentation.library

import com.drdisagree.teledrive.core.library.LibraryCatalogStatus
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.home.BcStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogRetryTest {
    @Test
    fun aFailedReadAtStartIsTriedAgain() = runBlocking {
        var tries = 0
        assertEquals("lista", LibrarySummarySource.untilRead { if (++tries < 2) null else "lista" })
        assertEquals(2, tries)
    }

    @Test
    fun anErrorBeforeTelegramConnectsDoesNotEndTheReading() = runBlocking {
        var tries = 0
        assertEquals("lista", LibrarySummarySource.untilRead {
            if (++tries < 2) throw IllegalStateException("Telegram client not started") else "lista"
        })
    }

    @Test
    fun anUnreadListIsNotShownAsZeroGames() {
        val unread = LibrarySummary(listOf(LibrarySystem("f", "nes", "NES", null, 261, 1)))
        assertNull(BcStatus.shown(unread, LibraryIndexCounts(), LibraryCatalogStatus(enabled = false), 1L)!!.listGames)
    }
}
