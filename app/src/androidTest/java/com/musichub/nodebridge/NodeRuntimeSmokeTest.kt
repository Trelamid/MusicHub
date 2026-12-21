package com.musichub.nodebridge

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NodeRuntimeSmokeTest {
    @Test fun runtimeVersionAndJsonRoundTrip() = runBlocking {
        assumeTrue("Embedded runtime not enabled", NodeBridge.isEnabled)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val script = File.createTempFile("node-smoke-", ".js", context.cacheDir).apply {
            writeText("""
                bridge.on('ping', value => bridge.send('pong', value));
                bridge.send('ready', { version: process.versions.node });
            """.trimIndent())
        }
        try {
            withContext(Dispatchers.Main) {
                val bridge = NodeBridge(context)
                val ready = CompletableDeferred<String>()
                val pong = CompletableDeferred<String>()
                bridge.onMessage = { channel, json ->
                    when (channel) {
                        "ready" -> ready.complete(json)
                        "pong" -> pong.complete(json)
                        "__error" -> {
                            val failure = AssertionError("Node bridge reported a JS error")
                            ready.completeExceptionally(failure)
                            pong.completeExceptionally(failure)
                        }
                        else -> Unit
                    }
                }
                try {
                    assertTrue(bridge.start(script.absolutePath))
                    withTimeout(20_000) {
                        bridge.state.first { it == NodeBridge.State.RUNNING }
                        assertEquals("24.22.1", JSONObject(ready.await()).getString("version"))
                        bridge.postJson("ping", """{"value":42}""")
                        assertEquals(42, JSONObject(pong.await()).getInt("value"))
                    }
                } finally {
                    bridge.onMessage = null
                    bridge.stop()
                }
            }
        } finally {
            script.delete()
        }
        Unit
    }
}
