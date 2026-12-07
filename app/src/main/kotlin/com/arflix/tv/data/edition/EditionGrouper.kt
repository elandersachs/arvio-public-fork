package com.arflix.tv.data.edition

import kotlin.math.abs

/**
 * One version of a film among its sources: a cut (or none: [Edition.THEATRICAL] by default), a
 * look, its runtime, and which sources (indices into the list given to [EditionGrouper.group])
 * are copies of it.
 */
data class EditionVersion(
    val cut: Edition,
    val look: Edition?,
    val runtimeMinutes: Int?,
    val members: List<Int>,
) {
    /** Stable name of the version for remembering a choice: "EXTENDED", "THEATRICAL+IMAX". */
    val key: String get() = if (look == null) cut.name else "${cut.name}+${look.name}"
}

/**
 * Groups a film's sources into versions, by label first and then by runtime (Brian's rules,
 * 2026-12-06, from the survey of 45 multi-cut films):
 *
 * 1. Sources that name a cut are grouped by cut and look. A group's runtime is the median of its
 *    largest runtime cluster; members far from it (a pack's other film, a mislabel) are dropped.
 * 2. Named cuts within [MERGE_TOLERANCE_MINUTES] of each other are one cut under two names
 *    (Aliens: "Special Edition" and "Director's Cut" are both 154 min) and merge under the name
 *    most files use. Theatrical never merges: Alien's Director's Cut is a minute SHORTER than
 *    its theatrical cut.
 * 3. An unnamed source joins the named plain-picture cut within [JOIN_TOLERANCE_MINUTES] of its
 *    runtime.
 * 4. Unnamed sources left over are clustered by runtime. The biggest cluster of a plausible
 *    length is the standard release: Theatrical. A smaller cluster that is a version's runtime
 *    at PAL speed (25/24 fast, 4% short: Fellowship's 178-minute cut runs 171 on a PAL copy)
 *    joins it; PAL is matched only here, after the direct matches, or No Way Home's 148-minute
 *    theatrical copies would pass for its 157-minute extended cut at PAL speed. Any other
 *    cluster with enough copies is a version without a name (OTHER).
 * 5. A source naming only a look ("IMAX") takes the cut whose runtime it has: Batman v
 *    Superman's 183-minute IMAX copies are the extended cut. Without a match: Theatrical.
 * 6. Versions clearly not the film are dropped: far shorter (samples, featurettes, episodes of a
 *    TV cut) or far longer (a pack's other film).
 * 7. Unnamed sources without a runtime go with Theatrical: an untagged copy is the standard
 *    release far more often than not.
 */
object EditionGrouper {
    const val JOIN_TOLERANCE_MINUTES = 3
    // Tighter than joining: Terminator 2's Special Edition (153) and Extended (156) are two cuts.
    const val MERGE_TOLERANCE_MINUTES = 2
    private const val PAL_FACTOR = 24.0 / 25.0
    // No real cut in the survey runs more than 34% past TMDB's runtime (Apocalypse Now Redux,
    // 196 for 147); a pack's other film did (The Dark Knight offered Fellowship's 228 minutes).
    private const val MAX_LENGTH_FACTOR = 1.38
    private const val MIN_LENGTH_FACTOR = 0.75
    // An unnamed runtime cluster needs this many copies, and this share of the film's files,
    // before it is a version and not noise.
    private const val MIN_UNNAMED_COPIES = 3
    private const val MIN_UNNAMED_SHARE = 0.05

    /** True when [minutes] is [reference], or (with [allowPal]) the PAL-speed copy of it. */
    fun runtimeMatches(
        minutes: Int,
        reference: Int,
        tolerance: Int = JOIN_TOLERANCE_MINUTES,
        allowPal: Boolean = true,
    ): Boolean =
        abs(minutes - reference) <= tolerance ||
            (allowPal && abs(minutes - reference * PAL_FACTOR) <= tolerance)

    /**
     * [referenceRuntimeMinutes] is TMDB's runtime of the film when known. Versions come back
     * cuts first, shortest first, then looks.
     */
    fun group(tags: List<EditionTags>, referenceRuntimeMinutes: Int?): List<EditionVersion> {
        class Group(val cut: Edition, val look: Edition?, val runtime: Int?, val members: MutableList<Int>)

        val candidates = tags.indices.filterNot { tags[it].isEpisode }
        fun runtimeOf(index: Int) = tags[index].runtimeMinutes

        // 1. Named cuts, each cut down to its main runtime cluster.
        val named = candidates.filter { tags[it].cut != null }
            .groupBy { tags[it].cut!! to tags[it].look }
            .map { (key, members) ->
                val runtime = mainRuntime(members.mapNotNull(::runtimeOf))
                val kept = members.filter { index ->
                    val minutes = runtimeOf(index)
                    minutes == null || runtime == null || runtimeMatches(minutes, runtime)
                }
                Group(key.first, key.second, runtime, kept.toMutableList())
            }

        // 2. One cut under two names.
        val versions = mutableListOf<Group>()
        for (group in named.sortedByDescending { it.members.size }) {
            val into = versions.firstOrNull { other ->
                other.look == group.look &&
                    group.cut != Edition.THEATRICAL && other.cut != Edition.THEATRICAL &&
                    other.runtime != null && group.runtime != null &&
                    abs(other.runtime - group.runtime) <= MERGE_TOLERANCE_MINUTES
            }
            if (into == null) versions += group else into.members += group.members
        }
        fun plainVersions() = versions.filter { it.look == null && it.runtime != null }
        fun theatrical() = versions.firstOrNull { it.cut == Edition.THEATRICAL && it.look == null }

        // 3. Unnamed sources join a named plain-picture cut of their runtime.
        val unnamed = candidates.filterNot { tags[it].isLabelled }
        val leftOver = mutableListOf<Int>()
        for (index in unnamed) {
            val minutes = runtimeOf(index)
            val target = minutes?.let { m ->
                plainVersions().filter { runtimeMatches(m, it.runtime!!, allowPal = false) }
                    .minByOrNull { abs(it.runtime!! - m) }
            }
            if (target != null) target.members += index else leftOver += index
        }

        // 4. What is left: clusters by runtime; the biggest plausible one is the standard release.
        val reference = referenceRuntimeMinutes?.takeIf { it > 0 }
            ?: theatrical()?.runtime
            ?: leftOver.mapNotNull(::runtimeOf).takeIf { it.isNotEmpty() }?.let(::median)
        fun plausible(runtime: Int?) = runtime == null || reference == null ||
            (runtime >= reference * MIN_LENGTH_FACTOR && runtime <= reference * MAX_LENGTH_FACTOR)
        val clusters = clusterByRuntime(leftOver.filter { runtimeOf(it) != null }) { runtimeOf(it)!! }
            .map { cluster -> cluster to median(cluster.map { runtimeOf(it)!! }) }
            .filter { (_, runtime) -> plausible(runtime) }
            .sortedByDescending { (cluster, _) -> cluster.size }
        clusters.forEachIndexed { rank, (cluster, runtime) ->
            val theatrical = theatrical()
            val palTarget = plainVersions().firstOrNull { runtimeMatches(runtime, it.runtime!!, MERGE_TOLERANCE_MINUTES) }
            when {
                rank == 0 && theatrical == null -> versions += Group(Edition.THEATRICAL, null, runtime, cluster.toMutableList())
                palTarget != null -> palTarget.members += cluster
                cluster.size >= MIN_UNNAMED_COPIES && cluster.size >= tags.size * MIN_UNNAMED_SHARE ->
                    versions += Group(Edition.OTHER, null, runtime, cluster.toMutableList())
            }
        }

        // 5. A look alone takes the cut of its runtime.
        for (index in candidates.filter { tags[it].cut == null && tags[it].look != null }) {
            val look = tags[index].look!!
            val minutes = runtimeOf(index)
            val cut = minutes?.let { m ->
                plainVersions().filter { runtimeMatches(m, it.runtime!!) }.minByOrNull { abs(it.runtime!! - m) }?.cut
            } ?: Edition.THEATRICAL
            val group = versions.firstOrNull { it.cut == cut && it.look == look }
                ?: Group(cut, look, minutes, mutableListOf()).also { versions += it }
            group.members += index
        }

        // 6. Not the film. A named version none of whose copies reports a runtime is shown only
        // when no version has one; next to timed versions it is noise ("Extended" with no length).
        val kept = versions.filter { plausible(it.runtime) }.toMutableList()
        if (kept.any { it.runtime != null }) kept.removeAll { it.runtime == null && (it.cut != Edition.THEATRICAL || it.look != null) }

        // 7. Untimed, unnamed copies go with Theatrical.
        kept.firstOrNull { it.cut == Edition.THEATRICAL && it.look == null }
            ?.members?.addAll(leftOver.filter { runtimeOf(it) == null })

        return kept
            .filter { it.members.isNotEmpty() }
            .sortedWith(
                compareBy<Group> { if (it.look == null) 0 else 1 }
                    .thenBy { it.runtime ?: Int.MAX_VALUE }
                    .thenBy { it.cut.ordinal }
            )
            .map { EditionVersion(it.cut, it.look, it.runtime, it.members.sorted()) }
    }

    /** The version, among [versions], that a remembered [key] (and its runtime) names. */
    fun find(versions: List<EditionVersion>, key: String?, runtimeMinutes: Int?): EditionVersion? {
        if (key.isNullOrBlank()) return null
        versions.firstOrNull { it.key == key }?.let { return it }
        // Names can shift between two loads (another copy tipped a merge): the same look at the
        // same runtime is the same version.
        val look = key.substringAfter('+', "").takeIf { it.isNotBlank() }
        if (runtimeMinutes == null) return null
        return versions.firstOrNull { version ->
            version.look?.name == look && version.runtimeMinutes?.let { runtimeMatches(it, runtimeMinutes, MERGE_TOLERANCE_MINUTES) } == true
        }
    }

    private fun mainRuntime(runtimes: List<Int>): Int? {
        if (runtimes.isEmpty()) return null
        val clusters = clusterByRuntime(runtimes.indices.toList()) { runtimes[it] }
        // The biggest cluster; on a tie the shorter one (clusters come shortest first).
        val biggest = clusters.maxBy { it.size }
        return median(biggest.map { runtimes[it] })
    }

    // Sorted by runtime, a gap over the tolerance starts a new cluster.
    private fun clusterByRuntime(items: List<Int>, runtimeOf: (Int) -> Int): List<List<Int>> {
        val clusters = mutableListOf<MutableList<Int>>()
        for (item in items.sortedBy(runtimeOf)) {
            val last = clusters.lastOrNull()
            if (last != null && runtimeOf(item) - runtimeOf(last.last()) <= JOIN_TOLERANCE_MINUTES) last += item
            else clusters += mutableListOf(item)
        }
        return clusters
    }

    private fun median(values: List<Int>): Int {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }
}
