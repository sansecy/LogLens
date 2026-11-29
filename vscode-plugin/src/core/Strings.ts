/**
 * 文案中心（宿主与 webview 共用，key 与桌面版 i18n/Strings.kt 同名对齐）：
 * - Lang 为解析后的语言（zh | en）；偏好 auto|zh|en 由宿主解析（auto → vscode.env.language）
 * - t / tMsg 均为纯函数，lang 由调用方传入
 * - 状态栏消息用 Msg{key,args} 结构化传递：产生方只造 Msg，展示方按当前语言翻译，
 *   切换语言后旧消息即时翻转；args 中的底层异常文本保留原文（v1 边界）
 * - 缺 key 回退返回 key 本身（fail-safe，key 一致性由单测保证）
 */
export type Lang = 'zh' | 'en'

/** 共享的可变语言引用：宿主各模块读当前生效语言；设置变更时由 extension.ts 原地更新 */
export interface LanguageRef {
  lang: Lang
}

export interface Msg {
  key: string
  args?: string[]
}

export function msg(key: string, ...args: (string | number)[]): Msg {
  return { key, args: args.map(String) }
}

/** 把 {0} {1} 占位符替换为参数（同一占位符出现多次时全部替换） */
export function format(template: string, args: string[]): string {
  let out = template
  args.forEach((a, i) => {
    out = out.split(`{${i}}`).join(a)
  })
  return out
}

/** auto 偏好解析：VS Code 显示语言以 zh 开头视为中文 */
export function resolveAuto(environmentLang: string): Lang {
  return environmentLang.toLowerCase().startsWith('zh') ? 'zh' : 'en'
}

export function t(lang: Lang, key: string, ...args: (string | number)[]): string {
  const template = DICT[lang][key] ?? key
  return format(template, args.map(String))
}

export function tMsg(lang: Lang, m: Msg): string {
  return format(DICT[lang][m.key] ?? m.key, m.args ?? [])
}

// ---------------------------------------------------------------------------
// 字典：key 与桌面版 i18n/Strings.kt 保持同名对齐（插件端多 3 个专属 key）
// ---------------------------------------------------------------------------
const ZH: Record<string, string> = {
  // 工具栏 / 主体界面
  'device.label': '设备',
  'device.none': '无设备',
  'process.label': '进程',
  'process.all': '全部进程',
  'filter.placeholder': '过滤：tag:xxx  msg:xxx  pid:123  -tag:排除  "纯文本"（空格分隔多条件 AND）',
  'regex.label': '正则',
  'action.refreshProcesses': '刷新进程',
  'action.clearDeviceBuffer': '清设备缓冲',
  'count.display': '显示 {0} / 共 {1} 条',
  'find.noResults': '无结果',
  'find.placeholder': '查找（Enter 下一个，Shift+Enter 上一个）',
  'empty.waiting': '等待日志…（连接设备后自动开始）',
  'empty.connected': '已连接设备，等待日志输出…',
  'empty.processNoLog': '进程 {0} 暂无日志',
  'empty.noMatch': '没有符合过滤条件的日志',
  'follow.latest': '↓ 跟随最新',
  'lang.auto': '跟随系统',
  'lang.zh': '中文',
  'lang.en': 'English',
  'rename.title': '重命名会话',
  'rename.ok': '确定',
  'rename.cancel': '取消',
  'session.defaultName': '会话 {0}',
  // 状态消息（Msg key）
  'msg.connected': '已连接 {0}',
  'msg.noDevice': '无设备',
  'msg.deviceDisconnected': '设备已断开',
  'msg.processListFailed': '获取进程列表失败：{0}',
  'msg.processRestarted': '进程 {0} 已重启，重新锁定 PID={1}',
  'msg.streamBroken': '日志流中断：{0}',
  'msg.clearedLocal': '已清空本地日志',
  'msg.deviceBufferCleared': '已清除设备 logcat 缓冲',
  'msg.deviceBufferClearFailed': '清除设备缓冲失败：{0}',
  'msg.devicesRefreshed': '已刷新设备列表：{0} 台',
  'msg.adbUnavailable': 'adb 不可用：{0}',
  'msg.exportNone': '没有可导出的日志',
  'msg.exportDone': '已导出 {0} 条日志到 {1}',
  'msg.exportFailed': '导出失败：{0}',
  'msg.exportTitle': '导出日志',
  'msg.adbPathRestart': 'LogLens：adb 路径已更新，重启窗口后生效。',
  'msg.invalidFilter': '过滤条件无效：{0}',
  'export.filterType': '文本文件',
  // 过滤错误
  'filter.unparsedCondition': '无法解析条件: {0}（支持 tag:/msg:/pid: 或纯文本）',
  'filter.invalidRegex': '非法正则: {0}',
}

const EN: Record<string, string> = {
  // Toolbar / main UI
  'device.label': 'Device',
  'device.none': 'No device',
  'process.label': 'Process',
  'process.all': 'All processes',
  'filter.placeholder': 'Filter: tag:xxx  msg:xxx  pid:123  -tag:exclude  "plain text" (space-separated conditions, AND)',
  'regex.label': 'Regex',
  'action.refreshProcesses': 'Refresh processes',
  'action.clearDeviceBuffer': 'Clear device buffer',
  'count.display': 'Showing {0} / {1} entries',
  'find.noResults': 'No results',
  'find.placeholder': 'Find (Enter = next, Shift+Enter = previous)',
  'empty.waiting': 'Waiting for logs… (starts automatically once a device connects)',
  'empty.connected': 'Device connected, waiting for log output…',
  'empty.processNoLog': 'No logs from {0} yet',
  'empty.noMatch': 'No logs match the current filter',
  'follow.latest': '↓ Follow latest',
  'lang.auto': 'System default',
  'lang.zh': '中文',
  'lang.en': 'English',
  'rename.title': 'Rename session',
  'rename.ok': 'OK',
  'rename.cancel': 'Cancel',
  'session.defaultName': 'Session {0}',
  // Status messages (Msg keys)
  'msg.connected': 'Connected to {0}',
  'msg.noDevice': 'No device',
  'msg.deviceDisconnected': 'Device disconnected',
  'msg.processListFailed': 'Failed to list processes: {0}',
  'msg.processRestarted': 'Process {0} restarted, re-locked to PID={1}',
  'msg.streamBroken': 'Log stream interrupted: {0}',
  'msg.clearedLocal': 'Local logs cleared',
  'msg.deviceBufferCleared': 'Device logcat buffer cleared',
  'msg.deviceBufferClearFailed': 'Failed to clear device buffer: {0}',
  'msg.devicesRefreshed': 'Device list refreshed: {0} found',
  'msg.adbUnavailable': 'adb unavailable: {0}',
  'msg.exportNone': 'No logs to export',
  'msg.exportDone': 'Exported {0} log entries to {1}',
  'msg.exportFailed': 'Export failed: {0}',
  'msg.exportTitle': 'Export Logs',
  'msg.adbPathRestart': 'LogLens: adb path updated — reload the window to take effect.',
  'msg.invalidFilter': 'Invalid filter: {0}',
  'export.filterType': 'Text Files',
  // Filter errors
  'filter.unparsedCondition': 'Cannot parse condition: {0} (supported: tag:/msg:/pid: or plain text)',
  'filter.invalidRegex': 'Invalid regex: {0}',
}

export const DICT: Record<Lang, Record<string, string>> = { zh: ZH, en: EN }
