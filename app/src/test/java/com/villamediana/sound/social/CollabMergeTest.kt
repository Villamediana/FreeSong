package com.villamediana.sound.social

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollabMergeTest {
    private fun c(name: String, vararg ids: String) = CollabContent(name, ids.map { VSong(it, "Song $it", "Artist") })
    private fun ids(c: CollabContent) = c.songs.map { it.videoId }

    @Test
    fun bothAddSongs_bothStay() {
        val m = CollabMerge.merge(c("L", "a", "b"), c("L", "a", "b", "c"), c("L", "a", "b", "d"))
        assertEquals(listOf("a", "b", "c", "d"), ids(m))
    }

    @Test
    fun oneTakesOut_theOtherAdds_bothChangesKept() {
        val m = CollabMerge.merge(c("L", "a", "b", "c"), c("L", "a", "c"), c("L", "a", "b", "c", "d"))
        assertEquals(listOf("a", "c", "d"), ids(m))
    }

    @Test
    fun takenOutOnTheRelay_goesHereToo() {
        val m = CollabMerge.merge(c("L", "a", "b", "c"), c("L", "a", "b", "c", "x"), c("L", "a", "c"))
        assertEquals(listOf("a", "c", "x"), ids(m))
    }

    @Test
    fun movedOnTheRelay_thatOrderWins_newSongsAtTheEnd() {
        val m = CollabMerge.merge(c("L", "a", "b", "c"), c("L", "a", "b", "c", "x"), c("L", "c", "a", "b"))
        assertEquals(listOf("c", "a", "b", "x"), ids(m))
    }

    @Test
    fun movedHere_thatOrderWins() {
        val m = CollabMerge.merge(c("L", "a", "b", "c"), c("L", "b", "a", "c"), c("L", "a", "b", "c", "d"))
        assertEquals(listOf("b", "a", "c", "d"), ids(m))
    }

    @Test
    fun renamedHere_keepsTheNewName_otherwiseTheRelays() {
        assertEquals("Nova", CollabMerge.merge(c("L", "a"), c("Nova", "a"), c("L", "a")).name)
        assertEquals("Deles", CollabMerge.merge(c("L", "a"), c("L", "a"), c("Deles", "a")).name)
    }

    @Test
    fun withoutBase_nothingGoes_everythingJoins() {
        val m = CollabMerge.merge(null, c("L", "a", "x"), c("L", "a", "b"))
        assertEquals(listOf("a", "b", "x"), ids(m))
    }

    @Test
    fun sameAs_looksAtNameAndOrder() {
        assert(c("L", "a", "b").sameAs(c("L", "a", "b")))
        assert(!c("L", "a", "b").sameAs(c("L", "b", "a")))
        assert(!c("L", "a").sameAs(c("M", "a")))
    }

    @Test
    fun aPlaylistsLinkTravelsInTheVault_andOneWithoutStaysWithout() {
        val withLink = VPlaylist("1", "Junto", createdAt = 1, updatedAt = 2, collab = VCollab("cabc", "u1", "S2V5"))
        val text = RelayJson.encodeToString(VPlaylist.serializer(), withLink)
        assert(text.contains("\"cl\":{\"i\":\"cabc\",\"o\":\"u1\",\"k\":\"S2V5\"}")) { text }
        assertEquals(withLink, RelayJson.decodeFromString(VPlaylist.serializer(), text))
        val without = RelayJson.decodeFromString(VPlaylist.serializer(), RelayJson.encodeToString(VPlaylist.serializer(), withLink.copy(collab = null)))
        assertNull(without.collab)
    }
}
