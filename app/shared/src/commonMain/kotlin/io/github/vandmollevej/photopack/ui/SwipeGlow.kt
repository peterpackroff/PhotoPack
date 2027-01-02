package io.github.vandmollevej.photopack.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** The colours of "no" and "yes" while faces are swiped: the red and the green of the rainbow in the photo editor. */
internal val NoRed = Color(0xFFF44336)
internal val YesGreen = Color(0xFF4CAF50)

/** The drag of the large face, in dp: the page, the circle at rest, where the finger is and how far it has moved. */
internal class SwipeDrag {
    var circle by mutableStateOf(Offset.Zero)
    var radius by mutableStateOf(0f)

    /** How far the face is pushed to the side; negative is towards "no". */
    var pull by mutableStateOf(0f)
    var finger by mutableStateOf(Offset.Zero)

    /** How much the finger moves down for each step that it moves on, to either side. */
    var slope by mutableStateOf(0f)

    fun move(moved: Float, at: Offset, from: Offset) {
        pull = moved
        finger = at
        slope = ((at.y - from.y) / maxOf(24f, abs(moved))).coerceIn(-1f, 1f)
    }

    fun rest() {
        pull = 0f
        slope = 0f
    }
}

/** Where the light is for one moment of a drag. All sizes are in dp. */
internal class SwipeLight(drag: SwipeDrag, val width: Float, height: Float) {
    val pull = drag.pull
    val scale = (drag.radius / 136.5f).coerceAtLeast(0.01f)
    val centre = drag.circle + Offset(pull, 0f)
    val toNo = pull < 0f

    /** 0 at rest, 1 where letting go is an answer. */
    val strength = (abs(pull) / (68f * scale)).coerceAtMost(1f)

    // The strips stand still at the sides, around the middle of the screen (the page begins 90 dp below its top).
    val middle = height / 2f - 45f
    val half = height * 0.225f

    // The line of the finger is carried on to the side it goes to, and back to the side it comes from.
    private val ahead = if (toNo) drag.finger.x else width - drag.finger.x
    val near = (drag.finger.y + drag.slope * ahead).coerceIn(centre.y - 110f * scale, centre.y + 110f * scale)
    val far = (drag.finger.y - drag.slope * (width - ahead)).coerceIn(middle - half * 0.7f, middle + half * 0.7f)

    private val turn = atan2(near - centre.y, 138f * scale)
    val towards = Offset((if (toNo) -1f else 1f) * cos(turn), sin(turn))

    /** How much of the circle the colour has closed round, as half an angle: two thirds of the way round at 60 dp, closed at 92. */
    val grip = PI.toFloat() * (abs(pull) / (92f * scale)).coerceAtMost(1f)

    /** From the middle of the circle to the side of the screen, along the line; what is left of the picture on its way out stays lit. */
    val edge = (if (toNo) centre.x else width - centre.x).coerceAtLeast(0f) / cos(turn)

    /** How far the near light reaches in over the picture; it comes as if drawn by a magnet, slowly at first. */
    val reach = strength * strength * ((drag.circle.x - drag.radius - abs(pull)).coerceIn(0f, 58.5f) + 55f)
}

private fun bell(x: Float) = exp(-x * x)

private fun DrawScope.side(right: Boolean, top: Float, bottom: Float, width: Float, out: (Float) -> Float): Path {
    val outer = if (right) width + 20f else -20f
    return Path().apply {
        moveTo(outer.dp.toPx(), top.dp.toPx())
        for (n in 0..64) {
            val y = top + (bottom - top) * n / 64f
            val x = out(y)
            lineTo((if (right) width - x else x).dp.toPx(), y.dp.toPx())
        }
        lineTo(outer.dp.toPx(), bottom.dp.toPx())
        close()
    }
}

private fun DrawScope.strip(right: Boolean, light: SwipeLight, wide: Float): Path =
    side(right, light.middle - light.half, light.middle + light.half, light.width) { y ->
        wide * sin(PI.toFloat() * ((y - light.middle) / light.half + 1f) / 2f).coerceAtLeast(0f).pow(0.5f)
    }

/** The colour that is pulled out by the finger. With its blur it ends where the edge of the circle stands at rest. */
private fun DrawScope.pulled(right: Boolean, light: SwipeLight): Path =
    side(right, light.middle - light.half, light.middle + light.half, light.width) { y ->
        val shape = sin(PI.toFloat() * ((y - light.middle) / light.half + 1f) / 2f).coerceAtLeast(0f)
        light.strength * (4f * shape.pow(0.5f) + 44f * bell((y - light.far) / 58f) * shape.pow(0.1f))
    }

private fun DrawScope.magnet(right: Boolean, light: SwipeLight): Path =
    side(right, light.centre.y - 240f, light.centre.y + 240f, light.width) { y ->
        val v = abs(y - light.centre.y)
        light.reach * (0.75f * exp(-(v / 112f).pow(3)) + 0.35f * bell((y - light.near) / 60f) * exp(-(v / 150f).pow(4))) - 2f
    }

/** A band round the circle, of one thickness; its ends thin out and slip in over the edge of the picture, so no end is seen. */
private fun DrawScope.ring(light: SwipeLight, thick: Float): Path = Path().apply {
    val from = atan2(light.towards.y, light.towards.x)
    fun point(u: Float, out: Float): Offset {
        val v = ((abs(u) - 0.3f) / 0.7f).coerceAtLeast(0f)
        val z = (138f - 7f * v * v) * light.scale + out * thick / 2f * (1f - v * v)
        val angle = from + light.grip * u
        return Offset((light.centre.x + z * cos(angle)).dp.toPx(), (light.centre.y + z * sin(angle)).dp.toPx())
    }
    for (n in -60..60) point(n / 60f, 1f).let { if (n == -60) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
    for (n in 60 downTo -60) point(n / 60f, -1f).let { lineTo(it.x, it.y) }
    close()
}

/** A gradient along the line of the finger, from [start] to [end] dp from the middle of the circle. */
private fun DrawScope.along(light: SwipeLight, start: Float, end: Float, vararg stops: Pair<Float, Float>): Brush {
    val color = if (light.toNo) NoRed else YesGreen
    fun at(far: Float) = Offset((light.centre.x + far * light.towards.x).dp.toPx(), (light.centre.y + far * light.towards.y).dp.toPx())
    return Brush.linearGradient(*stops.map { (stop, alpha) -> stop to color.copy(alpha = alpha) }.toTypedArray(), start = at(start), end = at(end))
}

private fun DrawScope.fromSide(right: Boolean, color: Color, width: Float, vararg stops: Pair<Float, Float>): Brush =
    Brush.horizontalGradient(
        *(if (right) stops.reversed().map { (stop, alpha) -> 1f - stop to color.copy(alpha = alpha) } else stops.map { (stop, alpha) -> stop to color.copy(alpha = alpha) }).toTypedArray(),
        startX = (if (right) width - 70f else 0f).dp.toPx(),
        endX = (if (right) width else 70f).dp.toPx(),
    )

/** How strong the colours are while a face is dragged, and the strips at rest (the owner, 2026-12-30). */
private const val DragAlpha = 0.35f
private const val RestAlpha = 0.3f

@Composable
private fun BoxScope.Light(drag: SwipeDrag, blur: Float, alpha: Float, always: Boolean = false, draw: DrawScope.(SwipeLight) -> Unit) {
    // The blur of the sketch is a standard deviation; Compose takes a radius.
    val soft = if (blur > 0f) Modifier.blur(((blur - 0.5f) / 0.57735f).dp, BlurredEdgeTreatment.Unbounded) else Modifier
    Canvas(Modifier.matchParentSize().bleed().graphicsLayer { this.alpha = alpha }.then(soft)) {
        val light = SwipeLight(drag, size.width / density - 2 * Bleed.value, size.height / density - 2 * Bleed.value)
        if (always || light.strength > 0.02f) translate(Bleed.toPx(), Bleed.toPx()) { draw(light) }
    }
}

/** How far the shapes reach outside the sides of the page. */
private val Bleed = 20.dp

/**
 * Makes the canvas [Bleed] larger than the page on every side. A layer is cut at its own edge before it is blurred,
 * and then the light at the side of the screen comes out at a third of its strength.
 */
private fun Modifier.bleed(): Modifier = layout { measurable, constraints ->
    val out = Bleed.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * out, constraints.maxHeight + 2 * out))
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-out, -out) }
}

/**
 * The light behind the page: a thin red strip at the left and a green one at the right, and, while the face is dragged,
 * the colour of the side that it leaves, pulled along by the finger.
 */
@Composable
internal fun BoxScope.GlowBehind(drag: SwipeDrag) {
    Light(drag, blur = 4f, alpha = RestAlpha, always = true) { light ->
        drawPath(strip(false, light, 3f), NoRed)
        drawPath(strip(true, light, 3f), YesGreen)
    }
    Light(drag, blur = 14f, alpha = DragAlpha) { light ->
        val right = light.toNo
        drawPath(
            pulled(right, light),
            fromSide(right, if (right) YesGreen else NoRed, light.width, 0f to 0.7f, 0.4f to 0.36f, 1f to 0.06f),
            alpha = light.strength,
        )
    }
}

/** The light over the page: the colour of the side that the face is pushed to, on half the picture and closing round it. */
@Composable
internal fun BoxScope.GlowOver(drag: SwipeDrag) {
    Light(drag, blur = 0f, alpha = DragAlpha) { light ->
        val from = minOf(136f * light.scale, light.edge)
        drawCircle(
            along(light, from, from - 176f * light.scale, 0f to 0.75f, 0.4f to 0.42f, 0.75f to 0.14f, 1f to 0f),
            radius = (136.5f * light.scale).dp.toPx(),
            center = Offset(light.centre.x.dp.toPx(), light.centre.y.dp.toPx()),
            alpha = light.strength,
        )
    }
    Light(drag, blur = 11f, alpha = DragAlpha) { light ->
        val right = !light.toNo
        drawPath(
            magnet(right, light),
            fromSide(right, if (right) YesGreen else NoRed, light.width, 0f to 1f, 0.3f to 0.8f, 1f to 0.45f),
            alpha = light.strength,
        )
    }
    Box(Modifier.matchParentSize().graphicsLayer { alpha = DragAlpha }) {
        for ((thick, blur, late) in listOf(Triple(14f, 6f, 0.45f), Triple(5f, 1.5f, 0.4f))) {
            Light(drag, blur, alpha = 1f) { light ->
                drawPath(
                    ring(light, thick),
                    along(light, minOf(138f * light.scale, light.edge), 138f * light.scale * cos(light.grip), 0f to 1f, 0.45f to 0.9f, 0.75f to late, 1f to 0f),
                )
            }
        }
    }
}
