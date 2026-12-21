package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundCharacterTest {
    @Test fun fromTheGenresAlone() {
        assertEquals(SoundCharacter.WIDE, SoundCharacter.of(listOf("Bilim-Kurgu", "Dram"), false))
        assertEquals(SoundCharacter.WIDE, SoundCharacter.of(listOf("Aksiyon"), true))
        assertEquals(SoundCharacter.DIALOGUE, SoundCharacter.of(listOf("Dram", "Romantik"), false))
        assertEquals(SoundCharacter.DIALOGUE, SoundCharacter.of(emptyList(), true))
        assertEquals("", SoundCharacter.of(listOf("Belgesel", "Savaş"), false))
        assertEquals("", SoundCharacter.of(listOf("Müzik"), false))
        assertEquals("", SoundCharacter.of(emptyList(), false))
    }
}
