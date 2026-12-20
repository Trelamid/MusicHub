package com.musichub.download

import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.network.AudioDeliveryRouter
import com.musichub.network.AudioPriority
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** Serialize downloads and preserve playback priority independently of the delivery protocol. */
class AudioDownloadEngine(private val delivery: AudioDeliveryRouter, private val priority: AudioPriority) {
    private val mutex = Mutex()

    suspend fun transfer(id: String, source: AudioStream, target: File,
                         progress: AudioTransferProgress): Long = mutex.withLock {
        priority.downloading(true)
        try {
            delivery.transfer(id, source, target, progress)
        } finally { priority.downloading(false) }
    }
}
