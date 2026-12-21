package com.musichub.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import com.musichub.R
import com.musichub.core.Track
import com.musichub.core.formatBytes
import com.musichub.core.formatTime
import com.musichub.data.SavedTrack
import com.musichub.download.DownloadPhase
import com.musichub.download.DownloadReport
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
fun SavePanel(track: Track, saved: SavedTrack?, ready: Boolean, model: MusicViewModel) {
    val work by remember(track.id) { model.observeDownload(track.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val active = work.firstOrNull { !it.state.isFinished }
    val last = work.filter { it.state.isFinished }.maxByOrNull { it.outputData.getLong("finishedAt", 0) }
    val failed = saved == null && active == null && last?.state == WorkInfo.State.FAILED
    val report = when {
        active?.state == WorkInfo.State.RUNNING -> DownloadReport.from(active.progress)
        active != null -> DownloadReport()
        last != null -> DownloadReport.from(last.outputData)
        else -> DownloadReport()
    }
    var estimate by remember(track.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(track.id, saved == null, ready) {
        if (saved == null) estimate = model.estimatedBytes(track)
    }
    val requestPermission = rememberNotificationPermission()
    val save = { requestPermission(); model.save(track) }
    val completed = saved != null && active == null
    // A different track, saved copy, or active job starts with collapsed completed details.
    var expanded by remember(track.id, saved?.savedAt, active?.id) { mutableStateOf(false) }

    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            if (saved != null) {
                SavedHeader(saved.sizeBytes, completed, expanded, { expanded = !expanded }) {
                    model.remove(track.id)
                }
            } else if (active == null) {
                if (failed) Text(
                    when {
                        report.accessReason == "SESSION_EXPIRED" -> "Сессия YouTube истекла. Переподключите аккаунт."
                        report.accessReason == "RUNTIME_UNAVAILABLE" -> "Генератор токенов недоступен. Проверьте сборку и наличие JS-бандла."
                        report.accessReason == "GENERATION_FAILED" -> "Не удалось получить токен YouTube после повторной попытки."
                        report.accessReason == "TOKEN_REJECTED" -> "YouTube отклонил запрос с токеном."
                        report.accessReason == "BOT" -> "YouTube отклонил запрос после одной повторной попытки."
                        report.accessReason == "SABR_ACCESS_DENIED" -> "YouTube отклонил доставку SABR. Проверьте доступ в YouTube."
                        report.accessReason == "SABR_PROTOCOL" -> "Не удалось обработать поток SABR."
                        report.accessReason == "UNSUPPORTED_TRANSPORT" -> "Протокол доставки аудио пока не поддерживается."
                        report.accessReason == "NO_AUDIO_FORMAT" || report.accessReason == "NO_DIRECT_AUDIO" -> "YouTube не предоставил пригодный аудиоформат для этого видео."
                        report.accessReason == "NETWORK" -> "Не удалось получить аудио. Проверьте подключение."
                        report.accessReason == "OTHER" -> "YouTube отклонил запрос для этого трека."
                        report.accessReason.isNotEmpty() -> "YouTube не предоставил аудио" +
                            (report.accessStatus.takeUnless { it.isEmpty() || it == "UNKNOWN" || it == "OK" }?.let { " · " + it } ?: "")
                        report.httpStatus >= 400 -> "Не удалось сохранить трек · HTTP " + report.httpStatus
                        else -> "Не удалось сохранить трек"
                    },
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Button(onClick = save, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).heightIn(min = 48.dp)) {
                    HubIcon(R.drawable.ic_download, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (failed) "Повторить" else estimate?.let { "Сохранить · ~" + formatBytes(it) } ?: "Сохранить")
                }
            }
            AnimatedVisibility(
                visible = active != null || failed || (completed && expanded),
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut()
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (completed && report.phase != DownloadPhase.DONE) {
                        Text("Статистика загрузки недоступна", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else DownloadDetails(report, active != null, failed)
                }
            }
        }
    }
}

@Composable
private fun SavedHeader(bytes: Long, completed: Boolean, expanded: Boolean,
                        toggle: () -> Unit, remove: () -> Unit) {
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "downloadDetailsChevron")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
            .clickable(enabled = completed, onClickLabel = if (expanded) "Скрыть статистику" else "Показать статистику",
                onClick = toggle)
            .semantics { if (completed) stateDescription = if (expanded) "Раскрыто" else "Свёрнуто" }
            .heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HubIcon(R.drawable.ic_check, null, tint = MaterialTheme.colorScheme.primary)
            Text("Сохранено · " + formatBytes(bytes), Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge)
            if (completed) HubIcon(R.drawable.ic_chevron_down, null, Modifier.size(20.dp).rotate(rotation),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = remove, enabled = completed) {
            HubIcon(R.drawable.ic_delete, "Удалить трек")
        }
    }
}

@Composable
private fun DownloadDetails(report: DownloadReport, active: Boolean, failed: Boolean) {
    val currentTime by produceState(SystemClock.elapsedRealtime(), active, report.sampledAt) {
        value = SystemClock.elapsedRealtime()
        if (active && report.sampledAt > 0) while (isActive) {
            delay(1_000)
            value = SystemClock.elapsedRealtime()
        }
    }
    val extra = if (active && report.sampledAt > 0) (currentTime - report.sampledAt).coerceAtLeast(0) else 0
    val stalled = active && report.phase == DownloadPhase.TRANSFERRING &&
        (extra >= 3_000 || (report.speed == 0L && report.downloadMs >= 3_000 && report.bytes < report.total))
    val speed = if (stalled) 0 else report.speed
    val eta = if (stalled) -1 else report.etaMs
    val status = when (report.phase) {
        DownloadPhase.QUEUED -> "Ожидание сети или очереди"
        DownloadPhase.RESOLVING -> "Получение ссылки"
        DownloadPhase.CONNECTING -> "Подключение к серверу"
        DownloadPhase.TRANSFERRING -> if (stalled) "Ожидание данных" else "Загрузка аудио"
        DownloadPhase.SAVING -> "Запись на устройство"
        DownloadPhase.ARTWORK -> "Сохранение обложки"
        DownloadPhase.DONE -> "Загрузка завершена"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(if (failed) "Этап: " + status else status, style = MaterialTheme.typography.labelLarge)
        if (active && report.percent >= 0 && report.phase >= DownloadPhase.TRANSFERRING) {
            Text(report.percent.toString() + "%", style = MaterialTheme.typography.labelLarge)
        }
    }
    if (active) {
        if (report.percent >= 0 && report.phase >= DownloadPhase.TRANSFERRING)
            LinearProgressIndicator(progress = { report.percent / 100f }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
    if (report.phase != DownloadPhase.QUEUED) {
        Text(formatBytes(report.bytes) + " / " + if (report.total > 0) formatBytes(report.total) else "—",
            style = MaterialTheme.typography.bodyMedium)
        if (report.strategy.isNotEmpty()) {
            MetricRow("Режим", when (report.strategy) {
                "range" -> "Блоки · " + report.streams + " пот."
                "sabr" -> "SABR · сегменты"
                else -> "Один поток"
            })
            MetricRow("Из кэша / ранее скачано", formatBytes(report.reusedBytes))
            MetricRow("Передано по сети", formatBytes(report.networkBytes))
        }
        MetricRow(if (report.phase == DownloadPhase.DONE) "Средняя скорость сети" else "Скорость сети",
            String.format(Locale.forLanguageTag("ru-RU"), "%.2f МБ/с", speed / (1024.0 * 1024.0)))
        if (active && report.phase == DownloadPhase.TRANSFERRING)
            MetricRow("Осталось", if (eta >= 0) formatTime(eta) else "—")
        MetricRow("Получение ссылки", seconds(report.resolveMs + if (report.phase == DownloadPhase.RESOLVING) extra else 0))
        MetricRow("Подключение", seconds(report.connectMs + if (report.phase == DownloadPhase.CONNECTING) extra else 0))
        MetricRow("Скачивание", seconds(report.downloadMs + if (report.phase == DownloadPhase.TRANSFERRING) extra else 0))
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text(value, style = MaterialTheme.typography.labelMedium)
    }
}

private fun seconds(ms: Long): String = String.format(Locale.forLanguageTag("ru-RU"), "%.1f с", ms / 1_000.0)
