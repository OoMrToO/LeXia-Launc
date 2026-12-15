package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** An episode card never shows an empty box ([EpisodeStill]). */
class EpisodeStillTest {
    @Test fun pictureComesFromWhatIsKnown() {
        assertEquals(EpisodeStill.Kind.STILL, EpisodeStill.kind("/s.jpg", "/b.jpg"))
        assertEquals(EpisodeStill.Kind.BACKDROP, EpisodeStill.kind("", "/b.jpg"))
        assertEquals(EpisodeStill.Kind.CARD, EpisodeStill.kind("", ""))
        assertEquals(EpisodeStill.Kind.CARD, EpisodeStill.kind("  ", ""))
    }
}
