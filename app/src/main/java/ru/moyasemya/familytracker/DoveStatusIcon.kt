package ru.moyasemya.familytracker

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

internal enum class DoveMessageState {
    Sending,
    WaitingForDelivery,
    Delivered,
    Read,
    Failed
}

internal fun resolveDoveMessageState(
    isDelivered: Boolean,
    isRead: Boolean,
    shouldFly: Boolean,
    isFailed: Boolean
): DoveMessageState = when {
    shouldFly -> DoveMessageState.Sending
    isFailed -> DoveMessageState.Failed
    isRead -> DoveMessageState.Read
    isDelivered -> DoveMessageState.Delivered
    else -> DoveMessageState.WaitingForDelivery
}

/**
 * The same bird silhouette is used for all receipt states:
 * white + green branch while sending, blue on delivery, green on read,
 * red when a send attempt fails. Sending animates the wings.
 */
@Composable
internal fun DoveStatusIcon(
    state: DoveMessageState,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "dove-wing-transition")
    val wingAngle by transition.animateFloat(
        initialValue = -18f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(
            animation = tween(260),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dove-wing-angle"
    )
    val sending = state == DoveMessageState.Sending
    val bodyColor = when (state) {
        DoveMessageState.Sending -> Color.White
        DoveMessageState.WaitingForDelivery -> Color(0xFF929292)
        DoveMessageState.Delivered -> FamilyDesign.DoveDelivered
        DoveMessageState.Read -> FamilyDesign.DoveRead
        DoveMessageState.Failed -> FamilyDesign.SosAlert
    }

    val body = androidx.compose.runtime.remember {
        Path().apply {
            moveTo(8f, 25f)
            cubicTo(12f, 28f, 21f, 28f, 27f, 22f)
            cubicTo(29f, 20f, 31f, 17f, 32f, 15f)
            cubicTo(30f, 14f, 27f, 15f, 25f, 16f)
            cubicTo(22f, 13f, 18f, 14f, 15f, 17f)
            cubicTo(13f, 20f, 10f, 23f, 8f, 25f)
            close()
        }
    }
    val backWing = androidx.compose.runtime.remember {
        Path().apply {
            moveTo(19f, 19f)
            cubicTo(16f, 11f, 10f, 8f, 6f, 10f)
            cubicTo(9f, 14f, 13f, 18f, 17f, 20f)
            close()
        }
    }
    val frontWing = androidx.compose.runtime.remember {
        Path().apply {
            moveTo(20f, 18f)
            cubicTo(16f, 9f, 9f, 6f, 4f, 9f)
            cubicTo(8f, 14f, 13f, 19f, 18f, 21f)
            close()
        }
    }
    val beak = androidx.compose.runtime.remember {
        Path().apply {
            moveTo(31f, 15f)
            lineTo(35f, 14.2f)
            lineTo(32f, 17f)
            close()
        }
    }
    val branch = androidx.compose.runtime.remember {
        Path().apply {
            moveTo(33.5f, 15.5f)
            cubicTo(36f, 16.2f, 37.5f, 18f, 38.5f, 20f)
        }
    }

    Canvas(modifier = modifier.size(28.dp)) {
        val sx = size.width / 40f
        val sy = size.height / 40f
        scale(sx, sy, pivot = Offset.Zero) {
            if (state == DoveMessageState.Delivered || state == DoveMessageState.Read) {
                drawCircle(
                    color = bodyColor.copy(alpha = if (state == DoveMessageState.Read) 0.15f else 0.10f),
                    radius = 15f,
                    center = Offset(20f, 20f)
                )
            }

            val fill = if (sending) {
                Brush.linearGradient(
                    colors = listOf(Color.White, Color(0xFFE2E8F0)),
                    start = Offset(8f, 8f),
                    end = Offset(32f, 28f)
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(bodyColor.copy(alpha = 0.92f), bodyColor),
                    start = Offset(8f, 8f),
                    end = Offset(32f, 28f)
                )
            }

            // Soft offset highlight adds a little volume without changing the Stitch silhouette.
            drawPath(body, color = Color.Black.copy(alpha = if (sending) 0.12f else 0.08f))
            drawPath(backWing, fill)
            drawPath(body, fill)
            rotate(if (sending) wingAngle else 0f, pivot = Offset(14f, 18f)) {
                drawPath(frontWing, fill)
            }
            drawPath(beak, if (sending) Brush.linearGradient(listOf(Color(0xFFFBBF24), Color(0xFFD97706))) else fill)

            if (sending) {
                drawPath(
                    branch,
                    color = Color(0xFF16A34A),
                    style = Stroke(width = 1.8f, cap = StrokeCap.Round)
                )
                rotate(-25f, pivot = Offset(36.2f, 17.2f)) {
                    drawOval(
                        color = Color(0xFF22C55E),
                        topLeft = Offset(34.2f, 16.1f),
                        size = Size(4f, 2.2f)
                    )
                }
                rotate(20f, pivot = Offset(35f, 18.8f)) {
                    drawOval(
                        color = Color(0xFF16A34A),
                        topLeft = Offset(33.3f, 17.8f),
                        size = Size(3.4f, 2f)
                    )
                }
            }
        }
    }
}
