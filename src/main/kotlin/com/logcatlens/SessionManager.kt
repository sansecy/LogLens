package com.logcatlens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.logcatlens.adb.AdbTransport
import com.logcatlens.i18n.Msg
import com.logcatlens.i18n.Strings
import com.logcatlens.i18n.msg
import com.logcatlens.log.LogRepository
import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogLevel
import com.logcatlens.settings.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 应用级会话管理：持有共享 [AdbTransport]，管理多个相互独立的 [AppViewModel] 会话，
 * 统一轮询设备列表并广播给各会话。仅本类负责关闭 transport。
 */
class SessionManager(
    private val scope: CoroutineScope,
    private val transport: AdbTransport,
) {
    val sessions = mutableStateListOf<AppViewModel>()

    var activeIndex by mutableStateOf(0)
        private set

    /** 当前激活会话；索引越界时回退到首个会话，保证 UI 永远拿得到非空会话 */
    val activeSession: AppViewModel
        get() = sessions.getOrNull(activeIndex) ?: sessions.first()

    var devices by mutableStateOf<List<DeviceInfo>>(emptyList())
        private set

    var adbError by mutableStateOf<Msg?>(null)
        private set

    private var devicePollJob: Job? = null
    private var nameCounter = 0

    fun start(configs: List<SessionConfig> = emptyList(), savedActiveIndex: Int = 0) {
        if (configs.isEmpty()) {
            addSession()
        } else {
            configs.forEach { config ->
                val session = newSession(config)
                sessions += session
                // 恢复的会话同样需要启动日志仓库的 flusher，否则日志只进 channel 不提交，
                // 界面始终显示为空（与 addSession 新建的会话行为不一致）
                session.start()
            }
            activeIndex = savedActiveIndex.coerceIn(sessions.indices)
        }
        refreshDevices(silent = true)
        devicePollJob = scope.launch {
            while (isActive) {
                delay(5_000)
                refreshDevices(silent = true)
            }
        }
    }

    fun addSession() {
        val session = newSession(null)
        sessions.add(session)
        session.start()
        // 立即应用已缓存的设备列表，不必等下一个轮询周期
        session.onDevicesChanged(devices)
        activeIndex = sessions.lastIndex
    }

    fun closeSession(at: Int) {
        if (at !in sessions.indices) return
        val removed = sessions.removeAt(at)
        removed.dispose()

        if (sessions.isEmpty()) {
            addSession() // 永不归零：重建一个全新的默认会话
            return
        }
        activeIndex = when {
            at < activeIndex -> activeIndex - 1
            at == activeIndex -> activeIndex.coerceAtMost(sessions.lastIndex)
            else -> activeIndex
        }.coerceIn(sessions.indices)
    }

    fun selectSession(at: Int) {
        if (at in sessions.indices) activeIndex = at
    }

    fun renameSession(at: Int, name: String) {
        if (at in sessions.indices && name.isNotBlank()) {
            sessions[at].name = name.trim()
        }
    }

    /** 由 UI（设备下拉展开/刷新按钮）触发 */
    fun refreshDevices(silent: Boolean = true) {
        scope.launch {
            try {
                val list = transport.listDevices()
                devices = list
                adbError = null
                sessions.forEach { it.onDevicesChanged(list) }
                if (!silent) {
                    sessions[activeIndex].statusMessage = msg("msg.devicesRefreshed", list.size)
                }
            } catch (e: Exception) {
                // 瞬时失败保留上次列表，避免把全部会话误判为设备断开
                adbError = msg("msg.adbUnavailable", e.message ?: "")
                if (!silent) sessions[activeIndex].statusMessage = adbError
            }
        }
    }

    fun snapshot(): List<SessionConfig> = sessions.map { it.currentConfig() }

    fun dispose() {
        devicePollJob?.cancel()
        sessions.forEach { it.dispose() }
        (transport as? AutoCloseable)?.let { closeable ->
            try {
                closeable.close()
            } catch (e: Exception) {
                System.err.println("[LogLens] 关闭 ADB 会话失败: ${e.message}")
            }
        }
    }

    private fun newSession(config: SessionConfig?): AppViewModel {
        nameCounter++
        val name = config?.name?.takeIf { it.isNotBlank() } ?: Strings.t("session.defaultName", nameCounter)
        val levels = config?.enabledLevels
            ?.mapNotNull { n -> LogLevel.entries.firstOrNull { it.shortName == n } }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: LogLevel.entries.toSet()

        return AppViewModel(
            scope = scope,
            transport = transport,
            repository = LogRepository(scope),
            name = name,
            deviceSerial = config?.deviceSerial,
            query = config?.query ?: "",
            regexMode = config?.regexMode ?: false,
            enabledLevels = levels,
            paused = config?.paused ?: false,
            autoScroll = config?.autoScroll ?: true,
        )
    }
}
