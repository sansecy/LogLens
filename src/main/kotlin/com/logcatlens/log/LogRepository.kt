package com.logcatlens.log

import com.logcatlens.model.LogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * 内存日志仓库：批量合并高频写入（~150ms 一帧），环形上限防止内存膨胀。
 * 暂停时新日志暂存 [pending]，恢复后一次性并入，保证日志不丢失。
 */
class LogRepository(
    private val scope: CoroutineScope,
    private val maxEntries: Int = 50_000,
    private val flushIntervalMs: Long = 150,
) {
    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries

    /** 累计被环形缓冲裁剪掉的头部条数。 */
    private val _trimmedCount = MutableStateFlow(0L)
    val trimmedCount: StateFlow<Long> = _trimmedCount

    private val incoming = Channel<List<LogEntry>>(Channel.UNLIMITED)
    private val pending = mutableListOf<LogEntry>()
    private var flushJob: Job? = null

    @Volatile
    var paused: Boolean = false

    fun start() {
        if (flushJob != null) return
        flushJob = scope.launch {
            while (isActive) {
                val batch = mutableListOf<LogEntry>()
                batch += incoming.receive() // 阻塞等待第一条
                try {
                    withTimeout(flushIntervalMs) {
                        while (true) batch += incoming.receive()
                    }
                } catch (_: TimeoutCancellationException) {
                    // 窗口期结束，提交本批
                }
                synchronized(pending) {
                    if (paused) {
                        pending += batch
                    } else {
                        // 先并入暂停期间缓冲的旧日志，再接当前批，保证时间线顺序
                        commit(pending.toList() + batch)
                        pending.clear()
                    }
                }
            }
        }
    }

    fun add(entries: List<LogEntry>) {
        if (entries.isNotEmpty()) incoming.trySend(entries)
    }

    fun stop() {
        flushJob?.cancel()
        flushJob = null
    }

    fun add(entry: LogEntry) = add(listOf(entry))

    fun clear() {
        synchronized(pending) { pending.clear() }
        _entries.value = emptyList()
        _trimmedCount.value = 0L
    }

    /** 仅 flusher 协程串行调用，直接读写即可 */
    private fun commit(batch: List<LogEntry>) {
        val merged = _entries.value + batch
        val excess = merged.size - maxEntries
        if (excess > 0) {
            _trimmedCount.value += excess
            _entries.value = merged.subList(excess, merged.size)
        } else {
            _entries.value = merged
        }
    }
}
