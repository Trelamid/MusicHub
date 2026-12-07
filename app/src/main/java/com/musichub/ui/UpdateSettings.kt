package com.musichub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.BuildConfig
import com.musichub.R
import com.musichub.core.formatBytes
import com.musichub.update.UpdateController
import com.musichub.update.UpdateStage

private fun updateSize(bytes: Long): String = if (bytes < 1024 * 1024) {
    ((bytes + 1023) / 1024).toString() + " КБ"
} else formatBytes(bytes)

@Composable
internal fun UpdateSettings(controller: UpdateController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val release = state.release
    val patch = state.patch
    var showNotes by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HubIcon(if (release == null) R.drawable.ic_check else R.drawable.ic_download, null, Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (release != null) "Доступна версия " + release.version
                else if (state.stage == UpdateStage.CHECKING) "Проверяем обновления…"
                else if (state.checked && !state.failed) "Установлена актуальная версия"
                else "Обновления MusicHub", style = MaterialTheme.typography.titleSmall)
            Text("Установлена " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (release != null) {
        if (patch != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Полный APK", style = MaterialTheme.typography.labelSmall)
                    Text(updateSize(release.apk.size), style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text("Патч", style = MaterialTheme.typography.labelSmall)
                    Text(updateSize(patch.asset.size), color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.titleMedium)
                }
                Column(Modifier.weight(1f)) {
                    Text("Экономия", style = MaterialTheme.typography.labelSmall)
                    Text(((release.apk.size - patch.asset.size) * 100 / release.apk.size).toString() + "%",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                }
            }
        } else Text("Полный APK · " + updateSize(release.apk.size), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (state.stage) {
            UpdateStage.IDLE -> {
                Button(onClick = { controller.download() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Обновить · " + updateSize(patch?.asset?.size ?: release.apk.size))
                }
                if (patch != null) TextButton(onClick = { controller.download(full = true) },
                    modifier = Modifier.fillMaxWidth()) { Text("Скачать полный APK") }
            }
            UpdateStage.DOWNLOADING -> {
                val progress = if (state.total > 0) (state.received.toFloat() / state.total).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text(updateSize(state.received) + " / " + updateSize(state.total) + " · " +
                    (progress * 100).toInt() + "%", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = controller::cancelDownload, modifier = Modifier.fillMaxWidth()) { Text("Отмена") }
            }
            UpdateStage.APPLYING -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Восстанавливаем и проверяем APK…", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = controller::cancelDownload) { Text("Отмена") }
            }
            UpdateStage.READY -> {
                Text("APK проверен и готов к установке.", color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall)
                Button(onClick = { controller.install(context) }, modifier = Modifier.fillMaxWidth()) { Text("Установить") }
            }
            UpdateStage.INSTALLING -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Ожидаем завершения установки Android…", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = controller::cancelInstall) { Text("Отменить установку") }
            }
            UpdateStage.CONFIRMATION -> {
                Button(onClick = { controller.confirm(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Подтвердить установку")
                }
                TextButton(onClick = controller::cancelInstall) { Text("Отмена") }
            }
            UpdateStage.CHECKING -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (release.notes.isNotBlank()) TextButton(onClick = { showNotes = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Список изменений")
        }
    } else when (state.stage) {
        UpdateStage.CHECKING, UpdateStage.INSTALLING -> LinearProgressIndicator(Modifier.fillMaxWidth())
        UpdateStage.CONFIRMATION -> {
            Button(onClick = { controller.confirm(context) }, modifier = Modifier.fillMaxWidth()) { Text("Подтвердить установку") }
            TextButton(onClick = controller::cancelInstall) { Text("Отмена") }
        }
        else -> Unit
    }
    state.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall,
        color = if (state.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
    if (state.stage == UpdateStage.IDLE) OutlinedButton(onClick = { controller.check(force = true) },
        modifier = Modifier.fillMaxWidth()) { Text("Проверить обновления") }
    if (showNotes && release != null) AlertDialog(onDismissRequest = { showNotes = false },
        title = { Text("MusicHub " + release.version) },
        text = { Box(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            Text(release.notes, style = MaterialTheme.typography.bodyMedium)
        } },
        confirmButton = { TextButton(onClick = { showNotes = false }) { Text("Закрыть") } })
}
