package com.arflix.tv.sachs

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.edit
import com.arflix.tv.BuildConfig
import com.arflix.tv.data.edition.SHOW_CUT_CHOICES_PREF
import com.arflix.tv.data.repository.ProfileManager
import com.arflix.tv.ui.screens.player.PlaybackBufferSize
import com.arflix.tv.util.settingsDataStore
import java.net.URI

/**
 * The Sachs build's defaults, all in one place (Brian, 2026-12-06): any box, any new Google TV
 * profile, opens ARVIO and it just works, without an ARVIO Cloud sign-in or any setup.
 *
 * Each is used only where nothing was ever set: a profile's own settings, made on the box or
 * restored from ARVIO Cloud, always win (restoring writes them over these).
 *
 * The default add-ons come from the build (Gradle property or CI secret SACHS_DEFAULT_ADDON_URLS),
 * never from the repository: our AIOStreams link carries an encrypted password. Without it the
 * build behaves like upstream's.
 */
object SachsDefaults {
    /** Audio: the film's own language. ARVIO's own default already; listed so the set is complete. */
    const val AUDIO_LANGUAGE = "Auto (Original)"

    /** Subtitles: English on (the automatic choice skips commentary tracks: SubtitleSelectionPolicy). */
    const val SUBTITLE_LANGUAGE = "English"

    /** Trailers do not start by themselves on Home or a details page. */
    const val TRAILER_AUTOPLAY = false

    /** Cut choices on a film's details page. */
    const val SHOW_CUT_CHOICES = true

    /** Films and episodes read as far ahead as the box allows (per box, not per profile). */
    val VIDEO_BUFFER = PlaybackBufferSize.Maximum

    // "Skip Who's watching" stays as upstream has it (on).

    /** Add-on manifest links installed on a fresh install (none: upstream's behaviour). */
    val addonUrls: List<String> by lazy { parseAddonUrls(BuildConfig.SACHS_DEFAULT_ADDON_URLS) }

    /** Whether the public OpenSubtitles v3 add-on stays built in (upstream: always). */
    val keepOpenSubtitles: Boolean get() = BuildConfig.SACHS_KEEP_OPENSUBTITLES

    /** Links separated by commas, spaces or new lines; anything not https is ignored. */
    fun parseAddonUrls(raw: String): List<String> =
        raw.split(',', ';', ' ', '\n', '\r', '\t')
            .map { it.trim() }
            .filter { it.startsWith("https://") }
            .distinct()

    /** A stable id for a default add-on until its manifest names it. */
    fun addonId(url: String): String = "sachs-default-" + Integer.toHexString(url.hashCode())

    /** "AIOStreams" for an AIOStreams link (ARVIO keeps an aggregator's own order by that name). */
    fun addonName(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty()
        return when {
            host.contains("aiostreams", ignoreCase = true) -> "AIOStreams"
            host.isBlank() -> "Add-on"
            else -> host.substringBefore('.').replaceFirstChar { it.uppercase() }
        }
    }

    /** The per-box defaults, before anything reads them. */
    fun applyToDevice(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences("playback_buffer", Context.MODE_PRIVATE)
        if (!prefs.contains("vod")) prefs.edit().putString("vod", VIDEO_BUFFER.name).commit()
    }

    /** Fills in the profile settings [profileId] never had; never touches one that is set. */
    suspend fun applyToProfile(context: Context, profileManager: ProfileManager, profileId: String) {
        runCatching {
            context.settingsDataStore.edit { prefs ->
                val subtitle = profileManager.profileStringKeyFor(profileId, "default_subtitle")
                if (prefs[subtitle] == null) prefs[subtitle] = SUBTITLE_LANGUAGE
                val trailers = profileManager.profileBooleanKeyFor(profileId, "trailer_auto_play")
                if (prefs[trailers] == null) prefs[trailers] = TRAILER_AUTOPLAY
                val cuts = profileManager.profileBooleanKeyFor(profileId, SHOW_CUT_CHOICES_PREF)
                if (prefs[cuts] == null) prefs[cuts] = SHOW_CUT_CHOICES
            }
        }.onFailure { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            Log.w("SachsDefaults", "profile defaults not applied: ${error.message}")
        }
    }
}
