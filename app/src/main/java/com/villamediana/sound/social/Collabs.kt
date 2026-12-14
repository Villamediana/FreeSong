package com.villamediana.sound.social

import com.villamediana.sound.data.LibraryRepository
import com.villamediana.sound.data.db.CollabDao
import com.villamediana.sound.data.db.CollabLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/** What a collaborative playlist holds (sealed with its key on the relay): its name and songs, in order. */
@Serializable
data class CollabContent(
    @SerialName("n") val name: String,
    @SerialName("s") val songs: List<VSong> = emptyList(),
) {
    /** The same playlist (name and the songs in order), whatever their details say. */
    fun sameAs(other: CollabContent?): Boolean =
        other != null && name == other.name && songs.map { it.videoId } == other.songs.map { it.videoId }
}

/**
 * Two changes to one collaborative playlist made at once, put together: what this phone has
 * ([local]), what the relay has ([remote], written by someone else) and what both had when they last
 * agreed ([base]). A song added on either side stays, a song taken out on either side goes; the
 * order is the side that moved songs around (the relay's when both did), the other side's new songs
 * at the end; the name is the one changed. Without [base] (a phone that never had it) nothing is
 * taken out. Pure.
 */
object CollabMerge {
    fun merge(base: CollabContent?, local: CollabContent, remote: CollabContent): CollabContent {
        val baseIds = base?.songs?.map { it.videoId }.orEmpty()
        val baseSet = baseIds.toHashSet()
        val localIds = local.songs.map { it.videoId }.distinct()
        val remoteIds = remote.songs.map { it.videoId }.distinct()
        val goneLocal = baseSet - localIds.toSet()
        val goneRemote = baseSet - remoteIds.toSet()
        fun kept(ids: List<String>) = ids.filter { it in baseSet }
        // Who moved songs around: the songs both started with, in a new order.
        val remoteMoved = kept(remoteIds).filter { it !in goneLocal } != baseIds.filter { it !in goneLocal && it !in goneRemote }
        val (first, second) = if (remoteMoved || base == null) remoteIds to localIds else localIds to remoteIds
        val gone = goneLocal + goneRemote
        val order = LinkedHashSet<String>()
        first.filterTo(order) { it !in gone }
        second.filterTo(order) { it !in gone && it !in baseSet }
        val details = (local.songs + remote.songs).associateBy { it.videoId }
        val name = if (base != null && local.name != base.name) local.name else remote.name
        return CollabContent(name, order.mapNotNull { details[it] })
    }
}

/**
 * Collaborative playlists: the owner shares a playlist with friends, everyone changes its songs,
 * and every phone in it follows. Only the owner invites or takes someone out (or ends it); someone
 * taken out, or everyone when the owner ends it, keeps the playlist as their own. The contents go
 * to the relay sealed with the playlist's key, which travels to the friends in the invite (and to
 * this profile's other phones in the vault).
 *
 * A change here (any song added, taken out, moved, or the name) goes up a moment later; the relay
 * keeps versions, so two phones changing at once never lose each other's change ([CollabMerge]).
 * A change somewhere else comes down when the relay says so (live), when the app comes to the
 * screen, and in the background check.
 */
@OptIn(FlowPreview::class)
class CollabSync(
    private val api: () -> RelayApi,
    private val dao: CollabDao,
    private val library: LibraryRepository,
    private val me: () -> String?,
    private val ready: () -> Boolean,
    private val scope: CoroutineScope,
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val random = SecureRandom()

    /** Each shared playlist's link here (who owns it, who is in it), by playlist id. */
    val links: Flow<Map<Long, CollabLink>> = dao.observeAll().map { all -> all.associateBy { it.playlistId } }

    fun observe(playlistId: Long): Flow<CollabLink?> = dao.observe(playlistId)

    /** The ids of the playlists shared with friends (the Library marks them). */
    val sharedIds: kotlinx.coroutines.flow.StateFlow<Set<Long>> =
        links.map { it.keys }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptySet())

    /** The people in a shared playlist as last told (the owner first). */
    fun people(link: CollabLink): List<Profile> =
        runCatching { RelayJson.decodeFromString(ListSerializer(Profile.serializer()), link.membersJson) }.getOrDefault(emptyList())

    fun isOwner(link: CollabLink): Boolean = link.ownerId == me()

    /** Watches the shared playlists here: a change goes up a moment after it is made. */
    fun start() {
        scope.launch {
            combine(library.playlists.map { lists -> lists.associate { it.id to it.playlist.updatedAt } }, dao.observeAll()) { times, links ->
                links.filter { l -> times[l.playlistId]?.let { it != l.syncedAt } == true }.map { it.playlistId }.toSet()
            }
                .distinctUntilChanged()
                .debounce(PUSH_AFTER_MS)
                .collect { changed -> if (ready()) for (id in changed) quietly { push(id) } }
        }
        // Deleted here: the owner ends it for everyone (they keep copies), a member leaves.
        scope.launch {
            dao.observeLeaves().collect { n -> if (n > 0 && ready()) quietly { flushLeaves() } }
        }
    }

    // ---------------------------------------------------------------- sharing

    /**
     * Shares [playlistId] with [friends] (shared now if it wasn't): they get it in their library and a
     * note in the conversation. Only the owner invites.
     */
    suspend fun invite(playlistId: Long, friends: List<Profile>): Result<Unit> = runCatching {
        val myId = me() ?: throw RelayException(401, "no_account")
        val link = lock.withLock {
            dao.link(playlistId) ?: run {
                val p = library.playlistWithSongs(playlistId) ?: throw IllegalStateException("no playlist")
                val content = contentOf(p)
                val key = ByteArray(32).also(random::nextBytes)
                val created = io { api().createCollab(VaultCrypto.sealCollab(encode(content), key)) }
                CollabLink(playlistId, created.id, myId, VaultCrypto.b64(key), created.rev, encode(content).decodeToString(), p.playlist.updatedAt)
                    .also { dao.put(it) }
            }
        }
        if (link.ownerId != myId) throw RelayException(403, "not_owner")
        val name = library.playlistWithSongs(playlistId)?.playlist?.name ?: "Playlist"
        for (f in friends) io { api().inviteToCollab(link.collabId, f.id, name.take(200), link.key) }
        refresh(link.collabId)
    }

    /** The owner takes [userId] out (they keep their copy). */
    suspend fun remove(playlistId: Long, userId: String): Result<Unit> = runCatching {
        val link = dao.link(playlistId) ?: return@runCatching
        io { api().removeFromCollab(link.collabId, userId) }
        refresh(link.collabId)
    }

    /** A member leaves on their own: the playlist stays here, as theirs. */
    suspend fun leave(playlistId: Long): Result<Unit> = runCatching {
        val myId = me() ?: return@runCatching
        val link = dao.link(playlistId) ?: return@runCatching
        if (link.ownerId == myId) return@runCatching
        try {
            io { api().removeFromCollab(link.collabId, myId) }
        } catch (e: RelayException) {
            if (e.status !in 400..499) throw e
        }
        lock.withLock { unlink(link) }
    }

    /**
     * An invite came in the conversation: the playlist comes to the library. Kept first (the invite
     * comes only once): when the relay can't be reached now, the next check brings it.
     */
    suspend fun invited(invite: CollabInvite) {
        pending(add = invite)
        joinPending()
    }

    // ---------------------------------------------------------------- in step

    /** Everything in step: invites not joined yet, playlists left here, and what changed on the relay. */
    suspend fun syncAll() {
        if (!ready()) return
        joinPending()
        flushLeaves()
        val mine = io { api().collabs() }
        val byId = mine.associateBy { it.id }
        for (link in dao.all()) {
            val info = byId[link.collabId]
            // One playlist that goes wrong doesn't hold the others.
            quietly {
                when {
                    info == null -> lock.withLock { unlink(link) }
                    info.rev != link.rev || link.baseJson == null -> pull(link.collabId)
                    else -> lock.withLock { dao.link(link.playlistId)?.let { dao.put(it.copy(membersJson = peopleJson(info))) } }
                }
            }
        }
        // Changed here while offline.
        for (link in dao.all()) quietly { push(link.playlistId) }
    }

    /** The relay said [collabId] changed (or its people did). */
    suspend fun changed(collabId: String) {
        if (dao.byCollab(collabId) != null) pull(collabId)
    }

    /** The relay said [collabId] is over for this profile (taken out, or the owner ended it): the playlist stays, as ours. */
    suspend fun gone(collabId: String) = lock.withLock {
        dao.byCollab(collabId)?.let { unlink(it) }
    }

    private suspend fun refresh(collabId: String) = pull(collabId)

    /** What the relay has comes in (put together with what changed here); goes up again if this phone had changes. */
    private suspend fun pull(collabId: String) {
        val again = lock.withLock {
            val link = dao.byCollab(collabId) ?: return
            val info = io { api().collab(collabId) } ?: run { unlink(link); return }
            val key = VaultCrypto.unb64(link.key)
            val remote = info.data?.let { VaultCrypto.openCollab(it, key) }?.let(::decode) ?: return
            val base = link.baseJson?.let { decode(it.encodeToByteArray()) }
            val here = library.playlistWithSongs(link.playlistId) ?: return
            val local = contentOf(here)
            val merged = CollabMerge.merge(base, local, remote)
            val syncedAt = if (merged.sameAs(local) && merged.name == local.name) here.playlist.updatedAt else apply(link.playlistId, merged)
            dao.put(link.copy(rev = info.rev, baseJson = encode(remote).decodeToString(), syncedAt = syncedAt, membersJson = peopleJson(info)))
            !merged.sameAs(remote)
        }
        if (again) push(dao.byCollab(collabId)?.playlistId ?: return)
    }

    /** What changed here goes up over the version this phone has; someone faster: theirs comes in first, then it goes again. */
    private suspend fun push(playlistId: Long) {
        repeat(PUSH_TRIES) {
            val stale = lock.withLock {
                val link = dao.link(playlistId) ?: return
                val here = library.playlistWithSongs(playlistId) ?: return
                val local = contentOf(here)
                val base = link.baseJson?.let { decode(it.encodeToByteArray()) }
                if (base == null || link.rev == 0L) return@withLock true // never had it: bring it first
                if (local.sameAs(base)) {
                    if (link.syncedAt != here.playlist.updatedAt) dao.put(link.copy(syncedAt = here.playlist.updatedAt))
                    return
                }
                try {
                    val rev = io { api().putCollab(link.collabId, link.rev, VaultCrypto.sealCollab(encode(local), VaultCrypto.unb64(link.key))) }
                    dao.put(link.copy(rev = rev, baseJson = encode(local).decodeToString(), syncedAt = here.playlist.updatedAt))
                    return
                } catch (e: RelayException) {
                    when (e.status) {
                        409 -> true
                        404, 403 -> { unlink(link); return }
                        else -> throw e
                    }
                }
            }
            if (stale) pullOnly(playlistId)
        }
    }

    /** Brings the relay's version without going up again (the push loop does). */
    private suspend fun pullOnly(playlistId: Long) {
        lock.withLock {
            val link = dao.link(playlistId) ?: return
            val info = io { api().collab(link.collabId) } ?: run { unlink(link); return }
            val remote = info.data?.let { VaultCrypto.openCollab(it, VaultCrypto.unb64(link.key)) }?.let(::decode) ?: return
            val base = link.baseJson?.let { decode(it.encodeToByteArray()) }
            val here = library.playlistWithSongs(playlistId) ?: return
            val merged = CollabMerge.merge(base, contentOf(here), remote)
            apply(playlistId, merged)
            // In step with the relay's version; the merged change goes up next round.
            val after = library.playlistWithSongs(playlistId)?.playlist?.updatedAt ?: 0
            dao.put(link.copy(rev = info.rev, baseJson = encode(remote).decodeToString(), syncedAt = after, membersJson = peopleJson(info)))
        }
    }

    /** No longer shared: the playlist stays here, as this profile's own. */
    private suspend fun unlink(link: CollabLink) {
        dao.unlink(link.playlistId)
    }

    private suspend fun flushLeaves() {
        val myId = me() ?: return
        for (leave in dao.leaves()) {
            try {
                io { if (leave.ownerId == myId) api().deleteCollab(leave.collabId) else api().removeFromCollab(leave.collabId, myId) }
                dao.left(leave.collabId)
            } catch (e: RelayException) {
                if (e.status in 400..499) dao.left(leave.collabId)
            } catch (e: IOException) {
                return
            }
        }
    }

    private suspend fun joinPending() {
        if (!ready()) return
        for (invite in pending()) {
            try {
                lock.withLock {
                    if (dao.byCollab(invite.id) == null) {
                        val info = io { api().collab(invite.id) }
                        val content = info?.data?.let { VaultCrypto.openCollab(it, VaultCrypto.unb64(invite.key)) }?.let(::decode)
                        if (info != null && content != null) {
                            val id = library.createPlaylistFrom(content.name, null, content.songs.map { it.toRemote() })
                            val at = library.playlistWithSongs(id)?.playlist?.updatedAt ?: 0
                            dao.put(CollabLink(id, invite.id, info.owner?.id ?: "", invite.key, info.rev, encode(content).decodeToString(), at, peopleJson(info)))
                        }
                    }
                }
                pending(remove = invite.id)
            } catch (e: RelayException) {
                if (e.status in 400..499) pending(remove = invite.id)
            } catch (e: IOException) {
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // An invite that can't be read (a bad key): it won't get better, and it mustn't hold the others.
                pending(remove = invite.id)
            }
        }
    }

    // ---------------------------------------------------------------- the vault (this profile's other phones)

    /** The link of a playlist, as the vault carries it to this profile's other phones. */
    suspend fun vaultLinks(): Map<Long, VCollab> = dao.all().associate { it.playlistId to VCollab(it.collabId, it.ownerId, it.key) }

    /** A shared playlist came from another phone of this profile: linked here too (its contents come with the next check). */
    suspend fun fromVault(playlistId: Long, c: VCollab) {
        if (dao.link(playlistId) != null || dao.byCollab(c.id) != null) return
        dao.put(CollabLink(playlistId, c.id, c.owner, c.key))
    }

    // ---------------------------------------------------------------- helpers

    /** Applies [content] to the playlist (its name and songs); its new change time. */
    private suspend fun apply(playlistId: Long, content: CollabContent): Long {
        val p = library.playlistWithSongs(playlistId)?.playlist ?: return 0
        val at = maxOf(now(), p.updatedAt + 1)
        library.putPlaylistFromVault(p.createdAt, at, content.name, p.description, p.sourceUrl, p.pinned, content.songs.map { it.toRemote() }, playlistId)
        return at
    }

    private fun contentOf(p: LibraryRepository.VaultPlaylist) =
        CollabContent(p.playlist.name, p.songs.distinctBy { it.videoId }.map { it.toV() })

    private fun peopleJson(info: CollabInfo): String =
        RelayJson.encodeToString(ListSerializer(Profile.serializer()), listOfNotNull(info.owner) + info.members.filter { it.id != info.owner?.id })

    private fun encode(c: CollabContent): ByteArray = RelayJson.encodeToString(CollabContent.serializer(), c).encodeToByteArray()

    private fun decode(bytes: ByteArray): CollabContent? = runCatching { RelayJson.decodeFromString(CollabContent.serializer(), bytes.decodeToString()) }.getOrNull()

    private val pendingFile get() = File(dir, "collab-invites.json")

    private suspend fun pending(add: CollabInvite? = null, remove: String? = null): List<CollabInvite> = withContext(Dispatchers.IO) {
        synchronized(this@CollabSync) {
            val list = runCatching { RelayJson.decodeFromString(ListSerializer(CollabInvite.serializer()), pendingFile.readText()) }.getOrDefault(emptyList())
            val next = (list.filter { it.id != remove && it.id != add?.id } + listOfNotNull(add))
            if (add != null || remove != null) runCatching { pendingFile.writeText(RelayJson.encodeToString(ListSerializer(CollabInvite.serializer()), next)) }
            next
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline, the relay said no, or something odd in a playlist (a bad key from an invite):
            // the next check tries again, and the app goes on.
            android.util.Log.w("CollabSync", "collab step failed", e)
        }
    }

    companion object {
        const val PUSH_AFTER_MS = 1_500L
        private const val PUSH_TRIES = 4
    }
}

/** A shared playlist's link as the vault carries it (its id on the relay, its owner, its key). */
@Serializable
data class VCollab(@SerialName("i") val id: String, @SerialName("o") val owner: String, @SerialName("k") val key: String)
