/**
 * 简化版 Android Studio 风格查询语法（自 Kotlin log/LogFilter.kt 逐行移植）：
 * - 空格分隔的多条件 AND 组合
 * - 键值对：`tag:xxx` `msg:xxx` `pid:123`
 * - `-` 前缀表示排除，如 `-tag:TestSdk`
 * - 纯文本：匹配 tag 或 message（含引号包裹的空格词，如 `"fatal exception"`）
 * - regexMode=true 时各条件的值按正则解释
 *
 * 宿主与 webview 共用同一实现：webview 本地过滤保证打字即时生效，
 * 导出时宿主用相同模块重过滤，两端结果必然一致。
 */
import { LogEntry, LogLevel } from './LogEntry'
import { Msg, msg } from './Strings'

export type EntryMatcher = (entry: LogEntry) => boolean

export type FilterResult =
  | { kind: 'valid'; matcher: EntryMatcher }
  | { kind: 'invalid'; message: Msg }

const INT_PATTERN = /^-?\d+$/

export function parseQuery(query: string, regexMode: boolean): FilterResult {
  const tokens = tokenize(query)
  if (tokens.length === 0) {
    return { kind: 'valid', matcher: () => true }
  }

  const predicates: EntryMatcher[] = []
  const negations: boolean[] = []

  for (const token of tokens) {
    const negated = token.startsWith('-') && token.length > 1
    const body = negated ? token.slice(1) : token
    let predicate: EntryMatcher | null
    try {
      predicate = parseToken(body, regexMode)
    } catch {
      return { kind: 'invalid', message: msg('filter.invalidRegex', body) }
    }
    if (!predicate) {
      return { kind: 'invalid', message: msg('filter.unparsedCondition', body) }
    }
    predicates.push(predicate)
    negations.push(negated)
  }

  return {
    kind: 'valid',
    matcher: entry => predicates.every((pred, i) => {
      const pass = pred(entry)
      return negations[i] ? !pass : pass
    }),
  }
}

/**
 * 块级过滤：主条目与其续行（多行消息的后续行）视为一个整体，避免堆栈被截断。
 * - 文本/键值匹配：块内任意一行命中 → 整块显示
 * - 级别过滤：按主条目级别（续行继承主条目级别）
 * - matcher 为 null（空查询）时仅按级别过滤
 * - 缓冲区裁剪产生的孤儿续行（前面无主条目）按独立条目处理
 */
export function applyFilter(
  entries: readonly LogEntry[],
  matcher: EntryMatcher | null,
  enabledLevels: ReadonlySet<LogLevel>,
): LogEntry[] {
  if (!matcher) {
    return entries.filter(e => enabledLevels.has(e.level))
  }
  const result: LogEntry[] = []
  let blockStart = -1
  let blockMatched = false
  for (let index = 0; index < entries.length; index++) {
    const entry = entries[index]
    if (!entry.isContinuation) {
      // 提交上一块
      flushBlock(entries, blockStart, index, blockMatched, enabledLevels, result)
      blockStart = index
      blockMatched = matcher(entry)
    } else if (blockStart >= 0) {
      if (!blockMatched && matcher(entry)) blockMatched = true
    } else {
      // 孤儿续行（主条目已被环形缓冲裁剪）
      if (matcher(entry) && enabledLevels.has(entry.level)) result.push(entry)
    }
  }
  flushBlock(entries, blockStart, entries.length, blockMatched, enabledLevels, result)
  return result
}

function flushBlock(
  entries: readonly LogEntry[],
  start: number,
  end: number,
  matched: boolean,
  enabledLevels: ReadonlySet<LogLevel>,
  result: LogEntry[],
): void {
  if (start < 0) return
  if (matched && enabledLevels.has(entries[start].level)) {
    for (let i = start; i < end; i++) result.push(entries[i])
  }
}

function parseToken(body: string, regexMode: boolean): EntryMatcher | null {
  const colonIndex = body.indexOf(':')
  if (colonIndex > 0) {
    const key = body.slice(0, colonIndex).toLowerCase()
    const value = body.slice(colonIndex + 1)
    if (!value) return null
    switch (key) {
      case 'tag':
        return stringPredicate(value, regexMode, e => e.tag)
      case 'msg':
        return stringPredicate(value, regexMode, e => e.message)
      case 'pid': {
        if (!INT_PATTERN.test(value)) return null
        const pid = Number.parseInt(value, 10)
        return e =>
          // 续行（多行堆栈）无独立 pid，跟随匹配避免堆栈被过滤掉
          e.pid === pid || e.isContinuation
      }
      default:
        return null
    }
  }
  // 纯文本：tag 或 message 命中即可
  return stringPredicate(body, regexMode, e => `${e.tag} ${e.message}`)
}

function stringPredicate(
  value: string,
  regexMode: boolean,
  field: (entry: LogEntry) => string,
): EntryMatcher {
  if (regexMode) {
    let regex: RegExp
    try {
      regex = new RegExp(value, 'i')
    } catch {
      throw new Error(`invalid regex: ${value}`)
    }
    return entry => regex.test(field(entry))
  }
  const needle = value.toLowerCase()
  return entry => field(entry).toLowerCase().includes(needle)
}

/** 按空格分词，支持双引号包裹含空格的词 */
export function tokenize(query: string): string[] {
  const tokens: string[] = []
  let current = ''
  let inQuotes = false
  for (const c of query) {
    if (c === '"') {
      inQuotes = !inQuotes
    } else if (/\s/.test(c) && !inQuotes) {
      if (current) {
        tokens.push(current)
        current = ''
      }
    } else {
      current += c
    }
  }
  if (current) tokens.push(current)
  return tokens
}
