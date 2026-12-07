package com.musichub.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.core.HomeFailure
import com.musichub.recommendations.HomeRecommendationsController

@Composable
internal fun YouTubeAccountSettings(controller: HomeRecommendationsController) {
    val state by controller.state.collectAsStateWithLifecycle()
    var confirmImport by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(controller::importSession)
    }
    Text(if (state.linked) "Сессия YouTube сохранена" else "Аккаунт не привязан",
        style = MaterialTheme.typography.titleSmall)
    Text("Персональные рекомендации обычного YouTube при пустом поиске. Функция экспериментальная.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val failure = state.accountFailure ?: state.failure
    if (failure != null) Text(homeFailureMessage(failure), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Button(onClick = { confirmImport = true }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (state.linked) "Заменить сессию" else "Привязать аккаунт")
    }
    if (state.linked) OutlinedButton(onClick = controller::unlink, enabled = !state.busy,
        modifier = Modifier.fillMaxWidth()) { Text("Отвязать аккаунт") }
    if (confirmImport) AlertDialog(onDismissRequest = { confirmImport = false },
        title = { Text("Импорт сессии YouTube") },
        text = { Text("Выберите локальный текстовый файл с Cookie-заголовком собственной сессии www.youtube.com. " +
            "Это конфиденциальные данные доступа: не отправляйте их другим людям. MusicHub не запрашивает пароль, " +
            "хранит сессию зашифрованной и передаёт её только www.youtube.com для получения рекомендаций. " +
            "Отвязка удаляет локальную копию, но не завершает сессию в браузере. Обычный вход Google здесь недоступен.") },
        confirmButton = { TextButton(onClick = {
            confirmImport = false
            picker.launch(arrayOf("text/plain", "application/octet-stream"))
        }) { Text("Выбрать файл") } },
        dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Отмена") } })
}

internal fun homeFailureMessage(failure: HomeFailure): String = when (failure) {
    HomeFailure.INVALID_SESSION -> "Неверный формат файла сессии YouTube."
    HomeFailure.SESSION_REJECTED -> "YouTube не подтвердил сессию. Проверьте её или привяжите аккаунт заново."
    HomeFailure.UNSUPPORTED -> "YouTube не предоставил поддерживаемую ленту рекомендаций."
    HomeFailure.NETWORK -> "Не удалось загрузить рекомендации. Проверьте соединение."
    HomeFailure.STORAGE -> "Не удалось прочитать или сохранить данные аккаунта."
}
