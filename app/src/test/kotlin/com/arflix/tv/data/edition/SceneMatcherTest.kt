package com.arflix.tv.data.edition

import com.arflix.tv.data.edition.SceneMatcher.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SceneMatcherTest {

    // A theatrical cut: 60 distinct lines of made-up dialogue, one every 30 s.
    private val syllables = listOf("ka", "ri", "mo", "te", "lu", "sa", "no", "vi", "do", "pe")
    private fun word(n: Int) = syllables[n % 10] + syllables[(n / 10) % 10] + syllables[(n / 100 + n * 3 + 1) % 10]
    private val lines = (0 until 60).map { i -> "${word(i * 3)} ${word(i * 3 + 1)}, ${word(i * 3 + 2)} and ${word(i + 300)}!" }
    private val theatrical = lines.mapIndexed { i, text -> Cue(i * 30_000L, i * 30_000L + 2_500L, text) }

    // Its extended cut: a 5-minute scene inserted after line 19 and a 7-minute one after line 39,
    // so everything after them comes 5 and then 12 minutes later.
    private val extended = buildList {
        lines.forEachIndexed { i, text ->
            val shift = when {
                i >= 40 -> 12 * 60_000L
                i >= 20 -> 5 * 60_000L
                else -> 0L
            }
            add(Cue(i * 30_000L + shift, i * 30_000L + shift + 2_500L, text))
        }
        for (k in 0 until 8) add(Cue(19 * 30_000L + 40_000L + k * 30_000L, 19 * 30_000L + 42_000L + k * 30_000L, "Inserted scene one, line $k, nobody saw this in cinemas."))
        for (k in 0 until 12) add(Cue(39 * 30_000L + 5 * 60_000L + 40_000L + k * 30_000L, 39 * 30_000L + 5 * 60_000L + 42_000L + k * 30_000L, "Inserted scene two, line $k, extended only."))
    }.sortedBy { it.startMs }

    @Test
    fun `theatrical to extended lands at the same line after each inserted scene`() {
        // Before any insertion: same time.
        assertEquals(10 * 30_000L + 1_000L, SceneMatcher.map(theatrical, extended, 10 * 30_000L + 1_000L)!!.targetPositionMs)
        // After the first insertion: 5 minutes later, same offset into the line.
        assertEquals(30 * 30_000L + 1_200L + 5 * 60_000L, SceneMatcher.map(theatrical, extended, 30 * 30_000L + 1_200L)!!.targetPositionMs)
        // After both: 12 minutes later.
        assertEquals(50 * 30_000L + 800L + 12 * 60_000L, SceneMatcher.map(theatrical, extended, 50 * 30_000L + 800L)!!.targetPositionMs)
    }

    @Test
    fun `extended to theatrical maps back`() {
        val inExtended = 45 * 30_000L + 12 * 60_000L + 2_000L
        assertEquals(45 * 30_000L + 2_000L, SceneMatcher.map(extended, theatrical, inExtended)!!.targetPositionMs)
    }

    @Test
    fun `a scene only one cut has is not matched by its own lines`() {
        // Deep inside inserted scene two (12 lines, 6 minutes): nothing within reach exists in theatrical.
        val insideInserted = 39 * 30_000L + 5 * 60_000L + 40_000L + 6 * 30_000L
        assertNull(SceneMatcher.map(extended, theatrical, insideInserted))
    }

    @Test
    fun `different markup and punctuation still match`() {
        val styled = theatrical.map { it.copy(text = "<i>- ${it.text.uppercase().replace(",", "")}</i>") }
        assertEquals(30 * 30_000L + 5 * 60_000L, SceneMatcher.map(styled, extended, 30 * 30_000L)!!.targetPositionMs)
    }

    @Test
    fun `stock lines alone place nothing, and ties go to the expected position`() {
        val stock = (0 until 20).map { Cue(it * 10_000L, it * 10_000L + 1_000L, if (it % 2 == 0) "Yes." else "No.") }
        assertNull(SceneMatcher.map(stock, stock, 55_000L))
        // A repeated exchange: the copy nearest the proportional guess wins.
        val repeated = listOf("We have to leave the city tonight.", "Not without the map you promised.", "Then we take the river road.")
        val twice = (repeated + List(5) { "Filler line $it with plenty of words." } + repeated)
            .mapIndexed { i, text -> Cue(i * 20_000L, i * 20_000L + 1_000L, text) }
        val match = SceneMatcher.map(twice, twice, 8 * 20_000L + 500L, expectedTargetMs = 160_000L)
        assertNotNull(match)
        assertEquals(8 * 20_000L + 500L, match!!.targetPositionMs)
    }
}
