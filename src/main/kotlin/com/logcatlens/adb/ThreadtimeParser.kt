package com.logcatlens.adb

import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * 解析 `adb logcat -v threadtime` 输出行。
 *
 * 标准行格式：`03-27 10:15:22.123  1234  5678 D MyTag   : message`
 * 无法匹配头部的非空行视为上一条多行消息的续行。
 */
object ThreadtimeParser {

    private val headerRegex = Regex(
        """^(\d{1,2}-\d{1,2})\s+(\d{1,2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+(.*)$"""
    )

    /** logcat 缓冲区分隔行，如 `--------- beginning of main` */
    private val separatorPrefix = "---------"

    /**
     * @param previousLevel 上一条日志的级别（用于续行继承），无则默认 INFO
     */
    fun parse(
        line: String,
        previousLevel: LogLevel? = null,
        now: LocalDate = LocalDate.now(),
    ): LogEntry? {
        if (line.isBlank()) return null
        if (line.startsWith(separatorPrefix)) return null

        val match = headerRegex.find(line)
            ?: return continuationEntry(line, previousLevel)

        val (datePart, timePart, pid, tid, levelChar, rest) = match.destructured
        val level = LogLevel.fromChar(levelChar[0]) ?: return continuationEntry(line, previousLevel)

        // tag 与 message 以第一个冒号分隔（logd 固定输出 `TAG: msg`）
        val colonIndex = rest.indexOf(':')
        val (tag, message) = if (colonIndex >= 0) {
            rest.substring(0, colonIndex).trim() to rest.substring(colonIndex + 1).trimStart()
        } else {
            rest.trim() to ""
        }

        val resolvedDate = resolveDate(datePart, now)
            ?: return continuationEntry(line, previousLevel)
        return LogEntry(
            // AS 同款展示：带年份的完整时间戳
            timeText = "$resolvedDate $timePart",
            timeMillis = epochMillis(resolvedDate, timePart),
            pid = pid.toInt(),
            tid = tid.toInt(),
            level = level,
            tag = tag,
            message = message,
        )
    }

    private fun continuationEntry(line: String, previousLevel: LogLevel?): LogEntry = LogEntry(
        timeText = "",
        timeMillis = null,
        pid = -1,
        tid = -1,
        level = previousLevel ?: LogLevel.INFO,
        tag = "",
        message = line,
        isContinuation = true,
    )

    /**
     * threadtime 不含年份：取"最近一个不晚于当前日期的 (月-日)"构造完整日期。
     * 处理跨年（1 月看到 12-31 → 去年）与同月未来日（4 月 1 日看到 03-31 → 去年）。
     */
    private fun resolveDate(datePart: String, now: LocalDate): LocalDate? {
        return try {
            val (month, day) = datePart.split('-').map { it.toInt() }
            val candidate = LocalDate.of(now.year, month, day)
            if (candidate.isAfter(now)) candidate.minusYears(1) else candidate
        } catch (_: Exception) {
            null
        }
    }

    private fun epochMillis(date: LocalDate, timePart: String): Long? {
        return try {
            val (h, min, secFloat) = timePart.split(':').map { it.toDouble() }
            val sec = secFloat.toInt()
            val millis = ((secFloat - sec) * 1000).toInt()
            LocalDateTime.of(date, LocalTime.of(h.toInt(), min.toInt(), sec, millis * 1_000_000))
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }
}
