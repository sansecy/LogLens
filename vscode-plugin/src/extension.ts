import * as vscode from 'vscode'
import { createAdbTransport } from './adb/createAdbTransport'
import { LanguageRef, Lang, resolveAuto, t } from './core/Strings'
import { LensHost } from './LensHost'
import { SessionManager } from './session/SessionManager'
import { SettingsStore } from './SettingsStore'

/** 解析 loglens.language 设置：auto → 跟随 VS Code 显示语言 */
function readLanguage(): Lang {
  const pref = vscode.workspace.getConfiguration('loglens').get<string>('language') ?? 'auto'
  if (pref === 'zh' || pref === 'en') return pref
  return resolveAuto(vscode.env.language)
}

/** activate 改为异步：探测协议直连可用性后再启动会话（对应桌面版启动时初始化 AdblibTransport） */
export async function activate(context: vscode.ExtensionContext): Promise<void> {
  const adbPath = vscode.workspace.getConfiguration('loglens').get<string>('adbPath') ?? ''
  const adb = await createAdbTransport(adbPath || undefined)
  const store = new SettingsStore(context.globalState)
  const saved = store.load()

  const langRef: LanguageRef = { lang: readLanguage() }
  const manager = new SessionManager(adb, langRef)
  manager.start(saved.sessions, saved.activeSessionIndex)

  const host = new LensHost(context.extensionUri, manager, store, adb.adbExecutable, langRef)

  context.subscriptions.push(
    host,
    adb,
    vscode.commands.registerCommand('loglens.open', () => host.openEditorPanel()),
    vscode.window.registerWebviewViewProvider('loglens.view', host, {
      webviewOptions: { retainContextWhenHidden: true },
    }),
    vscode.workspace.onDidChangeConfiguration(e => {
      if (e.affectsConfiguration('loglens.language')) {
        langRef.lang = readLanguage()
        host.onLanguageChanged()
      }
      if (e.affectsConfiguration('loglens.adbPath')) {
        void vscode.window.showInformationMessage(t(langRef.lang, 'msg.adbPathRestart'))
      }
    }),
  )
}

export function deactivate(): void {
  // 资源释放由 context.subscriptions（LensHost.dispose）统一处理
}
