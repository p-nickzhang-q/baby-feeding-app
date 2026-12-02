package com.xiaoya.journal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun QuickRecordActions(sleeping: Boolean, open: (Kind) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Kind.entries.forEach { kind ->
            val label = when (kind) {
                Kind.MEAL -> "记喂奶"
                Kind.SLEEP -> if (sleeping) "睡眠中" else "记睡眠"
                Kind.DIAPER -> "换尿布"
                Kind.PUMP -> "记吸奶"
            }
            OutlinedButton(
                onClick = { open(kind) },
                modifier = Modifier.weight(1f).heightIn(min = 64.dp),
                shape = controlShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface, containerColor = colors.surface),
                border = BorderStroke(1.dp, colors.outline),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LineIcon(kind.iconRes, size = 24.dp, tint = colors.primary)
                    Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
