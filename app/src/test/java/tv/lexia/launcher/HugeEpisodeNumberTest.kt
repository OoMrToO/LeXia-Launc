package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 29 Aralık: an episode's id comes from the installed add-on and is kept as "last watched". One that ends in a number
 * too big for an episode ("show:1:20240115123456") threw wherever it was read, the home screen's cards among them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HugeEpisodeNumberTest {
    private val store get() = MediaPlaybackStore(ApplicationProvider.getApplicationContext<Application>())
    private val huge = "show:1:20240115123456"

    @Test fun theNextEpisodeOfItIsNotKnown() = assertNull(WatchMarks.next(store, "k", huge))

    @Test fun aFileIsNotCalledWrongForIt() = assertFalse(WrongFile.isWrong("Dizi S01E02 1080p", huge, "Dizi", "2024"))

    @Test fun thePageKeepsItsPlace() {
        val one = MediaEpisode(id = "show:1:1", title = "Bir", season = 1, episode = 1)
        assertNull(EpisodeReturn.target("episode:show:1:1", "", huge, listOf(one)))
    }

    @Test fun realOnesAreReadAsBefore() = assertEquals("tt1:12:1043", WatchMarks.next(store, "k", "tt1:12:1042"))
}
