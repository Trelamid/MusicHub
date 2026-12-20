package com.musichub.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musichub.core.SearchPage
import com.musichub.core.SearchSession
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.TrackSort
import com.musichub.core.isTrackId
import com.musichub.core.searchPageSize
import com.musichub.core.nearbyPageIndices
import com.musichub.core.estimateBytes
import com.musichub.data.AppTheme
import com.musichub.extractor.YouTube
import com.musichub.musicHub
import com.musichub.recommendations.HomeRecommendationsController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface SearchState {
    data object Initial : SearchState
    data object Loading : SearchState
    data object Offline : SearchState
    data object Failed : SearchState
    data object AccountRejected : SearchState
    data class Results(val page: SearchPage, val loading: Boolean = false) : SearchState
}

data class LibraryBackupProgress(val importing: Boolean, val completed: Int = 0, val total: Int = 0, val restored: Int = 0)

data class SharedTrackOpen(val id: String, val requestId: Long, val track: Track? = null)

class MusicViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application.musicHub
    internal val updates = app.updates
    val recommendations = HomeRecommendationsController(application, viewModelScope, app.diagnostics)
    private var searchJob: Job? = null
    private var searchSession: SearchSession? = null
    private var selectedSearchAccount = recommendations.searchAccount.value
    private var submittedQuery = ""
    private val _search = MutableStateFlow<SearchState>(SearchState.Initial)
    val search = _search.asStateFlow()
    val saved = app.library.tracks
    val settings = app.settings.values
    val extendedLogs = app.diagnostics.extendedLogs
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private val _backupProgress = MutableStateFlow<LibraryBackupProgress?>(null)
    val backupProgress = _backupProgress.asStateFlow()
    internal var initialShareIntentHandled = false
    private var sharedTrackJob: Job? = null
    private var sharedTrackSequence = 0L
    private val _sharedTrack = MutableStateFlow<SharedTrackOpen?>(null)
    val sharedTrack = _sharedTrack.asStateFlow()

    init {
        viewModelScope.launch {
            recommendations.searchAccount.collect { account ->
                if (account != selectedSearchAccount) {
                    selectedSearchAccount = account
                    searchJob?.cancel()
                    searchSession = null
                    submittedQuery = ""
                    _search.value = SearchState.Initial
                }
            }
        }
    }
        viewModelScope.launch {
            app.playbackNotice.collect { _message.value = it }
        }

    fun openSharedTrack(id: String) {
        if (!isTrackId(id)) { invalidSharedLink(); return }
        cancelSharedTrack()
        val request = SharedTrackOpen(id, ++sharedTrackSequence)
        _sharedTrack.value = request
        sharedTrackJob = viewModelScope.launch {
            try {
                val track = withContext(Dispatchers.IO) {
                    app.database.saved().find(id)?.takeIf { app.library.localFile(id) != null }?.track()
                        ?: YouTube.track(id)
                }
                ensureActive()
                _sharedTrack.value = request.copy(track = track)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                _sharedTrack.value = null
                _message.value = if (online()) "Не удалось открыть трек по ссылке" else "Нет подключения к интернету"
                app.diagnostics.log("share.track.failed")
            }
        }
    }

    fun consumeSharedTrack(request: SharedTrackOpen): Track? {
        if (_sharedTrack.value !== request) return null
        val track = request.track ?: return null
        _sharedTrack.value = null
        return track
    }

    fun cancelSharedTrack() {
        sharedTrackJob?.cancel()
        sharedTrackJob = null
        _sharedTrack.value = null
    }

    fun invalidSharedLink() { _message.value = "Неподдерживаемая ссылка на трек" }

    fun search(query: String, size: Int) {
        searchJob?.cancel()
        searchSession = null
        selectedSearchAccount = recommendations.searchAccount.value
        submittedQuery = query.trim()
        if (submittedQuery.isEmpty()) {
            _search.value = SearchState.Initial
            return
        }
        if (!online()) {
            _search.value = SearchState.Offline
            app.diagnostics.log("search.offline")
            return
        }
        searchSession = if (selectedSearchAccount.linked) {
            recommendations.personalizedSearchSession(submittedQuery, selectedSearchAccount)
        } else {
            val pager = YouTube.searchSession(submittedQuery)
            SearchSession { index, pageSize ->
                val context = coroutineContext
                pager.page(index, pageSize) { context.ensureActive() }
            }
        }
        loadPage(0, searchPageSize(size), retain = false)
    }

    fun retrySearch(query: String, size: Int) {
        if (searchSession != null && submittedQuery == query.trim() &&
            selectedSearchAccount == recommendations.searchAccount.value)
            loadPage(0, searchPageSize(size), retain = false)
        else search(query, size)
    }

    fun changePage(index: Int) {
        val current = _search.value as? SearchState.Results ?: return
        if (current.loading || index == current.page.index || index !in nearbyPageIndices(current.page)) return
        loadPage(index, current.page.size)
    }

    private fun loadPage(index: Int, size: Int, retain: Boolean = true) {
        val session = searchSession ?: return
        val account = selectedSearchAccount
        if (account != recommendations.searchAccount.value) return
        val backend = if (account.linked) "innertube" else "newpipe"
        searchJob?.cancel()
        val previous = (_search.value as? SearchState.Results)?.takeIf { retain && it.page.size == size }
        _search.value = previous?.copy(loading = true) ?: SearchState.Loading
        searchJob = viewModelScope.launch {
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                val page = withContext(Dispatchers.IO) { session.page(index, size) }
                ensureActive()
                if (account != recommendations.searchAccount.value) return@launch
                _search.value = SearchState.Results(page)
                app.diagnostics.log("search.completed", mapOf("results" to page.tracks.size.toLong(),
                    "page" to (page.index + 1).toLong(), "pageSize" to size.toLong(),
                    "elapsedMs" to android.os.SystemClock.elapsedRealtime() - started), labels = mapOf("backend" to backend))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                if (account != recommendations.searchAccount.value) return@launch
                val failure = (error as? HomeException)?.failure
                app.diagnostics.log("search.failed",
                    mapOf("page" to (index + 1).toLong(), "elapsedMs" to android.os.SystemClock.elapsedRealtime() - started),
                    labels = mapOf("backend" to backend, "failure" to (failure?.name ?: "unknown")), error = error)
                if (account.linked && failure in setOf(HomeFailure.SESSION_REJECTED, HomeFailure.INVALID_SESSION)) {
                    _search.value = SearchState.AccountRejected
                } else if (previous != null) {
                    _search.value = previous.copy(loading = false)
                    _message.value = if (online()) "Не удалось загрузить страницу" else "Нет подключения к интернету"
                } else {
                    _search.value = if (online()) SearchState.Failed else SearchState.Offline
                }
            }
        }
    }

    fun observeDownload(id: String) = app.downloads.observe(id)
    fun save(track: Track) {
        try {
            app.downloads.save(track)
        } catch (error: Exception) {
            app.diagnostics.log("download.enqueue.failed", error = error)
            _message.value = "Не удалось поставить загрузку в очередь"
        }
    }

    suspend fun estimatedBytes(track: Track): Long? = try {
        withContext(Dispatchers.IO) {
            app.library.localFile(track.id)?.length()
                ?: YouTube.cachedAudio(track.id)?.estimatedBytes(track.durationMs)
                ?: estimateBytes(128, track.durationMs)
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        null
    }

    fun remove(id: String) {
        viewModelScope.launch {
            try {
                app.library.remove(id)
                app.diagnostics.log("library.removed")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                app.diagnostics.log("library.remove.failed", error = error)
                _message.value = "Не удалось удалить трек"
            }
        }
    }

    fun setTheme(theme: AppTheme) = settingAction { app.settings.setTheme(theme) }

    fun setAutoSave(enabled: Boolean) = settingAction { app.settings.setAutoSave(enabled) }

    fun setDisablePersonalizedRequests(disabled: Boolean) = settingAction {
        app.settings.setDisablePersonalizedRequests(disabled)
        YouTube.invalidateAll()
    }

    fun setSearchSort(order: TrackSort) = settingAction { app.settings.setSearchSort(order) }

    fun setLibrarySort(order: TrackSort) = settingAction { app.settings.setLibrarySort(order) }

    fun setSearchPageSize(size: Int) = settingAction {
        val normalized = searchPageSize(size)
        app.settings.setSearchPageSize(normalized)
        if (searchSession != null) loadPage(0, normalized, retain = false)
    }

    fun exportLibrary(uri: Uri) = backup(uri, importing = false)

    fun importLibrary(uri: Uri) = backup(uri, importing = true)

    private fun backup(uri: Uri, importing: Boolean) {
        if (_backupProgress.value != null) return
        _backupProgress.value = LibraryBackupProgress(importing)
        viewModelScope.launch {
            val progress: (Int, Int, Int) -> Unit = { completed, total, restored ->
                _backupProgress.value = LibraryBackupProgress(importing, completed, total, restored)
            }
            try {
                val restored = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    if (importing) {
                        val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open backup")
                        input.use { app.library.importBackup(it, progress) }
                    } else {
                        val output = app.contentResolver.openOutputStream(uri, "wt") ?: error("Cannot create backup")
                        output.use { app.library.exportBackup(it, progress) }
                        _backupProgress.value?.completed ?: 0
                    }
                }
                _message.value = if (importing) "Восстановлено треков: " + restored +
                    ". Уже сохранённые пропущены." else "Медиатека экспортирована: " + restored
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                val restored = _backupProgress.value?.restored ?: 0
                _message.value = if (importing) "Не удалось завершить импорт. Восстановлено: " + restored
                    else "Ошибка экспорта. Не используйте неполный архив."
            } finally {
                _backupProgress.value = null
            }
        }
    }

    fun setExtendedLogs(enabled: Boolean) = settingAction { app.diagnostics.setExtendedLogs(enabled) }

    fun exportLogs(uri: Uri) = settingAction {
        app.diagnostics.export(uri)
        _message.value = "Логи экспортированы"
    }

    fun clearLogs() = settingAction {
        app.diagnostics.clear()
        _message.value = "Логи очищены"
    }

    private fun settingAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                app.diagnostics.log("settings.failed", error = error)
                _message.value = "Не удалось выполнить операцию"
            }
        }
    }

    fun clearMessage() { _message.value = null }

    private fun online(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return manager.getNetworkCapabilities(manager.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
