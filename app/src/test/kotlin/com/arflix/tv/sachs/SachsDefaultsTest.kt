package com.arflix.tv.sachs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SachsDefaultsTest {
    private val aio = "https://aiostreams.example.test/stremio/uuid/encrypted/manifest.json"
    private val other = "https://addon.example.test/manifest.json"

    @Test
    fun `reads links separated by commas, spaces or new lines and ignores anything not https`() {
        assertEquals(listOf(aio, other), SachsDefaults.parseAddonUrls("$aio,\n $other ; http://plain.test/manifest.json $aio"))
        assertTrue(SachsDefaults.parseAddonUrls("").isEmpty())
    }

    @Test
    fun `names an AIOStreams link AIOStreams, which keeps its own source order in ARVIO`() {
        assertEquals("AIOStreams", SachsDefaults.addonName(aio))
        assertEquals("Addon", SachsDefaults.addonName(other))
    }

    @Test
    fun `gives each link its own stable id`() {
        assertEquals(SachsDefaults.addonId(aio), SachsDefaults.addonId(aio))
        assertNotEquals(SachsDefaults.addonId(aio), SachsDefaults.addonId(other))
        assertTrue(SachsDefaults.addonId(aio).startsWith("sachs-default-"))
    }
}
