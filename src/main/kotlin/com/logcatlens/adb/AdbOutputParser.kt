package com.logcatlens.adb

import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.ProcessInfo

/** adb 文本输出解析：子进程与 adblib 两种传输实现共用 */
internal object AdbOutputParser {

    fun parseDeviceLine(line: String): DeviceInfo? {
        val tokens = line.split(Regex("\\s+"))
        if (tokens.size < 2) return null
        val serial = tokens[0]
        val state = tokens[1]
        val model = tokens.firstOrNull { it.startsWith("model:") }
            ?.removePrefix("model:")?.replace('_', ' ')
            ?: ""
        val isWifi = !tokens.any { it.startsWith("usb:") } && serial.contains(':')
        return DeviceInfo(serial, state, model, isWifi)
    }

    fun parsePsOutput(raw: String): List<ProcessInfo> {
        val result = mutableListOf<ProcessInfo>()
        val lines = raw.lines().filter { it.isNotBlank() }
        val modern = lines.firstOrNull()?.startsWith("PID") == true
        for (line in lines.drop(if (modern) 1 else 0)) {
            val tokens = line.trim().split(Regex("\\s+"))
            if (modern) {
                // PID NAME 两列
                if (tokens.size >= 2) {
                    val pid = tokens[0].toIntOrNull()
                    if (pid != null) result += ProcessInfo(pid, tokens[1])
                }
            } else {
                // 传统 ps -A：USER PID PPID ... NAME（最后一列为进程名）
                if (tokens.size >= 9) {
                    val pid = tokens[1].toIntOrNull()
                    if (pid != null) result += ProcessInfo(pid, tokens.last())
                }
            }
        }
        return result
    }
}
