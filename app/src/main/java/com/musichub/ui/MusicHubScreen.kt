package com.musichub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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

private enum class Tab(val title: String, val heading: String, val icon: Int) {
    SEARCH("Поиск", "MusicHub", R.drawable.ic_search),
    PLAYER("Плеер", "Сейчас играет", R.drawable.ic_wave),
    SAVED("Сохранённые", "Медиатека", R.drawable.ic_download)
}

@Composable
fun MusicHubScreen(controller: MediaController?, connectionFailed: Boolean, model: MusicViewModel) {
    val savedRows by model.saved.collectAsStateWithLifecycle(initialValue = null)
    val saved = savedRows.orEmpty()
    val search by model.search.collectAsStateWithLifecycle()
    val recommendations by model.recommendations.state.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val message by model.message.collectAsStateWithLifecycle()
    val sharedTrack by model.sharedTrack.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val update by model.updates.state.collectAsStateWithLifecycle()
    val confirmation by model.updates.confirmation.collectAsStateWithLifecycle()
    var announcedVersion by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.SEARCH) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var playback by remember(controller) { mutableStateOf(PlaybackUi()) }
    val savedById = remember(saved) { saved.associateBy { it.id } }
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateFlow.collectAsState()
    LaunchedEffect(model) { model.updates.check() }
    LaunchedEffect(update.release?.version, lifecycleState) {
        val version = update.release?.version ?: return@LaunchedEffect
        if (!lifecycleState.isAtLeast(Lifecycle.State.RESUMED) || announcedVersion == version) return@LaunchedEffect
        announcedVersion = version
        if (snackbar.showSnackbar("Доступно обновление " + version, actionLabel = "Настройки",
                duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) settingsOpen = true
    }
    LaunchedEffect(confirmation, lifecycleState) {
        if (confirmation != null && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)) model.updates.confirm(context)
    }
    val animatePlayback = playback.audible && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val showRecommendations = !settingsOpen && tab == Tab.SEARCH && query.isBlank() &&
        lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(showRecommendations) {
        model.recommendations.setVisible(showRecommendations)
    }
    DisposableEffect(model) {
        onDispose { model.recommendations.setVisible(false) }
    }

    LaunchedEffect(sharedTrack, controller, connectionFailed) {
        val request = sharedTrack ?: return@LaunchedEffect
        if (connectionFailed) {
            model.cancelSharedTrack()
            return@LaunchedEffect
        }
        val target = controller ?: return@LaunchedEffect
        val track = model.consumeSharedTrack(request) ?: return@LaunchedEffect
        settingsOpen = false
        tab = Tab.PLAYER
        target.playQueue(listOf(track), 0)
    }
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
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.clearMessage()
        }
    }

    HubTheme(settings.theme) {
        val linkAccount = rememberYouTubeAccountLink(model.recommendations)
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = {
                HubHeader(if (settingsOpen) "Настройки" else tab.heading, settingsOpen) {
                    settingsOpen = !settingsOpen
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (!settingsOpen) Column {
                    val current = playback.track
                    if (tab != Tab.PLAYER && current != null && controller != null) {
                        MiniPlayer(playback, current.id in savedById, animatePlayback, { tab = Tab.PLAYER },
                            controller::togglePlayback, { controller.seekToNextMediaItem() }) {
                            model.cancelSharedTrack()
                            controller.dismissPlayback()
                            playback = controller.snapshot()
                        }
                    }
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                        Tab.entries.forEach { entry ->
                            NavigationBarItem(selected = tab == entry, onClick = { tab = entry },
                                icon = { HubIcon(entry.icon, null) }, label = { Text(entry.title) },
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
                if (sharedTrack != null) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Открываем трек…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = model::cancelSharedTrack) { Text("Отмена") }
                    }
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (connectionFailed) Text("Ошибка подключения к плееру", Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.error)
                if (settingsOpen) SettingsScreen(settings, model, linkAccount)
                else when (tab) {
                    Tab.SEARCH -> SearchScreen(query, { query = it }, { model.search(query, settings.searchPageSize) },
                        { model.retrySearch(query, settings.searchPageSize) },
                        search, savedById, playback.track?.id, animatePlayback, controller != null,
                        settings.searchSort, model::setSearchSort, model::changePage,
                        recommendations, model.recommendations::refresh, showRecommendations,
                        model.recommendations::loadMore, linkAccount) { queue, index ->
                        model.cancelSharedTrack()
                        controller?.playQueue(queue, index)
                    }
                    Tab.PLAYER -> PlayerScreen(playback, controller, savedById, model,
                        libraryLoaded = savedRows != null)
                    Tab.SAVED -> SavedScreen(saved, playback.track?.id, animatePlayback, controller != null,
                        settings.librarySort, model::setLibrarySort) { queue, index ->
                        model.cancelSharedTrack()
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
            if (settings) IconButton(onClick = action) { HubIcon(R.drawable.ic_back, "Назад") }
            Text(title, Modifier.weight(1f).padding(start = if (settings) 4.dp else 8.dp),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            if (!settings) IconButton(onClick = action) { HubIcon(R.drawable.ic_settings, "Настройки") }
        }
    }
}
