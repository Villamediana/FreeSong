package com.villamediana.sound.ui.components

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.villamediana.sound.stats.RecapCover
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/*
 * The "living" look first made for the retrospective's card on the Início: soft lights going round,
 * covers gliding past each other in tilted columns, a glint crossing a button. Everything runs on a
 * continuous clock and loops exactly, so nothing ever jumps or starts over.
 */

/** Seconds since this showed up, every frame (an infinite animation: UI tests don't wait on it). */
@Composable
fun rememberFrameSeconds(): State<Float> {
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var start = -1L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                if (start < 0) start = now
                seconds.floatValue = ((now - start) / 1_000_000L) / 1000f
            }
        }
    }
    return seconds
}

/** The three colors of a light: [base] and two neighbors around the color wheel, vivid for the dark. */
data class LightTrio(val a: Color, val b: Color, val c: Color) {
    companion object {
        fun around(base: Color, value: Float = 0.78f): LightTrio =
            LightTrio(turned(base, 0f, value = value), turned(base, 70f, value = value), turned(base, -80f, value = value * 0.77f))

        /** [c] turned [degrees] around the color wheel, kept vivid and mid-bright. */
        fun turned(c: Color, degrees: Float, saturation: Float = 0.62f, value: Float = 0.78f): Color {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c.toArgb(), hsv)
            hsv[0] = ((hsv[0] + degrees) % 360f + 360f) % 360f
            hsv[1] = max(hsv[1], saturation).coerceAtMost(0.9f)
            hsv[2] = value
            return Color(android.graphics.Color.HSVToColor(hsv))
        }
    }
}

/**
 * Three soft lights going round behind the content, one turn every [periodSeconds] (a full turn
 * ends where it began: no seam). [strength] scales how much they show; [reach] their size.
 */
fun Modifier.livingLight(clock: State<Float>, light: LightTrio, strength: Float = 0.85f, periodSeconds: Float = 16f, reach: Float = 1f): Modifier =
    drawBehind { drawLights(clock.value, light, strength, periodSeconds, reach) }

/** The lights of [livingLight], drawn over the top [h] px of the scope (all of it by default). */
fun DrawScope.drawLights(seconds: Float, light: LightTrio, strength: Float = 0.85f, periodSeconds: Float = 16f, reach: Float = 1f, h: Float = size.height) {
    val turn = (seconds / periodSeconds) * 2f * PI.toFloat()
    fun blob(color: Color, x: Float, y: Float, r: Float) =
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = strength), Color.Transparent), Offset(x, y), r), r, Offset(x, y))
    val w = size.width
    blob(light.a, w * (0.22f + 0.12f * cos(turn)), h * (0.35f + 0.25f * sin(turn)), w * 0.55f * reach)
    blob(light.b, w * (0.75f + 0.1f * sin(turn * 2f)), h * (0.7f + 0.2f * cos(turn)), w * 0.5f * reach)
    blob(light.c, w * (0.55f + 0.15f * cos(turn + 2f)), h * (0.1f + 0.2f * sin(turn + 1f)), w * 0.45f * reach)
}

/**
 * A glint crossing the content now and then: a light band sweeps over it in 1.6 s, then rests
 * [restSeconds] (off the edge, so the restart is never seen).
 */
fun Modifier.glint(clock: State<Float>, restSeconds: Float = 2.2f, alpha: Float = 0.75f): Modifier = drawWithContent {
    drawContent()
    val cycle = 1.6f + restSeconds
    val p = ((clock.value % cycle) / 1.6f).coerceAtMost(1f)
    if (p >= 1f) return@drawWithContent
    val eased = 1f - (1f - p) * (1f - p)
    val x = size.width * (-0.5f + 2f * eased)
    drawRect(
        Brush.linearGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = alpha), Color.Transparent),
            start = Offset(x - size.height, 0f),
            end = Offset(x + size.height, size.height),
        ),
    )
}

/**
 * Tilted columns of covers gliding past each other, up and down, without end: each column loops its
 * own covers, so wrapping after a whole round shows exactly the same picture. [tilesPerSecond] is
 * how fast the side columns go (the middle ones twice that).
 */
@Composable
fun CoverGlide(
    covers: List<RecapCover>,
    clock: State<Float>,
    modifier: Modifier = Modifier,
    tile: Dp = 66.dp,
    gap: Dp = 8.dp,
    columns: Int = 3,
    tilt: Float = -14f,
    zoom: Float = 1.25f,
    corner: Dp = 10.dp,
    tilesPerSecond: Float = 0.1f,
) {
    if (covers.isEmpty()) return
    val lanes = remember(covers, columns) {
        List(columns) { col ->
            covers.filterIndexed { i, _ -> i % columns == col }
                .ifEmpty { List(covers.size) { covers[(it + col) % covers.size] } }
        }
    }
    Box(modifier.graphicsLayer { rotationZ = tilt; scaleX = zoom; scaleY = zoom }, contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.wrapContentHeight(unbounded = true)) {
            for (col in 0 until columns) {
                val seq = lanes[col]
                val down = col % 2 == 0
                Column(
                    verticalArrangement = Arrangement.spacedBy(gap),
                    modifier = Modifier.wrapContentHeight(unbounded = true).graphicsLayer {
                        val stride = (tile + gap).toPx()
                        val round = seq.size * stride
                        val travelled = clock.value * stride * tilesPerSecond * (1f + col % 2) + col * stride / 3f
                        val d = travelled % round
                        translationY = if (down) d - round / 2f else round / 2f - d
                    },
                ) {
                    // One round of the column's covers plus enough to fill the frame on either end.
                    for (row in 0 until seq.size + 5) {
                        val cover = seq[row % seq.size]
                        Cover(cover.cover, Modifier.size(tile), seed = cover.seed, shape = RoundedCornerShape(corner))
                    }
                }
            }
        }
    }
}
