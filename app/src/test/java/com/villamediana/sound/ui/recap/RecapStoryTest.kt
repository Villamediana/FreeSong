package com.villamediana.sound.ui.recap

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.villamediana.sound.stats.Recap
import com.villamediana.sound.stats.RecapArtist
import com.villamediana.sound.stats.RecapChapter
import com.villamediana.sound.stats.RecapCover
import com.villamediana.sound.stats.RecapSong
import com.villamediana.sound.stats.RecapStoryPlan
import com.villamediana.sound.ui.theme.SoundTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The retrospective as a story: every chapter tells its part, taps walk it, and (SOUND_SHOTS=1) a
 * print of each chapter. SOUND_FILM=1 renders the whole story frame by frame (build/recap-film) to
 * be put together as a video.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "pt-rBR-w400dp-h860dp-xxhdpi")
class RecapStoryTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val locale = java.util.Locale.getDefault()

    @org.junit.Before
    fun setUp() {
        com.villamediana.sound.testing.blockMediaSessionBinding()
        // Months, days and numbers as a Brazilian phone says them.
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("pt-BR"))
        // FileProvider keeps the first test's folders for good; each test has its own.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
    }

    @org.junit.After
    fun tearDown() = java.util.Locale.setDefault(locale)

    private val shots = System.getenv("SOUND_SHOTS") == "1"
    private val film = System.getenv("SOUND_FILM") == "1"

    /**
     * Covers stay the app's drawn placeholders here: decoding an image file off the main thread
     * aborts Robolectric's native graphics (JniConstants), so no files.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun cover(name: String, a: Int, b: Int): String? = null

    private fun recap(): Recap {
        val songs = listOf(
            RecapSong("v1", "Oceano", "Djavan", cover("c1", 0xFF1E88E5.toInt(), 0xFF00BFA5.toInt()), plays = 214, listenedMs = 52_000_000),
            RecapSong("v2", "Trem-Bala", "Ana Vilela", cover("c2", 0xFFFF7043.toInt(), 0xFFD81B60.toInt()), plays = 171, listenedMs = 40_000_000),
            RecapSong("v3", "Velha Infância", "Tribalistas", cover("c3", 0xFF8E24AA.toInt(), 0xFF3949AB.toInt()), plays = 140, listenedMs = 31_000_000),
            RecapSong("v4", "Partilhar", "Rubel", cover("c4", 0xFF43A047.toInt(), 0xFFFDD835.toInt()), plays = 118, listenedMs = 26_000_000),
            RecapSong("v5", "Garota de Ipanema", "Tom Jobim", cover("c5", 0xFFF4511E.toInt(), 0xFF6D4C41.toInt()), plays = 97, listenedMs = 19_000_000),
        )
        val artists = listOf(
            RecapArtist("Djavan", songs[0].cover, 380, 148_000_000),
            RecapArtist("Tribalistas", songs[2].cover, 260, 97_000_000),
            RecapArtist("Ana Vilela", songs[1].cover, 201, 72_000_000),
            RecapArtist("Rubel", songs[3].cover, 160, 55_000_000),
            RecapArtist("Tom Jobim", songs[4].cover, 120, 41_000_000),
        )
        return Recap(
            year = 2026,
            listenedMs = 48_211L * 60_000L,
            plays = 5_902,
            songs = 1_284,
            artists = 312,
            topSongs = songs,
            topArtists = artists,
            topGenre = "MPB",
            favoriteHour = 22,
            favoriteDay = DayOfWeek.FRIDAY,
            // ~803 h over the year, July the loudest.
            months = listOf(180, 150, 210, 260, 230, 300, 420, 360, 280, 310, 340, 390).map { it * 843_000L },
            daysListened = 287,
            longestStreak = 34,
            firstSong = songs[1],
            firstAt = LocalDateTime.of(2026, 1, 1, 8, 14).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            topDay = java.time.LocalDate.of(2026, 3, 14),
            topDayMs = 9L * 3_600_000L + 32L * 60_000L,
            // A Saturday from the morning into the night.
            topDayHours = listOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 20, 35, 50, 40, 25, 30, 45, 55, 60, 50, 40, 35, 30, 20, 10).map { it * 60_000L },
            covers = songs.map { RecapCover(it.cover, it.title) } +
                listOf("Azul", "Sina", "Lanterna", "Flor", "Mar", "Sol", "Chão", "Vento", "Rio", "Lua", "Céu", "Areia").map { RecapCover(null, it) },
            contrast = com.villamediana.sound.stats.RecapContrast(
                com.villamediana.sound.stats.RecapGenreSide("MPB", 0.42f, songs[1]),
                com.villamediana.sound.stats.RecapGenreSide("Metal", 0.09f, RecapSong("m1", "Chop Suey!", "System of a Down", null, plays = 31, listenedMs = 6_000_000)),
            ),
            countries = listOf(
                "BR" to listOf("Djavan", "Tribalistas"), "US" to listOf("System of a Down"), "PT" to listOf("Ana Moura"),
                "KR" to listOf("BTS"), "AR" to listOf("Soda Stereo"), "JM" to listOf("Bob Marley"), "GB" to listOf("Coldplay"),
                "FR" to listOf("Daft Punk"), "JP" to listOf("Joe Hisaishi"),
            ).mapIndexed { i, (code, names) -> com.villamediana.sound.stats.RecapCountry(code, 100_000_000L - i * 9_000_000L, names) },
            hostage = com.villamediana.sound.stats.RecapHostage(
                RecapSong("h1", "Vapor Barato", "O Rappa", null, plays = 64, listenedMs = 14_000_000), 23, java.time.LocalDate.of(2026, 3, 14),
            ),
            persona = com.villamediana.sound.stats.RecapPersona(com.villamediana.sound.stats.RecapPersonaType.NIGHT, explorer = 0.35f, night = 0.72f, energy = 0.4f, percent = 46),
        )
    }

    private fun shot(name: String) {
        if (!shots) return
        compose.mainClock.advanceTimeBy(1_500)
        compose.waitForIdle()
        save(File(System.getProperty("user.dir"), "build/sound-shots"), "$name.png")
    }

    private fun save(dir: File, name: String) {
        dir.mkdirs()
        val bmp = compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(text: String) {
        try {
            compose.waitUntil(5_000) { exists(text) }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("\"$text\" never showed", e)
        }
    }

    @Test
    fun everyChapterTellsItsPart() {
        val r = recap()
        val chapters = RecapStoryPlan.chapters(r)
        assertEquals(RecapChapter.entries.toList(), chapters)
        val state = StoryState()
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        val expected = mapOf(
            RecapChapter.INTRO to "2",
            RecapChapter.FIRST to "voltou mais 170 vezes",
            RecapChapter.TIME to "minutos de música",
            RecapChapter.MONTHS to "Julho",
            RecapChapter.RHYTHM to "noite",
            RecapChapter.GENRE to "MPB",
            RecapChapter.CONTRAST to "Metal",
            RecapChapter.PASSPORT to "BRASIL",
            RecapChapter.HOSTAGE to "23 vezes num único dia",
            RecapChapter.PERSONA to "Criatura",
            RecapChapter.ARTIST to "Djavan",
            RecapChapter.ARTISTS to "Tribalistas",
            RecapChapter.SONGS to "Garota de Ipanema",
            RecapChapter.SONG to "Oceano",
            RecapChapter.OUTRO to "Ver de novo",
        )
        chapters.forEachIndexed { i, c ->
            compose.runOnIdle {
                state.go(i)
                // Late in the chapter: everything has arrived.
                state.t = if (c.advances) c.seconds - 0.6f else 6f
                state.clock = 20f + i
            }
            waitFor(expected.getValue(c))
            // The countdown keeps the song of the year a secret.
            if (c == RecapChapter.SONGS) {
                org.junit.Assert.assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText("Oceano", substring = true)).fetchSemanticsNodes().isEmpty())
            }
            shot("recap-${i + 1}-${c.name.lowercase()}")
            // The new chapters mid-way too: the plane flying, the halves swapping, the letters arriving, the card turning.
            val mid = mapOf(RecapChapter.CONTRAST to 5.8f, RecapChapter.PASSPORT to 3.2f, RecapChapter.HOSTAGE to 2.6f, RecapChapter.PERSONA to 3.4f)[c]
            if (mid != null && shots) {
                compose.runOnIdle { state.t = mid }
                shot("recap-${i + 1}-${c.name.lowercase()}-mid")
            }
        }
    }

    @Test
    fun tapsWalkTheStoryAndTheEndTellsItAgain() {
        val r = recap()
        val state = StoryState()
        var closed = false
        compose.setContent { SoundTheme { RecapStory(r, onClose = { closed = true }, state = state, auto = false) } }
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.5f)) }
        compose.runOnIdle { assertEquals(1, state.index) }
        compose.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.5f)) }
        compose.onRoot().performTouchInput { click(Offset(width * 0.1f, height * 0.5f)) }
        compose.runOnIdle { assertEquals(1, state.index) }
        // To the end, then "Ver de novo" starts over.
        compose.runOnIdle { state.go(RecapStoryPlan.chapters(r).lastIndex); state.t = 6f }
        waitFor("Ver de novo")
        compose.onAllNodesWithText("Ver de novo")[0].performClick()
        compose.runOnIdle { assertEquals(0, state.index) }
        compose.onAllNodesWithText("Fechar", substring = false).fetchSemanticsNodes() // the X has its description
        compose.onRoot().performTouchInput { click(Offset(width * 0.85f, height * 0.5f)) }
        compose.runOnIdle { assertEquals(1, state.index); assertEquals(false, closed) }
    }

    @Test
    fun theHomeCardIsAliveAndOpensTheStory() {
        var opened = false
        val covers = listOf("Oceano", "Trem-Bala", "Velha Infância", "Partilhar", "Garota de Ipanema", "Azul").map { RecapCover(null, it) }
        // Its light and covers never stop: the clock is driven by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent { SoundTheme { RecapEntry(RecapTeaser(2026, 48_211L * 60_000L, covers), onClick = { opened = true }) } }
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(true, exists("Sua retrospectiva chegou"))
        assertEquals(true, exists("2026"))
        assertEquals(true, exists("Ver agora"))
        if (shots) {
            File(System.getProperty("user.dir"), "build/sound-shots").mkdirs()
            save(File(System.getProperty("user.dir"), "build/sound-shots"), "recap-entry.png")
        }
        compose.onAllNodesWithText("Ver agora")[0].performClick()
        compose.mainClock.advanceTimeByFrame()
        assertEquals(true, opened)
    }

    @Test
    fun aPictureShowsTheChapterFinishedWithTheStampAndWithoutTheBar() {
        val r = recap()
        val state = StoryState()
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        compose.runOnIdle { state.t = 0.2f }
        compose.waitForIdle()
        assertEquals(true, compose.onAllNodesWithContentDescription("Compartilhar").fetchSemanticsNodes().isNotEmpty())
        assertEquals(false, exists("FreeSong"))
        compose.runOnIdle { state.shot = true }
        compose.waitForIdle()
        // The stamp in, the bar (share, close) out; the story's own time untouched.
        waitFor("FreeSong")
        assertEquals(true, compose.onAllNodesWithContentDescription("Fechar").fetchSemanticsNodes().isEmpty())
        compose.runOnIdle { assertEquals(0.2f, state.t) }
        // The last chapter: the poster without its buttons.
        compose.runOnIdle { state.shot = false; state.go(RecapStoryPlan.chapters(r).lastIndex); state.t = 6f }
        waitFor("Ver de novo")
        compose.runOnIdle { state.shot = true }
        compose.waitForIdle()
        shot("recap-picture-outro")
    }

    @Test
    fun shareHandsAPictureOfTheChapterToTheShareSheet() {
        val r = recap()
        val state = StoryState()
        org.robolectric.shadows.ShadowLog.stream = System.out
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        compose.runOnIdle { state.go(2); state.t = 7.9f }
        waitFor("48.211")
        // The button asks first, and the story holds meanwhile.
        compose.onAllNodesWithContentDescription("Compartilhar")[0].performClick()
        waitFor("A retrospectiva inteira")
        compose.runOnIdle { assertEquals(true, state.picking); assertEquals(false, state.shot) }
        shot("recap-share-menu")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Só esta parte").performClick()
        compose.mainClock.advanceTimeByFrame()
        // Robolectric draws the screen only when asked (a phone does it every frame).
        compose.onRoot().captureToImage()
        compose.mainClock.autoAdvance = true
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        var chooser: android.content.Intent? = null
        try {
            compose.waitUntil(10_000) {
                chooser = chooser ?: org.robolectric.Shadows.shadowOf(app).nextStartedActivity
                chooser != null
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("no share sheet; toast: " + org.robolectric.shadows.ShadowToast.getTextOfLatestToast(), e)
        }
        compose.runOnIdle { assertEquals(false, state.shot); assertEquals(2, state.index) }
        assertEquals(android.content.Intent.ACTION_CHOOSER, chooser!!.action)
        @Suppress("DEPRECATION")
        val send = chooser!!.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        assertEquals("image/jpeg", send.type)
        assertEquals("Minha retrospectiva 2026 no FreeSong 🎧", send.getStringExtra(android.content.Intent.EXTRA_TEXT))
        val file = File(app.cacheDir, "share/freesong-retrospectiva-2026-3-time.jpg")
        assertEquals(true, file.length() > 10_000)
        val picture = android.graphics.BitmapFactory.decodeFile(file.path)
        assertEquals(true, picture.width > 0 && picture.height > picture.width)
        if (shots) file.copyTo(File(System.getProperty("user.dir"), "build/sound-shots/recap-share-time.jpg"), overwrite = true)
    }

    @Test
    fun theShareMenuClosesWithoutSharing() {
        val r = recap()
        val state = StoryState()
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        compose.onAllNodesWithContentDescription("Compartilhar")[0].performClick()
        waitFor("Só esta parte")
        // A tap outside the card closes it; nothing is shared.
        compose.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(centerX, 40f)) }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(false, state.picking); assertEquals(false, state.shot) }
        assertEquals(false, exists("A retrospectiva inteira"))
        assertEquals(null, org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).nextStartedActivity)
    }

    @Test
    @Config(qualifiers = "pt-rBR-w360dp-h780dp-mdpi")
    fun shareTheWholeStoryHandsEveryChapterToTheShareSheet() {
        val r = recap()
        val chapters = RecapStoryPlan.chapters(r)
        val state = StoryState()
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        compose.runOnIdle { state.go(2); state.t = 7.9f }
        waitFor("48.211")
        compose.onAllNodesWithContentDescription("Compartilhar")[0].performClick()
        waitFor("A retrospectiva inteira")
        compose.onNodeWithText("A retrospectiva inteira").performClick()
        // Held still (tests), the whole story goes as pictures: one per chapter, in order.
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        var chooser: android.content.Intent? = null
        compose.mainClock.autoAdvance = false
        var steps = 0
        // Robolectric draws only when asked: a drawing every few frames lets each picture be taken.
        while (chooser == null && steps++ < 400) {
            compose.mainClock.advanceTimeBy(100)
            compose.onRoot().captureToImage()
            chooser = org.robolectric.Shadows.shadowOf(app).nextStartedActivity
        }
        compose.mainClock.autoAdvance = true
        if (chooser == null) throw AssertionError("no share sheet; toast: " + org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        // Back where the story was.
        compose.runOnIdle { assertEquals(false, state.shot); assertEquals(2, state.index) }
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<android.content.Intent>(android.content.Intent.EXTRA_INTENT)!!
        assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, send.action)
        assertEquals("image/jpeg", send.type)
        @Suppress("DEPRECATION")
        val uris = send.getParcelableArrayListExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM)!!
        assertEquals(chapters.size, uris.size)
        val dir = File(app.cacheDir, "share")
        chapters.forEachIndexed { i, c ->
            val file = File(dir, "freesong-retrospectiva-2026-${c.ordinal + 1}-${c.name.lowercase()}.jpg")
            assertEquals(true, file.length() > 5_000)
            assertEquals(true, uris[i].toString().endsWith(file.name))
        }
        if (shots) {
            val out = File(System.getProperty("user.dir"), "build/sound-shots/recap-share-whole").apply { mkdirs() }
            dir.listFiles()!!.forEach { it.copyTo(File(out, it.name), overwrite = true) }
        }
    }

    @Test
    @Config(qualifiers = "pt-rBR-w360dp-h780dp-xhdpi")
    fun theStoryAsAFilm() {
        if (!film) return
        val r = recap()
        val chapters = RecapStoryPlan.chapters(r)
        val state = StoryState()
        val fps = 12
        val dt = 1f / fps
        val dir = File(System.getProperty("user.dir"), "build/recap-film").apply { deleteRecursively(); mkdirs() }
        compose.mainClock.autoAdvance = false
        compose.setContent { SoundTheme { RecapStory(r, onClose = {}, state = state, auto = false) } }
        var frame = 0
        val outroFrames = (4.5f * fps).toInt()
        var outro = 0
        while (outro < outroFrames) {
            compose.runOnIdle {
                state.clock += dt
                state.t += dt
                val c = chapters[state.index]
                if (c.advances && state.t >= c.seconds) state.go(state.index + 1)
            }
            compose.mainClock.advanceTimeBy((1000L / fps))
            save(dir, "f%05d.png".format(frame++))
            if (!chapters[state.index].advances) outro++
        }
    }
}
