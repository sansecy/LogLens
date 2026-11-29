/**
 * adb 传输层统一接口（对应 Kotlin adb/AdbTransport.kt）：
 * AdbProtocolClient（协议直连）与 AdbClient（子进程）的双实现，
 * 装配层据此做探测失败回退（对应桌面版 Main.kt 的回退链）。
 */
import { DeviceInfo, LogEntry, ProcessInfo } from '../core/LogEntry'

export interface LogStreamHandlers {
  onEntry: (entry: LogEntry) => void
  /** 流结束（进程退出/设备断开）；主动取消不触发 */
  onEnd: (error: string | null) => void
}

export interface AdbTransport {
  /** 传输层标识与所用 adb 路径（如 "adblib · /path/adb"），用于状态展示 */
  readonly adbExecutable: string
  listDevices(): Promise<DeviceInfo[]>
  listProcesses(serial: string): Promise<ProcessInfo[]>
  pidOf(serial: string, processName: string): Promise<number | null>
  clearLogcat(serial: string): Promise<void>
  streamLogcat(serial: string, pid: number | null, handlers: LogStreamHandlers): () => void
  dispose(): void
}
