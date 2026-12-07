package com.arflix.tv.ui.screens.player

import android.content.Context
import android.util.Log
import com.arflix.tv.data.edition.EditionChoice
import com.arflix.tv.data.edition.EditionChoiceStore
import com.arflix.tv.data.edition.EditionMemory
import com.arflix.tv.data.edition.EditionVersion
import com.arflix.tv.data.edition.SceneMatcher
import com.arflix.tv.data.edition.StreamEditions
import com.arflix.tv.data.model.MediaType
import com.arflix.tv.data.model.StreamSource
import com.arflix.tv.data.model.Subtitle
import com.arflix.tv.data.repository.ProfileManager
import com.arflix.tv.data.repository.StreamRepository
import com.arflix.tv.ui.screens.player.subtitles.SubtitleSyncMatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * The player's side of cut choices, for films (never episodes):
 *  - autoplay ranks only the copies of the version picked for the film ([narrow]);
 *  - the version a source of which has really played is remembered ([recordWatched]), so
 *    Continue Watching resumes in it;
 *  - moving to another version (a resume after picking another one on the details page, or a
 *    pick in the Sources panel while watching) keeps the viewer at the same scene ([mapPosition]),
 *    since each cut has its own timeline.
 * Off entirely when the profile switched "Show cut choices" off.
 */
internal class EditionPlayback(
    context: Context,
    private val profileManager: ProfileManager,
    private val streamRepository: StreamRepository,
) {
    private val store = EditionChoiceStore(context, profileManager)

    var enabled = false
        private set
    var memory: EditionMemory? = null
        private set
    private var mediaId = 0

    /** How [mapPosition] placed the new position, for the log and the on-screen note. */
    enum class Rung { SUBTITLES, PROPORTIONAL }

    data class MappedPosition(val positionMs: Long, val rung: Rung)

    /**
     * As a title loads: first what this app run already knows (a pick made on the details page a
     * moment ago, before autoplay can start from the prefetched sources), then the profile's
     * switch and the stored memory.
     */
    fun preload(mediaType: MediaType, mediaId: Int) {
        this.mediaId = mediaId
        enabled = mediaType == MediaType.MOVIE && mediaId > 0
        memory = if (enabled) store.cached(mediaId) else null
    }

    suspend fun load(mediaType: MediaType, mediaId: Int) {
        if (this.mediaId != mediaId) preload(mediaType, mediaId)
        enabled = mediaType == MediaType.MOVIE && mediaId > 0 && store.isEnabled()
        memory = if (enabled) store.memory(mediaId) else null
    }

    fun editionsOf(streams: List<StreamSource>, runtimeMinutes: Int?): StreamEditions =
        if (enabled) StreamEditions.of(streams, runtimeMinutes) else StreamEditions.EMPTY

    /**
     * The copies of the picked version among [ranked] (autoplay's candidates, best first), in the
     * same order; all of [ranked] when nothing was picked or no copy of it is there, so autoplay
     * never stalls on a version that has gone.
     */
    fun narrow(ranked: List<StreamSource>, all: List<StreamSource>, runtimeMinutes: () -> Int?): List<StreamSource> {
        val picked = memory?.picked ?: return ranked
        val editions = editionsOf(all, runtimeMinutes())
        val version = editions.find(picked) ?: return ranked
        val copies = editions.streamsOf(version)
        return ranked.filter { candidate -> copies.any { it === candidate } }.ifEmpty { ranked }
    }

    /** A move between versions: the position is in [from] (a copy of which is [fromStream]), playback goes to [to]. */
    data class Move(val from: EditionVersion, val to: EditionVersion, val fromStream: StreamSource)

    /** When a resume will play another version than the one the saved position belongs to. */
    fun resumeMove(selected: StreamSource, all: List<StreamSource>, runtimeMinutes: () -> Int?): Move? {
        val watched = memory?.watched ?: return null
        val editions = editionsOf(all, runtimeMinutes())
        if (!editions.hasChoice) return null
        val from = editions.find(watched) ?: return null
        val to = editions.versionOf(selected) ?: return null
        val fromStream = editions.streamsOf(from).firstOrNull() ?: return null
        return if (from.key == to.key) null else Move(from, to, fromStream)
    }

    /** When a pick in the Sources panel moves from the playing version to another. */
    fun switchMove(playing: StreamSource, picked: StreamSource, all: List<StreamSource>, runtimeMinutes: () -> Int?): Move? {
        if (!enabled) return null
        val editions = editionsOf(all, runtimeMinutes())
        if (!editions.hasChoice) return null
        val from = editions.versionOf(playing) ?: return null
        val to = editions.versionOf(picked) ?: return null
        return if (from.key == to.key) null else Move(from, to, playing)
    }

    /** Remembers the version of [stream], which has really played, as this film's. */
    suspend fun recordWatched(stream: StreamSource, all: List<StreamSource>, runtimeMinutes: Int?) {
        if (!enabled) return
        val editions = editionsOf(all, runtimeMinutes)
        if (!editions.hasChoice) return
        val version = editions.versionOf(stream) ?: return
        val choice = EditionChoice.of(version)
        if (memory?.watched == choice && memory?.picked == choice) return
        memory = EditionMemory(picked = choice, watched = choice)
        store.recordWatched(profileManager.getProfileIdSync(), mediaId, choice)
    }

    /** A version picked in the player: what the next play of this film starts in. */
    suspend fun pick(version: EditionVersion) {
        if (!enabled) return
        val choice = EditionChoice.of(version)
        memory = (memory ?: EditionMemory()).copy(picked = choice)
        store.pick(mediaId, choice)
    }

    /**
     * Where [positionMs] in version [from] (played from [fromStream]) is in version [to]
     * (to be played from [toStream]). The ladder, first rung that works:
     *  a) subtitles: the lines around the position, found in a subtitle of the other cut
     *     ([SceneMatcher]): the same scene;
     *  b) proportional: position / runtime x the other runtime: approximate.
     */
    suspend fun mapPosition(
        imdbId: String?,
        fromStream: StreamSource,
        toStream: StreamSource,
        from: EditionVersion?,
        to: EditionVersion?,
        positionMs: Long,
        fromDurationMs: Long?,
        currentSubtitles: List<Subtitle>,
        selectedSubtitle: Subtitle?,
    ): MappedPosition {
        val fromRuntimeMs = fromDurationMs?.takeIf { it > 0 } ?: from?.runtimeMinutes?.let { it * 60_000L }
        val toRuntimeMs = to?.runtimeMinutes?.let { it * 60_000L }
        val proportional = if (fromRuntimeMs != null && toRuntimeMs != null && fromRuntimeMs > 0) {
            (positionMs.toDouble() / fromRuntimeMs * toRuntimeMs).toLong()
        } else positionMs
        val bySubtitles = withTimeoutOrNull(SUBTITLE_RUNG_BUDGET_MS) {
            runCatching {
                matchBySubtitles(imdbId, fromStream, toStream, positionMs, proportional, fromRuntimeMs, toRuntimeMs, currentSubtitles, selectedSubtitle)
            }.onFailure { error ->
                if (error is kotlinx.coroutines.CancellationException) throw error
                Log.w(TAG, "subtitle rung failed: ${error.message}")
            }.getOrNull()
        }
        return if (bySubtitles != null) MappedPosition(bySubtitles, Rung.SUBTITLES)
        else MappedPosition(proportional, Rung.PROPORTIONAL)
    }

    private suspend fun matchBySubtitles(
        imdbId: String?,
        fromStream: StreamSource,
        toStream: StreamSource,
        positionMs: Long,
        expectedMs: Long,
        fromRuntimeMs: Long?,
        toRuntimeMs: Long?,
        currentSubtitles: List<Subtitle>,
        selectedSubtitle: Subtitle?,
    ): Long? = coroutineScope {
        if (imdbId.isNullOrBlank()) return@coroutineScope null
        // The other cut's subtitles, as ARVIO fetches them for any file (OpenSubtitles matches by
        // file name and hash), fetched while this cut's are read.
        val targetList = async {
            streamRepository.fetchSubtitlesForSelectedStream(
                MediaType.MOVIE, imdbId, null, null, toStream, softDeadlineMs = 3_000L
            )
        }
        // Nothing playing yet (a resume): this cut's subtitles are fetched for a copy of it too.
        val sourceCandidates = textSubtitles(listOfNotNull(selectedSubtitle) + currentSubtitles.ifEmpty {
            streamRepository.fetchSubtitlesForSelectedStream(MediaType.MOVIE, imdbId, null, null, fromStream, softDeadlineMs = 3_000L)
        })
        val language = (selectedSubtitle?.takeIf { !it.isEmbedded && it.url.isNotBlank() } ?: sourceCandidates.firstOrNull())?.lang
            ?: return@coroutineScope null
        // The subtitle on screen is in step with this cut by definition; others must fit its length.
        val sourceCues = sourceCandidates.filter { it.lang == language }.take(MAX_CANDIDATES)
            .mapIndexed { index, subtitle -> subtitle to (index == 0 && subtitle == selectedSubtitle) }
            .firstNotNullOfOrNull { (subtitle, onScreen) ->
                loadCues(subtitle).takeIf { cues -> cues.isNotEmpty() && (onScreen || fits(cues, fromRuntimeMs)) }
            } ?: return@coroutineScope null
        val targetCandidates = textSubtitles(targetList.await()).filter { it.lang == language }.take(MAX_CANDIDATES)
        for (subtitle in targetCandidates) {
            val cues = loadCues(subtitle)
            // A subtitle as long as the other cut is written for it; one as long as this cut is not.
            if (cues.isEmpty() || !fits(cues, toRuntimeMs)) continue
            SceneMatcher.map(sourceCues, cues, positionMs, expectedMs)?.let { return@coroutineScope it.targetPositionMs }
        }
        null
    }

    private fun textSubtitles(subtitles: List<Subtitle>) =
        subtitles.filter { !it.isEmbedded && (it.url.startsWith("http") || it.url.startsWith("file:")) }.distinctBy { it.url }

    private suspend fun loadCues(subtitle: Subtitle): List<SceneMatcher.Cue> =
        SubtitleSyncMatcher.loadCues(subtitle.url, subtitle.lang).map { SceneMatcher.Cue(it.startMs, it.endMs, it.text) }

    // The last line ends before the film does, and not long before (credits run a few minutes).
    private fun fits(cues: List<SceneMatcher.Cue>, runtimeMs: Long?): Boolean {
        runtimeMs ?: return true
        val last = cues.maxOf { it.endMs }
        return last <= runtimeMs + FIT_SLACK_MS && abs(runtimeMs - last) <= runtimeMs * FIT_SHARE
    }

    private companion object {
        const val TAG = "EditionPlayback"
        const val SUBTITLE_RUNG_BUDGET_MS = 8_000L
        const val MAX_CANDIDATES = 4
        const val FIT_SLACK_MS = 60_000L
        const val FIT_SHARE = 0.12
    }
}
