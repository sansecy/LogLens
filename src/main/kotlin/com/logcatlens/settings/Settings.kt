package com.logcatlens.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** 单个 Logcat 会话的持久化配置 */
@Serializable
data class SessionConfig(
    val name: String = "会话 1",
    val deviceSerial: String? = null,
    val query: String = "",
    val regexMode: Boolean = false,
    val enabledLevels: List<String> = listOf("V", "D", "I", "W", "E", "F"),
    val paused: Boolean = false,
    val autoScroll: Boolean = true,
)

/** 应用设置，退出时保存、启动时恢复 */
@Serializable
data class AppSettings(
    // 旧版单会话字段：保留以兼容旧配置与降级读取，新版本写入时由激活会话镜像
    val lastDeviceSerial: String? = null,
    val lastQuery: String = "",
    val regexMode: Boolean = false,
    val enabledLevels: List<String> = listOf("V", "D", "I", "W", "E", "F"),
    val windowWidth: Double = 1280.0,
    val windowHeight: Double = 800.0,
    // 新版多会话字段
    val sessions: List<SessionConfig> = emptyList(),
    val activeSessionIndex: Int = 0,
    // 界面语言偏好：auto | zh | en（旧配置无此字段时取默认 auto，随系统语言）
    val language: String = "auto",
)

object SettingsStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val settingsFile: File
        get() {
            val base = System.getenv("APPDATA") ?: System.getProperty("user.home")
            return File(File(base, "LogLens"), "settings.json")
        }

    fun load(): AppSettings = try {
        val file = settingsFile
        if (!file.isFile) return AppSettings()

        val raw = json.decodeFromString<AppSettings>(file.readText())
        // 兼容没有 sessions 字段的旧版本配置：合成一个会话
        val sessions = raw.sessions.ifEmpty {
            listOf(
                SessionConfig(
                    name = "会话 1",
                    deviceSerial = raw.lastDeviceSerial,
                    query = raw.lastQuery,
                    regexMode = raw.regexMode,
                    enabledLevels = raw.enabledLevels,
                )
            )
        }
        val activeIndex = raw.activeSessionIndex.coerceIn(sessions.indices)
        raw.copy(sessions = sessions, activeSessionIndex = activeIndex)
    } catch (_: Exception) {
        AppSettings()
    }

    fun save(settings: AppSettings) {
        try {
            val file = settingsFile
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(AppSettings.serializer(), settings))
        } catch (_: Exception) {
            // 设置保存失败不应影响主流程
        }
    }
}
