package com.musichub.core

import java.io.IOException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

const val DEFAULT_SEARCH_PAGE_SIZE = 20
val SEARCH_PAGE_SIZES = listOf(10, DEFAULT_SEARCH_PAGE_SIZE, 30, 50)

fun searchPageSize(value: Int?): Int = value?.takeIf { it in SEARCH_PAGE_SIZES } ?: DEFAULT_SEARCH_PAGE_SIZE

data class SearchBatch<C : Any>(val tracks: List<Track>, val next: C?)
data class SearchPage(val index: Int, val size: Int, val tracks: List<Track>, val hasNext: Boolean,
                      val lastIndex: Int? = null)

fun nearbyPageIndices(page: SearchPage): IntRange =
    maxOf(0, page.index - 2)..minOf(page.index + 2, page.lastIndex ?: if (page.hasNext) Int.MAX_VALUE else page.index)

/** One search session, independent of the backend. */
fun interface SearchSession {
    suspend fun page(index: Int, size: Int): SearchPage
}

/** Shared metadata, cursor and deduplication state for both synchronous and suspendable searches. */
private class SearchCache<C : Any>(private val cursorKey: (C) -> String) {
    private val tracks = ArrayList<Track>()
    private val ids = HashSet<String>()
    private val visited = HashSet<String>()
    private var initialized = false
    var cursor: C? = null
        private set

    fun requiresFetch(end: Int) = !initialized || (tracks.size < end && cursor != null)

    fun append(batch: SearchBatch<C>) {
        cursor?.let { visited.add(cursorKey(it)) }
        batch.tracks.forEach { if (ids.add(it.id)) tracks.add(it) }
        cursor = batch.next?.takeUnless { cursorKey(it) in visited }
        initialized = true
    }

    fun page(index: Int, size: Int): SearchPage {
        val actual = if (tracks.isEmpty()) 0 else minOf(index, (tracks.size - 1) / size)
        val start = actual * size
        val stop = minOf(start + size, tracks.size)
        val last = if (cursor == null) ((tracks.size - 1) / size).coerceAtLeast(0) else null
        return SearchPage(actual, size, tracks.subList(start, stop).toList(), stop < tracks.size || cursor != null, last)
    }
}

private fun pageEnd(index: Int, size: Int): Int {
    require(size in SEARCH_PAGE_SIZES && index >= 0 && index < Int.MAX_VALUE / size)
    return (index + 1) * size
}

/** A single search session. Retains metadata only; requests continuation pages on demand. */
class SearchPager<C : Any>(
    private val first: () -> SearchBatch<C>,
    private val next: (C) -> SearchBatch<C>,
    cursorKey: (C) -> String,
    private val maxRequests: Int = 12
) {
    private val cache = SearchCache(cursorKey)

    init { require(maxRequests > 0) }

    @Synchronized
    fun page(index: Int, size: Int, checkCancellation: () -> Unit = {}): SearchPage {
        val end = pageEnd(index, size)
        var requests = 0
        while (cache.requiresFetch(end)) {
            checkCancellation()
            if (requests++ >= maxRequests) throw IOException("Search continuation limit reached; retry")
            val token = cache.cursor
            val batch = if (token == null) first() else next(token)
            checkCancellation()
            cache.append(batch)
        }
        return cache.page(index, size)
    }
}

/** Uses the same page rules but permits cancellation of the underlying InnerTube HTTP request. */
class SuspendSearchPager<C : Any>(
    private val first: suspend () -> SearchBatch<C>,
    private val next: suspend (C) -> SearchBatch<C>,
    cursorKey: (C) -> String,
    private val maxRequests: Int = 12
) : SearchSession {
    private val cache = SearchCache(cursorKey)
    private val mutex = Mutex()

    init { require(maxRequests > 0) }

    override suspend fun page(index: Int, size: Int): SearchPage = mutex.withLock {
        val end = pageEnd(index, size)
        var requests = 0
        while (cache.requiresFetch(end)) {
            coroutineContext.ensureActive()
            if (requests++ >= maxRequests) throw IOException("Search continuation limit reached; retry")
            val token = cache.cursor
            val batch = if (token == null) first() else next(token)
            coroutineContext.ensureActive()
            cache.append(batch)
        }
        cache.page(index, size)
    }
}
