package com.logcatlens.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logcatlens.SessionManager
import com.logcatlens.i18n.Strings
import com.logcatlens.log.LogFilter
import com.logcatlens.log.LogSearch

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

    // ---- 查找（Ctrl+F 独立查找栏）：命中行 = filtered 中 tag/message 含查找词的行，不隐藏任何行 ----
    val findNeedle = remember(vm.findQuery) { LogSearch.prepare(vm.findQuery) }
    val matched: List<Pair<Int, Long>> by remember(findNeedle) {
        derivedStateOf {
            val list = filtered
            val result = ArrayList<Pair<Int, Long>>()
            if (findNeedle.isNotEmpty()) {
                for (i in list.indices) {
                    val e = list[i]
                    if (LogSearch.entryMatches(e, findNeedle)) result.add(i to e.id)
                }
            }
            result
        }
    }
    // 当前命中行 id：matched 随流式数据/过滤变化后按 id 回定位（环形裁剪导致的下标漂移不影响定位）
    var findCurrentId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(matched) {
        val keep = findCurrentId?.let { id -> matched.indexOfFirst { it.second == id } }
        vm.findPos = when {
            keep != null && keep >= 0 -> keep
            matched.isEmpty() -> 0
            else -> vm.findPos.coerceIn(0, matched.size - 1)
        }
        findCurrentId = matched.getOrNull(vm.findPos)?.second
    }

    fun stepFind(dir: Int) {
        if (matched.isEmpty()) return
        vm.findPos = (vm.findPos + dir + matched.size) % matched.size
        findCurrentId = matched[vm.findPos].second
    }

    // 当前命中定位目标（entryId + filtered 下标），传给 LogList 做居中滚动；未打开/无词/无命中时为空
    val findTarget: Pair<Long, Int>? = if (!vm.findOpen || findNeedle.isEmpty() || matched.isEmpty()) {
        null
    } else {
        val pos = vm.findPos.coerceIn(0, matched.size - 1)
        val (index, id) = matched[pos]
        id to index
    }
    val findCountText = when {
        findNeedle.isEmpty() -> ""
        matched.isEmpty() -> Strings.t("find.noResults")
        else -> "${vm.findPos.coerceIn(0, matched.size - 1) + 1}/${matched.size}"
    }

    // 空态文案按"为什么为空"区分：未连接设备 / 已连接暂无日志 / 进程无日志 / 过滤无匹配
    val proc = vm.selectedProcess
    val emptyText = when {
        vm.selectedDevice == null -> Strings.t("empty.waiting")
        entries.isEmpty() -> Strings.t("empty.connected")
        proc != null && entries.none { it.pid == proc.pid } -> Strings.t("empty.processNoLog", proc.name)
        else -> Strings.t("empty.noMatch")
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
                label = Strings.t("device.label"),
                options = manager.devices.map { it.displayName to it },
                selectedText = vm.selectedDevice?.displayName ?: Strings.t("device.none"),
                minWidth = 300.dp,
                onSelect = { vm.selectDevice(it) },
                onExpanded = { manager.refreshDevices(silent = true) },
            )
            FlatTextField(
                value = vm.query,
                onValueChange = { vm.query = it },
                placeholder = Strings.t("filter.placeholder"),
                modifier = Modifier.weight(1f),
            )
            Checkbox(
                checked = vm.regexMode,
                onCheckedChange = { vm.regexMode = it },
                colors = CheckboxDefaults.colors(checkedColor = LogColors.Accent),
            )
            Text(Strings.t("regex.label"), color = LogColors.Foreground, fontSize = 12.sp)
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
            // remember 键带上 Strings.pref：切换语言时重建选项文案
            val processOptions = remember(vm.processes, Strings.pref) {
                listOf(Strings.t("process.all") to null as com.logcatlens.model.ProcessInfo?) +
                    vm.processes.take(1000).map { it.displayName to it }
            }
            DropdownSelector(
                label = Strings.t("process.label"),
                options = processOptions,
                selectedText = vm.selectedProcess?.displayName ?: Strings.t("process.all"),
                minWidth = 190.dp,
                onSelect = { vm.selectProcess(it) },
                onExpanded = { vm.refreshProcesses() },
                dense = true,
            )
            ChipButton(Strings.t("action.refreshProcesses")) { vm.refreshProcesses() }
            ChipButton(Strings.t("action.clearDeviceBuffer")) { vm.clearDeviceBuffer() }
            Spacer(Modifier.weight(1f))
            Text(
                Strings.t("count.display", filtered.size, entries.size),
                color = LogColors.ForegroundDim,
                fontSize = 11.sp,
            )
            // 语言切换：auto（跟随系统）/ 中文 / English
            DropdownSelector(
                label = Strings.t("lang.label"),
                options = listOf(
                    Strings.t("lang.auto") to "auto",
                    Strings.t("lang.zh") to "zh",
                    Strings.t("lang.en") to "en",
                ),
                selectedText = when (Strings.pref) {
                    "zh" -> Strings.t("lang.zh")
                    "en" -> Strings.t("lang.en")
                    else -> Strings.t("lang.auto")
                },
                minWidth = 130.dp,
                onSelect = { Strings.pref = it },
                dense = true,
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
                LeftIconButton("🔍", active = vm.findOpen) { vm.toggleFind() }
                LeftIconButton("🗑") { vm.clearLocalLogs() }
                LeftIconButton(if (vm.paused) "▶" else "⏸") { vm.togglePause() }
                LeftIconButton("⇩") { vm.exportLogs(filtered) }
                LeftIconButton("⟳") { manager.refreshDevices(silent = false) }
                Spacer(Modifier.weight(1f))
                LeftIconButton("⇓", active = vm.autoScroll) { vm.autoScroll = true }
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                LogList(
                    entries = filtered,
                    emptyText = emptyText,
                    isAutoScrollEnabled = { vm.autoScroll },
                    onAutoScrollChange = { vm.autoScroll = it },
                    packages = packageMap,
                    highlightQuery = vm.findQuery.takeIf { vm.findOpen },
                    findTarget = findTarget,
                    modifier = Modifier.matchParentSize(),
                )
                if (vm.findOpen) {
                    FindBar(
                        query = vm.findQuery,
                        countText = findCountText,
                        onQueryChange = {
                            vm.findQuery = it
                            vm.findPos = 0 // 新词从第一个命中开始定位
                            findCurrentId = null // 丢弃旧词的命中行 id，避免按 id 回定位到中间行
                        },
                        onPrev = { stepFind(-1) },
                        onNext = { stepFind(1) },
                        onClose = { vm.closeFind() },
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                }
            }
        }

        // ---- 底部状态栏 ----
        StatusBar(
            leftText = "adb: ${vm.transport.adbExecutable}" +
                (vm.statusMessage?.let { "  ·  " + Strings.t(it) } ?: ""),
            rightText = vm.selectedDevice?.displayName,
        )
    }
}

/**
 * 查找栏：浮动在日志区右上（与 VS Code 插件 webview 的查找栏同款交互）。
 * Enter/↓ 下一个、Shift+Enter/↑ 上一个；Esc 由窗口级 onPreviewKeyEvent 关闭。
 */
@Composable
private fun FindBar(
    query: String,
    countText: String,
    onQueryChange: (String) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Surface(
        color = LogColors.Panel,
        border = BorderStroke(1.dp, LogColors.ControlBorder),
        modifier = modifier.padding(top = 8.dp, end = 24.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = LogColors.Foreground,
                    fontSize = 12.sp,
                    fontFamily = MonoFont,
                ),
                cursorBrush = SolidColor(Color.White),
                modifier = Modifier
                    .width(220.dp)
                    .background(LogColors.WindowBackground)
                    .border(1.dp, LogColors.ControlBorder)
                    .onPreviewKeyEvent { event ->
                        when {
                            event.type == KeyEventType.KeyDown && event.key == Key.Enter -> {
                                if (event.isShiftPressed) onPrev() else onNext()
                                true
                            }
                            event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown -> {
                                onNext()
                                true
                            }
                            event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp -> {
                                onPrev()
                                true
                            }
                            else -> false
                        }
                    }
                    .focusRequester(focusRequester)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Text(countText, color = LogColors.ForegroundDim, fontSize = 11.sp, maxLines = 1)
            FindIconButton("↑", onPrev)
            FindIconButton("↓", onNext)
            FindIconButton("×", onClose)
        }
    }
}

/** 查找栏上的紧凑图标按钮 */
@Composable
private fun FindIconButton(glyph: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = LogColors.ForegroundDim, fontSize = 12.sp)
    }
}
