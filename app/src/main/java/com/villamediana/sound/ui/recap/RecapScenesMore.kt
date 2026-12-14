package com.villamediana.sound.ui.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WbSunny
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.villamediana.sound.R
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapGenreSide
import com.villamediana.sound.stats.RecapPersonaType
import com.villamediana.sound.stats.RecapStoryPlan
import com.villamediana.sound.ui.components.Cover
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// ---------------------------------------------------------------- the biggest contradiction

/**
 * The two genres furthest apart, face to face: the screen cut in two by a crackling seam, each
 * half in its own light. The first half takes the screen while its song plays, then the seam swings
 * and the other one does ([RecapStoryPlan.CONTRAST_SWITCH]); at the end they share it.
 */
@Composable
internal fun ContrastScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val c = r.contrast ?: return
    val switch = RecapStoryPlan.CONTRAST_SWITCH
    val settle = 8.4f
    // Where the seam sits: 0.5 shared, more → the first half's, less → the second's.
    val toA = easeInOut(phase(t, 0.9f, 0.9f))
    val toB = easeInOut(phase(t, switch, 0.8f))
    val even = easeInOut(phase(t, settle, 0.9f))
    val mid = 0.5f + 0.13f * toA - 0.26f * toB + 0.13f * even
    // How lit each half is: the one playing shines, the other waits in the dark.
    val litA = androidx.compose.ui.util.lerp(androidx.compose.ui.util.lerp(1f, 0.4f, toB), 0.85f, even)
    val litB = androidx.compose.ui.util.lerp(androidx.compose.ui.util.lerp(0.4f, 1f, toB), 0.85f, even)
    val colorA = glow.a
    val colorB = glow.b
    val open = easeOut(phase(t, 0f, 0.9f))
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val tilt = h * 0.14f
            val yL = h * mid + tilt
            val yR = h * mid - tilt
            // The halves come in from the top and the bottom.
            val gap = (1f - open) * h * 0.5f
            val a = Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, yR - gap); lineTo(0f, yL - gap); close() }
            val b = Path().apply { moveTo(0f, yL + gap); lineTo(w, yR + gap); lineTo(w, h); lineTo(0f, h); close() }
            drawPath(a, Brush.verticalGradient(listOf(colorA.copy(alpha = 0.55f * litA.coerceAtMost(1f)), colorA.copy(alpha = 0.18f * litA.coerceAtMost(1f))), 0f, yL))
            drawPath(b, Brush.verticalGradient(listOf(colorB.copy(alpha = 0.16f * litB), colorB.copy(alpha = 0.55f * litB)), yR, h))
            // Each half's own movement: light sweeping across in its direction.
            clipPath(a) {
                for (i in 0 until 5) {
                    val x = ((clock * 0.06f + i / 5f) % 1f) * (w + 400f) - 200f
                    drawLine(Color.White.copy(alpha = 0.05f * litA.coerceAtMost(1f)), Offset(x, 0f), Offset(x - 220f, h), strokeWidth = 34f)
                }
            }
            clipPath(b) {
                for (i in 0 until 5) {
                    val x = w + 200f - ((clock * 0.06f + i / 5f) % 1f) * (w + 400f)
                    drawLine(Color.White.copy(alpha = 0.05f * litB.coerceAtMost(1f)), Offset(x, 0f), Offset(x + 220f, h), strokeWidth = 34f)
                }
            }
            // The seam: a crackling line of light, sharper when the songs change places.
            if (open > 0.98f) {
                val crack = 0.4f + 0.6f * (1f - abs(t - switch).coerceAtMost(1f)) + 0.3f * (1f - phase(t, 0.9f, 0.6f))
                val seam = Path()
                val steps = 26
                for (i in 0..steps) {
                    val x = w * i / steps
                    val y = yL + (yR - yL) * i / steps + sin(i * 2.3f + clock * 9f) * 6.dp.toPx() * crack * (if (i == 0 || i == steps) 0f else 1f)
                    if (i == 0) seam.moveTo(x, y) else seam.lineTo(x, y)
                }
                drawPath(seam, Color.White.copy(alpha = 0.22f * crack), style = Stroke(10.dp.toPx(), cap = StrokeCap.Round))
                drawPath(seam, Color.White.copy(alpha = 0.9f), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Column(Modifier.fillMaxSize().padding(top = 92.dp, bottom = 36.dp).padding(horizontal = u(7f))) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Caps(stringResource(R.string.recap_contrast_label), t, 0.2f, StoryText.copy(alpha = 0.85f)) }
            Spacer(Modifier.height(u(5f)))
            ContrastSide(c.a, t, clock, start = 1.0f, playing = (t in 0.9f..switch) && toB < 0.5f, alignEnd = false, lit = litA.coerceAtMost(1f))
            Spacer(Modifier.weight(1f))
            // "VS" right on the seam.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "VS",
                    style = Huge.copy(fontSize = usp(9f)),
                    color = StoryInk,
                    modifier = Modifier
                        .pop(t, 1.0f, 0.8f, 0.2f)
                        .graphicsLayer { rotationZ = -8f + 4f * sin(clock * 1.3f) + (if (t > switch) (1f - easeOut(phase(t, switch, 0.6f))) * 25f else 0f) }
                        .clip(CircleShape)
                        .background(StoryText)
                        .padding(horizontal = u(4.5f), vertical = u(2.5f)),
                )
            }
            Spacer(Modifier.weight(1f))
            ContrastSide(c.b, t, clock, start = switch - 0.2f, playing = t >= switch, alignEnd = true, lit = litB.coerceAtMost(1f))
            Spacer(Modifier.height(u(5f)))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Kinetic(stringResource(R.string.recap_contrast_line, c.a.genre, c.b.genre), t, settle + 0.4f, Big.copy(fontSize = usp(5.6f)))
            }
        }
    }
}

@Composable
private fun ContrastSide(side: RecapGenreSide, t: Float, clock: Float, start: Float, playing: Boolean, alignEnd: Boolean, lit: Float) {
    val align = if (alignEnd) Alignment.End else Alignment.Start
    // The dimming goes on each drawing (no layer of the column's size: it would cut what slides in past its edge).
    Column(
        Modifier.fillMaxWidth().graphicsLayer {
            alpha = 0.55f + 0.45f * lit
            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        },
        horizontalAlignment = align,
    ) {
        Text(
            side.genre,
            style = Huge.copy(fontSize = usp(if (side.genre.length > 10) 10f else 15f)),
            color = StoryText,
            maxLines = 2,
            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
            modifier = Modifier.slide(t, start, 0.8f, 140.dp, fromRight = alignEnd),
        )
        Text(
            stringResource(R.string.recap_contrast_share, (side.share * 100).roundToInt().coerceAtLeast(1)),
            style = Lead.copy(fontSize = usp(4.4f)),
            color = StoryMuted,
            modifier = Modifier.slide(t, start + 0.15f, 0.8f, 140.dp, fromRight = alignEnd),
        )
        val song = side.song
        if (song != null) {
            Spacer(Modifier.height(u(2.5f)))
            Row(
                Modifier
                    .slide(t, start + 0.3f, 0.8f, 140.dp, fromRight = alignEnd)
                    .clip(RoundedCornerShape(u(3f)))
                    .background(Color.Black.copy(alpha = 0.28f))
                    .padding(u(2f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(song.cover, Modifier.size(u(11f)), seed = song.title, shape = RoundedCornerShape(u(2f)))
                Spacer(Modifier.width(u(3f)))
                Column(Modifier.width(u(38f))) {
                    Text(song.title, style = Big.copy(fontSize = usp(4.2f)), color = StoryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, style = Lead.copy(fontSize = usp(3.4f)), color = StoryMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(u(2f)))
                // Its bars dance while it's the one playing.
                Meter(clock, energy = if (playing) 0.85f else 0.08f, color = StoryText, modifier = Modifier.width(u(10f)).height(u(6f)), count = 5)
            }
        }
    }
}

// ---------------------------------------------------------------- the music passport

/**
 * Where the year's music came from: the world in dots, a plane flying from home to each country in
 * turn (most heard first) and leaving a pin, then the passport's stamps, one by one.
 */
@Composable
internal fun PassportScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val countries = r.countries
    if (countries.isEmpty()) return
    val home = remember { Locale.getDefault().country.uppercase().takeIf { WorldDots.center(it) != null } }
    // The trip: from home (or the most heard country) to the countries, most heard first.
    val route = remember(countries, home) {
        val stops = countries.map { it.code }.filter { WorldDots.center(it) != null }.take(MAX_LEGS)
        val start = home ?: stops.firstOrNull()
        listOfNotNull(start) + stops.filter { it != start }
    }
    val legs = (route.size - 1).coerceAtLeast(0)
    val takeOff = 1.3f
    val leg = if (legs == 0) 1f else (4.6f / legs).coerceIn(0.45f, 1.1f)
    val flown = ((t - takeOff) / leg).coerceIn(0f, legs.toFloat())
    // The count goes up as the pins land; the rest come in when the trip ends.
    val codes = remember(countries) { countries.map { it.code }.toSet() }
    val tripEnd = takeOff + legs * leg
    val shown = if (t >= tripEnd + 0.1f) {
        countries.size
    } else {
        route.withIndex().count { (i, code) -> code in codes && t >= (if (i == 0) takeOff - 0.4f else takeOff + i * leg) }
    }
    val plane = rememberVectorPainter(Icons.Rounded.Flight)
    val pin = glow.b
    Stage {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Caps(stringResource(R.string.recap_passport_label), t, 0.2f, StoryText.copy(alpha = 0.85f))
            Spacer(Modifier.height(u(1.5f)))
            Text(
                pluralStringResource(R.plurals.recap_passport_countries, shown, shown),
                style = Huge.copy(fontSize = usp(13f)),
                color = StoryText,
                modifier = Modifier.rise(t, 0.5f),
            )
            Spacer(Modifier.height(u(3f)))
            // The map runs edge to edge (past the scene's margins).
            Canvas(Modifier.requiredWidth(u(104f)).aspectRatio(WorldDots.COLS / WorldDots.ROWS.toFloat()).graphicsLayer { alpha = easeOut(phase(t, 0.4f, 0.8f)) }) {
                val cw = size.width / WorldDots.COLS
                val ch = size.height / WorldDots.ROWS
                fun at(code: String): Offset? = WorldDots.center(code)?.let { (lon, lat) -> WorldDots.place(lon, lat).let { (x, y) -> Offset(x * size.width, y * size.height) } }
                // The land, a dot a cell, sweeping in from the left.
                val sweep = phase(t, 0.4f, 1.0f)
                val dim = ArrayList<Offset>(3000)
                for (row in 0 until WorldDots.ROWS) for (col in 0 until WorldDots.COLS) {
                    if (col > sweep * WorldDots.COLS * 1.2f) continue
                    if (WorldDots.land(col, row)) dim += Offset((col + 0.5f) * cw, (row + 0.5f) * ch)
                }
                drawPoints(dim, PointMode.Points, Color.White.copy(alpha = 0.3f), strokeWidth = cw * 0.58f, cap = StrokeCap.Round)
                // The countries reached glow on the map.
                val reached = route.take(if (t < takeOff) 0 else flown.toInt() + 1) + (if (flown >= legs) countries.map { it.code } else emptyList())
                for (code in reached.distinct()) {
                    val p = at(code) ?: continue
                    drawCircle(Brush.radialGradient(listOf(pin.copy(alpha = 0.55f), Color.Transparent), p, cw * 5f), cw * 5f, p)
                }
                // The trip so far: dashed arcs.
                for (i in 0 until legs) {
                    val from = at(route[i]) ?: continue
                    val to = at(route[i + 1]) ?: continue
                    val done = (flown - i).coerceIn(0f, 1f)
                    if (done <= 0f) break
                    val path = arcPath(from, to, done)
                    drawPath(path, Color.White.copy(alpha = 0.55f), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                }
                // The pins, each landing with a ring.
                route.forEachIndexed { i, code ->
                    val p = at(code) ?: return@forEachIndexed
                    val landAt = if (i == 0) takeOff - 0.4f else takeOff + i * leg
                    val k = phase(t, landAt, 0.5f)
                    if (k <= 0f) return@forEachIndexed
                    drawCircle(StoryText, cw * 0.9f * backOut(k), p)
                    drawCircle(pin, cw * 0.55f * backOut(k), p)
                    val ring = phase(t, landAt, 1.1f)
                    if (ring < 1f) drawCircle(StoryText.copy(alpha = 0.7f * (1f - ring)), cw * (1f + 5f * easeOut(ring)), p, style = Stroke(1.2.dp.toPx()))
                }
                // The rest of the countries, all at once when the trip ends.
                if (flown >= legs) {
                    countries.map { it.code }.filter { it !in route }.forEachIndexed { i, code ->
                        val p = at(code) ?: return@forEachIndexed
                        val k = phase(t, takeOff + legs * leg + 0.1f + i * 0.05f, 0.4f)
                        if (k > 0f) drawCircle(pin.copy(alpha = 0.9f), cw * 0.5f * backOut(k), p)
                    }
                }
                // The plane, nose along its way.
                if (legs > 0 && t >= takeOff - 0.2f && flown < legs) {
                    val i = flown.toInt().coerceAtMost(legs - 1)
                    val from = at(route[i])
                    val to = at(route[i + 1])
                    if (from != null && to != null) {
                        val k = easeInOut(flown - i)
                        val pos = arcPoint(from, to, k)
                        val ahead = arcPoint(from, to, (k + 0.02f).coerceAtMost(1f))
                        val back = arcPoint(from, to, (k - 0.02f).coerceAtLeast(0f))
                        val angle = atan2(ahead.y - back.y, ahead.x - back.x) * 180f / PI.toFloat() + 90f
                        val s = cw * 4.2f
                        translate(pos.x - s / 2f, pos.y - s / 2f) {
                            rotate(angle, Offset(s / 2f, s / 2f)) {
                                with(plane) { draw(Size(s, s), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(StoryText)) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(u(5f)))
            // The stamps.
            val stampsAt = takeOff + legs * leg + 0.3f
            PassportStamps(countries.take(STAMPS).map { it.code to it.artists.firstOrNull().orEmpty() }, t, stampsAt, glow)
            val more = countries.size - STAMPS
            if (more > 0) {
                Spacer(Modifier.height(u(2f)))
                Text("+$more", style = Big.copy(fontSize = usp(5f)), color = StoryMuted, modifier = Modifier.rise(t, stampsAt + STAMPS * 0.3f))
            }
            Spacer(Modifier.height(u(4f)))
            Kinetic(stringResource(R.string.recap_passport_line), t, stampsAt + 1.9f, Lead.copy(fontSize = usp(4.6f)), color = StoryMuted)
        }
    }
}

/** How many legs the plane flies, and how many stamps the passport shows. */
private const val MAX_LEGS = 8
private const val STAMPS = 6

/** A point [k] (0..1) along the arc from [a] to [b], bowed upward like a flight on a flat map. */
private fun arcPoint(a: Offset, b: Offset, k: Float): Offset {
    val c = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f - (b - a).getDistance() * 0.28f)
    val u = 1f - k
    return Offset(u * u * a.x + 2 * u * k * c.x + k * k * b.x, u * u * a.y + 2 * u * k * c.y + k * k * b.y)
}

private fun arcPath(a: Offset, b: Offset, upTo: Float): Path = Path().apply {
    val steps = 24
    moveTo(a.x, a.y)
    for (i in 1..steps) {
        val p = arcPoint(a, b, upTo * i / steps)
        lineTo(p.x, p.y)
    }
}

/** A flag from a country code (its two regional letters). */
internal fun flagOf(code: String): String =
    code.uppercase().filter { it in 'A'..'Z' }.take(2).map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PassportStamps(stamps: List<Pair<String, String>>, t: Float, start: Float, glow: Glow) {
    val inks = listOf(glow.a, glow.b, Color(0xFFE8B04A), Color(0xFFE46A7A), Color(0xFF7AD1C2), Color(0xFFB59CFF))
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(u(3f), Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(u(3f)),
        maxItemsInEachRow = 3,
    ) {
        stamps.forEachIndexed { i, (code, artist) ->
            val ink = lerp(inks[i % inks.size], StoryText, 0.25f)
            val tilt = remember(code) { Random(code.hashCode()).nextFloat() * 16f - 8f }
            val name = remember(code) { Locale("", code).getDisplayCountry(Locale.getDefault()) }
            Column(
                Modifier
                    .width(u(26f))
                    .graphicsLayer {
                        // Stamped: comes down big and fast, lands with a small bounce.
                        val k = phase(t, start + i * 0.3f, 0.35f)
                        val s = 1.9f - 0.9f * easeOutExpo(k)
                        scaleX = s
                        scaleY = s
                        alpha = if (k <= 0f) 0f else 0.25f + 0.75f * easeOut(k * 2f)
                        rotationZ = tilt
                    }
                    .border(1.6.dp, ink, RoundedCornerShape(u(2.5f)))
                    .padding(u(0.9f))
                    .border(0.8.dp, ink.copy(alpha = 0.6f), RoundedCornerShape(u(1.8f)))
                    .padding(horizontal = u(1.5f), vertical = u(1.6f)),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(flagOf(code), style = Lead.copy(fontSize = usp(6f)))
                Text(name.uppercase(Locale.getDefault()), style = Small.copy(fontSize = usp(if (name.length > 10) 2.3f else 2.7f), fontWeight = FontWeight.Bold, letterSpacing = 0.06.em, lineHeight = 1.1.em), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                if (artist.isNotEmpty()) Text(artist, style = Lead.copy(fontSize = usp(2.8f)), color = StoryMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

// ---------------------------------------------------------------- the song that kidnapped you

/**
 * The song played the most times in one day: its cover taped over, its title glued in letters cut
 * out of magazines (a ransom note), and how many times it played that day counting up.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HostageScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val h = r.hostage ?: return
    val pattern = stringResource(R.string.recap_date_pattern)
    val day = remember(h.day, pattern) { h.day.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault())) }
    val count = (h.dayPlays * easeOut(phase(t, 3.6f, 1.6f))).roundToInt()
    Stage {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Kinetic(stringResource(R.string.recap_hostage_label), t, 0.2f, Big.copy(fontSize = usp(7.5f)))
            Spacer(Modifier.height(u(5f)))
            Box(Modifier.size(u(50f)), contentAlignment = Alignment.Center) {
                // The cover, swinging a little as if hung.
                Box(
                    Modifier
                        .size(u(46f))
                        .pop(t, 0.7f, 0.9f, 0.5f)
                        .graphicsLayer { rotationZ = 3f * sin(clock * 1.4f) }
                        .drawBehind { drawCircle(Brush.radialGradient(listOf(glow.a.copy(alpha = 0.75f), Color.Transparent)), size.minDimension * 0.85f) },
                ) {
                    Cover(h.song.cover, Modifier.fillMaxSize(), seed = h.song.title, shape = RoundedCornerShape(u(2.5f)))
                }
                // Two strips of tape, slapped on.
                Tape(t, 1.5f, -24f, Modifier.offset(y = -u(9f)))
                Tape(t, 1.8f, 18f, Modifier.offset(y = u(11f)))
            }
            Spacer(Modifier.height(u(5f)))
            RansomNote(h.song.title, t, 2.2f)
            Spacer(Modifier.height(u(1.5f)))
            Text(h.song.artist, style = Lead.copy(fontSize = usp(4.6f)), color = StoryMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.rise(t, 3.0f))
            Spacer(Modifier.height(u(5f)))
            Text(
                pluralStringResource(R.plurals.recap_hostage_times, h.dayPlays, count),
                style = Big.copy(fontSize = usp(6.4f)),
                color = StoryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.pop(t, 3.5f, 0.7f).clip(CircleShape).background(glow.a.copy(alpha = 0.35f)).padding(horizontal = u(5f), vertical = u(2f)),
            )
            Spacer(Modifier.height(u(1.5f)))
            Text(day, style = Lead.copy(fontSize = usp(4.4f)), color = StoryMuted, modifier = Modifier.rise(t, 4.4f))
            Spacer(Modifier.height(u(4f)))
            Kinetic(stringResource(R.string.recap_hostage_line), t, 5.6f, Lead.copy(fontSize = usp(5f)), color = StoryText)
        }
    }
}

/** A strip of silver tape across the cover, slapped on at [at]. */
@Composable
private fun Tape(t: Float, at: Float, angle: Float, modifier: Modifier = Modifier) {
    Canvas(
        modifier.width(u(64f)).height(u(8f)).graphicsLayer {
            val k = phase(t, at, 0.28f)
            val s = 1.35f - 0.35f * easeOut(k)
            scaleX = s
            scaleY = s
            alpha = if (k <= 0f) 0f else 0.92f
            rotationZ = angle
        },
    ) {
        val teeth = 7
        val tooth = size.height / teeth
        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            // Torn ends.
            for (i in 0 until teeth) {
                lineTo(size.width - (if (i % 2 == 0) tooth * 0.7f else 0f), tooth * (i + 0.5f))
            }
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            for (i in teeth - 1 downTo 0) {
                lineTo(if (i % 2 == 0) tooth * 0.7f else 0f, tooth * (i + 0.5f))
            }
            close()
        }
        drawPath(path, Brush.verticalGradient(listOf(Color(0xFFD9DBE2), Color(0xFFA9ACB8), Color(0xFFCDD0D8))))
        for (i in 0 until 9) {
            val x = size.width * (i + 0.5f) / 9f
            drawLine(Color.White.copy(alpha = 0.18f), Offset(x, 0f), Offset(x + size.height * 0.4f, size.height), strokeWidth = 1.dp.toPx())
        }
    }
}

/** [text] as letters cut out of magazines, glued in one by one from [start]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RansomNote(text: String, t: Float, start: Float) {
    val shown = remember(text) { if (text.length > 26) text.take(25).trimEnd() + "…" else text }
    val papers = listOf(Color(0xFFF7F3E8), Color(0xFFFFE27A), Color(0xFF111114), Color(0xFFFF8FA3), Color(0xFF9FE3FF), Color(0xFFFFFFFF))
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalArrangement = Arrangement.spacedBy(u(1.2f)),
    ) {
        var letter = 0
        // A word never breaks: its letters stay together, the line wraps between words.
        shown.split(' ').filter { it.isNotEmpty() }.forEachIndexed { w, word ->
          Row(Modifier.padding(horizontal = u(1.2f)), horizontalArrangement = Arrangement.spacedBy(u(0.7f)), verticalAlignment = Alignment.CenterVertically) {
            word.forEach { ch ->
                val i = letter++
                val rnd = remember(text, i) { Random(text.hashCode() * 31 + i) }
                val paper = remember(text, i) { papers[rnd.nextInt(papers.size)] }
                val tilt = remember(text, i) { rnd.nextFloat() * 18f - 9f }
                val size = remember(text, i) { 6.4f + rnd.nextFloat() * 2.6f }
                val upper = remember(text, i) { rnd.nextBoolean() }
                val ink = if (paper == Color(0xFF111114)) StoryText else Color(0xFF111114)
                Text(
                    (if (upper) ch.uppercaseChar() else ch.lowercaseChar()).toString(),
                    style = (if (i % 3 == 0) Huge else Big).copy(fontSize = usp(size)),
                    color = ink,
                    modifier = Modifier
                        .graphicsLayer {
                            val k = phase(t, start + i * 0.055f, 0.25f)
                            alpha = if (k <= 0f) 0f else 1f
                            val s = 1.6f - 0.6f * easeOut(k)
                            scaleX = s
                            scaleY = s
                            rotationZ = tilt
                        }
                        .background(paper, RoundedCornerShape(u(0.8f)))
                        .padding(horizontal = u(1.1f), vertical = u(0.2f)),
                )
            }
          }
        }
    }
}

// ---------------------------------------------------------------- the personality

/**
 * Who the year says the listener is: a card turning over to show the personality (its sign shining
 * behind), its line, and where the listener sits on three scales, each marker gliding to its place.
 */
@Composable
internal fun PersonaScene(r: Recap, t: Float, clock: Float, glow: Glow) {
    val p = r.persona ?: return
    val name = stringResource(personaName(p.type))
    val line = when (p.type) {
        RecapPersonaType.EXPLORER, RecapPersonaType.ECLECTIC -> stringResource(personaLine(p.type), p.count)
        RecapPersonaType.LOYAL -> stringResource(personaLine(p.type), p.percent, p.name)
        RecapPersonaType.NIGHT, RecapPersonaType.EARLY -> stringResource(personaLine(p.type), p.percent)
        else -> stringResource(personaLine(p.type))
    }
    val flip = easeInOut(phase(t, 1.5f, 1.0f))
    Stage {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Caps(stringResource(R.string.recap_persona_label), t, 0.2f, StoryText.copy(alpha = 0.85f))
            Spacer(Modifier.height(u(4f)))
            Box(
                Modifier
                    .width(u(68f))
                    .aspectRatio(0.78f)
                    .pop(t, 0.4f, 0.9f, 0.6f)
                    .graphicsLayer {
                        rotationY = 180f * flip
                        cameraDistance = 14f * density
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (flip < 0.5f) CardBack(clock, glow) else Box(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }) { CardFront(p.type, name, t, clock, glow) }
            }
            Spacer(Modifier.height(u(4f)))
            Text(line, style = Lead.copy(fontSize = usp(4.6f)), color = StoryText, textAlign = TextAlign.Center, modifier = Modifier.rise(t, 3.0f))
            Spacer(Modifier.height(u(5f)))
            Trait(stringResource(R.string.recap_trait_repeat), stringResource(R.string.recap_trait_discovery), p.explorer, t, 4.0f, glow.a)
            Spacer(Modifier.height(u(2.6f)))
            Trait(stringResource(R.string.recap_trait_day), stringResource(R.string.recap_trait_night), p.night, t, 4.3f, glow.b)
            Spacer(Modifier.height(u(2.6f)))
            Trait(stringResource(R.string.recap_trait_calm), stringResource(R.string.recap_trait_intense), p.energy, t, 4.6f, lerp(glow.a, glow.b, 0.5f))
        }
    }
}

/** The card's back: rays turning around a star, before it turns. */
@Composable
private fun CardBack(clock: Float, glow: Glow) {
    Canvas(Modifier.fillMaxSize().clip(RoundedCornerShape(u(5f))).background(Brush.linearGradient(listOf(glow.c, StoryInk)))) {
        val c = center
        rotate(clock * 12f, c) {
            for (i in 0 until 24) {
                rotate(i * 15f, c) {
                    drawLine(glow.a.copy(alpha = if (i % 2 == 0) 0.35f else 0.15f), c, Offset(c.x, c.y - size.maxDimension), strokeWidth = 2.dp.toPx())
                }
            }
        }
        drawCircle(glow.a.copy(alpha = 0.9f), size.minDimension * 0.08f, c)
        drawRoundRect(Color.White.copy(alpha = 0.35f), topLeft = Offset(10.dp.toPx(), 10.dp.toPx()), size = Size(size.width - 20.dp.toPx(), size.height - 20.dp.toPx()), cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(1.dp.toPx()))
    }
}

/** The card's face: the personality's sign in a sunburst, and its name. */
@Composable
private fun CardFront(type: RecapPersonaType, name: String, t: Float, clock: Float, glow: Glow) {
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(u(5f)))
            .background(Brush.linearGradient(listOf(lerp(glow.a, StoryInk, 0.35f), lerp(glow.b, StoryInk, 0.55f))))
            .border(1.5.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(u(5f))),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            Canvas(Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height * 0.4f)
                val burst = easeOut(phase(t, 2.2f, 1.2f))
                rotate(-clock * 8f, c) {
                    for (i in 0 until 16) {
                        rotate(i * 22.5f, c) {
                            drawLine(Color.White.copy(alpha = 0.16f * burst), c, Offset(c.x, c.y - size.width * 0.75f * burst), strokeWidth = 10.dp.toPx(), cap = StrokeCap.Round)
                        }
                    }
                }
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.35f * burst), Color.Transparent), c, size.width * 0.45f), size.width * 0.45f, c)
            }
            Column(Modifier.fillMaxSize().padding(u(5f)), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.weight(0.6f))
                Box(
                    Modifier.size(u(22f)).pop(t, 2.1f, 0.8f, 0.3f).clip(CircleShape).background(StoryText),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(personaIcon(type), null, tint = StoryInk, modifier = Modifier.size(u(12f)))
                }
                Spacer(Modifier.weight(0.5f))
                Kinetic(name, t, 2.4f, Huge.copy(fontSize = usp(if (name.length > 15) 8f else 9.5f)))
                Spacer(Modifier.weight(0.4f))
            }
        }
    }
}

/** One scale: [low] to [high], its marker gliding from the middle to [value] (0..1). */
@Composable
private fun Trait(low: String, high: String, value: Float, t: Float, start: Float, color: Color) {
    val k = backOut(phase(t, start + 0.3f, 1.0f), 1.2f)
    val at = 0.5f + (value.coerceIn(0.04f, 0.96f) - 0.5f) * k
    Column(Modifier.fillMaxWidth().rise(t, start, 0.6f, 14.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(low, style = Small.copy(fontSize = usp(3f)), color = if (at < 0.5f) StoryText else StoryMuted, modifier = Modifier.weight(1f))
            Text(high, style = Small.copy(fontSize = usp(3f)), color = if (at >= 0.5f) StoryText else StoryMuted, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(u(1.2f)))
        Canvas(Modifier.fillMaxWidth().height(u(4f))) {
            val y = size.height / 2f
            drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, y), Offset(size.width, y), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            val x = size.width * at
            val mid = size.width / 2f
            drawLine(color, Offset(mid, y), Offset(x, y), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(color.copy(alpha = 0.35f), size.height * 0.9f, Offset(x, y))
            drawCircle(StoryText, size.height * 0.42f, Offset(x, y))
        }
    }
}

private fun personaIcon(type: RecapPersonaType): ImageVector = when (type) {
    RecapPersonaType.EXPLORER -> Icons.Rounded.Explore
    RecapPersonaType.LOYAL -> Icons.Rounded.Favorite
    RecapPersonaType.NIGHT -> Icons.Rounded.Bedtime
    RecapPersonaType.EARLY -> Icons.Rounded.WbSunny
    RecapPersonaType.ENERGY -> Icons.Rounded.Bolt
    RecapPersonaType.CALM -> Icons.Rounded.Spa
    RecapPersonaType.ECLECTIC -> Icons.Rounded.Palette
    RecapPersonaType.REPEAT -> Icons.Rounded.Repeat
}

internal fun personaName(type: RecapPersonaType): Int = when (type) {
    RecapPersonaType.EXPLORER -> R.string.recap_persona_explorer
    RecapPersonaType.LOYAL -> R.string.recap_persona_loyal
    RecapPersonaType.NIGHT -> R.string.recap_persona_night
    RecapPersonaType.EARLY -> R.string.recap_persona_early
    RecapPersonaType.ENERGY -> R.string.recap_persona_energy
    RecapPersonaType.CALM -> R.string.recap_persona_calm
    RecapPersonaType.ECLECTIC -> R.string.recap_persona_eclectic
    RecapPersonaType.REPEAT -> R.string.recap_persona_repeat
}

private fun personaLine(type: RecapPersonaType): Int = when (type) {
    RecapPersonaType.EXPLORER -> R.string.recap_persona_explorer_line
    RecapPersonaType.LOYAL -> R.string.recap_persona_loyal_line
    RecapPersonaType.NIGHT -> R.string.recap_persona_night_line
    RecapPersonaType.EARLY -> R.string.recap_persona_early_line
    RecapPersonaType.ENERGY -> R.string.recap_persona_energy_line
    RecapPersonaType.CALM -> R.string.recap_persona_calm_line
    RecapPersonaType.ECLECTIC -> R.string.recap_persona_eclectic_line
    RecapPersonaType.REPEAT -> R.string.recap_persona_repeat_line
}
