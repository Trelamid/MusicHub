package com.musichub.nodebridge

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * EXPERIMENTAL embedded Node.js (nodejs-mobile, arm64-v8a). Disabled unless built with
 * `-Pmusichub.nodeRuntime=true` ([isEnabled]). Main-thread API; messages are JSON strings.
 */
class NodeBridge(context: Context) {
    enum class State { STOPPED, STARTING, RUNNING }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State.STOPPED)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Called on the main thread for every `bridge.send(channel, obj)` from JS. */
    @Volatile
    var onMessage: ((channel: String, json: String) -> Unit)? = null

    private var service: Messenger? = null
    private var bound = false
    private var scriptPath: String? = null
    private var restartScript: String? = null
    private val outbox = ArrayDeque<Pair<String, String>>()

    private val inbound = Messenger(Handler(Looper.getMainLooper()) { msg -> onReply(msg); true })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = Messenger(binder)
            val script = scriptPath ?: return
            service?.send(Message.obtain(null, Protocol.MSG_START).apply {
                replyTo = inbound
                data = Bundle().apply { putString(Protocol.KEY_SCRIPT, script) }
            })
        }

        override fun onServiceDisconnected(name: ComponentName) = onProcessGone()
        override fun onBindingDied(name: ComponentName) = onProcessGone()
    }

    /** Starts Node running [scriptPath] (absolute path readable by this app). */
    fun start(scriptPath: String): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper()) { "NodeBridge must be used on the main thread" }
        if (!isEnabled || _state.value != State.STOPPED || bound) return false
        this.scriptPath = scriptPath
        _state.value = State.STARTING
        bound = appContext.bindService(
            Intent(appContext, NodeRuntimeService::class.java), connection, Context.BIND_AUTO_CREATE,
        )
        if (!bound) _state.value = State.STOPPED
        return bound
    }

    /** Asks JS to exit and recycles the ":node" process. */
    fun stop() {
        if (!bound) return
        runCatching { service?.send(Message.obtain(null, Protocol.MSG_STOP)) }
        // If the process never answers, unbinding still lets the system reclaim it.
        main.postDelayed({ if (bound) onProcessGone() }, STOP_TIMEOUT_MS)
    }

    /** stop() then start() with the same script once the old process is gone. */
    fun restart() {
        val script = scriptPath ?: return
        if (!bound) { start(script); return }
        restartScript = script
        stop()
    }

    /** Delivers [json] to JS handlers registered with `bridge.on(channel, cb)`. */
    fun postJson(channel: String, json: String) {
        when (_state.value) {
            State.RUNNING -> service?.send(Message.obtain(null, Protocol.MSG_POST).apply {
                data = Bundle().apply {
                    putString(Protocol.KEY_CHANNEL, channel)
                    putString(Protocol.KEY_JSON, json)
                }
            })
            State.STARTING -> outbox.addLast(channel to json) // flushed when Node reports started
            State.STOPPED -> Unit
        }
    }

    private fun onReply(msg: Message) {
        when (msg.what) {
            Protocol.MSG_STARTED ->
                if (msg.arg1 == 1) {
                    _state.value = State.RUNNING
                    while (outbox.isNotEmpty()) outbox.removeFirst().let { (c, j) -> postJson(c, j) }
                } else {
                    onProcessGone()
                }
            Protocol.MSG_EVENT -> {
                val c = msg.data.getString(Protocol.KEY_CHANNEL) ?: return
                val j = msg.data.getString(Protocol.KEY_JSON) ?: return
                onMessage?.invoke(c, j)
            }
            Protocol.MSG_EXITED -> onProcessGone()
        }
    }

    private fun onProcessGone() {
        if (bound) {
            runCatching { appContext.unbindService(connection) }
            bound = false
        }
        service = null
        outbox.clear()
        _state.value = State.STOPPED
        restartScript?.let { restartScript = null; main.post { start(it) } }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 3_000L

        /** True only for builds made with -Pmusichub.nodeRuntime=true. */
        val isEnabled: Boolean get() = BuildConfig.NODE_RUNTIME_EXPERIMENTAL
    }
}
