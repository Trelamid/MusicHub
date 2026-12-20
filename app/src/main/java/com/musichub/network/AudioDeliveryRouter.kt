package com.musichub.network

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.musichub.core.AudioDeliveryKind
import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.core.UnsupportedAudioDeliveryException
import com.musichub.diagnostics.Diagnostics
import java.io.File
import java.io.IOException

@OptIn(UnstableApi::class)
interface AudioDeliveryTransport {
    val kind: AudioDeliveryKind
    /** Schemes used by playbackSpec; file playback is handled separately by DefaultDataSource. */
    val playbackSchemes: Set<String>
    fun playbackFactory(): DataSource.Factory
    fun playbackSpec(id: String, stream: AudioStream, spec: DataSpec): DataSpec
    suspend fun transfer(id: String, stream: AudioStream, target: File, progress: AudioTransferProgress): Long
}

/** A single transport registry shared by Media3 and offline saving. */
@OptIn(UnstableApi::class)
class AudioDeliveryRouter(context: Context, transports: List<AudioDeliveryTransport>,
                          private val diagnostics: Diagnostics) {
    private val byKind = transports.associateBy { it.kind }
    private val byScheme = transports.flatMap { transport ->
        transport.playbackSchemes.map { it to transport }
    }.toMap()
    private val appContext = context.applicationContext

    init {
        require(byKind.size == transports.size) { "Duplicate audio delivery kind" }
        require(byScheme.size == transports.sumOf { it.playbackSchemes.size }) { "Duplicate playback scheme" }
    }

    private fun select(stream: AudioStream): AudioDeliveryTransport {
        val kind = stream.delivery.kind
        if (diagnostics.extendedLogs.value) diagnostics.log("audio.transport.selected",
            labels = mapOf("transport" to kind.name, "supported" to byKind.containsKey(kind).toString()))
        return byKind[kind] ?: throw UnsupportedAudioDeliveryException(kind)
    }

    fun playbackSpec(id: String, stream: AudioStream, spec: DataSpec): DataSpec =
        select(stream).playbackSpec(id, stream, spec)

    fun playbackFactory(): DataSource.Factory =
        DefaultDataSource.Factory(appContext, DataSource.Factory { RoutedDataSource(byScheme) })

    suspend fun transfer(id: String, stream: AudioStream, target: File, progress: AudioTransferProgress): Long =
        select(stream).transfer(id, stream, target, progress)

    /** The underlying Media3 implementation follows the resolved transport, not the extractor. */
    private class RoutedDataSource(private val transports: Map<String, AudioDeliveryTransport>) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var delegate: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            if (transferListener !in listeners) {
                listeners.add(transferListener)
                delegate?.addTransferListener(transferListener)
            }
        }

        override fun open(dataSpec: DataSpec): Long {
            check(delegate == null)
            val transport = transports[dataSpec.uri.scheme]
                ?: throw IOException("Unsupported playback URI scheme")
            val source = transport.playbackFactory().createDataSource()
            delegate = source
            listeners.forEach(source::addTransferListener)
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(delegate).read(buffer, offset, length)

        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()

        override fun close() {
            try { delegate?.close() } finally { delegate = null }
        }
    }
}
