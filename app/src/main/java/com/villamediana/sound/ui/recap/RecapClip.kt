package com.villamediana.sound.ui.recap

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle

// Apart from the scenes and the screen: the video classes load only when the story really plays
// (tests draw it silent, and loading them there brought the graphics down).

/**
 * The song of the year's clip ([clipId], null: none) as the full player shows it: the shared
 * [RecapViewModel.canvas], when clips are on in the settings. Let go when the story leaves.
 */
@Composable
internal fun rememberRecapClip(vm: RecapViewModel, clipId: String?): androidx.media3.common.Player? {
    val videoOn by androidx.compose.runtime.remember(vm) { vm.videoOn }.collectAsStateWithLifecycle(initialValue = false)
    val canvas = vm.canvas
    val wanted = clipId?.takeIf { videoOn }
    androidx.compose.runtime.LaunchedEffect(wanted) { canvas.show(wanted) }
    androidx.compose.runtime.DisposableEffect(canvas) { onDispose { canvas.show(null) } }
    val showing by canvas.player.collectAsStateWithLifecycle()
    val showingId by canvas.videoId.collectAsStateWithLifecycle()
    return showing?.takeIf { wanted != null && showingId == wanted }
}

/**
 * The clip filling the screen behind the song of the year: cropped like a cover, under a dark veil
 * and the story's night rising from the bottom (the words stay readable). It comes out of the night
 * as [shown] goes 0 → 1, and only once its first frames are there (a TextureView ignores alpha:
 * the veil is painted over it).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun ClipBehind(player: androidx.media3.common.Player, shown: Float) {
    val presentation = androidx.media3.ui.compose.state.rememberPresentationState(player)
    val frames by androidx.compose.animation.core.animateFloatAsState(if (presentation.coverSurface) 0f else 1f, androidx.compose.animation.core.tween(700), label = "clip")
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .drawWithContent {
                drawContent()
                drawRect(StoryInk.copy(alpha = 0.55f))
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.55f to StoryInk.copy(alpha = 0.35f), 1f to StoryInk))
                drawRect(StoryInk, alpha = 1f - easeOut(shown) * frames)
            },
    ) {
        val video = presentation.videoSizeDp
        val ratio = video?.let { if (it.height > 0f) it.width / it.height else null } ?: (16f / 9f)
        val boxRatio = maxWidth / maxHeight
        val (w, h) = if (ratio > boxRatio) (maxHeight * ratio) to maxHeight else maxWidth to (maxWidth / ratio)
        androidx.media3.ui.compose.PlayerSurface(
            player = player,
            surfaceType = androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW,
            modifier = Modifier.requiredSize(w, h).align(Alignment.Center),
        )
    }
}
