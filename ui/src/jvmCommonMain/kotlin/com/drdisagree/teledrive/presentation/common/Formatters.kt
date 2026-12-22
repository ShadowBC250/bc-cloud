package com.drdisagree.teledrive.presentation.common

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

object Formatters {

    /**
     * Separators and short weekday names per interface language, kept here because the runtime
     * bundled with the desktop app carries no locale data: there, every locale formats as English.
     */
    private class Style(val group: Char, val decimal: Char, val weekdays: List<String>)

    private fun style(locale: Locale = Locale.getDefault()): Style = when (locale.language) {
        "pt" -> Style('.', ',', listOf("seg", "ter", "qua", "qui", "sex", "sáb", "dom"))
        "es" -> Style('.', ',', listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom"))
        "it" -> Style('.', ',', listOf("lun", "mar", "mer", "gio", "ven", "sab", "dom"))
        "id" -> Style('.', ',', listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min"))
        "ru" -> Style('\u00A0', ',', listOf("пн", "вт", "ср", "чт", "пт", "сб", "вс"))
        "zh" -> Style(',', '.', listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日"))
        else -> Style(',', '.', listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"))
    }

    /** Whole number with the interface language's thousands separator: 1.113 in pt-BR. */
    fun count(value: Int): String = count(value.toLong())

    fun count(value: Long): String {
        val digits = kotlin.math.abs(value).toString()
        val group = style().group
        val out = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(group)
            out.append(c)
        }
        return (if (value < 0) "-" else "") + out
    }

    /** One decimal place with the interface language's decimal mark: 15,6 in pt-BR. */
    fun decimal1(value: Double): String {
        val tenths = kotlin.math.round(value * 10).toLong()
        return "${count(tenths / 10)}${style().decimal}${kotlin.math.abs(tenths % 10)}"
    }

    /** Short weekday name in the interface language: "seg" in pt-BR. */
    fun weekday(epochMillis: Long): String {
        val day = java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()).dayOfWeek
        return style().weekdays[day.value - 1]
    }

    fun bytes(value: Long): String {
        if (value <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val exponent = (ln(value.toDouble()) / ln(1024.0)).toInt().coerceIn(0, units.size - 1)
        val scaled = value / 1024.0.pow(exponent)
        return if (exponent == 0) {
            "$value B"
        } else {
            "${decimal1(scaled)} ${units[exponent]}"
        }
    }

    fun badgeCount(count: Int): String =
        if (count > MAX_BADGE_COUNT) "$MAX_BADGE_COUNT+" else count.toString()

    fun speed(bytesPerSecond: Long): String = "${bytes(bytesPerSecond)}/s"

    fun percent(fraction: Float): String =
        "${(fraction.coerceIn(0f, 1f) * 100).roundToInt()}%"

    /**
     * Fixed patterns per language: the runtime bundled with the desktop app may carry no locale
     * data, and then the system formats put the year first with English month names.
     */
    private fun datePattern(locale: Locale): String = when (locale.language) {
        "pt", "es", "it", "id" -> "dd/MM/yyyy"
        "ru" -> "dd.MM.yyyy"
        "zh" -> "yyyy/M/d"
        else -> "MMM d, yyyy"
    }

    fun date(epochMillis: Long): String {
        val locale = Locale.getDefault()
        return SimpleDateFormat(datePattern(locale), locale).format(Date(epochMillis))
    }

    fun dayStart(epochMillis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = epochMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun dayBucket(dayStartMillis: Long, now: Long = System.currentTimeMillis()): DayBucket {
        val days = ((dayStart(now) - dayStartMillis) / DAY_MILLIS).toInt()
        return when {
            days <= 0 -> DayBucket.Today
            days == 1 -> DayBucket.Yesterday
            days <= 7 -> DayBucket.DaysAgo(days)
            else -> DayBucket.Absolute(
                SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(dayStartMillis))
            )
        }
    }

    fun dateTime(epochMillis: Long): String {
        val locale = Locale.getDefault()
        return SimpleDateFormat("${datePattern(locale)} HH:mm", locale).format(Date(epochMillis))
    }

    fun duration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%d:%02d", minutes, seconds)
        }
    }

    fun eta(seconds: Long): String = when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
    }

    private const val MAX_BADGE_COUNT = 99
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000

    fun relativeAge(epochMillis: Long, now: Long = System.currentTimeMillis()): AgeBucket {
        val elapsed = (now - epochMillis).coerceAtLeast(0L)
        val minutes = elapsed / 60_000L
        val hours = minutes / 60L
        val days = hours / 24L
        return when {
            minutes < 1L -> AgeBucket.JustNow
            minutes < 60L -> AgeBucket.Minutes(minutes.toInt())
            hours < 24L -> AgeBucket.Hours(hours.toInt())
            days < 30L -> AgeBucket.Days(days.toInt())
            else -> AgeBucket.Longer(epochMillis)
        }
    }
}
