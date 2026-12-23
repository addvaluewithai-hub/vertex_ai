package app.assara.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.sin

enum class Mood { CALM, SQUEEZING, WORRIED, ASLEEP }

/** The lemon, alive: it blinks while it waits and gets wrung out while it works. */
@Composable
fun LivingLemon(mood: Mood, modifier: Modifier = Modifier) {
    val loop = rememberInfiniteTransition(label = "lemon")
    val squash by loop.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(620, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "squash",
    )
    val blink by loop.animateFloat(
        0f, 0f,
        infiniteRepeatable(keyframes { durationMillis = 3_800; 0f at 3_500; 1f at 3_600; 0f at 3_720 }), label = "blink",
    )
    val drip by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1_240, easing = LinearEasing)), label = "drip")
    Canvas(modifier) {
        val working = mood == Mood.SQUEEZING
        lemon(mood, if (working) squash else 0f, if (mood == Mood.CALM) blink else 0f)
        if (working) drops(drip)
    }
}

/** The lemon standing still, squashed by a fixed amount. */
@Composable
fun StillLemon(squash: Float, modifier: Modifier = Modifier, mood: Mood = Mood.CALM) {
    Canvas(modifier) { lemon(mood, squash, 0f) }
}

private fun DrawScope.lemon(mood: Mood, squash: Float, blink: Float) {
    val unit = size.minDimension
    val a = unit * 0.36f
    val b = unit * 0.33f
    val tip = unit * 0.07f
    val center = Offset(size.width / 2, size.height - b - tip)

    withTransform({
        // Squeezed from above: flatter and wider, standing on the same spot.
        scale(1f + 0.16f * squash, 1f - 0.24f * squash, Offset(center.x, size.height))
        translate(center.x, center.y)
    }) {
        leaf(unit, b + tip)
        val body = outline(a, b, tip)
        drawPath(body, Lemon)
        clipPath(body) {
            drawOval(Color(0xFFF5B90F), Offset(-a * 1.35f, -b * 1.55f), Size(a * 2.5f, b * 2.55f), style = Stroke(unit * 0.09f), alpha = 0.55f)
            drawOval(Color(0xFFFFF0A3), Offset(-a * 0.74f, -b * 0.78f), Size(a * 0.42f, b * 0.5f), alpha = 0.9f)
        }
        face(mood, a, b, unit, blink)
    }
}

private fun outline(a: Float, b: Float, tip: Float) = Path().apply {
    moveTo(0f, -b - tip)
    cubicTo(.22f * a, -b - tip, .26f * a, -b, .52f * a, -.88f * b)
    cubicTo(.88f * a, -.68f * b, a, -.34f * b, a, 0f)
    cubicTo(a, .34f * b, .88f * a, .68f * b, .52f * a, .88f * b)
    cubicTo(.26f * a, b, .22f * a, b + tip, 0f, b + tip)
    cubicTo(-.22f * a, b + tip, -.26f * a, b, -.52f * a, .88f * b)
    cubicTo(-.88f * a, .68f * b, -a, .34f * b, -a, 0f)
    cubicTo(-a, -.34f * b, -.88f * a, -.68f * b, -.52f * a, -.88f * b)
    cubicTo(-.26f * a, -b, -.22f * a, -b - tip, 0f, -b - tip)
    close()
}

private fun DrawScope.leaf(unit: Float, top: Float) {
    val leaf = Path().apply {
        moveTo(0f, -top + unit * .02f)
        cubicTo(unit * .02f, -top - unit * .13f, unit * .16f, -top - unit * .19f, unit * .30f, -top - unit * .15f)
        cubicTo(unit * .26f, -top - unit * .01f, unit * .13f, -top + unit * .05f, 0f, -top + unit * .02f)
        close()
    }
    drawPath(leaf, Color(0xFF8BD450))
    val vein = Path().apply {
        moveTo(unit * .02f, -top)
        quadraticTo(unit * .12f, -top - unit * .09f, unit * .23f, -top - unit * .12f)
    }
    drawPath(vein, Color(0xFF5FA82E), style = Stroke(unit * .012f, cap = StrokeCap.Round))
}

private fun DrawScope.face(mood: Mood, a: Float, b: Float, unit: Float, blink: Float) {
    val line = Stroke(unit * .026f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val eyeX = a * .40f
    val eyeY = -b * .02f
    for (side in listOf(-1f, 1f)) {
        drawOval(Color(0xFFFF9C8A), Offset(side * a * .66f - a * .15f, b * .22f), Size(a * .30f, b * .22f), alpha = .85f)
        val x = side * eyeX
        when (mood) {
            // Eyes screwed shut, like anyone being squeezed.
            Mood.SQUEEZING -> drawPath(
                Path().apply {
                    moveTo(x + side * a * .11f, eyeY - b * .13f)
                    lineTo(x - side * a * .08f, eyeY)
                    lineTo(x + side * a * .11f, eyeY + b * .13f)
                }, Ink, style = line,
            )
            Mood.ASLEEP -> drawArc(Ink, 20f, 140f, false, Offset(x - a * .12f, eyeY - b * .14f), Size(a * .24f, b * .24f), style = line)
            else -> {
                val open = (1f - blink).coerceAtLeast(.08f)
                val h = b * .32f * open
                drawOval(Ink, Offset(x - a * .10f, eyeY - h / 2), Size(a * .20f, h))
                if (open > .6f) drawCircle(Color.White, a * .04f, Offset(x + a * .03f, eyeY - b * .07f))
            }
        }
    }
    val mouth = Path()
    when (mood) {
        Mood.WORRIED -> {
            mouth.moveTo(-a * .15f, b * .46f)
            mouth.quadraticTo(0f, b * .28f, a * .15f, b * .46f)
        }
        Mood.SQUEEZING -> {
            mouth.moveTo(-a * .17f, b * .38f)
            mouth.quadraticTo(-a * .08f, b * .28f, 0f, b * .38f)
            mouth.quadraticTo(a * .08f, b * .48f, a * .17f, b * .38f)
        }
        else -> {
            mouth.moveTo(-a * .17f, b * .30f)
            mouth.quadraticTo(0f, b * .56f, a * .17f, b * .30f)
        }
    }
    drawPath(mouth, Ink, style = line)
}

private fun DrawScope.drops(t: Float) {
    val r = size.minDimension * .028f
    listOf(Triple(-.46f, .0f, .30f), Triple(.47f, .45f, .36f), Triple(-.40f, .7f, .52f)).forEach { (x, delay, from) ->
        val p = (t + delay) % 1f
        val at = Offset(size.width / 2 + x * size.minDimension, size.height * (from + p * .6f))
        drawCircle(Lemon, r * (1f - p * .3f), at, alpha = 1f - p)
    }
}

/** A band of juice with a moving surface. [level] is how much of the height it fills. */
@Composable
fun Juice(level: Float, front: Color, back: Color, modifier: Modifier = Modifier) {
    val phase by rememberInfiniteTransition(label = "juice").animateFloat(
        0f, (2 * PI).toFloat(), infiniteRepeatable(tween(5_200, easing = LinearEasing)), label = "phase",
    )
    Canvas(modifier) {
        val top = size.height * (1f - level)
        wave(top - size.height * .02f, phase + 1.7f, size.height * .022f, back)
        wave(top, -phase, size.height * .02f, front)
    }
}

private fun DrawScope.wave(top: Float, phase: Float, height: Float, color: Color) {
    val path = Path().apply {
        moveTo(0f, size.height)
        var x = 0f
        while (x <= size.width + 12f) {
            lineTo(x, top + height * sin(x / size.width * 2 * PI.toFloat() * 1.25f + phase))
            x += 12f
        }
        lineTo(size.width, size.height)
        close()
    }
    drawPath(path, color)
}
