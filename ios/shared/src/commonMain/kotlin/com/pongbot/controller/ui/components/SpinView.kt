package com.pongbot.controller.ui.components

import kotlin.math.PI
import com.pongbot.controller.util.toRadians
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pongbot.controller.model.SpinInfo
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.robot.Commands
import com.pongbot.controller.ui.theme.Pong
import kotlin.math.cos
import kotlin.math.sin

/**
 * The two launcher wheels from the side, with the ball between them flying to the right, towards the player.
 * Each wheel turns at its real speed and direction; the ball spins forward (topspin) or backward (backspin)
 * according to the difference between the wheels.
 */
@Composable
fun SpinView(top: Int, bottom: Int, modifier: Modifier = Modifier) {
    val spin = SpinInfo.of(top, bottom)
    val textMeasurer = rememberTextMeasurer()
    // Previews and screenshots get a still frame: an endless animation never lets them settle
    val still = LocalInspectionMode.current
    val timeMs by produceState(STILL_FRAME_MS, still) {
        if (still) return@produceState
        val start = withFrameMillis { it }
        while (true) {
            withFrameMillis { value = STILL_FRAME_MS + it - start }
        }
    }
    val description = "Top wheel ${formatPercent(top)}, bottom wheel ${formatPercent(bottom)}: ${spin.kind.label}"
    Canvas(modifier.clipToBounds().semantics { contentDescription = description }) {
        val dp = density
        val seconds = timeMs / 1000f
        // Two wheels stacked with the ball's gap between them, sized to fit the height
        val ballRadius = 13 * dp
        val wheelRadius = (size.height - 2 * ballRadius - 8 * dp) / 4f
        val wheelX = size.width * 0.36f
        val gapY = size.height / 2f
        val topCenter = Offset(wheelX, gapY - ballRadius - wheelRadius)
        val bottomCenter = Offset(wheelX, gapY + ballRadius + wheelRadius)

        // On screen, clockwise is positive. The top wheel pushes the ball forward by turning anticlockwise,
        // the bottom one by turning clockwise.
        drawWheel(topCenter, wheelRadius, -seconds * degreesPerSecond(top), top, dp)
        drawWheel(bottomCenter, wheelRadius, seconds * degreesPerSecond(bottom), bottom, dp)

        // The ball has left the gap and flies to the right; speed lines are longer when it's faster
        val ballCenter = Offset(size.width * 0.76f, gapY)
        val trail = (spin.speed.coerceIn(0.0, 1.0).toFloat() * 0.6f + 0.25f) * (ballCenter.x - wheelX - ballRadius)
        for (i in -1..1) {
            val y = gapY + i * ballRadius * 0.6f
            val length = trail * (1f - 0.25f * kotlin.math.abs(i))
            drawLine(
                Color.White.copy(alpha = 0.2f),
                Offset(ballCenter.x - ballRadius * 1.5f - length, y),
                Offset(ballCenter.x - ballRadius * 1.5f, y),
                strokeWidth = 2 * dp,
                cap = StrokeCap.Round,
            )
        }
        drawBall(ballCenter, ballRadius, spin, seconds, dp)

        val label = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = Pong.TextMuted)
        val value = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Pong.Text)
        listOf(Triple("TOP", top, topCenter), Triple("BOTTOM", bottom, bottomCenter)).forEach { (name, pwm, center) ->
            val nameText = textMeasurer.measure(name, label)
            val valueText = textMeasurer.measure(formatPercent(pwm), value)
            val right = center.x - wheelRadius - 12 * dp
            val textTop = center.y - (nameText.size.height + valueText.size.height) / 2f
            drawText(nameText, topLeft = Offset(right - nameText.size.width, textTop))
            drawText(valueText, topLeft = Offset(right - valueText.size.width, textTop + nameText.size.height))
        }
        val player = textMeasurer.measure("to the player →", label)
        drawText(player, topLeft = Offset(ballCenter.x - player.size.width / 2f, gapY + ballRadius * 2.4f))
    }
}

/** Where the still frame catches the wheels and ball, so they don't look lined up. */
private const val STILL_FRAME_MS = 300L

/** Wheel rotation shown on screen: full PWM turns it twice a second, so the direction is easy to follow. */
private fun degreesPerSecond(pwm: Int): Float = pwm.toFloat() / Commands.PWM_FULL * 720f

private fun DrawScope.drawWheel(center: Offset, radius: Float, angle: Float, pwm: Int, dp: Float) {
    val rim = when {
        pwm > 0 -> Pong.Green
        pwm < 0 -> Pong.Red
        else -> Pong.Outline
    }
    drawCircle(Pong.CardHighest, radius, center)
    drawCircle(rim, radius, center, style = Stroke(5 * dp))
    rotate(angle, pivot = center) {
        for (i in 0 until 3) {
            val a = toRadians(i * 120.0)
            val end = Offset(center.x + (radius * 0.78f) * cos(a).toFloat(), center.y + (radius * 0.78f) * sin(a).toFloat())
            drawLine(Color(0xFF8FA1C8), center, end, strokeWidth = 4 * dp, cap = StrokeCap.Round)
        }
        drawCircle(Pong.OrangeSoft, 4 * dp, Offset(center.x + radius * 0.78f, center.y))
    }
    drawCircle(Color(0xFF8FA1C8), 7 * dp, center)
}

private fun DrawScope.drawBall(center: Offset, radius: Float, spin: SpinInfo, seconds: Float, dp: Float) {
    val direction = when (spin.kind) {
        SpinKind.TOPSPIN -> 1f
        SpinKind.BACKSPIN -> -1f
        SpinKind.NONE -> 0f
    }
    val angle = seconds * direction * (90f + 900f * spin.spin.toFloat())
    drawCircle(Color.Black.copy(alpha = 0.3f), radius, Offset(center.x + 2 * dp, center.y + 4 * dp))
    drawCircle(Color(0xFFFFF4E8), radius, center)
    rotate(angle, pivot = center) {
        drawLine(Pong.Orange, Offset(center.x - radius * 0.8f, center.y), Offset(center.x + radius * 0.8f, center.y), 3 * dp, cap = StrokeCap.Round)
        drawCircle(Pong.Orange, 2.5f * dp, Offset(center.x, center.y - radius * 0.55f))
    }
    if (spin.kind != SpinKind.NONE) {
        // An arrow round the ball showing which way it spins
        val color = if (spin.kind == SpinKind.TOPSPIN) Pong.Topspin else Pong.Backspin
        val arcRadius = radius * 1.65f
        val sweep = 80f + 160f * spin.spin.toFloat()
        val start = -90f - sweep / 2f
        drawArc(
            color = color,
            startAngle = start,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
            size = androidx.compose.ui.geometry.Size(arcRadius * 2, arcRadius * 2),
            style = Stroke(3.5f * dp, cap = StrokeCap.Round),
        )
        val tipAngle = toRadians((if (spin.kind == SpinKind.TOPSPIN) start + sweep else start).toDouble())
        val tip = Offset(center.x + arcRadius * cos(tipAngle).toFloat(), center.y + arcRadius * sin(tipAngle).toFloat())
        val tangent = if (spin.kind == SpinKind.TOPSPIN) tipAngle + PI / 2 else tipAngle - PI / 2
        val head = 9 * dp
        val path = Path().apply {
            moveTo(tip.x + head * cos(tangent).toFloat(), tip.y + head * sin(tangent).toFloat())
            lineTo(tip.x + head * 0.8f * cos(tangent + 2.3).toFloat(), tip.y + head * 0.8f * sin(tangent + 2.3).toFloat())
            lineTo(tip.x + head * 0.8f * cos(tangent - 2.3).toFloat(), tip.y + head * 0.8f * sin(tangent - 2.3).toFloat())
            close()
        }
        drawPath(path, color)
    }
}
