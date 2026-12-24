package com.pongbot.controller.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pongbot.controller.robot.FeedingMode
import com.pongbot.controller.robot.ProgramSpec
import com.pongbot.controller.robot.Side
import com.pongbot.controller.ui.RunState
import com.pongbot.controller.ui.theme.Pong
import kotlin.math.PI
import kotlin.math.sin

/**
 * The table seen from above, the robot at the far end. The player's half has the three zones of a ball program
 * with their ball counts; tapping a zone adds a ball. While a program runs, the zone being fired at glows, its
 * balls tick off, and every ball fired flies across the table.
 */
@Composable
fun TableView(
    drill: ProgramSpec,
    run: RunState,
    onZoneTap: (Side) -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val running = run.mode == FeedingMode.PROGRAM
    val activeSide = if (running) run.side ?: drill.firstSide() else null
    val currentOnZoneTap by rememberUpdatedState(onZoneTap)

    val aim by animateFloatAsState(
        targetValue = activeSide?.let { (1 - it.ordinal).toFloat() } ?: 0f,
        animationSpec = tween(450, easing = FastOutSlowInEasing),
        label = "aim",
    )
    // Previews and screenshots get a steady glow: an endless animation never lets them settle
    val pulse = if (LocalInspectionMode.current) {
        0.85f
    } else {
        rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 0.25f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "pulseAlpha",
        ).value
    }
    val shot = remember { Animatable(1f) }
    LaunchedEffect(run.shotCount) {
        if (run.shotCount > 0) {
            shot.snapTo(0f)
            shot.animateTo(1f, tween(700, easing = LinearOutSlowInEasing))
        }
    }

    val description = "Table: left ${drill.left}, center ${drill.center}, right ${drill.right} balls. Tap a zone to add a ball."
    Canvas(
        modifier
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures { position ->
                    val column = (position.x / size.width * 3).toInt().coerceIn(0, 2)
                    currentOnZoneTap(Side.entries[column])
                }
            },
    ) {
        val layout = TableLayout(size, this)
        drawTable(layout)
        drawTrajectories(layout, drill, activeSide)
        Side.entries.forEach { side ->
            drawZone(layout, side, drill.count(side), side == activeSide, pulse, run, textMeasurer)
        }
        drawRobot(layout, aim)
        if (activeSide != null && shot.value < 1f) drawShot(layout, activeSide, shot.value)
    }
}

private class TableLayout(size: Size, density: DrawScope) {
    val dp = density.density
    val tableLeft = size.width * 0.07f
    val tableRight = size.width * 0.93f
    val tableTop = size.height * 0.17f
    val tableBottom = size.height * 0.97f
    val tableWidth = tableRight - tableLeft
    val tableHeight = tableBottom - tableTop
    val netY = tableTop + tableHeight * 0.33f
    val robot = Offset(size.width / 2f, tableTop - size.height * 0.075f)
    val muzzle = Offset(robot.x, robot.y + 26f * dp)
    private val zoneTop = netY + (tableBottom - netY) * 0.13f
    private val zoneBottom = tableBottom - (tableBottom - netY) * 0.07f
    private val gap = tableWidth * 0.03f
    private val zoneWidth = (tableWidth - gap * 4) / 3f

    fun zone(side: Side): Rect {
        val left = tableLeft + gap + side.ordinal * (zoneWidth + gap)
        return Rect(left, zoneTop, left + zoneWidth, zoneBottom)
    }

    fun target(side: Side): Offset = zone(side).let { Offset(it.center.x, it.top + it.height * 0.34f) }

    fun control(side: Side): Offset {
        val target = target(side)
        return Offset((muzzle.x + target.x) / 2f + (target.x - muzzle.x) * 0.2f, (muzzle.y + target.y) / 2f - 18f * dp)
    }
}

private fun DrawScope.drawTable(l: TableLayout) {
    val corner = CornerRadius(14f * l.dp)
    val size = Size(l.tableWidth, l.tableHeight)
    drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(l.tableLeft + 3 * l.dp, l.tableTop + 9 * l.dp), size, corner)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Pong.TableShade, Pong.Table), startY = l.tableTop, endY = l.tableBottom),
        topLeft = Offset(l.tableLeft, l.tableTop),
        size = size,
        cornerRadius = corner,
    )
    drawRoundRect(Pong.TableLine, Offset(l.tableLeft, l.tableTop), size, corner, style = Stroke(3f * l.dp))
    drawLine(
        Pong.TableLine.copy(alpha = 0.5f),
        Offset(l.tableLeft + l.tableWidth / 2f, l.tableTop),
        Offset(l.tableLeft + l.tableWidth / 2f, l.tableBottom),
        strokeWidth = 1.5f * l.dp,
    )
    // Net, with its shadow and posts
    val netLeft = l.tableLeft - 12 * l.dp
    val netRight = l.tableRight + 12 * l.dp
    drawLine(Color.Black.copy(alpha = 0.3f), Offset(netLeft, l.netY + 4 * l.dp), Offset(netRight, l.netY + 4 * l.dp), 5 * l.dp)
    drawLine(Color(0xFFDDE5F7), Offset(netLeft, l.netY), Offset(netRight, l.netY), 5 * l.dp, cap = StrokeCap.Round)
    drawCircle(Color(0xFFB9C6E4), 5 * l.dp, Offset(netLeft, l.netY))
    drawCircle(Color(0xFFB9C6E4), 5 * l.dp, Offset(netRight, l.netY))
}

private fun DrawScope.drawTrajectories(l: TableLayout, drill: ProgramSpec, activeSide: Side?) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f * l.dp / 2, 8f * l.dp / 2))
    Side.entries.filter { drill.count(it) > 0 }.forEach { side ->
        val path = Path().apply {
            moveTo(l.muzzle.x, l.muzzle.y)
            val control = l.control(side)
            val target = l.target(side)
            quadraticTo(control.x, control.y, target.x, target.y)
        }
        val active = side == activeSide
        drawPath(
            path,
            color = Pong.OrangeSoft.copy(alpha = if (active) 0.95f else 0.35f),
            style = Stroke(width = (if (active) 2.5f else 1.8f) * l.dp, cap = StrokeCap.Round, pathEffect = dash),
        )
    }
}

private fun DrawScope.drawZone(
    l: TableLayout,
    side: Side,
    count: Int,
    active: Boolean,
    pulse: Float,
    run: RunState,
    textMeasurer: TextMeasurer,
) {
    val rect = l.zone(side)
    val corner = CornerRadius(12f * l.dp)
    if (count > 0) drawRoundRect(if (active) ZONE_ACTIVE else ZONE, rect.topLeft, rect.size, corner)
    if (count == 0) {
        drawRoundRect(
            Color.White.copy(alpha = 0.35f),
            rect.topLeft,
            rect.size,
            corner,
            style = Stroke(1.5f * l.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f * l.dp / 2, 6f * l.dp / 2))),
        )
    } else {
        drawRoundRect(Pong.Orange.copy(alpha = 0.85f), rect.topLeft, rect.size, corner, style = Stroke(2f * l.dp))
    }
    if (active) {
        val grow = 4f * l.dp
        drawRoundRect(
            Pong.Orange.copy(alpha = pulse),
            Offset(rect.left - grow, rect.top - grow),
            Size(rect.width + 2 * grow, rect.height + 2 * grow),
            CornerRadius(15f * l.dp),
            style = Stroke(3.5f * l.dp),
        )
    }

    val number = textMeasurer.measure(
        count.toString(),
        TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, color = if (count == 0) Color.White.copy(alpha = 0.45f) else Color.White),
    )
    val label = textMeasurer.measure(
        side.label.uppercase(),
        TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = Color.White.copy(alpha = 0.8f)),
    )
    val blockHeight = number.size.height + label.size.height
    val top = rect.center.y - blockHeight / 2f - 6f * l.dp
    drawText(number, topLeft = Offset(rect.center.x - number.size.width / 2f, top))
    drawText(label, topLeft = Offset(rect.center.x - label.size.width / 2f, top + number.size.height))

    // Balls at this side: fired ones filled in, while the program is here
    if (count > 0) {
        val fired = if (active) run.sideBall.coerceAtMost(count) else 0
        val radius = 3.2f * l.dp
        val spacing = 9.5f * l.dp
        val rowWidth = (count - 1) * spacing
        val y = rect.bottom - 12f * l.dp
        for (i in 0 until count) {
            val center = Offset(rect.center.x - rowWidth / 2f + i * spacing, y)
            if (i < fired) {
                drawCircle(Pong.Orange, radius, center)
            } else {
                drawCircle(Color.White.copy(alpha = 0.55f), radius, center, style = Stroke(1.3f * l.dp))
            }
        }
    }
}

private val ZONE = Color(0xFF16428F)
private val ZONE_ACTIVE = Color(0xFF1B3C7A)

private fun DrawScope.drawRobot(l: TableLayout, aim: Float) {
    rotate(degrees = aim * 22f, pivot = l.robot) {
        drawRoundRect(
            Color(0xFF9DB0D8),
            topLeft = Offset(l.robot.x - 5f * l.dp, l.robot.y),
            size = Size(10f * l.dp, 28f * l.dp),
            cornerRadius = CornerRadius(5f * l.dp),
        )
    }
    drawCircle(Color(0xFF26324F), 21f * l.dp, l.robot)
    drawCircle(Color(0xFF7E8EB6), 21f * l.dp, l.robot, style = Stroke(2f * l.dp))
    drawCircle(Pong.Orange, 7.5f * l.dp, l.robot)
    drawCircle(Color.White.copy(alpha = 0.5f), 2.5f * l.dp, Offset(l.robot.x - 2.5f * l.dp, l.robot.y - 2.5f * l.dp))
}

private fun DrawScope.drawShot(l: TableLayout, side: Side, t: Float) {
    val start = l.muzzle
    val control = l.control(side)
    val end = l.target(side)
    val u = 1 - t
    val position = Offset(
        u * u * start.x + 2 * u * t * control.x + t * t * end.x,
        u * u * start.y + 2 * u * t * control.y + t * t * end.y,
    )
    // The ball looks bigger in the middle of its flight, as if it were higher up
    val radius = (6f + 4f * sin(t * PI).toFloat()) * l.dp
    drawCircle(Color.Black.copy(alpha = 0.25f), radius, Offset(position.x + 3 * l.dp, position.y + 5 * l.dp))
    drawCircle(Pong.Orange, radius, position)
    drawCircle(Color.White.copy(alpha = 0.6f), radius * 0.35f, Offset(position.x - radius * 0.3f, position.y - radius * 0.3f))
    if (t > 0.8f) {
        val k = (t - 0.8f) / 0.2f
        drawCircle(Pong.OrangeSoft.copy(alpha = 1f - k), (8f + 18f * k) * l.dp, end, style = Stroke(2f * l.dp))
    }
}
