/**
 * LogLens webview 界面：会话标签栏 + 两行工具栏 + 虚拟滚动日志表 + 状态栏。
 * 布局与交互对齐桌面版（ui/AppRoot.kt / SessionTabs.kt / LogList.kt）：
 * - 过滤/级别开关/自动滚动在本地执行（共用 core/LogFilter，打字即时生效）
 * - 日志数据来自宿主的 sync 快照 + delta 增量，仅镜像激活会话
 * - 虚拟滚动用固定行高 + 不换行窗口渲染（与 AS 一致，长消息横向滚动）
 */
import { applyFilter, parseQuery } from '../core/LogFilter'
import { findMatchedIndices, matchRanges } from '../core/LogSearch'
import { Lang, Msg, resolveAuto, t, tMsg } from '../core/Strings'
import {
  ALL_LEVELS,
  deviceDisplayName,
  fromCompact,
  isCrashStart,
  logLevelFromChar,
  processDisplayName,
  type CompactEntry,
  type DeviceInfo,
  type LogEntry,
  type LogLevel,
  type ProcessInfo,
} from '../core/LogEntry'

declare function acquireVsCodeApi(): { postMessage(msg: unknown): void }

const vscode = acquireVsCodeApi()

function post(msg: unknown): void {
  vscode.postMessage(msg)
}

// ---- 常量（列宽对齐桌面版 LogList.kt） ----
const ROW_H = 18
const OVERSCAN = 20
const COL = { time: 180, pidtid: 95, tag: 150, pkg: 200, level: 22, gap: 6, pad: 8 }
const CONT_INDENT = COL.pad + COL.time + COL.pidtid + COL.tag + COL.pkg + COL.gap * 2 + COL.level
/** 匹配 http/https 链接，排除常见中英文标点与括号（同桌面版） */
const URL_PATTERN = /https?:\/\/[^\s<>"'，。；！？（）【】]+/gi

const LEVEL_COLORS: Record<LogLevel, string> = {
  V: '#8C8C8C', D: '#6897BB', I: '#AFBF46', W: '#E0AF63', E: '#F75A62', F: '#FF5C57',
}
const LEVEL_BG: Record<LogLevel, string> = {
  V: 'rgba(140,140,140,0.22)', D: 'rgba(104,151,187,0.22)', I: 'rgba(175,191,70,0.22)',
  W: 'rgba(224,175,99,0.22)', E: 'rgba(247,90,98,0.22)', F: 'rgba(255,92,87,0.22)',
}

// ---- 服务端消息（与 LensHost.ts 的协议对应） ----
interface SessionMeta {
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
  /** 当前生效语言（宿主按 loglens.language 设置解析） */
  language: Lang
  adbExecutable: string
  adbError: Msg | null
  devices: DeviceInfo[]
  activeIndex: number
  sessions: SessionMeta[]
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
    entries: CompactEntry[]
    trimmedCount: number
  }
}

type InboundMessage = MetaPayload | SyncPayload | {
  type: 'delta'
  uid: string
  entries: CompactEntry[]
  trimmedCount: number
  cleared: boolean
}

// ---- 本地状态 ----
let meta: MetaPayload | null = null
let currentUid = ''
/** 当前语言：宿主在 meta/sync 中下发；首帧先用 webview 环境语言，避免英文用户看到中文闪屏 */
let lang: Lang = resolveAuto(navigator.language)
const view = {
  query: '',
  regexMode: false,
  enabledLevels: new Set<LogLevel>(ALL_LEVELS),
  paused: false,
  autoScroll: true,
}
let entries: LogEntry[] = []
let trimmedCount = 0
let filtered: LogEntry[] = []
let filterError: Msg | null = null
/** recompute 时实际使用的进程过滤 pid，用于检测 meta 推送中的变化 */
let filterPid: number | null = null
let scrollTop = 0
let viewportH = 0
/** 标签双击判定：记录上次点击的标签索引与时间（毫秒，同桌面版） */
let lastClick = { index: -1, time: 0 }

// ---- 查找栏状态（Ctrl+F 独立查找：不隐藏行，高亮+跳转定位；瞬态不回传宿主） ----
const find = {
  open: false,
  text: '',
  /** 命中行在 filtered 中的下标 */
  matches: [] as number[],
  /** 当前命中在 matches 中的序号（-1=无） */
  pos: -1,
  /** 当前命中行 entry.id（行内高亮加深用） */
  currentRowId: -1,
}

function sessionMeta(): SessionMeta | null {
  return meta?.sessions[meta.activeIndex] ?? null
}

// ---- DOM ----
function el(tag: string, cls?: string, text?: string): HTMLElement {
  const node = document.createElement(tag)
  if (cls) node.className = cls
  if (text !== undefined) node.textContent = text
  return node
}

const tabsEl = el('div', 'tabs')
const deviceDd = el('div', 'field')
const deviceLabel = el('span', 'field-label')
deviceDd.append(deviceLabel, el('span', 'field-arrow', '▾'))

const queryInput = document.createElement('input')
queryInput.className = 'query-input'
queryInput.placeholder = t(lang, 'filter.placeholder')

const regexLabel = el('label', 'regex-toggle')
const regexBox = document.createElement('input')
regexBox.type = 'checkbox'
const regexText = el('span', undefined, t(lang, 'regex.label'))
regexLabel.append(regexBox, regexText)

const row1 = el('div', 'toolbar')
row1.append(deviceDd, queryInput, regexLabel)

const processDd = el('div', 'field')
const processLabel = el('span', 'field-label')
processDd.append(processLabel, el('span', 'field-arrow', '▾'))
const refreshProcBtn = el('button', 'chip', t(lang, 'action.refreshProcesses'))
const clearDevBtn = el('button', 'chip', t(lang, 'action.clearDeviceBuffer'))
const countEl = el('span', 'count')
const errEl = el('span', 'filter-error')
errEl.style.display = 'none'
const levelWrap = el('div', 'spacer')

const row2 = el('div', 'toolbar dense')
row2.append(processDd, refreshProcBtn, clearDevBtn, levelWrap)
const levelButtons = new Map<LogLevel, HTMLElement>()
for (const lvl of ALL_LEVELS) {
  const btn = el('span', 'level', lvl)
  btn.addEventListener('click', () => {
    if (view.enabledLevels.has(lvl)) view.enabledLevels.delete(lvl)
    else view.enabledLevels.add(lvl)
    renderLevels()
    scheduleRecompute()
    postViewState()
  })
  levelButtons.set(lvl, btn)
  row2.appendChild(btn)
}
row2.append(countEl, errEl)

const divider1 = el('div', 'divider')

const searchBtn = el('div', 'icon-btn', '🔍')
const clearBtn = el('div', 'icon-btn', '🗑')
const pauseBtn = el('div', 'icon-btn', '⏸')
const exportBtn = el('div', 'icon-btn', '⇩')
const refreshBtn = el('div', 'icon-btn', '⟳')
const sideSpacer = el('div', 'spacer')
const followTopBtn = el('div', 'icon-btn', '⇓')
const sidebar = el('div', 'sidebar')
sidebar.append(searchBtn, clearBtn, pauseBtn, exportBtn, refreshBtn, sideSpacer, followTopBtn)

const scroller = el('div', 'scroller')
const vspace = el('div', 'vspace')
const rowsEl = el('div', 'rows')
scroller.append(vspace, rowsEl)
const emptyEl = el('div', 'empty', t(lang, 'empty.waiting'))
const followBtn = el('div', 'follow-btn', t(lang, 'follow.latest'))
followBtn.style.display = 'none'

// 查找栏：浮动在日志区右上（浏览器查找样式），不参与过滤、不隐藏行
const findInput = document.createElement('input')
findInput.className = 'find-input'
findInput.placeholder = t(lang, 'find.placeholder')
const findCountEl = el('span', 'find-count')
const findPrevBtn = el('div', 'icon-btn find-btn', '↑')
const findNextBtn = el('div', 'icon-btn find-btn', '↓')
const findCloseBtn = el('div', 'icon-btn find-btn', '×')
const findBar = el('div', 'find-bar')
findBar.append(findInput, findCountEl, findPrevBtn, findNextBtn, findCloseBtn)
findBar.style.display = 'none'

const logArea = el('div', 'log-area')
logArea.append(scroller, emptyEl, followBtn, findBar)

const main = el('div', 'main')
main.append(sidebar, logArea)

const statusLeft = el('span', 'left')
const statusRight = el('span', 'right')
const statusbar = el('div', 'statusbar')
statusbar.append(statusLeft, statusRight)

const app = document.getElementById('app')
if (app) {
  app.append(tabsEl, row1, row2, divider1, main, statusbar)
}

// ---- 消息入口 ----
window.addEventListener('message', e => {
  const msg = e.data as InboundMessage
  if (msg.type === 'sync') onSync(msg)
  else if (msg.type === 'meta') onMeta(msg)
  else if (msg.type === 'delta') onDelta(msg)
})

function onSync(msg: SyncPayload): void {
  meta = msg.meta
  lang = msg.meta.language ?? lang
  currentUid = msg.active.uid
  view.query = msg.active.view.query
  view.regexMode = msg.active.view.regexMode
  view.enabledLevels = new Set(
    msg.active.view.enabledLevels
      .map(logLevelFromChar)
      .filter((l): l is LogLevel => l !== null),
  )
  view.paused = msg.active.view.paused
  view.autoScroll = msg.active.view.autoScroll
  entries = msg.active.entries.map(fromCompact)
  trimmedCount = msg.active.trimmedCount
  queryInput.value = view.query
  regexBox.checked = view.regexMode
  renderAll()
  if (view.autoScroll && entries.length > 0) scrollToBottom()
}

function onMeta(msg: MetaPayload): void {
  meta = msg
  const activeUid = msg.sessions[msg.activeIndex]?.uid
  if (activeUid && activeUid !== currentUid) {
    // 激活会话被外部切换（如另一客户端操作）→ 请求全量同步
    post({ type: 'requestSync' })
  }
  // 激活会话的进程选择变化 → 视图过滤需要重算
  const pid = sessionMeta()?.selectedProcess?.pid ?? null
  if (pid !== filterPid) scheduleRecompute()
  // 语言变化 → 全量刷新（静态节点文案、空态、计数、状态栏一起翻转）
  if (msg.language && msg.language !== lang) {
    lang = msg.language
    renderAll()
    return
  }
  renderTabs()
  renderToolbars()
  renderStatus()
}

function onDelta(msg: Extract<InboundMessage, { type: 'delta' }>): void {
  if (msg.uid !== currentUid) return
  if (msg.cleared) {
    entries = []
    trimmedCount = 0
  } else {
    const drop = msg.trimmedCount - trimmedCount
    if (drop > 0) {
      entries = entries.slice(drop)
      trimmedCount = msg.trimmedCount
    }
    if (msg.entries.length > 0) entries.push(...msg.entries.map(fromCompact))
  }
  scheduleRecompute({ follow: view.autoScroll })
}

// ---- 过滤与渲染 ----
let recomputeQueued = false
let followQueued = false

function scheduleRecompute(opts?: { follow?: boolean }): void {
  if (opts?.follow) followQueued = true
  if (recomputeQueued) return
  recomputeQueued = true
  requestAnimationFrame(() => {
    recomputeQueued = false
    const follow = followQueued
    followQueued = false
    recompute()
    if (follow) scrollToBottom()
  })
}

function recompute(): void {
  // 锚定当前顶部可见行（对齐 LazyColumn 按 key 保持可见行的行为，环形裁剪时视图不跳）
  const anchorIndex = Math.floor(scrollTop / ROW_H)
  const anchorId = filtered[anchorIndex]?.id ?? null

  const result = parseQuery(view.query, view.regexMode)
  filterError = result.kind === 'invalid' ? result.message : null
  const base = result.kind === 'valid' ? result.matcher : null

  // 进程选择 = 视图过滤：只显示选中 pid 的日志（续行跟随所属块；
  // LogLens 标记条目如"进程已重启"始终可见），与查询条件 AND 组合
  const selectedPid = sessionMeta()?.selectedProcess?.pid ?? null
  filterPid = selectedPid
  let matcher = base
  if (selectedPid !== null) {
    const pidMatcher = (e: LogEntry) =>
      e.pid === selectedPid || e.isContinuation || (e.pid === -1 && e.tag === 'LogLens')
    matcher = base ? (e => base(e) && pidMatcher(e)) : pidMatcher
  }
  filtered = applyFilter(entries, matcher, view.enabledLevels)

  if (!view.autoScroll && anchorId !== null) {
    const newIndex = filtered.findIndex(e => e.id === anchorId)
    if (newIndex >= 0) setScrollTop(newIndex * ROW_H)
  }
  refreshFindMatches()
  renderRows()
  renderCount()
}

let renderQueued = false
function renderRowsThrottled(): void {
  if (renderQueued) return
  renderQueued = true
  requestAnimationFrame(() => {
    renderQueued = false
    renderRows()
  })
}

/** 空态文案按"为什么为空"区分：未连接设备 / 已连接暂无日志 / 进程无日志 / 过滤无匹配 */
function updateEmptyState(): void {
  const session = sessionMeta()
  let text: string
  if (!session?.selectedDevice) {
    text = t(lang, 'empty.waiting')
  } else if (entries.length === 0) {
    text = t(lang, 'empty.connected')
  } else {
    const proc = session.selectedProcess
    text = proc && !entries.some(e => e.pid === proc.pid)
      ? t(lang, 'empty.processNoLog', proc.name)
      : t(lang, 'empty.noMatch')
  }
  emptyEl.textContent = text
}

function renderRows(): void {
  vspace.style.height = `${filtered.length * ROW_H}px`
  if (filtered.length === 0) {
    rowsEl.replaceChildren()
    updateEmptyState()
    emptyEl.style.display = 'flex'
    updateFollowBtn()
    return
  }
  emptyEl.style.display = 'none'
  const first = Math.max(0, Math.floor(scrollTop / ROW_H) - OVERSCAN)
  const visibleRows = viewportH > 0 ? Math.ceil(viewportH / ROW_H) : 10
  const last = Math.min(filtered.length, first + visibleRows + OVERSCAN * 2)
  rowsEl.style.top = `${first * ROW_H}px`
  const frag = document.createDocumentFragment()
  for (let i = first; i < last; i++) frag.appendChild(buildRow(filtered[i]))
  rowsEl.replaceChildren(frag)
  updateFollowBtn()
}

function buildRow(entry: LogEntry): HTMLElement {
  const row = el('div', 'log-row')
  if (isCrashStart(entry)) row.classList.add('crash')
  const isCurrent = entry.id === find.currentRowId
  const msgClass = `msg-${entry.level}`
  if (entry.isContinuation) {
    // 多行消息续行：缩进对齐到消息列（AS 同款）
    const msg = el('div', `cell c-msg ${msgClass}`)
    msg.style.paddingLeft = `${CONT_INDENT}px`
    renderCellText(msg, entry.message, isCurrent)
    row.appendChild(msg)
  } else {
    const time = el('div', 'cell c-time', entry.timeText)
    const pidtid = el('div', 'cell c-pidtid', `${entry.pid}-${entry.tid}`)
    const tag = el('div', 'cell c-tag')
    const pkg = el('div', 'cell c-pkg', sessionMeta()?.packages[entry.pid] ?? '')
    const lvl = el('div', `cell c-level lvl-${entry.level}`, entry.level)
    const msg = el('div', `cell c-msg ${msgClass}`)
    renderCellText(tag, entry.tag, isCurrent)
    renderCellText(msg, entry.message, isCurrent)
    row.append(time, pidtid, tag, pkg, el('div', 'c-gap1'), lvl, el('div', 'c-gap2'), msg)
  }
  return row
}

/** 消息中的 URL 标成蓝色下划线，点击交由宿主用系统浏览器打开 */
function renderUrlInto(target: HTMLElement, text: string): void {
  URL_PATTERN.lastIndex = 0
  let cursor = 0
  for (const match of text.matchAll(URL_PATTERN)) {
    const start = match.index ?? 0
    if (start > cursor) target.appendChild(document.createTextNode(text.slice(cursor, start)))
    const link = el('span', 'link', match[0])
    target.appendChild(link)
    cursor = start + match[0].length
  }
  if (cursor < text.length) target.appendChild(document.createTextNode(text.slice(cursor)))
}

/** 按查找词分段渲染：命中段包 search-hit（当前命中行加深），段内 URL 渲染保持不变 */
function renderCellText(target: HTMLElement, text: string, isCurrentRow: boolean): void {
  const ranges = find.text ? matchRanges(text, find.text) : []
  if (ranges.length === 0) {
    renderUrlInto(target, text)
    return
  }
  let cursor = 0
  for (const r of ranges) {
    if (r.start > cursor) renderUrlInto(target, text.slice(cursor, r.start))
    const hit = el('span', isCurrentRow ? 'search-hit current' : 'search-hit')
    renderUrlInto(hit, text.slice(r.start, r.end))
    target.appendChild(hit)
    cursor = r.end
  }
  if (cursor < text.length) renderUrlInto(target, text.slice(cursor))
}

function setScrollTop(value: number): void {
  scroller.scrollTop = value
  scrollTop = value
}

function scrollToBottom(): void {
  scroller.scrollTop = scroller.scrollHeight
  scrollTop = scroller.scrollTop
  renderRowsThrottled()
}

// ---- 滚动/跟随 ----
scroller.addEventListener('scroll', () => {
  scrollTop = scroller.scrollTop
  renderRowsThrottled()
})

scroller.addEventListener('wheel', e => {
  // 用户上滚（朝历史方向）任意幅度即暂停跟随（对齐 AS）
  if (e.deltaY < 0 && view.autoScroll) setAutoScroll(false)
}, { passive: true })

scroller.addEventListener('click', e => {
  const target = (e.target as HTMLElement).closest('.link') as HTMLElement | null
  if (target?.textContent) post({ type: 'openExternal', url: target.textContent })
})

followBtn.addEventListener('click', () => setAutoScroll(true))
followTopBtn.addEventListener('click', () => setAutoScroll(true))

function setAutoScroll(value: boolean): void {
  view.autoScroll = value
  followTopBtn.classList.toggle('active', value)
  updateFollowBtn()
  postViewState()
  if (value) scrollToBottom()
}

function updateFollowBtn(): void {
  followBtn.style.display = !view.autoScroll && filtered.length > 0 ? 'block' : 'none'
}

// ---- 工具栏 / 标签 / 状态渲染 ----
/** 静态节点文案（语言切换时刷新；动态文案由 renderToolbars/renderCount/renderStatus/renderRows 覆盖） */
function applyLocale(): void {
  queryInput.placeholder = t(lang, 'filter.placeholder')
  regexText.textContent = t(lang, 'regex.label')
  refreshProcBtn.textContent = t(lang, 'action.refreshProcesses')
  clearDevBtn.textContent = t(lang, 'action.clearDeviceBuffer')
  followBtn.textContent = t(lang, 'follow.latest')
  findInput.placeholder = t(lang, 'find.placeholder')
}

function renderAll(): void {
  applyLocale()
  renderTabs()
  renderToolbars()
  renderStatus()
  renderPauseIcon()
  followTopBtn.classList.toggle('active', view.autoScroll)
  recompute()
  updateFollowBtn()
}

function renderTabs(): void {
  const frag = document.createDocumentFragment()
  const current = meta
  if (current) {
    current.sessions.forEach((session, index) => {
      const tab = el('div', index === current.activeIndex ? 'tab active' : 'tab')
      const head = el('div', 'tab-head')
      const name = el('span', 'tab-name', session.name)
      const close = el('span', 'tab-close', '×')
      close.addEventListener('click', e => {
        e.stopPropagation()
        post({ type: 'closeSession', index })
      })
      head.append(name, close)
      tab.appendChild(head)
      tab.addEventListener('click', () => {
        // 双击重命名用时间戳判定，避免 click 延迟（同桌面版）
        const now = Date.now()
        if (lastClick.index === index && now - lastClick.time < 400) {
          startRename(tab, name, index)
        } else {
          post({ type: 'selectSession', index })
        }
        lastClick = { index, time: now }
      })
      frag.appendChild(tab)
    })
  }
  const add = el('div', 'tab-add', '+')
  add.addEventListener('click', () => post({ type: 'addSession' }))
  frag.appendChild(add)
  tabsEl.replaceChildren(frag)
}

function startRename(tab: HTMLElement, nameSpan: HTMLElement, index: number): void {
  if (tab.querySelector('.tab-rename')) return
  const input = document.createElement('input')
  input.className = 'tab-rename'
  input.value = nameSpan.textContent ?? ''
  nameSpan.replaceWith(input)
  input.focus()
  input.select()
  let done = false
  const commit = () => {
    if (done) return
    done = true
    const value = input.value.trim()
    if (value) post({ type: 'renameSession', index, name: value })
    input.replaceWith(nameSpan)
  }
  const cancel = () => {
    if (done) return
    done = true
    input.replaceWith(nameSpan)
  }
  input.addEventListener('keydown', e => {
    e.stopPropagation()
    if (e.key === 'Enter') commit()
    else if (e.key === 'Escape') cancel()
  })
  input.addEventListener('blur', commit)
}

function renderToolbars(): void {
  const session = sessionMeta()
  deviceLabel.textContent = `${t(lang, 'device.label')}  ${session?.selectedDevice ? deviceDisplayName(session.selectedDevice) : t(lang, 'device.none')}`
  processLabel.textContent = `${t(lang, 'process.label')}  ${session?.selectedProcess ? processDisplayName(session.selectedProcess) : t(lang, 'process.all')}`
  renderLevels()
  renderCount()
}

function renderLevels(): void {
  for (const lvl of ALL_LEVELS) {
    const btn = levelButtons.get(lvl)
    if (!btn) continue
    const on = view.enabledLevels.has(lvl)
    btn.classList.toggle('on', on)
    btn.style.borderColor = on ? LEVEL_COLORS[lvl] : ''
    btn.style.background = on ? LEVEL_BG[lvl] : ''
  }
}

function renderCount(): void {
  countEl.textContent = t(lang, 'count.display', filtered.length, entries.length)
  errEl.textContent = filterError ? tMsg(lang, filterError) : ''
  errEl.style.display = filterError ? '' : 'none'
}

function renderPauseIcon(): void {
  pauseBtn.textContent = view.paused ? '▶' : '⏸'
}

function renderStatus(): void {
  const session = sessionMeta()
  const parts = [`adb: ${meta?.adbExecutable ?? ''}`]
  if (meta?.adbError && !session?.statusMessage) parts.push(tMsg(lang, meta.adbError))
  if (session?.statusMessage) parts.push(tMsg(lang, session.statusMessage))
  statusLeft.textContent = parts.join('  ·  ')
  statusRight.textContent = session?.selectedDevice ? deviceDisplayName(session.selectedDevice) : ''
}

// ---- 下拉菜单 ----
let openMenuEl: HTMLElement | null = null
let openMenuAnchor: HTMLElement | null = null

function closeMenu(): void {
  openMenuEl?.remove()
  openMenuEl = null
  openMenuAnchor = null
}

document.addEventListener('click', e => {
  if (!openMenuEl) return
  const target = e.target as HTMLElement
  if (target.closest('.dd-menu')) return // 菜单内点击由菜单项自己处理
  // 点在当前锚点（下拉框）上：交给锚点自己的 click 处理（toggle 关闭），
  // 否则锚点 click 里刚创建的菜单会被这里同一场冒泡立即关掉，弹框永远出不来
  if (openMenuAnchor && target.closest('.field') === openMenuAnchor) return
  closeMenu()
})

function openMenu(
  anchor: HTMLElement,
  items: { label: string; selected: boolean; onPick: () => void }[],
  dense: boolean,
): void {
  // 同一锚点再次点击 = 关闭
  if (openMenuAnchor === anchor && openMenuEl) {
    closeMenu()
    return
  }
  closeMenu()
  const menu = el('div', dense ? 'dd-menu dense' : 'dd-menu')
  for (const item of items) {
    const node = el('div', item.selected ? 'dd-item selected' : 'dd-item', item.label)
    node.addEventListener('click', () => {
      closeMenu()
      item.onPick()
    })
    menu.appendChild(node)
  }
  document.body.appendChild(menu)
  const rect = anchor.getBoundingClientRect()
  menu.style.left = `${rect.left}px`
  const menuHeight = menu.offsetHeight
  const below = rect.bottom + 2
  menu.style.top = below + menuHeight > window.innerHeight
    ? `${Math.max(4, rect.top - menuHeight - 2)}px`
    : `${below}px`
  openMenuEl = menu
  openMenuAnchor = anchor
}

deviceDd.addEventListener('click', () => {
  post({ type: 'refreshDevices', silent: true })
  const selectedSerial = sessionMeta()?.selectedDevice?.serial
  openMenu(deviceDd, (meta?.devices ?? []).map(d => ({
    label: deviceDisplayName(d),
    selected: d.serial === selectedSerial,
    onPick: () => post({ type: 'selectDevice', device: d }),
  })), false)
})

processDd.addEventListener('click', () => {
  post({ type: 'refreshProcesses' })
  const session = sessionMeta()
  openMenu(processDd, [
    {
      label: t(lang, 'process.all'),
      selected: !session?.selectedProcess,
      onPick: () => post({ type: 'selectProcess', process: null }),
    },
    ...(session?.processes ?? []).slice(0, 1000).map(p => ({
      label: processDisplayName(p),
      selected: session?.selectedProcess?.pid === p.pid,
      onPick: () => post({ type: 'selectProcess', process: p }),
    })),
  ], true)
})

// ---- 按钮动作 ----
refreshProcBtn.addEventListener('click', () => post({ type: 'refreshProcesses' }))
clearDevBtn.addEventListener('click', () => post({ type: 'clearDeviceBuffer' }))
clearBtn.addEventListener('click', () => post({ type: 'clearLocal' }))
refreshBtn.addEventListener('click', () => post({ type: 'refreshDevices', silent: false }))

pauseBtn.addEventListener('click', () => {
  view.paused = !view.paused
  renderPauseIcon()
  post({ type: 'togglePause' })
})

exportBtn.addEventListener('click', () => {
  post({
    type: 'export',
    query: view.query,
    regexMode: view.regexMode,
    enabledLevels: [...view.enabledLevels],
  })
})

queryInput.addEventListener('input', () => {
  view.query = queryInput.value
  scheduleRecompute()
  postViewState()
})

regexBox.addEventListener('change', () => {
  view.regexMode = regexBox.checked
  scheduleRecompute()
  postViewState()
})

// ---- 查找栏：纯文本大小写不敏感，命中行跳转定位（不改变过滤结果） ----

/** 重建命中行下标：过滤/日志变化后自动调用（recompute 内，随后统一 renderRows） */
function refreshFindMatches(opts?: { jump?: boolean }): void {
  if (!find.text) {
    find.matches = []
    find.pos = -1
    find.currentRowId = -1
  } else {
    find.matches = findMatchedIndices(filtered, find.text)
    if (find.matches.length === 0) {
      find.pos = -1
      find.currentRowId = -1
    } else {
      // 数据/过滤变化后位置失配（命中行被裁剪等）→ 钳制到有效范围
      if (find.pos < 0 || find.pos >= find.matches.length) find.pos = 0
      find.currentRowId = filtered[find.matches[find.pos]].id
      if (opts?.jump) jumpToCurrent()
    }
  }
  renderFindCount()
}

/** 当前命中行滚动到视口垂直居中；跳转即暂停自动跟随（对齐上滚暂停） */
function jumpToCurrent(): void {
  const idx = find.matches[find.pos]
  if (idx === undefined) return
  if (view.autoScroll) setAutoScroll(false)
  const max = Math.max(0, filtered.length * ROW_H - viewportH)
  setScrollTop(Math.min(max, Math.max(0, idx * ROW_H - (viewportH - ROW_H) / 2)))
  renderRows()
}

function stepFind(dir: 1 | -1): void {
  if (find.matches.length === 0) return
  find.pos = (find.pos + dir + find.matches.length) % find.matches.length
  find.currentRowId = filtered[find.matches[find.pos]].id
  renderFindCount()
  jumpToCurrent()
}

function renderFindCount(): void {
  findCountEl.textContent = !find.text
    ? ''
    : find.matches.length === 0
      ? t(lang, 'find.noResults')
      : `${find.pos + 1}/${find.matches.length}`
}

function openFind(): void {
  closeMenu()
  find.open = true
  findBar.style.display = 'flex'
  findInput.value = find.text
  renderFindCount()
  findInput.focus()
  findInput.select()
}

function closeFind(): void {
  find.open = false
  find.text = ''
  find.matches = []
  find.pos = -1
  find.currentRowId = -1
  findBar.style.display = 'none'
  findCountEl.textContent = ''
  renderRows()
}

searchBtn.addEventListener('click', () => (find.open ? closeFind() : openFind()))
findPrevBtn.addEventListener('click', () => stepFind(-1))
findNextBtn.addEventListener('click', () => stepFind(1))
findCloseBtn.addEventListener('click', () => closeFind())

findInput.addEventListener('input', () => {
  find.text = findInput.value
  find.pos = 0 // 新词从第一个命中开始定位
  refreshFindMatches({ jump: true })
})

// 捕获段全局快捷键：Ctrl/Cmd+F 打开；Esc 关闭；Enter/↑/↓ 仅在查找输入框内导航。
// stopImmediatePropagation 尽量压过 VS Code 自带的 webview 查找（编辑器标签页入口），
// 若某些版本仍弹出原生查找，Esc 关闭后用侧边栏 🔍 按钮即可。
window.addEventListener('keydown', e => {
  if ((e.ctrlKey || e.metaKey) && (e.key === 'f' || e.key === 'F')) {
    e.preventDefault()
    e.stopImmediatePropagation()
    openFind()
    return
  }
  if (!find.open) return
  if (e.key === 'Escape') {
    e.preventDefault()
    e.stopImmediatePropagation()
    closeFind()
    return
  }
  if (document.activeElement === findInput) {
    if (e.key === 'Enter') {
      e.preventDefault()
      stepFind(e.shiftKey ? -1 : 1)
    } else if (e.key === 'ArrowDown') {
      e.preventDefault()
      stepFind(1)
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      stepFind(-1)
    }
  }
}, true)

// ---- 视图状态回传（宿主持久化用） ----
let viewStateTimer: ReturnType<typeof setTimeout> | null = null

function postViewState(): void {
  if (viewStateTimer) clearTimeout(viewStateTimer)
  viewStateTimer = setTimeout(() => {
    viewStateTimer = null
    post({
      type: 'viewState',
      query: view.query,
      regexMode: view.regexMode,
      enabledLevels: [...view.enabledLevels],
      autoScroll: view.autoScroll,
    })
  }, 300)
}

// ---- 尺寸自适应 ----
new ResizeObserver(() => {
  viewportH = scroller.clientHeight
  renderRowsThrottled()
}).observe(scroller)

// ---- 启动 ----
post({ type: 'requestSync' })
