package com.musichub.core

import java.io.IOException
import java.util.Locale

enum class AccessStatus { OK, UNPLAYABLE, ERROR, LOGIN_REQUIRED, LIVE_STREAM_OFFLINE, UNKNOWN }
enum class AccessReason {
    UNAVAILABLE, APP_REJECTED, REGION, AGE, PRIVATE, PREMIUM, PAID, ACCOUNT, BOT, LOGIN, TEMPORARY, NO_DIRECT_AUDIO, UNSUPPORTED_TRANSPORT, SABR_PROTOCOL, SABR_ACCESS_DENIED, WEB_NO_RESPONSE, WEB_UNSUPPORTED, WEB_FAILED, UNKNOWN,
    GENERATION_FAILED, TOKEN_REJECTED, RUNTIME_UNAVAILABLE
}

data class AudioAccessFailure(val status: AccessStatus, val reason: AccessReason) {
    fun labels(): Map<String, String> = mapOf("playability" to status.name, "reason" to reason.name)
}

class AudioAccessException(val failure: AudioAccessFailure, cause: Throwable) :
    IOException("YouTube audio unavailable", cause)

/** Only allowlisted categories are retained; arbitrary upstream text is never exported. */
fun classifyAudioAccessFailure(type: String, message: String?): AudioAccessFailure {
    val prefix = message.orEmpty().substringBefore(':').removePrefix("Got error ").trim().uppercase(Locale.ROOT)
    val status = AccessStatus.entries.firstOrNull { it.name == prefix } ?: AccessStatus.UNKNOWN
    val reason = message.orEmpty().lowercase(Locale.ROOT)
    val category = when (type) {
        "AgeRestrictedContentException" -> AccessReason.AGE
        "PrivateContentException" -> AccessReason.PRIVATE
        "YoutubeMusicPremiumContentException" -> AccessReason.PREMIUM
        "PaidContentException" -> AccessReason.PAID
        "GeographicRestrictionException" -> AccessReason.REGION
        "AccountTerminatedException" -> AccessReason.ACCOUNT
        "SignInConfirmNotBotException" -> AccessReason.BOT
        else -> when {
            "a bot" in reason -> AccessReason.BOT
            "latest version of youtube" in reason || "not available on this app" in reason ||
                "not available on this client" in reason -> AccessReason.APP_REJECTED
            "try again later" in reason || "temporarily unavailable" in reason -> AccessReason.TEMPORARY
            "not available" in reason || "unavailable" in reason -> AccessReason.UNAVAILABLE
            status == AccessStatus.LOGIN_REQUIRED -> AccessReason.LOGIN
            else -> AccessReason.UNKNOWN
        }
    }
    return AudioAccessFailure(status, category)
}

fun Throwable.audioAccessFailure(): AudioAccessFailure? {
    var current: Throwable? = this
    repeat(12) {
        val error = current ?: return null
        if (error is PoTokenFailure) return when (error) {
            is PoTokenFailure.SessionExpired -> AudioAccessFailure(AccessStatus.LOGIN_REQUIRED, AccessReason.LOGIN)
            is PoTokenFailure.GenerationFailed -> AudioAccessFailure(AccessStatus.ERROR, AccessReason.GENERATION_FAILED)
            is PoTokenFailure.TokenRejected -> AudioAccessFailure(AccessStatus.ERROR, AccessReason.TOKEN_REJECTED)
            is PoTokenFailure.RuntimeUnavailable -> AudioAccessFailure(AccessStatus.ERROR, AccessReason.RUNTIME_UNAVAILABLE)
        }
        if (error is AudioAccessException) return error.failure
        if (error is UnsupportedAudioDeliveryException)
            return AudioAccessFailure(AccessStatus.OK, AccessReason.UNSUPPORTED_TRANSPORT)
        if (error is SabrProtocolException)
            return AudioAccessFailure(AccessStatus.OK,
                if (error.denied) AccessReason.SABR_ACCESS_DENIED else AccessReason.SABR_PROTOCOL)
        if (error is WebAudioException) return when (error.stage) {
            WebFallbackStage.NO_DIRECT_AUDIO -> AudioAccessFailure(AccessStatus.OK, AccessReason.NO_DIRECT_AUDIO)
            WebFallbackStage.NO_RESPONSE -> AudioAccessFailure(AccessStatus.UNKNOWN, AccessReason.WEB_NO_RESPONSE)
            WebFallbackStage.NOT_PUBLIC -> AudioAccessFailure(AccessStatus.UNKNOWN, AccessReason.WEB_UNSUPPORTED)
            else -> AudioAccessFailure(AccessStatus.UNKNOWN, AccessReason.WEB_FAILED)
        }
        current = error.cause?.takeUnless { it === error }
    }
    return null
}

/** Preserve network retries for an absent WEB response; deterministic format failures are terminal. */
fun Throwable.hasTerminalAudioAccessFailure(): Boolean =
    audioAccessFailure()?.let { it.reason != AccessReason.WEB_NO_RESPONSE } == true
