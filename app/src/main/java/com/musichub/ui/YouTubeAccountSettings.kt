package com.musichub.ui

import android.accounts.AccountManager
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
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
        controller.consentFinished(result.data, result.resultCode)
    }
    val pending by controller.resolution.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        val resolution = controller.takeResolution() ?: return@LaunchedEffect
        try {
            consent.launch(IntentSenderRequest.Builder(resolution.intentSender).build())
        } catch (error: Exception) {
            controller.consentLaunchFailed(error)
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
    val failure = state.accountFailure ?: state.failure
    if (!state.linked) {
        Button(onClick = onLink, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else HubIcon(R.drawable.ic_link, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Привязать аккаунт")
        }
    } else {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HubIcon(R.drawable.ic_check, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Аккаунт привязан", style = MaterialTheme.typography.titleSmall)
                state.accountEmail?.let { email ->
                    Text(email, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else if (failure != null) IconButton(onClick = onLink) {
                HubIcon(R.drawable.ic_link, "Переподключить аккаунт")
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
    HomeFailure.INVALID_SESSION, HomeFailure.SESSION_REJECTED ->
        "Google не предоставил доступ. Проверьте подключение аккаунта, Google Play Services и настройку OAuth."
    HomeFailure.UNSUPPORTED -> "YouTube не предоставил поддерживаемый список видео."
    HomeFailure.NETWORK -> "Не удалось получить видео YouTube. Проверьте соединение."
    HomeFailure.STORAGE -> "Не удалось сохранить данные привязки."
}
