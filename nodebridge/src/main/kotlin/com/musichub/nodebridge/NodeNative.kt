package com.musichub.nodebridge

/**
 * JNI surface of libmusichub_nodebridge. Only ever touched inside the ":node" process.
 * node::Start() is once-per-process; restart means recycling that process (see [NodeRuntimeService]).
 */
internal object NodeNative {
    internal interface Listener {
        fun onMessage(channel: String, json: String)
        fun onExit(code: Int)
    }

    @Volatile
    var listener: Listener? = null

    fun load() {
        System.loadLibrary("node")
        System.loadLibrary("musichub_nodebridge")
    }

    /** Starts Node on its own thread with `--require bridgePath scriptPath`. */
    @JvmStatic
    external fun nativeStart(bridgePath: String, scriptPath: String): Boolean

    /** Queues a message for JS; safe from any thread, buffered until JS registers a receiver. */
    @JvmStatic
    external fun nativePost(channel: String, json: String): Boolean

    // Called from native code (see JNI_OnLoad).
    @JvmStatic
    fun onMessageFromJs(channel: String, json: String) {
        listener?.onMessage(channel, json)
    }

    @JvmStatic
    fun onNodeExit(code: Int) {
        listener?.onExit(code)
    }
}
