package com.pongbot.controller.ui.components

import com.pongbot.controller.util.toDegrees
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.pongbot.controller.model.Landing
import com.pongbot.controller.model.SpinKind
import com.pongbot.controller.model.Table
import com.pongbot.controller.model.TablePoint
import com.pongbot.controller.model.Target
import com.pongbot.controller.model.TargetProgram
import com.pongbot.controller.model.TestBall
import com.pongbot.controller.ui.RunState
import com.pongbot.controller.ui.TestPhase
import com.pongbot.controller.ui.TestState
import com.pongbot.controller.ui.theme.Pong
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin

fun spinColor(kind: SpinKind): Color = when (kind) {
    SpinKind.TOPSPIN -> Pong.Topspin
    SpinKind.BACKSPIN -> Pong.Backspin
    SpinKind.NONE -> Pong.NoSpin
}

/**
 * The table from above, the robot at the far end and the player's half below the net, drawn to scale.
 * Tap the player's half to add a target, tap a target to pick it, drag it to move it. While a test ball waits to be
 * marked, a tap marks where it landed instead. Targets show their order, spin (color) and balls; [landings] (test
 * balls fired at the picked target) show as small rings.
 */
@Composable
fun TargetTable(
    program: TargetProgram,
    /** Where the gun is: depth from the robot's end line (negative behind it) and across from the center line. */
    gun: TablePoint,
    /** The shortest depth the picked target's wheels reach before the net stops the ball, to shade what's shorter. */
    shortestReach: Double?,
    selectedId: Long?,
    showGrid: Boolean,
    run: RunState,
    test: TestState?,
    landings: List<TestBall>,
    onAdd: (TablePoint) -> Unit,
    onSelect: (Long?) -> Unit,
    onMove: (Long, TablePoint, Boolean) -> Unit,
    onMark: (TablePoint) -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val marking = test?.phase == TestPhase.MARKING
    val active: Target? = if (test == null && run.isShotProgram) run.shot?.let { program.targets.getOrNull(it - 1) } else null
    val aimPoint = test?.point ?: active?.point ?: program.target(selectedId)?.point

    val aimDepth by animateFloatAsState((aimPoint?.depth ?: Table.LONG).toFloat(), tween(450, easing = FastOutSlowInEasing), label = "aimDepth")
    val aimLateral by animateFloatAsState((aimPoint?.lateral ?: 0.0).toFloat(), tween(450, easing = FastOutSlowInEasing), label = "aimLateral")
    // Previews and screenshots get a steady glow: an endless animation never lets them settle
    val pulse = if (LocalInspectionMode.current) {
        0.85f
    } else {
        rememberInfiniteTransition(label = "pulse").animateFloat(
            initialValue = 0.25f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
            label = "pulseAlpha",
        ).value
    }
    val flight = remember { Animatable(1f) }
    LaunchedEffect(run.shotCount) {
        if (run.shotCount > 0) {
            flight.snapTo(0f)
            flight.animateTo(1f, tween(700, easing = LinearOutSlowInEasing))
        }
    }
    val flightTarget = test?.point ?: active?.point

    val currentGun by rememberUpdatedState(gun)
    val currentProgram by rememberUpdatedState(program)
    val currentSelected by rememberUpdatedState(selectedId)
    val currentMarking by rememberUpdatedState(marking)
    val currentOnAdd by rememberUpdatedState(onAdd)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnMark by rememberUpdatedState(onMark)

    val description = if (marking) {
        "Table. Tap where the test ball landed."
    } else {
        "Table with ${program.targets.size} targets. " + program.targets.withIndex().joinToString(" ") { (i, t) ->
            "${i + 1}: ${Table.name(t.point)}, ${t.spin.name}, ${t.balls} ${if (t.balls == 1) "ball" else "balls"}."
        } + " Tap the table to add a target."
    }

    Canvas(
        modifier
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                // Dragging a target moves it. A drag that starts anywhere else scrolls the page.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (currentMarking) return@awaitEachGesture
                    val layout = TargetLayout(Size(size.width.toFloat(), size.height.toFloat()), density, currentGun)
                    val id = layout.hit(currentProgram, down.position) ?: return@awaitEachGesture
                    var position = layout.toScreen(currentProgram.target(id)?.point ?: return@awaitEachGesture)
                    val start = awaitTouchSlopOrCancellation(down.id) { change, over ->
                        change.consume()
                        position += over
                    } ?: return@awaitEachGesture
                    currentOnSelect(id)
                    currentOnMove(id, layout.toTable(position), false)
                    drag(start.id) { change ->
                        position += change.positionChange()
                        change.consume()
                        currentOnMove(id, layout.toTable(position), false)
                    }
                    currentOnMove(id, layout.toTable(position), true)
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { position ->
                    val layout = TargetLayout(Size(size.width.toFloat(), size.height.toFloat()), density, currentGun)
                    val point = layout.toTable(position)
                    if (currentMarking) {
                        currentOnMark(point)
                        return@detectTapGestures
                    }
                    val hit = layout.hit(currentProgram, position)
                    when {
                        hit != null -> currentOnSelect(if (hit == currentSelected) null else hit)
                        position.y < layout.yNet -> currentOnSelect(null)
                        else -> currentOnAdd(point)
                    }
                }
            },
    ) {
        val l = TargetLayout(size, density, gun)
        drawTable(l)
        if (showGrid && !marking) drawGrid(l, textMeasurer)
        if (!marking) drawNoTargetZone(l, textMeasurer)
        if (shortestReach != null && !marking) drawOutOfReach(l, shortestReach, textMeasurer)
        val aim = l.toScreen(TablePoint(aimDepth.toDouble(), aimLateral.toDouble()))
        program.targets.forEachIndexed { index, target ->
            val emphasized = target.id == selectedId || target == active
            drawTrajectory(l, l.toScreen(target.point), emphasized && !marking, faded = marking)
        }
        program.targets.forEachIndexed { index, target ->
            drawTarget(
                l,
                l.toScreen(target.point),
                index + 1,
                target,
                selected = target.id == selectedId && !marking,
                active = target == active,
                faded = test != null && target.id != test.targetId,
                pulse = pulse,
                textMeasurer = textMeasurer,
            )
        }
        if (!marking) drawLandings(l, landings)
        if (test != null) drawTestRing(l, l.toScreen(test.point), pulse)
        drawRobot(l, aim)
        if (flightTarget != null && flight.value < 1f) drawFlight(l, l.toScreen(flightTarget), flight.value)
    }
}

/** A small picture of the player's half with a program's targets, for the saved programs. */
@Composable
fun MiniTargets(program: TargetProgram, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val dp = density
        drawRoundRect(Pong.Table, cornerRadius = CornerRadius(6 * dp))
        drawRoundRect(Pong.TableLine.copy(alpha = 0.8f), cornerRadius = CornerRadius(6 * dp), style = Stroke(1.2f * dp))
        drawLine(Pong.TableLine.copy(alpha = 0.35f), Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 0.8f * dp)
        drawLine(Color(0xFFDDE5F7), Offset(0f, 1.5f * dp), Offset(size.width, 1.5f * dp), 3f * dp)
        program.targets.forEach { t ->
            val x = size.width / 2 + (t.point.lateral / Table.WIDTH).toFloat() * size.width
            val y = ((t.point.depth - Table.NET) / (Table.LENGTH - Table.NET)).toFloat() * size.height
            drawCircle(Color.Black.copy(alpha = 0.3f), 4.5f * dp, Offset(x + 0.8f * dp, y + 1.2f * dp))
            drawCircle(spinColor(t.spin.kind), 4.5f * dp, Offset(x, y))
        }
    }
}

/** Where everything goes on the canvas. Depth runs down the screen, the player's half to scale. */
private class TargetLayout(size: Size, val dp: Float, gun: TablePoint) {
    val centerX = size.width / 2f
    val tableLeft = size.width * 0.08f
    val tableRight = size.width * 0.92f
    val y0 = size.height * 0.125f
    val yNet = size.height * 0.30f
    val yEnd = size.height * 0.93f
    val pxPerMetreX = (tableRight - tableLeft) / Table.WIDTH.toFloat()
    val pxPerMetreY = (yEnd - yNet) / (Table.LENGTH - Table.NET).toFloat()

    /** The robot where it stands: over its half of the table, or above the drawing if it's behind the end line. */
    val robot = Offset(
        centerX + gun.lateral.toFloat() * pxPerMetreX,
        if (gun.depth >= 0) y0 + (gun.depth / Table.NET).toFloat().coerceAtMost(0.6f) * (yNet - y0) else size.height * 0.058f,
    )
    val muzzle = Offset(robot.x, robot.y + 12f * dp)

    fun toScreen(p: TablePoint): Offset {
        val x = centerX + p.lateral.toFloat() * pxPerMetreX
        val y = if (p.depth >= Table.NET) {
            yNet + (p.depth - Table.NET).toFloat() * pxPerMetreY
        } else {
            y0 + (p.depth / Table.NET).toFloat() * (yNet - y0)
        }
        return Offset(x, y)
    }

    fun toTable(o: Offset) = TablePoint(Table.NET + (o.y - yNet) / pxPerMetreY, ((o.x - centerX) / pxPerMetreX).toDouble())

    /** The target under a finger, if any. */
    fun hit(program: TargetProgram, position: Offset): Long? = program.targets
        .map { it.id to (toScreen(it.point) - position).getDistance() }
        .filter { it.second <= TOUCH_RADIUS * dp }
        .minByOrNull { it.second }
        ?.first

    fun control(target: Offset) = Offset((muzzle.x + target.x) / 2f + (target.x - muzzle.x) * 0.15f, (muzzle.y + target.y) / 2f - 26f * dp)

    companion object {
        const val TOUCH_RADIUS = 26f
        const val MARKER_RADIUS = 15f
    }
}

private fun DrawScope.drawTable(l: TargetLayout) {
    val corner = CornerRadius(10f * l.dp)
    val width = l.tableRight - l.tableLeft
    val full = Size(width, l.yEnd - l.y0)
    drawRoundRect(Color.Black.copy(alpha = 0.35f), Offset(l.tableLeft + 3 * l.dp, l.y0 + 8 * l.dp), full, corner)
    // The robot's half is drawn short and darker: balls only land on the player's half
    drawRoundRect(Pong.TableShade.copy(alpha = 0.75f), Offset(l.tableLeft, l.y0), Size(width, l.yNet - l.y0 + corner.x), corner)
    drawRoundRect(
        brush = Brush.verticalGradient(listOf(Pong.TableShade, Pong.Table), startY = l.yNet, endY = l.yEnd),
        topLeft = Offset(l.tableLeft, l.yNet),
        size = Size(width, l.yEnd - l.yNet),
        cornerRadius = corner,
    )
    drawRect(Pong.Table, Offset(l.tableLeft, l.yNet), Size(width, corner.x))
    drawRoundRect(Pong.TableLine, Offset(l.tableLeft, l.y0), full, corner, style = Stroke(2.5f * l.dp))
    drawLine(Pong.TableLine.copy(alpha = 0.45f), Offset(l.centerX, l.y0), Offset(l.centerX, l.yEnd), strokeWidth = 1.2f * l.dp)
    // Net, with its shadow and posts
    val netLeft = l.tableLeft - 10 * l.dp
    val netRight = l.tableRight + 10 * l.dp
    drawLine(Color.Black.copy(alpha = 0.3f), Offset(netLeft, l.yNet + 4 * l.dp), Offset(netRight, l.yNet + 4 * l.dp), 5 * l.dp)
    drawLine(Color(0xFFDDE5F7), Offset(netLeft, l.yNet), Offset(netRight, l.yNet), 5 * l.dp, cap = StrokeCap.Round)
    drawCircle(Color(0xFFB9C6E4), 5 * l.dp, Offset(netLeft, l.yNet))
    drawCircle(Color(0xFFB9C6E4), 5 * l.dp, Offset(netRight, l.yNet))
}

private fun DrawScope.drawGrid(l: TargetLayout, textMeasurer: TextMeasurer) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(5f * l.dp, 5f * l.dp))
    val color = Color.White.copy(alpha = 0.2f)
    for (depth in listOf((Table.SHORT + Table.MID) / 2, (Table.MID + Table.LONG) / 2)) {
        val y = l.toScreen(TablePoint(depth, 0.0)).y
        drawLine(color, Offset(l.tableLeft, y), Offset(l.tableRight, y), 1.2f * l.dp, pathEffect = dash)
    }
    for (lateral in listOf(-Table.SIDE / 2, Table.SIDE / 2)) {
        val x = l.toScreen(TablePoint(Table.LONG, lateral)).x
        drawLine(color, Offset(x, l.yNet + 6 * l.dp), Offset(x, l.yEnd), 1.2f * l.dp, pathEffect = dash)
    }
    for (depth in Table.DEPTHS) for (lateral in Table.LATERALS) {
        drawCircle(Color.White.copy(alpha = 0.32f), 2.5f * l.dp, l.toScreen(TablePoint(depth, lateral)))
    }
    val style = TextStyle(fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = Pong.TextMuted)
    listOf("SHORT" to Table.SHORT, "MID" to Table.MID, "LONG" to Table.LONG).forEach { (label, depth) ->
        val text = textMeasurer.measure(label, style)
        val center = Offset(l.tableLeft / 2f, l.toScreen(TablePoint(depth, 0.0)).y)
        rotate(degrees = -90f, pivot = center) {
            drawText(text, topLeft = Offset(center.x - text.size.width / 2f, center.y - text.size.height / 2f))
        }
    }
}

/** A shaded, hatched band across the player's half from [top] to [bottom], with [text] in the middle if it fits. */
private fun DrawScope.drawShadedBand(l: TargetLayout, top: Float, bottom: Float, alpha: Float, text: String, color: Color, textMeasurer: TextMeasurer) {
    val width = l.tableRight - l.tableLeft
    drawRect(Color(0xFF0B1224).copy(alpha = alpha), Offset(l.tableLeft, top), Size(width, bottom - top))
    // Hatching, clipped to the band
    val gap = 9f * l.dp
    var x = l.tableLeft - (bottom - top)
    while (x < l.tableRight) {
        val start = Offset(maxOf(x, l.tableLeft), top + maxOf(0f, l.tableLeft - x))
        val endX = minOf(x + (bottom - top), l.tableRight)
        val end = Offset(endX, top + (endX - x))
        if (end.x > start.x) drawLine(Color.White.copy(alpha = 0.12f), start, end, 1.2f * l.dp)
        x += gap
    }
    val label = textMeasurer.measure(text, TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = color))
    if (label.size.height < bottom - top && label.size.width < width) {
        drawText(label, topLeft = Offset(l.centerX - label.size.width / 2f, (top + bottom) / 2f - label.size.height / 2f))
    }
}

/** The band by the net where no target can go ([Table.NO_TARGET_ZONE]): too short for the robot, and unrealistic. */
private fun DrawScope.drawNoTargetZone(l: TargetLayout, textMeasurer: TextMeasurer) {
    val top = l.yNet + 3f * l.dp
    val bottom = l.toScreen(TablePoint(Table.MIN_TARGET_DEPTH, 0.0)).y
    if (bottom <= top) return
    drawShadedBand(l, top, bottom, alpha = 0.6f, text = "No targets this close to the net", color = Pong.Red, textMeasurer = textMeasurer)
    drawLine(Pong.Red.copy(alpha = 0.85f), Offset(l.tableLeft, bottom), Offset(l.tableRight, bottom), 2f * l.dp)
}

/**
 * Past the band by the net, down to the shortest the picked spin reaches: balls aimed there hit the net. Only spins
 * that can't come down as short as the band's edge, such as a fast shot picked by hand, have one.
 */
private fun DrawScope.drawOutOfReach(l: TargetLayout, shortest: Double, textMeasurer: TextMeasurer) {
    val bottom = l.toScreen(TablePoint(shortest.coerceAtMost(Table.LENGTH), 0.0)).y
    val top = l.toScreen(TablePoint(Table.MIN_TARGET_DEPTH, 0.0)).y + 1f * l.dp
    if (bottom <= top + 2f * l.dp) return
    drawShadedBand(l, top, bottom, alpha = 0.45f, text = "Too short for this spin: the net", color = Pong.Amber, textMeasurer = textMeasurer)
    drawLine(Pong.Amber.copy(alpha = 0.8f), Offset(l.tableLeft, bottom), Offset(l.tableRight, bottom), 1.5f * l.dp,
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * l.dp, 4f * l.dp)))
}

private fun DrawScope.drawLandings(l: TargetLayout, landings: List<TestBall>) {
    for (test in landings) {
        val spot = (test.landing as? Landing.Spot)?.point ?: continue
        val p = l.toScreen(spot)
        test.aimedAt?.let { aimed ->
            drawLine(
                Color.White.copy(alpha = 0.3f),
                l.toScreen(aimed),
                p,
                1.2f * l.dp,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f * l.dp, 3f * l.dp)),
            )
        }
        // A small ring, like the mark a ball leaves
        drawCircle(Color(0xFF0B1224).copy(alpha = 0.7f), 5f * l.dp, p, style = Stroke(3.5f * l.dp))
        drawCircle(Color.White, 5f * l.dp, p, style = Stroke(1.8f * l.dp))
    }
}

private fun DrawScope.drawTrajectory(l: TargetLayout, target: Offset, emphasized: Boolean, faded: Boolean) {
    val path = Path().apply {
        moveTo(l.muzzle.x, l.muzzle.y)
        val control = l.control(target)
        quadraticTo(control.x, control.y, target.x, target.y)
    }
    val alpha = when {
        faded -> 0.12f
        emphasized -> 0.9f
        else -> 0.28f
    }
    drawPath(
        path,
        color = Pong.OrangeSoft.copy(alpha = alpha),
        style = Stroke(
            width = (if (emphasized) 2.2f else 1.5f) * l.dp,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f * l.dp, 4f * l.dp)),
        ),
    )
}

private fun DrawScope.drawTarget(
    l: TargetLayout,
    center: Offset,
    number: Int,
    target: Target,
    selected: Boolean,
    active: Boolean,
    faded: Boolean,
    pulse: Float,
    textMeasurer: TextMeasurer,
) {
    val r = TargetLayout.MARKER_RADIUS * l.dp
    val alpha = if (faded) 0.35f else 1f
    val color = spinColor(target.spin.kind)
    if (active) drawCircle(Pong.Orange.copy(alpha = pulse), r + 7f * l.dp, center, style = Stroke(3f * l.dp))
    drawCircle(Color.Black.copy(alpha = 0.35f * alpha), r, Offset(center.x + 1.5f * l.dp, center.y + 2.5f * l.dp))
    drawCircle(color.copy(alpha = alpha), r, center)
    if (selected) {
        drawCircle(Color.White, r + 3.5f * l.dp, center, style = Stroke(2.5f * l.dp))
    }
    val dark = target.spin.kind == SpinKind.NONE
    val label = textMeasurer.measure(
        number.toString(),
        TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = (if (dark) Color(0xFF14203A) else Color.White).copy(alpha = alpha)),
    )
    drawText(label, topLeft = Offset(center.x - label.size.width / 2f, center.y - label.size.height / 2f))
    if (target.balls > 1) {
        val badge = textMeasurer.measure(
            "×${target.balls}",
            TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = alpha)),
        )
        val padX = 4f * l.dp
        val width = badge.size.width + 2 * padX
        val height = badge.size.height.toFloat()
        val topLeft = Offset(center.x + r * 0.55f, center.y - r - height * 0.35f)
        drawRoundRect(Color(0xFF0B1224).copy(alpha = 0.92f * alpha), topLeft, Size(width, height), CornerRadius(height / 2))
        drawText(badge, topLeft = Offset(topLeft.x + padX, topLeft.y))
    }
}

/** The spot a test ball is aimed at, while it flies and while it waits to be marked. */
private fun DrawScope.drawTestRing(l: TargetLayout, center: Offset, pulse: Float) {
    val r = (TargetLayout.MARKER_RADIUS + 9f) * l.dp
    drawCircle(Pong.Amber.copy(alpha = pulse), r, center, style = Stroke(2.5f * l.dp, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * l.dp, 4f * l.dp))))
}

private fun DrawScope.drawRobot(l: TargetLayout, aim: Offset) {
    val degrees = toDegrees(atan2((l.robot.x - aim.x).toDouble(), (aim.y - l.robot.y).toDouble())).toFloat()
    rotate(degrees = degrees, pivot = l.robot) {
        drawRoundRect(
            Color(0xFF9DB0D8),
            topLeft = Offset(l.robot.x - 5f * l.dp, l.robot.y),
            size = Size(10f * l.dp, 26f * l.dp),
            cornerRadius = CornerRadius(5f * l.dp),
        )
    }
    drawCircle(Color(0xFF26324F), 19f * l.dp, l.robot)
    drawCircle(Color(0xFF7E8EB6), 19f * l.dp, l.robot, style = Stroke(2f * l.dp))
    drawCircle(Pong.Orange, 7f * l.dp, l.robot)
    drawCircle(Color.White.copy(alpha = 0.5f), 2.5f * l.dp, Offset(l.robot.x - 2.5f * l.dp, l.robot.y - 2.5f * l.dp))
}

private fun DrawScope.drawFlight(l: TargetLayout, end: Offset, t: Float) {
    val start = l.muzzle
    val control = l.control(end)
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
