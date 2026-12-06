package com.musichub.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.musichub.R
import com.musichub.core.Track
import com.musichub.core.formatBytes
import com.musichub.musicHub
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun HubIcon(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier,
            tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), description, modifier, tint)
}

/** Formats a byte count with the current locale and localized unit labels. */
@Composable
fun localizedBytes(bytes: Long, total: Boolean = false): String =
    formatBytes(bytes, total, LocalConfiguration.current.locales[0],
        stringResource(R.string.unit_megabytes), stringResource(R.string.unit_gigabytes))

@Composable
fun Artwork(track: Track, saved: Boolean, modifier: Modifier = Modifier,
            corner: androidx.compose.ui.unit.Dp = 22.dp, large: Boolean = true) {
    val store = LocalContext.current.musicHub.artwork
    val bitmap by key(track.id, saved, large) {
        produceState<Bitmap?>(null) {
            value = store.load(track.id, targetPx = if (large) 768 else 192, persist = saved)
        }
    }
    val scheme = MaterialTheme.colorScheme
    val image = bitmap
    Box(modifier.clip(RoundedCornerShape(corner)).background(
        Brush.linearGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerHigh))),
        contentAlignment = Alignment.Center) {
        if (image != null) Image(image.asImageBitmap(), if (large) stringResource(R.string.artwork_description) else null, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop)
        else HubIcon(R.drawable.ic_wave, null, Modifier.size(if (large) 64.dp else 24.dp),
            tint = scheme.onPrimaryContainer)
    }
}

/** Decorative indicator; it never reads or processes audio samples. */
@Composable
fun PlaybackIndicator(running: Boolean, modifier: Modifier = Modifier.size(24.dp, 18.dp)) {
    val phase = if (running) {
        val transition = rememberInfiniteTransition(label = "playback")
        transition.animateFloat(0f, 1f,
            animationSpec = infiniteRepeatable(tween(1_200, easing = LinearEasing)), label = "bars")
    } else null
    val color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val description = stringResource(if (running) R.string.playback_indicator_playing else R.string.playback_indicator_current)
    Canvas(modifier.semantics {
        contentDescription = description
    }) {
        val gap = size.width / 13f
        val width = (size.width - 4 * gap) / 5
        val time = phase?.value
        for (index in 0 until 5) {
            val level = if (time == null) 0.3f + 0.25f * (2 - kotlin.math.abs(2 - index))
            else (0.24 + 0.76 * (0.5 + 0.5 * sin(2 * PI * (time * (1 + index % 2) + index * 0.19)))).toFloat()
            val height = size.height * level
            drawRoundRect(color, Offset(index * (width + gap), (size.height - height) / 2),
                Size(width, height), CornerRadius(width / 2, width / 2))
        }
    }
}

@Composable
fun EmptyState(title: String, description: String, @DrawableRes icon: Int,
               retry: (() -> Unit)? = null) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                    HubIcon(icon, null, Modifier.size(36.dp), MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            retry?.let { OutlinedButton(onClick = it) { Text(stringResource(R.string.common_retry)) } }
        }
    }
}

@Composable
fun rememberNotificationPermission(): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
