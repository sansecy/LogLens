# LogLens — 独立 Android Logcat 桌面工具

不依赖 Android Studio 的图形化日志查看器。Kotlin + Compose Multiplatform Desktop 构建，
通过本机 `adb` 获取实时日志流，界面与过滤体验对齐 Android Studio Logcat（暗色、中文）。

## 功能

- 设备自动发现（USB / Wi-Fi）+ 手动刷新，多设备切换
- **多会话标签页**（对齐 Android Studio Logcat Session）：每个标签有独立的设备、进程、过滤条件、级别开关与日志缓冲；支持新增、切换、关闭、双击重命名，会话配置随应用重启恢复
- 实时日志流（`adb logcat -v threadtime`），虚拟滚动，级别配色（V/D/I/W/E/F）
- 过滤语法：`tag:xxx` `msg:xxx` `pid:123`、`-` 前缀排除、`"含空格文本"`、正则开关，多条件 AND
- 日志查找（`Ctrl/Cmd+F` 或侧边栏 🔍）：命中词行内高亮、上一个/下一个跳转定位到所在行、命中行计数
- 进程/包过滤下拉，**进程重启后自动跟随**（按名称重新锁定 PID）
- 暂停/恢复（后台不丢日志）、自动滚动、清屏、清除设备缓冲
- 崩溃行（FATAL EXCEPTION）高亮
- 导出过滤后的日志为 txt
- 设置持久化（会话列表及各会话配置、窗口尺寸），存于 `%APPDATA%\LogLens`（macOS 为 `~/LogLens`）

## 构建

需要 JDK 17+（Gradle 工具链会自动检测 `.jdks`，缺失时自动下载）：

```powershell
.\gradlew.bat test                            # 单元测试
.\gradlew.bat run                             # 启动 GUI（进程名 java.exe，随 Gradle 退出）
.\gradlew.bat devRun                          # 独立启动：进程名 LogLens-dev.exe，
                                              # 脱离 Gradle 生命周期，杀 Gradle 不连坐应用
.\gradlew.bat run --args="--smoke"            # 无头冒烟验证（列出设备并截取日志后退出）
.\gradlew.bat packageDistributionForCurrentOS # 打包（便携版/安装器，进程名 LogLens.exe）
```

> 进程名说明：Windows 的进程名 = exe 文件名，运行中不可改。`devRun` 通过复制工具链
> `java.exe` 为 `LogLens-dev.exe`（jpackage 同款思路，副本须与原 exe 同目录以便解析 DLL）
> 实现改名，并以独立后台进程启动（输出重定向到 `build/dev-run/loglens-dev.log`）。
> 需在 JDK 21+ 上运行 Gradle（本工作流 JAVA_HOME 指向 azul-21）。

打包产物位于 `build/compose/binaries/main/` 下（自带 JBR 运行时，最终用户无需安装 Java）。

macOS 下用 `./gradlew`（构建脚本按当前系统自动选择打包格式：macOS 为 Dmg/Pkg，Windows 为 AppImage/Exe/Msi）：

```bash
./gradlew packageDmg   # 生成 DMG（推荐分发）
./gradlew packagePkg   # 生成 PKG 安装器
```

产物在 `build/compose/binaries/main/dmg/` 和 `build/compose/binaries/main/pkg/`，
打的是当前机器架构（Apple Silicon / Intel）的包。adb 同样依赖本机 platform-tools，
mac 上通常位于 `~/Library/Android/sdk/platform-tools/adb`（或用 `ANDROID_HOME` 指定）。

## VS Code 插件（vscode-plugin/）

同一套功能的 VS Code 插件版本（版本号与桌面版一致，1.0.2）：过滤语法、多会话标签页、
进程重启跟随、暂停不丢日志等行为与桌面版对齐；日志解析/过滤/环形缓冲逻辑直接复用
同一份 TypeScript 移植（`src/core/`），过滤在 webview 本地执行，打字即时生效。

两种入口共用同一后端，可同时打开：

- **编辑器标签页面板**：命令面板执行 `LogLens: 打开日志面板`
- **底部面板视图**：底部面板（终端/问题旁）的 **LogLens** 标签

功能：设备自动发现与切换、进程过滤与重启跟随（2s 核对 pid）、`tag:/msg:/pid:/-排除/"文本"` 过滤、
正则开关、级别开关、日志查找（Ctrl/Cmd+F 命中高亮与跳转定位）、暂停/恢复（宿主仓库缓冲，恢复后按时间线并入）、自动滚动跟随
（上滚暂停、`↓ 跟随最新` 恢复）、崩溃行高亮、URL 点击打开、导出过滤后日志为 txt、
会话配置持久化（VS Code globalState，重载窗口恢复）。

开发与打包（需要 Node 18+）：

```bash
cd vscode-plugin
npm install
npm run compile        # esbuild 打包扩展宿主 + webview（产物在 dist/）
npm test               # vitest：解析/过滤/仓库单元测试（与桌面版用例对齐）
npm run smoke          # 无头冒烟：列设备并截取 25 条日志（需连接设备）
```

调试：用 VS Code 打开仓库根目录，按 `F5`（launch 配置在 `vscode-plugin/.vscode/`），
弹出的扩展开发宿主中执行上述命令。`npm run watch` 增量构建后用
`Developer: Reload Window` 刷新。

本机一键安装（编译 + 打包 + 卸载旧版 + 安装 + 校验，自动定位 VS Code CLI）：

```bash
bash vscode-plugin/install.sh
```

打包 vsix（不发布 marketplace 时手动安装）：

```bash
cd vscode-plugin
npx @vscode/vsce package --no-dependencies   # 生成 loglens-1.0.0.vsix
code --install-extension loglens-1.0.0.vsix
```

### 发布到 VS Code Marketplace

前置：在 [marketplace.visualstudio.com/manage](https://marketplace.visualstudio.com/manage)
用 Microsoft 账号创建发布者（本项目 Publisher ID 为 `sansecy`，须与 package.json 的
`publisher` 字段一致，创建后不可改）。
注意 Azure DevOps 全局 PAT 发布通道已于 2026-12-01 退役，不要按旧教程走 PAT 流程：

- **手动发布（最简单）**：`npx @vscode/vsce package --no-dependencies` 生成 vsix，
  在发布者管理页 *New Extension → Visual Studio Code* 上传，填写展示信息后发布
- **自动发布（GitHub Actions 可信发布）**：仓库需镜像到 GitHub；在发布者管理页
  *Trusted Publishing* 创建策略（owner/repo/workflow 文件名），工作流加
  `permissions: { id-token: write }`，执行 `npx @vscode/vsce publish --oidc patch`
- 发布到 Open VSX（VSCodium 等可用）：在 open-vsx.org 创建命名空间与 access token，
  `npx ovsx publish -p <token>`

adb 路径默认按 `ANDROID_HOME` → macOS 默认 SDK 位置 → `PATH` 自动查找，
可在设置中用 `loglens.adbPath` 覆盖（修改后重启窗口生效）。

## 依赖说明

- ADB 交互默认走 Google `com.android.tools.adblib:adblib`（协议层，非逐条 adb 子进程）；
  adblib 自身仍需本机 platform-tools 的 `adb` 启动 adb server（通过 `ANDROID_HOME` 或 PATH 查找）
- 若 adblib 初始化失败（缺 adb / server 启动失败），自动回退到 `AdbProcessTransport` 子进程实现；
  两种实现统一在 `AdbTransport` 接口后
- 许可：Apache-2.0 / MIT 风格自由使用；参考了 AOSP Logcat 的查询语法思路
