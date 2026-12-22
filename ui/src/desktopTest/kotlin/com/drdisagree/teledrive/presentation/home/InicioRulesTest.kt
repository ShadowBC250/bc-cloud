package com.drdisagree.teledrive.presentation.home

import com.drdisagree.teledrive.core.library.LibraryCatalogStatus
import com.drdisagree.teledrive.core.library.LibraryScanner
import com.drdisagree.teledrive.domain.model.LibrarySummary
import com.drdisagree.teledrive.domain.model.LibrarySystem
import com.drdisagree.teledrive.presentation.common.Formatters
import com.drdisagree.teledrive.presentation.library.LibraryEntry
import com.drdisagree.teledrive.presentation.library.LibraryFileIndex
import com.drdisagree.teledrive.presentation.library.LibraryIndexCounts
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InicioRulesTest {

    private val saved = Locale.getDefault()

    @After fun restore() = Locale.setDefault(saved)

    /** Monday 21 Dec 2026, noon in the system zone. */
    private val monday = LocalDate.of(2026, 12, 21).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun numbersAndDaysFollowTheInterfaceLanguage() {
        Locale.setDefault(Locale.forLanguageTag("pt-BR"))
        assertEquals("3.884", Formatters.count(3884))
        assertEquals("1.234.567", Formatters.count(1_234_567))
        assertEquals("15,6 GB", Formatters.bytes((15.6 * 1024 * 1024 * 1024).toLong()))
        assertEquals("seg", Formatters.weekday(monday))

        Locale.setDefault(Locale.forLanguageTag("en"))
        assertEquals("3,884", Formatters.count(3884))
        assertEquals("15.6 GB", Formatters.bytes((15.6 * 1024 * 1024 * 1024).toLong()))
        assertEquals("Mon", Formatters.weekday(monday))

        Locale.setDefault(Locale.forLanguageTag("ru"))
        assertEquals("3\u00A0884", Formatters.count(3884))
        assertEquals("пн", Formatters.weekday(monday))
    }

    private val library = LibrarySummary(listOf(LibrarySystem("f", "nes", "NES", 261, 261, 1)))

    @Test
    fun bcCardShowsWheneverTheListExists() {
        val off = LibraryCatalogStatus(enabled = false)
        val shown = BcStatus.shown(library, LibraryIndexCounts(), off, listTime = monday)
        assertNotNull(shown)
        assertEquals(261, shown!!.listGames)
        assertEquals(monday, shown.listTime)
        assertNull(BcStatus.shown(library, LibraryIndexCounts(), off, listTime = null))
        assertNotNull(BcStatus.shown(library, LibraryIndexCounts(), LibraryCatalogStatus(enabled = true), listTime = null))
    }

    @Test
    fun brazilianAtariGameCountsAsPortuguese() {
        val name = "MegaBoy (Brazil).a26"
        val pt = LibraryScanner.nameMeta(name, "roms/atari2600/$name").portuguese
        assertTrue(pt)
        val counts = LibraryFileIndex.countsOf(listOf(LibraryEntry("atari2600", name, 4096, true, pt)))
        assertEquals(1, counts.portuguese["atari2600"])
    }
}
