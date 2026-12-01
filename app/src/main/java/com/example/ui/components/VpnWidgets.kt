package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.VpnConnectionState
import com.example.ui.theme.JetBrainsMonoFamily
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VpnPowerShieldButton(
    state: VpnConnectionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val errorColor = MaterialTheme.colorScheme.error
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val outlineColor = MaterialTheme.colorScheme.outline

    val activeAccent by animateColorAsState(
        targetValue = when (state) {
            VpnConnectionState.CONNECTED -> primaryColor
            VpnConnectionState.CONNECTING -> secondaryColor
            VpnConnectionState.ERROR -> errorColor
            VpnConnectionState.DISCONNECTED -> outlineColor
        },
        animationSpec = tween(350),
        label = "accentColor"
    )

    val buttonScale by animateFloatAsState(
        targetValue = if (state == VpnConnectionState.CONNECTING) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.6f),
        label = "buttonScale"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (state == VpnConnectionState.CONNECTING) 1100 else 2200,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseProgress"
    )

    val sweepAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweepAngle"
    )

    val actionDescription = when (state) {
        VpnConnectionState.CONNECTED -> stringResource(R.string.btn_disconnect)
        VpnConnectionState.CONNECTING -> stringResource(R.string.btn_connecting)
        else -> stringResource(R.string.btn_connect)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(216.dp)
    ) {
        // Animated Radar / Shield Pulse Canvas
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.34f
            val maxRadius = size.minDimension * 0.49f

            if (state == VpnConnectionState.CONNECTED || state == VpnConnectionState.CONNECTING) {
                val r1 = baseRadius + (maxRadius - baseRadius) * pulseProgress
                val a1 = (1f - pulseProgress) * 0.45f
                drawCircle(
                    color = activeAccent.copy(alpha = a1),
                    radius = r1,
                    center = center,
                    style = Stroke(width = 3.dp.toPx())
                )

                val p2 = (pulseProgress + 0.5f) % 1f
                val r2 = baseRadius + (maxRadius - baseRadius) * p2
                val a2 = (1f - p2) * 0.32f
                drawCircle(
                    color = activeAccent.copy(alpha = a2),
                    radius = r2,
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Outer ring
            drawCircle(
                color = activeAccent.copy(alpha = if (state == VpnConnectionState.CONNECTED) 0.55f else 0.25f),
                radius = baseRadius + 10.dp.toPx(),
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )

            // Rotating arc while connecting
            if (state == VpnConnectionState.CONNECTING) {
                drawArc(
                    color = secondaryColor,
                    startAngle = sweepAngle,
                    sweepAngle = 110f,
                    useCenter = false,
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                )
            }
        }

        // Core Interactive Circular Button
        val bgBrush = when (state) {
            VpnConnectionState.CONNECTED -> Brush.radialGradient(
                colors = listOf(
                    primaryColor.copy(alpha = 0.26f),
                    surfaceHigh
                )
            )
            VpnConnectionState.CONNECTING -> Brush.radialGradient(
                colors = listOf(
                    secondaryColor.copy(alpha = 0.22f),
                    surfaceHigh
                )
            )
            else -> Brush.radialGradient(
                colors = listOf(
                    surfaceHigh,
                    MaterialTheme.colorScheme.surface
                )
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(144.dp)
                .scale(buttonScale)
                .clip(CircleShape)
                .background(bgBrush)
                .border(
                    width = 2.5.dp,
                    color = activeAccent.copy(alpha = if (state == VpnConnectionState.DISCONNECTED) 0.5f else 0.95f),
                    shape = CircleShape
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true, color = activeAccent),
                    role = Role.Button,
                    onClick = onClick
                )
                .semantics { contentDescription = actionDescription }
                .testTag("vpn_power_button")
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = when (state) {
                        VpnConnectionState.CONNECTED -> Icons.Filled.Shield
                        VpnConnectionState.CONNECTING -> Icons.Filled.Bolt
                        else -> Icons.Filled.PowerSettingsNew
                    },
                    contentDescription = null,
                    tint = if (state == VpnConnectionState.DISCONNECTED) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        activeAccent
                    },
                    modifier = Modifier.size(46.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (state) {
                        VpnConnectionState.CONNECTED -> "CONNECTED"
                        VpnConnectionState.CONNECTING -> "TUNNELING"
                        VpnConnectionState.ERROR -> "RETRY"
                        VpnConnectionState.DISCONNECTED -> "CONNECT"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (state == VpnConnectionState.DISCONNECTED) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            activeAccent
                        }
                    )
                )
            }
        }
    }
}

@Composable
fun LatencySparklineCard(
    latencies: List<Long>,
    lastLatencyMs: Long,
    modifier: Modifier = Modifier
) {
    val lineColor = MaterialTheme.colorScheme.secondary
    val fillTop = MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)
    val fillBottom = Color.Transparent

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(20.dp)
            )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_latency_graph),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = if (lastLatencyMs > 0L) "$lastLatencyMs ms" else "-- ms",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (latencies.size < 2) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    Text(
                        text = "รอข้อมูลแพ็กเก็ตจริงจากอุโมงค์…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                ) {
                    val maxVal = (latencies.maxOrNull() ?: 100L).coerceAtLeast(40L).toFloat()
                    val stepX = size.width / (latencies.size - 1).coerceAtLeast(1)
                    val linePath = Path()
                    val fillPath = Path()

                    latencies.forEachIndexed { index, value ->
                        val x = index * stepX
                        val normY = 1f - (value.toFloat() / maxVal).coerceIn(0.05f, 0.95f)
                        val y = normY * (size.height - 8.dp.toPx()) + 4.dp.toPx()
                        if (index == 0) {
                            linePath.moveTo(x, y)
                            fillPath.moveTo(x, size.height)
                            fillPath.lineTo(x, y)
                        } else {
                            linePath.lineTo(x, y)
                            fillPath.lineTo(x, y)
                        }
                    }

                    fillPath.lineTo(size.width, size.height)
                    fillPath.close()

                    drawPath(
                        path = fillPath,
                        brush = Brush.verticalGradient(listOf(fillTop, fillBottom))
                    )
                    drawPath(
                        path = linePath,
                        color = lineColor,
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun MetricStatTile(
    icon: ImageVector,
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.border(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
            shape = RoundedCornerShape(18.dp)
        )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.14f))
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatDuration(seconds: Long): String {
    val hrs = seconds / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}

fun formatClockTime(timestampMs: Long): String {
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(timestampMs))
}
