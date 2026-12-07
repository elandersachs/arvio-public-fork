package com.arflix.tv.data.edition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionGrouperTest {

    /** Every source AIOStreams offered for 14 surveyed films, grouped as the chips show them. */
    private val surveyVersions: Map<String, List<String>> by lazy {
        javaClass.getResource("/edition/grouping-fixture.tsv")!!.readText()
            .lines().filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.split('\t') }
            .groupBy { it[1] }
            .mapValues { (_, rows) ->
                val tags = rows.map { EditionDetector.detect(it[3], it[4].replace("\\n", "\n")) }
                EditionGrouper.group(tags, rows.first()[2].toInt()).map { "${it.key} ${it.runtimeMinutes}" }
            }
    }

    @Test
    fun `separates the cuts Brian named, by runtime`() {
        assertEquals(listOf("THEATRICAL 178", "EXTENDED 228"), surveyVersions["Fellowship of the Ring"])
        assertEquals(listOf("THEATRICAL 145", "DIRECTORS_CUT 190", "ROADSHOW 194", "THEATRICAL+OPEN_MATTE 145"), surveyVersions["Kingdom of Heaven"])
        assertEquals(listOf("THEATRICAL 137", "DIRECTORS_CUT 153", "EXTENDED 156", "THEATRICAL+OPEN_MATTE 137"), surveyVersions["Terminator 2"])
        assertEquals(
            listOf("THEATRICAL 162", "DIRECTORS_CUT 186", "ULTIMATE 215", "THEATRICAL+OPEN_MATTE 163", "DIRECTORS_CUT+OPEN_MATTE 186"),
            surveyVersions["Watchmen"]
        )
        assertEquals(listOf("THEATRICAL 113", "DIRECTORS_CUT 134"), surveyVersions["Donnie Darko"])
    }

    @Test
    fun `one cut under several names is one version`() {
        // Aliens: Special Edition, Director's Cut and Extended are all the 154-minute cut.
        assertEquals(listOf("THEATRICAL 137", "SPECIAL_EDITION 154", "SPECIAL_EDITION+OPEN_MATTE 154"), surveyVersions["Aliens"])
        // Alien: the Director's Cut is a minute shorter than Theatrical and still its own cut.
        assertEquals(listOf("DIRECTORS_CUT 116", "THEATRICAL 117", "SPECIAL_EDITION 154"), surveyVersions["Alien"])
    }

    @Test
    fun `looks are versions of the cut whose runtime they have`() {
        assertEquals(listOf("THEATRICAL 120", "THEATRICAL+BLACK_AND_CHROME 120"), surveyVersions["Mad Max Fury Road"])
        // The IMAX copies of Batman v Superman run 183 minutes: the extended cut.
        assertEquals(listOf("THEATRICAL 152", "EXTENDED 183", "EXTENDED+IMAX 183"), surveyVersions["Batman v Superman"])
    }

    @Test
    fun `unnamed copies at PAL speed stay with their cut`() {
        // No Way Home's 148-minute theatrical copies are not its 157-minute extended cut at PAL speed.
        assertEquals(listOf("THEATRICAL 148", "EXTENDED 157", "THEATRICAL+IMAX 148", "EXTENDED+IMAX 156"), surveyVersions["Spider-Man No Way Home"])
        assertEquals(listOf("THEATRICAL 137", "EXTENDED 143", "THEATRICAL+NOIR 137", "THEATRICAL+OPEN_MATTE 137"), surveyVersions["Logan"])
    }

    @Test
    fun `unnamed copies near the film's runtime are Theatrical`() {
        val tags = listOf(
            EditionTags(runtimeMinutes = 178), EditionTags(runtimeMinutes = 178), EditionTags(runtimeMinutes = 171),
            EditionTags(cut = Edition.EXTENDED, runtimeMinutes = 228), EditionTags(runtimeMinutes = 229),
            EditionTags(), // no runtime: the standard release
        )
        val versions = EditionGrouper.group(tags, 179)
        assertEquals(listOf("THEATRICAL", "EXTENDED"), versions.map { it.key })
        assertEquals(listOf(0, 1, 2, 5), versions[0].members)
        assertEquals(listOf(3, 4), versions[1].members)
    }

    @Test
    fun `drops what is clearly not the film`() {
        val tags = listOf(
            EditionTags(runtimeMinutes = 152), EditionTags(runtimeMinutes = 152), EditionTags(runtimeMinutes = 153),
            EditionTags(runtimeMinutes = 2), EditionTags(runtimeMinutes = 45), // sample, featurette
            EditionTags(cut = Edition.EXTENDED, runtimeMinutes = 228), // a pack's other film
            EditionTags(cut = Edition.DIRECTORS_CUT, runtimeMinutes = 67, isEpisode = true),
        )
        assertEquals(listOf("THEATRICAL"), EditionGrouper.group(tags, 152).map { it.key })
    }

    @Test
    fun `finds a remembered version again`() {
        val versions = surveyVersions.let {
            EditionGrouper.group(
                listOf(EditionTags(runtimeMinutes = 178), EditionTags(cut = Edition.EXTENDED, runtimeMinutes = 228)), 179
            )
        }
        assertEquals("EXTENDED", EditionGrouper.find(versions, "EXTENDED", 228)?.key)
        // Named differently this time, same runtime: the same version.
        assertEquals("EXTENDED", EditionGrouper.find(versions, "SPECIAL_EDITION", 227)?.key)
        assertEquals(null, EditionGrouper.find(versions, "ULTIMATE", 260))
        assertTrue(EditionGrouper.find(versions, null, null) == null)
    }
}
