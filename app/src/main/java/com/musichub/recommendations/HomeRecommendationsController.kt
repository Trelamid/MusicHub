package com.musichub.recommendations

import android.content.Context
import android.os.SystemClock
import com.musichub.core.HomeContinuation
import com.musichub.core.HomeException
import com.musichub.core.SearchSession
import com.musichub.core.appendHomeTracks
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.youtubeSessionHeader
import com.musichub.diagnostics.Diagnostics
import com.musichub.extractor.YouTube
import com.musichub.musicHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeRecommendationsUi(
    val linked: Boolean = false,
    val busy: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val failure: HomeFailure? = null,
    val accountFailure: HomeFailure? = null,
    val profile: YouTubeProfile? = null,
    val profileLoading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val moreFailure: HomeFailure? = null,
    val feedVersion: Long = 0
)

internal data class SearchAccount(val linked: Boolean, val revision: Long)

/** All state and entry points are owned by the ViewModel/main dispatcher. */
class HomeRecommendationsController internal constructor(context: Context, private val scope: CoroutineScope,
                                                       private val diagnostics: Diagnostics) {
    private val app = context.applicationContext
    private val store = YouTubeSessionStore(app)
    private val profilePreferences = app.getSharedPreferences("youtube-home-profile", Context.MODE_PRIVATE)
    private val client = YouTubeHomeClient(captureExtended = { diagnostics.extendedLogs.value }, onResponse = { stage, status, contentType, length, body ->
        diagnostics.log(if (stage.startsWith("search")) "youtube.search.response" else "youtube.home.response", mapOf("httpStatus" to status.toLong(), "declaredBytes" to length),
            labels = mapOf("stage" to stage, "contentType" to (contentType ?: "unknown").take(100)))
        if (body != null) diagnostics.logYouTubeResponse(stage, status, contentType, length, body)
    }, onParseFailure = { stage, detail ->
        diagnostics.log(if (stage.startsWith("search")) "youtube.search.parse.failed" else "youtube.home.parse.failed", labels = mapOf("stage" to stage, "detail" to detail.take(160)))
    })
    private val oldAccount = app.getSharedPreferences("youtube-account", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(HomeRecommendationsUi(linked = store.exists,
        profile = if (store.exists) cachedProfile() else null,
        accountFailure = if (store.expired) HomeFailure.SESSION_REJECTED else null))
    val state = _state.asStateFlow()
    private val _searchAccount = MutableStateFlow(SearchAccount(store.exists, 0))
    internal val searchAccount = _searchAccount.asStateFlow()
    private var request: Job? = null
    private var profileRequest: Job? = null
    private var lastProfileAttempt: Long? = null
    private var lastAttempt: Long? = null
    private var visible = false
    private var bootstrap: InnerTubeBootstrap? = null
    private var cursor: HomeContinuation? = null
    private val consumedTokens = mutableSetOf<String>()
    private var feedVersion = 0L

    init {
        scope.launch {
            app.musicHub.youtubeSessionExpired.collect {
                request?.cancel()
                request = null
                profileRequest?.cancel()
                profileRequest = null
                lastAttempt = null
                lastProfileAttempt = null
                clearPagination()
                changeSearchAccount(false)
                _state.value = HomeRecommendationsUi(accountFailure = HomeFailure.SESSION_REJECTED)
            }
        }
    }

    fun setVisible(show: Boolean) {
        visible = show
        if (!show) {
            if (request?.isActive == true) {
                request?.cancel()
                request = null
                if (!_state.value.loadingMore) lastAttempt = null
                _state.value = _state.value.copy(busy = false, loadingMore = false)
            }
            return
        }
        val elapsed = lastAttempt?.let { SystemClock.elapsedRealtime() - it }
        if (elapsed == null || (_state.value.tracks.isEmpty() && elapsed >= 5 * 60 * 1000L)) refresh()
    }

    fun refresh() {
        val previous = _state.value
        if (!visible || !previous.linked || previous.busy) return
        request?.cancel()
        lastAttempt = SystemClock.elapsedRealtime()
        _state.value = previous.copy(busy = true, loadingMore = false, failure = null, accountFailure = null,
            moreFailure = null)
        request = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { client.firstPage(store.read()) }
                ensureActive()
                diagnostics.log("youtube.home.loaded", mapOf("tracks" to result.page.tracks.size.toLong(),
                    "hasMore" to if (result.page.continuation != null) 1L else 0L))
                applyInitial(result, _state.value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val problem = failure(error)
                diagnostics.log("youtube.home.failed", labels = mapOf("failure" to problem.name))
                clearPagination()
                _state.value = _state.value.copy(busy = false, tracks = emptyList(), failure = problem, hasMore = false)
            }
        }
    }

    private fun clearPagination() {
        bootstrap = null
        cursor = null
        consumedTokens.clear()
    }

    private fun applyInitial(result: InitialHome, previous: HomeRecommendationsUi) {
        clearPagination()
        bootstrap = result.session
        if (bootstrap != null) client.rememberSearchBootstrap(_searchAccount.value.revision, bootstrap)
        cursor = result.page.continuation.takeIf { bootstrap != null }
        _state.value = previous.copy(linked = true, busy = false, tracks = result.page.tracks,
            failure = null, accountFailure = null, loadingMore = false, moreFailure = null,
            hasMore = cursor != null, feedVersion = ++feedVersion)
    }

    fun loadMore(retry: Boolean = false) {
        val previous = _state.value
        val session = bootstrap ?: return
        if (!visible || !previous.linked || previous.busy || previous.loadingMore || cursor == null ||
            (!retry && previous.moreFailure != null)) return
        _state.value = previous.copy(loadingMore = true, moreFailure = null)
        request = scope.launch {
            try {
                // Pages can consist entirely of ads, playlists or duplicate videos.
                // Follow a few such cursors, but don't let an empty feed trigger an endless loop.
                val header = withContext(Dispatchers.IO) { store.read() }
                repeat(4) {
                    val current = cursor ?: return@repeat
                    val page = withContext(Dispatchers.IO) { client.nextPage(header, session, current) }
                    ensureActive()
                    val existing = _state.value.tracks
                    val merged = appendHomeTracks(existing, page.tracks)
                    consumedTokens.add(current.token)
                    cursor = page.continuation?.takeUnless { it.token in consumedTokens }
                    val added = merged.size - existing.size
                    diagnostics.log("youtube.home.continued", mapOf("added" to added.toLong(),
                        "total" to merged.size.toLong(), "hasMore" to if (cursor != null) 1L else 0L))
                    _state.value = _state.value.copy(tracks = merged, hasMore = cursor != null)
                    if (added > 0 || cursor == null) {
                        _state.value = _state.value.copy(loadingMore = false)
                        return@launch
                    }
                }
                val problem = HomeFailure.UNSUPPORTED.takeIf { cursor != null }
                _state.value = _state.value.copy(loadingMore = false, moreFailure = problem)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val problem = failure(error)
                diagnostics.log("youtube.home.continuation.failed", labels = mapOf("failure" to problem.name))
                _state.value = _state.value.copy(loadingMore = false, moreFailure = problem)
            }
        }
    }

    private fun changeSearchAccount(linked: Boolean) {
        YouTube.invalidateAll()
        val next = SearchAccount(linked, _searchAccount.value.revision + 1)
        client.rememberSearchBootstrap(next.revision, null)
        _searchAccount.value = next
    }

    internal fun personalizedSearchSession(query: String, account: SearchAccount): SearchSession {
        check(account.linked && account == _searchAccount.value)
        return client.searchSession(query, account.revision) {
            if (account != _searchAccount.value) throw CancellationException("YouTube account changed")
            val header = store.read()
            if (account != _searchAccount.value) throw CancellationException("YouTube account changed")
            header
        }
    }

    internal val extendedLogsEnabled: Boolean get() = diagnostics.extendedLogs.value

    internal fun logWebLogin(event: String, host: String, code: Int?, mainFrame: Boolean) {
        if (!diagnostics.extendedLogs.value) return
        val numbers = mutableMapOf("mainFrame" to if (mainFrame) 1L else 0L)
        code?.let { numbers["code"] = it.toLong() }
        diagnostics.log("youtube.login." + event, numbers, labels = mapOf("host" to host))
    }

    fun connectSession(cookie: String, onConnected: () -> Unit): Boolean {
        val previous = _state.value.copy(profileLoading = false, loadingMore = false)
        if (previous.busy) return false
        changeSearchAccount(previous.linked)
        request?.cancel()
        request = null
        profileRequest?.cancel()
        profileRequest = null
        lastProfileAttempt = null
        _state.value = previous.copy(busy = true, accountFailure = null)
        diagnostics.log("youtube.home.link.begin")
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val header = youtubeSessionHeader(cookie)
                    val result = client.firstPage(header)
                    ensureActive()
                    // Invalidate the prior identity before replacing the session.
                    if (!profilePreferences.edit().clear().commit()) throw HomeException(HomeFailure.STORAGE)
                    store.write(header)
                    result
                }
                ensureActive()
                lastAttempt = SystemClock.elapsedRealtime()
                diagnostics.log("youtube.home.linked", mapOf("tracks" to result.page.tracks.size.toLong()))
                changeSearchAccount(true)
                applyInitial(result, HomeRecommendationsUi(linked = true))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val problem = failure(error)
                diagnostics.log("youtube.home.link.failed", labels = mapOf("failure" to problem.name))
                _state.value = previous.copy(busy = false, accountFailure = problem)
                return@launch
            }
            onConnected()
            refreshProfile()
        }
        return true
    }

    fun unlink() {
        if (_state.value.busy) return
        profileRequest?.cancel()
        profileRequest = null
        lastProfileAttempt = null
        request?.cancel()
        request = null
        lastAttempt = null
        clearPagination()
        changeSearchAccount(false)
        _state.value = HomeRecommendationsUi(busy = true)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    store.clear()
                    if (!profilePreferences.edit().clear().commit()) throw HomeException(HomeFailure.STORAGE)
                    if (!oldAccount.edit().remove("account").commit()) throw HomeException(HomeFailure.STORAGE)
                }
                _state.value = HomeRecommendationsUi()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                changeSearchAccount(store.exists)
                _state.value = HomeRecommendationsUi(linked = store.exists, accountFailure = HomeFailure.STORAGE)
            }
        }
    }

    fun refreshProfile() {
        val current = _state.value
        if (!current.linked || current.busy || profileRequest?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (lastProfileAttempt?.let { now - it < 60_000L } == true) return
        lastProfileAttempt = now
        _state.value = current.copy(profileLoading = true)
        profileRequest = scope.launch {
            try {
                val profile = withContext(Dispatchers.IO) { client.profile(store.read()) }
                ensureActive()
                if (profile != null) {
                    val saved = _state.value.profile?.takeIf {
                        (profile.handle != null && profile.handle == it.handle) ||
                            (profile.name != null && profile.name == it.name &&
                                (profile.handle == null || it.handle == null))
                    }
                    val merged = YouTubeProfile(profile.name ?: saved?.name, profile.handle ?: saved?.handle,
                        profile.email ?: saved?.email)
                    profilePreferences.edit().putString("name", merged.name).putString("handle", merged.handle)
                        .putString("email", merged.email).apply()
                    diagnostics.log("youtube.profile.loaded", mapOf("hasName" to if (merged.name != null) 1L else 0L,
                        "hasHandle" to if (merged.handle != null) 1L else 0L, "hasEmail" to if (merged.email != null) 1L else 0L))
                    _state.value = _state.value.copy(profile = merged, profileLoading = false)
                } else {
                    _state.value = _state.value.copy(profileLoading = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                diagnostics.log("youtube.profile.failed")
                _state.value = _state.value.copy(profileLoading = false)
            }
        }
    }

    private fun cachedProfile(): YouTubeProfile? {
        val profile = YouTubeProfile(profilePreferences.getString("name", null),
            profilePreferences.getString("handle", null), profilePreferences.getString("email", null))
        return profile.takeIf { it.name != null || it.handle != null || it.email != null }
    }

    private fun failure(error: Exception): HomeFailure = (error as? HomeException)?.failure ?: HomeFailure.STORAGE
}
