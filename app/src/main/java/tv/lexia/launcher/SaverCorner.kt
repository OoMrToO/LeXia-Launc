package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.PorterDuff
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The screensaver's right-hand corner, the same on the home screen and over any page: the clock large and
 * bold, under it the day and the weather on one line (31 Aralık).
 */
internal class SaverCorner(a: Activity, private val ui: Ui, prefs: Prefs) : LinearLayout(a) {
    val clock = RollingClock(a, ui, 92, 800, C.TEXT)
    val weatherIcon = ImageView(a)
    private val temp = ui.text("", 25, C.TEXT, 700)
    private val day = ui.text("", 25, C.TEXT2, 600)
    private val foot = ui.hbox()

    init {
        orientation = VERTICAL
        gravity = Gravity.END
        clipChildren = false
        clock.use24 = prefs.clock24
        clock.warmAtNight = true
        clock.setShadow(ui.uf(24), ui.uf(3), Color.argb(150, 0, 0, 0))
        // The large clock grows from its bottom-right corner, so it stays inside the screen.
        clock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.pivotX = v.width.toFloat()
            v.pivotY = v.height.toFloat()
        }
        addView(clock)
        weatherIcon.setColorFilter(C.LIME, PorterDuff.Mode.SRC_IN)
        foot.gravity = Gravity.CENTER_VERTICAL
        foot.addView(day)
        foot.addView(weatherIcon, ui.ll(ui.u(32), ui.u(32), left = 24))
        foot.addView(temp, ui.ll(ui.wrap, ui.wrap, left = 9))
        for (t in listOf(day, temp)) t.setShadowLayer(ui.uf(16), 0f, ui.uf(2), Color.argb(150, 0, 0, 0))
        addView(foot, ui.ll(ui.wrap, ui.wrap, top = 2))
    }

    /** As chosen in the settings; [now]: the temperature ("" when it is not known). */
    fun style(prefs: Prefs, now: String, icon: Int) {
        clock.visibility = if (prefs.saverClock == 0) View.GONE else View.VISIBLE
        clock.scaleX = if (prefs.saverClock == 2) 1.6f else 1f
        clock.scaleY = clock.scaleX
        day.visibility = clock.visibility
        day.text = SimpleDateFormat("d MMMM EEEE", Locale("tr", "TR")).format(Date())
        val w = prefs.saverWeather && prefs.weather && now.isNotEmpty()
        temp.visibility = if (w) View.VISIBLE else View.GONE
        weatherIcon.visibility = if (w && icon != 0) View.VISIBLE else View.GONE
        temp.text = now
        if (icon != 0) weatherIcon.setImageResource(icon)
    }

    companion object {
        /** How far the words and this corner stand from the screen's edges. */
        const val SIDE = 84
        const val FOOT = 78
    }
}
