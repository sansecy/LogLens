/**
 * 会话配置持久化：存 VS Code globalState（跨窗口、随用户配置同步）。
 * 结构与桌面版 AppSettings 的多会话字段同构，便于未来互导。
 */
import type { Memento } from 'vscode'
import type { SessionConfig } from './session/Session'

export interface StoredSettings {
  sessions: SessionConfig[]
  activeSessionIndex: number
}

const STORAGE_KEY = 'loglens.sessionsV1'

export class SettingsStore {
  constructor(private readonly state: Memento) {}

  load(): StoredSettings {
    const raw = this.state.get<Partial<StoredSettings>>(STORAGE_KEY)
    if (!raw || !Array.isArray(raw.sessions)) {
      return { sessions: [], activeSessionIndex: 0 }
    }
    return {
      sessions: raw.sessions,
      activeSessionIndex: raw.activeSessionIndex ?? 0,
    }
  }

  save(settings: StoredSettings): void {
    void this.state.update(STORAGE_KEY, settings)
  }
}
