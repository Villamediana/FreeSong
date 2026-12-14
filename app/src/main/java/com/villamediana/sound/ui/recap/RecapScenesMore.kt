package com.villamediana.sound.ui.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.villamediana.sound.R
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapGenreSide
import com.villamediana.sound.stats.RecapStoryPlan
import com.villamediana.sound.ui.components.Cover
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

private fun mix(a: Color, b: Color, k: Float) = androidx.compose.ui.graphics.lerp(a, b, k)

// ---------------------------------------------------------------- the biggest contradiction

/**
 * The two genres furthest apart, one above the other like two records on a shelf, a quiet "vs"
 * between them. The first one turns and shines while its song plays; at
 * [RecapStoryPlan.CONTRAST_SWITCH] it rests and the other one takes over; at the end both are lit.
 */
@Composable
internal fun ContrastScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val c = r.contrast ?: return
    val switch = RecapStoryPlan.CONTRAST_SWITCH
    val settle = 8.4f
    val toB = easeInOut(phase(t, switch - 0.2f, 0.8f))
    val both = easeInOut(phase(t, settle, 0.9f))
    val litA = lerp(1f - toB, 1f, both)
    val litB = lerp(toB, 1f, both)
    // Each record turns only while its song plays (a function of t: a pause stops it).
    val spinA = 32f * t.coerceAtMost(switch) + 32f * (t - settle).coerceAtLeast(0f)
    val spinB = 32f * (t - switch).coerceAtLeast(0f)
    Stage {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Caps(stringResource(R.string.recap_contrast_label), t, 0.2f, StoryText.copy(alpha = 0.85f))
            Spacer(Modifier.height(u(8f)))
            ContrastSide(c.a, glow.a, litA, spinA, t, 0.5f, clock, mirrored = false)
            Versus(t, 1.1f, flip = toB)
            ContrastSide(c.b, glow.b, litB, spinB, t, 1.4f, clock, mirrored = true)
            Spacer(Modifier.height(u(9f)))
            Kinetic(stringResource(R.string.recap_contrast_line, c.a.genre, c.b.genre), t, settle + 0.3f, Lead.copy(fontSize = usp(5.2f)), color = StoryText)
        }
    }
}

/** One side: its record (turning when it plays) and its genre, its share, its song. */
@Composable
private fun ContrastSide(side: RecapGenreSide, color: Color, lit: Float, spin: Float, t: Float, start: Float, clock: Float, mirrored: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val e = easeOut(phase(t, start, 0.8f))
                // The one waiting rests in the dark, a little smaller. Alpha on each drawing: a layer would cut the glow.
                alpha = e * (0.35f + 0.65f * lit)
                translationY = (1f - e) * 30.dp.toPx()
                val s = 0.93f + 0.07f * lit
                scaleX = s
                scaleY = s
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mirrored) {
            SideWords(side, color, lit, clock, mirrored = true, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(u(5f)))
            SideRecord(side, color, lit, spin)
        } else {
            SideRecord(side, color, lit, spin)
            Spacer(Modifier.width(u(5f)))
            SideWords(side, color, lit, clock, mirrored = false, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun SideRecord(side: RecapGenreSide, color: Color, lit: Float, spin: Float) {
    Box(
        Modifier.size(u(34f)).drawBehind {
            val r = size.minDimension * 0.95f
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.15f + 0.6f * lit), Color.Transparent), center, r), r)
        },
        contentAlignment = Alignment.Center,
    ) {
        Vinyl(side.song?.cover, side.song?.title ?: side.genre, u(34f), spin)
    }
}

@Composable
private fun SideWords(side: RecapGenreSide, color: Color, lit: Float, clock: Float, mirrored: Boolean, modifier: Modifier) {
    Column(modifier, horizontalAlignment = if (mirrored) Alignment.End else Alignment.Start) {
        val size = when {
            side.genre.length > 9 -> 7.2f
            side.genre.length > 6 -> 9f
            else -> 11f
        }
        Text(side.genre, style = Huge.copy(fontSize = usp(size)), color = StoryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.recap_contrast_share, (side.share * 100).roundToInt()), style = Lead.copy(fontSize = usp(3.8f)), color = StoryMuted, maxLines = 1)
        val song = side.song ?: return@Column
        Spacer(Modifier.height(u(2f)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!mirrored) {
                Bars(clock, lit, color)
                Spacer(Modifier.width(u(2f)))
            }
            Text(song.title, style = Lead.copy(fontSize = usp(3.6f)), color = StoryText.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (mirrored) {
                Spacer(Modifier.width(u(2f)))
                Bars(clock, lit, color)
            }
        }
        Text(song.artist, style = Lead.copy(fontSize = usp(3.3f)), color = StoryMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A tiny meter: dances while its song plays, lies flat otherwise. */
@Composable
private fun Bars(clock: Float, lit: Float, color: Color) {
    Meter(clock, energy = 0.9f * lit, color = mix(color, StoryText, 0.5f), modifier = Modifier.width(u(5.5f)).height(u(3.6f)), count = 4)
}

/** A thin line with "vs" in the middle; the badge turns over when the songs change places. */
@Composable
private fun Versus(t: Float, start: Float, flip: Float) {
    val grow = easeOut(phase(t, start, 0.9f))
    Row(Modifier.fillMaxWidth().padding(vertical = u(6f)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).graphicsLayer { scaleX = grow; transformOrigin = TransformOrigin(1f, 0.5f) }.background(Color.White.copy(alpha = 0.22f)))
        Box(
            Modifier
                .padding(horizontal = u(3f))
                .size(u(11f))
                .pop(t, start, 0.7f)
                .graphicsLayer { rotationY = 360f * flip }
                .border(1.2.dp, Color.White.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("vs", style = Big.copy(fontSize = usp(4.4f)), color = StoryText)
        }
        Box(Modifier.weight(1f).height(1.dp).graphicsLayer { scaleX = grow; transformOrigin = TransformOrigin(0f, 0.5f) }.background(Color.White.copy(alpha = 0.22f)))
    }
}

// ---------------------------------------------------------------- the musical passport

/** How many countries the plane visits, and how many flags the passport shows at the end. */
private const val STOPS = 5
private const val FLAGS = 12

/** How close the camera flies: the screen shows [WorldDots.COLS] / this cells across. */
private const val NEAR = 3.4f

/** The film's timing: boarding at home, then a leg per country (flight, then the landing), then the pull-back. */
private class Trip(val legs: Int) {
    val intro = 1.8f
    val leg = if (legs == 0) 0f else (12f / legs).coerceAtMost(3.4f)
    val fly = leg * 0.48f
    val end = intro + legs * leg

    /** When the plane lands at stop [i] (0 = home, already there). */
    fun landing(i: Int): Float = if (i == 0) 0f else intro + (i - 1) * leg + fly

    /** When the plane leaves stop [i]. */
    fun departure(i: Int): Float = if (i >= legs) Float.MAX_VALUE else intro + i * leg
}

/**
 * The trip, as a film: the camera rides with a plane from home to each country the year's music
 * came from (most heard first). Each landing lights the land around it and shows the country, its
 * flag and its artists; then the plane takes off again. At the end the camera pulls back to the
 * whole world, every country lit, and the count.
 */
@Composable
internal fun PassportScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val countries = r.countries
    if (countries.isEmpty()) return
    val home = remember { Locale.getDefault().country.uppercase().takeIf { WorldDots.center(it) != null } }
    val codes = remember(countries) { countries.map { it.code } }
    // From home (or the most heard country) to the most heard countries.
    val route = remember(codes, home) {
        val known = codes.filter { WorldDots.center(it) != null }
        val start = home ?: known.firstOrNull()
        if (start == null) emptyList() else listOf(start) + known.filter { it != start }.take(STOPS)
    }
    val trip = remember(route) { Trip((route.size - 1).coerceAtLeast(0)) }
    val cells = remember(route) { route.mapNotNull { cellOf(it) } }
    val byCode = remember(countries) { countries.associateBy { it.code } }
    val pin = mix(glow.b, StoryText, 0.15f)
    val plane = rememberVectorPainter(Icons.Rounded.Flight)
    val pullBack = easeInOut(phase(t, trip.end, 1.6f))
    val outro = t >= trip.end
    // Countries reached so far (home counts when its music is in the year).
    val visited = route.indices.filter { t >= trip.landing(it) + 0.1f && route[it] in byCode }.map { route[it] }
    val rest = codes.filter { it !in route }
    val restAt = trip.end + 0.9f
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = easeOut(phase(t, 0f, 0.7f)) }) {
            // ------------------------------------------------ the camera
            // The last shot: every country reached in the frame, as close as it fits.
            val all = cells + rest.mapNotNull { cellOf(it) }
            val whole = if (all.isEmpty()) Offset(WorldDots.COLS / 2f, WorldDots.ROWS / 2f) else Offset((all.minOf { it.x } + all.maxOf { it.x }) / 2f, (all.minOf { it.y } + all.maxOf { it.y }) / 2f)
            val wholeZoom = if (all.isEmpty()) 1f else minOf(
                WorldDots.COLS / (all.maxOf { it.x } - all.minOf { it.x } + 16f),
                0.42f * (h / w) * WorldDots.COLS / (all.maxOf { it.y } - all.minOf { it.y } + 8f),
            ).coerceIn(1f, 2.4f)
            var cam: Offset
            var zoom: Float
            var planeAt: Offset? = cells.lastOrNull()
            var planeAngle = 0f
            var altitude = 0f
            // The plane shows while it flies: at home and on landing it gives the place to the pin.
            var planeAlpha = 0f
            var legIndex = -1
            var legK = 0f
            if (trip.legs == 0 || t < trip.intro) {
                cam = cells.firstOrNull() ?: whole
                // A slow push-in on home.
                zoom = NEAR * (1.18f - 0.18f * easeOut(phase(t, 0f, trip.intro)))
                planeAt = cells.firstOrNull()
                if (trip.legs == 0) zoom = exp(lerp(ln(zoom), ln(wholeZoom), pullBack)).also { cam = cam + (whole - cam) * pullBack }
            } else if (!outro) {
                val i = ((t - trip.intro) / trip.leg).toInt().coerceIn(0, trip.legs - 1)
                val from = cells[i]
                val to = cells[i + 1]
                val p = phase(t, trip.departure(i), trip.fly)
                val k = easeInOut(p)
                legIndex = i
                legK = k
                val pos = arcPoint(from, to, k)
                cam = pos
                // The camera pulls back mid-flight to show both ends, then comes close again.
                val dx = abs(to.x - from.x)
                val dy = abs(to.y - from.y) + (to - from).getDistance() * 0.28f
                val far = minOf(NEAR, WorldDots.COLS / (dx * 1.3f + 10f), (h / w) * WorldDots.COLS / (dy * 1.3f + 10f)).coerceAtLeast(1f)
                val bow = sin(PI.toFloat() * k)
                zoom = if (p >= 1f) NEAR * (1f + 0.05f * phase(t, trip.landing(i + 1), trip.leg - trip.fly)) else exp(lerp(ln(NEAR), ln(far), bow))
                planeAt = pos
                altitude = if (p < 1f) bow else 0f
                planeAlpha = if (p < 1f) clamp01(p * 8f) else 1f - phase(t, trip.landing(i + 1), 0.3f)
                val ahead = arcPoint(from, to, (k + 0.02f).coerceAtMost(1f))
                val back = arcPoint(from, to, (k - 0.02f).coerceAtLeast(0f))
                planeAngle = atan2(ahead.y - back.y, ahead.x - back.x) * 180f / PI.toFloat() + 90f
            } else {
                // The pull-back to the whole world.
                val last = cells.lastOrNull() ?: whole
                cam = last + (whole - last) * pullBack
                zoom = exp(lerp(ln(NEAR), ln(wholeZoom), pullBack))
            }
            val cell = w * zoom / WorldDots.COLS
            val anchor = Offset(w / 2f, h * 0.44f)
            fun screen(p: Offset) = anchor + (p - cam) * cell

            // ------------------------------------------------ the land, a dot a cell, lit around the countries reached
            val lit = ArrayList<Triple<Offset, Float, Float>>() // center (cells), radius (cells), since
            route.forEachIndexed { i, code -> if (code in byCode && i < cells.size) lit += Triple(cells[i], 3.2f, trip.landing(i)) }
            if (outro) rest.forEachIndexed { i, code -> cellOf(code)?.let { lit += Triple(it, 2.6f, restAt + i * 0.08f) } }
            val dim = ArrayList<Offset>(2000)
            val colMin = (cam.x - anchor.x / cell - 1).toInt().coerceAtLeast(0)
            val colMax = (cam.x + (w - anchor.x) / cell + 1).toInt().coerceAtMost(WorldDots.COLS - 1)
            val rowMin = (cam.y - anchor.y / cell - 1).toInt().coerceAtLeast(0)
            val rowMax = (cam.y + (h - anchor.y) / cell + 1).toInt().coerceAtMost(WorldDots.ROWS - 1)
            val dot = cell * 0.56f
            for (row in rowMin..rowMax) for (col in colMin..colMax) {
                if (!WorldDots.land(col, row)) continue
                val c = Offset(col + 0.5f, row + 0.5f)
                var glowK = 0f
                for ((center, radius, since) in lit) {
                    val grown = radius * easeOut(phase(t, since, 0.9f))
                    if (grown <= 0f) continue
                    val d = (c - center).getDistance()
                    if (d < grown) glowK = maxOf(glowK, 1f - d / (radius + 0.6f))
                }
                if (glowK > 0f) {
                    drawCircle(mix(Color.White.copy(alpha = 0.26f), pin, (0.35f + glowK).coerceAtMost(1f)), dot / 2f, screen(c))
                } else {
                    dim += screen(c)
                }
            }
            drawPoints(dim, PointMode.Points, Color.White.copy(alpha = 0.26f), strokeWidth = dot, cap = StrokeCap.Round)

            // ------------------------------------------------ the routes flown
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
            for (i in 0 until trip.legs) {
                val done = when {
                    outro || i < legIndex -> 1f
                    i == legIndex -> legK
                    else -> 0f
                }
                if (done <= 0f) continue
                val path = Path()
                val steps = 32
                for (s in 0..steps) {
                    val q = screen(arcPoint(cells[i], cells[i + 1], done * s / steps))
                    if (s == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
                }
                drawPath(path, Color.White.copy(alpha = 0.6f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash))
            }

            // ------------------------------------------------ the pins
            val pinR = 5.dp.toPx()
            cells.forEachIndexed { i, c ->
                val at = trip.landing(i)
                val k = if (i == 0) 1f else phase(t, at, 0.45f)
                if (k <= 0f) return@forEachIndexed
                val p = screen(c)
                drawCircle(StoryText, pinR * 1.5f * backOut(k), p)
                drawCircle(if (route[i] in byCode) pin else StoryMuted, pinR * backOut(k), p)
                val ring = phase(t, at, 1.3f)
                if (i > 0 && ring < 1f) drawCircle(StoryText.copy(alpha = 0.7f * (1f - ring)), pinR * (1.5f + 9f * easeOut(ring)), p, style = Stroke(1.5.dp.toPx()))
            }
            if (outro) rest.forEachIndexed { i, code ->
                val c = cellOf(code) ?: return@forEachIndexed
                val k = phase(t, restAt + i * 0.08f, 0.4f)
                if (k > 0f) {
                    drawCircle(StoryText, pinR * 1.2f * backOut(k), screen(c))
                    drawCircle(pin, pinR * 0.8f * backOut(k), screen(c))
                }
            }

            // ------------------------------------------------ clouds rushing past while flying
            if (altitude > 0f) {
                val rnd = Random(legIndex * 7919 + 13)
                val rad = planeAngle * PI.toFloat() / 180f
                val dir = Offset(sin(rad), -cos(rad))
                repeat(6) {
                    val base = Offset(rnd.nextFloat() * w, rnd.nextFloat() * h)
                    val travel = (legK * 2.4f + rnd.nextFloat()) % 1.4f - 0.2f
                    val p = base - dir * (travel * h * 1.2f)
                    val at = Offset(((p.x % w) + w) % w, ((p.y % h) + h) % h)
                    val radius = w * (0.18f + rnd.nextFloat() * 0.16f)
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.13f * altitude), Color.Transparent), at, radius), radius, at)
                }
            }

            // ------------------------------------------------ the plane, its shadow on the ground below
            val pa = planeAt
            if (pa != null && planeAlpha > 0f) {
                val fade = planeAlpha
                val size = 34.dp.toPx() * (0.82f + 0.3f * altitude)
                val p = screen(pa)
                val shadow = Offset(10.dp.toPx(), 22.dp.toPx()) * altitude
                translate(p.x - size / 2f + shadow.x, p.y - size / 2f + shadow.y) {
                    rotate(planeAngle, Offset(size / 2f, size / 2f)) {
                        with(plane) { draw(Size(size, size), alpha = 0.3f * altitude * fade, colorFilter = ColorFilter.tint(Color.Black)) }
                    }
                }
                translate(p.x - size / 2f, p.y - size / 2f) {
                    rotate(planeAngle, Offset(size / 2f, size / 2f)) {
                        with(plane) { draw(Size(size, size), alpha = fade, colorFilter = ColorFilter.tint(StoryText)) }
                    }
                }
            }

            // ------------------------------------------------ the film's frame: darker on top and at the bottom, for the words
            drawRect(Brush.verticalGradient(listOf(StoryInk.copy(alpha = 0.7f), Color.Transparent), 0f, h * 0.22f), size = Size(w, h * 0.22f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, StoryInk.copy(alpha = 0.8f)), h * 0.6f, h), topLeft = Offset(0f, h * 0.6f), size = Size(w, h * 0.4f))
        }

        // ------------------------------------------------ words over the film
        Column(
            Modifier.fillMaxWidth().padding(top = 96.dp).padding(horizontal = u(7f)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Caps(stringResource(R.string.recap_passport_label), t, 0.2f, StoryText.copy(alpha = 0.85f))
            Spacer(Modifier.height(u(2f)))
            // The passport filling up: a flag for each country reached.
            val flags = if (outro) (visited + codes.filter { it !in visited }).take(FLAGS) else visited
            Row(horizontalArrangement = Arrangement.spacedBy(u(1.2f)), verticalAlignment = Alignment.CenterVertically) {
                flags.forEachIndexed { i, code ->
                    val at = if (code in visited) trip.landing(route.indexOf(code)) + 0.1f else restAt + i * 0.08f
                    Text(flagOf(code), style = Lead.copy(fontSize = usp(5.2f)), modifier = Modifier.pop(t, at, 0.5f, 0.2f))
                }
                if (outro && codes.size > FLAGS) {
                    Text("+${codes.size - FLAGS}", style = Big.copy(fontSize = usp(4f)), color = StoryMuted, modifier = Modifier.rise(t, restAt + 0.9f))
                }
            }
        }
        // Boarding: the title over home.
        val boarding = if (trip.legs > 0) 1f - easeOut(phase(t, trip.intro - 0.3f, 0.4f)) else 0f
        if (boarding > 0f) {
            Box(Modifier.fillMaxSize().padding(horizontal = u(8f)).graphicsLayer { alpha = boarding }, contentAlignment = Alignment.Center) {
                Kinetic(stringResource(R.string.recap_passport_title), t, 0.3f, Big.copy(fontSize = usp(9f)), modifier = Modifier.offset(y = u(34f)))
            }
        }
        // Each country as the plane lands: its flag, its name, its artists.
        route.forEachIndexed { i, code ->
            if (i == 0 && trip.legs > 0) return@forEachIndexed
            val country = byCode[code] ?: return@forEachIndexed
            val from = trip.landing(i) - 0.1f
            val until = if (i == route.lastIndex) trip.end + 0.2f else trip.departure(i) + 0.1f
            if (t < from || t > until + 0.4f) return@forEachIndexed
            val out = easeOut(phase(t, until, 0.35f))
            StopCard(
                code, country.artists, t, from,
                Modifier.align(Alignment.BottomCenter).padding(bottom = u(26f)).graphicsLayer { alpha = 1f - out; translationY = -out * 20.dp.toPx() },
            )
        }
        // The end: the whole world, the count, the line.
        if (outro) {
            val counted = (visited.size + (codes.size - visited.size) * easeOut(phase(t, restAt, 1.2f))).roundToInt()
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = u(24f)).padding(horizontal = u(8f)), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    pluralStringResource(R.plurals.recap_passport_countries, counted, counted),
                    style = Huge.copy(fontSize = usp(13f)),
                    color = StoryText,
                    modifier = Modifier.rise(t, trip.end + 0.7f, 0.8f, 30.dp),
                )
                Spacer(Modifier.height(u(3f)))
                Kinetic(stringResource(R.string.recap_passport_line), t, trip.end + 2.2f, Lead.copy(fontSize = usp(5f)), color = StoryText)
            }
        }
    }
}

/** A country arriving on screen: big flag, its name, the artists that brought it. */
@Composable
private fun StopCard(code: String, artists: List<String>, t: Float, start: Float, modifier: Modifier) {
    val name = remember(code) { Locale("", code).getDisplayCountry(Locale.getDefault()) }
    Column(modifier.padding(horizontal = u(8f)), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(flagOf(code), style = Lead.copy(fontSize = usp(14f)), modifier = Modifier.pop(t, start, 0.6f, 0.3f))
        Spacer(Modifier.height(u(1f)))
        Text(name, style = Huge.copy(fontSize = usp(if (name.length > 12) 8f else 11f)), color = StoryText, textAlign = TextAlign.Center, maxLines = 2, modifier = Modifier.rise(t, start + 0.1f, 0.6f, 24.dp))
        if (artists.isNotEmpty()) {
            Spacer(Modifier.height(u(1f)))
            Text(artists.take(2).joinToString(" · "), style = Lead.copy(fontSize = usp(4.6f)), color = StoryMuted, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.rise(t, start + 0.25f))
        }
    }
}

/** A country's place on the map, in cells. */
private fun cellOf(code: String): Offset? =
    WorldDots.center(code)?.let { (lon, lat) -> WorldDots.place(lon, lat).let { (x, y) -> Offset(x * WorldDots.COLS, y * WorldDots.ROWS) } }

/** A point [k] (0..1) along the arc from [a] to [b], bowed upward like a flight on a flat map. */
private fun arcPoint(a: Offset, b: Offset, k: Float): Offset {
    val c = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f - (b - a).getDistance() * 0.28f)
    val u = 1f - k
    return Offset(u * u * a.x + 2 * u * k * c.x + k * k * b.x, u * u * a.y + 2 * u * k * c.y + k * k * b.y)
}

/** A flag from a country code (its two regional letters). */
internal fun flagOf(code: String): String =
    code.uppercase().filter { it in 'A'..'Z' }.take(2).map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")

// ---------------------------------------------------------------- the song that kidnapped you

/**
 * The song played the most times in one day: its cover with a light running round it, once a
 * play, faster and faster as the count goes up; then the outline rests, full, and the day stays.
 */
@Composable
internal fun HostageScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val h = r.hostage ?: return
    val pattern = stringResource(R.string.recap_date_pattern)
    val day = remember(h.day, pattern) { h.day.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault())) }
    val loops = h.dayPlays * easeOut(phase(t, 1.6f, 3.4f))
    val count = loops.toInt().coerceAtLeast(if (t >= 1.6f) 1 else 0)
    val done = loops >= h.dayPlays - 0.001f
    Stage {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Kinetic(stringResource(R.string.recap_hostage_label), t, 0.2f, Big.copy(fontSize = usp(8f)))
            Spacer(Modifier.height(u(6f)))
            Box(Modifier.size(u(62f)).pop(t, 0.6f, 0.9f, 0.5f), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val inset = 2.dp.toPx()
                    val corner = 26.dp.toPx()
                    val outline = Path().apply {
                        addRoundRect(RoundRect(inset, inset, size.width - inset, size.height - inset, CornerRadius(corner, corner)))
                    }
                    val r0 = size.minDimension * 0.75f
                    drawCircle(Brush.radialGradient(listOf(glow.a.copy(alpha = 0.7f), Color.Transparent), center, r0), r0)
                    drawPath(outline, Color.White.copy(alpha = 0.14f), style = Stroke(3.dp.toPx()))
                    val stroke = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round)
                    if (done) {
                        drawPath(outline, StoryText.copy(alpha = 0.9f), style = stroke)
                    } else if (loops > 0f) {
                        // A comet running round: a bright head and its tail.
                        val measure = PathMeasure().apply { setPath(outline, false) }
                        val length = measure.length
                        val head = (loops % 1f) * length
                        val from = head - length * 0.35f
                        val seg = Path()
                        if (from >= 0f) {
                            measure.getSegment(from, head, seg, true)
                        } else {
                            measure.getSegment(length + from, length, seg, true)
                            measure.getSegment(0f, head, seg, true)
                        }
                        drawPath(seg, StoryText.copy(alpha = 0.95f), style = stroke)
                    }
                }
                Cover(h.song.cover, Modifier.size(u(50f)), seed = h.song.title, shape = RoundedCornerShape(u(3.5f)))
                // The repeat-one sign on the corner, turning with the count.
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(u(13f))
                        .pop(t, 1.3f, 0.7f, 0.2f)
                        .clip(CircleShape)
                        .background(StoryText),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.RepeatOne, null,
                        tint = mix(glow.a, StoryInk, 0.35f),
                        modifier = Modifier.size(u(8f)),
                    )
                }
            }
            Spacer(Modifier.height(u(6f)))
            Text(h.song.title, style = Huge.copy(fontSize = usp(if (h.song.title.length > 16) 8.5f else 11f)), color = StoryText, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.rise(t, 1.0f, 0.8f, 30.dp))
            Text(h.song.artist, style = Lead.copy(fontSize = usp(4.8f)), color = StoryMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.rise(t, 1.2f))
            Spacer(Modifier.height(u(5f)))
            Text(
                pluralStringResource(R.plurals.recap_hostage_times, count, count),
                style = Big.copy(fontSize = usp(5.4f)),
                color = StoryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.pop(t, 1.6f, 0.6f).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = u(5f), vertical = u(2f)),
            )
            Spacer(Modifier.height(u(1.5f)))
            Text(day, style = Lead.copy(fontSize = usp(4.2f)), color = StoryMuted, modifier = Modifier.rise(t, 5.0f))
            Spacer(Modifier.height(u(5f)))
            Kinetic(stringResource(R.string.recap_hostage_line), t, 5.6f, Lead.copy(fontSize = usp(5f)), color = StoryText)
        }
    }
}
