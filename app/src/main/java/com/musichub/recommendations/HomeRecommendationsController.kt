package com.musichub.recommendations

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val GOOGLE_TYPE = "com.google"
private const val YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube.readonly"

data class HomeRecommendationsUi(
    val linked: Boolean = false,
    val busy: Boolean = false,
    val tracks: List<Track> = emptyList(),
    val failure: HomeFailure? = null,
    val accountFailure: HomeFailure? = null,
    val accountNotice: String? = null
)

/** Main-dispatcher state machine. Google owns token storage. */
class HomeRecommendationsController internal constructor(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("youtube-account", Context.MODE_PRIVATE)
    private val scopes = listOf(Scope(YOUTUBE_SCOPE))
    private val auth by lazy { Identity.getAuthorizationClient(app) }
    private val client = YouTubeAccountClient()
    private var account = prefs.getString("account", null)?.takeIf { it.isNotBlank() }?.let { Account(it, GOOGLE_TYPE) }
    private val _state = MutableStateFlow(HomeRecommendationsUi(linked = account != null))
    val state = _state.asStateFlow()
    private val _resolution = MutableStateFlow<PendingIntent?>(null)
    val resolution = _resolution.asStateFlow()
    private var request: Job? = null
    private var lastAttempt: Long? = null
    private var visible = false
    private var sequence = 0L
    private var choosing = false
    private var consent = false
    private var target: Account? = null
    private var interactive = false

    init {
        // Retire the old manually imported cookie session; never read or forward it.
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val legacy = YouTubeSessionStore(app)
                    if (legacy.exists) legacy.clear()
                }
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) {
                _state.value = _state.value.copy(accountNotice = "Не удалось очистить старую локальную сессию.")
            }
        }
    }

    fun setVisible(show: Boolean) {
        visible = show
        if (!show) return
        val elapsed = lastAttempt?.let { SystemClock.elapsedRealtime() - it }
        if (elapsed == null || elapsed >= 5 * 60 * 1000L) refresh()
    }

    fun refresh() {
        val selected = account ?: return
        if (!visible || _state.value.busy) return
        authorize(selected, allowConsent = false)
    }

    /** Return true when the UI must launch the Android account picker. */
    fun beginLink(): Boolean {
        if (_state.value.busy) return false
        val selected = account
        if (selected != null) {
            authorize(selected, allowConsent = true)
            return false
        }
        choosing = true
        _state.value = HomeRecommendationsUi(busy = true)
        return true
    }

    fun accountPicked(name: String?, type: String?) {
        if (!choosing) return
        choosing = false
        if (name.isNullOrBlank() || type != GOOGLE_TYPE) {
            _state.value = HomeRecommendationsUi()
            return
        }
        authorize(Account(name, GOOGLE_TYPE), allowConsent = true)
    }

    fun pickerFailed() {
        if (!choosing) return
        choosing = false
        _state.value = HomeRecommendationsUi(accountFailure = HomeFailure.SESSION_REJECTED)
    }

    fun takeResolution(): PendingIntent? = _resolution.value.also { _resolution.value = null }

    fun consentFinished(data: Intent?) {
        if (!consent || target == null) return
        consent = false
        if (data == null) {
            fail(HomeFailure.SESSION_REJECTED)
            return
        }
        try {
            accept(auth.getAuthorizationResultFromIntent(data), sequence)
        } catch (_: Exception) { fail(HomeFailure.SESSION_REJECTED) }
    }

    private fun current(id: Long): Boolean = id == sequence && scope.coroutineContext[Job]?.isActive != false

    private fun authorize(selected: Account, allowConsent: Boolean) {
        request?.cancel()
        val id = ++sequence
        target = selected
        interactive = allowConsent
        consent = false
        lastAttempt = SystemClock.elapsedRealtime()
        _state.value = _state.value.copy(busy = true, failure = null, accountFailure = null, accountNotice = null)
        try {
            val authorization = AuthorizationRequest.builder()
                .setAccount(selected)
                .setRequestedScopes(scopes)
                .setOptOutIncludingGrantedScopes(true)
                .build()
            auth.authorize(authorization).addOnSuccessListener { result ->
                if (!current(id)) return@addOnSuccessListener
                if (result.hasResolution()) {
                    val pending = result.pendingIntent
                    if (allowConsent && pending != null) {
                        consent = true
                        _resolution.value = pending
                    } else fail(HomeFailure.SESSION_REJECTED)
                } else accept(result, id)
            }.addOnFailureListener {
                if (current(id)) fail(HomeFailure.SESSION_REJECTED)
            }
        } catch (_: Exception) {
            if (current(id)) fail(HomeFailure.SESSION_REJECTED)
        }
    }

    private fun accept(result: AuthorizationResult, id: Long) {
        if (!current(id)) return
        val selected = target ?: return
        val token = result.accessToken
        if (token.isNullOrBlank() || result.grantedScopes?.contains(YOUTUBE_SCOPE) != true) {
            fail(HomeFailure.SESSION_REJECTED)
            return
        }
        request = scope.launch {
            try {
                val tracks = withContext(Dispatchers.IO) { client.likedVideos(token) }
                ensureActive()
                if (!current(id)) return@launch
                if (account == null) {
                    val saved = withContext(Dispatchers.IO) {
                        prefs.edit().putString("account", selected.name).commit()
                    }
                    if (!saved) throw HomeException(HomeFailure.STORAGE)
                }
                account = selected
                target = null
                lastAttempt = SystemClock.elapsedRealtime()
                _state.value = HomeRecommendationsUi(linked = true, tracks = tracks)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                if (!current(id)) return@launch
                val failure = (error as? HomeException)?.failure ?: HomeFailure.STORAGE
                if (failure == HomeFailure.SESSION_REJECTED) {
                    try { auth.clearToken(ClearTokenRequest.builder().setToken(token).build()) }
                    catch (_: Exception) { }
                }
                fail(failure)
            }
        }
    }

    private fun fail(failure: HomeFailure) {
        target = null
        consent = false
        _resolution.value = null
        _state.value = if (account == null || interactive) _state.value.copy(
            linked = account != null, busy = false, accountFailure = failure)
        else HomeRecommendationsUi(linked = true, failure = failure)
    }

    fun unlink() {
        val selected = account ?: return
        if (_state.value.busy) return
        val id = ++sequence
        request?.cancel()
        target = null
        _resolution.value = null
        _state.value = HomeRecommendationsUi(linked = true, busy = true)
        scope.launch {
            val removed = try { withContext(Dispatchers.IO) { prefs.edit().remove("account").commit() } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { false }
            if (!removed) {
                _state.value = HomeRecommendationsUi(linked = true, accountFailure = HomeFailure.STORAGE)
                return@launch
            }
            account = null
            lastAttempt = null
            _state.value = HomeRecommendationsUi(busy = true)
            val revokeFailed = "Локальная привязка удалена. Если разрешение Google не отозвано, удалите доступ в настройках аккаунта Google."
            try {
                auth.revokeAccess(RevokeAccessRequest.builder().setAccount(selected).setScopes(scopes).build())
                    .addOnCompleteListener { result ->
                        if (current(id)) _state.value = HomeRecommendationsUi(
                            accountNotice = if (result.isSuccessful) null else revokeFailed)
                    }
            } catch (_: Exception) {
                _state.value = HomeRecommendationsUi(accountNotice = revokeFailed)
            }
        }
    }
}
