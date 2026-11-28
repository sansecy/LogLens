package com.logcatlens.ui

import androidx.compose.runtime.key
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.logcatlens.SessionManager
import com.logcatlens.adb.AdbTransport
import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.model.ProcessInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalComposeUiApi::class)
class SessionTabsTest {
    private class FakeTransport : AdbTransport {
        override val adbExecutable = "fake"
        override suspend fun listDevices() = listOf(DeviceInfo("A", "device", "Pixel", false))
        override suspend fun listProcesses(serial: String): List<ProcessInfo> = emptyList()
        override suspend fun pidOf(serial: String, name: String): Int? = null
        override suspend fun clearLogcat(serial: String) {}
        override fun streamLogcat(serial: String, pid: Int?): Flow<LogEntry> = emptyFlow()
    }

    /** 回归：单击标签必须切换到对应会话（曾因 detectTapGestures 吞掉 onTap 而失效） */
    @Test
    fun 单击标签切换会话并显示各自日志() {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        val manager = SessionManager(scope, FakeTransport())
        try {
            manager.start()
            manager.addSession()
            manager.sessions[0].repository.add(LogEntry("", null, 1, 1, LogLevel.INFO, "T", "AAA-only"))
            manager.sessions[1].repository.add(LogEntry("", null, 1, 1, LogLevel.INFO, "T", "BBB-only"))
            Thread.sleep(200)

            val scene = ImageComposeScene(width = 1000, height = 400) {
                LogLensTheme {
                    androidx.compose.foundation.layout.Column {
                        SessionTabs(manager)
                        key(manager.activeSession) { AppRoot(manager) }
                    }
                }
            }
            var frameTime = System.nanoTime()
            fun render(n: Int = 12) { repeat(n) { frameTime += 16_000_000; scene.render(frameTime).close() } }
            fun hasLog(text: String) = scene.semanticsOwners.any { owner ->
                fun walk(node: SemanticsNode): Boolean {
                    val hit = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
                        .any { it.text.contains(text) }
                    return hit || node.children.any(::walk)
                }
                walk(owner.unmergedRootSemanticsNode)
            }

            try {
                render()
                assertEquals(1, manager.activeIndex) // 新建后停在第二个标签
                kotlin.test.assertTrue(hasLog("BBB-only"))

                // 单击第一个标签（会话 1 名称文本中心附近）
                scene.sendPointerEvent(PointerEventType.Press, Offset(100f, 18f))
                scene.sendPointerEvent(PointerEventType.Release, Offset(100f, 18f))
                render()
                assertEquals(0, manager.activeIndex)
                kotlin.test.assertTrue(hasLog("AAA-only"))
                kotlin.test.assertFalse(hasLog("BBB-only"))
            } finally {
                scene.close()
            }
        } finally {
            manager.dispose()
            scope.cancel()
        }
    }
}
