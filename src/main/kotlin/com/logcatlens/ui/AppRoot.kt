package com.logcatlens.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logcatlens.SessionManager
import com.logcatlens.log.LogFilter

/**
 * 布局结构（对齐 Android Studio Logcat）：
 * 第一行  [设备下拉] [查询输入框 ................] [正则]
 * 第二行  [进程下拉] [刷新进程] [清设备缓冲] [V D I W E F] .... [计数]
 * 主体    [左侧竖排工具条] [日志表格]
 * 底部    [adb 路径] .................. [设备]
 */
@Composable
fun AppRoot(manager: SessionManager) {
    val vm = manager.activeSession
    val entries by vm.repository.entries.collectAsState()

    val filterResult = remember(vm.query, vm.regexMode) {
        LogFilter.parse(vm.query, vm.regexMode)
    }
    val filtered by remember(filterResult) {
        derivedStateOf {
            val base = (filterResult as? LogFilter.Result.Valid)?.matcher
            // 进程选择 = 视图过滤：与查询条件 AND 组合，选中即生效
            val pid = vm.selectedProcess?.pid
            val matcher = when {
                base == null -> pid?.let { LogFilter.pidMatcher(it) }
                pid == null -> base
                else -> {
                    val pidMatch = LogFilter.pidMatcher(pid)
                    ({ e -> base(e) && pidMatch(e) })
                }
            }
            LogFilter.applyFilter(entries, matcher, vm.enabledLevels)
        }
    }
    val packageMap = vm.packageMap // 含历史进程缓存：pid 失效后历史日志仍显示包名

    // 空态文案按"为什么为空"区分：未连接设备 / 已连接暂无日志 / 进程无日志 / 过滤无匹配
    val proc = vm.selectedProcess
    val emptyText = when {
        vm.selectedDevice == null -> "等待日志…（连接设备后自动开始）"
        entries.isEmpty() -> "已连接设备，等待日志输出…"
        proc != null && entries.none { it.pid == proc.pid } -> "进程 ${proc.name} 暂无日志"
        else -> "没有符合过滤条件的日志"
    }

    Column(Modifier.fillMaxSize().background(LogColors.WindowBackground)) {
        // ---- 第一行：设备 + 查询 ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(LogColors.Panel)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DropdownSelector(
                label = "设备",
                options = manager.devices.map { it.displayName to it },
                selectedText = vm.selectedDevice?.displayName ?: "无设备",
                minWidth = 300.dp,
                onSelect = { vm.selectDevice(it) },
                onExpanded = { manager.refreshDevices(silent = true) },
            )
            FlatTextField(
                value = vm.query,
                onValueChange = { vm.query = it },
                placeholder = "过滤：tag:xxx  msg:xxx  pid:123  -tag:排除  \"纯文本\"（空格分隔多条件 AND）",
                modifier = Modifier.weight(1f),
            )
            Checkbox(
                checked = vm.regexMode,
                onCheckedChange = { vm.regexMode = it },
                colors = CheckboxDefaults.colors(checkedColor = LogColors.Accent),
            )
            Text("正则", color = LogColors.Foreground, fontSize = 12.sp)
        }

        // ---- 第二行：进程 + 级别 + 计数 ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(LogColors.Panel)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val processOptions = remember(vm.processes) {
                listOf("全部进程" to null as com.logcatlens.model.ProcessInfo?) +
                    vm.processes.take(1000).map { it.displayName to it }
            }
            DropdownSelector(
                label = "进程",
                options = processOptions,
                selectedText = vm.selectedProcess?.displayName ?: "全部进程",
                minWidth = 190.dp,
                onSelect = { vm.selectProcess(it) },
                onExpanded = { vm.refreshProcesses() },
                dense = true,
            )
            ChipButton("刷新进程") { vm.refreshProcesses() }
            ChipButton("清设备缓冲") { vm.clearDeviceBuffer() }
            Spacer(Modifier.weight(1f))
            Text(
                "显示 ${filtered.size} / 共 ${entries.size} 条",
                color = LogColors.ForegroundDim,
                fontSize = 11.sp,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(LogColors.Divider))

        // ---- 主体：左侧竖排工具条 + 日志表格 ----
        Row(Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .fillMaxSize()
                    .background(LogColors.Panel)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LeftIconButton("🗑") { vm.clearLocalLogs() }
                LeftIconButton(if (vm.paused) "▶" else "⏸") { vm.togglePause() }
                LeftIconButton("⇩") { vm.exportLogs(filtered) }
                LeftIconButton("⟳") { manager.refreshDevices(silent = false) }
                Spacer(Modifier.weight(1f))
                LeftIconButton("⇓", active = vm.autoScroll) { vm.autoScroll = true }
            }
            LogList(
                entries = filtered,
                emptyText = emptyText,
                isAutoScrollEnabled = { vm.autoScroll },
                onAutoScrollChange = { vm.autoScroll = it },
                packages = packageMap,
                modifier = Modifier.weight(1f),
            )
        }

        // ---- 底部状态栏 ----
        StatusBar(
            leftText = "adb: ${vm.transport.adbExecutable}" + (vm.statusMessage?.let { "  ·  $it" } ?: ""),
            rightText = vm.selectedDevice?.displayName,
        )
    }
}
