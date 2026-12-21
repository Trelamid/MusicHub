package com.musichub.extractor

import com.musichub.core.AudioAccessException
import com.musichub.core.AudioStream
import com.musichub.core.AccessReason
import com.musichub.core.AccessStatus
import com.musichub.core.WebAudioException
import com.musichub.core.WebFallbackStage
import com.musichub.core.PoTokenFailure
import com.musichub.core.audioAccessFailure
import java.io.IOException

/** A resolver implementation. It only resolves; policy and retry belong to the router. */
internal interface AudioSource {
    val name: String
    fun resolve(videoId: String, sessionCookie: String? = null): AudioStream
}

internal data class AudioRequestContext(
    val sessionCookie: String?,
    val personalizedRequestsEnabled: Boolean
)

enum class AudioResolutionFailure { SESSION_EXPIRED, BOT, NO_AUDIO_FORMAT, NETWORK, SABR_PROTOCOL, SABR_ACCESS_DENIED,
    GENERATION_FAILED, TOKEN_REJECTED, RUNTIME_UNAVAILABLE, OTHER }

class AudioResolutionException(
    val kind: AudioResolutionFailure,
    cause: Throwable
) : IOException("Audio resolution failed: ${kind.name}", cause)

/** Chooses a source once, and applies the same retry policy for playback and downloads. */
internal class AudioSourceRouter(
    private val publicSource: AudioSource,
    private val authenticatedSource: AudioSource,
    private val observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
    private val botRetryDelayMs: Long = 5_000L,
    private val wait: (Long) -> Unit = { Thread.sleep(it) },
    private val captureExtended: () -> Boolean = { true }
) {
    fun resolve(videoId: String, context: AudioRequestContext): AudioStream {
        val cookie = context.sessionCookie?.takeIf { context.personalizedRequestsEnabled }
        val source = if (cookie == null) publicSource else authenticatedSource
        if (captureExtended()) observe("audio.source.selected", emptyMap(), mapOf("source" to source.name), null)
        return try {
            source.resolve(videoId, cookie)
        } catch (error: Exception) {
            if (error is InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            }
            val failure = classify(error)
            if (cookie == null || failure.kind != AudioResolutionFailure.BOT) throw failure

            if (captureExtended()) observe("audio.bot.retry.scheduled", mapOf("delayMs" to botRetryDelayMs),
                mapOf("source" to source.name), error)
            try {
                wait(botRetryDelayMs)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw interrupted
            }
            try {
                source.resolve(videoId, cookie)
            } catch (retryError: Exception) {
                throw classify(retryError)
            }
        }
    }

    private fun classify(error: Throwable): AudioResolutionException {
        if (error is AudioResolutionException) return error
        val access = error.audioAccessFailure()
        val kind = when {
            access?.reason == AccessReason.BOT -> AudioResolutionFailure.BOT
            access?.status == AccessStatus.LOGIN_REQUIRED || access?.reason == AccessReason.LOGIN ->
                AudioResolutionFailure.SESSION_EXPIRED
            access?.reason == AccessReason.GENERATION_FAILED -> AudioResolutionFailure.GENERATION_FAILED
            access?.reason == AccessReason.TOKEN_REJECTED -> AudioResolutionFailure.TOKEN_REJECTED
            access?.reason == AccessReason.RUNTIME_UNAVAILABLE -> AudioResolutionFailure.RUNTIME_UNAVAILABLE
            access?.reason == AccessReason.SABR_PROTOCOL -> AudioResolutionFailure.SABR_PROTOCOL
            access?.reason == AccessReason.SABR_ACCESS_DENIED -> AudioResolutionFailure.SABR_ACCESS_DENIED
            error is AudioAccessException -> AudioResolutionFailure.OTHER
            error is WebAudioException -> when (error.stage) {
                WebFallbackStage.NO_DIRECT_AUDIO -> AudioResolutionFailure.NO_AUDIO_FORMAT
                WebFallbackStage.NO_RESPONSE -> AudioResolutionFailure.NETWORK
                else -> AudioResolutionFailure.OTHER
            }
            error.causeChainHasIOException() -> AudioResolutionFailure.NETWORK
            else -> AudioResolutionFailure.OTHER
        }
        return AudioResolutionException(kind, error)
    }
}

private fun Throwable.causeChainHasIOException(): Boolean {
    var current: Throwable? = this
    repeat(12) {
        val error = current ?: return false
        if (error is IOException) return true
        current = error.cause?.takeUnless { it === error }
    }
    return false
}

fun Throwable.audioResolutionFailure(): AudioResolutionFailure? {
    var current: Throwable? = this
    repeat(12) {
        val error = current ?: return null
        if (error is AudioResolutionException) return error.kind
        if (error is PoTokenFailure) return when (error) {
            is PoTokenFailure.SessionExpired -> AudioResolutionFailure.SESSION_EXPIRED
            is PoTokenFailure.GenerationFailed -> AudioResolutionFailure.GENERATION_FAILED
            is PoTokenFailure.TokenRejected -> AudioResolutionFailure.TOKEN_REJECTED
            is PoTokenFailure.RuntimeUnavailable -> AudioResolutionFailure.RUNTIME_UNAVAILABLE
        }
        current = error.cause?.takeUnless { it === error }
    }
    return null
}

internal class NewPipeAudioSource(
    private val resolveAudio: (String) -> AudioStream
) : AudioSource {
    override val name = "newpipe"
    override fun resolve(videoId: String, sessionCookie: String?) = resolveAudio(videoId)
}

internal class InnerTubeWebAudioSource(
    private val resolveAudio: (String, String) -> AudioStream
) : AudioSource {
    override val name = "innertube_web"
    override fun resolve(videoId: String, sessionCookie: String?) =
        resolveAudio(videoId, requireNotNull(sessionCookie))
}

