package com.musichub.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.musichub.R
import com.musichub.core.LIBRARY_SORTS
import com.musichub.core.SEARCH_SORTS
import com.musichub.core.SearchPage
import com.musichub.core.TrackSort
import com.musichub.core.sortTracks
import com.musichub.core.Track
import com.musichub.core.formatBytes
import com.musichub.core.formatTime
import com.musichub.core.nearbyPageIndices
import com.musichub.data.SavedTrack
import com.musichub.recommendations.HomeRecommendationsUi
import com.musichub.core.HomeFailure
import kotlinx.coroutines.flow.first

@Composable
fun SearchScreen(query: String, onQuery: (String) -> Unit, onSearch: () -> Unit,
                 onRetry: () -> Unit, state: SearchState, saved: Map<String, SavedTrack>, currentId: String?,
                 animatePlayback: Boolean, enabled: Boolean, order: TrackSort,
                 onSort: (TrackSort) -> Unit, onPage: (Int) -> Unit,
                 recommendations: HomeRecommendationsUi, onRefreshRecommendations: () -> Unit,
                 recommendationsVisible: Boolean, onLoadMoreRecommendations: (Boolean) -> Unit,
                 onLinkAccount: () -> Unit,
                 onPlay: (List<Track>, Int) -> Unit) {
    val focus = LocalFocusManager.current
    val submit = { focus.clearFocus(); onSearch() }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, onQuery, Modifier.weight(1f),
            placeholder = { Text("Трек или исполнитель") }, singleLine = true,
            shape = RoundedCornerShape(18.dp), leadingIcon = { HubIcon(R.drawable.ic_search, null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQuery("") }) { HubIcon(R.drawable.ic_close, "Очистить") } }
            } else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }))
        FilledIconButton(onClick = submit, enabled = query.isNotBlank(), modifier = Modifier.size(52.dp)) {
            HubIcon(R.drawable.ic_search, "Найти")
        }
    }
    if (query.isBlank()) {
        if (recommendations.linked) {
            HomeRecommendationList(recommendations, saved, currentId, animatePlayback, enabled,
                onRefreshRecommendations, recommendationsVisible, onLoadMoreRecommendations, onLinkAccount, onPlay)
        } else {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Найдите музыку или подключите рекомендации YouTube", style = MaterialTheme.typography.titleMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    recommendations.accountFailure?.let {
                        Text(homeFailureMessage(it), color = MaterialTheme.colorScheme.error,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    if (recommendations.busy) CircularProgressIndicator()
                    Button(onClick = onLinkAccount, enabled = !recommendations.busy) { Text("Подключить рекомендации YouTube") }
                }
            }
        }
        return
    }
    when (state) {
        SearchState.Initial -> EmptyState("Найдите музыку", "Введите название трека или исполнителя.", R.drawable.ic_search)
        SearchState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        SearchState.Offline -> EmptyState("Нет подключения", "Сохранённые треки доступны офлайн.", R.drawable.ic_download, onRetry)
        SearchState.Failed -> EmptyState("Ошибка поиска", "Проверьте соединение и повторите запрос.", R.drawable.ic_search, onRetry)
        SearchState.AccountRejected -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("YouTube не подтвердил вход.", style = MaterialTheme.typography.titleMedium)
                Button(onClick = onLinkAccount, enabled = !recommendations.busy) { Text("Подключить заново") }
            }
        }
        is SearchState.Results -> if (state.page.tracks.isEmpty()) {
            EmptyState("Ничего не найдено", "Попробуйте другой запрос.", R.drawable.ic_search)
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("На странице", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)
                TrackSortMenu(order, SEARCH_SORTS, search = true, onSort = onSort)
            }
            val ordered = remember(state.page.tracks, order) { sortTracks(state.page.tracks, order, { it }) }
            key(state.page.index, state.page.size, order) {
                TrackList(ordered, saved, currentId, animatePlayback, enabled, false,
                    footer = { SearchPagination(state.page, state.loading, onPage) }) { onPlay(ordered, it) }
            }
        }
    }
}

@Composable
private fun HomeRecommendationList(state: HomeRecommendationsUi, saved: Map<String, SavedTrack>,
                                   currentId: String?, animatePlayback: Boolean, enabled: Boolean,
                                   onRefresh: () -> Unit, visible: Boolean, onLoadMore: (Boolean) -> Unit,
                                   onLinkAccount: () -> Unit, onPlay: (List<Track>, Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Рекомендации YouTube", Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        TextButton(onClick = onRefresh, enabled = !state.busy) { Text("Обновить") }
    }
    when {
        state.busy && state.tracks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        state.failure != null || state.accountFailure != null -> {
            val failure = state.failure ?: state.accountFailure!!
            if (failure == com.musichub.core.HomeFailure.SESSION_REJECTED) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(homeFailureMessage(failure), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Button(onClick = onLinkAccount, enabled = !state.busy) { Text("Подключить заново") }
                    }
                }
            } else EmptyState("Видео недоступны", homeFailureMessage(failure), R.drawable.ic_search, onRefresh)
        }
        state.tracks.isEmpty() && !state.hasMore && state.moreFailure == null -> EmptyState("Нет рекомендаций", "YouTube не вернул подходящих видео.",
            R.drawable.ic_search, onRefresh)
        else -> {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            key("youtube-home", state.feedVersion) {
                val listState = rememberLazyListState()
                val count = state.tracks.size
                val canLoad = visible && state.hasMore && !state.busy && !state.loadingMore && state.moreFailure == null
                LaunchedEffect(listState, count, canLoad) {
                    if (canLoad) {
                        snapshotFlow {
                            val layout = listState.layoutInfo
                            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                            layout.totalItemsCount > 0 && last >= (count - 5).coerceAtLeast(0)
                        }.first { it }
                        onLoadMore(false)
                    }
                }
                TrackList(state.tracks, saved, currentId, animatePlayback, enabled, false,
                    listState = listState, footer = if (state.hasMore || state.loadingMore || state.moreFailure != null) {
                        { HomeContinuationFooter(state, onLoadMore, onLinkAccount) }
                    } else null) {
                    onPlay(state.tracks, it)
                }
            }
        }
    }
}

@Composable
private fun HomeContinuationFooter(state: HomeRecommendationsUi, onLoadMore: (Boolean) -> Unit,
                                   onLinkAccount: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center) {
        when {
            state.loadingMore -> CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            state.moreFailure != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(homeFailureMessage(state.moreFailure), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.moreFailure == HomeFailure.SESSION_REJECTED)
                    TextButton(onClick = onLinkAccount) { Text("Подключить заново") }
                else TextButton(onClick = { onLoadMore(true) }) { Text("Повторить") }
            }
            else -> Unit
        }
    }
}

@Composable
private fun SearchPagination(page: SearchPage, loading: Boolean, onPage: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            nearbyPageIndices(page).forEach { index ->
                FilterChip(selected = index == page.index, enabled = !loading,
                    onClick = { if (index != page.index) onPage(index) },
                    label = { Text((index + 1).toString()) }, modifier = Modifier.heightIn(min = 40.dp))
            }
        }
        val first = page.index * page.size + 1
        Text("Страница " + (page.index + 1) + " · " + first + "–" + (first + page.tracks.size - 1),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
}

@Composable
fun SavedScreen(saved: List<SavedTrack>, currentId: String?, animatePlayback: Boolean,
                enabled: Boolean, order: TrackSort, onSort: (TrackSort) -> Unit,
                onPlay: (List<Track>, Int) -> Unit) {
    val totalSize = remember(saved) { saved.sumOf { it.sizeBytes } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Surface(modifier = Modifier.weight(1f, fill = false),
            shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text("Треков: " + saved.size + " · " + formatBytes(totalSize, total = true),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        if (saved.isNotEmpty()) TrackSortMenu(order, LIBRARY_SORTS, search = false, onSort = onSort, compact = true)
    }
    if (saved.isEmpty()) EmptyState("Медиатека пуста", "Сохраните любимую музыку в плеере.", R.drawable.ic_download)
    else {
        val ordered = remember(saved, order) {
            sortTracks(saved, order, SavedTrack::track, SavedTrack::savedAt).map { it.track() }
        }
        val byId = remember(saved) { saved.associateBy { it.id } }
        key(order) {
            TrackList(ordered, byId, currentId, animatePlayback, enabled, true) { onPlay(ordered, it) }
        }
    }
}

@Composable
private fun TrackSortMenu(order: TrackSort, options: List<TrackSort>, search: Boolean,
                          onSort: (TrackSort) -> Unit, compact: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        if (compact) {
            IconButton(onClick = { expanded = true }) {
                HubIcon(R.drawable.ic_sort, "Сортировка: " + sortLabel(order, search))
            }
        } else {
            OutlinedButton(onClick = { expanded = true }) {
                HubIcon(R.drawable.ic_sort, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(sortLabel(order, search), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(sortLabel(option, search)) },
                    onClick = {
                        expanded = false
                        if (option != order) onSort(option)
                    }, trailingIcon = {
                        if (option == order) HubIcon(R.drawable.ic_check, "Выбрано",
                            tint = MaterialTheme.colorScheme.primary)
                    })
            }
        }
    }
}

private fun sortLabel(order: TrackSort, search: Boolean): String = when (order) {
    TrackSort.ORIGINAL -> if (search) "Релевантность" else "Сначала новые"
    TrackSort.DURATION_ASC -> "Длительность ↑"
    TrackSort.DURATION_DESC -> "Длительность ↓"
    TrackSort.SAVED_OLDEST -> "Сначала старые"
}

@Composable
private fun TrackList(tracks: List<Track>, saved: Map<String, SavedTrack>, currentId: String?,
                      animatePlayback: Boolean, enabled: Boolean, showSize: Boolean,
                      modifier: Modifier = Modifier.fillMaxSize(), listState: LazyListState = rememberLazyListState(),
                      footer: (@Composable () -> Unit)? = null,
                      onPlay: (Int) -> Unit) {
    LazyColumn(modifier, state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
            val local = saved[track.id]
            val active = track.id == currentId
            val scheme = MaterialTheme.colorScheme
            val shape = RoundedCornerShape(16.dp)
            Row(Modifier.fillMaxWidth().clip(shape).clickable(enabled = enabled) { onPlay(index) }
                .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(52.dp)) {
                    Artwork(track, local != null, Modifier.fillMaxSize(), corner = 12.dp, large = false)
                    if (active) Surface(
                        modifier = Modifier.align(Alignment.BottomEnd),
                        shape = RoundedCornerShape(8.dp), color = scheme.surface.copy(alpha = 0.9f)
                    ) {
                        PlaybackIndicator(animatePlayback, Modifier.padding(4.dp).size(20.dp, 14.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium,
                        color = if (active) scheme.primary else scheme.onSurface)
                    Text(track.channel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    if (!showSize && local != null) Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        HubIcon(R.drawable.ic_check, null, Modifier.size(14.dp), scheme.primary)
                        Text("Сохранено", color = scheme.primary, style = MaterialTheme.typography.labelSmall)
                    }
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(formatTime(track.durationMs), color = scheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium)
                    if (showSize && local != null) Text(formatBytes(local.sizeBytes),
                        color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (footer != null) item(key = "pagination") { footer() }
    }
}
