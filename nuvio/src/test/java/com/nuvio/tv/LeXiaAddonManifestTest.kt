package com.nuvio.tv

import com.nuvio.tv.data.remote.dto.AddonManifestDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** An add-on whose manifest writes behaviorHints wrongly is still read, so its sources are asked for (28 Aralık). */
class LeXiaAddonManifestTest {
    private fun read(hints: String): AddonManifestDto = LeXiaNuvio.moshi.adapter(AddonManifestDto::class.java).fromJson(
        """{"id":"a","name":"A","version":"1.0.0","behaviorHints":$hints,"resources":["stream"],"types":["movie"]}"""
    )!!

    @Test
    fun wrongHintsAreLeftOutAndTheRestIsRead() {
        for (hints in listOf("[]", "[{\"configurable\":true}]", "\"\"", "false", "0", "null")) {
            val manifest = read(hints)
            assertNull(hints, manifest.behaviorHints)
            assertEquals(hints, listOf<Any>("stream"), manifest.resources)
            assertEquals(hints, listOf("movie"), manifest.types)
        }
    }

    @Test
    fun rightHintsAreReadAsBefore() {
        val hints = read("""{"configurable":true,"configurationRequired":false,"other":[1]}""").behaviorHints!!
        assertEquals(true, hints.configurable)
        assertEquals(false, hints.configurationRequired)
        assertNull(hints.newEpisodeNotifications)
    }
}
