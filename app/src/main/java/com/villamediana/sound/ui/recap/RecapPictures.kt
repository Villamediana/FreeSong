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
    fun save(cacheDir: File, picture: Bitmap, year: Int, chapter: RecapChapter): File {
        // A picture drawn by the GPU can't be read pixel by pixel: copied into memory first.
        val readable = if (picture.config == Bitmap.Config.HARDWARE) picture.copy(Bitmap.Config.ARGB_8888, false) else picture
        val file = fresh(cacheDir, year, chapter, "jpg")
        file.outputStream().buffered().use { readable.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        return file
    }

    /** Where the chapter's film or picture goes; those of earlier shares are deleted first. */
    fun fresh(cacheDir: File, year: Int, chapter: RecapChapter, extension: String): File {
        val dir = File(cacheDir, DIR).apply { mkdirs() }
        dir.listFiles { f -> f.name.startsWith(PREFIX) }?.forEach { it.delete() }
        return File(dir, "$PREFIX$year-${chapter.ordinal + 1}-${chapter.name.lowercase()}.$extension")
    }
}
