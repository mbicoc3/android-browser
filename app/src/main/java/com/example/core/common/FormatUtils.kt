package com.example.core.common

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object FormatUtils {
    private const val DATE_BUCKET_PATTERN = "MMM d, yyyy"
    private const val TIME_SHORT_PATTERN = "h:mm a"

    private data class LocaleFormatters(
        val locale: Locale,
        val dateBucket: DateTimeFormatter,
        val timeShort: DateTimeFormatter
    )

    @Volatile
    private var cachedFormatters: LocaleFormatters? = null

    private fun formattersForCurrentLocale(): LocaleFormatters {
        val currentLocale = Locale.getDefault()
        val existing = cachedFormatters
        if (existing != null && existing.locale == currentLocale) {
            return existing
        }
        return LocaleFormatters(
            locale = currentLocale,
            dateBucket = DateTimeFormatter.ofPattern(DATE_BUCKET_PATTERN, currentLocale),
            timeShort = DateTimeFormatter.ofPattern(TIME_SHORT_PATTERN, currentLocale)
        ).also { created ->
            cachedFormatters = created
        }
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unitIdx = 0
        while (value >= 1024.0 && unitIdx < units.lastIndex) {
            value /= 1024.0
            unitIdx++
        }
        return if (unitIdx == 0) {
            "$bytes B"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIdx])
        }
    }

    fun formatDateBucket(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val zone = ZoneId.systemDefault()
        val targetDate: LocalDate = Instant.ofEpochMilli(timestampMs).atZone(zone).toLocalDate()
        val todayDate: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when (targetDate) {
            todayDate -> "Today"
            todayDate.minusDays(1) -> "Yesterday"
            else -> formattersForCurrentLocale().dateBucket.format(targetDate)
        }
    }

    fun formatTimeShort(timestampMs: Long): String {
        val zonedDateTime = Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
        return formattersForCurrentLocale().timeShort.format(zonedDateTime)
    }
}
