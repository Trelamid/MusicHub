package com.musichub.nodebridge

/** Messenger protocol between [NodeBridge] (app process) and [NodeRuntimeService] (":node"). */
internal object Protocol {
    const val MSG_START = 1   // data: script
    const val MSG_STOP = 2
    const val MSG_POST = 3    // data: channel, json

    const val MSG_STARTED = 10  // arg1: 1 ok / 0 failed
    const val MSG_EVENT = 11    // data: channel, json
    const val MSG_EXITED = 12   // arg1: exit code

    const val KEY_SCRIPT = "script"
    const val KEY_CHANNEL = "channel"
    const val KEY_JSON = "json"

    /** Reserved channel: Kotlin -> JS shutdown request handled by bridge.js. */
    const val CHANNEL_STOP = "__stop"
}
