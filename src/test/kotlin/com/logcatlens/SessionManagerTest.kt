package com.logcatlens

import com.logcatlens.adb.AdbTransport
import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.model.ProcessInfo
import com.logcatlens.settings.SessionConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SessionManagerTest {

    private class FakeTransport(
        var devices: List<DeviceInfo> = emptyList(),
        val onClose: () -> Unit = {},
    ) : AdbTransport, AutoCloseable {
        override val adbExecutable: String = "fake-adb"
        override suspend fun listDevices(): List<DeviceInfo> = devices
        override suspend fun listProcesses(serial: String): List<ProcessInfo> = emptyList()
        override suspend fun pidOf(serial: String, processName: String): Int? = null
        override suspend fun clearLogcat(serial: String) {}
        override fun streamLogcat(serial: String, pid: Int?): Flow<LogEntry> = emptyFlow()
        override fun close() = onClose()
    }

    private fun device(serial: String) = DeviceInfo(serial, "device", "Pixel", false)

    private fun withManager(
        devices: List<DeviceInfo> = listOf(device("A")),
        block: suspend (SessionManager, FakeTransport) -> Unit,
    ) = runBlocking {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val transport = FakeTransport(devices)
        val manager = SessionManager(scope, transport)
        try {
            block(manager, transport)
        } finally {
            manager.dispose()
            scope.cancel()
        }
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(2000) {
        while (!condition()) kotlinx.coroutines.delay(10)
    }

    @Test
    fun `空配置启动时创建一个默认会话并自动附着设备`() = withManager { manager, _ ->
        manager.start()
        assertEquals(1, manager.sessions.size)
        await { manager.activeSession.selectedDevice != null }
        assertEquals("A", manager.activeSession.selectedDevice?.serial)
        assertEquals("A", manager.activeSession.desiredSerial)
        assertTrue(manager.activeSession.name.startsWith("会话"))
    }

    @Test
    fun `新增与切换标签保持各自独立配置`() = withManager { manager, _ ->
        manager.start()
        await { manager.activeSession.selectedDevice != null }

        manager.activeSession.query = "first"
        manager.activeSession.toggleLevel(LogLevel.DEBUG) // 默认全开，此处关闭 D
        manager.addSession()
        await { manager.sessions[1].selectedDevice != null }
        assertEquals(2, manager.sessions.size)
        assertEquals(1, manager.activeIndex)
        assertEquals("", manager.activeSession.query)
        assertEquals("first", manager.sessions[0].query)
        assertTrue(LogLevel.DEBUG !in manager.sessions[0].enabledLevels)
        assertTrue(LogLevel.DEBUG in manager.activeSession.enabledLevels)

        manager.selectSession(0)
        assertEquals(0, manager.activeIndex)
        assertEquals("first", manager.activeSession.query)
    }

    @Test
    fun `关闭激活标签与中间标签后索引正确`() = withManager { manager, _ ->
        manager.start()
        manager.addSession()
        manager.addSession()
        assertEquals(3, manager.sessions.size)
        assertEquals(2, manager.activeIndex)

        manager.closeSession(1) // 关闭中间的
        assertEquals(2, manager.sessions.size)
        assertEquals(1, manager.activeIndex)

        manager.selectSession(0)
        manager.closeSession(0) // 关闭激活的首个
        assertEquals(1, manager.sessions.size)
        assertEquals(0, manager.activeIndex)
    }

    @Test
    fun `关闭最后一个标签时重建全新默认会话`() = withManager { manager, _ ->
        manager.start()
        manager.activeSession.query = "dirty"
        manager.closeSession(0)
        assertEquals(1, manager.sessions.size)
        assertEquals(0, manager.activeIndex)
        assertEquals("", manager.activeSession.query)
        assertNotNull(manager.activeSession.selectedDevice)
    }

    @Test
    fun `从配置恢复会话与激活索引`() = withManager { manager, _ ->
        manager.start(
            listOf(
                SessionConfig(name = "Alpha", deviceSerial = "A", query = "q1"),
                SessionConfig(name = "Beta", deviceSerial = "A", query = "q2"),
            ),
            savedActiveIndex = 1,
        )
        assertEquals(2, manager.sessions.size)
        assertEquals(1, manager.activeIndex)
        assertEquals("Beta", manager.activeSession.name)
        assertEquals("q2", manager.activeSession.query)
        assertEquals("q1", manager.sessions[0].query)
        assertEquals("Alpha", manager.snapshot()[0].name)
    }

    @Test
    fun `从配置恢复的会话日志仓库已启动能提交日志`() = withManager { manager, _ ->
        manager.start(listOf(SessionConfig(name = "S", deviceSerial = "A")))
        await { manager.activeSession.selectedDevice != null }

        // 若 start() 未对该会话调用 session.start()，flusher 不运行，
        // 日志只进 channel 不提交，entries 将一直为空
        manager.activeSession.repository.add(
            LogEntry("01:00:00.000", 1L, 1, 1, LogLevel.INFO, "Test", "hello")
        )
        await { manager.activeSession.repository.entries.value.isNotEmpty() }
        assertEquals(1, manager.activeSession.repository.entries.value.size)
    }

    @Test
    fun `已选设备消失时只断开不擅自切换`() = withManager { manager, transport ->
        // 恢复的会话锁定设备 B，但当前列表只有 A
        manager.start(listOf(SessionConfig(name = "S", deviceSerial = "B")))
        await { manager.activeSession.selectedDevice == null }
        assertEquals("B", manager.activeSession.desiredSerial)

        transport.devices = listOf(device("A"))
        manager.refreshDevices()
        await { manager.activeSession.selectedDevice == null }
        assertEquals("B", manager.activeSession.desiredSerial)

        transport.devices = listOf(device("A"), device("B"))
        manager.refreshDevices()
        await { manager.activeSession.selectedDevice?.serial == "B" }
    }

    @Test
    fun `dispose 只关闭共享 transport 一次`() = runBlocking {
        var closeCount = 0
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val transport = FakeTransport { closeCount++ }
        val manager = SessionManager(scope, transport)
        manager.start()
        manager.addSession()
        manager.dispose()
        assertEquals(1, closeCount)
        scope.cancel()
    }

    @Test
    fun `重命名忽略空白名称`() = withManager { manager, _ ->
        manager.start()
        manager.renameSession(0, "   ")
        assertEquals("会话 1", manager.sessions[0].name.takeIf { it.isNotBlank() } ?: "会话 1")
        assertTrue(manager.sessions[0].name.isNotBlank())
        manager.renameSession(0, "  我的会话  ")
        assertEquals("我的会话", manager.sessions[0].name)
        assertFalse(manager.sessions[0].name.contains("我 的"))
    }
}
