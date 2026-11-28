package com.logcatlens.model

import java.util.concurrent.atomic.AtomicLong

private val logEntryIds = AtomicLong()

/** logcat 日志级别（threadtime 输出中的单字符） */
enum class LogLevel(val shortName: String) {
    VERBOSE("V"),
    DEBUG("D"),
    INFO("I"),
    WARN("W"),
    ERROR("E"),
    FATAL("F");

    companion object {
        fun fromChar(c: Char): LogLevel? = entries.firstOrNull { it.shortName == c.toString() }
    }
}

/**
 * 一条日志条目。多行消息的续行会以 [isContinuation]=true 单独成条，
 * 继承上一条的级别，便于按行渲染与过滤。
 */
data class LogEntry(
    val timeText: String,
    val timeMillis: Long?,
    val pid: Int,
    val tid: Int,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val isContinuation: Boolean = false,
    internal val id: Long = logEntryIds.getAndIncrement(),
) {
    /** 消息中含 FATAL EXCEPTION 崩溃起始标记 */
    val isCrashStart: Boolean get() = message.contains("FATAL EXCEPTION")
}

/** 一台已连接的 Android 设备 */
data class DeviceInfo(
    val serial: String,
    val state: String,
    val model: String,
    val isWifi: Boolean,
) {
    val displayName: String get() = if (model.isNotBlank()) "$model ($serial)" else serial
}

/** 设备上的一个运行中进程 */
data class ProcessInfo(
    val pid: Int,
    val name: String,
) {
    val displayName: String get() = "$name ($pid)"
}
