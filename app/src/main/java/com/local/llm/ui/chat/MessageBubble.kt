package com.local.llm.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.local.llm.ui.theme.DarkBubbleAssistant
import com.local.llm.ui.theme.DarkBubbleUser
import com.local.llm.ui.theme.LightBubbleAssistant
import com.local.llm.ui.theme.LightBubbleUser
import com.local.llm.util.Formatter

@Composable
fun MessageBubble(
    role: String,
    content: String,
    timestamp: Long,
    tokenEstimate: Int,
    isStreaming: Boolean,
    darkTheme: Boolean,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit
) {
    val isUser = role == "user"
    val bubbleColor: Color = when {
        isUser && darkTheme -> DarkBubbleUser
        isUser -> LightBubbleUser
        darkTheme -> DarkBubbleAssistant
        else -> LightBubbleAssistant
    }
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!isUser) {
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .height(28.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("AI", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(6.dp))
        }
        Column(
            modifier = Modifier.widthIn(max = 300.dp),
            horizontalAlignment = if (isUser) Alignment.End else Alignment.Start
        ) {
            Box(
                modifier = Modifier
                    .background(bubbleColor, shape)
                    .clickable { onCopy(content) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isStreaming && content.isEmpty()) "▌" else content + if (isStreaming) "▌" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${Formatter.clock(timestamp)} · 约 $tokenEstimate tokens",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isStreaming) {
                    IconButton(onClick = { onCopy(content) }, modifier = Modifier.height(24.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "复制",
                            modifier = Modifier.height(14.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.height(24.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "删除",
                            modifier = Modifier.height(14.dp))
                    }
                }
            }
        }
    }
}
