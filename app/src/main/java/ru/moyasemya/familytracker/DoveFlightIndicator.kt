package ru.moyasemya.familytracker

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * One dove carrying a green olive twig. The dove body changes with the
 * server-confirmed delivery state; the twig remains green.
 */
@Composable
fun DoveFlightIndicator(
    label: String,
    statusColor: Color,
    isFlying: Boolean,
    repeatWhileFlying: Boolean = false,
    modifier: Modifier = Modifier
) {
    val offset = remember { Animatable(0f) }
    LaunchedEffect(isFlying, repeatWhileFlying) {
        if (isFlying) {
            do {
                offset.snapTo(-48f)
                offset.animateTo(0f, animationSpec = tween(durationMillis = 1050))
                if (repeatWhileFlying) delay(180)
            } while (repeatWhileFlying)
        } else {
            offset.snapTo(0f)
        }
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            Modifier.size(26.dp).offset(x = offset.value.dp)
        ) {
            val sx = size.width / 48f
            val sy = size.height / 48f
            withTransform({ scale(sx, sy, pivot = Offset.Zero) }) {
                val body = Path().apply {
                    moveTo(3f, 27f)
                    cubicTo(8f, 20f, 10f, 11f, 18f, 7f)
                    cubicTo(20f, 13f, 25f, 17f, 31f, 18f)
                    cubicTo(36f, 18f, 40f, 15f, 44f, 10f)
                    cubicTo(43f, 18f, 39f, 25f, 32f, 30f)
                    cubicTo(24f, 36f, 15f, 34f, 10f, 30f)
                    lineTo(6f, 38f)
                    lineTo(7f, 30f)
                    cubicTo(4f, 29f, 3f, 28f, 3f, 27f)
                    close()
                }
                val wing = Path().apply {
                    moveTo(11f, 22f)
                    cubicTo(17f, 14f, 25f, 15f, 34f, 24f)
                    cubicTo(27f, 29f, 18f, 29f, 11f, 22f)
                    close()
                }
                val beak = Path().apply {
                    moveTo(43f, 11f)
                    lineTo(48f, 14f)
                    lineTo(42f, 17f)
                    close()
                }
                val outline = Color(0xFF34495E)
                drawPath(body, statusColor)
                drawPath(body, outline, style = Stroke(width = 1.2f))
                drawPath(wing, statusColor.copy(alpha = 0.72f))
                drawPath(wing, outline.copy(alpha = 0.7f), style = Stroke(width = 0.8f))
                drawPath(beak, Color(0xFFF0A44B))
                drawCircle(outline, radius = 1.15f, center = Offset(39f, 14f))

                val leaf = Color(0xFF36A269)
                drawLine(leaf, Offset(40f, 21f), Offset(46f, 35f), strokeWidth = 2f)
                drawOval(leaf, topLeft = Offset(37f, 23f), size = Size(6f, 3f))
                drawOval(leaf, topLeft = Offset(42f, 27f), size = Size(6f, 3f))
                drawOval(leaf, topLeft = Offset(40f, 32f), size = Size(6f, 3f))
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(label, color = statusColor, style = MaterialTheme.typography.labelSmall)
    }
}
