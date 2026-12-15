package com.musichub.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.R
import com.musichub.core.HomeFailure
import com.musichub.recommendations.HomeRecommendationsController

/** The document picker is registered at the root, so it survives navigation. */
@Composable
internal fun rememberYouTubeAccountLink(controller: HomeRecommendationsController): () -> Unit {
    var confirmImport by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(controller::importSession)
    }
    if (confirmImport) AlertDialog(
        onDismissRequest = { confirmImport = false },
        title = { Text("Подключить рекомендации YouTube") },
        text = { Text("Выберите локальный текстовый файл с Cookie-заголовком собственной сессии www.youtube.com. " +
            "Это конфиденциальные данные доступа. MusicHub хранит их зашифрованными на устройстве и использует только для чтения главной ленты YouTube. " +
            "Не передавайте файл разработчику или другим людям. Прежний Google OAuth не предоставляет доступ к этой ленте. " +
            "Отвязка удаляет локальную копию сессии, но не завершает вход в браузере.") },
        confirmButton = { TextButton(onClick = {
            confirmImport = false
            picker.launch(arrayOf("text/plain", "application/octet-stream"))
        }) { Text("Выбрать файл") } },
        dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Отмена") } })
    return { confirmImport = true }
}

@Composable
internal fun YouTubeAccountSettings(controller: HomeRecommendationsController, onLink: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val failure = state.accountFailure ?: state.failure
    if (!state.linked) {
        Button(onClick = onLink, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else HubIcon(R.drawable.ic_link, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Подключить YouTube")
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HubIcon(R.drawable.ic_check, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Сессия YouTube подключена", style = MaterialTheme.typography.titleSmall)
                Text("Оригинальные рекомендации YouTube", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else IconButton(onClick = onLink) {
                HubIcon(R.drawable.ic_link, "Заменить сессию")
            }
            IconButton(onClick = controller::unlink, enabled = !state.busy) {
                HubIcon(R.drawable.ic_close, "Отвязать аккаунт")
            }
        }
    }
    if (failure != null) Text(homeFailureMessage(failure), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    state.accountNotice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall) }
}

internal fun homeFailureMessage(failure: HomeFailure): String = when (failure) {
    HomeFailure.INVALID_SESSION -> "Файл не содержит поддерживаемую сессию YouTube."
    HomeFailure.SESSION_REJECTED -> "YouTube не подтвердил вход. Подключите действующую сессию заново."
    HomeFailure.UNSUPPORTED -> "YouTube не предоставил поддерживаемую ленту рекомендаций."
    HomeFailure.NETWORK -> "Не удалось получить рекомендации YouTube. Проверьте соединение."
    HomeFailure.STORAGE -> "Не удалось прочитать или сохранить данные сессии."
}
