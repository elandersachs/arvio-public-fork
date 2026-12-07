package com.arflix.tv.data.edition

import com.arflix.tv.data.model.MediaItem
import com.arflix.tv.data.model.StreamSource

private val hoursPart = Regex("""(\d+)\s*h""")
private val minutesPart = Regex("""(\d+)\s*m""")

/** The film's runtime in minutes, from TMDB's runtime as MediaItem shows it ("2h 58m", "178m"). */
fun MediaItem.runtimeMinutes(): Int? {
    val hours = hoursPart.find(duration)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val minutes = minutesPart.find(duration)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    return (hours * 60 + minutes).takeIf { it > 0 }
}

/** What a source says about its version: its file name and the addon's description. */
fun StreamSource.editionTags(): EditionTags =
    EditionDetector.detect(behaviorHints?.filename ?: source, description ?: addonTitle)

/**
 * A film's versions among its sources, with the sources that are copies of each. Only rows
 * that can play count: addon messages and search rows in a source list are not copies of
 * anything.
 */
class StreamEditions private constructor(
    val versions: List<EditionVersion>,
    private val playable: List<StreamSource>,
) {
    /** More than one version: the only case anything is shown. */
    val hasChoice: Boolean get() = versions.size > 1

    fun streamsOf(version: EditionVersion): List<StreamSource> = version.members.map { playable[it] }

    fun versionOf(stream: StreamSource): EditionVersion? {
        val index = playable.indexOfFirst { it === stream }.takeIf { it >= 0 } ?: playable.indexOf(stream)
        if (index < 0) return null
        return versions.firstOrNull { index in it.members }
    }

    fun find(choice: EditionChoice?): EditionVersion? =
        choice?.let { EditionGrouper.find(versions, it.key, it.runtimeMinutes) }

    companion object {
        val EMPTY = StreamEditions(emptyList(), emptyList())

        /** [referenceRuntimeMinutes]: TMDB's runtime of the film, when known. */
        fun of(streams: List<StreamSource>, referenceRuntimeMinutes: Int?): StreamEditions {
            val playable = streams.filter { !it.url.isNullOrBlank() || !it.infoHash.isNullOrBlank() }
            if (playable.isEmpty()) return EMPTY
            return StreamEditions(EditionGrouper.group(playable.map { it.editionTags() }, referenceRuntimeMinutes), playable)
        }
    }
}
