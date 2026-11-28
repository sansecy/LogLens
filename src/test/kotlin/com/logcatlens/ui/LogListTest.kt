package com.logcatlens.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class LogListTest {
    @Test
    fun `上滚后追加和裁剪日志保持可见行 恢复后跟随最新日志`() {
        var entries by mutableStateOf((1..100).map(::entry))
        var autoScroll by mutableStateOf(true)
        val scene = ImageComposeScene(width = 1000, height = 240) {
            LogList(entries, "等待日志…（连接设备后自动开始）", { autoScroll }, { autoScroll = it }, emptyMap())
        }
        var frameTime = System.nanoTime()
        fun renderFrames() {
            repeat(25) {
                frameTime += 16_000_000
                scene.render(frameTime).close()
            }
        }
        fun visibleMessages(): List<String> = scene.semanticsOwners
            .flatMap { messagesIn(it.unmergedRootSemanticsNode) }

        try {
            renderFrames()
            assertTrue("message-100" in visibleMessages())

            scene.sendPointerEvent(PointerEventType.Scroll, Offset(500f, 120f), scrollDelta = Offset(0f, -3f))
            renderFrames()
            assertFalse(autoScroll)
            val visible = visibleMessages()
            assertTrue(visible.isNotEmpty())
            assertFalse("message-100" in visible)

            entries = entries + entry(101)
            renderFrames()
            assertEquals(visible, visibleMessages())

            entries = entries.drop(3) + (102..104).map(::entry)
            renderFrames()
            assertEquals(visible, visibleMessages())

            autoScroll = true
            renderFrames()
            assertTrue("message-104" in visibleMessages())

            entries = entries.drop(1) + entry(105)
            renderFrames()
            assertTrue("message-105" in visibleMessages())
        } finally {
            scene.close()
        }
    }

    private fun entry(index: Int) = LogEntry("", null, 1, 1, LogLevel.INFO, "Tag", "message-$index")

    private fun messagesIn(node: SemanticsNode): List<String> {
        val messages = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
            .map { it.text }
            .filter { it.startsWith("message-") && node.boundsInRoot.height > 0f }
        return messages + node.children.flatMap(::messagesIn)
    }
}
