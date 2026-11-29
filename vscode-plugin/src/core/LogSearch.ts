/**
 * 日志查找（查找栏 Ctrl+F 用，与过滤 LogFilter 相互独立）：
 * - 纯文本、大小写不敏感的子串查找
 * - 匹配范围 = 每条日志的 tag 与 message 逐列独立 contains（续行只有 message）
 * - matchRanges 供行内高亮分段：返回词在文本中的全部区间，按出现顺序、互不重叠
 *
 * webview 与宿主共用 src/core，桌面版 log/LogSearch.kt 为同一逻辑的 Kotlin 实现。
 */
import { LogEntry } from './LogEntry'

export interface TextRange {
  start: number
  end: number
}

/** 文本中词的全部命中区间（大小写不敏感）；needle 为空返回空 */
export function matchRanges(text: string, needle: string): TextRange[] {
  const ranges: TextRange[] = []
  if (!needle) return ranges
  const haystack = text.toLowerCase()
  const lower = needle.toLowerCase()
  let from = haystack.indexOf(lower)
  while (from >= 0) {
    ranges.push({ start: from, end: from + lower.length })
    from = haystack.indexOf(lower, from + lower.length)
  }
  return ranges
}

/** 一条日志是否命中：tag 或 message 独立 contains（续行仅 message，自然由本式覆盖） */
export function entryMatches(entry: LogEntry, needle: string): boolean {
  if (!needle) return false
  const lower = needle.toLowerCase()
  return entry.tag.toLowerCase().includes(lower) || entry.message.toLowerCase().includes(lower)
}

/** 在条目列表中找出所有命中行的下标（供查找栏计数与跳转定位）。
 * 条目对象跨 delta 稳定，小写化结果按对象缓存，避免流式重算时反复分配 */
const lowerCache = new WeakMap<LogEntry, readonly [string, string]>()

function loweredFields(e: LogEntry): readonly [string, string] {
  let v = lowerCache.get(e)
  if (!v) {
    v = [e.tag.toLowerCase(), e.message.toLowerCase()] as const
    lowerCache.set(e, v)
  }
  return v
}

export function findMatchedIndices(entries: readonly LogEntry[], needle: string): number[] {
  const indices: number[] = []
  if (!needle) return indices
  const lower = needle.toLowerCase()
  for (let i = 0; i < entries.length; i++) {
    const [tag, message] = loweredFields(entries[i])
    if (tag.includes(lower) || message.includes(lower)) indices.push(i)
  }
  return indices
}
