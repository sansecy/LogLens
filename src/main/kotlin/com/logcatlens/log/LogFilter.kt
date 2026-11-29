package com.logcatlens.log

import com.logcatlens.i18n.Msg
import com.logcatlens.i18n.msg
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel

/**
 * 简化版 Android Studio 风格查询语法：
 * - 空格分隔的多条件 AND 组合
 * - 键值对：`tag:xxx` `msg:xxx` `pid:123`
 * - `-` 前缀表示排除，如 `-tag:TestSdk`
 * - 纯文本：匹配 tag 或 message（含引号包裹的空格词，如 `"fatal exception"`）
 * - regexMode=true 时各条件的值按正则解释
 */
object LogFilter {

    sealed interface Result {
        /** @property matcher 全部条件通过才返回 true */
        data class Valid(val matcher: (LogEntry) -> Boolean) : Result

        /** 解析失败（如非法正则），UI 应提示且不过滤；消息为语言无关的 Msg，展示方按当前语言翻译 */
        data class Invalid(val message: Msg) : Result
    }

    private val supportedKeys = setOf("tag", "msg", "pid")

    fun parse(query: String, regexMode: Boolean): Result {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return Result.Valid { true }

        val predicates = mutableListOf<(LogEntry) -> Boolean>()
        val negations = mutableListOf<Boolean>()

        for (token in tokens) {
            val (negated, body) = if (token.startsWith("-") && token.length > 1) {
                true to token.substring(1)
            } else {
                false to token
            }
            val predicate = try {
                parseToken(body, regexMode)
            } catch (_: IllegalArgumentException) {
                return Result.Invalid(msg("filter.invalidRegex", body))
            }
            predicate ?: return Result.Invalid(msg("filter.unparsedCondition", body))
            predicates += predicate
            negations += negated
        }

        return Result.Valid { entry ->
            predicates.indices.all { i ->
                val pass = predicates[i](entry)
                if (negations[i]) !pass else pass
            }
        }
    }

    /**
     * 块级过滤：主条目与其续行（多行消息的后续行）视为一个整体，避免堆栈被截断。
     * - 文本/键值匹配：块内任意一行命中 → 整块显示
     * - 级别过滤：按主条目级别（续行继承主条目级别）
     * - [matcher] 为 null（空查询）时仅按级别过滤
     * - 缓冲区裁剪产生的孤儿续行（前面无主条目）按独立条目处理
     */
    fun applyFilter(
        entries: List<LogEntry>,
        matcher: ((LogEntry) -> Boolean)?,
        enabledLevels: Set<LogLevel>,
    ): List<LogEntry> {
        if (matcher == null) {
            return entries.filter { it.level in enabledLevels }
        }
        val result = ArrayList<LogEntry>(entries.size)
        var blockStart = -1
        var blockMatched = false
        for ((index, entry) in entries.withIndex()) {
            when {
                !entry.isContinuation -> {
                    // 提交上一块
                    flushBlock(entries, blockStart, index, blockMatched, enabledLevels, result)
                    blockStart = index
                    blockMatched = matcher(entry)
                }
                blockStart >= 0 -> {
                    if (!blockMatched && matcher(entry)) blockMatched = true
                }
                else -> {
                    // 孤儿续行（主条目已被环形缓冲裁剪）
                    if (matcher(entry) && entry.level in enabledLevels) result += entry
                }
            }
        }
        flushBlock(entries, blockStart, entries.size, blockMatched, enabledLevels, result)
        return result
    }

    private fun flushBlock(
        entries: List<LogEntry>,
        start: Int,
        end: Int,
        matched: Boolean,
        enabledLevels: Set<LogLevel>,
        result: MutableList<LogEntry>,
    ) {
        if (start < 0) return
        if (matched && entries[start].level in enabledLevels) {
            result.addAll(entries.subList(start, end))
        }
    }

    /**
     * 进程视图过滤（进程下拉用）：只显示选中 pid 的日志。
     * - 续行（多行堆栈）跟随所属块
     * - LogLens 标记条目（如"进程已重启"，pid=-1）始终可见
     */
    fun pidMatcher(pid: Int): (LogEntry) -> Boolean = { entry ->
        entry.pid == pid || entry.isContinuation || (entry.pid == -1 && entry.tag == "LogLens")
    }

    private fun parseToken(body: String, regexMode: Boolean): ((LogEntry) -> Boolean)? {        val colonIndex = body.indexOf(':')
        if (colonIndex > 0) {
            val key = body.substring(0, colonIndex).lowercase()
            val value = body.substring(colonIndex + 1)
            if (value.isEmpty()) return null
            return when (key) {
                "tag" -> stringPredicate(value, regexMode) { it.tag }
                "msg" -> stringPredicate(value, regexMode) { it.message }
                "pid" -> value.toIntOrNull()?.let { pid -> { e: LogEntry ->
                    // 续行（多行堆栈）无独立 pid，跟随匹配避免堆栈被过滤掉
                    e.pid == pid || e.isContinuation
                } }
                else -> null
            }
        }
        // 纯文本：tag 或 message 命中即可
        return stringPredicate(body, regexMode) { e -> "${e.tag} ${e.message}" }
    }

    private fun stringPredicate(
        value: String,
        regexMode: Boolean,
        field: (LogEntry) -> String,
    ): (LogEntry) -> Boolean {
        if (regexMode) {
            val regex = try {
                Regex(value, RegexOption.IGNORE_CASE)
            } catch (e: Exception) {
                throw IllegalArgumentException("invalid regex: $value")
            }
            return { entry -> regex.containsMatchIn(field(entry)) }
        }
        val needle = value.lowercase()
        return { entry -> field(entry).lowercase().contains(needle) }
    }

    /** 按空格分词，支持双引号包裹含空格的词 */
    internal fun tokenize(query: String): List<String> {
        val tokens = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (c in query) {
            when {
                c == '"' -> inQuotes = !inQuotes
                c.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) tokens += current.toString().also { current.clear() }
                }
                else -> current.append(c)
            }
        }
        if (current.isNotEmpty()) tokens += current.toString()
        return tokens
    }
}
