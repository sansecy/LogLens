/**
 * 解析 `adb logcat -v threadtime` 输出行（自 Kotlin adb/ThreadtimeParser.kt 逐行移植）。
 *
 * 标准行格式：`03-27 10:15:22.123  1234  5678 D MyTag   : message`
 * 无法匹配头部的非空行视为上一条多行消息的续行。
 */
import { createEntry, LogEntry, LogLevel, logLevelFromChar } from './LogEntry'

const HEADER_REGEX = /^(\d{1,2}-\d{1,2})\s+(\d{1,2}:\d{2}:\d{2}\.\d{3})\s+(\d+)\s+(\d+)\s+([VDIWEF])\s+(.*)$/

/** logcat 缓冲区分隔行，如 `--------- beginning of main` */
const SEPARATOR_PREFIX = '---------'

/**
 * @param previousLevel 上一条日志的级别（用于续行继承），无则默认 INFO
 * @param now 当前日期（跨年推断用，测试可注入固定值）
 */
export function parseThreadtimeLine(
  line: string,
  previousLevel: LogLevel | null = null,
  now: Date = new Date(),
): LogEntry | null {
  if (!line.trim()) return null
  if (line.startsWith(SEPARATOR_PREFIX)) return null

  const match = HEADER_REGEX.exec(line)
  if (!match) return continuationEntry(line, previousLevel)

  const [, datePart, timePart, pid, tid, levelChar, rest] = match
  const level = logLevelFromChar(levelChar)
  if (!level) return continuationEntry(line, previousLevel)

  // tag 与 message 以第一个冒号分隔（logd 固定输出 `TAG: msg`）
  const colonIndex = rest.indexOf(':')
  const tag = colonIndex >= 0 ? rest.slice(0, colonIndex).trim() : rest.trim()
  const message = colonIndex >= 0 ? rest.slice(colonIndex + 1).replace(/^\s+/, '') : ''

  const resolved = resolveDate(datePart, now)
  if (!resolved) return continuationEntry(line, previousLevel)

  return createEntry({
    // AS 同款展示：带年份的完整时间戳
    timeText: `${resolved.label} ${timePart}`,
    timeMillis: epochMillis(resolved, timePart),
    pid: Number.parseInt(pid, 10),
    tid: Number.parseInt(tid, 10),
    level,
    tag,
    message,
    isContinuation: false,
  })
}

function continuationEntry(line: string, previousLevel: LogLevel | null): LogEntry {
  return createEntry({
    timeText: '',
    timeMillis: null,
    pid: -1,
    tid: -1,
    level: previousLevel ?? LogLevel.INFO,
    tag: '',
    message: line,
    isContinuation: true,
  })
}

interface ResolvedDate {
  year: number
  month: number
  day: number
  /** LocalDate.toString() 同款 `yyyy-MM-dd` 标签 */
  label: string
}

/**
 * threadtime 不含年份：取"最近一个不晚于当前日期的 (月-日)"构造完整日期。
 * 处理跨年（1 月看到 12-31 → 去年）与年内未来日（3 月 10 日看到 03-20 → 去年）。
 */
function resolveDate(datePart: string, now: Date): ResolvedDate | null {
  const [monthStr, dayStr] = datePart.split('-')
  const month = Number.parseInt(monthStr, 10)
  const day = Number.parseInt(dayStr, 10)
  if (!Number.isFinite(month) || !Number.isFinite(day)) return null

  const candidate = new Date(now.getFullYear(), month - 1, day)
  const todayMidnight = new Date(now.getFullYear(), now.getMonth(), now.getDate())
  if (candidate.getTime() > todayMidnight.getTime()) {
    candidate.setFullYear(candidate.getFullYear() - 1)
  }
  const year = candidate.getFullYear()
  const m = candidate.getMonth() + 1
  const d = candidate.getDate()
  return {
    year,
    month: m,
    day: d,
    label: `${year}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`,
  }
}

function epochMillis(date: ResolvedDate, timePart: string): number | null {
  const parts = timePart.split(':').map(Number)
  const [h, min, secFloat] = parts
  if ([h, min, secFloat].some(v => !Number.isFinite(v))) return null
  const sec = Math.trunc(secFloat)
  const ms = Math.round((secFloat - sec) * 1000)
  // 本地时区构造（对应 Kotlin ZoneId.systemDefault()）
  return new Date(date.year, date.month - 1, date.day, h, min, sec, ms).getTime()
}
