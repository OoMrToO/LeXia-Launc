package tv.lexia.launcher

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Bell notices that come down at the top of the home screen (kullanıcı, 25 Aralık: "birbirine giriyor peş peşe olunca"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CapsuleTest {
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun texts(v: View): List<String> =
        (if (v is TextView && v.text.isNotEmpty()) listOf(v.text.toString()) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    private fun page(): Activity = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get().also { it.setContentView(FrameLayout(it)) }
    private fun on(a: Activity) = texts(a.findViewById(android.R.id.content))

    @After fun tearDown() = NoticeCapsule.off()

    @Test fun oneAfterTheOther() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki", "Üç")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        val order = ArrayList<String>()
        for (i in 1..200) {
            idle(100)
            val now = on(a)
            assertTrue("two at once: $now", now.size <= 1)
            now.firstOrNull()?.let { if (order.lastOrNull() != it) order += it }
        }
        assertEquals(listOf("Bir", "İki", "Üç"), order)
        assertEquals("each is told when it is seen", order, told)
        assertEquals(emptyList<String>(), on(a))
    }

    /** The bell is counted again at every return: what already waits its turn is not put in once more. */
    @Test fun theSameIsNotSaidTwice() {
        val a = page()
        repeat(3) { NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "Bir")); NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "İki")) }
        val order = ArrayList<String>()
        for (i in 1..200) { idle(100); on(a).firstOrNull()?.let { if (order.lastOrNull() != it) order += it } }
        assertEquals(listOf("Bir", "İki"), order)
    }

    /** The bell is opened: everything is read there. What has not come down yet was not told. */
    @Test fun theyMakeWayForTheBell() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        idle(1_000)
        NoticeCapsule.off()
        idle(8_000)
        assertEquals(emptyList<String>(), on(a))
        assertEquals(listOf("Bir"), told)
        NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "Üç"))
        idle(500)
        assertEquals(listOf("Üç"), on(a))
    }

    /** Another page is in front when its turn comes. */
    @Test fun notOnAPageThatIsGone() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        idle(500)
        a.finish()
        idle(8_000)
        assertEquals(listOf("Bir"), told)
        val b = page()
        NoticeCapsule.say(b, NoticeCapsule.Word(R.drawable.ic_bell, "Yeni"))
        idle(500)
        assertEquals(listOf("Yeni"), on(b))
    }
}
