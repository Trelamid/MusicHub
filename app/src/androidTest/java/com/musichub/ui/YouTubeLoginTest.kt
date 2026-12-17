package com.musichub.ui

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YouTubeLoginTest {
    @Test fun loginNavigationAllowsAllHttpsDomains() {
        assertEquals("accounts.google.com", httpsLoginHost(Uri.parse("https://accounts.google.com/signin")))
        assertEquals("gds.google.com", httpsLoginHost(Uri.parse("https://gds.google.com/")))
        assertEquals("www.google.com", httpsLoginHost(Uri.parse("https://www.google.com/")))
        assertEquals("www.youtube.com", httpsLoginHost(Uri.parse("https://www.youtube.com/")))
        assertEquals("m.youtube.com", httpsLoginHost(Uri.parse("https://m.youtube.com/")))
        assertEquals("example.com", httpsLoginHost(Uri.parse("https://example.com/")))
        assertEquals("www.youtube.com", httpsLoginHost(Uri.parse("https://www.youtube.com:8080/")))
        listOf("http://accounts.google.com/",
            "https://accounts.google.com@evil.test/", "https://evil.test@accounts.google.com/",
            "file:///test", "intent://www.youtube.com/").forEach {
            assertNull(httpsLoginHost(Uri.parse(it)))
        }
    }

    @Test fun anonymousAndMalformedCookiesCannotStartConnection() {
        assertNull(webLoginSession(null))
        assertNull(webLoginSession("VISITOR_INFO1_LIVE=fixture"))
        assertNull(webLoginSession("LOGIN_INFO=fixture"))
        assertNull(webLoginSession("SAPISID=fixture; SAPISID=duplicate"))
        assertNull(webLoginSession("SAPISID=bad\nvalue"))
        assertEquals("SAPISID=fixture; LOGIN_INFO=fixture", webLoginSession("SAPISID=fixture; LOGIN_INFO=fixture"))
        assertEquals("__Secure-3PAPISID=fixture", webLoginSession("__Secure-3PAPISID=fixture"))
    }
}
