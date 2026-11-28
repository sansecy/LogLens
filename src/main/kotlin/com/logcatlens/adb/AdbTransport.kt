package com.logcatlens.adb

import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.ProcessInfo
import kotlinx.coroutines.flow.Flow

/** 与 adb 的交互抽象，便于未来从子进程方案平滑替换为 adblib 协议实现 */
interface AdbTransport {
    /** 实际使用的 adb 可执行文件路径（状态栏展示用） */
    val adbExecutable: String

    /** 列出已连接设备 */
    suspend fun listDevices(): List<DeviceInfo>

    /** 列出指定设备上运行中的进程 */
    suspend fun listProcesses(serial: String): List<ProcessInfo>

    /** 查询进程名当前对应的 PID，不存在返回 null */
    suspend fun pidOf(serial: String, processName: String): Int?

    /** 清空设备上的 logcat 缓冲 */
    suspend fun clearLogcat(serial: String)

    /** 实时日志流；下游取消即停止 adb 子进程 */
    fun streamLogcat(serial: String, pid: Int? = null): Flow<LogEntry>
}
