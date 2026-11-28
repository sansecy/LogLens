package com.logcatlens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logcatlens.model.LogLevel

/** 工具栏上的紧凑按钮：AS / Darcula 风格为直角 + 1px 边框 + 28dp 高 */
@Composable
fun ChipButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val borderColor = when {
        focused -> LogColors.ControlFocus
        enabled -> LogColors.ControlBorder
        else -> LogColors.PanelBorder
    }
    val fg = if (enabled) LogColors.Foreground else LogColors.ForegroundDim
    androidx.compose.material.Surface(
        color = LogColors.Panel,
        shape = RectangleShape,
        border = androidx.compose.foundation.BorderStroke(if (focused) 3.dp else 1.dp, borderColor),
        modifier = Modifier
            .height(ToolbarFieldHeight)
            .focusable(enabled)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(text, color = fg, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/**
 * 通用下拉选择器。
 * @param options 选项列表（label → 值）；需要"全部"类空选项时，让 T 本身为可空（如 ProcessInfo?）
 */
@Composable
fun <T> DropdownSelector(
    label: String,
    options: List<Pair<String, T>>,
    selectedText: String,
    minWidth: Dp,
    onSelect: (T) -> Unit,
    onExpanded: (() -> Unit)? = null,
    /** 进程列表等长列表用紧凑行，避免默认菜单项过高 */
    dense: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    Box {
        androidx.compose.material.Surface(
            color = LogColors.Panel,
            shape = RectangleShape,
            border = androidx.compose.foundation.BorderStroke(
                if (focused) 3.dp else 1.dp,
                if (focused) LogColors.ControlFocus else LogColors.ControlBorder,
            ),
            modifier = Modifier
                .widthIn(min = minWidth)
                .height(ToolbarFieldHeight)
                .focusable()
                .onFocusChanged { focused = it.isFocused }
                .clickable { expanded = true; onExpanded?.invoke() },
        ) {
            Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$label  $selectedText",
                    color = LogColors.Foreground,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 6.dp).widthIn(max = 280.dp),
                    maxLines = 1,
                )
                Text("▾", color = LogColors.ForegroundDim, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier
                .width(if (dense) minWidth else minWidth + 60.dp)
                .widthIn(max = if (dense) 320.dp else 460.dp),
        ) {
            options.forEach { (labelText, value) ->
                val click = {
                    expanded = false
                    onSelect(value)
                }
                if (dense) {
                    val selected = labelText == selectedText
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (selected) LogColors.AccentDim else Color.Transparent)
                            .clickable(onClick = click)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(labelText, color = LogColors.Foreground, fontSize = 12.sp, maxLines = 1)
                    }
                } else {
                    DropdownMenuItem(onClick = click) {
                        Text(labelText, color = LogColors.Foreground, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/**
 * AS / Darcula 风格的输入框：直角 + 1px 边框 + 28dp 高 + 紧凑内边距。
 * 不用 Material OutlinedTextField——它自带较大的内部 padding 和 label 预留空间。
 */
@Composable
fun FlatTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(ToolbarFieldHeight)
            .background(LogColors.Panel)
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) LogColors.ControlFocus else LogColors.ControlBorder,
                RectangleShape,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(
                placeholder,
                color = LogColors.Placeholder,
                fontSize = 12.sp,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = LogColors.Foreground,
                fontSize = 12.sp,
                fontFamily = MonoFont,
            ),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp)
                .onFocusChanged { focused = it.isFocused },
        )
    }
}

/** 级别开关（V/D/I/W/E/F）：AS 同款直角小块 + 1px 边框 */
@Composable
fun LevelToggle(level: LogLevel, enabled: Boolean, onToggle: () -> Unit) {
    val color = LogColors.levelColor(level)
    androidx.compose.material.Surface(
        color = if (enabled) color.copy(alpha = 0.22f) else Color.Transparent,
        shape = RectangleShape,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (enabled) color else LogColors.ControlBorder),
        modifier = Modifier.height(ToolbarFieldHeight).clickable(onClick = onToggle),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                level.shortName,
                color = if (enabled) color else LogColors.ForegroundDim,
                fontSize = 12.sp,
            )
        }
    }
}

/** 状态栏 */
@Composable
fun StatusBar(leftText: String, rightText: String?) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(LogColors.Divider))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(leftText, color = LogColors.ForegroundDim, fontSize = 11.sp, maxLines = 1)
            Box(Modifier.weight(1f))
            if (rightText != null) {
                Text(rightText, color = LogColors.ForegroundDim, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

/** 左侧竖排工具条的图标按钮（AS 同款位置），glyph 用通用符号（⏸/▶/⇩/⟳/🗑） */
@Composable
fun LeftIconButton(glyph: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(width = 28.dp, height = 28.dp)
            .background(if (active) LogColors.AccentDim else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            color = if (active) Color(0xFFE8EAED) else LogColors.ForegroundDim,
            fontSize = 14.sp,
        )
    }
}
