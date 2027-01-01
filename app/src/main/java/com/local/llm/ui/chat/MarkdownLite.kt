package com.local.llm.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed interface MdBlock {
    data class Code(val lang: String, val code: String) : MdBlock
    data class Prose(val text: String) : MdBlock
}

private fun parseBlocks(text: String): List<MdBlock> {
    val blocks = mutableListOf<MdBlock>()
    val prose = StringBuilder()
    val code = StringBuilder()
    var inCode = false
    var lang = ""
    for (line in text.split('\n')) {
        val trimmed = line.trimStart()
        if (!inCode && trimmed.startsWith("```")) {
            if (prose.isNotEmpty()) {
                blocks.add(MdBlock.Prose(prose.toString().trim('\n')))
                prose.clear()
            }
            inCode = true
            lang = trimmed.removePrefix("```").trim()
            code.clear()
        } else if (inCode && trimmed.startsWith("```")) {
            blocks.add(MdBlock.Code(lang, code.toString().trimEnd('\n')))
            inCode = false
            code.clear()
        } else if (inCode) {
            code.append(line).append('\n')
        } else {
            prose.append(line).append('\n')
        }
    }
    if (inCode) blocks.add(MdBlock.Code(lang, code.toString().trimEnd('\n')))
    if (prose.isNotEmpty()) blocks.add(MdBlock.Prose(prose.toString().trim('\n')))
    return blocks
}

private fun inline(text: String, base: Color, accent: Color, codeBg: Color): AnnotatedString =
    buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val heading = i == 0 && text.startsWith("#")
            if (heading) {
                val end = text.indexOf('\n').let { if (it < 0) text.length else it }
                val content = text.substring(0, end).trimStart('#').trim()
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, color = base)) {
                    append(content)
                }
                i = end
                continue
            }
            if (text.startsWith("**", i)) {
                val end = text.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = base)) {
                        append(text.substring(i + 2, end))
                    }
                    i = end + 2
                    continue
                }
            }
            if (text[i] == '`') {
                val end = text.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            color = accent,
                            background = codeBg
                        )
                    ) {
                        append(text.substring(i + 1, end))
                    }
                    i = end + 1
                    continue
                }
            }
            // 普通字符（含换行）
            val nextSpecial = text.indexOf("**", i + 1).let { e1 ->
                val e2 = text.indexOf('`', i + 1)
                listOf(e1, e2).filter { it > 0 }.minOrNull() ?: -1
            }
            val end = if (nextSpecial > 0) nextSpecial else text.length
            withStyle(SpanStyle(color = base)) { append(text.substring(i, end)) }
            i = end
        }
    }

@Composable
fun MarkdownContent(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    val blocks = remember(text) { parseBlocks(text) }
    val accent = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Code -> CodeBlock(block.lang, block.code)
                is MdBlock.Prose -> Text(
                    text = remember(block.text, color, accent, codeBg) {
                        inline(block.text, color, accent, codeBg)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = color
                )
            }
        }
    }
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(12.dp)
    val bg = MaterialTheme.colorScheme.surfaceContainerLowest
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg, shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                lang.ifBlank { "code" }.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { clipboard.setText(AnnotatedString(code)) },
                modifier = Modifier.padding(0.dp)
            ) {
                Icon(
                    Icons.Rounded.ContentCopy,
                    contentDescription = "复制代码",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(2.dp)
                )
            }
        }
        Text(
            text = code,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            color = MaterialTheme.colorScheme.onSurface,
            softWrap = false,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 4.dp)
        )
    }
}
