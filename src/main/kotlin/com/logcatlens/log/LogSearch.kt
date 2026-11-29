package com.logcatlens.log

import com.logcatlens.model.LogEntry

/**
 * 日志查找（查找栏 Ctrl+F 用，与过滤 [LogFilter] 相互独立）：
 * - 纯文本、大小写不敏感的子串查找
 * - 匹配范围 = 每条日志的 tag 与 message 逐列独立 contains（续行只有 message）
 * - [ranges] 供行内高亮分段：返回词在文本中的全部区间，按出现顺序、互不重叠
 *
 * VS Code 插件 core/LogSearch.ts 为同一逻辑的 TS 实现。
 */
object LogSearch {

    /** 预处理查询词（小写化），供批量匹配零分配复用 */
    fun prepare(query: String): String = query.lowercase()

    /** 一条日志是否命中（needle 须为 [prepare] 产物）；tag 或 message 独立 contains */
    fun entryMatches(entry: LogEntry, needle: String): Boolean {
        if (needle.isEmpty()) return false
        return entry.tag.contains(needle, ignoreCase = true) ||
            entry.message.contains(needle, ignoreCase = true)
    }

    /** 词在文本中的全部命中区间（闭区间）；query 为空返回空列表 */
    fun ranges(text: String, query: String): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        val haystack = text.lowercase()
        val needle = query.lowercase()
        val result = mutableListOf<IntRange>()
        var from = haystack.indexOf(needle)
        while (from >= 0) {
            result.add(from..from + needle.length - 1)
            from = haystack.indexOf(needle, from + needle.length)
        }
        return result
    }
}
