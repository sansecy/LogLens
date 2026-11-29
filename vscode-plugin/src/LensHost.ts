/**
 * LogLens 宿主：把 SessionManager 的状态推给一个或多个 webview 客户端。
 *
 * 双入口共用同一后端：
 * - 编辑器标签页面板（命令 loglens.open 打开的 WebviewPanel）
 * - 底部面板视图（package.json 声明的 WebviewView）
 *
 * 数据流：宿主是日志数据的权威方（各会话 LogRepository）。
 * 客户端附着/切换会话时收全量 sync（紧凑序列化），此后按仓库的 150ms 批量
 * 提交推送 delta（仅激活会话）。过滤/级别/自动滚动在 webview 本地执行，
 * 持久化所需的视图状态由 webview 回传。
 */
import * as vscode from 'vscode'
import { parseQuery, applyFilter } from './core/LogFilter'
import {
  ALL_LEVELS, LogLevel, LogEntry, logLevelFromChar, ProcessInfo, DeviceInfo, toCompact,
} from './core/LogEntry'
import { LanguageRef, Lang, Msg, msg, t, tMsg } from './core/Strings'
import { SessionManager } from './session/SessionManager'
import { Session } from './session/Session'
import { SettingsStore } from './SettingsStore'

/** meta 广播去抖：会话状态高频变化时合并推送 */
const META_DEBOUNCE_MS = 100
/** 视图状态持久化去抖 */
const SAVE_DEBOUNCE_MS = 500

interface SessionMetaPayload {
  uid: string
  name: string
  desiredSerial: string | null
  selectedDevice: DeviceInfo | null
  selectedProcess: ProcessInfo | null
  processes: ProcessInfo[]
  packages: Record<number, string>
  statusMessage: Msg | null
}

interface MetaPayload {
  type: 'meta'
  /** 当前生效语言（webview 据此翻译全部界面文案） */
  language: Lang
  adbExecutable: string
  adbError: Msg | null
  devices: DeviceInfo[]
  activeIndex: number
  sessions: SessionMetaPayload[]
}

interface SyncPayload {
  type: 'sync'
  meta: MetaPayload
  active: {
    uid: string
    view: {
      query: string
      regexMode: boolean
      enabledLevels: string[]
      paused: boolean
      autoScroll: boolean
    }
    entries: ReturnType<typeof toCompact>[]
    trimmedCount: number
  }
}

type OutboundMessage = MetaPayload | SyncPayload | {
  type: 'delta'
  uid: string
  entries: ReturnType<typeof toCompact>[]
  trimmedCount: number
  /** 仓库被整体清空（清屏/切设备），webview 应重置镜像 */
  cleared: boolean
}

type InboundMessage =
  | { type: 'requestSync' }
  | { type: 'selectSession'; index: number }
  | { type: 'addSession' }
  | { type: 'closeSession'; index: number }
  | { type: 'renameSession'; index: number; name: string }
  | { type: 'selectDevice'; device: DeviceInfo }
  | { type: 'refreshDevices'; silent: boolean }
  | { type: 'selectProcess'; process: ProcessInfo | null }
  | { type: 'refreshProcesses' }
  | { type: 'clearLocal' }
  | { type: 'clearDeviceBuffer' }
  | { type: 'togglePause' }
  | { type: 'viewState'; query: string; regexMode: boolean; enabledLevels: string[]; autoScroll: boolean }
  | { type: 'export'; query: string; regexMode: boolean; enabledLevels: string[] }
  | { type: 'openExternal'; url: string }

export class LensHost implements vscode.Disposable, vscode.WebviewViewProvider {
  private readonly clients = new Set<vscode.Webview>()
  private readonly repoSubs = new Map<Session, () => void>()
  private panel: vscode.WebviewPanel | null = null
  private metaTimer: ReturnType<typeof setTimeout> | null = null
  private saveTimer: ReturnType<typeof setTimeout> | null = null

  constructor(
    private readonly extensionUri: vscode.Uri,
    private readonly manager: SessionManager,
    private readonly store: SettingsStore,
    private readonly adbExecutable: string,
    private readonly langRef: LanguageRef,
  ) {
    manager.onChanged = () => this.scheduleMetaBroadcast()
    this.syncRepositoryListeners()
  }

  /** loglens.language 变更后由 extension.ts 调用：广播新语言，webview 即时翻转文案 */
  onLanguageChanged(): void {
    this.scheduleMetaBroadcast()
  }

  // ---- 入口一：编辑器标签页面板 ----

  openEditorPanel(): void {
    if (this.panel) {
      void this.panel.reveal()
      return
    }
    const panel = vscode.window.createWebviewPanel(
      'loglens.editor',
      'LogLens',
      vscode.ViewColumn.Active,
      {
        enableScripts: true,
        // 隐藏时保持 webview 状态，避免切回时全量重同步
        retainContextWhenHidden: true,
        localResourceRoots: [vscode.Uri.joinPath(this.extensionUri, 'dist', 'web')],
      },
    )
    this.panel = panel
    panel.webview.html = this.html(panel.webview)
    const subs: vscode.Disposable[] = []
    this.attach(panel.webview, subs)
    panel.onDidDispose(() => {
      for (const d of subs) d.dispose()
      if (this.panel === panel) this.panel = null
    }, null, subs)
  }

  // ---- 入口二：底部面板视图 ----

  resolveWebviewView(view: vscode.WebviewView): void {
    view.webview.options = {
      enableScripts: true,
      localResourceRoots: [vscode.Uri.joinPath(this.extensionUri, 'dist', 'web')],
    }
    view.webview.html = this.html(view.webview)
    const subs: vscode.Disposable[] = []
    this.attach(view.webview, subs)
    view.onDidDispose(() => {
      for (const d of subs) d.dispose()
    }, null, subs)
  }

  // ---- 客户端管理 ----

  private attach(webview: vscode.Webview, subs: vscode.Disposable[]): void {
    this.clients.add(webview)
    subs.push({ dispose: () => this.clients.delete(webview) })
    subs.push(webview.onDidReceiveMessage(m => {
      void this.handleMessage(webview, m as InboundMessage)
    }))
    this.sendSync(webview)
  }

  private html(webview: vscode.Webview): string {
    const js = webview.asWebviewUri(vscode.Uri.joinPath(this.extensionUri, 'dist', 'web', 'main.js'))
    const css = webview.asWebviewUri(vscode.Uri.joinPath(this.extensionUri, 'dist', 'web', 'styles.css'))
    const nonce = Math.random().toString(36).slice(2)
	return `<!DOCTYPE html>
<html lang="${this.langRef.lang}">
<head>
<meta charset="UTF-8">
<meta http-equiv="Content-Security-Policy"
      content="default-src 'none'; style-src ${webview.cspSource}; script-src 'nonce-${nonce}';">
<link rel="stylesheet" href="${css}">
</head>
<body>
<div id="app"></div>
<script nonce="${nonce}" src="${js}"></script>
</body>
</html>`
  }

  // ---- 状态推送 ----

  private syncRepositoryListeners(): void {
    for (const session of this.manager.sessions) {
      if (!this.repoSubs.has(session)) {
        this.repoSubs.set(session, session.repository.onChange(event => {
          this.onCommit(session, event)
        }))
      }
    }
    for (const [session, unsub] of this.repoSubs) {
      if (!this.manager.sessions.includes(session)) {
        unsub()
        this.repoSubs.delete(session)
      }
    }
  }

  private onCommit(session: Session, event: { added: LogEntry[]; trimmedCount: number; cleared: boolean }): void {
    // 只镜像激活会话；后台会话由宿主仓库累积，切换时全量同步
    if (session !== this.manager.activeSession) return
    const payload: OutboundMessage = event.cleared
      ? { type: 'delta', uid: session.uid, entries: [], trimmedCount: 0, cleared: true }
      : {
          type: 'delta',
          uid: session.uid,
          entries: event.added.map(toCompact),
          trimmedCount: event.trimmedCount,
          cleared: false,
        }
    this.broadcast(payload)
  }

  private scheduleMetaBroadcast(): void {
    this.syncRepositoryListeners()
    this.scheduleSave()
    if (this.metaTimer) return
    this.metaTimer = setTimeout(() => {
      this.metaTimer = null
      this.broadcast(this.buildMeta())
    }, META_DEBOUNCE_MS)
  }

  private broadcast(message: OutboundMessage): void {
    for (const webview of this.clients) void webview.postMessage(message)
  }

  private buildMeta(): MetaPayload {
    const manager = this.manager
    return {
      type: 'meta',
      language: this.langRef.lang,
      adbExecutable: this.adbExecutable,
      adbError: manager.adbError,
      devices: manager.devices,
      activeIndex: manager.activeIndex,
      sessions: manager.sessions.map(s => ({
        uid: s.uid,
        name: s.name,
        desiredSerial: s.desiredSerial,
        selectedDevice: s.selectedDevice,
        selectedProcess: s.selectedProcess,
        processes: s.processes,
        packages: s.packageMap(),
        statusMessage: s.statusMessage,
      })),
    }
  }

  private sendSync(webview: vscode.Webview): void {
    const session = this.manager.activeSession
    if (!session) return
    const payload: SyncPayload = {
      type: 'sync',
      meta: this.buildMeta(),
      active: {
        uid: session.uid,
        view: {
          query: session.query,
          regexMode: session.regexMode,
          enabledLevels: ALL_LEVELS.filter(l => session.enabledLevels.has(l)),
          paused: session.paused,
          autoScroll: session.autoScroll,
        },
        entries: session.repository.entries.map(toCompact),
        trimmedCount: session.repository.trimmedCount,
      },
    }
    void webview.postMessage(payload)
  }

  // ---- 消息处理 ----

  private async handleMessage(webview: vscode.Webview, msg: InboundMessage): Promise<void> {
    const manager = this.manager
    const session = manager.activeSession
    switch (msg.type) {
      case 'requestSync':
        this.sendSync(webview)
        break
      case 'selectSession':
        manager.selectSession(msg.index)
        break
      case 'addSession':
        manager.addSession()
        break
      case 'closeSession':
        manager.closeSession(msg.index)
        break
      case 'renameSession':
        manager.renameSession(msg.index, msg.name)
        break
      case 'selectDevice':
        session?.selectDevice(msg.device)
        break
      case 'refreshDevices':
        void manager.refreshDevices(msg.silent)
        break
      case 'selectProcess':
        session?.selectProcess(msg.process)
        break
      case 'refreshProcesses':
        session?.refreshProcesses(false)
        break
      case 'clearLocal':
        session?.clearLocalLogs()
        break
      case 'clearDeviceBuffer':
        session?.clearDeviceBuffer()
        break
      case 'togglePause':
        session?.togglePause()
        break
      case 'viewState':
        session?.setQuery(msg.query)
        session?.setRegexMode(msg.regexMode)
        session?.setEnabledLevels(msg.enabledLevels)
        session?.setAutoScroll(msg.autoScroll)
        break
      case 'export':
        await this.exportLogs(session, msg.query, msg.regexMode, msg.enabledLevels)
        break
      case 'openExternal':
        try {
          await vscode.env.openExternal(vscode.Uri.parse(msg.url))
        } catch {
          // URL 非法时忽略（同桌面版静默处理）
        }
        break
    }
  }

  private async exportLogs(
    session: Session | undefined,
    query: string,
    regexMode: boolean,
    enabledLevels: string[],
  ): Promise<void> {
    if (!session) return
    const filter = parseQuery(query, regexMode)
    if (filter.kind === 'invalid') {
      session.setStatus(msg('msg.invalidFilter', tMsg(this.langRef.lang, filter.message)))
      return
    }
    const levels = new Set(
      enabledLevels.map(logLevelFromChar).filter((l): l is LogLevel => l !== null),
    )
    // 与 webview 视图保持一致：导出内容同样应用进程过滤（选中 pid）
    const base = filter.kind === 'valid' ? filter.matcher : null
    const pid = session.selectedProcess?.pid ?? null
    let matcher = base
    if (pid !== null) {
      const pidMatcher = (e: LogEntry) =>
        e.pid === pid || e.isContinuation || (e.pid === -1 && e.tag === 'LogLens')
      matcher = base ? (e => base(e) && pidMatcher(e)) : pidMatcher
    }
    const filtered = applyFilter(session.repository.entries, matcher, levels)
    if (filtered.length === 0) {
      session.setStatus(msg('msg.exportNone'))
      return
    }
    const target = await vscode.window.showSaveDialog({
      defaultUri: vscode.Uri.file(`loglens-${Date.now()}.txt`),
      filters: { [t(this.langRef.lang, 'export.filterType')]: ['txt'] },
    })
    if (!target) return
    const lines = filtered.map(e =>
      e.isContinuation ? e.message : `${e.timeText} ${e.level} ${e.tag}: ${e.message}`,
    )
    try {
      await vscode.workspace.fs.writeFile(target, Buffer.from(`${lines.join('\n')}\n`, 'utf8'))
      session.setStatus(msg('msg.exportDone', filtered.length, target.fsPath))
    } catch (e) {
      session.setStatus(msg('msg.exportFailed', e instanceof Error ? e.message : String(e)))
    }
  }

  // ---- 持久化 ----

  private scheduleSave(): void {
    if (this.saveTimer) return
    this.saveTimer = setTimeout(() => {
      this.saveTimer = null
      this.store.save({
        sessions: this.manager.snapshot(),
        activeSessionIndex: this.manager.activeIndex,
      })
    }, SAVE_DEBOUNCE_MS)
  }

  dispose(): void {
    if (this.metaTimer) clearTimeout(this.metaTimer)
    if (this.saveTimer) clearTimeout(this.saveTimer)
    // 关闭前尽力保存一次会话配置
    this.store.save({
      sessions: this.manager.snapshot(),
      activeSessionIndex: this.manager.activeIndex,
    })
    this.manager.dispose()
  }
}
