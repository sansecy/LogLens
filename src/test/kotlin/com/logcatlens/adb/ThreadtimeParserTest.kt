package com.logcatlens.adb

import com.logcatlens.model.LogLevel
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThreadtimeParserTest {

    @Test
    fun `解析标准 threadtime 行`() {
        val now = LocalDate.of(2026, 4, 10)
        val entry = ThreadtimeParser.parse("03-27 10:15:22.123  1234  5678 D MyTag   : hello world", null, now)
        assertNotNull(entry)
        assertEquals("2026-03-27 10:15:22.123", entry.timeText)
        assertEquals(1234, entry.pid)
        assertEquals(5678, entry.tid)
        assertEquals(LogLevel.DEBUG, entry.level)
        assertEquals("MyTag", entry.tag)
        assertEquals("hello world", entry.message)
        assertFalse(entry.isContinuation)
        assertNotNull(entry.timeMillis)
    }

    @Test
    fun `解析各级别字符`() {
        val cases = mapOf(
            'V' to LogLevel.VERBOSE,
            'D' to LogLevel.DEBUG,
            'I' to LogLevel.INFO,
            'W' to LogLevel.WARN,
            'E' to LogLevel.ERROR,
            'F' to LogLevel.FATAL,
        )
        for ((c, expected) in cases) {
            val line = "01-01 00:00:00.000     1     1 $c T   : m"
            val entry = ThreadtimeParser.parse(line)
            assertNotNull(entry, "级别 $c 应解析成功")
            assertEquals(expected, entry.level)
        }
    }

    @Test
    fun `tag 中包含空格时按第一个冒号分隔`() {
        val entry = ThreadtimeParser.parse("03-27 10:15:22.123    42     7 I My App.Tag : with: colon in msg")
        assertNotNull(entry)
        assertEquals("My App.Tag", entry.tag)
        assertEquals("with: colon in msg", entry.message)
    }

    @Test
    fun `续行继承上一条级别`() {
        val entry = ThreadtimeParser.parse("    at com.example.Foo.bar(Foo.kt:10)", LogLevel.ERROR)
        assertNotNull(entry)
        assertTrue(entry.isContinuation)
        assertEquals(LogLevel.ERROR, entry.level)
        assertEquals("    at com.example.Foo.bar(Foo.kt:10)", entry.message)
    }

    @Test
    fun `无前一条时续行默认 INFO`() {
        val entry = ThreadtimeParser.parse("plain text line")
        assertNotNull(entry)
        assertTrue(entry.isContinuation)
        assertEquals(LogLevel.INFO, entry.level)
    }

    @Test
    fun `缓冲区分隔行返回 null`() {
        assertNull(ThreadtimeParser.parse("--------- beginning of main"))
        assertNull(ThreadtimeParser.parse("--------- switch to main"))
    }

    @Test
    fun `空行返回 null`() {
        assertNull(ThreadtimeParser.parse(""))
        assertNull(ThreadtimeParser.parse("   "))
    }

    @Test
    fun `FATAL EXCEPTION 消息可被识别`() {
        val entry = ThreadtimeParser.parse(
            "03-27 10:15:22.123  1234  1234 E AndroidRuntime: FATAL EXCEPTION: main"
        )
        assertNotNull(entry)
        assertTrue(entry.isCrashStart)
        assertEquals("AndroidRuntime", entry.tag)
    }

    @Test
    fun `跨年时回退到上一年`() {
        // 1 月 3 日看到 12-31 的日志 → 属于上一年
        val jan3 = LocalDate.of(2026, 1, 3)
        val entry = ThreadtimeParser.parse("12-31 23:59:00.000    10    10 I T : m", null, jan3)
        assertNotNull(entry)
        val epochYear = entry.timeMillis
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).year }
        assertEquals(2025, epochYear)
    }

    @Test
    fun `年内旧日期不回退`() {
        // 12 月 15 日看到 01-05 的日志 → 属于当年（最近的过去）
        val dec15 = LocalDate.of(2026, 12, 15)
        val entry = ThreadtimeParser.parse("01-05 08:00:00.000    10    10 I T : m", null, dec15)
        assertNotNull(entry)
        val epochYear = entry.timeMillis
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).year }
        assertEquals(2026, epochYear)
    }

    @Test
    fun `同月未来日回退到上一年`() {
        // 3 月 10 日看到 03-20 的日志（未来日期）→ 最近的过去出现在上一年
        val mar10 = LocalDate.of(2026, 3, 10)
        val entry = ThreadtimeParser.parse("03-20 10:00:00.000    10    10 I T : m", null, mar10)
        assertNotNull(entry)
        val epochYear = entry.timeMillis
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).year }
        assertEquals(2025, epochYear)
    }

    @Test
    fun `上月昨日日期保留当年`() {
        // 4 月 1 日看到 03-31 的日志 → 昨天，属于当年
        val apr1 = LocalDate.of(2026, 4, 1)
        val entry = ThreadtimeParser.parse("03-31 10:00:00.000    10    10 I T : m", null, apr1)
        assertNotNull(entry)
        val epochYear = entry.timeMillis
            ?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).year }
        assertEquals(2026, epochYear)
    }
}
