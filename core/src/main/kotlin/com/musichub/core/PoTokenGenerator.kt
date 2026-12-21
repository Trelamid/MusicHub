package com.musichub.core

import java.io.IOException
import java.util.concurrent.CancellationException

enum class PoTokenBindingKind { VISITOR_DATA, DATA_SYNC_ID }

data class PoTokenBinding(val kind: PoTokenBindingKind, val value: String) {
    override fun toString() = "PoTokenBinding($kind, redacted)"
}

/** Only explicit session attributes cross the bridge. Credentials stay in the HTTP client. */
data class PoTokenRequest(
    val videoId: String,
    val binding: PoTokenBinding,
    val visitorData: String,
    val dataSyncId: String?,
    val clientVersion: String,
    val authUser: String
) {
    val contentBinding: String get() = videoId
    override fun toString() = "PoTokenRequest(redacted)"
}

data class PoToken(
    val poToken: String,
    val binding: PoTokenBinding,
    val expiresAtEpochSeconds: Long
) {
    override fun toString() = "PoToken(redacted)"
}

sealed class PoTokenFailure(val code: String) : IOException(code) {
    class SessionExpired : PoTokenFailure("SESSION_EXPIRED")
    class GenerationFailed : PoTokenFailure("GENERATION_FAILED")
    class TokenRejected : PoTokenFailure("TOKEN_REJECTED")
    class RuntimeUnavailable : PoTokenFailure("RUNTIME_UNAVAILABLE")
}

sealed interface PoTokenResult {
    data class Success(val token: PoToken) : PoTokenResult
    data class Failure(val error: PoTokenFailure) : PoTokenResult
}

/** Blocking API for the existing background-thread audio resolver. */
fun interface PoTokenGenerator {
    fun generate(request: PoTokenRequest): PoTokenResult
}

/** Deterministic fixtures only; never selected by the production application. */
class FakePoTokenGenerator(private val answer: (PoTokenRequest) -> PoTokenResult) : PoTokenGenerator {
    override fun generate(request: PoTokenRequest) = answer(request)
}

/** In-memory cache, scoped to the current session, video and binding. */
class PoTokenProvider(
    private val generator: PoTokenGenerator,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val captureExtended: () -> Boolean = { false },
    private val observe: (String, Map<String, Long>, Map<String, String>) -> Unit = { _, _, _ -> }
) {
    private data class Key(val session: String, val request: PoTokenRequest)
    private val cache = LinkedHashMap<Key, PoToken>(16, 0.75f, true)
    private val cacheLock = Any()
    // Only worker threads wait for the generator; invalidation from the UI never takes this lock.
    private val generationLock = Any()
    private var revision = 0L

    fun get(sessionKey: String, request: PoTokenRequest): PoToken = synchronized(generationLock) generation@{
        if (sessionKey.isBlank()) throw PoTokenFailure.SessionExpired()
        val key = Key(sessionKey, request)
        val now = clock()
        val (cached, generationRevision) = synchronized(cacheLock) {
            cache.entries.removeIf { !validExpiry(it.value.expiresAtEpochSeconds, now) }
            cache[key] to revision
        }
        cached?.let {
            diagnostic("cache_hit", request, it)
            return@generation it
        }
        diagnostic("cache_miss", request)
        repeat(2) { attempt ->
            diagnostic(if (attempt == 0) "generate" else "retry", request)
            val result = try {
                generator.generate(request)
            } catch (error: CancellationException) {
                throw error
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            } catch (error: PoTokenFailure) {
                PoTokenResult.Failure(error)
            } catch (_: Exception) {
                PoTokenResult.Failure(PoTokenFailure.GenerationFailed())
            }
            val error = when (result) {
                is PoTokenResult.Success -> {
                    val token = result.token
                    if (token.binding == request.binding &&
                        token.poToken.isNotBlank() && token.poToken.length <= 16_384 &&
                        token.poToken.none(Char::isISOControl) &&
                        validExpiry(token.expiresAtEpochSeconds, clock())) {
                        synchronized(cacheLock) {
                            if (generationRevision == revision) {
                                cache[key] = token
                                while (cache.size > 64) cache.remove(cache.keys.first())
                            }
                        }
                        diagnostic("generated", request, token)
                        return@generation token
                    }
                    PoTokenFailure.GenerationFailed()
                }
                is PoTokenResult.Failure -> result.error
            }
            synchronized(cacheLock) { cache.remove(key) }
            diagnostic("failed", request, error = error)
            if (error !is PoTokenFailure.GenerationFailed || attempt == 1) throw error
        }
        throw PoTokenFailure.GenerationFailed()
    }

    fun invalidate(videoId: String) = synchronized(cacheLock) {
        revision++
        cache.keys.removeIf { it.request.videoId == videoId }
        Unit
    }

    fun invalidateAll() = synchronized(cacheLock) {
        revision++
        cache.clear()
    }

    private fun validExpiry(expiry: Long, now: Long) =
        expiry > EXPIRY_MARGIN_SECONDS && expiry - EXPIRY_MARGIN_SECONDS > now

    private fun diagnostic(stage: String, request: PoTokenRequest,
                           token: PoToken? = null, error: PoTokenFailure? = null) {
        if (!captureExtended()) return
        observe("audio.token.$stage",
            token?.let { mapOf("expiresAtEpochSeconds" to it.expiresAtEpochSeconds) }.orEmpty(),
            mapOf("binding" to request.binding.kind.name, "videoId" to request.videoId) +
                error?.let { mapOf("reason" to it.code) }.orEmpty())
    }

    companion object {
        const val EXPIRY_MARGIN_SECONDS = 60L
    }
}
