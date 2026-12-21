package com.musichub.nodebridge

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import java.io.File

/**
 * Hosts the embedded Node runtime in the isolated ":node" process. The process lives exactly as
 * long as the client is bound; stop/unbind terminates it so the next start gets a fresh Node.
 */
class NodeRuntimeService : Service() {
    private val handler = Handler(Looper.getMainLooper()) { msg -> handle(msg); true }
    private val messenger = Messenger(handler)
    private var client: Messenger? = null
    private var started = false

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return false
    }

    private fun handle(msg: Message) {
        when (msg.what) {
            Protocol.MSG_START -> {
                client = msg.replyTo
                val script = msg.data.getString(Protocol.KEY_SCRIPT)
                reply(Protocol.MSG_STARTED, arg1 = if (script != null && start(script)) 1 else 0)
            }
            Protocol.MSG_POST -> {
                val channel = msg.data.getString(Protocol.KEY_CHANNEL)
                val json = msg.data.getString(Protocol.KEY_JSON)
                if (started && channel != null && json != null) NodeNative.nativePost(channel, json)
            }
            Protocol.MSG_STOP -> shutdown()
        }
    }

    private fun start(scriptPath: String): Boolean {
        if (started || !BuildConfig.NODE_RUNTIME_EXPERIMENTAL) return false
        return runCatching {
            NodeNative.load()
            NodeNative.listener = object : NodeNative.Listener {
                override fun onMessage(channel: String, json: String) {
                    reply(Protocol.MSG_EVENT, Bundle().apply {
                        putString(Protocol.KEY_CHANNEL, channel)
                        putString(Protocol.KEY_JSON, json)
                    })
                }

                override fun onExit(code: Int) {
                    reply(Protocol.MSG_EXITED, arg1 = code)
                    handler.postDelayed({ Process.killProcess(Process.myPid()) }, EXIT_GRACE_MS)
                }
            }
            val bridge = extractBridge()
            NodeNative.nativeStart(bridge.absolutePath, scriptPath).also { started = it }
        }.onFailure { Log.e(TAG, "failed to start node", it) }.getOrDefault(false)
    }

    private fun extractBridge(): File {
        val out = File(filesDir, "nodebridge/bridge.js").apply { parentFile?.mkdirs() }
        assets.open("nodebridge/bridge.js").use { i -> out.outputStream().use { i.copyTo(it) } }
        return out
    }

    private fun shutdown() {
        if (started) NodeNative.nativePost(Protocol.CHANNEL_STOP, "null")
        // Give JS a moment to exit gracefully, then recycle the process regardless.
        handler.postDelayed({ Process.killProcess(Process.myPid()) }, if (started) STOP_GRACE_MS else 0L)
    }

    private fun reply(what: Int, data: Bundle? = null, arg1: Int = 0) {
        val m = Message.obtain(null, what, arg1, 0)
        if (data != null) m.data = data
        runCatching { client?.send(m) }
    }

    private companion object {
        const val TAG = "NodeRuntimeService"
        const val STOP_GRACE_MS = 1_500L
        const val EXIT_GRACE_MS = 200L
    }
}
