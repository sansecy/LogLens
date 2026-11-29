package com.logcatlens.log

import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogSearchTest {

    private fun entry(
        tag: String = "MyTag",
        message: String = "hello world",
        isContinuation: Boolean = false,
    ) = LogEntry("01-01 00:00:00.000", 0L, 100, 100, LogLevel.INFO, tag, message, isContinuation)

    @Test
    fun `区间大小写不敏感命中`() {
        assertEquals(listOf(6..10), LogSearch.ranges("Hello World", "world"))
        assertEquals(listOf(0..2), LogSearch.ranges("ABC", "abc"))
    }

    @Test
    fun `多命中区间按顺序返回`() {
        assertEquals(listOf(0..1, 3..4, 6..7), LogSearch.ranges("ab ab ab", "ab"))
    }

    @Test
    fun `空词返回空区间列表`() {
        assertTrue(LogSearch.ranges("hello", "").isEmpty())
        assertTrue(LogSearch.ranges("", "x").isEmpty())
    }

    @Test
    fun `无命中返回空区间列表`() {
        assertTrue(LogSearch.ranges("hello", "xyz").isEmpty())
    }

    @Test
    fun `tag 或 message 命中`() {
        assertTrue(LogSearch.entryMatches(entry(tag = "MyTag"), LogSearch.prepare("mytag")))
        assertTrue(LogSearch.entryMatches(entry(message = "say Hello"), LogSearch.prepare("hello")))
        assertFalse(LogSearch.entryMatches(entry(), LogSearch.prepare("nope")))
    }

    @Test
    fun `空词永不命中`() {
        assertFalse(LogSearch.entryMatches(entry(message = "", isContinuation = true), ""))
    }

    @Test
    fun `续行按 message 匹配`() {
        assertTrue(
            LogSearch.entryMatches(
                entry(message = "at com.foo.Bar", isContinuation = true),
                LogSearch.prepare("com.foo"),
            ),
        )
    }
}
