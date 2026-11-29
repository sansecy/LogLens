package com.logcatlens.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.MaterialTheme
import androidx.compose.material.darkColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logcatlens.model.LogLevel
import java.io.File

/** Android Studio 暗色风格配色 */
object LogColors {
    // Android Studio Darcula 实测色值
    val WindowBackground = Color(0xFF2B2B2B)
    val Panel = Color(0xFF3C3F41)
    val PanelBorder = Color(0xFF3D3F41)
    /** AS 控件细边框 / 聚焦边框 / 面板分隔线 */
    val ControlBorder = Color(0xFF646464)
    val ControlFocus = Color(0xFF5986C2)
    val Divider = Color(0xFF46494A)
    val LogBackground = Color(0xFF2B2B2B)
    val Foreground = Color(0xFFBBBBBB)
    val ForegroundDim = Color(0xFFAFB1B3)
    /** 输入框提示文案：AS 同款淡灰色 */
    val Placeholder = Color(0xFF808080)
    /** 标签鼠标悬浮底色：淡蓝色 */
    val TabHover = Color(0xFF3D5A80)
    /** 日志中的 HTTP 链接：蓝色带下划线 */
    val Link = Color(0xFF6FB3F7)
    val Accent = Color(0xFF3574F0)
    val AccentDim = Color(0xFF3D4753)
    val Selection = Color(0xFF3D4753)
    val SearchHighlight = Color(0xFF4A4123)
    /** 当前命中的搜索结果背景（IntelliJ 新 UI 同款蓝色），供查找栏定位行区分 */
    val SearchHighlightCurrent = Color(0xFF5986C2)
    val ErrorText = Color(0xFFF75A62)
    val CrashRowBackground = Color(0xFF4A2E2E)
    val StatusBar = Color(0xFF3C3F41)

    fun levelColor(level: LogLevel): Color = when (level) {
        LogLevel.VERBOSE -> Color(0xFF8C8C8C)
        LogLevel.DEBUG -> Color(0xFF6897BB)
        LogLevel.INFO -> Color(0xFFAFBF46)
        LogLevel.WARN -> Color(0xFFE0AF63)
        LogLevel.ERROR -> Color(0xFFF75A62)
        LogLevel.FATAL -> Color(0xFFFF5C57)
    }

    /** 包名列颜色（AS 同款浅灰） */
    val PackageColor = Color(0xFFAFB1B3)

    /** 级别色块背景（AS 同款：I 绿底、W 黄底、E 红底） */
    fun chipBackground(level: LogLevel): Color = when (level) {
        LogLevel.VERBOSE -> Color(0xFF646464)
        LogLevel.DEBUG -> Color(0xFF3D5A80)
        LogLevel.INFO -> Color(0xFF70865E)
        LogLevel.WARN -> Color(0xFFB08D46)
        LogLevel.ERROR -> Color(0xFFA04848)
        LogLevel.FATAL -> Color(0xFFC2413B)
    }

    /** 级别色块文字色 */
    fun chipForeground(level: LogLevel): Color = when (level) {
        LogLevel.INFO -> Color(0xFFEBF5E7)
        LogLevel.WARN -> Color(0xFF2B2B2B)
        else -> Color(0xFFF0F0F0)
    }

    /** 消息正文颜色（AS 同款：I 黄绿、W 黄、E/F 红） */
    fun messageColor(level: LogLevel): Color = when (level) {
        LogLevel.VERBOSE -> Color(0xFF8C8C8C)
        LogLevel.DEBUG -> Color(0xFF6897BB)
        LogLevel.INFO -> Color(0xFFAFBF46)
        LogLevel.WARN -> Color(0xFFE0AF63)
        LogLevel.ERROR -> Color(0xFFF75A62)
        LogLevel.FATAL -> Color(0xFFFF5C57)
    }
}

/**
 * 日志等宽字体：直接加载 JetBrains Mono 字体文件（AS / IntelliJ 同款）。
 * 不能按字体名查找——Compose Desktop 的 Skia 字体管理器解析名字会失败并回退到默认字体。
 * 找不到文件（非 mac 或未安装）时回退到通用等宽字体。
 */
val MonoFont: FontFamily = run {
    val home = System.getProperty("user.home")
    val candidates = listOf(
        File(home, "Library/Fonts/JetBrainsMono-Regular.ttf"),
        File("/Library/Fonts/JetBrainsMono-Regular.ttf"),
        File(home, ".local/share/fonts/JetBrainsMono-Regular.ttf"),
        File(home, ".fonts/JetBrainsMono-Regular.ttf"),
    )
    val file = candidates.firstOrNull { it.isFile }
    if (file != null) {
        try {
            FontFamily(androidx.compose.ui.text.platform.Font(file, FontWeight.Normal, FontStyle.Normal))
        } catch (_: Exception) {
            FontFamily.Monospace
        }
    } else {
        FontFamily.Monospace
    }
}
val LogFontSize = 12.sp

/**
 * 工具栏控件统一高度：AS / IntelliJ 默认控件高度为 28px（JBUI.scale(28)）。
 * 控件一律直角 + 1px ControlBorder，不用 Material 的圆角与内边距。
 */
val ToolbarFieldHeight = 28.dp

@Composable
fun LogLensTheme(content: @Composable () -> Unit) {
    // v1 固定暗色主题（对齐 Android Studio 暗色观感）
    MaterialTheme(
        colors = darkColors(
            background = LogColors.WindowBackground,
            surface = LogColors.Panel,
            primary = LogColors.Accent,
            onBackground = LogColors.Foreground,
            onSurface = LogColors.Foreground,
        ),
        content = content,
    )
}
