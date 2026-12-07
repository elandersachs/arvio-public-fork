package com.arflix.tv.data.edition

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Finds the same scene in another cut of a film by its dialogue. Cuts have different timelines
 * (an extended cut inserts scenes, so every later line comes later), so switching versions
 * keeps the viewer at the same scene, not the same timestamp: the lines around the current
 * position are looked up in the other cut's subtitles, and playback resumes at the matched
 * line plus the same offset into it.
 *
 * A run of [WINDOW] consecutive lines must match, so a stock line ("Yes.", "Let's go.") never
 * decides on its own; with several matches the one nearest [map]'s expected position wins.
 */
object SceneMatcher {

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    data class Match(
        /** Where the same scene is in the target cut. */
        val targetPositionMs: Long,
        /** The source line the match was anchored on, and how far before the position it starts. */
        val anchorOffsetMs: Long,
    )

    private const val WINDOW = 3
    private const val SHORT_WINDOW = 2
    // A run of lines must carry this many letters, or it is too generic to place a scene.
    private const val MIN_WINDOW_LETTERS = 18
    private const val MIN_LINE_SIMILARITY = 0.75
    // Lines further than this from the position do not describe the scene being watched.
    private const val MAX_ANCHOR_DISTANCE_MS = 120_000L

    /**
     * Maps [positionMs] in the cut [source] was written for to the same scene in the cut
     * [target] was written for. [expectedTargetMs] (a proportional guess) breaks ties between
     * equal matches. Null when the dialogue around the position is not found in [target]
     * (a scene only one cut has, or subtitles for another release).
     */
    fun map(source: List<Cue>, target: List<Cue>, positionMs: Long, expectedTargetMs: Long? = null): Match? {
        val from = source.map { it.copy(text = normalise(it.text)) }.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
        val to = target.map { it.copy(text = normalise(it.text)) }.filter { it.text.isNotBlank() }.sortedBy { it.startMs }
        if (from.size < SHORT_WINDOW || to.size < SHORT_WINDOW) return null

        // The line on screen, or the last one before the position.
        val current = from.indexOfLast { it.startMs <= positionMs }.coerceAtLeast(0)
        // Runs nearest the position first: the one ending at the current line, then the ones
        // around it, alternating outwards.
        val starts = buildList {
            for (distance in 0..8) {
                add(current - (WINDOW - 1) + distance)
                if (distance > 0) add(current - (WINDOW - 1) - distance)
            }
        }
        for (size in listOf(WINDOW, SHORT_WINDOW)) {
            for (start in starts) {
                if (start < 0 || start + size > from.size) continue
                val run = from.subList(start, start + size)
                if (run.sumOf { cue -> cue.text.count(Char::isLetter) } < MIN_WINDOW_LETTERS) continue
                // The run's line nearest the position anchors the offset.
                val anchorInRun = run.indices.minBy { abs(run[it].startMs - positionMs) }
                val anchor = run[anchorInRun]
                if (abs(anchor.startMs - positionMs) > MAX_ANCHOR_DISTANCE_MS) continue
                val matches = findRun(run, to)
                if (matches.isEmpty()) continue
                val candidates = matches.map { targetStart -> to[targetStart + anchorInRun].startMs + (positionMs - anchor.startMs) }
                val chosen = if (expectedTargetMs == null) candidates.first()
                else candidates.minBy { abs(it - expectedTargetMs) }
                return Match(chosen.coerceAtLeast(0L), positionMs - anchor.startMs)
            }
        }
        return null
    }

    /** Every index in [target] where [run] occurs as consecutive lines. */
    private fun findRun(run: List<Cue>, target: List<Cue>): List<Int> =
        (0..target.size - run.size).filter { start ->
            run.indices.all { similarity(run[it].text, target[start + it].text) >= MIN_LINE_SIMILARITY }
        }

    private fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val wordsA = a.split(' ').toSet()
        val wordsB = b.split(' ').toSet()
        val union = (wordsA + wordsB).size
        return if (union == 0) 0.0 else (wordsA intersect wordsB).size.toDouble() / union
    }

    // Lower case, no markup ("<i>", "{\an8}"), no accents, no punctuation, single spaces:
    // two releases' subtitles differ in exactly these.
    internal fun normalise(text: String): String {
        val plain = text
            .replace(Regex("""<[^>]*>|\{[^}]*\}"""), " ")
            .replace(Regex("""^\s*-\s*""", RegexOption.MULTILINE), " ")
        return Normalizer.normalize(plain, Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
    }
}
