package com.logcatlens.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.logcatlens.i18n.Strings
import com.logcatlens.log.LogSearch
import com.logcatlens.model.LogEntry

/** 列宽常量（AS 同款结构：时间 | PID-TID | TAG | 包名 | 级别块 | 消息） */
private val TimeColWidth = 190.dp
private val PidTidColWidth = 95.dp
private val TagColWidth = 150.dp
private val PackageColWidth = 200.dp
private val LevelColWidth = 22.dp
private const val ColGap = 6

/** 续行缩进 = 行内边距 + 各固定列宽 + 列间距 */
private val ContinuationIndent =
    8.dp + TimeColWidth + PidTidColWidth + TagColWidth + PackageColWidth + (ColGap * 2).dp + LevelColWidth

/** 匹配 http/https 链接，排除常见中英文标点与括号 */
private val UrlPattern = Regex("https?://[^\\s<>\"'，。；！？（）【】]+", RegexOption.IGNORE_CASE)

/** 把消息中的 URL 标成蓝色下划线，并挂上可点击的 URL 注解；查找命中段套底色 */
private fun annotatedMessage(
    text: String,
    baseColor: Color,
    highlightQuery: String?,
    isCurrentFind: Boolean,
): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = baseColor, fontFamily = MonoFont)) {
        if (highlightQuery.isNullOrEmpty()) {
            appendUrls(text)
            return@withStyle
        }
        var cursor = 0
        for (range in LogSearch.ranges(text, highlightQuery)) {
            if (range.first > cursor) appendUrls(text.substring(cursor, range.first))
            appendHits(
                text.substring(range.first, range.last + 1),
                if (isCurrentFind) LogColors.SearchHighlightCurrent else LogColors.SearchHighlight,
            )
            cursor = range.last + 1
        }
        if (cursor < text.length) appendUrls(text.substring(cursor))
    }
}

/** 一段命中文本：套查找底色，段内 URL 保持链接样式与点击注解 */
private fun AnnotatedString.Builder.appendHits(segment: String, background: Color) {
    withStyle(SpanStyle(background = background, fontFamily = MonoFont)) {
        appendUrls(segment)
    }
}

private fun AnnotatedString.Builder.appendUrls(segment: String) {
    var cursor = 0
    UrlPattern.findAll(segment).forEach { match ->
        append(segment.substring(cursor, match.range.first))
        val start = length
        pushStyle(SpanStyle(color = LogColors.Link, fontFamily = MonoFont, textDecoration = TextDecoration.Underline))
        addStringAnnotation("URL", match.value, start, start + match.value.length)
        append(match.value)
        pop()
        cursor = match.range.last + 1
    }
    append(segment.substring(cursor))
}

/** 简单文本 + 查找底色（tag 列用，不处理 URL） */
private fun annotatedWithHits(
    text: String,
    baseColor: Color,
    highlightQuery: String,
    isCurrentFind: Boolean,
): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = baseColor, fontFamily = MonoFont)) {
        var cursor = 0
        for (range in LogSearch.ranges(text, highlightQuery)) {
            if (range.first > cursor) append(text.substring(cursor, range.first))
            withStyle(
                SpanStyle(
                    background = if (isCurrentFind) LogColors.SearchHighlightCurrent else LogColors.SearchHighlight,
                    fontFamily = MonoFont,
                ),
            ) {
                append(text.substring(range.first, range.last + 1))
            }
            cursor = range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

/** 用系统默认浏览器打开链接 */
private fun openInBrowser(url: String) {
    try {
        if (java.awt.Desktop.isDesktopSupported()) {
            java.awt.Desktop.getDesktop().browse(java.net.URI(url))
        }
    } catch (_: Exception) {
        // 无可用浏览器或 URL 非法时忽略
    }
}

/** 日志正文：URL 显示为蓝色下划线，点击调用浏览器；查找词命中段套底色 */
@Composable
private fun MessageText(
    text: String,
    color: Color,
    highlightQuery: String?,
    isCurrentFind: Boolean,
    modifier: Modifier = Modifier,
) {
    val annotated = remember(text, color, highlightQuery, isCurrentFind) {
        annotatedMessage(text, color, highlightQuery, isCurrentFind)
    }
    ClickableText(
        text = annotated,
        style = TextStyle(fontFamily = MonoFont, fontSize = LogFontSize, color = color),
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations("URL", offset, offset).firstOrNull()?.item?.let(::openInBrowser)
        },
    )
}

/**
 * 虚拟滚动日志列表（AS 同款结构）：仅渲染可见行；崩溃起始行高亮；支持文本选择复制。
 *
 * 跟随策略（对齐 Android Studio）：
 * - 跟随开启：新日志到货自动钉底（底部对齐）
 * - 用户上滚（任意幅度）：自动暂停跟随；期间新日志继续收集在列表尾部，视图完全静止
 * - 恢复跟随只能通过"↓ 跟随最新"按钮或"自动滚动"开关，程序不再触发任何其他自动滚动
 *
 * 查找定位：[findTarget] 非空时把当前命中行滚动到视口垂直居中并暂停跟随；
 * [highlightQuery] 非空时对 tag/message 中的命中词套底色（当前命中行用高亮色）。
 */
@Composable
fun LogList(
    entries: List<LogEntry>,
    emptyText: String,
    isAutoScrollEnabled: () -> Boolean,
    onAutoScrollChange: (Boolean) -> Unit,
    packages: Map<Int, String>,
    modifier: Modifier = Modifier,
    highlightQuery: String? = null,
    findTarget: Pair<Long, Int>? = null,
) {
    val listState = rememberLazyListState()
    val autoScroll = isAutoScrollEnabled()
    val readAutoScroll by rememberUpdatedState(isAutoScrollEnabled)
    val onAutoScrollChangeState by rememberUpdatedState(onAutoScrollChange)
    val packagesState by rememberUpdatedState(packages)
    val scrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // 列表消费了朝历史方向的手动滚动，立即暂停跟随。
                if (source == NestedScrollSource.UserInput && consumed.y > 0f && readAutoScroll()) {
                    onAutoScrollChangeState(false)
                }
                return Offset.Zero
            }
        }
    }

    // 跟随模式：批量到货钉底。scrollOffset 给大值会被钳制到最大滚动位置 → 最后一行底部对齐
    LaunchedEffect(entries.size, entries.lastOrNull()?.id, autoScroll) {
        if (readAutoScroll() && entries.isNotEmpty()) {
            listState.scrollToItem(
                entries.size - 1,
                scrollOffset = listState.layoutInfo.viewportEndOffset + 2000,
            )
        }
    }

    // 查找定位：当前命中行滚动到视口垂直居中；跳转即暂停自动跟随（对齐上滚暂停）
    LaunchedEffect(findTarget) {
        val (_, index) = findTarget ?: return@LaunchedEffect
        if (index < 0 || index >= entries.size) return@LaunchedEffect
        if (readAutoScroll()) onAutoScrollChangeState(false)
        val info = listState.layoutInfo
        val viewportH = info.viewportEndOffset - info.viewportStartOffset
        val itemH = info.visibleItemsInfo.firstOrNull()?.size ?: 0
        listState.scrollToItem(index, scrollOffset = -(viewportH - itemH) / 2)
    }

    Box(modifier.fillMaxSize()) {
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    emptyText,
                    color = LogColors.ForegroundDim,
                    fontSize = 13.sp,
                )
            }
        } else {
            SelectionContainer(Modifier.fillMaxSize()) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize().nestedScroll(scrollConnection)) {
                    // 缓冲区裁剪时按条目 ID 保留当前可见行。
                    items(entries, key = { it.id }) { entry ->
                        LogRow(
                            entry,
                            packagesState,
                            highlightQuery,
                            isCurrentFind = highlightQuery != null && entry.id == findTarget?.first,
                        )
                    }
                }
            }
        }

        // 跟随暂停时的快捷返回底部入口
        if (!autoScroll && entries.isNotEmpty()) {
            Surface(
                color = LogColors.Panel,
                border = BorderStroke(1.dp, LogColors.ControlBorder),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = 18.dp, end = 24.dp)
                    .clickable { onAutoScrollChange(true) },
            ) {
                Text(
                    Strings.t("follow.latest"),
                    color = LogColors.Foreground,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun LogRow(
    entry: LogEntry,
    packages: Map<Int, String>,
    highlightQuery: String?,
    isCurrentFind: Boolean,
) {
    val background = if (entry.isCrashStart) LogColors.CrashRowBackground else LogColors.LogBackground
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .padding(horizontal = 8.dp, vertical = 0.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (entry.isContinuation) {
            // 多行消息续行：缩进对齐到消息列（AS 同款）
            MessageText(
                text = entry.message,
                color = LogColors.messageColor(entry.level),
                highlightQuery = highlightQuery,
                isCurrentFind = isCurrentFind,
                modifier = Modifier.padding(start = ContinuationIndent),
            )
        } else {
            Text(
                entry.timeText,
                color = LogColors.ForegroundDim,
                fontFamily = MonoFont,
                fontSize = LogFontSize,
                modifier = Modifier.width(TimeColWidth),
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
            Text(
                "${entry.pid}-${entry.tid}",
                color = LogColors.ForegroundDim,
                fontFamily = MonoFont,
                fontSize = LogFontSize,
                modifier = Modifier.width(PidTidColWidth),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (highlightQuery == null) {
                Text(
                    entry.tag,
                    color = TagColor,
                    fontFamily = MonoFont,
                    fontSize = LogFontSize,
                    modifier = Modifier.width(TagColWidth),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    annotatedWithHits(entry.tag, TagColor, highlightQuery, isCurrentFind),
                    fontFamily = MonoFont,
                    fontSize = LogFontSize,
                    modifier = Modifier.width(TagColWidth),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                packages[entry.pid] ?: "",
                color = LogColors.PackageColor,
                fontFamily = MonoFont,
                fontSize = LogFontSize,
                modifier = Modifier.width(PackageColWidth),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(ColGap.dp))
            // 级别色块（字母 + 彩色背景，AS 同款）
            Box(
                modifier = Modifier
                    .width(LevelColWidth)
                    .background(LogColors.chipBackground(entry.level)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    entry.level.shortName,
                    color = LogColors.chipForeground(entry.level),
                    fontFamily = MonoFont,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 1.dp),
                )
            }
            Spacer(Modifier.width(ColGap.dp))
            MessageText(
                text = entry.message,
                color = LogColors.messageColor(entry.level),
                highlightQuery = highlightQuery,
                isCurrentFind = isCurrentFind,
            )
        }
    }
}

private val TagColor = androidx.compose.ui.graphics.Color(0xFFACB7C4)
