package com.villamediana.sound.playback

import com.villamediana.sound.data.db.Track
import com.villamediana.sound.smart.MoodLean
import com.villamediana.sound.smart.QueueMood
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The queue re-made after the listener edited it: only the app's picks move. */
class MoodQueueTest {
    private val now = 1_800_000_000_000L
    private fun track(video: String, artist: String) =
        Track(id = -(video.hashCode().toLong().and(0xFFFF) + 1), title = video, artist = artist, videoId = video, filePath = "https://x/$video", durationMs = 200_000)

    private fun entry(video: String, artist: String, pick: Boolean) = MoodQueue.Entry(video, track(video, artist), pick)
    private fun ids(list: List<MoodQueue.Entry<String>>) = list.map { it.value }

    private val mood = QueueMood()
        .raised(track("up", "Quiet"), now)
        .removed(track("gone1", "Loud"), pick = true, now = now)
        .removed(track("gone2", "Loud"), pick = true, now = now)
    private val lean = MoodLean(mood)

    @Test fun theListenersSongsStayWhereTheyAreAndThePicksFollowTheMood() {
        val upcoming = listOf(
            entry("up", "Quiet", pick = false),      // pulled up by hand
            entry("mine", "Loud", pick = false),      // the listener's own, even by the artist taken out
            entry("p1", "Other", pick = true),
            entry("p2", "Loud", pick = true),         // ruled out: the artist was taken out twice
            entry("p3", "Quiet", pick = true),        // like what was pulled up
            entry("p4", "Else", pick = true),
        )
        val fresh = listOf(entry("new1", "Quiet", pick = true), entry("new2", "Someone", pick = true))
        val after = MoodQueue.remake(upcoming, fresh, lean)
        // New songs never in between: only after what was already there.
        assertEquals(listOf("up", "mine", "p3", "p1", "p4", "new1", "new2"), ids(after))
        assertEquals(2, MoodQueue.firstChange(upcoming, after))
    }

    @Test fun nothingToMoveNothingChanges() {
        val upcoming = listOf(entry("a", "One", pick = false), entry("b", "Two", pick = true), entry("c", "Three", pick = true))
        val after = MoodQueue.remake(upcoming, emptyList(), lean)
        assertEquals(-1, MoodQueue.firstChange(upcoming, after))
        // New songs only: the change starts where the list ended.
        val more = MoodQueue.remake(upcoming, listOf(entry("n", "Four", pick = true)), lean)
        assertEquals(upcoming.size, MoodQueue.firstChange(upcoming, more))
        assertEquals(listOf("a", "b", "c", "n"), ids(more))
    }

    @Test fun onlyTheAppsOwnSongsArePicks() {
        val radio = PlaySource(PlaySource.Type.RADIO, "Rádio", "seed")
        val playlist = PlaySource(PlaySource.Type.PLAYLIST, "Minha", "7")
        val t = track("x", "A")
        assertTrue(MoodQueue.isPick(t, suggested = true, source = playlist, mood = QueueMood()))
        assertFalse(MoodQueue.isPick(t, suggested = false, source = playlist, mood = QueueMood()))
        // Every song of a radio is the app's — until the listener places it by hand.
        assertTrue(MoodQueue.isPick(t, suggested = false, source = radio, mood = QueueMood()))
        assertFalse(MoodQueue.isPick(t, suggested = false, source = radio, mood = QueueMood().raised(t, now)))
        assertFalse(MoodQueue.isPick(t, suggested = true, source = playlist, mood = QueueMood().placed(t)))
    }

    @Test fun theQueueGetsBackWhatLeftAndAFewForASongPulledUp() {
        assertEquals(2 + MoodQueue.FOR_A_RAISE, MoodQueue.wanted(mood, answered = 0, ruledOut = 0))
        assertEquals(1, MoodQueue.wanted(mood, answered = mood.rev, ruledOut = 1))
        assertEquals(0, MoodQueue.wanted(mood, answered = mood.rev, ruledOut = 0))
        assertEquals(MoodQueue.MAX_NEW, MoodQueue.wanted(mood, answered = 0, ruledOut = 40))
    }

    @Test fun aListShownAsAListNeverMovesOnlyALiveRadioDoes() {
        val t = track("x", "A")
        // Started from a song (its YouTube id, or a library song's id): a live radio, it adapts.
        assertTrue(MoodQueue.isLiveRadio(PlaySource(PlaySource.Type.RADIO, "Rádio", "dQw4w9WgXcQ")))
        assertTrue(MoodQueue.isLiveRadio(PlaySource(PlaySource.Type.RADIO, "Rádio", "42")))
        // The Home's lists, a genre's recommendations, a friend's top songs: lists, they stay as they are.
        for (id in listOf("discover:foryou", "discover:discoveries", "genre-recs:Rock", "top:abc")) {
            val list = PlaySource(PlaySource.Type.RADIO, "Lista", id)
            assertFalse(id, MoodQueue.isLiveRadio(list))
            assertFalse(id, MoodQueue.isPick(t, suggested = false, source = list, mood = QueueMood()))
            // Its suggestions after the end still follow the mood.
            assertTrue(id, MoodQueue.isPick(t, suggested = true, source = list, mood = QueueMood()))
        }
        assertFalse(MoodQueue.isLiveRadio(PlaySource(PlaySource.Type.PLAYLIST, "Minha", "7")))
        assertFalse(MoodQueue.isLiveRadio(null))
    }

    @Test fun nothingChangesUpToTheSongTheListenerMovedOnlyWhatComesAfterIt() {
        // A radio: every song a pick. The listener pulled "q" up to the third place.
        val q = track("q", "Quiet")
        val feeling = QueueMood().removed(track("gone", "Loud"), pick = true, now = now).raised(q, now)
        val upcoming = listOf(
            entry("a", "Loud", pick = true),
            entry("b", "Other", pick = true),
            MoodQueue.Entry("q", q, false),
            entry("c", "Loud", pick = true),
            entry("d", "Quiet", pick = true),
        )
        val keep = MoodQueue.pinned(upcoming, feeling)
        assertEquals(3, keep)
        val after = MoodQueue.remake(upcoming, listOf(entry("n", "Quiet", pick = true)), MoodLean(feeling), keep)
        // "a" and "b" stay, even "a" by the artist taken out: they come before what was moved.
        assertEquals(listOf("a", "b", "q"), ids(after).take(3))
        // After it, the mood leads: the quiet one first, the loud one last, the new one at the end.
        assertEquals(listOf("d", "c", "n"), ids(after).drop(3))
        assertEquals(3, MoodQueue.firstChange(upcoming, after))
    }

    @Test fun withNothingMovedTheWholeRadioAdapts() {
        val feeling = QueueMood().removed(track("gone", "Loud"), pick = true, now = now)
        val upcoming = listOf(entry("a", "Loud", pick = true), entry("b", "Other", pick = true))
        assertEquals(0, MoodQueue.pinned(upcoming, feeling))
        assertEquals(listOf("b", "a"), ids(MoodQueue.remake(upcoming, emptyList(), MoodLean(feeling))))
    }

    @Test fun aRadioEditedByHandStaysAsLeftUpToTheFurthestEdit() {
        // A radio: every song a pick. The listener took a song out at the fourth place: the songs up to
        // there (and the one now in its place) stay in the order left, even "a" by the artist taken out.
        val feeling = QueueMood().removed(track("gone", "Loud"), pick = true, now = now)
        val upcoming = listOf(
            entry("a", "Loud", pick = true),
            entry("b", "Other", pick = true),
            entry("c", "Quiet", pick = true),
            entry("d", "Loud", pick = true),
            entry("e", "Quiet", pick = true),
        )
        val keep = MoodQueue.kept(upcoming, feeling, handAt = 3)
        assertEquals(4, keep)
        val after = MoodQueue.remake(upcoming, listOf(entry("n", "Quiet", pick = true)), MoodLean(feeling), keep)
        assertEquals(listOf("a", "b", "c", "d", "e", "n"), ids(after))
        assertEquals(5, MoodQueue.firstChange(upcoming, after))
        // No edit reached: nothing kept but the songs pulled up.
        assertEquals(0, MoodQueue.kept(upcoming, feeling, handAt = -1))
    }

    @Test fun inAListOfYoursNewSongsComeOnlyAfterItsEnd() {
        // A playlist: its songs are the listener's; only the suggestions after it are picks.
        val upcoming = listOf(
            entry("m1", "Loud", pick = false),
            entry("m2", "Quiet", pick = false),
            entry("m3", "Loud", pick = false),
            entry("s1", "Loud", pick = true),
            entry("s2", "Quiet", pick = true),
        )
        val after = MoodQueue.remake(upcoming, listOf(entry("n1", "Quiet", pick = true), entry("n2", "Else", pick = true)), lean)
        assertEquals(listOf("m1", "m2", "m3"), ids(after).take(3))
        assertTrue(ids(after).drop(3).containsAll(listOf("s2", "n1", "n2")))
        assertFalse("the artist taken out twice leaves", "s1" in ids(after))
    }
}
