package com.musichub.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.musichub.R
import com.musichub.data.AppSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private enum class Tab(@param:StringRes val title: Int, @param:StringRes val heading: Int, val icon: Int) {
    SEARCH(R.string.tab_search, R.string.app_name, R.drawable.ic_search),
    PLAYER(R.string.tab_player, R.string.heading_player, R.drawable.ic_wave),
    SAVED(R.string.tab_saved, R.string.heading_saved, R.drawable.ic_download)
}

@Composable
fun MusicHubScreen(controller: MediaController?, connectionFailed: Boolean, model: MusicViewModel) {
    val savedRows by model.saved.collectAsStateWithLifecycle(initialValue = null)
    val saved = savedRows.orEmpty()
    val search by model.search.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val message by model.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(Tab.SEARCH) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var playback by remember(controller) { mutableStateOf(PlaybackUi()) }
    val savedById = remember(saved) { saved.associateBy { it.id } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    val animatePlayback = playback.audible && lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    BackHandler(enabled = settingsOpen) { settingsOpen = false }
    LaunchedEffect(controller, lifecycleOwner) {
        if (controller == null) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playback = controller.snapshot()
                }
            }
            controller.addListener(listener)
            try {
                playback = controller.snapshot()
                while (isActive) {
                    if (controller.isPlaying) playback = controller.snapshot()
                    delay(250)
                }
            } finally {
                controller.removeListener(listener)
            }
        }
    }
    val messageText = message?.let { stringResource(it) }
    LaunchedEffect(message) {
        messageText?.let {
            snackbar.showSnackbar(it)
            model.clearMessage()
        }
    }

    HubTheme(settings.theme) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                HubHeader(stringResource(if (settingsOpen) R.string.settings_title else tab.heading), settingsOpen) {
                    settingsOpen = !settingsOpen
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!settingsOpen) Column {
                    val current = playback.track
                    if (tab != Tab.PLAYER && current != null && controller != null) {
                        MiniPlayer(playback, current.id in savedById, animatePlayback, { tab = Tab.PLAYER },
                            controller::togglePlayback) { controller.seekToNextMediaItem() }
                    }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                        Tab.entries.forEach { entry ->
                            NavigationBarItem(selected = tab == entry, onClick = { tab = entry },
                                icon = { HubIcon(entry.icon, null) }, label = { Text(stringResource(entry.title)) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (connectionFailed) Text(stringResource(R.string.player_connection_error), Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error)
                if (settingsOpen) SettingsScreen(settings, model)
                else when (tab) {
                    Tab.SEARCH -> SearchScreen(query, { query = it }, { model.search(query, settings.searchPageSize) },
                        { model.retrySearch(query, settings.searchPageSize) },
                        search, savedById, playback.track?.id, animatePlayback, controller != null,
                        settings.searchSort, model::setSearchSort, model::changePage) { queue, index ->
                        controller?.playQueue(queue, index)
                    }
                    Tab.PLAYER -> PlayerScreen(playback, controller, savedById, model,
                        libraryLoaded = savedRows != null)
                    Tab.SAVED -> SavedScreen(saved, playback.track?.id, animatePlayback, controller != null,
                        settings.librarySort, model::setLibrarySort) { queue, index ->
                        controller?.playQueue(queue, index)
                    }
                }
            }
        }
    }
}

@Composable
private fun HubHeader(title: String, settings: Boolean, action: () -> Unit) {
    Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (settings) IconButton(onClick = action) { HubIcon(R.drawable.ic_back, stringResource(R.string.action_back)) }
            Text(title, Modifier.weight(1f).padding(start = if (settings) 4.dp else 8.dp),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (!settings) IconButton(onClick = action) { HubIcon(R.drawable.ic_settings, stringResource(R.string.settings_title)) }
        }
    }
}
