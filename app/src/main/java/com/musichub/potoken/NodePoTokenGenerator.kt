package com.musichub.potoken

import android.content.Context
import android.os.Looper
import com.musichub.core.PoToken
import com.musichub.core.PoTokenBinding
import com.musichub.core.PoTokenBindingKind
import com.musichub.core.PoTokenFailure
import com.musichub.core.PoTokenGenerator
import com.musichub.core.PoTokenRequest
import com.musichub.core.PoTokenResult
import com.musichub.nodebridge.NodeBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/** Owns one bridge instance. No generator code or external token service is bundled. */
internal class NodePoTokenGenerator(
    context: Context,
    private val timeoutMs: Long = 20_000L,
    private val bundleAsset: String = BUNDLE_ASSET
) : PoTokenGenerator {
    private val appContext = context.applicationContext
    // Access only on Main. The resolver is synchronous and runs on a worker thread.
    private var node: NodeBridge? = null
    private var ready = false
    // Access only while holding the generator monitor.
    private var extracted = false

    @Synchronized
    override fun generate(request: PoTokenRequest): PoTokenResult {
        if (Looper.myLooper() == Looper.getMainLooper() || !NodeBridge.isEnabled)
            return failure(PoTokenFailure.RuntimeUnavailable())
        val script = try {
            // Check the packaged asset on every invocation, not a leftover extracted file.
            appContext.assets.open(bundleAsset).use { input ->
                val file = File(appContext.noBackupFilesDir, "potoken/generator.bundle.js")
                if (!extracted || !file.isFile) {
                    file.parentFile?.mkdirs()
                    file.outputStream().use { input.copyTo(it) }
                    extracted = true
                }
                file
            }
        } catch (_: FileNotFoundException) {
            return failure(PoTokenFailure.RuntimeUnavailable())
        } catch (_: Exception) {
            return failure(PoTokenFailure.RuntimeUnavailable())
        }
        return try {
            runBlocking {
                withContext(Dispatchers.Main.immediate) {
                    val bridge = node ?: NodeBridge(appContext).also { node = it }
                    if (bridge.state.value == NodeBridge.State.STOPPED) ready = false
                    if (!ready && !start(bridge, script)) {
                        return@withContext failure(PoTokenFailure.RuntimeUnavailable())
                    }
                    exchange(bridge, request)
                }
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failure(PoTokenFailure.GenerationFailed())
        }
    }

    private suspend fun start(bridge: NodeBridge, script: File): Boolean {
        val signal = CompletableDeferred<Boolean>()
        bridge.onMessage = { channel, json ->
            if (channel == READY_CHANNEL) {
                signal.complete(runCatching { JSONObject(json).getInt("version") == 1 }.getOrDefault(false))
            }
        }
        try {
            if (bridge.state.value != NodeBridge.State.STOPPED || !bridge.start(script.absolutePath)) return false
            ready = withTimeoutOrNull(timeoutMs) {
                awaitOrStopped(bridge, signal, false) &&
                    bridge.state.first { it != NodeBridge.State.STARTING } == NodeBridge.State.RUNNING
            } == true
            if (!ready) bridge.stop()
            return ready
        } finally {
            bridge.onMessage = null
        }
    }

    private suspend fun exchange(bridge: NodeBridge, request: PoTokenRequest): PoTokenResult {
        if (bridge.state.value != NodeBridge.State.RUNNING) {
            ready = false
            return failure(PoTokenFailure.RuntimeUnavailable())
        }
        val id = UUID.randomUUID().toString()
        val answer = CompletableDeferred<PoTokenResult>()
        bridge.onMessage = { channel, json ->
            if (channel == RESPONSE_CHANNEL && json.length <= 64 * 1024) {
                val message = runCatching { JSONObject(json) }.getOrNull()
                if (message != null && message.optString("requestId") == id) {
                    answer.complete(decode(message))
                }
            }
        }
        try {
            bridge.postJson(REQUEST_CHANNEL, JSONObject().apply {
                put("version", 1)
                put("requestId", id)
                put("videoId", request.videoId)
                put("contentBinding", request.contentBinding)
                put("binding", JSONObject().apply {
                    put("kind", request.binding.kind.name)
                    put("value", request.binding.value)
                })
                put("visitorData", request.visitorData)
                put("dataSyncId", request.dataSyncId ?: JSONObject.NULL)
                put("session", JSONObject().apply {
                    put("clientVersion", request.clientVersion)
                    put("authUser", request.authUser)
                })
            }.toString())
            return withTimeoutOrNull(timeoutMs) {
                awaitOrStopped(bridge, answer, failure(PoTokenFailure.RuntimeUnavailable()))
            } ?: failure(PoTokenFailure.GenerationFailed())
        } finally {
            bridge.onMessage = null
        }
    }

    private suspend fun <T> awaitOrStopped(bridge: NodeBridge, reply: CompletableDeferred<T>, stopped: T): T =
        coroutineScope {
            val exit = async { bridge.state.first { it == NodeBridge.State.STOPPED }; stopped }
            try {
                select<T> { reply.onAwait { it }; exit.onAwait { it } }
            } finally { exit.cancel() }
        }

    private fun decode(message: JSONObject): PoTokenResult = try {
        if (message.opt("version") != 1 || message.opt("ok") !is Boolean)
            failure(PoTokenFailure.GenerationFailed())
        else if (!message.getBoolean("ok")) failure(when (message.getJSONObject("error").getString("code")) {
            "SESSION_EXPIRED" -> PoTokenFailure.SessionExpired()
            "TOKEN_REJECTED" -> PoTokenFailure.TokenRejected()
            "RUNTIME_UNAVAILABLE" -> PoTokenFailure.RuntimeUnavailable()
            else -> PoTokenFailure.GenerationFailed()
        })
        else {
            val binding = message.getJSONObject("binding")
            val expiry = if (message.has("expiresAt")) message.getLong("expiresAt")
                else Math.addExact(System.currentTimeMillis() / 1000, message.getLong("ttl"))
            PoTokenResult.Success(PoToken(requireNotNull(message.opt("poToken") as? String),
                PoTokenBinding(PoTokenBindingKind.valueOf(binding.getString("kind")),
                    requireNotNull(binding.opt("value") as? String)),
                expiry))
        }
    } catch (_: Exception) {
        failure(PoTokenFailure.GenerationFailed())
    }

    private fun failure(error: PoTokenFailure): PoTokenResult = PoTokenResult.Failure(error)

    companion object {
        const val BUNDLE_ASSET = "potoken/generator.bundle.js"
        private const val READY_CHANNEL = "potoken.ready"
        private const val REQUEST_CHANNEL = "potoken.generate"
        private const val RESPONSE_CHANNEL = "potoken.result"
    }
}
