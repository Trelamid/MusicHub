package com.musichub.recommendations

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.YOUTUBE_SESSION_MAX_BYTES
import com.musichub.core.youtubeSessionHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeRecommendationsUi(
    val linked: Boolean = false,
    val busy: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val failure: HomeFailure? = null,
    val accountFailure: HomeFailure? = null
)

/** All state and entry points are owned by the ViewModel/main dispatcher. */
class HomeRecommendationsController internal constructor(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val store = YouTubeSessionStore(app)
    private val client = YouTubeHomeClient()
    private val _state = MutableStateFlow(HomeRecommendationsUi(linked = store.exists))
    val state = _state.asStateFlow()
    private var request: Job? = null
    private var lastAttempt: Long? = null
    private var visible = false

    fun setVisible(show: Boolean) {
        visible = show
        if (!show) {
            if (request?.isActive == true) {
                request?.cancel()
                request = null
                lastAttempt = null
                _state.value = _state.value.copy(busy = false)
            }
            return
        }
        val elapsed = lastAttempt?.let { SystemClock.elapsedRealtime() - it }
        if (elapsed == null || elapsed >= 5 * 60 * 1000L) refresh()
    }

    fun refresh() {
        val previous = _state.value
        if (!visible || !previous.linked || previous.busy) return
        lastAttempt = SystemClock.elapsedRealtime()
        _state.value = previous.copy(busy = true, failure = null, accountFailure = null)
        request = scope.launch {
            try {
                val tracks = withContext(Dispatchers.IO) { client.tracks(store.read()) }
                ensureActive()
                _state.value = HomeRecommendationsUi(linked = true, tracks = tracks)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                _state.value = HomeRecommendationsUi(linked = true, failure = failure(error))
            }
        }
    }

    fun importSession(uri: Uri) {
        val previous = _state.value
        if (previous.busy) return
        _state.value = previous.copy(busy = true, accountFailure = null)
        scope.launch {
            try {
                val tracks = withContext(Dispatchers.IO) {
                    if (uri.scheme != "content") throw HomeException(HomeFailure.INVALID_SESSION)
                    val bytes = app.contentResolver.openInputStream(uri)
                        ?.readHomeBytes(YOUTUBE_SESSION_MAX_BYTES, HomeFailure.INVALID_SESSION)
                        ?: throw HomeException(HomeFailure.INVALID_SESSION)
                    val header = try { youtubeSessionHeader(bytes.toString(Charsets.UTF_8)) } finally { bytes.fill(0) }
                    val result = client.tracks(header)
                    ensureActive()
                    store.write(header)
                    result
                }
                ensureActive()
                lastAttempt = SystemClock.elapsedRealtime()
                _state.value = HomeRecommendationsUi(linked = true, tracks = tracks)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                _state.value = previous.copy(busy = false, accountFailure = failure(error))
            }
        }
    }

    fun unlink() {
        if (_state.value.busy) return
        request?.cancel()
        request = null
        lastAttempt = null
        _state.value = HomeRecommendationsUi(busy = true)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { store.clear() }
                _state.value = HomeRecommendationsUi()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                ensureActive()
                _state.value = HomeRecommendationsUi(linked = store.exists, accountFailure = HomeFailure.STORAGE)
            }
        }
    }

    private fun failure(error: Exception): HomeFailure = (error as? HomeException)?.failure ?: HomeFailure.STORAGE
}
