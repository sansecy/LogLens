/**
 * 应用级会话管理（自 Kotlin SessionManager.kt 移植）：持有共享 AdbTransport，
 * 管理多个相互独立的 Session 会话，统一轮询设备列表并广播给各会话。
 * 仅本类负责关闭 adb 客户端。
 */
import { AdbTransport } from '../adb/AdbTransport'
import { DeviceInfo } from '../core/LogEntry'
import { LanguageRef, Msg, msg, t } from '../core/Strings'
import { Session, SessionConfig } from './Session'

export class SessionManager {
  sessions: Session[] = []

  activeIndex = 0

  /** 当前激活会话；索引越界时回退到首个会话，保证 UI 永远拿得到非空会话 */
  get activeSession(): Session {
    return this.sessions[this.activeIndex] ?? this.sessions[0]
  }

  devices: DeviceInfo[] = []

  adbError: Msg | null = null

  /** 任一会话/设备状态变化时通知宿主 */
  onChanged: (() => void) | null = null

  private pollTimer: ReturnType<typeof setInterval> | null = null
  private nameCounter = 0

  constructor(
    private readonly adb: AdbTransport,
    private readonly langRef: LanguageRef,
  ) {}

  start(configs: SessionConfig[] = [], savedActiveIndex = 0): void {
    if (configs.length === 0) {
      this.addSession()
    } else {
      for (const config of configs) {
        const session = this.newSession(config)
        this.sessions.push(session)
        session.start()
      }
      this.activeIndex = Math.min(Math.max(savedActiveIndex, 0), this.sessions.length - 1)
    }
    void this.refreshDevices(true)
    this.pollTimer = setInterval(() => void this.refreshDevices(true), 5000)
  }

  addSession(): void {
    const session = this.newSession(null)
    this.sessions.push(session)
    session.start()
    // 立即应用已缓存的设备列表，不必等下一个轮询周期
    session.onDevicesChanged(this.devices)
    this.activeIndex = this.sessions.length - 1
    this.touch()
  }

  closeSession(at: number): void {
    if (at < 0 || at >= this.sessions.length) return
    const [removed] = this.sessions.splice(at, 1)
    removed.dispose()

    if (this.sessions.length === 0) {
      this.addSession() // 永不归零：重建一个全新的默认会话
      return
    }
    let next = this.activeIndex
    if (at < next) {
      next -= 1
    } else if (at === next) {
      next = Math.min(next, this.sessions.length - 1)
    }
    this.activeIndex = Math.min(Math.max(next, 0), this.sessions.length - 1)
    this.touch()
  }

  selectSession(at: number): void {
    if (at >= 0 && at < this.sessions.length && at !== this.activeIndex) {
      this.activeIndex = at
      this.touch()
    }
  }

  renameSession(at: number, name: string): void {
    const trimmed = name.trim()
    if (at >= 0 && at < this.sessions.length && trimmed) {
      this.sessions[at].name = trimmed
      this.touch()
    }
  }

  /** 由 UI（设备下拉展开/刷新按钮）触发 */
  async refreshDevices(silent = true): Promise<void> {
    try {
      const list = await this.adb.listDevices()
      this.devices = list
      this.adbError = null
      for (const session of this.sessions) session.onDevicesChanged(list)
      if (!silent) this.sessions[this.activeIndex]?.setStatus(msg('msg.devicesRefreshed', list.length))
      this.touch()
    } catch (e) {
      // 瞬时失败保留上次列表，避免把全部会话误判为设备断开
      const message = e instanceof Error ? e.message : String(e)
      this.adbError = msg('msg.adbUnavailable', message)
      if (!silent) this.sessions[this.activeIndex]?.setStatus(this.adbError)
      this.touch()
    }
  }

  snapshot(): SessionConfig[] {
    return this.sessions.map(s => s.currentConfig())
  }

  dispose(): void {
    if (this.pollTimer) clearInterval(this.pollTimer)
    this.pollTimer = null
    for (const session of this.sessions) session.dispose()
    this.adb.dispose()
  }

  private newSession(config: SessionConfig | null): Session {
    this.nameCounter++
    const name = config?.name?.trim() || t(this.langRef.lang, 'session.defaultName', this.nameCounter)
    const session = new Session({ adb: this.adb, langRef: this.langRef }, config)
    session.name = name
    session.onChanged = () => this.touch()
    return session
  }

  private touch(): void {
    this.onChanged?.()
  }
}
