package com.galaxyrio.gracelauncher.platform

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

/**
 * Ids of Reddit posts the user has opened, newest last, capped so the list
 * stays small. Drives the "gray out read" / "hide read" feed settings.
 */
class RedditReadStore private constructor(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val _readIds = MutableStateFlow<Set<String>>(load())
    /** Bare post ids that were opened, in the order they were opened. */
    val readIds: StateFlow<Set<String>> = _readIds.asStateFlow()

    fun markRead(id: String) {
        if (id.isBlank() || id in _readIds.value) return
        val next = (readOrder() + id).takeLast(MAX_IDS)
        preferences.edit { putString(KEY_IDS, JSONArray(next).toString()) }
        _readIds.value = next.toSet()
    }

    fun clear() {
        preferences.edit { clear() }
        _readIds.value = emptySet<String>()
    }

    private fun readOrder(): List<String> =
        _readIds.value.toList() // Set keeps insertion order for the LinkedHashSet built in load()

    private fun load(): LinkedHashSet<String> = runCatching {
        val array = JSONArray(preferences.getString(KEY_IDS, "[]"))
        LinkedHashSet(List(array.length()) { array.optString(it) }.filter { it.isNotBlank() })
    }.getOrDefault(linkedSetOf())

    companion object {
        private const val FILE_NAME = "reddit_read_posts"
        private const val KEY_IDS = "ids"
        private const val MAX_IDS = 1000

        @Volatile private var instance: RedditReadStore? = null

        fun get(context: Context): RedditReadStore = instance ?: synchronized(this) {
            instance ?: RedditReadStore(context).also { instance = it }
        }
    }
}
