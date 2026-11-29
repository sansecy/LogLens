/**
 * 单个 Logcat 会话的状态与业务逻辑（自 Kotlin AppViewModel.kt 移植）：
 * 设备附着/断开、进程列表与重启跟随、日志流生命周期、清屏/清缓冲。
 * 设备列表由 SessionManager 统一轮询并广播。
 */
import { AdbTransport } from '../adb/AdbTransport'
import {
  ALL_LEVELS, createEntry, DeviceInfo, LogLevel, logLevelFromChar,
  LogEntry, ProcessInfo, deviceDisplayName,
} from '../core/LogEntry'
import { LogRepository } from '../core/LogRepository'
import { LanguageRef, Msg, msg, t } from '../core/Strings'

/** 进程重启跟随用的标记条目（对应 Kotlin AppViewModel.marker） */
function markerEntry(text: string): LogEntry {
  return createEntry({
    timeText: '',
    timeMillis: null,
    pid: -1,
    tid: -1,
    level: LogLevel.INFO,
    tag: 'LogLens',
    message: `―― ${text} ――`,
    isContinuation: false,
  })
}

/** 单个 Logcat 会话的持久化配置（与桌面版 SessionConfig 同构） */
export interface SessionConfig {
  name: string
  deviceSerial: string | null
  query: string
  regexMode: boolean
  enabledLevels: string[]
  paused: boolean
  autoScroll: boolean
}

export interface SessionDeps {
  adb: AdbTransport
  /** 当前生效语言（落库的 marker 条目按产生时语言翻译） */
  langRef: LanguageRef
}

let nextSessionUid = 1

export class Session {
  /** 稳定标识：webview 区分 delta/sync 归属（索引会随关闭标签变化） */
  readonly uid: string

  name: string
  /** 用户选择的设备 serial；为空时自动附着第一台可用设备 */
  desiredSerial: string | null

  // ---- 过滤/视图（webview 本地持有并回传，宿主仅存用于持久化） ----
  query: string
  regexMode: boolean
  enabledLevels: Set<LogLevel>
  paused: boolean
  autoScroll: boolean

  // ---- 设备/进程 ----
  selectedDevice: DeviceInfo | null = null
  processes: ProcessInfo[] = []
  selectedProcess: ProcessInfo | null = null

  /**
   * pid → 包名 缓存（含历史）：进程退出后日志仍能显示包名（AS 同款行为）。
   * 仅增不减，避免 pid 失效后历史条目丢包名。
   */
  private readonly packageCache = new Map<number, string>()

  statusMessage: Msg | null = null

  readonly repository = new LogRepository()

  /** 任一状态变化时通知宿主（界面推送/持久化），由 SessionManager 接线 */
  onChanged: (() => void) | null = null

  private readonly adb: AdbTransport
  private readonly langRef: LanguageRef
  private streamCancel: (() => void) | null = null
  private followTimer: ReturnType<typeof setInterval> | null = null

  constructor(deps: SessionDeps, config?: Partial<SessionConfig> | null) {
    this.adb = deps.adb
    this.langRef = deps.langRef
    this.uid = `s${nextSessionUid++}`
    this.name = config?.name?.trim() ?? ''
    this.desiredSerial = config?.deviceSerial ?? null
    this.query = config?.query ?? ''
    this.regexMode = config?.regexMode ?? false
    this.paused = config?.paused ?? false
    this.autoScroll = config?.autoScroll ?? true
    const levels = (config?.enabledLevels ?? [])
      .map(logLevelFromChar)
      .filter((l): l is LogLevel => l !== null)
    this.enabledLevels = levels.length > 0 ? new Set(levels) : new Set(ALL_LEVELS)
  }

  /** 恢复的会话同样需要启动仓库 flusher，否则日志只进队列不提交、界面始终为空 */
  start(): void {
    this.repository.start()
    this.repository.paused = this.paused
  }

  dispose(): void {
    this.stopFollow()
    this.streamCancel?.()
    this.streamCancel = null
    this.repository.stop()
  }

  /** 导出当前会话配置，用于持久化 */
  currentConfig(): SessionConfig {
    return {
      name: this.name,
      deviceSerial: this.desiredSerial,
      query: this.query,
      regexMode: this.regexMode,
      enabledLevels: ALL_LEVELS.filter(l => this.enabledLevels.has(l)),
      paused: this.paused,
      autoScroll: this.autoScroll,
    }
  }

  /** pid→包名 快照（历史日志显示包名列） */
  packageMap(): Record<number, string> {
    return Object.fromEntries(this.packageCache)
  }

  /** webview 视图状态回传（打字/开关即时，宿主仅存 + 持久化） */
  setQuery(query: string): void {
    this.query = query
    this.touch()
  }

  setRegexMode(regexMode: boolean): void {
    this.regexMode = regexMode
    this.touch()
  }

  setAutoScroll(autoScroll: boolean): void {
    this.autoScroll = autoScroll
    this.touch()
  }

  setEnabledLevels(shortNames: string[]): void {
    const parsed = shortNames
      .map(logLevelFromChar)
      .filter((l): l is LogLevel => l !== null)
    if (parsed.length > 0) {
      this.enabledLevels = new Set(parsed)
      this.touch()
    }
  }

  togglePause(): void {
    this.paused = !this.paused
    this.repository.paused = this.paused
    this.touch()
  }

  clearLocalLogs(): void {
    this.repository.clear()
    this.setStatus(msg('msg.clearedLocal'))
  }

  clearDeviceBuffer(): void {
    const device = this.selectedDevice
    if (!device) return
    this.adb.clearLogcat(device.serial)
      .then(() => {
        this.repository.clear()
        this.setStatus(msg('msg.deviceBufferCleared'))
      })
      .catch((e: unknown) => {
        this.setStatus(msg('msg.deviceBufferClearFailed', errorMessage(e)))
      })
  }

  // ---- 设备管理 ----

  /** 由 SessionManager 在设备列表变化（含首次加载）时调用 */
  onDevicesChanged(list: DeviceInfo[]): void {
    const serial = this.desiredSerial
    const matched = serial ? list.find(d => d.serial === serial) : undefined
    if (matched) {
      const previous = this.selectedDevice
      if (!previous || previous.serial !== matched.serial || previous.state !== matched.state) {
        // 设备首次附着，或从 offline 恢复为 device：重启日志流
        this.selectedDevice = matched
        this.startLogStream()
        if (!previous || previous.serial !== matched.serial) this.refreshProcesses(true)
      } else {
        this.selectedDevice = matched
      }
    } else if (serial) {
      // 用户选的设备消失：只断开，不擅自切到别的设备
      this.detachDevice()
    } else if (list.length > 0) {
      // 新会话/首次启动：自动附着第一台可用设备，并锁定以免列表顺序变化导致错切
      const target = list.find(d => d.state === 'device') ?? list[0]
      this.desiredSerial = target.serial
      this.attachDevice(target)
    } else {
      this.detachDevice()
    }
  }

  selectDevice(device: DeviceInfo): void {
    this.desiredSerial = device.serial
    this.attachDevice(device)
  }

  private attachDevice(device: DeviceInfo): void {
    if (this.selectedDevice?.serial === device.serial && this.streamCancel) return
    this.selectedDevice = device
    this.selectedProcess = null
    this.repository.clear()
    this.startLogStream()
    this.refreshProcesses()
    this.setStatus(msg('msg.connected', deviceDisplayName(device)))
  }

  private detachDevice(): void {
    this.selectedDevice = null
    this.selectedProcess = null
    this.processes = []
    this.streamCancel?.()
    this.streamCancel = null
    this.stopFollow()
    this.repository.clear()
    this.setStatus(this.desiredSerial ? msg('msg.deviceDisconnected') : msg('msg.noDevice'))
  }

  // ---- 进程管理 ----

  refreshProcesses(silent = false): void {
    const device = this.selectedDevice
    if (!device) return
    this.adb.listProcesses(device.serial)
      .then(list => {
        this.processes = list
        // 累积 pid→包名 缓存（含已退出进程，供历史日志显示包名）
        for (const p of list) {
          if (!this.packageCache.has(p.pid)) this.packageCache.set(p.pid, p.name)
        }
        // 保持已选进程（若仍存在）
        const selected = this.selectedProcess
        if (selected) {
          this.selectedProcess = list.find(p => p.pid === selected.pid) ?? selected
        }
        this.touch()
      })
      .catch((e: unknown) => {
        if (!silent) this.setStatus(msg('msg.processListFailed', errorMessage(e)))
      })
  }

  selectProcess(process: ProcessInfo | null): void {
    this.selectedProcess = process
    // 进程选择是视图过滤（webview 按 selectedProcess.pid 过滤显示），
    // 不重启用 --pid 的日志流：API 21 等旧设备 logcat 不支持 --pid，
    // 重启会让流直接退出，且源端过滤对已收集的日志本就不可见
    if (process) this.startFollowProcess(process)
    else this.stopFollow()
    this.touch()
  }

  /**
   * 进程跟随：定期核对 pid，进程重启（pid 变化）后自动重新锁定并重启日志流。
   */
  private startFollowProcess(process: ProcessInfo): void {
    this.stopFollow()
    const targetPid = process.pid
    this.followTimer = setInterval(() => {
      if (this.selectedProcess?.name !== process.name) {
        this.stopFollow()
        return
      }
      const device = this.selectedDevice
      if (!device) {
        this.stopFollow()
        return
      }
      this.adb.pidOf(device.serial, process.name)
        .then(newPid => {
          if (
            newPid !== null && newPid !== targetPid
            && this.selectedProcess?.name === process.name
          ) {
            // marker 是落库数据，按产生时的语言翻译，不随切换追溯
            this.repository.add(markerEntry(t(this.langRef.lang, 'msg.processRestarted', process.name, newPid)))
            this.selectedProcess = { pid: newPid, name: process.name }
            this.processes = this.processes.map(p =>
              p.name === process.name ? { pid: newPid, name: p.name } : p,
            )
            // 视图过滤随 selectedProcess.pid 自动跟随新进程，无需重启日志流
            this.startFollowProcess(this.selectedProcess)
            this.touch()
          }
        })
        .catch(() => {
          // 设备短暂不可用时忽略，下轮重试
        })
    }, 2000)
  }

  private stopFollow(): void {
    if (this.followTimer) {
      clearInterval(this.followTimer)
      this.followTimer = null
    }
  }

  // ---- 日志流 ----

  private startLogStream(): void {
    this.streamCancel?.()
    this.streamCancel = null
    const device = this.selectedDevice
    if (!device) return
    const pid = this.selectedProcess?.pid ?? null
    this.streamCancel = this.adb.streamLogcat(device.serial, pid, {
      onEntry: entry => this.repository.add(entry),
      onEnd: error => {
        if (error) this.setStatus(msg('msg.streamBroken', error))
      },
    })
  }

  /** 状态栏消息（宿主与测试均需设置，如"已刷新设备列表"）；Msg 展示时按当前语言翻译 */
  setStatus(message: Msg): void {
    this.statusMessage = message
    this.touch()
  }

  private touch(): void {
    this.onChanged?.()
  }
}

export function errorMessage(e: unknown): string {
  return e instanceof Error ? e.message : String(e)
}
