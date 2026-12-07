package com.arflix.tv.data.edition

import java.util.Locale

/** How a version differs from the others: its running time (a cut) or its picture (a look). */
enum class EditionKind { CUT, LOOK }

/**
 * The versions of a film a source can be. A CUT changes what is in the film, so its runtime;
 * a LOOK keeps the runtime and changes the picture.
 *
 * Remastered, Color Corrected, Anniversary and Collector's Edition are deliberately not here:
 * they are another copy of a cut, never a version to choose (Brian, 2026-12-06).
 *
 * Cuts are listed in priority order: when one name carries several cut words ("Ultimate
 * Director's Cut", AIOStreams' "Theatrical | Extended Edition | Ultimate Edition"), the first
 * one listed wins, so the most specific name is kept.
 */
enum class Edition(val kind: EditionKind) {
    ROADSHOW(EditionKind.CUT),
    ULTIMATE(EditionKind.CUT),
    FINAL_CUT(EditionKind.CUT),
    DONNER_CUT(EditionKind.CUT),
    REDUX(EditionKind.CUT),
    SPECIAL_EDITION(EditionKind.CUT),
    INTERNATIONAL(EditionKind.CUT),
    ALTERNATE(EditionKind.CUT),
    DIRECTORS_CUT(EditionKind.CUT),
    UNRATED(EditionKind.CUT),
    EXTENDED(EditionKind.CUT),
    THEATRICAL(EditionKind.CUT),

    /** Never detected from a name: a runtime group with no name of its own (see EditionGrouper). */
    OTHER(EditionKind.CUT),

    IMAX(EditionKind.LOOK),
    BLACK_AND_CHROME(EditionKind.LOOK),
    NOIR(EditionKind.LOOK),
    OPEN_MATTE(EditionKind.LOOK),
    DESPECIALIZED(EditionKind.LOOK),
}

/**
 * What one source says about itself: its cut and look (null when it names none) and its
 * runtime in whole minutes (null when the addon did not report one).
 */
data class EditionTags(
    val cut: Edition? = null,
    val look: Edition? = null,
    val runtimeMinutes: Int? = null,
    /** A series episode ("S01E07") that a pack offered for a film: never a version of it. */
    val isEpisode: Boolean = false,
) {
    val isLabelled: Boolean get() = cut != null || look != null
}

/**
 * Labels a source by cut and look from its file name, its folder name and the addon's
 * description. Pure Kotlin, no Android: unit-tested against Brian's AIOStreams survey
 * (45 multi-cut films, 3,496 files, 2026-12-06).
 *
 * AIOStreams writes its own edition tags into the description ("🏆 Extended Edition |
 * Remastered"), the runtime ("⏱️ 3h:48m:11s") and the path ("📁 <folder>/<file>"). Its tags
 * miss many cuts (Final Cut, Special Edition, Redux, "EXT", "DC", ...), so a word list of our
 * own reads the names too.
 */
object EditionDetector {

    // AIOStreams' own edition tags. Its Remastered, Color Corrected, Anniversary Edition and
    // Collector's Edition tags are other copies, not versions, and map to nothing.
    private val aioStreamsTags = mapOf(
        "extended edition" to Edition.EXTENDED,
        "director's cut" to Edition.DIRECTORS_CUT,
        "theatrical" to Edition.THEATRICAL,
        "imax" to Edition.IMAX,
        "ultimate edition" to Edition.ULTIMATE,
        "uncut" to Edition.UNRATED,
    )

    // Our word list, matched on a normalised name (lower case, separators as single spaces,
    // padded with a space each side). Short forms only as whole words: "SE", "DC", "TC", "EXT"
    // and "EE" inside another word (Seven, DCU, ...) are not cuts.
    private val wordList: List<Pair<Regex, Edition>> = listOf(
        Regex("""\broadshow\b""") to Edition.ROADSHOW,
        // "Ultimate" alone is not a cut: "Lord of the Rings Trilogy - ULTIMATE Pack".
        Regex("""\bultimate (?:cut|edition|director(?:'s|s| s)? cut)\b""") to Edition.ULTIMATE,
        Regex("""\bfinal cut\b""") to Edition.FINAL_CUT,
        Regex("""\b(?:richard )?donner cut\b""") to Edition.DONNER_CUT,
        Regex("""\bredux\b""") to Edition.REDUX,
        Regex("""\bspecial edition\b|\bse\b""") to Edition.SPECIAL_EDITION,
        Regex("""\binternational (?:cut|version|theatrical)\b|\bintl cut\b""") to Edition.INTERNATIONAL,
        Regex("""\balternat(?:e|ive) (?:cut|version)\b|\bworkprint\b""") to Edition.ALTERNATE,
        Regex("""\bdirector(?:'s|s| s)? (?:cut|edition|version)\b|\bdc\b""") to Edition.DIRECTORS_CUT,
        Regex("""\bunrated\b|\buncut\b|\buncorked\b""") to Edition.UNRATED,
        Regex("""\bextended\b|\bext\b|\bee\b""") to Edition.EXTENDED,
        Regex("""\btheatrical\b|\btc\b""") to Edition.THEATRICAL,
        Regex("""\bimax\b""") to Edition.IMAX,
        Regex("""\bblack (?:and|&) chrome\b|\bchrome edition\b""") to Edition.BLACK_AND_CHROME,
        Regex("""\bnoir\b""") to Edition.NOIR,
        Regex("""\bopen matte\b""") to Edition.OPEN_MATTE,
        Regex("""\bdespeciali[sz]ed\b""") to Edition.DESPECIALIZED,
    )

    private val separators = Regex("""[._\-\[\](){}+,~"]+""")
    private val spaces = Regex("""\s+""")
    private val episodePattern = Regex("""\bs\d{1,2} ?e\d{1,3}\b""")
    private val runtimePattern = Regex("""⏱️?\s*(?:(\d+)\s*h:?\s*)?(\d+)\s*m(?::?\s*(\d+)\s*s)?""")
    private val leadingNoise = setOf("the", "a", "an")

    /**
     * [fileName] is the stream's own file name when the addon gave one; the description's
     * "📁" path fills in the folder and, when [fileName] is missing, the file.
     */
    fun detect(fileName: String?, description: String?): EditionTags {
        val desc = description.orEmpty()
        val path = desc.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("📁") }
            ?.removePrefix("📁")
            ?.trim()
            .orEmpty()
        val folder = path.substringBeforeLast('/', missingDelimiterValue = "")
        val file = fileName?.takeIf { it.isNotBlank() } ?: path.substringAfterLast('/')

        val fileText = normalise(file)
        val folderText = normalise(folder)
        // A folder name speaks for the file only when it is the same release: a pack's folder
        // ("B Movie Bonanza Redux/264_The_Island_2005.avi", "THE ESSENTIAL ... [THE-FINAL-CUT]/...")
        // names other films' cuts. AIOStreams parses its tags from the torrent's (folder's) name,
        // so they fall under the same rule.
        val folderSpeaksForFile = folder.isBlank() || firstWord(folderText) == firstWord(fileText)

        val fromFile = wordsIn(fileText)
        val fromRelease = if (folderSpeaksForFile) aioStreamsTagsIn(desc) + wordsIn(folderText) else emptySet()

        // The file's own name decides the cut when it names one; otherwise the release does.
        val cut = (fromFile.firstCut() ?: fromRelease.firstCut())
        val look = (fromFile + fromRelease).filter { it.kind == EditionKind.LOOK }.minByOrNull { it.ordinal }
        return EditionTags(
            cut = cut,
            look = look,
            runtimeMinutes = runtimeMinutes(desc),
            isEpisode = episodePattern.containsMatchIn(fileText),
        )
    }

    /** The runtime AIOStreams reports ("⏱️ 3h:48m:11s"), rounded to whole minutes. */
    fun runtimeMinutes(description: String?): Int? {
        val match = runtimePattern.find(description ?: return null) ?: return null
        val hours = match.groupValues[1].toIntOrNull() ?: 0
        val minutes = match.groupValues[2].toIntOrNull() ?: return null
        val seconds = match.groupValues[3].toIntOrNull() ?: 0
        val total = hours * 60 + minutes + if (seconds >= 30) 1 else 0
        return total.takeIf { it > 0 }
    }

    private fun Set<Edition>.firstCut(): Edition? =
        filter { it.kind == EditionKind.CUT }.minByOrNull { it.ordinal }

    private fun wordsIn(text: String): Set<Edition> {
        if (text.isBlank()) return emptySet()
        // "Special Extended Edition" (The Lord of the Rings) is the extended cut, not a
        // Special Edition.
        val cleaned = text.replace(" special extended ", " extended ")
        return wordList.filter { (pattern, _) -> pattern.containsMatchIn(cleaned) }.map { it.second }.toSet()
    }

    private fun aioStreamsTagsIn(description: String): Set<Edition> {
        val line = description.lineSequence().firstOrNull { "🏆" in it } ?: return emptySet()
        return line.substringAfter("🏆")
            .split('|')
            .mapNotNull { tag -> aioStreamsTags[tag.trim().replace('’', '\'').lowercase(Locale.ROOT)] }
            .toSet()
    }

    private fun normalise(name: String): String {
        if (name.isBlank()) return ""
        val text = name.lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace(separators, " ")
            .replace(spaces, " ")
            .trim()
        return " $text "
    }

    // The first word that names something: not a number ("3. The Return of the King"), not an
    // article. Compares a folder to its file.
    private fun firstWord(text: String): String? =
        text.trim().split(' ').firstOrNull { word ->
            word.isNotBlank() && word.any { it.isLetter() } && word !in leadingNoise
        }?.trimEnd('s')
}
