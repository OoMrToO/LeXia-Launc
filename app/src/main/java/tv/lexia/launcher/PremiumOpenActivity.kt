package tv.lexia.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nuvio.tv.LeXiaPlayerActivity

/**
 * A premium channel opening, as the drawing the owner chose: black, a soft light in the channel
 * kind's colour, the channel's logo large in the middle, its number and name, a thin line gliding
 * under them and "açılıyor…". Its links are asked for here (from the TV, as the add-on needs), the
 * player is started with the first; a link that does not show a picture within [QUICK_FAIL_MS]
 * gives way to the next copy's link ("Yedek yayın deneniyor…"). Back from the player: home again.
 */
class PremiumOpenActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var status: TextView
    private var ch: PremiumTv.Channel? = null
    private var ways: Iterator<PremiumTv.Way>? = null
    private val tried = HashSet<String>()
    private var failures = 0
    private var glide: ValueAnimator? = null
    @Volatile private var gone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
        val known = PremiumTv.byKey(key)
        if (known != null) {
            start(known)
        } else {
            // Opened before the home screen had the list (a restart): read the kept one first.
            setContentView(FrameLayout(this).apply { setBackgroundColor(Color.BLACK) })
            Thread {
                PremiumTv.cached(applicationContext)
                val c = PremiumTv.byKey(key)
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (c == null) finish() else start(c)
                }
            }.start()
        }
    }

    private fun start(c: PremiumTv.Channel) {
        ch = c
        PremiumTv.setLast(this, c.key)
        build(c)
        next()
    }

    private fun build(c: PremiumTv.Channel) {
        val k = c.kind.color
        val m = ui.match
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        val light = View(this)
        light.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = resources.displayMetrics.widthPixels * 0.42f
            setGradientCenter(0.5f, 0.47f)
            colors = intArrayOf(Color.argb(70, Color.red(k), Color.green(k), Color.blue(k)), Color.TRANSPARENT)
        }
        frame.addView(light, ui.fl(m, m))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        val logo = ImageView(this)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        col.addView(logo, ui.ll(ui.u(720), ui.u(220)))
        PremiumLook.into(this, logo, c.brand, ui.u(220))
        val line = LinearLayout(this)
        line.orientation = LinearLayout.HORIZONTAL
        line.gravity = Gravity.CENTER
        line.addView(ui.text("${c.number}", 34, Color.argb(130, 255, 255, 255), 700), ui.ll(ui.wrap, ui.wrap, right = 20))
        line.addView(ui.text(c.name, 34, Color.WHITE, 700))
        col.addView(line, ui.ll(ui.wrap, ui.wrap, top = 50))
        val track = FrameLayout(this)
        track.background = ui.round(Color.argb(30, 255, 255, 255), 3)
        track.clipToOutline = true
        val beam = View(this)
        beam.background = ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT,
            Color.TRANSPARENT, k, Fx.blend(k, Color.WHITE, 0.7f), k, Color.TRANSPARENT)
        track.addView(beam, ui.fl(ui.u(150), m))
        col.addView(track, ui.ll(ui.u(440), ui.u(6), top = 44))
        status = ui.text("açılıyor…", 28, Color.argb(180, 255, 255, 255), 500)
        status.gravity = Gravity.CENTER
        col.addView(status, ui.ll(ui.wrap, ui.wrap, top = 28))
        frame.addView(col, ui.fl(ui.wrap, ui.wrap, Gravity.CENTER))
        val foot = ui.text("PREMIUM KANALLAR  ·  ${c.kind.label.uppercase(java.util.Locale("tr", "TR"))}", 20, Color.argb(90, 255, 255, 255), 700)
        foot.letterSpacing = 0.2f
        val flp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        flp.bottomMargin = ui.u(64)
        frame.addView(foot, flp)
        setContentView(frame)
        if (!Fx.lite) {
            glide = ValueAnimator.ofFloat(-ui.uf(150), ui.uf(440)).apply {
                duration = 1400
                repeatCount = ValueAnimator.INFINITE // loop-ok: paused under the player (onPause), cancelled on leaving
                interpolator = LinearInterpolator()
                addUpdateListener { beam.translationX = it.animatedValue as Float }
                start()
            }
        } else {
            beam.translationX = ui.uf(145)
        }
    }

    /** The next link (asked for off the main thread), then the player; none left: the channel is off. */
    private fun next() {
        val c = ch ?: return
        Thread {
            val it = ways ?: PremiumTv.ways(c).iterator().also { ways = it }
            var way: PremiumTv.Way? = null
            try {
                while (it.hasNext()) {
                    val w = it.next()
                    if (tried.add(w.url)) { way = w; break }
                }
            } catch (e: Exception) {
            }
            runOnUiThread {
                if (isFinishing || gone) return@runOnUiThread
                if (way == null) fail() else play(c, way)
            }
        }.start()
    }

    private fun play(c: PremiumTv.Channel, w: PremiumTv.Way) {
        LeXiaPlayerActivity.progress = null
        // No film source page behind: the player does not look for another film source by itself.
        com.nuvio.tv.LeXiaRescue.options = null
        val i = LeXiaPlayerActivity.intent(
            this,
            streamUrl = w.url,
            title = c.name,
            contentId = "lexia-premium",
            contentType = "tv",
            videoId = "lexia-premium:${c.key}",
            logo = PremiumLook.assetUri(c.brand),
            headers = w.headers,
            streamName = c.name,
            addonName = "Premium kanallar"
        )
            .putExtra(LeXiaPlayerActivity.EXTRA_QUICK_FAIL, QUICK_FAIL_MS.toString())
            .putExtra(LeXiaPlayerActivity.EXTRA_RESCUE, LeXiaPlayerActivity.RESCUE_MANUAL)
        try {
            startActivityForResult(i, REQUEST)
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        } catch (e: Exception) {
            fail()
        }
    }

    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST) return
        if (resultCode == LeXiaPlayerActivity.RESULT_FAILED && ++failures < MAX_TRIES) {
            status.text = "Yedek yayın deneniyor…"
            next()
            return
        }
        if (resultCode == LeXiaPlayerActivity.RESULT_FAILED) fail() else finish()
    }

    private fun fail() {
        glide?.cancel()
        status.text = "Bu kanal şu an açılmıyor. Biraz sonra tekrar dene."
        status.postDelayed({ if (!isFinishing) finish() }, 3_000L)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }

    override fun onPause() {
        super.onPause()
        glide?.pause()
    }

    override fun onResume() {
        super.onResume()
        glide?.resume()
    }

    override fun onDestroy() {
        gone = true
        glide?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_KEY = "lexia.premium.key"
        private const val REQUEST = 7301
        private const val QUICK_FAIL_MS = 15_000L
        private const val MAX_TRIES = 6

        fun open(a: Activity, key: String) {
            a.startActivity(Intent(a, PremiumOpenActivity::class.java).putExtra(EXTRA_KEY, key))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }
}
