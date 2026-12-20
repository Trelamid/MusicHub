package com.musichub.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.musichub.R
import com.musichub.core.HomeFailure
import com.musichub.recommendations.HomeRecommendationsController

@Composable
internal fun rememberYouTubeAccountLink(controller: HomeRecommendationsController): () -> Unit {
    var showLogin by remember { mutableStateOf(false) }
    if (showLogin) YouTubeLoginDialog(controller, onDismiss = { showLogin = false })
    return { showLogin = true }
}

@Composable
internal fun YouTubeAccountSettings(controller: HomeRecommendationsController, onLink: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val failure = state.accountFailure ?: state.failure
    LaunchedEffect(controller, state.linked, state.busy) {
        if (state.linked && !state.busy) controller.refreshProfile()
    }
    if (!state.linked) {
        Button(onClick = onLink, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else HubIcon(R.drawable.ic_link, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Подключить рекомендации YouTube")
        }
    } else {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HubIcon(R.drawable.ic_check, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text("Рекомендации YouTube", style = MaterialTheme.typography.titleSmall)
                        Text("Подключены", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                    if (state.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = onLink) {
                        HubIcon(R.drawable.ic_link, "Подключить заново")
                    }
                    IconButton(onClick = controller::unlink, enabled = !state.busy) {
                        HubIcon(R.drawable.ic_close, "Отключить рекомендации")
                    }
                }
                val profile = state.profile
                val nickname = listOfNotNull(profile?.name, profile?.handle).distinct().joinToString(" · ")
                Column(Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (nickname.isNotBlank()) Text(nickname, style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (profile?.email != null) Text(profile.email, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    else Text(if (state.profileLoading) "Загрузка аккаунта…" else "Email недоступен",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (failure != null) Text(homeFailureMessage(failure), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
}

internal fun homeFailureMessage(failure: HomeFailure): String = when (failure) {
    HomeFailure.INVALID_SESSION -> "Войдите в YouTube."
    HomeFailure.SESSION_REJECTED -> "Сессия YouTube истекла или отклонена. Подключите аккаунт заново."
    HomeFailure.UNSUPPORTED -> "Рекомендации YouTube недоступны."
    HomeFailure.NETWORK -> "Проверьте соединение."
    HomeFailure.STORAGE -> "Не удалось сохранить данные входа."
}
