package com.example

import com.example.core.common.FormatUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class FormatUtilsThreadSafetyTest {

    @Test
    fun formatDateBucket_handlesTodayYesterdayAndOlderDates() {
        val originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val zone = ZoneId.systemDefault()
            val nowMs = LocalDateTime.of(2027, 1, 15, 14, 30).atZone(zone).toInstant().toEpochMilli()
            val todayEarlierMs = LocalDateTime.of(2027, 1, 15, 1, 5).atZone(zone).toInstant().toEpochMilli()
            val yesterdayMs = LocalDateTime.of(2027, 1, 14, 23, 55).atZone(zone).toInstant().toEpochMilli()
            val olderMs = LocalDateTime.of(2026, 12, 3, 9, 15).atZone(zone).toInstant().toEpochMilli()

            assertEquals("Today", FormatUtils.formatDateBucket(todayEarlierMs, nowMs))
            assertEquals("Yesterday", FormatUtils.formatDateBucket(yesterdayMs, nowMs))
            assertEquals("Dec 3, 2026", FormatUtils.formatDateBucket(olderMs, nowMs))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatters_areThreadSafeAcrossConcurrentCalls() {
        val originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val zone = ZoneId.systemDefault()
            val sampleDateTime = LocalDateTime.of(2026, 7, 4, 9, 7)
            val sampleMs = sampleDateTime.atZone(zone).toInstant().toEpochMilli()
            val nowMs = LocalDateTime.of(2026, 7, 10, 12, 0).atZone(zone).toInstant().toEpochMilli()
            val expectedDate = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).format(sampleDateTime)
            val expectedTime = DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(sampleDateTime)

            val pool = Executors.newFixedThreadPool(8)
            try {
                val tasks = (0 until 200).map {
                    Callable {
                        val date = FormatUtils.formatDateBucket(sampleMs, nowMs)
                        val time = FormatUtils.formatTimeShort(sampleMs)
                        date == expectedDate && time == expectedTime
                    }
                }
                val results = pool.invokeAll(tasks).map { it.get() }
                assertTrue(results.all { it })
            } finally {
                pool.shutdownNow()
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun formatByteSize_formatsBoundariesCleanly() {
        assertEquals("0 B", FormatUtils.formatByteSize(0L))
        assertEquals("0 B", FormatUtils.formatByteSize(-10L))
        assertEquals("512 B", FormatUtils.formatByteSize(512L))
        assertEquals("1.0 KB", FormatUtils.formatByteSize(1024L))
        assertEquals("2.5 MB", FormatUtils.formatByteSize((2.5 * 1024 * 1024).toLong()))
    }
}
