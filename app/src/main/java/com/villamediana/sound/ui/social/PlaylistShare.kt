package com.villamediana.sound.ui.social

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.villamediana.sound.R
import com.villamediana.sound.SoundApplication
import com.villamediana.sound.data.db.SharedSong
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.playback.PlaySource
import com.villamediana.sound.social.PlaylistRef
import com.villamediana.sound.social.Profile
import com.villamediana.sound.social.SongRef
import com.villamediana.sound.social.playlistSongs
import com.villamediana.sound.ui.components.Cover
import com.villamediana.sound.ui.components.MosaicCover
import com.villamediana.sound.ui.components.PillButton
import com.villamediana.sound.ui.components.songCount
import com.villamediana.sound.ui.sheets.SheetFeedback
import com.villamediana.sound.ui.sheets.SoundSheet
import com.villamediana.sound.ui.theme.SoundColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// A playlist in the conversation: sent whole from its ⋮ (or from the chat's music), it arrives as
// a card with its mosaic; the friend plays it, or keeps it in their library.

/**
 * Sends [tracks] as the playlist [name] to [friend] (the songs only on this phone stay out: there
 * is nothing to play elsewhere) and tells how it went in [feedback]. Goes on in the app's scope.
 */
fun sendPlaylist(friend: Profile, name: String, tracks: List<Track>, feedback: SheetFeedback, res: Resources, replyTo: Long? = null) {
    val graph = SoundApplication.graph
    graph.scope.launch(Dispatchers.Main) {
        // Thousands of songs are a lot of text: worked out off the main thread.
        val (playlist, left) = withContext(Dispatchers.Default) {
            val p = PlaylistRef.of(name, tracks.mapNotNull(SongRef::of))
            p to (tracks.distinctBy { it.videoId?.takeIf(String::isNotBlank) ?: "t:${it.id}" }.size - (p?.tracks?.size ?: 0))
        }
        if (playlist == null) {
            feedback.show(res.getString(R.string.send_playlist_nothing))
            return@launch
        }
        graph.social.songs.sendPlaylist(friend.id, playlist, replyTo)
            .onSuccess {
                feedback.show(
                    if (left > 0) res.getQuantityString(R.plurals.send_playlist_sent_partial, left, left, friend.name)
                    else res.getString(R.string.send_playlist_sent, friend.name),
                )
            }
            .onFailure { feedback.show(res.getString(R.string.send_failed)) }
    }
}

/** True when some song of [tracks] can go to a friend (a playlist of files only on this phone can't). */
fun canSendPlaylist(tracks: List<Track>): Boolean = tracks.any { !it.videoId.isNullOrBlank() }

/** The songs of a playlist message, read off the main thread (a big one is a lot of text); null while reading. */
@Composable
private fun rememberPlaylistSongs(m: SharedSong): List<SongRef>? {
    val songs by produceState<List<SongRef>?>(null, m.id, m.text) {
        value = withContext(Dispatchers.Default) { m.playlistSongs }
    }
    return songs
}

/** "12 músicas"; "músicas em outro celular" for one the vault brought without its songs; nothing while reading. */
@Composable
private fun playlistCount(songs: List<SongRef>?): String = when {
    songs == null -> " "
    songs.isEmpty() -> stringResource(R.string.chat_playlist_elsewhere)
    else -> songCount(songs.size)
}

/** "Mandar pra quem?" for a whole playlist; its songs are read once a friend is picked. */
@Composable
fun SendPlaylistSheet(name: String, tracks: suspend () -> List<Track>, feedback: SheetFeedback, onDismiss: () -> Unit) {
    val graph = SoundApplication.graph
    val res = LocalContext.current.resources
    val friends by graph.social.friends.collectAsStateWithLifecycle()
    FriendPickerSheet(
        title = stringResource(R.string.send_pick_friend),
        confirm = stringResource(R.string.sheet_send_friend),
        single = true,
        onPick = { ids ->
            val friend = friends.friends.firstOrNull { it.id == ids.firstOrNull() } ?: return@FriendPickerSheet
            graph.scope.launch(Dispatchers.Main) {
                sendPlaylist(friend, name, withContext(Dispatchers.IO) { tracks() }, feedback, res)
            }
        },
        onDismiss = onDismiss,
    )
}

/** Where a playlist saved from the conversation came from: the same message on every phone of the profile. */
internal fun chatPlaylistSource(m: SharedSong) = "freesong:chat/${m.friendId}/${m.direction}/${m.deliveryId}"

private fun SongRef.picture(): String = cover ?: SongRef.thumbnailOf(videoId)

/** The card of a playlist in a balloon: its mosaic, name, how many songs and the time. */
@Composable
internal fun PlaylistBody(m: SharedSong, time: String) {
    val songs = rememberPlaylistSongs(m)
    val covers = remember(songs) { songs.orEmpty().map { it.picture() }.distinct().take(4) }
    Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(60.dp)) {
            MosaicCover(covers.ifEmpty { listOfNotNull(m.cover) }, Modifier.size(60.dp), seed = m.title, shape = RoundedCornerShape(12.dp))
            Box(
                Modifier.align(Alignment.Center).size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.widthIn(max = 196.dp).padding(end = 6.dp)) {
            Text(
                stringResource(R.string.chat_playlist).uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = SoundColors.Accent,
                maxLines = 1,
            )
            Text(m.title, style = MaterialTheme.typography.titleSmall, color = SoundColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(playlistCount(songs), style = MaterialTheme.typography.bodySmall, color = SoundColors.TextMuted, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Text(time, style = MaterialTheme.typography.labelSmall, color = SoundColors.TextFaint)
        }
    }
}

/**
 * A playlist from the conversation, opened: play it (in order or shuffled), keep it in the library
 * (once: after that it opens the saved one), or play from any of its songs.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SharedPlaylistSheet(m: SharedSong, friendName: String, onDismiss: () -> Unit, onOpen: (Long) -> Unit) {
    val graph = SoundApplication.graph
    val scope = rememberCoroutineScope()
    val loaded = rememberPlaylistSongs(m)
    val songs = loaded.orEmpty()
    val covers = remember(songs) { songs.map { it.picture() }.distinct().take(4) }
    val source = chatPlaylistSource(m)
    // The library's copy of it, when it was already kept (here or on another phone of this profile).
    val saved by produceState<Long?>(null, source) {
        value = withContext(Dispatchers.IO) { graph.library.playlistBySourceUrl(source)?.id }
    }
    var keeping by remember { mutableStateOf(false) }
    var keptId by remember { mutableStateOf<Long?>(null) }
    val inLibrary = keptId ?: saved

    fun play(index: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val remote = songs.map { it.toRemote() }
        val playSource = PlaySource(PlaySource.Type.PLAYLIST, m.title, source)
        if (shuffle) {
            val order = remote.shuffled()
            graph.player.playOnline(order, 0, playSource)
        } else {
            graph.player.playOnline(remote, index, playSource)
        }
        onDismiss()
    }

    fun keep() {
        val id = inLibrary
        if (id != null) {
            onDismiss()
            onOpen(id)
            return
        }
        if (keeping) return
        keeping = true
        scope.launch {
            val newId = withContext(Dispatchers.IO) { graph.library.createPlaylistFrom(m.title, source, songs.map { it.toRemote() }) }
            keptId = newId
            keeping = false
        }
    }

    SoundSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            MosaicCover(covers.ifEmpty { listOfNotNull(m.cover) }, Modifier.size(84.dp), seed = m.title, shape = RoundedCornerShape(14.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, style = MaterialTheme.typography.titleLarge, color = SoundColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(
                        if (m.mine) stringResource(R.string.chat_playlist_you_sent) else stringResource(R.string.chat_playlist_from, friendName),
                        playlistCount(loaded),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SoundColors.TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(stringResource(R.string.play), onClick = { play(0) }, icon = Icons.Rounded.PlayArrow, filled = true, enabled = songs.isNotEmpty(), modifier = Modifier.weight(1f))
            PillButton(stringResource(R.string.shuffle), onClick = { play(0, shuffle = true) }, icon = Icons.Rounded.Shuffle, enabled = songs.isNotEmpty(), modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(10.dp))
        PillButton(
            stringResource(if (inLibrary != null) R.string.chat_playlist_open else R.string.chat_playlist_keep),
            onClick = ::keep,
            icon = if (inLibrary != null) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.PlaylistAdd,
            enabled = songs.isNotEmpty() && !keeping,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
            itemsIndexed(songs, key = { i, s -> "$i-${s.videoId}" }) { i, s ->
                Row(
                    Modifier.fillMaxWidth().clickable { play(i) }.height(60.dp).padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(s.picture(), Modifier.size(44.dp), seed = s.album ?: s.title, shape = RoundedCornerShape(8.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, style = MaterialTheme.typography.titleSmall, color = SoundColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.artist, style = MaterialTheme.typography.bodySmall, color = SoundColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            item(key = "end") { Spacer(Modifier.height(16.dp)) }
        }
    }
}
