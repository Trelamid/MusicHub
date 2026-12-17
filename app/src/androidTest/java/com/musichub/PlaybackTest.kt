package com.musichub

import android.content.ComponentName
import android.os.SystemClock
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.musichub.core.Track
import com.musichub.player.PlaybackService
import com.musichub.player.mediaItem
import com.musichub.ui.dismissPlayback
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class PlaybackTest {
    @Test fun localQueueSeekRepeatAndShuffle() {
        val app = ApplicationProvider.getApplicationContext<MusicHubApp>()
        val tracks = List(2) { Track(UUID.randomUUID().toString().replace("-", "").take(11),
            "Fixture " + it, "MusicHub test", 2_000) }
        val previous = runBlocking { app.playerStore.load() }
        try {
            runBlocking {
                tracks.forEach { track ->
                    val part = app.library.temporaryFile(track.id).apply { writeBytes(wave()) }
                    try {
                        app.library.publish(track, part)
                    } finally {
                        part.delete()
                    }
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                val future = main {
                    MediaController.Builder(app, SessionToken(app,
                        ComponentName(app, PlaybackService::class.java))).buildAsync()
                }
                try {
                    val controller = future.get(15, TimeUnit.SECONDS)
                    try {
                        main {
                            controller.pause()
                            controller.repeatMode = Player.REPEAT_MODE_OFF
                            controller.shuffleModeEnabled = false
                            controller.setMediaItems(tracks.map { it.mediaItem() }, 0, 0)
                        }
                        await("Local queue not applied") {
                            controller.mediaItemCount == 2 && controller.currentMediaItem?.mediaId == tracks[0].id
                        }
                        main { controller.prepare() }
                        await("Local audio not ready") { controller.playbackState == Player.STATE_READY }
                        assertFalse(main { controller.playWhenReady })

                        main { controller.seekToNextMediaItem() }
                        await("Next track failed") { controller.currentMediaItemIndex == 1 }
                        main { controller.seekToPreviousMediaItem() }
                        await("Previous track failed") { controller.currentMediaItemIndex == 0 }

                        seekNearEnd(controller, 0, Player.REPEAT_MODE_ONE)
                        main { controller.play() }
                        await("Repeat one did not rewind") {
                            controller.isPlaying && controller.currentMediaItemIndex == 0 && controller.currentPosition < 800
                        }

                        seekNearEnd(controller, 1, Player.REPEAT_MODE_ALL)
                        main { controller.play() }
                        await("Repeat all did not wrap") {
                            controller.isPlaying && controller.currentMediaItemIndex == 0
                        }

                        main {
                            controller.pause()
                            controller.shuffleModeEnabled = true
                        }
                        await("Shuffle was not enabled") { controller.shuffleModeEnabled && !controller.playWhenReady }
                        assertEquals(true, runBlocking { app.playerStore.load().shuffle })

                        main { controller.shuffleModeEnabled = false }
                        await("Shuffle was not disabled") { !controller.shuffleModeEnabled }
                        seekNearEnd(controller, 1, Player.REPEAT_MODE_OFF)
                        main { controller.play() }
                        await("Queue did not stop at end") {
                            controller.playbackState == Player.STATE_ENDED && !controller.playWhenReady
                        }

                        main {
                            controller.seekTo(0, 0)
                            controller.play()
                        }
                        await("Local audio did not restart") { controller.isPlaying }
                        main { controller.dismissPlayback() }
                        await("Dismiss did not clear the current track and stop playback") {
                            controller.mediaItemCount == 0 && controller.currentMediaItem == null &&
                                !controller.playWhenReady && !controller.isPlaying
                        }
                        assertEquals(emptyList<Track>(), runBlocking { app.playerStore.load().queue })
                    } finally {
                        main {
                            controller.pause()
                            controller.stop()
                            if (previous.queue.isEmpty()) controller.clearMediaItems()
                            else controller.setMediaItems(previous.queue.map { it.mediaItem() },
                                previous.index, previous.positionMs)
                            controller.repeatMode = previous.repeat
                            controller.shuffleModeEnabled = previous.shuffle
                        }
                        await("Could not restore the prior queue") {
                            controller.mediaItemCount == previous.queue.size &&
                                (previous.queue.isEmpty() ||
                                    controller.currentMediaItem?.mediaId == previous.queue[previous.index].id)
                        }
                    }
                } finally {
                    main { MediaController.releaseFuture(future) }
                }
            }
        } finally {
            runBlocking { tracks.forEach { app.library.remove(it.id) } }
        }
    }

    private fun seekNearEnd(controller: MediaController, index: Int, repeat: Int) {
        main {
            controller.pause()
            controller.repeatMode = repeat
            controller.seekTo(index, 1_850)
        }
        await("Seek or repeat mode failed") {
            controller.currentMediaItemIndex == index && controller.currentPosition >= 1_800 &&
                controller.repeatMode == repeat && controller.playbackState == Player.STATE_READY &&
                !controller.playWhenReady
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (main(condition)) return
            Thread.sleep(50)
        }
        fail(message)
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    private fun wave(): ByteArray {
        val samples = 16_000
        val size = samples * 2
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + size); put("WAVEfmt ".toByteArray())
            putInt(16); putShort(1); putShort(1); putInt(8_000); putInt(16_000)
            putShort(2); putShort(16); put("data".toByteArray()); putInt(size)
        }.array()
    }
}
