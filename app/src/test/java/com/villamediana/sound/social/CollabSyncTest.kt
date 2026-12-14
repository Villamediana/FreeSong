package com.villamediana.sound.social

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.villamediana.sound.data.LibraryRepository
import com.villamediana.sound.data.db.SoundDatabase
import com.villamediana.sound.online.RemoteTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A playlist changed together with friends, against the real relay (Node): the owner invites, the
 * friend gets it, both change its songs (at the same time too) and see each other's changes; only
 * the owner invites; someone taken out, or everyone when the owner deletes it, keeps a copy.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CollabSyncTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val opened = mutableListOf<SoundDatabase>()

    @After fun tearDown() {
        scope.cancel()
        opened.forEach { it.close() }
    }

    private inner class Phone(name: String) {
        val db = SoundDatabase.inMemory(ApplicationProvider.getApplicationContext()).also { opened += it }
        val library = LibraryRepository(db, scope)
        var token: String? = null
        val api = RelayApi(LocalRelay.http, LocalRelay.base()) { token }
        lateinit var me: Profile
        val collabs = CollabSync({ api }, db.collabs(), library, { me.id }, { token != null }, scope, tmp.newFolder(name))

        init {
            val created = api.createAccount()
            token = created.token
            me = created.me
        }

        suspend fun songs(id: Long) = library.playlistWithSongs(id)!!.songs.map { it.videoId }
        suspend fun join(): Long {
            val invite = api.mailbox().deliveries.last { it.kind == "collab" }.collab!!
            collabs.invited(invite)
            return db.collabs().byCollab(invite.id)!!.playlistId
        }
    }

    private fun friends(a: Phone, b: Phone) {
        a.api.requestFriend(b.me.id)
        b.api.accept(b.api.friends().incoming.single { it.user.id == a.me.id }.requestId)
    }

    private fun song(n: Int) = RemoteTrack("vid${n.toString().padStart(8, '0')}", "https://music.youtube.com/watch?v=vid$n", "Música $n", "Artista", null, 200_000, null)
    private fun id(n: Int) = song(n).videoId

    @Test
    fun invitedFriendGetsIt_bothChangeIt_andEveryoneSees() = runBlocking {
        val ana = Phone("ana")
        val bia = Phone("bia")
        val caio = Phone("caio")
        friends(ana, bia)
        friends(ana, caio)
        friends(bia, caio)
        val mine = ana.library.createPlaylistFrom("Viagem", null, listOf(song(1), song(2)))
        assertTrue(ana.collabs.invite(mine, listOf(bia.me)).isSuccess)

        val hers = bia.join()
        assertEquals("Viagem", bia.library.playlistWithSongs(hers)!!.playlist.name)
        assertEquals(listOf(id(1), id(2)), bia.songs(hers))
        assertEquals(ana.me.id, bia.db.collabs().link(hers)!!.ownerId)
        assertEquals(listOf(ana.me.id, bia.me.id), bia.collabs.people(bia.db.collabs().link(hers)!!).map { it.id })

        // Both change it at once: Bia adds 3, Ana takes 1 out. Nobody loses their change.
        bia.library.addOnlineToPlaylist(hers, song(3))
        bia.collabs.syncAll()
        val row1 = ana.library.playlist(mine).first()!!.entries.first { it.track.videoId == id(1) }
        ana.library.removeFromPlaylist(mine, row1.rowId)
        ana.collabs.syncAll()
        bia.collabs.changed(bia.db.collabs().link(hers)!!.collabId)
        assertEquals(listOf(id(2), id(3)), ana.songs(mine))
        assertEquals(listOf(id(2), id(3)), bia.songs(hers))

        // Only the owner invites.
        assertTrue(bia.collabs.invite(hers, listOf(caio.me)).isFailure)
        val collabId = bia.db.collabs().link(hers)!!.collabId
        val stranger = runCatching { bia.api.inviteToCollab(collabId, caio.me.id, "Viagem", "x") }.exceptionOrNull() as RelayException
        assertEquals(403, stranger.status)

        // Ana takes Bia out: Bia keeps the playlist, as hers, and it no longer follows.
        assertTrue(ana.collabs.remove(mine, bia.me.id).isSuccess)
        bia.collabs.gone(collabId)
        assertNull(bia.db.collabs().link(hers))
        assertEquals(listOf(id(2), id(3)), bia.songs(hers))
        ana.library.addOnlineToPlaylist(mine, song(4))
        ana.collabs.syncAll()
        bia.collabs.syncAll()
        assertEquals(listOf(id(2), id(3)), bia.songs(hers))
    }

    @Test
    fun ownerDeletes_friendsKeepACopy_memberDeletes_leavesOnly() = runBlocking {
        val ana = Phone("ana2")
        val bia = Phone("bia2")
        val caio = Phone("caio2")
        friends(ana, bia)
        friends(ana, caio)
        val mine = ana.library.createPlaylistFrom("Festa", null, listOf(song(1)))
        assertTrue(ana.collabs.invite(mine, listOf(bia.me, caio.me)).isSuccess)
        val hers = bia.join()
        val his = caio.join()

        // Caio deletes it here: he leaves; it goes on for Ana and Bia.
        caio.library.deletePlaylist(his)
        caio.collabs.syncAll()
        ana.collabs.syncAll()
        assertEquals(listOf(ana.me.id, bia.me.id), ana.collabs.people(ana.db.collabs().link(mine)!!).map { it.id })

        // Ana deletes it: it ends; Bia keeps her copy.
        ana.library.deletePlaylist(mine)
        ana.collabs.syncAll()
        bia.collabs.syncAll()
        assertNull(bia.db.collabs().link(hers))
        assertNotNull(bia.library.playlistWithSongs(hers))
        assertEquals(listOf(id(1)), bia.songs(hers))
    }

    @Test
    fun anInviteThatCantBeRead_isDropped_andTheOthersStillCome() = runBlocking {
        val ana = Phone("ana3")
        val bia = Phone("bia3")
        friends(ana, bia)
        val good = ana.library.createPlaylistFrom("Boa", null, listOf(song(1)))
        assertTrue(ana.collabs.invite(good, listOf(bia.me)).isSuccess)
        val invite = bia.api.mailbox().deliveries.last { it.kind == "collab" }.collab!!
        // A broken key (not even base64): the invite is dropped, nothing breaks.
        bia.collabs.invited(invite.copy(key = "%%%"))
        bia.collabs.syncAll()
        assertNull(bia.db.collabs().byCollab(invite.id))
        // The good one joins.
        bia.collabs.invited(invite)
        assertNotNull(bia.db.collabs().byCollab(invite.id))
    }
}
