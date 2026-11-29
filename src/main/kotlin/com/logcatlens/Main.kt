package com.logcatlens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.logcatlens.adb.AdbProcessTransport
import com.logcatlens.adb.AdbTransport
import com.logcatlens.adb.AdblibTransport
import com.logcatlens.i18n.Strings
import com.logcatlens.settings.AppSettings
import com.logcatlens.settings.SettingsStore
import com.logcatlens.ui.AppRoot
import com.logcatlens.ui.LogColors
import com.logcatlens.ui.LogLensTheme
import com.logcatlens.ui.SessionTabs
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Frame

fun main(args: Array<String>) {
    if (args.contains("--smoke")) {
        kotlin.system.exitProcess(runSmoke())
    }
    val settings = SettingsStore.load()
    // 语言偏好要在任何会话/文案产生前生效（迁移合成的会话名按当前语言取名）
    Strings.pref = settings.language
    application {
        val scope = rememberCoroutineScope()
        val manager = remember {
            SessionManager(scope, createTransport()).also {
                it.start(settings.sessions, settings.activeSessionIndex)
            }
        }

        val windowState = rememberWindowState(width = settings.windowWidth.dp, height = settings.windowHeight.dp)
        val isMacOs = System.getProperty("os.name").lowercase().contains("mac")
        val closeWindow = {
            val snapshot = manager.snapshot()
            val active = snapshot.getOrNull(manager.activeIndex) ?: snapshot.first()
            SettingsStore.save(
                AppSettings(
                    // 旧字段镜像激活会话，保持向下兼容
                    lastDeviceSerial = active.deviceSerial,
                    lastQuery = active.query,
                    regexMode = active.regexMode,
                    enabledLevels = active.enabledLevels,
                    windowWidth = windowState.size.width.value.toDouble(),
                    windowHeight = windowState.size.height.value.toDouble(),
                    sessions = snapshot,
                    activeSessionIndex = manager.activeIndex,
                    language = Strings.pref,
                )
            )
            manager.dispose()
            exitApplication()
        }
        Window(
            onCloseRequest = closeWindow,
            title = "LogLens",
            state = windowState,
            undecorated = isMacOs,
            resizable = true,
            // 窗口级快捷键（预览段先于界面内控件）：Ctrl/Cmd+F 打开查找栏，Esc 关闭。
            // 查找输入框内的 Enter/↑/↓ 由查找栏自己的 onPreviewKeyEvent 处理
            onPreviewKeyEvent = { event ->
                val vm = manager.activeSession
                when {
                    event.type == KeyEventType.KeyDown &&
                        event.key == Key.F &&
                        (event.isCtrlPressed || event.isMetaPressed) -> {
                        vm.openFind()
                        true
                    }
                    event.type == KeyEventType.KeyDown &&
                        event.key == Key.Escape &&
                        vm.findOpen -> {
                        vm.closeFind()
                        true
                    }
                    else -> false
                }
            },
        ) {
            Column(Modifier.fillMaxSize().background(LogColors.WindowBackground)) {
                if (isMacOs) {
                    MacTitleBar(onClose = closeWindow)
                }
                LogLensTheme {
                    SessionTabs(manager)
                    Box(Modifier.weight(1f)) {
                        // key(vm) 保证切换标签时 AppRoot 内所有 remember（过滤派生状态、
                        // LazyListState 滚动位置等）按会话重建，避免跨会话串数据
                        key(manager.activeSession) { AppRoot(manager) }
                    }
                }
            }
        }
    }
}

/** 默认使用 adblib；本机缺少 adb 或 adb server 启动失败时回退到子进程实现 */
private fun createTransport(): AdbTransport = try {
    AdblibTransport()
} catch (e: Exception) {
    System.err.println("[LogLens] adblib 初始化失败，回退 adb 子进程: ${e.message}")
    AdbProcessTransport()
}

/** macOS 自绘标题栏：暗色主题 + 交通灯按钮，避免原生浅色标题栏与界面割裂 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun FrameWindowScope.MacTitleBar(onClose: () -> Unit) {
    // 最大化 / 还原，供绿色交通灯与标题栏双击共用
    val toggleMaximize = {
        window.extendedState = if (window.extendedState and Frame.MAXIMIZED_BOTH != 0) {
            Frame.NORMAL
        } else {
            Frame.MAXIMIZED_BOTH
        }
    }
    // 双击标题栏判定（时间戳方式，不干扰 WindowDraggableArea 的拖拽）
    var lastTitleClick by remember { mutableStateOf(0L) }

    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp).background(LogColors.Panel),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TrafficLight(Color(0xFFFF5F57)) { onClose() }
            TrafficLight(Color(0xFFFEBC2E)) { window.state = Frame.ICONIFIED }
            TrafficLight(Color(0xFF28C840)) { toggleMaximize() }
        }
        WindowDraggableArea(Modifier.height(32.dp).weight(1f)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = null,
                        indication = null, // 悬浮/点击不产生 ripple 变色
                    ) {
                        val now = System.currentTimeMillis()
                        if (now - lastTitleClick < 400L) toggleMaximize()
                        lastTitleClick = now
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("LogLens", color = LogColors.ForegroundDim, fontSize = 12.sp)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(LogColors.Divider))
}

@Composable
private fun TrafficLight(color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(
                interactionSource = null,
                indication = null, // 交通灯悬浮不变色
                onClick = onClick,
            ),
    )
}

/** 无头冒烟验证：列出设备并截取若干条日志后退出（自动化验证用）。返回退出码 0=通过 */
private fun runSmoke(): Int = runBlocking {
    val transport = createTransport()
    println("[smoke] adb = ${transport.adbExecutable}")
    val devices = transport.listDevices()
    println("[smoke] 发现设备 ${devices.size} 台")
    devices.forEach { println("[smoke] - ${it.displayName} state=${it.state}") }
    if (devices.isEmpty()) {
        println("[smoke] FAIL: 无已连接设备")
        return@runBlocking 2
    }
    val serial = devices.first().serial
    val processes = transport.listProcesses(serial)
    println("[smoke] 进程 ${processes.size} 个")
    val entries = withTimeoutOrNull(15_000) {
        transport.streamLogcat(serial).take(25).toList()
    } ?: emptyList()
    println("[smoke] 收到日志 ${entries.size} 条")
    entries.take(10).forEach { println("[smoke] | ${it.level.shortName} ${it.tag}: ${it.message.take(90)}") }
    if (entries.isEmpty()) {
        println("[smoke] FAIL: 未收到日志")
        return@runBlocking 3
    }
    println("[smoke] PASS")
    0
}
