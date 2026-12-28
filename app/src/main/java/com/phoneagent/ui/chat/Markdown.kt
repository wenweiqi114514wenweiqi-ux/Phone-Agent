package com.phoneagent.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Markdown 渲染（从 ChatScreen 拆出，减小单文件体积）：
 * 段落 / 代码块 / 表格 / 行内加粗与代码。解析结果由调用方 remember。
 */
internal sealed class MdSegment {
    data class Text(val content: String) : MdSegment()
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdSegment()
    data class Code(val lang: String, val code: String) : MdSegment()
}

internal fun isTableSeparator(line: String): Boolean {
    val t = line.trim()
    if (!t.contains('|')) return false
    val cells = splitTableRow(t)
    return cells.isNotEmpty() && cells.all { cell ->
        cell.matches(Regex("^:?-{1,}:?$"))
    }
}

/**
 * 拆表格行：保留 `\|` 和行内代码里的竖线，避免把一列拆成两列。
 * 头尾的装饰性竖线不算单元格。
 */
internal fun splitTableRow(line: String): List<String> {
    val t = line.trim().removePrefix("|").removeSuffix("|")
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var inCode = false
    var escaped = false
    t.forEach { ch ->
        when {
            escaped -> {
                cell.append(ch)
                escaped = false
            }
            ch == '\\' -> escaped = true
            ch == '`' -> {
                inCode = !inCode
                cell.append(ch)
            }
            ch == '|' && !inCode -> {
                cells += cell.toString().trim()
                cell.clear()
            }
            else -> cell.append(ch)
        }
    }
    cells += cell.toString().trim()
    return cells
}

internal fun splitMarkdown(text: String): List<MdSegment> {
    val lines = text.lines()
    val segments = mutableListOf<MdSegment>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]

        // 代码块 ``` 包裹
        if (line.trimStart().startsWith("```")) {
            val lang = line.trim().removePrefix("```").trim()
            val code = StringBuilder()
            var j = i + 1
            while (j < lines.size && !lines[j].trimStart().startsWith("```")) {
                if (code.isNotEmpty()) code.append('\n')
                code.append(lines[j])
                j++
            }
            segments += MdSegment.Code(lang, code.toString())
            i = if (j < lines.size) j + 1 else j
            continue
        }

        // 表格
        if (line.contains('|') && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
            val header = splitTableRow(line)
            val rows = mutableListOf<List<String>>()
            var j = i + 2
            while (j < lines.size) {
                val dataLine = lines[j].trim()
                if (dataLine.isBlank() || !(dataLine.startsWith("|") || dataLine.contains('|'))) break
                rows += splitTableRow(dataLine)
                j++
            }
            // 表头+分隔线已经成形就切表格：流式阶段不会先吐一屏 `| --- |`，
            // 空行数的表格只渲染表头，后续文字照常继续。
            segments += MdSegment.Table(header, rows)
            i = j
            continue
        }

        // 普通文本段（直到下一个表格/代码块）
        val buf = StringBuilder(line)
        var k = i + 1
        while (k < lines.size) {
            if (lines[k].trimStart().startsWith("```")) break
            if (lines[k].contains('|') && k + 1 < lines.size && isTableSeparator(lines[k + 1])) break
            buf.append('\n').append(lines[k])
            k++
        }
        segments += MdSegment.Text(buf.toString())
        i = k
    }
    return segments
}

@Composable
internal fun MarkdownContent(text: String, radius: Int) {
    // 自己带 Column：外层可能被 SelectionContainer 包成 Box，
    // 直接往父容器吐子节点会让段落/代码块叠在一起。
    // 解析结果按文本记忆：状态变化触发的重组不再反复解析整段 Markdown。
    val segments = remember(text) { splitMarkdown(text) }
    Column(modifier = Modifier.fillMaxWidth()) {
        segments.forEach { seg ->
            when (seg) {
                is MdSegment.Text -> if (seg.content.isNotBlank()) {
                    val rendered = remember(seg.content) { renderMarkdown(seg.content) }
                    Text(
                        text = rendered,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is MdSegment.Table -> MarkdownTable(seg, radius)
                is MdSegment.Code -> MarkdownCode(seg, radius)
            }
        }
    }
}

/** 代码块：实色面板 + 细边框，语言栏与代码分开，避免和正文糊在一起。 */
@Composable
private fun MarkdownCode(code: MdSegment.Code, radius: Int) {
    val ctx = LocalContext.current
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(radius.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = code.lang.ifBlank { "代码" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "复制",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable {
                            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("code", code.code))
                            android.widget.Toast.makeText(ctx, "已复制代码", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        .padding(vertical = 2.dp, horizontal = 4.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(
                text = code.code,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(14.dp),
            )
        }
    }
}

/** 表格：整体圆角包裹，单元格细线分隔。 */
@Composable
private fun MarkdownTable(table: MdSegment.Table, radius: Int) {
    val cols = maxOf(table.header.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (cols == 0) return
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(radius.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    ) {
        Column {
            Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
                (0 until cols).forEach { c ->
                    Text(
                        text = renderInlineAnnotated(table.header.getOrNull(c) ?: ""),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            table.rows.forEachIndexed { index, row ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    (0 until cols).forEach { c ->
                        Text(
                            text = renderInlineAnnotated(row.getOrNull(c) ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 7.dp),
                        )
                    }
                }
                // 最后一行下面不再留一条悬空的分隔线
                if (index < table.rows.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

private fun renderInlineAnnotated(text: String): AnnotatedString =
    buildAnnotatedString { renderInline(text) }

private fun renderMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    text.lines().forEachIndexed { idx, line ->
        if (idx > 0) append("\n")
        when {
            line.startsWith("### ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(line.removePrefix("### "))
            }
            line.startsWith("## ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(line.removePrefix("## "))
            }
            line.startsWith("# ") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(line.removePrefix("# "))
            }
            line.startsWith("- ") || line.startsWith("* ") -> {
                append("• ")
                renderInline(line.removePrefix("- ").removePrefix("* "))
            }
            else -> renderInline(line)
        }
    }
}

private fun AnnotatedString.Builder.renderInline(line: String) {
    var remaining = line
    while (remaining.isNotEmpty()) {
        val boldStart = remaining.indexOf("**")
        val codeStart = remaining.indexOf('`')
        val next = listOfNotNull(
            boldStart.takeIf { it >= 0 }?.let { "bold" to it },
            codeStart.takeIf { it >= 0 }?.let { "code" to it },
        ).minByOrNull { it.second }
        if (next == null) {
            append(remaining)
            break
        }
        val (type, start) = next
        append(remaining.substring(0, start))
        when (type) {
            "bold" -> {
                val end = remaining.indexOf("**", start + 2)
                if (end >= 0) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                        append(remaining.substring(start + 2, end))
                    }
                    remaining = remaining.substring(end + 2)
                } else {
                    // 没配对的 ** 说明是半截语法，别把星号本身留给用户看
                    append(remaining.substring(start + 2))
                    break
                }
            }
            else -> {
                val end = remaining.indexOf('`', start + 1)
                if (end >= 0) {
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) {
                        append(remaining.substring(start + 1, end))
                    }
                    remaining = remaining.substring(end + 1)
                } else {
                    // 同理：没闭合的行内代码只保留正文，不显示反引号
                    append(remaining.substring(start + 1))
                    break
                }
            }
        }
    }
}
