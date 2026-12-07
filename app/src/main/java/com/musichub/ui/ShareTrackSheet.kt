package com.musichub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musichub.R
import com.musichub.core.Track
import com.musichub.sharing.TrackSharing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareTrackSheet(track: Track, saved: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Поделиться треком", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Artwork(track, saved, Modifier.size(52.dp), corner = 12.dp, large = false)
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(track.channel, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(TrackSharing.link(track), Modifier.fillMaxWidth().padding(12.dp),
                    style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ShareTarget("Telegram", R.drawable.ic_telegram, Color(0xFF229ED9), Color.White, Modifier.weight(1f)) {
                    onDismiss(); TrackSharing.send(context, track, listOf("org.telegram.messenger", "org.thunderdog.challegram"))
                }
                ShareTarget("WhatsApp", R.drawable.ic_whatsapp, Color(0xFF128C7E), Color.White, Modifier.weight(1f)) {
                    onDismiss(); TrackSharing.send(context, track, listOf("com.whatsapp", "com.whatsapp.w4b"))
                }
                ShareTarget("Ссылка", R.drawable.ic_link, MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer, Modifier.weight(1f)) {
                    TrackSharing.copy(context, track); onDismiss()
                }
                ShareTarget("Ещё", R.drawable.ic_share, MaterialTheme.colorScheme.surfaceContainerHighest,
                    MaterialTheme.colorScheme.onSurface, Modifier.weight(1f)) {
                    onDismiss(); TrackSharing.send(context, track)
                }
            }
            if (TrackSharing.host.isEmpty()) Text(
                "В этой сборке ссылка MusicHub открывается не во всех мессенджерах. При отправке добавляется ссылка YouTube; её можно передать в MusicHub через меню «Поделиться».",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ShareTarget(label: String, icon: Int, background: Color, foreground: Color,
                        modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(shape = CircleShape, color = background) {
            Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
                HubIcon(icon, null, Modifier.size(26.dp), tint = foreground)
            }
        }
        Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
