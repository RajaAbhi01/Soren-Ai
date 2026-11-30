package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SorenDisplayFamily

private sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class BulletList(val items: List<ListItemEntry>) : MarkdownBlock
    data class NumberedList(val items: List<NumberedItemEntry>) : MarkdownBlock
    data class Blockquote(val lines: List<String>) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Code(val language: String, val code: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

private data class ListItemEntry(val indentLevel: Int, val text: String)
private data class NumberedItemEntry(val number: String, val text: String)

/**
 * ChatGPT-grade Rich-Text & Markdown Engine for Soren Ai.
 *
 * Supports both completed responses and live streaming (`isStreaming = true`) with zero
 * raw `**`, `###`, or half-typed `[links](https` flashing on screen.
 *
 * Renders:
 * - Distinct Bold Headings (`#`, `##`, `###` at 17sp–20sp) with clean breathing room
 * - True Bold & Italic emphasis (`**bold**`, `*italic*`) in high-contrast ink
 * - Tinted inline code / highlight badges (`` `tag` ``)
 * - Indented bullet & numbered lists, vertical-accent blockquotes (`>`),
 *   horizontally scrollable Markdown tables, horizontal dividers, and copyable code blocks.
 */
@Composable
fun MarkdownMessageText(
    markdown: String,
    modifier: Modifier = Modifier,
    isStreaming: Boolean = false
) {
    val prepared = remember(markdown, isStreaming) {
        if (isStreaming) sanitizeStreamingMarkdown(markdown) else markdown
    }
    val blocks = remember(prepared) { parseMarkdownBlocks(prepared) }
    val clipboard = LocalClipboardManager.current

    val primaryColor = MaterialTheme.colorScheme.primary
    val onBackground = MaterialTheme.colorScheme.onBackground
    val badgeBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    val badgeInk = MaterialTheme.colorScheme.onPrimaryContainer

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val headingStyle = when (block.level) {
                        1 -> MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = SorenDisplayFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            letterSpacing = (-0.35).sp
                        )
                        2 -> MaterialTheme.typography.titleLarge.copy(
                            fontFamily = SorenDisplayFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            lineHeight = 24.sp,
                            letterSpacing = (-0.25).sp
                        )
                        else -> MaterialTheme.typography.titleMedium.copy(
                            fontFamily = SorenDisplayFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            lineHeight = 23.sp,
                            letterSpacing = (-0.15).sp
                        )
                    }
                    val styledHeading = remember(block.text, badgeBg, badgeInk, primaryColor, onBackground) {
                        formatInlineMarkdown(
                            text = block.text,
                            badgeBackground = badgeBg,
                            badgeInk = badgeInk,
                            accentColor = primaryColor,
                            boldInk = onBackground
                        )
                    }
                    Text(
                        text = styledHeading,
                        style = headingStyle,
                        color = onBackground,
                        modifier = Modifier.padding(top = 4.dp, bottom = 1.dp)
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val styled = remember(block.text, badgeBg, badgeInk, primaryColor, onBackground) {
                        formatInlineMarkdown(
                            text = block.text,
                            badgeBackground = badgeBg,
                            badgeInk = badgeInk,
                            accentColor = primaryColor,
                            boldInk = onBackground
                        )
                    }
                    Text(
                        text = styled,
                        style = MaterialTheme.typography.bodyLarge,
                        color = onBackground
                    )
                }

                is MarkdownBlock.BulletList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        block.items.forEach { item ->
                            val startPad = (item.indentLevel.coerceIn(0, 2) * 14).dp
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = startPad),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (item.indentLevel == 0) "•" else "◦",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                    color = primaryColor,
                                    modifier = Modifier.padding(top = 0.dp)
                                )
                                val styled = remember(item.text, badgeBg, badgeInk, primaryColor, onBackground) {
                                    formatInlineMarkdown(
                                        text = item.text,
                                        badgeBackground = badgeBg,
                                        badgeInk = badgeInk,
                                        accentColor = primaryColor,
                                        boldInk = onBackground
                                    )
                                }
                                Text(
                                    text = styled,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = onBackground,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.NumberedList -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        block.items.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${item.number}.",
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                    color = primaryColor,
                                    modifier = Modifier.widthIn(min = 20.dp)
                                )
                                val styled = remember(item.text, badgeBg, badgeInk, primaryColor, onBackground) {
                                    formatInlineMarkdown(
                                        text = item.text,
                                        badgeBackground = badgeBg,
                                        badgeInk = badgeInk,
                                        accentColor = primaryColor,
                                        boldInk = onBackground
                                    )
                                }
                                Text(
                                    text = styled,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = onBackground,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.Blockquote -> {
                    val quoteBody = block.lines.joinToString("\n")
                    val styled = remember(quoteBody, badgeBg, badgeInk, primaryColor, onBackground) {
                        formatInlineMarkdown(
                            text = quoteBody,
                            badgeBackground = badgeBg,
                            badgeInk = badgeInk,
                            accentColor = primaryColor,
                            boldInk = onBackground
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.5.dp)
                                .fillMaxHeight()
                                .background(primaryColor)
                        )
                        Text(
                            text = styled,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontStyle = FontStyle.Italic,
                                lineHeight = 21.5.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    MarkdownTableView(
                        headers = block.headers,
                        rows = block.rows,
                        badgeBg = badgeBg,
                        badgeInk = badgeInk,
                        accentColor = primaryColor,
                        boldInk = onBackground
                    )
                }

                is MarkdownBlock.Divider -> {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                is MarkdownBlock.Code -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(12.dp)
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = block.language.ifBlank { "code" },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(block.code)) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContentCopy,
                                    contentDescription = "Copy code snippet",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableView(
    headers: List<String>,
    rows: List<List<String>>,
    badgeBg: Color,
    badgeInk: Color,
    accentColor: Color,
    boldInk: Color
) {
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
    ) {
        Column {
            // Header row
            Row(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(vertical = 9.dp, horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                for (c in 0 until colCount) {
                    val cellText = headers.getOrElse(c) { "" }
                    val styled = remember(cellText, badgeBg, badgeInk, accentColor, boldInk) {
                        formatInlineMarkdown(cellText, badgeBg, badgeInk, accentColor, boldInk)
                    }
                    Text(
                        text = styled,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        ),
                        color = boldInk,
                        modifier = Modifier
                            .widthIn(min = 96.dp, max = 210.dp)
                            .padding(horizontal = 4.dp)
                    )
                }
            }

            rows.forEachIndexed { rowIndex, row ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .background(
                            if (rowIndex % 2 == 1) MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.surface
                        )
                        .padding(vertical = 8.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for (c in 0 until colCount) {
                        val cellText = row.getOrElse(c) { "" }
                        val styled = remember(cellText, badgeBg, badgeInk, accentColor, boldInk) {
                            formatInlineMarkdown(cellText, badgeBg, badgeInk, accentColor, boldInk)
                        }
                        Text(
                            text = styled,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .widthIn(min = 96.dp, max = 210.dp)
                                .padding(horizontal = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Cleans half-typed Markdown syntax during live token streaming so raw `**`, `###`,
 * inline backticks, or half-typed `[links](https...` never flash on screen.
 */
internal fun sanitizeStreamingMarkdown(raw: String): String {
    if (raw.isEmpty()) return raw

    // Leave content inside an open fenced code block untouched beyond the opening fence
    val fenceCount = Regex("(?m)^\\s*```").findAll(raw).count()
    if (fenceCount % 2 == 1) {
        return raw
    }

    var text = raw

    // 1. Strip dangling incomplete heading hashes at the very end (e.g., "\n###" or "\n## ")
    text = text.replace(Regex("(?m)^#{1,6}\\s*$"), "")

    // 2. Replace half-typed trailing markdown link `[Label](https://...` (no closing ')') with `Label`
    text = text.replace(Regex("\\[([^\\]\\n]+)]\\([^)\\n]*$"), "$1")
    // Also hide dangling `[Label` at the very end if followed by `](` next
    text = text.replace(Regex("\\[([^\\]\\n]{1,40})$"), "$1")

    // 3. Balance dangling unclosed `**`, `*`, or `` ` `` on the final active line
    val lastNewline = text.lastIndexOf('\n')
    val prefix = if (lastNewline >= 0) text.substring(0, lastNewline + 1) else ""
    var lastLine = if (lastNewline >= 0) text.substring(lastNewline + 1) else text

    // Remove a bare trailing `**` or `*` or `` ` `` before text is typed
    lastLine = lastLine.replace(Regex("(\\*\\*|\\*|`)+$")) { match ->
        // Keep closing marker if there's an odd number of opening markers before it
        val before = lastLine.substring(0, match.range.first)
        val token = match.value
        when {
            token == "**" && countOccurrences(before, "**") % 2 == 1 -> "**"
            token == "`" && before.count { it == '`' } % 2 == 1 -> "`"
            else -> ""
        }
    }

    // Auto-close unclosed `**` on the streaming line so text appears smoothly bold immediately
    if (countOccurrences(lastLine, "**") % 2 == 1) {
        lastLine += "**"
    }
    if (lastLine.count { it == '`' } % 2 == 1) {
        lastLine += "`"
    }

    return prefix + lastLine
}

private fun countOccurrences(haystack: String, needle: String): Int {
    var count = 0
    var idx = 0
    while (true) {
        val found = haystack.indexOf(needle, idx)
        if (found == -1) break
        count++
        idx = found + needle.length
    }
    return count
}

private val numberedItemRegex = Regex("^(\\d{1,3})[.)]\\s+(.+)$")
private val bulletItemRegex = Regex("^(\\s*)[-*•]\\s+(.+)$")
private val tableSeparatorRegex = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?$")
private val horizontalRuleRegex = Regex("^\\s*(?:---+|\\*\\*\\*+|___+)\\s*$")

private fun parseMarkdownBlocks(input: String): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    val lines = input.lines()
    val paragraphBuffer = mutableListOf<String>()

    fun flushParagraph() {
        val joined = paragraphBuffer.joinToString("\n").trim()
        if (joined.isNotEmpty()) {
            result.add(MarkdownBlock.Paragraph(joined))
        }
        paragraphBuffer.clear()
    }

    var idx = 0
    while (idx < lines.size) {
        val line = lines[idx]
        val trimmed = line.trim()

        // Blank line flushes active paragraph
        if (trimmed.isEmpty()) {
            flushParagraph()
            idx++
            continue
        }

        // Fenced code block
        if (trimmed.startsWith("```")) {
            flushParagraph()
            val lang = trimmed.removePrefix("```").trim()
            val codeLines = mutableListOf<String>()
            idx++
            while (idx < lines.size && !lines[idx].trimStart().startsWith("```")) {
                codeLines.add(lines[idx])
                idx++
            }
            if (idx < lines.size) idx++ // consume closing ```
            result.add(MarkdownBlock.Code(lang, codeLines.joinToString("\n").trimEnd()))
            continue
        }

        // Horizontal divider
        if (horizontalRuleRegex.matches(trimmed)) {
            flushParagraph()
            result.add(MarkdownBlock.Divider)
            idx++
            continue
        }

        // Headings (#, ##, ###)
        val headingMatch = Regex("^(#{1,4})\\s+(.+)$").matchEntire(trimmed)
        if (headingMatch != null) {
            flushParagraph()
            val level = headingMatch.groupValues[1].length.coerceIn(1, 3)
            result.add(MarkdownBlock.Heading(level, headingMatch.groupValues[2].trim()))
            idx++
            continue
        }

        // Markdown Table (header line + separator line)
        if (trimmed.contains('|') && idx + 1 < lines.size && tableSeparatorRegex.matches(lines[idx + 1].trim())) {
            flushParagraph()
            val headers = splitTableRow(trimmed)
            idx += 2 // skip header + separator
            val rows = mutableListOf<List<String>>()
            while (idx < lines.size) {
                val rowTrimmed = lines[idx].trim()
                if (rowTrimmed.isEmpty() || !rowTrimmed.contains('|')) break
                rows.add(splitTableRow(rowTrimmed))
                idx++
            }
            if (headers.isNotEmpty()) {
                result.add(MarkdownBlock.Table(headers, rows))
            }
            continue
        }

        // Blockquote (`> ...`)
        if (trimmed.startsWith(">")) {
            flushParagraph()
            val quoteLines = mutableListOf<String>()
            while (idx < lines.size && lines[idx].trimStart().startsWith(">")) {
                quoteLines.add(lines[idx].trimStart().removePrefix(">").trimStart())
                idx++
            }
            result.add(MarkdownBlock.Blockquote(quoteLines))
            continue
        }

        // Bullet list
        val firstBullet = bulletItemRegex.matchEntire(line)
        if (firstBullet != null) {
            flushParagraph()
            val items = mutableListOf<ListItemEntry>()
            while (idx < lines.size) {
                val m = bulletItemRegex.matchEntire(lines[idx]) ?: break
                val indent = (m.groupValues[1].length / 2).coerceIn(0, 2)
                items.add(ListItemEntry(indent, m.groupValues[2].trim()))
                idx++
            }
            result.add(MarkdownBlock.BulletList(items))
            continue
        }

        // Numbered list
        val firstNumbered = numberedItemRegex.matchEntire(trimmed)
        if (firstNumbered != null) {
            flushParagraph()
            val items = mutableListOf<NumberedItemEntry>()
            while (idx < lines.size) {
                val m = numberedItemRegex.matchEntire(lines[idx].trim()) ?: break
                items.add(NumberedItemEntry(m.groupValues[1], m.groupValues[2].trim()))
                idx++
            }
            result.add(MarkdownBlock.NumberedList(items))
            continue
        }

        // Normal paragraph line
        paragraphBuffer.add(line)
        idx++
    }

    flushParagraph()
    return result
}

private fun splitTableRow(line: String): List<String> {
    return line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split('|')
        .map { it.trim() }
}

private fun formatInlineMarkdown(
    text: String,
    badgeBackground: Color,
    badgeInk: Color,
    accentColor: Color,
    boldInk: Color
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        when {
            // Markdown clickable link: [Title](https://...)
            text[i] == '[' -> {
                val closeBracket = text.indexOf(']', i + 1)
                val openParen = if (closeBracket != -1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                    closeBracket + 1
                } else -1
                val closeParen = if (openParen != -1) text.indexOf(')', openParen + 1) else -1
                if (closeBracket != -1 && openParen != -1 && closeParen != -1) {
                    val label = text.substring(i + 1, closeBracket)
                    val url = text.substring(openParen + 1, closeParen).trim()
                    if (label.isNotBlank() && (url.startsWith("https://") || url.startsWith("http://"))) {
                        val spanStart = length
                        append(label)
                        addLink(
                            url = LinkAnnotation.Url(
                                url = url,
                                styles = TextLinkStyles(
                                    style = SpanStyle(
                                        color = accentColor,
                                        fontWeight = FontWeight.Bold,
                                        textDecoration = TextDecoration.Underline
                                    )
                                )
                            ),
                            start = spanStart,
                            end = length
                        )
                        i = closeParen + 1
                    } else {
                        append(text[i])
                        i++
                    }
                } else {
                    append(text[i])
                    i++
                }
            }

            // Bold + Italic: ***text***
            text.startsWith("***", i) -> {
                val end = text.indexOf("***", i + 3)
                if (end != -1 && end > i + 3) {
                    val inner = text.substring(i + 3, end)
                    val spanStart = length
                    append(inner)
                    addStyle(
                        SpanStyle(
                            fontWeight = FontWeight.Bold,
                            fontStyle = FontStyle.Italic,
                            color = boldInk
                        ),
                        spanStart,
                        length
                    )
                    i = end + 3
                } else {
                    append(text[i])
                    i++
                }
            }

            // Bold: **text** or __text__
            text.startsWith("**", i) || text.startsWith("__", i) -> {
                val marker = text.substring(i, i + 2)
                val end = text.indexOf(marker, i + 2)
                if (end != -1 && end > i + 2) {
                    val boldText = text.substring(i + 2, end)
                    val spanStart = length
                    append(boldText)
                    addStyle(
                        SpanStyle(
                            fontWeight = FontWeight.Bold,
                            color = boldInk
                        ),
                        spanStart,
                        length
                    )
                    i = end + 2
                } else {
                    // Suppress stray dangling `**`
                    i += 2
                }
            }

            // Inline highlight badge / code: `tag`
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end != -1 && end > i + 1) {
                    val codeText = text.substring(i + 1, end)
                    val spanStart = length
                    append("\u00A0$codeText\u00A0")
                    addStyle(
                        SpanStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = badgeInk,
                            background = badgeBackground
                        ),
                        spanStart,
                        length
                    )
                    i = end + 1
                } else {
                    i++
                }
            }

            // Italic: *text*
            text[i] == '*' && !text.startsWith("**", i) -> {
                val end = text.indexOf('*', i + 1)
                if (end != -1 && end > i + 1 && text[i + 1] != ' ') {
                    val italicText = text.substring(i + 1, end)
                    val spanStart = length
                    append(italicText)
                    addStyle(SpanStyle(fontStyle = FontStyle.Italic), spanStart, length)
                    i = end + 1
                } else {
                    append(text[i])
                    i++
                }
            }

            else -> {
                append(text[i])
                i++
            }
        }
    }
}
