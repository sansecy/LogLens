/**
 * adb 文本输出解析（自 Kotlin adb/AdbOutputParser.kt 移植）：
 * 子进程传输调用方与测试共用。
 */
import { DeviceInfo, ProcessInfo } from './LogEntry'

/** 解析 `adb devices -l` 的单行（不含表头；调用方需先 trim） */
export function parseDeviceLine(line: string): DeviceInfo | null {
  const tokens = line.split(/\s+/)
  if (tokens.length < 2) return null
  const [serial, state] = tokens
  const modelToken = tokens.find(t => t.startsWith('model:'))
  const model = modelToken ? modelToken.slice('model:'.length).replace(/_/g, ' ') : ''
  const isWifi = !tokens.some(t => t.startsWith('usb:')) && serial.includes(':')
  return { serial, state, model, isWifi }
}

/** 解析 `adb shell ps` 全文；兼容新版 PID NAME 两列与旧版 ps -A 多列 */
export function parsePsOutput(raw: string): ProcessInfo[] {
  const result: ProcessInfo[] = []
  const lines = raw.split(/\r?\n/).filter(l => l.trim())
  const modern = (lines[0] ?? '').startsWith('PID')
  for (const line of lines.slice(modern ? 1 : 0)) {
    const tokens = line.trim().split(/\s+/)
    if (modern) {
      // PID NAME 两列
      if (tokens.length >= 2) {
        const pid = Number.parseInt(tokens[0], 10)
        if (Number.isFinite(pid)) result.push({ pid, name: tokens[1] })
      }
    } else {
      // 传统 ps：USER PID PPID ... NAME（最后一列为进程名）
      if (tokens.length >= 9) {
        const pid = Number.parseInt(tokens[1], 10)
        if (Number.isFinite(pid)) result.push({ pid, name: tokens[tokens.length - 1] })
      }
    }
  }
  return result
}
