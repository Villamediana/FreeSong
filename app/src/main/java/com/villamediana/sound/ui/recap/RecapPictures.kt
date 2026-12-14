package com.villamediana.sound.ui.recap

import android.graphics.Bitmap
import com.villamediana.sound.stats.RecapChapter
import java.io.File

/** The retrospective's films and pictures for the share sheet: one file at a time, in the cache's share/ folder. */
object RecapPictures {
    private const val DIR = "share"
    private const val PREFIX = "freesong-retrospectiva-"

    /**
     * Writes [picture] as a JPEG (the story's grain makes a PNG several megabytes) and returns the
     * file. Pictures of earlier shares go first: the folder never piles up.
     */
    fun save(cacheDir: File, picture: Bitmap, year: Int, chapter: RecapChapter, clear: Boolean = true): File {
        // A picture drawn by the GPU can't be read pixel by pixel: copied into memory first.
        val readable = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        val file = if (clear) fresh(cacheDir, year, chapter, "jpg") else File(dir(cacheDir), name(year, chapter, "jpg"))
        file.outputStream().buffered().use { readable.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        return file
    }

    /** Where the chapter's film or picture goes; those of earlier shares are deleted first. */
    fun fresh(cacheDir: File, year: Int, chapter: RecapChapter, extension: String): File = File(clear(cacheDir), name(year, chapter, extension))

    /** Where the film of the whole story goes; those of earlier shares are deleted first. */
    fun whole(cacheDir: File, year: Int): File = File(clear(cacheDir), "$PREFIX$year.mp4")

    /** Deletes the files of earlier shares (before a set of pictures, which [save] then keeps together). */
    fun clear(cacheDir: File): File = dir(cacheDir).also { d -> d.listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() } }

    private fun dir(cacheDir: File) = File(cacheDir, DIR).apply { mkdirs() }

    private fun name(year: Int, chapter: RecapChapter, extension: String) = "$PREFIX$year-${chapter.ordinal + 1}-${chapter.name.lowercase()}.$extension"
}
