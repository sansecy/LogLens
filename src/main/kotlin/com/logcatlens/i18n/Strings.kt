package com.logcatlens.i18n

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** 支持的语言 */
enum class Language { ZH, EN }

/**
 * 状态栏等展示用消息引用：产生方（ViewModel / SessionManager / LogFilter）只造 Msg，
 * 展示方（UI 组合中）按当前语言翻译——切换语言后旧消息即时翻转，无需重新产生。
 * args 中的底层异常文本保留原文（v1 边界，见 README/计划）。
 */
data class Msg(val key: String, val args: List<String> = emptyList())

/** 便捷构造 */
fun msg(key: String, vararg args: Any?): Msg = Msg(key, args.map { it?.toString() ?: "" })

/** 把 {0} {1} 占位符替换为参数 */
fun format(template: String, args: List<String>): String {
    var out = template
    args.forEachIndexed { i, a -> out = out.replace("{$i}", a) }
    return out
}

/**
 * 文案中心：pref 是用户偏好（auto | zh | en），resolved 是实际生效语言。
 * pref 为 mutableStateOf——所有组合中调用 [t] 的位置在切换语言后自动重组。
 */
object Strings {
    var pref by mutableStateOf("auto")

    val resolved: Language
        get() = when (pref) {
            "zh" -> Language.ZH
            "en" -> Language.EN
            else -> if (Locale.getDefault().language == "zh") Language.ZH else Language.EN
        }

    /** 翻译；缺 key 时返回 key 本身（fail-safe，key 一致性由单测保证） */
    fun t(key: String, vararg args: Any?): String {
        val template = DICT[resolved]?.get(key) ?: key
        return format(template, args.map { it?.toString() ?: "" })
    }

    fun t(msg: Msg): String = format(DICT[resolved]?.get(msg.key) ?: msg.key, msg.args)
}

// ---------------------------------------------------------------------------
// 字典：key 与 VS Code 插件 core/Strings.ts 保持同名对齐
// ---------------------------------------------------------------------------
private val ZH: Map<String, String> = mapOf(
    // 工具栏 / 主体界面
    "device.label" to "设备",
    "device.none" to "无设备",
    "process.label" to "进程",
    "process.all" to "全部进程",
    "filter.placeholder" to "过滤：tag:xxx  msg:xxx  pid:123  -tag:排除  \"纯文本\"（空格分隔多条件 AND）",
    "regex.label" to "正则",
    "action.refreshProcesses" to "刷新进程",
    "action.clearDeviceBuffer" to "清设备缓冲",
    "count.display" to "显示 {0} / 共 {1} 条",
    "find.noResults" to "无结果",
    "empty.waiting" to "等待日志…（连接设备后自动开始）",
    "empty.connected" to "已连接设备，等待日志输出…",
    "empty.processNoLog" to "进程 {0} 暂无日志",
    "empty.noMatch" to "没有符合过滤条件的日志",
    "follow.latest" to "↓ 跟随最新",
    "lang.label" to "语言",
    "lang.auto" to "跟随系统",
    "lang.zh" to "中文",
    "lang.en" to "English",
    "rename.title" to "重命名会话",
    "rename.ok" to "确定",
    "rename.cancel" to "取消",
    "session.defaultName" to "会话 {0}",
    // 状态消息（Msg key）
    "msg.connected" to "已连接 {0}",
    "msg.noDevice" to "无设备",
    "msg.deviceDisconnected" to "设备已断开",
    "msg.processListFailed" to "获取进程列表失败：{0}",
    "msg.processRestarted" to "进程 {0} 已重启，重新锁定 PID={1}",
    "msg.streamBroken" to "日志流中断：{0}",
    "msg.clearedLocal" to "已清空本地日志",
    "msg.deviceBufferCleared" to "已清除设备 logcat 缓冲",
    "msg.deviceBufferClearFailed" to "清除设备缓冲失败：{0}",
    "msg.devicesRefreshed" to "已刷新设备列表：{0} 台",
    "msg.adbUnavailable" to "adb 不可用：{0}",
    "msg.exportNone" to "没有可导出的日志",
    "msg.exportDone" to "已导出 {0} 条日志到 {1}",
    "msg.exportFailed" to "导出失败：{0}",
    "msg.exportTitle" to "导出日志",
    // 过滤错误
    "filter.unparsedCondition" to "无法解析条件: {0}（支持 tag:/msg:/pid: 或纯文本）",
    "filter.invalidRegex" to "非法正则: {0}",
)

private val EN: Map<String, String> = mapOf(
    // Toolbar / main UI
    "device.label" to "Device",
    "device.none" to "No device",
    "process.label" to "Process",
    "process.all" to "All processes",
    "filter.placeholder" to "Filter: tag:xxx  msg:xxx  pid:123  -tag:exclude  \"plain text\" (space-separated conditions, AND)",
    "regex.label" to "Regex",
    "action.refreshProcesses" to "Refresh processes",
    "action.clearDeviceBuffer" to "Clear device buffer",
    "count.display" to "Showing {0} / {1} entries",
    "find.noResults" to "No results",
    "empty.waiting" to "Waiting for logs… (starts automatically once a device connects)",
    "empty.connected" to "Device connected, waiting for log output…",
    "empty.processNoLog" to "No logs from {0} yet",
    "empty.noMatch" to "No logs match the current filter",
    "follow.latest" to "↓ Follow latest",
    "lang.label" to "Language",
    "lang.auto" to "System default",
    "lang.zh" to "中文",
    "lang.en" to "English",
    "rename.title" to "Rename session",
    "rename.ok" to "OK",
    "rename.cancel" to "Cancel",
    "session.defaultName" to "Session {0}",
    // Status messages (Msg keys)
    "msg.connected" to "Connected to {0}",
    "msg.noDevice" to "No device",
    "msg.deviceDisconnected" to "Device disconnected",
    "msg.processListFailed" to "Failed to list processes: {0}",
    "msg.processRestarted" to "Process {0} restarted, re-locked to PID={1}",
    "msg.streamBroken" to "Log stream interrupted: {0}",
    "msg.clearedLocal" to "Local logs cleared",
    "msg.deviceBufferCleared" to "Device logcat buffer cleared",
    "msg.deviceBufferClearFailed" to "Failed to clear device buffer: {0}",
    "msg.devicesRefreshed" to "Device list refreshed: {0} found",
    "msg.adbUnavailable" to "adb unavailable: {0}",
    "msg.exportNone" to "No logs to export",
    "msg.exportDone" to "Exported {0} log entries to {1}",
    "msg.exportFailed" to "Export failed: {0}",
    "msg.exportTitle" to "Export Logs",
    // Filter errors
    "filter.unparsedCondition" to "Cannot parse condition: {0} (supported: tag:/msg:/pid: or plain text)",
    "filter.invalidRegex" to "Invalid regex: {0}",
)

internal val DICT: Map<Language, Map<String, String>> = mapOf(Language.ZH to ZH, Language.EN to EN)
