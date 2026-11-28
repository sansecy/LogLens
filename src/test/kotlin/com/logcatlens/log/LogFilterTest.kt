package com.logcatlens.log

import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.log.LogFilter.Result.Invalid
import com.logcatlens.log.LogFilter.Result.Valid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogFilterTest {

    private fun entry(
        tag: String = "MyTag",
        message: String = "hello world",
        pid: Int = 100,
        level: LogLevel = LogLevel.INFO,
        isContinuation: Boolean = false,
    ) = LogEntry("01-01 00:00:00.000", 0L, pid, pid, level, tag, message, isContinuation)

    @Test
    fun `空查询匹配所有条目`() {
        val r = LogFilter.parse("", regexMode = false)
        assertTrue(r is Valid && r.matcher(entry(tag = "X", message = "Y")))
    }

    @Test
    fun `纯文本大小写不敏感匹配 tag 或 message`() {
        val r = LogFilter.parse("mytag", false)
        assertTrue(r is Valid && r.matcher(entry(tag = "MyTag")))
        val r2 = LogFilter.parse("HELLO", false)
        assertTrue(r2 is Valid && r2.matcher(entry(message = "say hello world")))
        val r3 = LogFilter.parse("HELLO", false)
        assertTrue(r3 is Valid && !r3.matcher(entry(message = "nothing")))
    }

    @Test
    fun `tag 键值过滤`() {
        val r = LogFilter.parse("tag:my", false)
        assertTrue(r is Valid && r.matcher(entry(tag = "MyTag")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "Other", message = "my is in msg")))
    }

    @Test
    fun `msg 键值过滤只匹配消息`() {
        val r = LogFilter.parse("msg:hello", false)
        assertTrue(r is Valid && r.matcher(entry(message = "hello")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "hello", message = "none")))
    }

    @Test
    fun `pid 过滤并放行续行`() {
        val r = LogFilter.parse("pid:100", false)
        assertTrue(r is Valid && r.matcher(entry(pid = 100)))
        assertTrue(r is Valid && !r.matcher(entry(pid = 200)))
        assertTrue(r is Valid && r.matcher(entry(pid = 200, isContinuation = true)))
    }

    @Test
    fun `pidMatcher 按进程过滤并放行续行与 LogLens 标记`() {
        val m = LogFilter.pidMatcher(100)
        assertTrue(m(entry(pid = 100)))
        assertFalse(m(entry(pid = 200)))
        assertTrue(m(entry(pid = 200, isContinuation = true)))
        // LogLens 标记条目（pid=-1）始终可见，其他 pid=-1 条目不豁免
        assertTrue(m(entry(pid = -1, tag = "LogLens")))
        assertFalse(m(entry(pid = -1, tag = "Other")))
    }

    @Test
    fun `排除前缀取反`() {
        val r = LogFilter.parse("-tag:skip", false)
        assertTrue(r is Valid && r.matcher(entry(tag = "Keep")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "skipme")))
    }

    @Test
    fun `多条件 AND 组合`() {
        val r = LogFilter.parse("tag:my -msg:bad", false)
        assertTrue(r is Valid && r.matcher(entry(tag = "MyTag", message = "good")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "MyTag", message = "this is bad")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "Other", message = "good")))
    }

    @Test
    fun `引号包裹含空格文本`() {
        assertEquals(listOf("fatal exception"), LogFilter.tokenize("\"fatal exception\""))
        assertEquals(listOf("tag:a", "fatal exception", "-msg:x"), LogFilter.tokenize("tag:a \"fatal exception\" -msg:x"))
        val r = LogFilter.parse("\"hello world\"", false)
        assertTrue(r is Valid && r.matcher(entry(message = "say hello world now")))
        assertTrue(r is Valid && !r.matcher(entry(message = "hello only")))
    }

    @Test
    fun `正则模式`() {
        val r = LogFilter.parse("tag:^My.*$ msg:hel+o", true)
        assertTrue(r is Valid && r.matcher(entry(tag = "MyApp", message = "hello")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "YourApp", message = "hello")))
        assertTrue(r is Valid && !r.matcher(entry(tag = "MyApp", message = "heyo")))
    }

    @Test
    fun `非法正则返回 Invalid`() {
        val r = LogFilter.parse("tag:[unclosed", true)
        assertTrue(r is Invalid)
    }

    @Test
    fun `非法键返回 Invalid`() {
        val r = LogFilter.parse("bogus:value", false)
        assertTrue(r is Invalid)
    }

    @Test
    fun `空值键返回 Invalid`() {
        val r = LogFilter.parse("tag:", false)
        assertTrue(r is Invalid)
    }

    // ---- 块级过滤（多行消息不截断）----

    private val allLevels = LogLevel.entries.toSet()

    private fun continuation(message: String, level: LogLevel = LogLevel.ERROR) =
        entry(message = message, level = level, isContinuation = true)

    @Test
    fun `块级过滤-续行命中则整块显示`() {
        val parent = entry(tag = "Crash", message = "FATAL EXCEPTION", level = LogLevel.ERROR)
        val cont1 = continuation("java.net.SocketTimeoutException: timeout")
        val cont2 = continuation("at com.app.Main.run")
        val other = entry(tag = "Other", message = "nothing")
        val r = LogFilter.parse("msg:socket", false) as Valid
        val out = LogFilter.applyFilter(listOf(parent, cont1, cont2, other), r.matcher, allLevels)
        // 主行不含 socket，但续行命中 → 主行+两条续行整块保留，other 不出现
        assertEquals(listOf(parent, cont1, cont2), out)
    }

    @Test
    fun `块级过滤-主行命中则不截断续行`() {
        val parent = entry(tag = "Crash", message = "FATAL EXCEPTION", level = LogLevel.ERROR)
        val cont = continuation("at foo.bar")
        val r = LogFilter.parse("tag:Crash", false) as Valid
        val out = LogFilter.applyFilter(listOf(parent, cont), r.matcher, allLevels)
        // 续行不含 Crash 也不含 tag，但作为整块的一部分保留
        assertEquals(listOf(parent, cont), out)
    }

    @Test
    fun `块级过滤-整块不命中则整体消失`() {
        val parent = entry(tag = "Crash", message = "FATAL EXCEPTION", level = LogLevel.ERROR)
        val cont = continuation("at foo.bar")
        val hit = entry(tag = "Net", message = "socket closed")
        val r = LogFilter.parse("tag:Net", false) as Valid
        val out = LogFilter.applyFilter(listOf(parent, cont, hit), r.matcher, allLevels)
        assertEquals(listOf(hit), out)
    }

    @Test
    fun `块级过滤-级别按主条目判断`() {
        val parent = entry(tag = "Crash", message = "boom", level = LogLevel.WARN)
        val cont = continuation("stack line", level = LogLevel.WARN)
        val r = LogFilter.parse("msg:boom", false) as Valid
        val out = LogFilter.applyFilter(listOf(parent, cont), r.matcher, setOf(LogLevel.ERROR, LogLevel.FATAL))
        // 文本命中但级别不满足 → 整块隐藏
        assertTrue(out.isEmpty())
    }

    @Test
    fun `块级过滤-空查询仅按级别过滤`() {
        val keep = entry(tag = "A", message = "x", level = LogLevel.WARN)
        val drop = entry(tag = "B", message = "y", level = LogLevel.VERBOSE)
        val out = LogFilter.applyFilter(listOf(drop, keep), null, setOf(LogLevel.WARN))
        assertEquals(listOf(keep), out)
    }

    @Test
    fun `块级过滤-孤儿续行独立匹配`() {
        // 环形缓冲裁剪掉主条目后，续行成为孤儿，按独立条目匹配
        val orphan = continuation("SocketTimeoutException: timeout")
        val miss = continuation("at foo")
        val r = LogFilter.parse("msg:socket", false) as Valid
        val out = LogFilter.applyFilter(listOf(orphan, miss), r.matcher, allLevels)
        assertEquals(listOf(orphan), out)
    }

    @Test
    fun `块级过滤-相邻两个多行块互不串扰`() {
        val p1 = entry(tag = "A", message = "first", level = LogLevel.ERROR)
        val c1 = continuation("keep1")
        val p2 = entry(tag = "B", message = "second", level = LogLevel.ERROR)
        val c2 = continuation("keep2")
        val r = LogFilter.parse("msg:first", false) as Valid
        val out = LogFilter.applyFilter(listOf(p1, c1, p2, c2), r.matcher, allLevels)
        assertEquals(listOf(p1, c1), out)
    }
}
