// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.lookup

import android.app.Application
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ichi2.anki.common.preferences.sharedPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import timber.log.Timber

internal data class LookupUi(
    val query: String,
    val recent: List<String>,
    val entries: List<LookupEntry> = emptyList(),
    val selectedId: String? = null,
    val saved: Map<String, LookupSaveResult> = emptyMap(),
    val saving: Set<String> = emptySet(),
    val failedSave: String? = null,
    val searching: Boolean = false,
    val failedSearch: Boolean = false,
)

internal class LookupViewModel(
    application: Application,
    private val state: SavedStateHandle,
) : AndroidViewModel(application) {
    private val dictionary = LookupDictionary(application)
    private val prefs = application.sharedPrefs()
    private val mutableUi = MutableStateFlow(LookupUi(state[QUERY] ?: "", readRecent()))
    val ui = mutableUi.asStateFlow()
    private var searchJob: Job? = null
    private var savedJob: Job? = null

    init {
        search(ui.value.query, immediately = true, restoreSelection = true)
    }

    fun changeQuery(query: String) {
        if (query != ui.value.query) search(query)
    }

    fun searchNow() {
        val query = ui.value.query.trim()
        if (query.isNotEmpty()) {
            remember(query)
            search(query, immediately = true, restoreSelection = true)
        }
    }

    fun select(entry: LookupEntry) {
        state[SELECTED] = entry.id
        mutableUi.update { it.copy(selectedId = entry.id, failedSave = null) }
        remember(entry.word)
    }

    fun useRecent(word: String) {
        remember(word)
        search(word, immediately = true)
    }

    fun refreshSaved() {
        val entries = ui.value.entries
        savedJob?.cancel()
        if (entries.isEmpty()) return
        savedJob =
            viewModelScope.launch {
                try {
                    val saved = LookupLibrary.saved(entries)
                    mutableUi.update { if (it.entries === entries) it.copy(saved = saved) else it }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.w(error, "Could not read the saved vocabulary")
                }
            }
    }

    fun save(entry: LookupEntry) {
        if (entry.id in ui.value.saving || entry.id in ui.value.saved) return
        mutableUi.update { it.copy(saving = it.saving + entry.id, failedSave = null) }
        remember(entry.word)
        viewModelScope.launch {
            try {
                val saved = LookupLibrary.save(entry)
                savedJob?.cancel()
                mutableUi.update { current ->
                    if (entry in current.entries) current.copy(saved = current.saved + (entry.id to saved)) else current
                }
                refreshSaved()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Could not save a lookup card")
                mutableUi.update { it.copy(failedSave = entry.id) }
            } finally {
                mutableUi.update { it.copy(saving = it.saving - entry.id) }
            }
        }
    }

    private fun search(
        query: String,
        immediately: Boolean = false,
        restoreSelection: Boolean = false,
    ) {
        searchJob?.cancel()
        savedJob?.cancel()
        state[QUERY] = query
        val selected = state.get<String>(SELECTED).takeIf { restoreSelection }
        if (!restoreSelection) state.remove<String>(SELECTED)
        mutableUi.update {
            it.copy(
                query = query,
                entries = emptyList(),
                selectedId = selected,
                saved = emptyMap(),
                failedSearch = false,
                searching = query.isNotBlank(),
            )
        }
        if (query.isBlank()) return
        searchJob =
            viewModelScope.launch {
                try {
                    if (!immediately) delay(160)
                    val entries = dictionary.search(query)
                    mutableUi.update { it.copy(entries = entries, searching = false) }
                    refreshSaved()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.w(error, "Could not open the offline dictionary")
                    mutableUi.update { it.copy(failedSearch = true, searching = false) }
                }
            }
    }

    private fun remember(word: String) {
        val key = lookupKey(word)
        if (key.isBlank()) return
        val recent = (listOf(word) + ui.value.recent.filter { lookupKey(it) != key }).take(8)
        prefs.edit { putString(RECENT, JSONArray(recent).toString()) }
        mutableUi.update { it.copy(recent = recent) }
    }

    private fun readRecent(): List<String> {
        val json = prefs.getString(RECENT, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            List(minOf(array.length(), 8)) { array.getString(it) }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val QUERY = "lookup.query"
        const val SELECTED = "lookup.selectedEntry"
        const val RECENT = "lookup.recent"
    }
}
