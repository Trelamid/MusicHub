package com.musichub.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musichub.R
import com.musichub.core.SEARCH_PAGE_SIZES
import com.musichub.data.AppSettings
import com.musichub.data.AppTheme
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(settings: AppSettings, model: MusicViewModel) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        uri?.let(model::exportLogs)
    }
    var confirmClear by remember { mutableStateOf(false) }
    val requestPermission = rememberNotificationPermission()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SettingsGroup(stringResource(R.string.settings_appearance)) {
            AppTheme.entries.forEach { theme ->
                val label = stringResource(when (theme) {
                    AppTheme.DARK -> R.string.theme_dark
                    AppTheme.LIGHT -> R.string.theme_light
                    AppTheme.SYSTEM -> R.string.theme_system
                })
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { model.setTheme(theme) }
                    .padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    RadioButton(selected = settings.theme == theme, onClick = null)
                }
            }
        }
        SettingsGroup(stringResource(R.string.settings_search)) {
            Text(stringResource(R.string.settings_page_size), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SEARCH_PAGE_SIZES.forEach { size ->
                    FilterChip(selected = settings.searchPageSize == size,
                        onClick = { if (settings.searchPageSize != size) model.setSearchPageSize(size) },
                        label = { Text(size.toString()) })
                }
            }
            Text(stringResource(R.string.settings_page_size_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup(stringResource(R.string.settings_downloads)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.settings_autosave_title), fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.settings_autosave_body),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.autoSave, onCheckedChange = {
                    if (it) requestPermission()
                    model.setAutoSave(it)
                })
            }
        }
        SettingsGroup(stringResource(R.string.settings_diagnostics)) {
            Text(stringResource(R.string.settings_logs_body),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Button(onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                export.launch("MusicHub-" + stamp + ".txt")
            }, modifier = Modifier.fillMaxWidth()) {
                HubIcon(R.drawable.ic_download, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_logs_export))
            }
            OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                HubIcon(R.drawable.ic_delete, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_logs_clear))
            }
        }
    }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text(stringResource(R.string.settings_logs_clear_title)) },
        text = { Text(stringResource(R.string.settings_logs_clear_body)) },
        confirmButton = { TextButton(onClick = { confirmClear = false; model.clearLogs() }) { Text(stringResource(R.string.settings_logs_clear_confirm)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.common_cancel)) } })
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
