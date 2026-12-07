package com.arflix.tv.data.edition

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.arflix.tv.data.repository.ProfileManager
import com.arflix.tv.util.settingsDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.first

/** Profile preference (boolean, default on): offer a film's cuts on its details page. Synced to the cloud. */
const val SHOW_CUT_CHOICES_PREF = "show_cut_choices"

/**
 * Profile preference (JSON, see [EditionChoiceStore]): each film's remembered version. Kept on the
 * box, not synced: it changes on every play, and a cloud restore of an older copy would undo it.
 */
const val EDITION_CHOICES_PREF = "edition_choices"

/** A version of one film, as remembered: its [EditionVersion.key] and runtime. */
data class EditionChoice(val key: String, val runtimeMinutes: Int? = null) {
    companion object {
        fun of(version: EditionVersion) = EditionChoice(version.key, version.runtimeMinutes)
    }
}

/**
 * Per profile and film (TMDB id): [picked], the version chosen for the next play, and
 * [watched], the version the saved position belongs to (recorded once a source has really
 * played). Continue Watching and a resume play [picked], which a real playback sets to what was
 * watched; a resume in another version maps the position from [watched].
 */
data class EditionMemory(val picked: EditionChoice? = null, val watched: EditionChoice? = null)

/**
 * Reads and writes the cut choices in the profile's settings (the switch syncs with ARVIO Cloud
 * like the other playback settings; the per-film memory stays on the box). Built by the view
 * models that need it rather than injected, so their hand-built test instances stay as they are.
 *
 * Everything written is also kept in memory for the whole app ([cached]): a pick on the details
 * page must be there when the player autoplays a moment later from the prefetched sources,
 * before any disk read could finish.
 */
class EditionChoiceStore(
    private val context: Context,
    private val profileManager: ProfileManager,
) {
    private val gson = Gson()
    private val type = object : TypeToken<Map<String, EditionMemory>>() {}.type

    suspend fun isEnabled(): Boolean = runCatching {
        context.settingsDataStore.data.first()[profileManager.profileBooleanKey(SHOW_CUT_CHOICES_PREF)] ?: true
    }.getOrDefault(true)

    suspend fun memory(mediaId: Int): EditionMemory? {
        val profileId = profileManager.getProfileIdSync()
        cache[cacheKey(profileId, mediaId)]?.let { return it }
        return runCatching {
            decode(context.settingsDataStore.data.first()[profileManager.profileStringKeyFor(profileId, EDITION_CHOICES_PREF)])[mediaId.toString()]
        }.onFailure { Log.w(TAG, "read failed: ${it.message}") }.getOrNull()
    }

    /** What this app run already knows for the film, without reading the disk. */
    fun cached(mediaId: Int): EditionMemory? = cache[cacheKey(profileManager.getProfileIdSync(), mediaId)]

    /** The version chosen on the details page. */
    suspend fun pick(mediaId: Int, choice: EditionChoice) = update(profileManager.getProfileIdSync(), mediaId) {
        it.copy(picked = choice)
    }

    /** The version a source of which has really played: what the saved position belongs to. */
    suspend fun recordWatched(profileId: String, mediaId: Int, choice: EditionChoice) = update(profileId, mediaId) {
        EditionMemory(picked = choice, watched = choice)
    }

    private suspend fun update(profileId: String, mediaId: Int, change: (EditionMemory) -> EditionMemory) {
        if (mediaId <= 0) return
        // At once in memory (from what is known so far), then merged with the stored copy.
        val memoryKey = cacheKey(profileId, mediaId)
        cache[memoryKey] = change(cache[memoryKey] ?: EditionMemory())
        runCatching {
            val prefKey = profileManager.profileStringKeyFor(profileId, EDITION_CHOICES_PREF)
            context.settingsDataStore.edit { prefs ->
                val all = decode(prefs[prefKey]).toMutableMap()
                val id = mediaId.toString()
                // Re-inserted last, so the oldest titles are the ones dropped past the limit.
                val updated = change(all.remove(id) ?: EditionMemory())
                all[id] = updated
                cache[memoryKey] = updated
                prefs[prefKey] = gson.toJson(all.entries.toList().takeLast(MAX_TITLES).associate { it.key to it.value })
            }
        }.onFailure { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            Log.w(TAG, "write failed: ${error.message}")
        }
    }

    private fun decode(raw: String?): Map<String, EditionMemory> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { gson.fromJson<Map<String, EditionMemory>>(raw, type) }.getOrNull().orEmpty()
    }

    private companion object {
        const val TAG = "EditionChoices"
        const val MAX_TITLES = 400
        val cache = java.util.concurrent.ConcurrentHashMap<String, EditionMemory>()
        fun cacheKey(profileId: String, mediaId: Int) = "$profileId:$mediaId"
    }
}
