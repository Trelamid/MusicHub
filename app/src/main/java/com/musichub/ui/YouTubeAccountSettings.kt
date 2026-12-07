package com.musichub.ui

import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.core.HomeFailure
import com.musichub.recommendations.HomeRecommendationsController

/** Register at the root screen, not inside Settings, so navigation cannot lose a result. */
@Composable
internal fun rememberYouTubeAccountLink(controller: HomeRecommendationsController): () -> Unit {
    val accountPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            controller.accountPicked(data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME),
                data?.getStringExtra(AccountManager.KEY_ACCOUNT_TYPE))
        } else controller.accountPicked(null, null)
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        controller.consentFinished(result.data.takeIf { result.resultCode == Activity.RESULT_OK })
    }
    val pending by controller.resolution.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val resolution = controller.takeResolution() ?: return@LaunchedEffect
        try {
            consent.launch(IntentSenderRequest.Builder(resolution.intentSender).build())
        } catch (_: Exception) {
            controller.consentFinished(null)
        }
    }
    return {
        if (controller.beginLink()) {
            try {
                accountPicker.launch(AccountManager.newChooseAccountIntent(null, null,
                    arrayOf("com.google"), null, null, null, null))
            } catch (_: Exception) { controller.pickerFailed() }
        }
    }
}

@Composable
internal fun YouTubeAccountSettings(controller: HomeRecommendationsController, onLink: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    Text(if (state.linked) "Аккаунт YouTube привязан" else "Аккаунт не привязан",
        style = MaterialTheme.typography.titleSmall)
    Text("Подключите Google-аккаунт через системное окно. MusicHub показывает понравившиеся публичные видео YouTube при пустом поиске. Персональная главная лента недоступна через официальный API.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val failure = state.accountFailure ?: state.failure
    if (failure != null) Text(homeFailureMessage(failure), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
    state.accountNotice?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall) }
    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (!state.linked || failure != null) Button(onClick = onLink, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (state.linked) "Переподключить аккаунт" else "Привязать аккаунт Google")
    }
    if (state.linked) OutlinedButton(onClick = controller::unlink, enabled = !state.busy,
        modifier = Modifier.fillMaxWidth()) { Text("Отвязать аккаунт") }
}

internal fun homeFailureMessage(failure: HomeFailure): String = when (failure) {
    HomeFailure.INVALID_SESSION, HomeFailure.SESSION_REJECTED ->
        "Google не предоставил доступ. Проверьте подключение аккаунта, Google Play Services и настройку OAuth."
    HomeFailure.UNSUPPORTED -> "YouTube не предоставил поддерживаемый список видео."
    HomeFailure.NETWORK -> "Не удалось получить видео YouTube. Проверьте соединение."
    HomeFailure.STORAGE -> "Не удалось сохранить данные привязки."
}
