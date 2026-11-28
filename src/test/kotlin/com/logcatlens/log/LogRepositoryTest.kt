package com.logcatlens.log

import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class LogRepositoryTest {

    private fun entry(i: Int) = LogEntry("01-01 00:00:00.000", 0L, i, i, LogLevel.INFO, "T", "m$i")

    @Test
    fun `超过上限时裁剪头部并累加计数`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val repo = LogRepository(scope, maxEntries = 10, flushIntervalMs = 20)
        try {
            repo.start()
            repo.add((1..25).map { entry(it) })
            // 等待批量刷新与裁剪完成
            withTimeout(2000) { repo.entries.first { it.size == 10 } }

            val entries = repo.entries.value
            assertEquals(10, entries.size)
            assertEquals(15L, repo.trimmedCount.value)
            // 头部 15 条（m1..m15）被裁剪，剩余 m16..m25
            assertEquals("m16", entries.first().message)
            assertEquals("m25", entries.last().message)
        } finally {
            repo.stop()
            scope.cancel()
        }
    }

    @Test
    fun `clear 重置裁剪计数`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val repo = LogRepository(scope, maxEntries = 10, flushIntervalMs = 20)
        try {
            repo.start()
            repo.add((1..25).map { entry(it) })
            withTimeout(2000) { repo.entries.first { it.size == 10 } }
            assertEquals(15L, repo.trimmedCount.value)

            repo.clear()
            assertEquals(0, repo.entries.value.size)
            assertEquals(0L, repo.trimmedCount.value)
        } finally {
            repo.stop()
            scope.cancel()
        }
    }

    @Test
    fun `暂停时缓冲不丢失且恢复后并入`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val repo = LogRepository(scope, maxEntries = 1000, flushIntervalMs = 20)
        try {
            repo.start()
            repo.paused = true
            repo.add((1..5).map { entry(it) })
            kotlinx.coroutines.delay(200)
            assertEquals(0, repo.entries.value.size)

            repo.paused = false
            repo.add((6..8).map { entry(it) })
            withTimeout(2000) { repo.entries.first { it.size == 8 } }
            assertEquals("m1", repo.entries.value.first().message)
        } finally {
            repo.stop()
            scope.cancel()
        }
    }
}
