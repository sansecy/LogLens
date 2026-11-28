package com.logcatlens.adb

import com.logcatlens.model.DeviceInfo
import com.logcatlens.model.LogEntry
import com.logcatlens.model.LogLevel
import com.logcatlens.model.ProcessInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** 基于 adb 子进程的实现：零第三方依赖，依赖本机已安装的 platform-tools */
class AdbProcessTransport(adbPathOverride: String? = null) : AdbTransport {

    override val adbExecutable: String = adbPathOverride ?: resolveDefaultAdb()

    // ---- 对外 API ----

    override suspend fun listDevices(): List<DeviceInfo> = withContext(Dispatchers.IO) {
        exec("devices", "-l").lines()
            .drop(1) // 跳过 "List of devices attached"
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { AdbOutputParser.parseDeviceLine(it) }
    }

    override suspend fun listProcesses(serial: String): List<ProcessInfo> = withContext(Dispatchers.IO) {
        val raw = exec("-s", serial, "shell", "ps")
        AdbOutputParser.parsePsOutput(raw)
    }

    override suspend fun pidOf(serial: String, processName: String): Int? = withContext(Dispatchers.IO) {
        val out = exec("-s", serial, "shell", "pidof", "-s", processName).trim()
        out.toIntOrNull()
    }

    override suspend fun clearLogcat(serial: String) = withContext(Dispatchers.IO) {
        exec("-s", serial, "logcat", "-c")
        Unit
    }

    override fun streamLogcat(serial: String, pid: Int?): Flow<LogEntry> = flow {
        val args = mutableListOf(adbExecutable, "-s", serial, "logcat", "-v", "threadtime")
        if (pid != null) args += "--pid=$pid"

        val process = ProcessBuilder(args).start()
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                var previousLevel: LogLevel? = null
                for (line in lines) {
                    currentCoroutineContext().ensureActive()
                    val entry = ThreadtimeParser.parse(line, previousLevel) ?: continue
                    if (!entry.isContinuation) previousLevel = entry.level
                    emit(entry)
                }
            }
        } finally {
            process.destroy()
        }
    }.flowOn(Dispatchers.IO)

    // ---- 内部工具 ----

    private suspend fun exec(vararg args: String, timeoutMs: Long = 15_000): String =
        withContext(Dispatchers.IO) {
            val process = ProcessBuilder(adbExecutable, *args)
                .redirectErrorStream(true)
                .start()
            try {
                val output = process.inputStream.bufferedReader().readText()
                if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                    throw IllegalStateException("adb 执行超时: ${args.joinToString(" ")}")
                }
                output
            } finally {
                process.destroy()
            }
        }

    companion object {
        fun resolveDefaultAdb(): String {
            val exeName = if (File.separatorChar == '\\') "adb.exe" else "adb"
            val candidates = mutableListOf<File>()
            for (env in listOf("ANDROID_HOME", "ANDROID_SDK_ROOT")) {
                val home = System.getenv(env) ?: continue
                candidates += File(File(home, "platform-tools"), exeName)
            }
            if (File.separatorChar != '\\') {
                // GUI 启动的 macOS 应用不继承 shell 的 PATH/ANDROID_HOME，兜底查默认 SDK 位置
                val home = System.getProperty("user.home")
                candidates += File(File(home, "Library/Android/sdk/platform-tools"), exeName)
                candidates += File(File(home, "Android/Sdk/platform-tools"), exeName)
            }
            return candidates.firstOrNull { it.isFile }?.absolutePath ?: "adb" // 最后交给 PATH 解析
        }
    }
}
