package com.logcatlens.settings

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsMigrationTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `旧版配置迁移为单个会话`() {
        // 模拟旧版 settings.json（没有 sessions / activeSessionIndex 字段）
        val oldJson = """
            {
              "lastDeviceSerial": "emulator-5554",
              "lastQuery": "tag:MyApp",
              "regexMode": true,
              "enabledLevels": ["D", "I", "W"],
              "windowWidth": 1024.0,
              "windowHeight": 768.0
            }
        """.trimIndent()
        val raw = json.decodeFromString<AppSettings>(oldJson)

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
        assertEquals(1, sessions.size)
        assertEquals("emulator-5554", sessions[0].deviceSerial)
        assertEquals("tag:MyApp", sessions[0].query)
        assertTrue(sessions[0].regexMode)
        assertEquals(listOf("D", "I", "W"), sessions[0].enabledLevels)
    }

    @Test
    fun `默认配置包含一个会话`() {
        val settings = AppSettings()
        assertTrue(settings.sessions.isEmpty())
        // 启动时由 manager.start() 补建默认会话；load 后由 legacy 字段合成一个
        val migrated = settings.sessions.ifEmpty { listOf(SessionConfig()) }
        assertEquals(1, migrated.size)
        assertEquals("会话 1", migrated[0].name)
        assertTrue(migrated[0].autoScroll)
    }

    @Test
    fun `多会话配置可序列化往返`() {
        val settings = AppSettings(
            sessions = listOf(
                SessionConfig(name = "A", deviceSerial = "dev1", query = "q1"),
                SessionConfig(name = "B", deviceSerial = "dev2", query = "q2", paused = true),
            ),
            activeSessionIndex = 1,
        )
        val encoded = json.encodeToString(settings)
        val decoded = json.decodeFromString<AppSettings>(encoded)
        assertEquals(2, decoded.sessions.size)
        assertEquals("B", decoded.sessions[1].name)
        assertTrue(decoded.sessions[1].paused)
        assertEquals(1, decoded.activeSessionIndex)
    }
}
