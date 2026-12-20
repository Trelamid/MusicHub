package com.musichub.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musichub.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.core.SEARCH_PAGE_SIZES
import com.musichub.data.AppSettings
import com.musichub.data.AppTheme
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(settings: AppSettings, model: MusicViewModel, onLinkAccount: () -> Unit) {
    val context = LocalContext.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let(model::exportLogs)
    }
    val backup by model.backupProgress.collectAsStateWithLifecycle()
    val extendedLogs by model.extendedLogs.collectAsStateWithLifecycle()
    val exportLibrary = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(model::exportLibrary)
    }
    val importLibrary = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importLibrary)
    }
    var confirmClear by remember { mutableStateOf(false) }
    val requestPermission = rememberNotificationPermission()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        YouTubeAccountSettings(model.recommendations, onLinkAccount)
        SettingsGroup("Оформление") {
            AppTheme.entries.forEach { theme ->
                val label = when (theme) {
                    AppTheme.DARK -> "Тёмная"
                    AppTheme.LIGHT -> "Светлая"
                    AppTheme.SYSTEM -> "Как в системе"
                }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { model.setTheme(theme) }
                    .padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    RadioButton(selected = settings.theme == theme, onClick = null)
                }
            }
        }
        SettingsGroup("Поиск") {
            Text("Треков на странице", style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SEARCH_PAGE_SIZES.forEach { size ->
                    FilterChip(selected = settings.searchPageSize == size,
                        onClick = { if (settings.searchPageSize != size) model.setSearchPageSize(size) },
                        label = { Text(size.toString()) })
                }
            }
            Text("Следующие результаты загружаются при переходе на новую страницу.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup("Загрузки") {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Автосохранение треков", fontWeight = FontWeight.Medium)
                    Text("Сохранять каждый трек после начала воспроизведения. Расходует интернет-трафик и память.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.autoSave, onCheckedChange = {
                    if (it) requestPermission()
                    model.setAutoSave(it)
                })
            }
        }
        SettingsGroup("Открытие ссылок") {
            Text("Открывайте ссылки на отдельные видео YouTube и YouTube Music в MusicHub.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { openSupportedLinksSettings(context) }, modifier = Modifier.fillMaxWidth()) {
                Text("Открывать ссылки YouTube")
            }
            Text("В системных настройках включите открытие поддерживаемых ссылок и выберите домены YouTube. Если они заняты приложением YouTube или YouTube Music, сначала отключите открытие ссылок у этих приложений. Чтобы вернуть обычное поведение, снимите выбор доменов у MusicHub.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup("Резервная копия медиатеки") {
            Text("Сохраните ZIP-архив вне приложения, чтобы восстановить музыку после переустановки или перенести её на другой телефон.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            backup?.let { status ->
                Text((if (status.importing) "Импорт" else "Экспорт") + ": " + status.completed + " / " + status.total,
                    style = MaterialTheme.typography.bodySmall)
                if (status.total > 0) LinearProgressIndicator(
                    progress = { status.completed.toFloat() / status.total }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Button(onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                exportLibrary.launch("MusicHub-library-" + stamp + ".zip")
            }, enabled = backup == null, modifier = Modifier.fillMaxWidth()) { Text("Экспортировать медиатеку") }
            OutlinedButton(onClick = { importLibrary.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                enabled = backup == null, modifier = Modifier.fillMaxWidth()) { Text("Восстановить медиатеку") }
            Text("Восстановление добавляет отсутствующие треки. Существующие файлы не перезаписываются. Данные аккаунта и логи не входят в архив.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup("Диагностика") {
            Text("Без расширенных логов сохраняются только основные ошибки. При включении записывается подробная диагностика. Лимит журнала: 5 МБ в обычном режиме, 50 МБ в расширенном.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .toggleable(value = extendedLogs, role = Role.Checkbox, onValueChange = model::setExtendedLogs)
                .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Расширенные логи", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                Checkbox(checked = extendedLogs, onCheckedChange = null)
            }
            Button(onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                export.launch("MusicHub-" + stamp + ".txt")
            }, modifier = Modifier.fillMaxWidth()) {
                HubIcon(R.drawable.ic_download, null)
                Spacer(Modifier.width(8.dp))
                Text("Экспортировать логи")
            }
            OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                HubIcon(R.drawable.ic_delete, null)
                Spacer(Modifier.width(8.dp))
                Text("Очистить логи")
            }
        }
        SettingsGroup("Сеть и приватность") {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .toggleable(value = settings.disablePersonalizedRequests, role = Role.Switch,
                    onValueChange = model::setDisablePersonalizedRequests)
                .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Отключить персонализированные запросы", fontWeight = FontWeight.Medium)
                    Text("Для аудио использовать публичный NewPipe, даже если YouTube аккаунт подключён.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.disablePersonalizedRequests, onCheckedChange = null)
            }
        }
        SettingsGroup("Обновления") {
            UpdateSettings(model.updates)
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("Очистить логи?") },
        text = { Text("Все накопленные диагностические записи будут удалены.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; model.clearLogs() }) { Text("Очистить") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Отмена") } })
}

private fun openSupportedLinksSettings(context: Context) {
    val packageUri = Uri.fromParts("package", context.packageName, null)
    val actions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        listOf(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    else listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    for (action in actions) {
        try {
            context.startActivity(Intent(action, packageUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
    Toast.makeText(context, "Откройте настройки Android → Приложения → MusicHub → Открывать по умолчанию.",
        Toast.LENGTH_LONG).show()
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp))
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}
