# LogLens for Android

不依赖 Android Studio 的 Android Logcat 图形化查看器，直接跑在 VS Code 里。
界面与过滤体验对齐 Android Studio Logcat（Darcula 暗色、中文），
与 [LogLens 桌面版](https://github.com/sansecy/LogLens) 功能对齐、共享同一套解析与过滤内核。

![平台](https://img.shields.io/badge/platform-Windows%20%7C%20macOS%20%7C%20Linux-blue)

## 功能

- **设备自动发现**（USB / Wi-Fi）+ 手动刷新，多设备切换，5 秒轮询
- **多会话标签页**：每个标签独立设备、进程、过滤条件与日志缓冲；新增 / 切换 / 关闭 / 双击重命名，配置随窗口重载恢复
- **实时日志流**（`adb logcat -v threadtime`），固定行高虚拟滚动，级别配色（V/D/I/W/E/F）
- **进程过滤 + 重启跟随**：锁定进程后自动按名称重新锁定新 PID，崩溃重启不丢流
- **Android Studio 风格过滤语法**（多条件 AND）：

  | 语法 | 说明 |
  |---|---|
  | `tag:xxx` `msg:xxx` `pid:123` | 键值过滤 |
  | `-tag:xxx` | `-` 前缀排除 |
  | `"fatal exception"` | 引号包裹含空格短语 |
  | 正则开关 | 所有条件按正则解释 |

- **日志查找**（`Ctrl/Cmd+F` 或侧边栏 🔍）：独立查找栏不隐藏行，命中词行内高亮（当前命中行蓝底加深）、
  上一个/下一个跳转并定位到所在行、命中行计数；跳转自动暂停跟随，`Esc` 关闭
- 暂停/恢复（后台不丢日志）、自动滚动跟随（上滚暂停、`↓ 跟随最新` 恢复）
- 清空本地日志 / 清除设备缓冲、崩溃行（FATAL EXCEPTION）高亮、URL 点击打开
- 导出过滤后的日志为 txt
- **双入口**：命令面板 `LogLens: 打开日志面板`（编辑器标签页）或底部面板的 LogLens 视图，两者共用同一后端

## 前置条件

本机安装 [Android platform-tools](https://developer.android.com/tools/releases/platform-tools)（含 `adb`），
插件按 `ANDROID_HOME` → macOS 默认 SDK 位置 → `PATH` 顺序自动查找；
找不到时在设置中指定 `loglens.adbPath`（修改后重启窗口生效）。

无需安装 Java——插件是纯 Node 实现，adb 走子进程。

## 使用

1. 连接 Android 设备并开启 USB 调试
2. 命令面板（`Ctrl/Cmd+Shift+P`）执行 **LogLens: 打开日志面板**，或点击底部面板的 **LogLens** 标签
3. 自动附着第一台在线设备并开始显示日志

## 设置

| 项 | 说明 |
|---|---|
| `loglens.adbPath` | adb 可执行文件路径，留空自动查找 |

## 链接

- 源码与问题反馈：[GitHub - sansecy/LogLens](https://github.com/sansecy/LogLens)
- 桌面独立版（不依赖 VS Code）：[Releases](https://github.com/sansecy/LogLens/releases)
