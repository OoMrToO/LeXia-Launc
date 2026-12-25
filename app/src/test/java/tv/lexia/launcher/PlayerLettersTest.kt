package tv.lexia.launcher

import android.app.Application
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaFonts
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The player's words come from the letters home already holds: nothing is read twice, every weight is itself. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class PlayerLettersTest {
    @Test fun everyWeightIsHomesOwn() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val family = createFontFamilyResolver(app)
        for (w in listOf(400, 500, 600, 700, 800)) assertSame("$w", Ui(app).font(w), family.resolve(LeXiaFonts.Inter, FontWeight(w)).value)
    }
}
