package com.local.llm.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.local.llm.ui.theme.BrandGradient
import com.local.llm.ui.theme.SparkGradient
import com.local.llm.util.Formatter
import java.util.Locale

private val THINK_PAIRS = listOf(
    "<think>" to "</think>",
    "<thinking>" to "</thinking>",
    "[think]" to "[/think]"
)

/** 把模型输出拆成「思考过程」与「最终回答」。 */
data class ParsedContent(val thinking: String, val answer: String)

fun parseThinking(raw: String): ParsedContent {
    val text = raw
    for ((open, close) in THINK_PAIRS) {
        val start = text.indexOf(open, ignoreCase = true)
        val closeIdx = text.indexOf(close, ignoreCase = true)
        if (start >= 0) {
            val bodyStart = start + open.length
            return if (closeIdx >= bodyStart) {
                ParsedContent(
                    thinking = text.substring(bodyStart, closeIdx).trim(),
                    answer = text.substring(closeIdx + close.length).trimStart('\n')
                )
            } else {
                // 仍在思考中，尚未出现结束标记
                ParsedContent(thinking = text.substring(bodyStart).trim(), answer = "")
            }
        }
        if (closeIdx > 0) {
            // 某些模板只输出结束标记，或开头被截断
            return ParsedContent(
                thinking = text.substring(0, closeIdx).trim(),
                answer = text.substring(closeIdx + close.length).trimStart('\n')
            )
        }
    }
    return ParsedContent(thinking = "", answer = text)
}

@Composable
fun MessageBubble(
    role: String,
    content: String,
    timestamp: Long,
    tokenEstimate: Int,
    isStreaming: Boolean,
    stats: GenerationStats? = null,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit
) {
    if (role == "user") {
        UserBubble(content, timestamp, onCopy)
    } else {
        AssistantBubble(
            content = content,
            timestamp = timestamp,
            tokenEstimate = tokenEstimate,
            isStreaming = isStreaming,
            stats = stats,
            onCopy = onCopy,
            onDelete = onDelete
        )
    }
}

@Composable
private fun UserBubble(content: String, timestamp: Long, onCopy: (String) -> Unit) {
    val shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 312.dp)
                .clip(shape)
                .background(Brush.linearGradient(BrandGradient))
                .clickable { onCopy(content) }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = content,
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            Formatter.clock(timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 4.dp)
        )
    }
}

@Composable
private fun AssistantBubble(
    content: String,
    timestamp: Long,
    tokenEstimate: Int,
    isStreaming: Boolean,
    stats: GenerationStats?,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit
) {
    val parsed = remember(content) { parseThinking(content) }
    val thinking = parsed.thinking
    val answer = parsed.answer
    val thinkingNow = isStreaming && thinking.isNotEmpty() && answer.isEmpty()
    var expanded by remember(content) { mutableStateOf(thinkingNow) }
    LaunchedEffect(isStreaming) {
        if (!isStreaming) expanded = false
    }

    val bubbleShape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Start
    ) {
        // 头像
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(SparkGradient)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "LocalLLM",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (isStreaming) "正在生成…" else Formatter.clock(timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(5.dp))

            // 思考过程折叠块
            if (thinking.isNotEmpty()) {
                ThinkingBlock(
                    thinking = thinking,
                    streaming = thinkingNow,
                    expanded = expanded,
                    onToggle = { expanded = !expanded }
                )
                Spacer(Modifier.height(6.dp))
            }

            // 最终回答
            Surface(
                shape = bubbleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().animateContentSize()
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)) {
                    when {
                        answer.isNotEmpty() -> {
                            if (isStreaming) {
                                Text(
                                    text = answer + "▍",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                MarkdownContent(answer)
                            }
                        }
                        thinkingNow -> {
                            Text(
                                "思考中…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        isStreaming -> {
                            Text(
                                "正在组织回答…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        else -> {
                            Text(
                                "（空回复）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (stats != null && stats.tokenCount > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            buildString {
                                append(String.format(Locale.US, "%.1f tok/s", stats.speed))
                                append(" · ")
                                append(stats.tokenCount)
                                append(" tokens")
                                if (stats.firstTokenMs > 0) {
                                    append(" · 首字 ")
                                    append(String.format(Locale.US, "%.1fs", stats.firstTokenMs / 1000f))
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (!isStreaming) {
                    Text(
                        "约 $tokenEstimate tokens",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.weight(1f))
                if (!isStreaming) {
                    IconButton(onClick = { onCopy(content) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "复制",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingBlock(
    thinking: String,
    streaming: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .animateContentSize()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.Psychology,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (streaming) "思考过程 · 思考中…" else "思考过程 · ${thinking.length} 字",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Icon(
                if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = thinking,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, lineHeight = 19.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
