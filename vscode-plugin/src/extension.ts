import * as vscode from 'vscode'
import { AdbClient } from './adb/AdbClient'
import { LensHost } from './LensHost'
import { SessionManager } from './session/SessionManager'
import { SettingsStore } from './SettingsStore'

export function activate(context: vscode.ExtensionContext): void {
  const adbPath = vscode.workspace.getConfiguration('loglens').get<string>('adbPath') ?? ''
  const adb = new AdbClient(adbPath || undefined)
  const store = new SettingsStore(context.globalState)
  const saved = store.load()

  const manager = new SessionManager(adb)
  manager.start(saved.sessions, saved.activeSessionIndex)

  const host = new LensHost(context.extensionUri, manager, store, adb.adbExecutable)

  context.subscriptions.push(
    host,
    adb,
    vscode.commands.registerCommand('loglens.open', () => host.openEditorPanel()),
    vscode.window.registerWebviewViewProvider('loglens.view', host, {
      webviewOptions: { retainContextWhenHidden: true },
    }),
    vscode.workspace.onDidChangeConfiguration(e => {
      if (e.affectsConfiguration('loglens.adbPath')) {
        void vscode.window.showInformationMessage('LogLens：adb 路径已更新，重启窗口后生效。')
      }
    }),
  )
}

export function deactivate(): void {
  // 资源释放由 context.subscriptions（LensHost.dispose）统一处理
}
