package com.musichub.core

import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AudioAccessFailureTest {
    @Test fun genericUnavailableIsNotAClaimOfNetworkFailure() {
        assertEquals(AudioAccessFailure(AccessStatus.UNPLAYABLE, AccessReason.UNAVAILABLE),
            classifyAudioAccessFailure("ContentNotAvailableException", "Got error UNPLAYABLE: \"This video is not available\""))
    }

    @Test fun recognizesAppAndTemporaryFailures() {
        assertEquals(AccessReason.APP_REJECTED, classifyAudioAccessFailure("ContentNotAvailableException",
            "Got error ERROR: \"This content is not available on this app\"").reason)
        assertEquals(AccessReason.TEMPORARY, classifyAudioAccessFailure("ContentNotAvailableException",
            "Got error ERROR: \"Try again later\"").reason)
    }

    @Test fun recognizesTypedRestrictions() {
        val types = mapOf("AgeRestrictedContentException" to AccessReason.AGE,
            "PrivateContentException" to AccessReason.PRIVATE, "GeographicRestrictionException" to AccessReason.REGION,
            "YoutubeMusicPremiumContentException" to AccessReason.PREMIUM, "PaidContentException" to AccessReason.PAID,
            "SignInConfirmNotBotException" to AccessReason.BOT, "AccountTerminatedException" to AccessReason.ACCOUNT)
        types.forEach { (type, expected) -> assertEquals(expected, classifyAudioAccessFailure(type, null).reason) }
    }

    @Test fun retainsOnlyAllowlistedValues() {
        val failure = classifyAudioAccessFailure("ContentNotAvailableException",
            "Got error ERROR: \"secret https://example.test/?token=PRIVATE cookie=SECRET\"")
        assertEquals(mapOf("playability" to "ERROR", "reason" to "UNKNOWN"), failure.labels())
        assertFalse(failure.labels().toString().contains("PRIVATE"))
        assertEquals(AccessStatus.UNKNOWN, classifyAudioAccessFailure("ContentNotAvailableException", "unexpected").status)
    }

    @Test fun webFailuresRetainTheirStageAndRetryPolicy() {
        val missing = IOException("wrapper", WebAudioException(WebFallbackStage.NO_DIRECT_AUDIO))
        assertEquals(AudioAccessFailure(AccessStatus.OK, AccessReason.NO_DIRECT_AUDIO), missing.audioAccessFailure())
        kotlin.test.assertTrue(missing.hasTerminalAudioAccessFailure())
        val noResponse = WebAudioException(WebFallbackStage.NO_RESPONSE)
        assertEquals(AccessReason.WEB_NO_RESPONSE, noResponse.audioAccessFailure()?.reason)
        assertFalse(noResponse.hasTerminalAudioAccessFailure())
        assertEquals(AccessReason.WEB_UNSUPPORTED, WebAudioException(WebFallbackStage.NOT_PUBLIC).audioAccessFailure()?.reason)
    }

    @Test fun unsupportedDeliveryIsTerminalAndNotASessionFailure() {
        val error = IOException("wrapper", UnsupportedAudioDeliveryException(AudioDeliveryKind.SABR))
        assertEquals(AudioAccessFailure(AccessStatus.OK, AccessReason.UNSUPPORTED_TRANSPORT), error.audioAccessFailure())
        kotlin.test.assertTrue(error.hasTerminalAudioAccessFailure())
    }

    @Test fun wrappedErrorsDoNotMisclassifyOtherIoFailures() {
        val failure = AudioAccessFailure(AccessStatus.LOGIN_REQUIRED, AccessReason.LOGIN)
        val wrapped = IOException("wrapper", AudioAccessException(failure, IllegalStateException("private")))
        assertEquals(failure, wrapped.audioAccessFailure())
        assertNull(IOException("timeout").audioAccessFailure())
    }
}
