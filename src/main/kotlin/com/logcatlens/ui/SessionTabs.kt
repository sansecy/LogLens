package com.logcatlens.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.logcatlens.SessionManager
import com.logcatlens.i18n.Strings

/**
 * AS 风格的会话标签栏：单击切换、双击重命名、右侧 × 关闭，末尾 + 新增。
 * 双击用时间戳判定而非 detectTapGestures(onTap/onDoubleTap)——后者会延迟甚至吞掉
 * 单击，导致点击标签无法切换会话。
 */
@Composable
fun SessionTabs(manager: SessionManager) {
    var renamingIndex by remember { mutableStateOf<Int?>(null) }
    // 双击判定：记录上次点击的标签索引与时间（毫秒）
    var lastClick by remember { mutableStateOf(-1 to 0L) }
    val scrollState = rememberScrollState()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .background(LogColors.Panel)
            .horizontalScroll(scrollState),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        manager.sessions.forEachIndexed { index, session ->
            val active = index == manager.activeIndex
            val tabInteractionSource = remember(index) { MutableInteractionSource() }
            val tabHovered by tabInteractionSource.collectIsHoveredAsState()
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(min = 110.dp, max = 220.dp)
                    .padding(end = 2.dp)
                    .hoverable(interactionSource = tabInteractionSource)
                    .background(if (tabHovered) LogColors.TabHover else LogColors.Panel)
                    .clickable(
                        interactionSource = tabInteractionSource,
                        indication = null,
                    ) {
                        val now = System.currentTimeMillis()
                        if (lastClick.first == index && now - lastClick.second < 400L) {
                            renamingIndex = index
                        } else {
                            manager.selectSession(index)
                        }
                        lastClick = index to now
                    },
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        session.name,
                        color = if (active) LogColors.Foreground else LogColors.ForegroundDim,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    val closeInteractionSource = remember(index) { MutableInteractionSource() }
                    val closeHovered by closeInteractionSource.collectIsHoveredAsState()
                    Box(
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .size(18.dp)
                            .clip(RoundedCornerShape(50))
                            // 圆形背景仅鼠标悬浮时出现，默认透明
                            .background(if (closeHovered) LogColors.ControlBorder else Color.Transparent)
                            .hoverable(interactionSource = closeInteractionSource)
                            .clickable(
                                interactionSource = closeInteractionSource,
                                indication = null,
                                onClick = { manager.closeSession(index) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (active || closeHovered) {
                            // 激活标签 / 悬浮：镂空 X（描边双线）
                            Canvas(Modifier.size(12.dp)) {
                                val a = 2.dp.toPx()
                                val b = 10.dp.toPx()
                                val w = 1.4.dp.toPx()
                                drawLine(LogColors.Foreground, Offset(a, a), Offset(b, b), strokeWidth = w, cap = StrokeCap.Round)
                                drawLine(LogColors.Foreground, Offset(b, a), Offset(a, b), strokeWidth = w, cap = StrokeCap.Round)
                            }
                        } else {
                            Text("×", color = LogColors.ForegroundDim, fontSize = 14.sp)
                        }
                    }
                }
                // AS 同款：激活标签用底部 2px 强调线，而不是整框高亮
                if (active) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(LogColors.Accent))
                }
            }
        }
        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .clickable { manager.addSession() },
            contentAlignment = Alignment.Center,
        ) {
            Text("+", color = LogColors.Foreground, fontSize = 18.sp)
        }
    }

    val index = renamingIndex
    if (index != null && index in manager.sessions.indices) {
        RenameDialog(
            initialName = manager.sessions[index].name,
            onDismiss = { renamingIndex = null },
            onConfirm = { name ->
                manager.renameSession(index, name)
                renamingIndex = null
            },
        )
    }
}

@Composable
private fun RenameDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(initialName) }
    Dialog(
        onCloseRequest = onDismiss,
        title = Strings.t("rename.title"),
    ) {
        Column(Modifier.background(LogColors.Panel).padding(16.dp)) {
            FlatTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "",
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(Strings.t("rename.cancel"), color = LogColors.ForegroundDim) }
                TextButton(onClick = { if (draft.isNotBlank()) onConfirm(draft.trim()) }) {
                    Text(Strings.t("rename.ok"), color = LogColors.Accent)
                }
            }
        }
    }
}
