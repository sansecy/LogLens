package com.logcatlens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.logcatlens.adb.AdbTransport
import com.logcatlens.i18n.Msg
import com.logcatlens.i18n.Strings
import com.logcatlens.i18n.msg
import com.logcatlens.log.LogRepository
import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.model.ProcessInfo
import com.logcatlens.settings.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.PrintWriter
import javax.swing.JFileChooser

/**
 * 单个 Logcat 会话的状态与业务逻辑（设备/进程/过滤/导出/进程跟随）。
 * 同一窗口可存在多个实例；设备列表由 [SessionManager] 统一轮询并广播。
 */
class AppViewModel(
    private val scope: CoroutineScope,
    val transport: AdbTransport,
    val repository: LogRepository,
    name: String = Strings.t("session.defaultName", 1),
    deviceSerial: String? = null,
    query: String = "",
    regexMode: Boolean = false,
    enabledLevels: Set<LogLevel> = LogLevel.entries.toSet(),
    paused: Boolean = false,
    autoScroll: Boolean = true,
) {
    var name by mutableStateOf(name)

    /** 用户选择的设备 serial；为空时自动附着第一台可用设备 */
    var desiredSerial by mutableStateOf(deviceSerial)
        private set

    // ---- 设备 ----
    var selectedDevice by mutableStateOf<DeviceInfo?>(null)
        private set

    // ---- 进程 ----
    var processes by mutableStateOf<List<ProcessInfo>>(emptyList())
        private set
    var selectedProcess by mutableStateOf<ProcessInfo?>(null)
        private set

    /**
     * pid → 包名 缓存（含历史）：进程退出后日志仍能显示包名（AS 同款行为）。
     * 仅增不减，避免 pid 失效后历史条目丢包名。
     */
    private val packageCache = mutableMapOf<Int, String>()
    var packageMap by mutableStateOf<Map<Int, String>>(emptyMap())
        private set

    // ---- 过滤 ----
    var query by mutableStateOf(query)
    var regexMode by mutableStateOf(regexMode)
    var enabledLevels by mutableStateOf(enabledLevels)

    // ---- 视图状态 ----
    var paused by mutableStateOf(paused)
    var autoScroll by mutableStateOf(autoScroll)
    var statusMessage by mutableStateOf<Msg?>(null)

    // ---- 查找栏（Ctrl+F 独立查找：不隐藏行，高亮+跳转定位；瞬态不进 SessionConfig） ----
    var findOpen by mutableStateOf(false)
    var findQuery by mutableStateOf("")
    /** 当前命中在匹配行列表中的序号 */
    var findPos by mutableStateOf(0)

    fun openFind() {
        findOpen = true
    }

    fun closeFind() {
        findOpen = false
        findQuery = ""
        findPos = 0
    }

    fun toggleFind() {
        if (findOpen) closeFind() else openFind()
    }

    private var logJob: Job? = null
    private var followJob: Job? = null

    fun start() {
        repository.start()
        repository.paused = paused
    }

    fun dispose() {
        followJob?.cancel()
        logJob?.cancel()
        repository.stop()
    }

    /** 导出当前会话配置，用于持久化 */
    fun currentConfig(): SessionConfig = SessionConfig(
        name = name,
        deviceSerial = desiredSerial,
        query = query,
        regexMode = regexMode,
        enabledLevels = enabledLevels.map { it.shortName },
        paused = paused,
        autoScroll = autoScroll,
    )

    // ---- 设备管理 ----

    /** 由 SessionManager 在设备列表变化（含首次加载）时调用 */
    fun onDevicesChanged(list: List<DeviceInfo>) {
        val serial = desiredSerial
        val matched = serial?.let { s -> list.firstOrNull { it.serial == s } }
        when {
            matched != null -> {
                val previous = selectedDevice
                if (previous?.serial != matched.serial || previous?.state != matched.state) {
                    // 设备首次附着，或从 offline 恢复为 device：重启日志流
                    selectedDevice = matched
                    startLogStream()
                    if (previous?.serial != matched.serial) refreshProcesses()
                } else {
                    selectedDevice = matched
                }
            }
            serial != null -> {
                // 用户选的设备消失：只断开，不擅自切到别的设备
                detachDevice()
            }
            list.isNotEmpty() -> {
                // 新会话/首次启动：自动附着第一台可用设备，并锁定以免后续列表顺序变化导致错切
                val target = list.firstOrNull { it.state == "device" } ?: list.first()
                desiredSerial = target.serial
                attachDevice(target)
            }
            else -> detachDevice()
        }
    }

    fun selectDevice(device: DeviceInfo) {
        desiredSerial = device.serial
        attachDevice(device)
    }

    private fun attachDevice(device: DeviceInfo) {
        if (selectedDevice?.serial == device.serial && logJob != null) return
        selectedDevice = device
        selectedProcess = null
        repository.clear()
        startLogStream()
        refreshProcesses()
        statusMessage = msg("msg.connected", device.displayName)
    }

    private fun detachDevice() {
        selectedDevice = null
        selectedProcess = null
        processes = emptyList()
        logJob?.cancel()
        followJob?.cancel()
        repository.clear()
        statusMessage = if (desiredSerial == null) msg("msg.noDevice") else msg("msg.deviceDisconnected")
    }

    // ---- 进程管理 ----

    fun refreshProcesses(silent: Boolean = false) {
        val device = selectedDevice ?: return
        scope.launch {
            try {
                val list = transport.listProcesses(device.serial)
                processes = list
                // 累积 pid→包名 缓存（含已退出进程，供历史日志显示包名）
                synchronized(packageCache) {
                    list.forEach { packageCache.putIfAbsent(it.pid, it.name) }
                    packageMap = packageCache.toMap()
                }
                // 保持已选进程（若仍存在）
                val selected = selectedProcess
                if (selected != null) {
                    selectedProcess = list.firstOrNull { it.pid == selected.pid } ?: selected
                }
            } catch (e: Exception) {
                if (!silent) statusMessage = msg("msg.processListFailed", e.message ?: "")
            }
        }
    }

    fun selectProcess(process: ProcessInfo?) {
        selectedProcess = process
        // 进程选择是视图过滤（AppRoot 按 selectedProcess.pid 过滤显示），
        // 不再重启用 --pid 的日志流：API 21 等旧设备 logcat 不支持 --pid，
        // 重启会让流直接退出，且源端过滤对已收集的日志本就不可见
        if (process != null) startFollowProcess(process) else followJob?.cancel()
    }

    /**
     * 进程跟随：定期核对 pid，进程重启（pid 变化）后自动重新锁定并重启日志流。
     */
    private fun startFollowProcess(process: ProcessInfo) {
        followJob?.cancel()
        followJob = scope.launch {
            val deviceSerial = selectedDevice?.serial ?: return@launch
            val targetPid = process.pid
            while (isActive) {
                delay(2_000)
                if (selectedProcess?.name != process.name) break
                val device = selectedDevice ?: break
                try {
                    val newPid = transport.pidOf(device.serial, process.name)
                    if (newPid != null && newPid != targetPid) {
                        // marker 是落库数据，按产生时的语言翻译，不随切换追溯
                        repository.add(marker(Strings.t("msg.processRestarted", process.name, newPid)))
                        selectedProcess = ProcessInfo(newPid, process.name)
                        processes = processes.map { if (it.name == process.name) ProcessInfo(newPid, it.name) else it }
                        // 视图过滤随 selectedProcess.pid 自动跟随新进程，无需重启日志流
                        startFollowProcess(ProcessInfo(newPid, process.name))
                        break
                    }
                } catch (_: Exception) {
                    // 设备短暂不可用时忽略，下轮重试
                }
            }
        }
    }

    // ---- 日志流 ----

    private fun startLogStream() {
        logJob?.cancel()
        val device = selectedDevice ?: return
        // 日志流始终全量（不按 pid 源端过滤），进程过滤由 AppRoot 的视图过滤承担
        logJob = scope.launch {
            try {
                transport.streamLogcat(device.serial).collect {
                    repository.add(it)
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    statusMessage = msg("msg.streamBroken", e.message ?: "")
                }
            }
        }
    }

    private fun marker(text: String) = LogEntry(
        timeText = "",
        timeMillis = null,
        pid = -1,
        tid = -1,
        level = LogLevel.INFO,
        tag = "LogLens",
        message = "―― $text ――",
    )

    // ---- 过滤 / 视图 ----

    fun toggleLevel(level: LogLevel) {
        enabledLevels = if (level in enabledLevels) enabledLevels - level else enabledLevels + level
    }

    fun setEnabledLevels(shortNames: List<String>) {
        val parsed = shortNames.mapNotNull { n -> LogLevel.entries.firstOrNull { it.shortName == n } }.toSet()
        if (parsed.isNotEmpty()) enabledLevels = parsed
    }

    fun togglePause() {
        paused = !paused
        repository.paused = paused
    }

    fun clearLocalLogs() {
        repository.clear()
        statusMessage = msg("msg.clearedLocal")
    }

    fun clearDeviceBuffer() {
        val device = selectedDevice ?: return
        scope.launch {
            try {
                transport.clearLogcat(device.serial)
                repository.clear()
                statusMessage = msg("msg.deviceBufferCleared")
            } catch (e: Exception) {
                statusMessage = msg("msg.deviceBufferClearFailed", e.message ?: "")
            }
        }
    }

    // ---- 导出 ----

    /** 导出给定条目为 txt，返回保存路径（取消返回 null） */
    fun exportLogs(entries: List<LogEntry>): String? {
        if (entries.isEmpty()) {
            statusMessage = msg("msg.exportNone")
            return null
        }
        val chooser = JFileChooser().apply {
            dialogTitle = Strings.t("msg.exportTitle")
            selectedFile = java.io.File("loglens-${System.currentTimeMillis()}.txt")
        }
        val chosen = arrayOfNulls<java.io.File>(1)
        // Compose Desktop 的 UI 线程即 AWT EDT，模态对话框可直接弹出
        val approved = chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION
        chosen[0] = chooser.selectedFile
        val file = chosen[0] ?: return null
        try {
            PrintWriter(file.writer(charset = Charsets.UTF_8)).use { writer ->
                entries.forEach { e ->
                    if (e.isContinuation) {
                        writer.println(e.message)
                    } else {
                        writer.println("${e.timeText} ${e.level.shortName} ${e.tag}: ${e.message}")
                    }
                }
            }
            statusMessage = msg("msg.exportDone", entries.size, file.absolutePath)
            return file.absolutePath
        } catch (e: Exception) {
            statusMessage = msg("msg.exportFailed", e.message ?: "")
            return null
        }
    }
}
