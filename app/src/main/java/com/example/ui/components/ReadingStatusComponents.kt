package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.ReadingStatus

fun ReadingStatus.icon(): ImageVector = when (this) {
    ReadingStatus.READING -> Icons.Default.MenuBook
    ReadingStatus.COMPLETED -> Icons.Default.CheckCircle
    ReadingStatus.DROPPED -> Icons.Default.PauseCircle
}

/** Cor de destaque do status usando apenas o esquema de cores do tema. */
@Composable
fun ReadingStatus.accentColor(): Color = when (this) {
    ReadingStatus.READING -> MaterialTheme.colorScheme.secondary
    ReadingStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
    ReadingStatus.DROPPED -> MaterialTheme.colorScheme.error
}

/**
 * Pílula compacta (30dp) com ícone + status atual. Abre menu com as 3 opções.
 * Quando [current] é nulo (obra fora da biblioteca) mostra "Status de leitura".
 */
@Composable
fun ReadingStatusPill(
    current: ReadingStatus?,
    onSelect: (ReadingStatus) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val accent = current?.accentColor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Box(modifier = modifier) {
            Surface(
                onClick = { expanded = true },
                modifier = Modifier
                    .height(30.dp)
                    .testTag("detail_reading_status_pill"),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = (current ?: ReadingStatus.READING).icon(),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = current?.label ?: "Status de leitura",
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                ReadingStatus.entries.forEach { status ->
                    DropdownMenuItem(
                        text = { Text(status.label) },
                        leadingIcon = {
                            Icon(status.icon(), contentDescription = null, tint = status.accentColor(), modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            if (status == current) {
                                Icon(Icons.Default.Check, contentDescription = "Selecionado", modifier = Modifier.size(16.dp))
                            } else {
                                Spacer(Modifier.width(16.dp))
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(status)
                        },
                        modifier = Modifier.testTag("reading_status_option_${status.name}")
                    )
                }
            }
        }
    }
}

/** Selo discreto de status para cards da biblioteca (ícone pequeno em círculo). */
@Composable
fun ReadingStatusBadge(status: ReadingStatus, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.size(20.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, status.accentColor().copy(alpha = 0.8f))
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = status.icon(),
                contentDescription = status.label,
                tint = status.accentColor(),
                modifier = Modifier.size(13.dp)
            )
        }
    }
}
