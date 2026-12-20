package com.musichub.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.musichub.core.DEFAULT_SEARCH_PAGE_SIZE
import com.musichub.core.LIBRARY_SORTS
import com.musichub.core.SEARCH_SORTS
import com.musichub.core.TrackSort
import com.musichub.core.trackSort
import com.musichub.core.searchPageSize
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class AppTheme { DARK, LIGHT, SYSTEM }
data class AppSettings(
    val theme: AppTheme = AppTheme.DARK,
    val autoSave: Boolean = false,
    val searchPageSize: Int = DEFAULT_SEARCH_PAGE_SIZE,
    val searchSort: TrackSort = TrackSort.ORIGINAL,
    val librarySort: TrackSort = TrackSort.ORIGINAL,
    val disablePersonalizedRequests: Boolean = false
)

private val Context.settingsData by preferencesDataStore("settings")

class SettingsStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsData)
    private val themeKey = stringPreferencesKey("theme")
    private val autoSaveKey = booleanPreferencesKey("auto_save")
    private val pageSizeKey = intPreferencesKey("search_page_size")
    private val searchSortKey = stringPreferencesKey("search_sort")
    private val librarySortKey = stringPreferencesKey("library_sort")
    private val disablePersonalizedRequestsKey = booleanPreferencesKey("disable_personalized_requests")
    val values = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { preferences ->
            val theme = AppTheme.entries.firstOrNull { it.name == preferences[themeKey] } ?: AppTheme.DARK
            AppSettings(theme, preferences[autoSaveKey] ?: false, searchPageSize(preferences[pageSizeKey]),
                trackSort(preferences[searchSortKey], SEARCH_SORTS),
                trackSort(preferences[librarySortKey], LIBRARY_SORTS),
                preferences[disablePersonalizedRequestsKey] ?: false)
        }

    suspend fun setTheme(theme: AppTheme) {
        store.edit { it[themeKey] = theme.name }
    }

    suspend fun setAutoSave(enabled: Boolean) {
        store.edit { it[autoSaveKey] = enabled }
    }

    suspend fun setSearchPageSize(size: Int) {
        store.edit { it[pageSizeKey] = searchPageSize(size) }
    }

    suspend fun setSearchSort(order: TrackSort) {
        store.edit { it[searchSortKey] = trackSort(order.name, SEARCH_SORTS).name }
    }

    suspend fun setLibrarySort(order: TrackSort) {
        store.edit { it[librarySortKey] = trackSort(order.name, LIBRARY_SORTS).name }
    }

    suspend fun setDisablePersonalizedRequests(disabled: Boolean) {
        store.edit { it[disablePersonalizedRequestsKey] = disabled }
    }
}
