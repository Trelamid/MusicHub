package com.musichub.recommendations

import android.content.Context
import android.os.SystemClock
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.youtubeSessionHeader
import com.musichub.diagnostics.Diagnostics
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
class HomeRecommendationsController internal constructor(context: Context, private val scope: CoroutineScope,
                                                       private val diagnostics: Diagnostics) {
    private val app = context.applicationContext
    private val store = YouTubeSessionStore(app)
    private val client = YouTubeHomeClient(onResponse = { stage, status, contentType, length, body ->
        diagnostics.log("youtube.home.response", mapOf("httpStatus" to status.toLong(), "declaredBytes" to length),
            labels = mapOf("stage" to stage, "contentType" to (contentType ?: "unknown").take(100)))
        diagnostics.logYouTubeResponse(stage, status, contentType, length, body)
    }, onParseFailure = { stage, detail ->
        diagnostics.log("youtube.home.parse.failed", labels = mapOf("stage" to stage, "detail" to detail.take(160)))
    })
    private val oldAccount = app.getSharedPreferences("youtube-account", Context.MODE_PRIVATE)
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
                diagnostics.log("youtube.home.loaded", mapOf("tracks" to tracks.size.toLong()))
                _state.value = HomeRecommendationsUi(linked = true, tracks = tracks)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                val problem = failure(error)
                diagnostics.log("youtube.home.failed", labels = mapOf("failure" to problem.name))
                _state.value = HomeRecommendationsUi(linked = true, failure = problem)
            }
        }
    }

    internal fun logWebLogin(event: String, host: String, code: Int?, mainFrame: Boolean) {
        val numbers = mutableMapOf("mainFrame" to if (mainFrame) 1L else 0L)
        code?.let { numbers["code"] = it.toLong() }
        diagnostics.log("youtube.login." + event, numbers, labels = mapOf("host" to host))
    }

    fun connectSession(cookie: String, onConnected: () -> Unit): Boolean {
        val previous = _state.value
        if (previous.busy) return false
        _state.value = previous.copy(busy = true, accountFailure = null)
        diagnostics.log("youtube.home.link.begin")
        scope.launch {
            try {
                val tracks = withContext(Dispatchers.IO) {
                    val header = youtubeSessionHeader(cookie)
                    val result = client.tracks(header)
                    ensureActive()
                    store.write(header)
                    result
                }
                ensureActive()
                lastAttempt = SystemClock.elapsedRealtime()
                diagnostics.log("youtube.home.linked", mapOf("tracks" to tracks.size.toLong()))
                _state.value = HomeRecommendationsUi(linked = true, tracks = tracks)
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
        }
        return true
    }

    fun unlink() {
        if (_state.value.busy) return
        request?.cancel()
        request = null
        lastAttempt = null
        _state.value = HomeRecommendationsUi(busy = true)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    store.clear()
                    if (!oldAccount.edit().remove("account").commit()) throw HomeException(HomeFailure.STORAGE)
                }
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
