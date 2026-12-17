package com.musichub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.musichub.R
import com.musichub.core.Track
import com.musichub.core.formatTime
import com.musichub.core.revealBufferingIndicator
import com.musichub.core.shouldIndicateBuffering
import com.musichub.data.SavedTrack

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiniPlayer(state: PlaybackUi, saved: Boolean, animatePlayback: Boolean,
               open: () -> Unit, toggle: () -> Unit, next: () -> Unit, dismiss: () -> Unit) {
    val track = state.track ?: return
    key(track.id) {
        val dismissState = rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.35f })
        SwipeToDismissBox(state = dismissState, backgroundContent = {},
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            enableDismissFromStartToEnd = true, enableDismissFromEndToStart = true,
            onDismiss = { dismiss() }) {
            MiniPlayerContent(state, track, saved, animatePlayback, open, toggle, next)
        }
    }
}

@Composable
private fun MiniPlayerContent(state: PlaybackUi, track: Track, saved: Boolean,
                              animatePlayback: Boolean, open: () -> Unit, toggle: () -> Unit, next: () -> Unit) {
    Surface(onClick = open, modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Artwork(track, saved, Modifier.size(44.dp), corner = 10.dp, large = false)
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(if (state.error) "Ошибка воспроизведения" else track.channel,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                    color = if (state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PlaybackIndicator(animatePlayback, Modifier.size(24.dp, 18.dp))
            IconButton(onClick = toggle) {
                HubIcon(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
                    if (state.playing) "Пауза" else "Воспроизвести")
            }
            IconButton(onClick = next, enabled = state.next) { HubIcon(R.drawable.ic_next, "Следующий трек") }
        }
    }
}

@Composable
fun PlayerScreen(state: PlaybackUi, controller: MediaController?, saved: Map<String, SavedTrack>,
                 model: MusicViewModel, libraryLoaded: Boolean) {
    val track = state.track
    if (track == null || controller == null) {
        EmptyState("Выберите трек", "Найдите музыку или откройте медиатеку.", R.drawable.ic_wave)
        return
    }
    val savedTrack = saved[track.id]
    var shareOpen by remember(track.id) { mutableStateOf(false) }
    if (shareOpen) ShareTrackSheet(track, savedTrack != null) { shareOpen = false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Artwork(track, savedTrack != null, Modifier.fillMaxWidth().aspectRatio(4f / 3f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(track.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(track.channel, style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { shareOpen = true }) { HubIcon(R.drawable.ic_share, "Поделиться треком") }
            }
            SeekControls(state, controller)
            PlaybackControls(state, controller)
            if (libraryLoaded && shouldIndicateBuffering(savedTrack != null, state.buffering, state.error)) {
                BufferingIndicator(track.id)
            }
            if (state.error) Text("Не удалось воспроизвести трек. Нажмите воспроизведение для повтора.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            key(track.id) {
                SavePanel(track, savedTrack, !state.buffering && state.playing, model)
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun BufferingIndicator(trackId: String) {
    var visible by remember(trackId) { mutableStateOf(false) }
    LaunchedEffect(trackId) {
        revealBufferingIndicator { visible = true }
    }
    if (visible) LinearProgressIndicator(Modifier.fillMaxWidth())
}

@Composable
private fun SeekControls(state: PlaybackUi, controller: MediaController) {
    var dragging by remember(state.track?.id) { mutableStateOf<Float?>(null) }
    val fraction = dragging ?: if (state.duration > 0) state.position.toFloat() / state.duration else 0f
    Column {
        Slider(value = fraction.coerceIn(0f, 1f), enabled = state.duration > 0,
            onValueChange = { dragging = it }, onValueChangeFinished = {
                dragging?.let { controller.seekTo((it * state.duration).toLong()) }
                dragging = null
            })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val position = dragging?.let { (it * state.duration).toLong() } ?: state.position
            Text(formatTime(position), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
            Text(formatTime(state.duration), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun PlaybackControls(state: PlaybackUi, controller: MediaController) {
    val scheme = MaterialTheme.colorScheme
    val repeatLabel = when (state.repeat) {
        Player.REPEAT_MODE_ONE -> "Повтор одного"
        Player.REPEAT_MODE_ALL -> "Повтор всех"
        else -> "Повтор выключен"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { controller.shuffleModeEnabled = !state.shuffle }) {
            HubIcon(R.drawable.ic_shuffle, if (state.shuffle) "Перемешивание включено" else "Перемешивание выключено",
                tint = if (state.shuffle) scheme.primary else scheme.onSurfaceVariant)
        }
        IconButton(onClick = { controller.seekToPreviousMediaItem() }, enabled = state.previous) {
            HubIcon(R.drawable.ic_previous, "Предыдущий трек", Modifier.size(30.dp))
        }
        FilledIconButton(onClick = controller::togglePlayback, modifier = Modifier.size(72.dp)) {
            HubIcon(if (state.playing) R.drawable.ic_pause else R.drawable.ic_play,
                if (state.playing) "Пауза" else "Воспроизвести", Modifier.size(34.dp))
        }
        IconButton(onClick = { controller.seekToNextMediaItem() }, enabled = state.next) {
            HubIcon(R.drawable.ic_next, "Следующий трек", Modifier.size(30.dp))
        }
        IconButton(onClick = { controller.repeatMode = (state.repeat + 1) % 3 }) {
            HubIcon(if (state.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat,
                repeatLabel, tint = if (state.repeat != Player.REPEAT_MODE_OFF) scheme.primary else scheme.onSurfaceVariant)
        }
    }
}
