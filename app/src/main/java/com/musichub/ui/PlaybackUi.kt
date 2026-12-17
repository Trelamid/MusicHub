package com.musichub.ui

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.musichub.core.Track
import com.musichub.player.mediaItem
import com.musichub.player.track

data class PlaybackUi(
    val track: Track? = null,
    val position: Long = 0,
    val duration: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val previous: Boolean = false,
    val next: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    val shuffle: Boolean = false,
    val error: Boolean = false,
    val audible: Boolean = false
)

fun MediaController.snapshot(): PlaybackUi {
    val track = currentMediaItem?.track()
    val duration = this.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: track?.durationMs ?: 0
    return PlaybackUi(track, currentPosition.coerceIn(0, duration), duration,
        playWhenReady && playbackState != Player.STATE_ENDED,
        playbackState == Player.STATE_BUFFERING, hasPreviousMediaItem(), hasNextMediaItem(),
        repeatMode, shuffleModeEnabled, playerError != null, isPlaying)
}

fun MediaController.togglePlayback() {
    if (playWhenReady && playbackState != Player.STATE_ENDED && playerError == null) {
        pause()
    } else {
        if (playbackState == Player.STATE_ENDED && currentMediaItemIndex >= 0)
            seekToDefaultPosition(currentMediaItemIndex)
        if (playbackState == Player.STATE_IDLE) prepare()
        play()
    }
}

fun MediaController.playQueue(queue: List<Track>, index: Int) {
    if (index !in queue.indices) return
    setMediaItems(queue.map { it.mediaItem() }, index, 0)
    prepare()
    play()
}

/** Closing the mini-player also clears the MediaSession queue and saved playback snapshot. */
fun MediaController.dismissPlayback() {
    pause()
    stop()
    clearMediaItems()
}
