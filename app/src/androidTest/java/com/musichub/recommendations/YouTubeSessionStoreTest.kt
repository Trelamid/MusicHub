package com.musichub.recommendations

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class YouTubeSessionStoreTest {
    @Test fun encryptedSessionRoundTripAndUnlink() {
        val store = YouTubeSessionStore(ApplicationProvider.getApplicationContext(),
            "home-session-test-" + UUID.randomUUID())
        val secret = "LOGIN_INFO=test-fixture-only; PREF=hl=en"
        try {
            assertFalse(store.exists)
            store.write(secret)
            assertTrue(store.exists)
            assertEquals(secret, store.read())
            store.markExpired()
            assertTrue(store.expired)
            assertFalse(store.exists)
            assertTrue(store.path.exists())
            store.write(secret)
            assertFalse(store.expired)
            assertTrue(store.exists)
            assertEquals(secret, store.read())
            assertFalse(store.path.readBytes().toString(Charsets.UTF_8).contains("test-fixture-only"))
            val original = store.path.readBytes()
            store.write(secret)
            assertFalse(original.contentEquals(store.path.readBytes()))
            assertEquals(secret, store.read())
        } finally {
            store.clear()
        }
        assertFalse(store.exists)
    }
}
