package com.villamediana.sound.ui.recap

import com.villamediana.sound.stats.RecapChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoryFilmTest {
    @Test fun the720WideFilmKeepsTheStoryShapeInMultiplesOfSixteen() {
        // A 1080×2400 phone (20:9).
        assertEquals(720 to 1600, StoryFilm.size(1080, 2400) { _, _ -> true })
        // 1080×2340: 1560 rounds to 1568.
        assertEquals(720 to 1568, StoryFilm.size(1080, 2340) { _, _ -> true })
    }

    @Test fun anEncoderThatCantTakeTallFilmsGetsANineBySixteenOne() {
        assertEquals(720 to 1280, StoryFilm.size(1080, 2400) { _, h -> h <= 1280 })
        assertEquals(576 to 1024, StoryFilm.size(1080, 2400) { w, h -> w <= 576 && h <= 1024 })
        assertNull(StoryFilm.size(1080, 2400) { _, _ -> false })
    }

    @Test fun bitRateStaysSane() {
        assertEquals(6_912_000, StoryFilm.bitRate(720, 1600))
        assertEquals(10_000_000, StoryFilm.bitRate(1080, 2400))
    }

    @Test fun everyChapterFilmsWholeAndTheLastUntilItSettles() {
        assertEquals(RecapChapter.SONG.seconds, filmSeconds(RecapChapter.SONG))
        assertEquals(4f, filmSeconds(RecapChapter.OUTRO))
    }
}
