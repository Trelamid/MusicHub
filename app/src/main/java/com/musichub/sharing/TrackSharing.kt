package com.musichub.sharing

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.musichub.BuildConfig
import com.musichub.core.Track
import com.musichub.core.TrackLinks

internal object TrackSharing {
    val host: String get() = BuildConfig.MUSICHUB_LINK_HOST

    fun link(track: Track): String = TrackLinks.share(track.id, host)

    fun receive(intent: Intent): String? = try {
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let { TrackLinks.fromUri(it, host) }
            Intent.ACTION_SEND -> if (intent.type == "text/plain")
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { TrackLinks.fromText(it, host) }
            else null
            else -> null
        }
    } catch (_: RuntimeException) { null }

    fun copy(context: Context, track: Track) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("MusicHub", link(track)))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Ссылка скопирована", Toast.LENGTH_SHORT).show()
    }

    fun send(context: Context, track: Track, packages: List<String> = emptyList()) {
        val link = link(track)
        val text = buildString {
            append(link).append('\n').append(track.title.take(240))
            if (track.channel.isNotBlank()) append(" — ").append(track.channel.take(160))
            // When HTTPS App Links are explicitly disabled, include a clickable public fallback.
            if (host.isEmpty()) append('\n').append(TrackLinks.youtube(track.id))
        }
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        for (target in packages) {
            try {
                context.startActivity(Intent(intent).setPackage(target))
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        try {
            context.startActivity(Intent.createChooser(intent, "Поделиться треком"))
        } catch (_: ActivityNotFoundException) {
            copy(context, track)
        } catch (_: SecurityException) {
            copy(context, track)
        }
    }
}
