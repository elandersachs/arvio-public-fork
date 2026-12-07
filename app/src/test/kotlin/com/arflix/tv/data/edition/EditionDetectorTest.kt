package com.arflix.tv.data.edition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditionDetectorTest {

    private fun detect(file: String, description: String = "") = EditionDetector.detect(file, description)

    /** 224 real names from Brian's AIOStreams survey (2026-12-06), each with its expected labels. */
    @Test
    fun `labels every name in the survey fixture as expected`() {
        val lines = javaClass.getResource("/edition/detector-fixture.tsv")!!.readText()
            .lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("fixture has its rows", lines.size > 200)
        val wrong = lines.mapNotNull { line ->
            val (film, file, description, cut, look, runtime) = line.split('\t').let {
                Sextet(it[0], it[1], it[2].replace("\\n", "\n"), it[3], it[4], it[5])
            }
            val tags = EditionDetector.detect(file, description)
            val got = "${tags.cut?.name ?: "-"} ${tags.look?.name ?: "-"} ${tags.runtimeMinutes ?: "-"}"
            val expected = "$cut $look $runtime"
            if (got == expected) null else "$film | $file: expected $expected, got $got"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun `reads AIOStreams' own tags and skips the copies that are not versions`() {
        val tags = detect("Movie.mkv", "🎥 BluRay 🏆 Remastered | Extended Edition \n📦 40 GB⏱️ 3h:48m:11s")
        assertEquals(Edition.EXTENDED, tags.cut)
        assertEquals(228, tags.runtimeMinutes)
        assertNull(detect("Movie.mkv", "🏆 Remastered | Color Corrected | Anniversary Edition").cut)
        assertNull(detect("Movie.mkv", "🏆 Collector's Edition").cut)
    }

    @Test
    fun `finds the cuts AIOStreams does not tag`() {
        assertEquals(Edition.FINAL_CUT, detect("Blade.Runner.1982.The.Final.Cut.2160p.mkv").cut)
        assertEquals(Edition.SPECIAL_EDITION, detect("Aliens (1986) SE.mkv").cut)
        assertEquals(Edition.SPECIAL_EDITION, detect("The.Abyss.1989.Special.Edition.mkv").cut)
        assertEquals(Edition.EXTENDED, detect("The Fellowship of the Ring.2001.CZ.2160p.EXT.BRRip.mkv").cut)
        assertEquals(Edition.EXTENDED, detect("The Fellowship of the Ring (2001) EE (1080p BluRay).mkv").cut)
        assertEquals(Edition.ULTIMATE, detect("Watchmen.2009.The.Ultimate.Cut.2160p.mkv").cut)
        assertEquals(Edition.REDUX, detect("Apocalypse.Now.1979.Redux.2160p.mkv").cut)
        assertEquals(Edition.UNRATED, detect("Underworld.2003.UNRATED.2160p.mkv").cut)
        assertEquals(Edition.UNRATED, detect("Wedding.Crashers.2005.Uncorked.Edition.1080p.mkv").cut)
        assertEquals(Edition.DIRECTORS_CUT, detect("Terminator.2.Judgment.Day.1991.DC.1080p.mkv").cut)
        assertEquals(Edition.INTERNATIONAL, detect("Leon The Professional 1994 International Cut.mkv").cut)
        assertEquals(Edition.THEATRICAL, detect("Lord.of.the.Rings.2001.TC.1080p.mkv").cut)
        assertEquals(Edition.ALTERNATE, detect("The Warriors (1979) Alternate Cut (2160p).mkv").cut)
        assertEquals(Edition.NOIR, detect("Logan.2017.Noir.Edition.2160p.mkv").look)
        assertEquals(Edition.BLACK_AND_CHROME, detect("Mad.Max.Fury.Road.2015.Black.And.Chrome.Edition.mkv").look)
        assertEquals(Edition.DESPECIALIZED, detect("Star.Wars.1977.Despecialized.720p.mkv").look)
        assertEquals(Edition.OPEN_MATTE, detect("The Matrix (1999) [Open Matte].mkv").look)
    }

    @Test
    fun `short forms count only as whole words`() {
        // SE, DC, TC, EXT and EE inside other words.
        assertNull(detect("Seven.1995.2160p.mkv").cut)
        assertNull(detect("Se7en.1995.SEVEN.mkv").cut)
        assertNull(detect("DCU.Superman.2025.mkv").cut)
        assertNull(detect("Matrix.1999.DTS.HDTC.ExtraS.mkv").cut)
        assertNull(detect("Batman.Begins.2005.TrueHD.Atmos.DEEP.mkv").cut)
        assertNull(detect("Les.Miserables.2012.mkv").cut)
    }

    @Test
    fun `a pack's folder does not label the files in it`() {
        // Brian's case: the Return of the King inside an "ULTIMATE" making-of pack.
        val returnOfTheKing = detect(
            "3. The Return of the King.mp4",
            "📁 Lord of the Rings Trilogy - ULTIMATE \"Behind the Scenes\" (Making of) Pack/3. The Return of the King.mp4"
        )
        assertNull(returnOfTheKing.cut)
        // A pack named "Redux" holding another film.
        assertNull(detect("264_The_Island_2005.avi", "📁 B Movie Bonanza Redux/264_The_Island_2005.avi").cut)
        // AIOStreams parses its tags from the pack's name: they do not speak for the file either.
        assertNull(detect("3. The Return of the King.mp4", "🏆 Ultimate Edition\n📁 LOTR Ultimate Edition Box/3. The Return of the King.mp4").cut)
    }

    @Test
    fun `a release folder does label its file`() {
        val tags = detect(
            "Kingdom Of Heaven.mkv",
            "🏆 Director's Cut \n⏱️ 3h:10m:4s\n📁 Kingdom.Of.Heaven.2005.Director's.Cut.BDRip.2160p.UHD.SDR/Kingdom Of Heaven.mkv"
        )
        assertEquals(Edition.DIRECTORS_CUT, tags.cut)
        assertEquals(190, tags.runtimeMinutes)
    }

    @Test
    fun `the file's own cut beats the folder's and the most specific cut wins`() {
        val warriors = detect(
            "The.Warriors.1979.Ultimate.Directors.Cut.1080p.mkv",
            "🏆 Theatrical\n📁 The.Warriors.1979.THEATRICAL.1080p.BluRay/The.Warriors.1979.Ultimate.Directors.Cut.1080p.mkv"
        )
        assertEquals(Edition.ULTIMATE, warriors.cut)
        assertEquals(Edition.EXTENDED, detect("The.Lord.of.the.Rings.2001.Special.Extended.Edition.mkv").cut)
        assertEquals(Edition.ROADSHOW, detect("Kingdom of Heaven (2005) Director's Cut Roadshow Version.mkv").cut)
    }

    @Test
    fun `flags series episodes offered for a film`() {
        assertTrue(detect("Watchmen.S01E09.2160p.MAX.WEB-DL.mkv").isEpisode)
        assertFalse(detect("Watchmen.2009.Ultimate.Cut.mkv").isEpisode)
    }

    @Test
    fun `reads runtimes with and without hours`() {
        assertEquals(228, EditionDetector.runtimeMinutes("⏱️ 3h:48m:11s"))
        assertEquals(125, EditionDetector.runtimeMinutes("⏱️ 2h:4m:42s"))
        assertEquals(48, EditionDetector.runtimeMinutes("⏱️ 48m:11s"))
        assertNull(EditionDetector.runtimeMinutes("📦 53.6 GB"))
    }

    private data class Sextet(val a: String, val b: String, val c: String, val d: String, val e: String, val f: String)
}
