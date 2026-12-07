package com.arflix.tv.ui.screens.player

import com.arflix.tv.data.model.Subtitle
import com.arflix.tv.ui.screens.player.subtitles.RETIMED_SUBTITLE_ID_SUFFIX

/** Pure identity/source rules shared by manual selection, track updates, and AI activation. */
internal object SubtitleSelectionPolicy {
    fun key(subtitle: Subtitle): String =
        "${subtitle.provider}|${subtitle.id.removeSuffix(RETIMED_SUBTITLE_ID_SUFFIX)}"

    fun resolveSelected(selected: Subtitle?, tracks: List<Subtitle>): Subtitle? {
        selected ?: return null
        // Never replace a decoded/retimed local copy with its remote menu entry.
        if (!selected.isEmbedded && selected.url.startsWith("file:")) return selected
        return tracks.firstOrNull { it.provider == selected.provider && it.id == selected.id }
            ?: tracks.firstOrNull {
                it.provider == selected.provider && selected.url.isNotBlank() && it.url == selected.url
            }
            ?: if (selected.isEmbedded) tracks.firstOrNull {
                it.isEmbedded && it.provider == selected.provider &&
                    it.lang == selected.lang && it.label == selected.label
            } ?: selected else selected
    }

    private val commentaryWords = Regex("""\bcommentar(?:y|ies)\b""", RegexOption.IGNORE_CASE)
    private val forcedWords = Regex("""\b(?:forced|signs?|songs?)\b""", RegexOption.IGNORE_CASE)
    private val hearingImpairedWords = Regex("""\b(?:sdh|cc|hearing impaired)\b""", RegexOption.IGNORE_CASE)

    /** A commentary track ("English (Commentary #1)"): people talking about the film, not its dialogue. */
    fun isCommentary(subtitle: Subtitle): Boolean = commentaryWords.containsMatchIn(subtitle.label)

    /**
     * How well a track serves an automatic pick: 0 plain dialogue, 1 SDH/CC (dialogue plus sound
     * notes), 2 forced/signs/songs (only a few lines). Null for commentary: never picked
     * automatically. A user's own pick is never ranked (it is never overridden).
     */
    fun automaticRank(subtitle: Subtitle): Int? = when {
        isCommentary(subtitle) -> null
        subtitle.isForced || forcedWords.containsMatchIn(subtitle.label) -> 2
        hearingImpairedWords.containsMatchIn(subtitle.label) -> 1
        else -> 0
    }

    /** [subtitles] an automatic pick may choose from, best first (a stable sort: ties keep their order). */
    fun automaticOrder(subtitles: List<Subtitle>): List<Subtitle> =
        subtitles.mapNotNull { subtitle -> automaticRank(subtitle)?.let { subtitle to it } }
            .sortedBy { it.second }
            .map { it.first }

    fun aiSource(
        subtitles: List<Subtitle>,
        targetLanguage: String,
        untranslatableKeys: Set<String>,
        normalizeLanguage: (String) -> String
    ): Subtitle? {
        // Android containers still commonly expose the legacy two-letter Hebrew tag.
        fun language(value: String) = normalizeLanguage(value).let { if (it == "iw") "he" else it }
        // PlayerScreen writes "und" for an untagged container track. It is not a language: the
        // label is the only signal there, so use it instead of treating "und" as a real tag.
        fun Subtitle.languageTag(): String {
            val tag = lang.trim()
            return if (tag.isBlank() || tag.equals("und", true) || tag.equals("unknown", true)) label else tag
        }
        val target = language(targetLanguage)
        val usable = subtitles.filter {
            it.isEmbedded && !it.isBitmap && !it.isForced &&
                !it.label.contains("forced", ignoreCase = true) && key(it) !in untranslatableKeys &&
                (target.isBlank() || language(it.languageTag()) != target)
        }
        fun List<Subtitle>.best(): Subtitle? = automaticOrder(this).firstOrNull()
        return usable.filter { language(it.languageTag()) == "en" }.best()
            ?: usable.filter { it.languageTag().isNotBlank() }.best()
            ?: usable.best()
    }
}
