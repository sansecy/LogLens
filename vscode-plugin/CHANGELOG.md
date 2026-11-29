# LogLens 更新日志 / Changelog

## 1.0.4（2026-11-30）

**中文**

- **adb 协议直连**（自实现 Node 版 adblib 等价层）：插件默认直连本机 adb server（端口 5037 文本协议），
  不再为每条命令启动 adb 子进程；设备列表、进程列表、清缓冲与 logcat 实时流全部走协议通道
- **自动回退**：启动时探测协议通道，adb 缺失或 server 拉起失败自动回退到子进程实现（与桌面版
  adblib → 子进程回退链对齐）；连接被拒时也会自动拉起 server 后重试
- 状态栏传输标识区分链路：直连显示 `adblib · adb路径`，子进程显示 adb 路径

**English**

- **Direct adb protocol connection** (self-implemented Node equivalent of adblib): the extension now talks
  to the local adb server over its wire protocol (port 5037) instead of spawning an `adb` subprocess per
  command; device list, process list, buffer clearing and the live logcat stream all use the protocol channel
- **Automatic fallback**: the protocol channel is probed at startup; on a missing adb binary or a failed
  server start-up the extension falls back to the subprocess implementation (mirroring the desktop's
  adblib → subprocess fallback chain); a refused connection also auto-starts the server and retries
- The status bar now distinguishes the active transport: `adblib · adb-path` for direct protocol,
  the adb path alone for subprocess

## 1.0.3（2026-11-30）

**中文**

- **界面国际化**（桌面版与插件同步）：新增英文界面，支持语言切换并即时生效。
  桌面版在工具栏右侧"语言"下拉切换（跟随系统 / 中文 / English），插件在设置 `loglens.language` 中选择
  （`auto` 跟随 VS Code 显示语言 / `zh` / `en`）；选择持久化，重启保持
- 状态栏消息按当前语言渲染：切换语言后历史消息即时翻转（消息以 key+参数 结构化传递）
- 插件命令标题与设置说明随 VS Code 显示语言本地化（package.nls）
- README 与更新日志双语化

**English**

- **UI internationalization** (desktop app & extension alike): English UI added, with instant language switching.
  Desktop: "Language" dropdown at the right end of the toolbar (System default / 中文 / English);
  Extension: the `loglens.language` setting (`auto` follows the VS Code display language / `zh` / `en`);
  the choice is persisted across restarts
- Status-bar messages render in the current language: after switching, existing messages re-render immediately
  (messages travel as key + args)
- Extension command titles and setting descriptions are localized with the VS Code display language (package.nls)
- README and changelog are now bilingual

## 1.0.2（2026-11-29）

**中文**

- **日志查找**（桌面版与插件同步支持）：`Ctrl/Cmd+F` 或侧边栏 🔍 打开独立查找栏，不隐藏任何行；
  命中词行内高亮（当前命中行蓝底加深），`Enter`/`Shift+Enter` 或 ↑↓ 按钮上一个/下一个跳转并滚动定位到所在行；
  显示命中行计数（`当前位置/总数`），跳转自动暂停自动滚动跟随，`Esc` 关闭。
  搜索范围 = tag 与 message，纯文本大小写不敏感

**English**

- **Log search** (desktop app & extension alike): `Ctrl/Cmd+F` or the 🔍 sidebar button opens a standalone
  find bar that hides nothing; matches are highlighted in-line (current match row in blue),
  `Enter`/`Shift+Enter` or the ↑↓ buttons jump to the previous/next match and scroll the matched row into view;
  a match counter shows `position/total`; jumping pauses auto-scroll following, `Esc` closes.
  Search scope = tag and message, plain text, case-insensitive

## 1.0.0（2026-11-28）

**中文**

首个版本，与 Compose 桌面版功能对齐：

- 设备自动发现（USB / Wi-Fi）与多设备切换，5 秒轮询
- 多会话标签页：新增 / 切换 / 关闭 / 双击重命名，配置随窗口重载恢复
- 实时日志流（`adb logcat -v threadtime`），固定行高虚拟滚动
- AS 风格过滤语法：`tag:` `msg:` `pid:`、`-` 排除、引号短语、正则开关，多条件 AND
- 进程过滤与重启跟随（按名称重新锁定 PID），pid→包名历史缓存
- 暂停/恢复（宿主仓库缓冲不丢日志）、自动滚动跟随（上滚暂停、↓ 恢复）
- 清空本地日志 / 清除设备缓冲、崩溃行高亮、URL 点击打开、导出过滤后日志为 txt
- 双入口：编辑器标签页面板 + 底部面板视图，共用同一后端

**English**

First release, feature-aligned with the Compose desktop app:

- Device auto-discovery (USB / Wi-Fi) and multi-device switching, 5s polling
- Multi-session tabs: add / switch / close / double-click to rename, restored on window reload
- Live log stream (`adb logcat -v threadtime`) with fixed-row virtual scrolling
- AS-style filter syntax: `tag:` `msg:` `pid:`, `-` exclusion, quoted phrases, regex toggle, conditions AND-ed
- Process filter with restart following (re-locks PID by name), pid→package history cache
- Pause/resume (host buffer keeps logs), auto-scroll following (scrolling up pauses, ↓ resumes)
- Clear local logs / clear device buffer, crash row highlight, clickable URLs, export filtered logs as txt
- Two entry points: editor-tab panel + bottom-panel view, sharing one backend
