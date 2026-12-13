package com.villamediana.sound.ui.recap

import android.graphics.Paint
import android.graphics.PathMeasure
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.core.content.res.ResourcesCompat
import com.villamediana.sound.R
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Handwriting drawn by a laser: a bright tip runs along the letters of a script hand, one after
 * another, leaving a glowing trace, and each letter lights up once the laser is through with it.
 * [progress] goes 0..1 (the writing), [clock]
 * keeps the sparks and the glow alive. Lines are split at '\n', centered, and shrunk to fit.
 */
@Composable
internal fun LaserText(
    text: String,
    progress: Float,
    clock: Float,
    size: Dp,
    modifier: Modifier = Modifier,
    ink: Color = StoryText,
    laser: Color = Color(0xFFFF4F9A),
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val typeface = remember { ResourcesCompat.getFont(context, R.font.dancing_script) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val wanted = with(density) { size.toPx() }
        val writing = remember(text, widthPx, wanted, typeface) { Writing.of(text, typeface, wanted, widthPx) }
        Canvas(Modifier.fillMaxWidth().height(with(density) { writing.height.toDp() })) {
            drawWriting(writing, clamp01(progress), clock, ink, laser)
        }
    }
}

/** One stroke of the laser: a closed contour of a letter in writing order. */
private class Trace(val path: android.graphics.Path, val length: Float, val right: Float)

/** The text laid out as outlines, ready to be traced. */
private class Writing(val lines: List<Line>, val height: Float) {
    class Line(val fill: Path, val traces: List<Trace>, val top: Float, val bottom: Float, val left: Float)

    val total: Float = lines.sumOf { l -> l.traces.sumOf { it.length.toDouble() } }.toFloat()

    companion object {
        fun of(text: String, typeface: android.graphics.Typeface?, wanted: Float, width: Float): Writing {
            val texts = text.split('\n')
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.typeface = typeface; textSize = wanted }
            val widest = texts.maxOf { paint.measureText(it) }
            val textSize = min(wanted, wanted * width * 0.94f / widest)
            paint.textSize = textSize
            val step = textSize * 1.18f
            val lines = texts.mapIndexed { i, s ->
                val w = paint.measureText(s)
                val x = (width - w) / 2f
                val baseline = textSize * 0.95f + i * step
                val outline = android.graphics.Path()
                paint.getTextPath(s, 0, s.length, x, baseline, outline)
                Line(outline.asComposePath(), contours(outline), baseline - textSize * 0.95f, baseline + textSize * 0.3f, x)
            }
            return Writing(lines, textSize * 0.95f + (texts.size - 1) * step + textSize * 0.45f)
        }

        /** The outline's contours, each its own path, in the order the font draws them. */
        private fun contours(outline: android.graphics.Path): List<Trace> {
            val measure = PathMeasure(outline, false)
            val out = mutableListOf<Trace>()
            val bounds = RectF()
            do {
                val length = measure.length
                if (length > 0.5f) {
                    val piece = android.graphics.Path()
                    measure.getSegment(0f, length, piece, true)
                    piece.computeBounds(bounds, true)
                    out += Trace(piece, length, bounds.right)
                }
            } while (measure.nextContour())
            return out
        }
    }
}

private fun DrawScope.drawWriting(w: Writing, progress: Float, clock: Float, ink: Color, laser: Color) {
    val finished = progress >= 1f
    var left = if (finished) Float.POSITIVE_INFINITY else progress * w.total
    var tip: Offset? = null
    var tipDir = Offset(1f, 0f)
    val glow = listOf(7.dp(this) to 0.10f, 3.2f.dpf(this) to 0.28f, 1.2f.dpf(this) to 0.95f)
    val pos = FloatArray(2)
    val tan = FloatArray(2)
    for (line in w.lines) {
        var reached = Float.NEGATIVE_INFINITY
        var lineDone = true
        for (trace in line.traces) {
            if (left <= 0f) { lineDone = false; break }
            val drawn = min(left, trace.length)
            left -= drawn
            val path: Path = if (finished || drawn >= trace.length - 0.01f) {
                reached = max(reached, trace.right)
                trace.path.asComposePath()
            } else {
                lineDone = false
                val piece = android.graphics.Path()
                val m = PathMeasure(trace.path, false)
                m.getSegment(0f, drawn, piece, true)
                m.getPosTan(drawn, pos, tan)
                tip = Offset(pos[0], pos[1])
                tipDir = Offset(tan[0], tan[1])
                piece.asComposePath()
            }
            // The burnt trace: a soft glow under a thin bright line, fading as the letters fill.
            val fade = if (progress >= 1f) 0.45f else 1f
            glow.forEach { (width, alpha) ->
                drawPath(path, laser.copy(alpha = alpha * fade), style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        // The letters the laser is through with light up (a soft edge right behind it).
        val edge = if (lineDone) size.width else reached
        if (edge > line.left) {
            val soft = 18.dp(this)
            clipRect(left = 0f, top = line.top - 40f, right = edge, bottom = line.bottom + 40f) {
                drawPath(
                    line.fill,
                    Brush.horizontalGradient(listOf(ink, ink, ink.copy(alpha = if (lineDone) 1f else 0.4f)), startX = 0f, endX = max(edge, soft)),
                )
            }
        }
        if (left <= 0f && !lineDone) break
    }
    // The laser's tip: a white core in a wide pink halo, throwing a few sparks behind it.
    if (finished) return
    val at = tip ?: return
    val r = 3.dp(this)
    drawCircle(Brush.radialGradient(listOf(laser.copy(alpha = 0.55f), Color.Transparent), at, r * 9f), r * 9f, at)
    drawCircle(Brush.radialGradient(listOf(Color.White, laser.copy(alpha = 0.9f), Color.Transparent), at, r * 2.2f), r * 2.2f, at)
    repeat(7) { k ->
        val age = ((clock * 2.6f) + k / 7f) % 1f
        val a = k * 2.39996f + clock * 3f
        val back = Offset(-tipDir.x, -tipDir.y)
        val d = Offset(back.x * 0.6f + cos(a) * 0.8f, back.y * 0.6f + sin(a) * 0.8f)
        val p = at + d * (age * r * 9f) + Offset(0f, age * age * r * 4f)
        drawCircle(Color.White.copy(alpha = (1f - age) * 0.9f), r * 0.45f * (1f - age * 0.6f), p)
        drawCircle(laser.copy(alpha = (1f - age) * 0.35f), r * 1.2f * (1f - age * 0.5f), p)
    }
}

private fun Int.dp(scope: DrawScope): Float = with(scope) { this@dp.toFloat() * density }
private fun Float.dpf(scope: DrawScope): Float = with(scope) { this@dpf * density }
