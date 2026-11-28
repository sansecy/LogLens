package com.logcatlens.adb

import com.android.adblib.AdbHostServices
import com.android.adblib.AdbServerChannelProvider
import com.android.adblib.AdbSession
import com.android.adblib.AdbSessionHost
import com.android.adblib.DeviceConnectionType
import com.android.adblib.DeviceSelector
import com.android.adblib.ShellCommandOutputElement
import com.android.adblib.shellAsLines
import com.android.adblib.shellAsText
import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.model.ProcessInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * 基于 Google adblib 协议库的实现：不再为每条命令启动 adb 子进程，
 * 但仍需本机 platform-tools 的 adb（用于确保 adb server 已启动）。
 *
 * 初始化失败时应由调用方回退到 [AdbProcessTransport]。
 */
class AdblibTransport(
    adbPathOverride: String? = null,
    private val host: AdbSessionHost = AdbSessionHost(),
) : AdbTransport, AutoCloseable {

    private val adbPath = adbPathOverride ?: AdbProcessTransport.resolveDefaultAdb()
    override val adbExecutable: String = "adblib · $adbPath"

    private val session: AdbSession = runCatching {
        startAdbServer(adbPath)
        AdbSession.create(
            host,
            AdbServerChannelProvider.createOpenLocalHost(host),
            Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS),
        )
    }.getOrElse { e ->
        runCatching { host.close() }
        throw e
    }

    override suspend fun listDevices(): List<DeviceInfo> =
        session.hostServices.devices(AdbHostServices.DeviceInfoFormat.LONG_FORMAT).map { info ->
            val isWifi = info.connectionType == DeviceConnectionType.SOCKET
                || (info.connectionType == null && info.serialNumber.contains(':'))
            DeviceInfo(
                serial = info.serialNumber,
                state = info.deviceStateString,
                model = info.model ?: info.product ?: "",
                isWifi = isWifi,
            )
        }

    override suspend fun listProcesses(serial: String): List<ProcessInfo> =
        AdbOutputParser.parsePsOutput(shellText(serial, "ps"))

    override suspend fun pidOf(serial: String, processName: String): Int? =
        shellText(serial, "pidof -s $processName")
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.toIntOrNull()

    override suspend fun clearLogcat(serial: String) {
        shellText(serial, "logcat -c")
    }

    override fun streamLogcat(serial: String, pid: Int?): Flow<LogEntry> = flow {
        val command = buildString {
            append("logcat -v threadtime")
            if (pid != null) append(" --pid=$pid")
        }
        var previousLevel: LogLevel? = null
        session.deviceServices.shellAsLines(DeviceSelector.fromSerialNumber(serial), command).collect { element ->
            // 子进程实现只读取 stdout，这里同样忽略 stderr 与末尾的 ExitCode
            val line = (element as? ShellCommandOutputElement.StdoutLine)?.contents ?: return@collect
            val entry = ThreadtimeParser.parse(line, previousLevel) ?: return@collect
            if (!entry.isContinuation) previousLevel = entry.level
            emit(entry)
        }
    }

    override fun close() {
        runCatching { session.close() }
        runCatching { host.close() }
    }

    private suspend fun shellText(serial: String, command: String): String =
        session.deviceServices
            .shellAsText(
                DeviceSelector.fromSerialNumber(serial),
                command,
                commandTimeout = Duration.ofSeconds(COMMAND_TIMEOUT_SECONDS),
            )
            .stdout

    private fun startAdbServer(adbPath: String) {
        val process = ProcessBuilder(adbPath, "start-server")
            .redirectErrorStream(true)
            .start()
        try {
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw IllegalStateException("adb start-server 超时")
            }
            val output = process.inputStream.bufferedReader().readText().trim()
            if (process.exitValue() != 0) {
                throw IllegalStateException("adb start-server 失败: ${output.take(300)}")
            }
        } finally {
            process.destroy()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 10L
        const val COMMAND_TIMEOUT_SECONDS = 15L
    }
}
