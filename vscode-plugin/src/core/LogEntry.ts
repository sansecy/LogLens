/**
 * 日志数据模型（自 Kotlin model/LogEntry.kt 移植）。
 * 无任何环境依赖：扩展宿主负责创建条目，webview 只消费序列化副本。
 */

/** logcat 日志级别（threadtime 输出中的单字符），枚举值即短名，便于序列化 */
export enum LogLevel {
  VERBOSE = 'V',
  DEBUG = 'D',
  INFO = 'I',
  WARN = 'W',
  ERROR = 'E',
  FATAL = 'F',
}

const LEVEL_BY_CHAR = new Map<string, LogLevel>([
  ['V', LogLevel.VERBOSE],
  ['D', LogLevel.DEBUG],
  ['I', LogLevel.INFO],
  ['W', LogLevel.WARN],
  ['E', LogLevel.ERROR],
  ['F', LogLevel.FATAL],
])

/** V→F 固定顺序（级别开关、持久化均按此序） */
export const ALL_LEVELS: LogLevel[] = [
  LogLevel.VERBOSE,
  LogLevel.DEBUG,
  LogLevel.INFO,
  LogLevel.WARN,
  LogLevel.ERROR,
  LogLevel.FATAL,
]

export function logLevelFromChar(c: string): LogLevel | null {
  return LEVEL_BY_CHAR.get(c) ?? null
}

/** 一条日志条目。多行消息的续行以 isContinuation=true 单独成条，继承上一条级别 */
export interface LogEntry {
  readonly id: number
  readonly timeText: string
  readonly timeMillis: number | null
  readonly pid: number
  readonly tid: number
  readonly level: LogLevel
  readonly tag: string
  readonly message: string
  readonly isContinuation: boolean
}

let nextEntryId = 1

/** 全局自增 id：虚拟列表 key 与环形缓冲裁剪后保持可见行的锚点（对应 Kotlin AtomicLong） */
export function allocEntryId(): number {
  return nextEntryId++
}

export function createEntry(init: Omit<LogEntry, 'id'>): LogEntry {
  return { id: allocEntryId(), ...init }
}

/** 消息中含 FATAL EXCEPTION 崩溃起始标记 */
export function isCrashStart(entry: LogEntry): boolean {
  return entry.message.includes('FATAL EXCEPTION')
}

/** 一台已连接的 Android 设备 */
export interface DeviceInfo {
  serial: string
  state: string
  model: string
  isWifi: boolean
}

export function deviceDisplayName(d: DeviceInfo): string {
  return d.model ? `${d.model} (${d.serial})` : d.serial
}

/** 设备上的一个运行中进程 */
export interface ProcessInfo {
  pid: number
  name: string
}

export function processDisplayName(p: ProcessInfo): string {
  return `${p.name} (${p.pid})`
}

/**
 * 紧凑序列化（快照传输用）：宿主→webview 全量同步最多 5 万条，
 * 数组形式比对象省约一半体积。
 * 形如 [id, timeText, timeMillis, pid, tid, level, tag, message, isContinuation]
 */
export type CompactEntry = [
  number, string, number | null, number, number, LogLevel, string, string, 0 | 1,
]

export function toCompact(e: LogEntry): CompactEntry {
  return [
    e.id, e.timeText, e.timeMillis, e.pid, e.tid,
    e.level, e.tag, e.message, e.isContinuation ? 1 : 0,
  ]
}

export function fromCompact(a: CompactEntry): LogEntry {
  return {
    id: a[0], timeText: a[1], timeMillis: a[2], pid: a[3], tid: a[4],
    level: a[5], tag: a[6], message: a[7], isContinuation: a[8] === 1,
  }
}
