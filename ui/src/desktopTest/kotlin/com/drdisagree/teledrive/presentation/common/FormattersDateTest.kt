package com.drdisagree.teledrive.presentation.common

import java.util.Calendar
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FormattersDateTest {

    private val saved = Locale.getDefault()
    private val when21Dec = Calendar.getInstance().apply { clear(); set(2026, Calendar.DECEMBER, 21, 14, 5) }.timeInMillis

    @Before fun setUp() = Locale.setDefault(Locale.forLanguageTag("pt-BR"))

    @After fun tearDown() = Locale.setDefault(saved)

    @Test
    fun `portuguese dates are day, month, year`() {
        assertEquals("21/12/2026", Formatters.date(when21Dec))
        assertEquals("21/12/2026 14:05", Formatters.dateTime(when21Dec))
    }

    @Test
    fun `english keeps the month name and russian uses dots`() {
        Locale.setDefault(Locale.forLanguageTag("en"))
        assertEquals("Dec 21, 2026", Formatters.date(when21Dec))
        Locale.setDefault(Locale.forLanguageTag("ru"))
        assertEquals("21.12.2026", Formatters.date(when21Dec))
    }
}
