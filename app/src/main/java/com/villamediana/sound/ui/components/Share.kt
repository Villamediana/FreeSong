package com.villamediana.sound.ui.components

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.villamediana.sound.R
import com.villamediana.sound.data.db.Track
import com.villamediana.sound.data.isOnline
import com.villamediana.sound.data.shareUrl
import com.villamediana.sound.online.FreeSongLinks
import com.villamediana.sound.online.RemoteCollection
import com.villamediana.sound.online.RemoteTrack
import java.io.File

/** Android share sheet for songs, files and collections. */
object Share {
    /**
     * "Título — Artista" + link. The link is FreeSong's own ([FreeSongLinks]): whoever has the app
     * opens the song in it, anyone else gets a page with the app and the song on YouTube Music.
     */
    fun trackLink(context: Context, track: Track) {
        val url = track.shareUrl ?: return
        text(context, "${track.title} — ${track.artist}\n${FreeSongLinks.of(url)}", context.getString(R.string.share_song))
    }

    fun remoteTrack(context: Context, track: RemoteTrack) =
        text(context, "${track.title} — ${track.artist}\n${FreeSongLinks.of(track.url)}", context.getString(R.string.share_song))

    fun collection(context: Context, c: RemoteCollection) =
        text(context, listOfNotNull(c.title, c.author).joinToString(" — ") + "\n" + FreeSongLinks.of(c.url), context.getString(R.string.share_song))

    /** Sends the audio file itself (WhatsApp, Bluetooth, Drive…). Only for downloaded songs. */
    fun trackFile(context: Context, track: Track) {
        if (track.isOnline) return trackLink(context, track)
        val file = File(track.filePath)
        if (!file.exists()) return trackLink(context, track)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = track.mimeType.ifEmpty { "audio/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, "${track.title} — ${track.artist}")
            clipData = ClipData.newRawUri(track.title, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(context, intent, context.getString(R.string.share_file))
    }

    /**
     * Sends a video or a picture ([file], under the cache's share/ folder) through the share sheet:
     * Instagram shows its Stories there, WhatsApp its status and chats. [caption] goes along where
     * the app takes text (WhatsApp, X); Stories ignore it.
     */
    fun media(context: Context, file: File, caption: String?) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val video = file.extension.equals("mp4", ignoreCase = true)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = when {
                video -> "video/mp4"
                file.extension.equals("png", ignoreCase = true) -> "image/png"
                else -> "image/jpeg"
            }
            putExtra(Intent.EXTRA_STREAM, uri)
            caption?.let { putExtra(Intent.EXTRA_TEXT, it) }
            // The preview in the share sheet, and the read grant for whoever is picked.
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(context, intent, context.getString(if (video) R.string.share_video else R.string.share_image))
    }

    /** Sends several pictures ([files], under the cache's share/ folder) at once, in their order. */
    fun pictures(context: Context, files: List<File>, caption: String?) {
        if (files.size == 1) return media(context, files[0], caption)
        val uris = files.map { FileProvider.getUriForFile(context, context.packageName + ".files", it) }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            caption?.let { putExtra(Intent.EXTRA_TEXT, it) }
            clipData = ClipData.newRawUri(files[0].name, uris[0]).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(context, intent, context.getString(R.string.share_image))
    }

    private fun text(context: Context, body: String, title: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, body)
        }
        start(context, intent, title)
    }

    private fun start(context: Context, intent: Intent, title: String) {
        try {
            context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
        }
    }
}
