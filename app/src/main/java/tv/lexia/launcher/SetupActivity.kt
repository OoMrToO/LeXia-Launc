package tv.lexia.launcher

import android.app.Activity
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * First-run guide: one task per screen, OK to go on. Steps that are already done are left out,
 * so a set-up TV never sees it and a half-done one picks up where it stopped.
 */
class SetupActivity : Activity() {

    private enum class Step { WELCOME, PERMISSION, UPDATE, HOME, PERSONAL, TASTE, DONE }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var dots: LinearLayout
    private lateinit var icon: ImageView
    private lateinit var title: TextView
    private lateinit var body: TextView
    private lateinit var status: TextView
    private lateinit var buttons: LinearLayout
    private lateinit var page: LinearLayout

    private var steps: List<Step> = emptyList()
    private var index = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER
        // As the other pages: the home screen's picture, blurred and dim, when there is one already.
        val blur = Fx.backdrop
        root.background = if (blur != null) {
            android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.BitmapDrawable(resources, blur),
                android.graphics.drawable.ColorDrawable(Color.argb(ui.dimAlpha() + 70, 0, 0, 0))
            ))
        } else ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Color.parseColor("#1D2633"), Color.parseColor("#0B0D12"), Color.BLACK
        )
        page = ui.vbox()
        page.gravity = Gravity.CENTER_HORIZONTAL
        page.clipChildren = false
        page.clipToPadding = false
        // One glass card a step, like the home guide's cards.
        page.background = ui.glass(C.GLASS, D.PANEL, 2)
        page.setPadding(ui.u(90), ui.u(56), ui.u(90), ui.u(64))
        dots = ui.hbox()
        page.addView(dots, ui.ll(ui.wrap, ui.wrap, bottom = 50))
        icon = ImageView(this)
        // The step's mark on a round pane of glass with a soft light behind it, as in Ayarlar.
        val disc = FrameLayout(this)
        disc.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(Color.argb(46, 255, 255, 255), Color.argb(14, 255, 255, 255))
            gradientRadius = ui.uf(120)
            setStroke(maxOf(1, ui.u(1.5f)), Color.argb(40, 255, 255, 255))
        }
        disc.foreground = LiquidGlass(0, ui.uf(240), maxOf(1f, ui.uf(2)), strength = 0.9f)
        disc.addView(icon, FrameLayout.LayoutParams(ui.u(110), ui.u(110), Gravity.CENTER))
        page.addView(disc, ui.ll(ui.u(200), ui.u(200)))
        title = ui.text("", 52, C.TEXT, 800)
        title.letterSpacing = -0.02f
        title.gravity = Gravity.CENTER
        page.addView(title, ui.ll(ui.wrap, ui.wrap, top = 36))
        body = ui.text("", 25, C.TEXT2, 400)
        body.gravity = Gravity.CENTER
        body.maxWidth = ui.u(1150)
        body.setLineSpacing(0f, 1.35f)
        page.addView(body, ui.ll(ui.wrap, ui.wrap, top = 22))
        status = ui.text("", 23, C.TEXT2, 600)
        status.gravity = Gravity.CENTER
        page.addView(status, ui.ll(ui.wrap, ui.wrap, top = 22))
        buttons = PageLook.buttons(ui)
        buttons.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        // PageLook.add leaves room after each button; the same before the first keeps the row centred.
        buttons.setPadding(ui.u(32), 0, 0, 0)
        page.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 46))
        page.minimumWidth = ui.u(1300)
        root.addView(page, ui.ll(ui.wrap, ui.wrap))
        setContentView(root)

        steps = buildSteps()
        index = 0
        show()
    }

    private fun buildSteps(): List<Step> {
        val s = ArrayList<Step>()
        if (!prefs.setupStarted) s.add(Step.WELCOME)
        if (!Updater.canInstall(this)) s.add(Step.PERMISSION)
        if (BuildConfig.SETUP) s.add(Step.UPDATE)
        else if (HomeGuide.needed(this)) s.add(Step.HOME)
        s.add(Step.PERSONAL)
        if (!prefs.tasteAsked && prefs.genres.isEmpty()) s.add(Step.TASTE)
        s.add(Step.DONE)
        return s
    }

    override fun onResume() {
        super.onResume()
        // Coming back from the TV's settings: move on if that step is now done.
        val step = steps.getOrNull(index) ?: return
        if ((step == Step.PERMISSION && Updater.canInstall(this)) ||
            (step == Step.HOME && HomeButtonService.isOn(this))
        ) {
            status.text = "✓  Tamam"
            status.postDelayed({ next() }, 700)
        }
    }

    private fun next() {
        if (index < steps.size - 1) {
            index++
            show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (index > 0) {
            index--
            show()
        }
    }

    /** The step's main choice, filled with the film's colour as "İzle" (HomeLook). */
    private fun main(label: String, iconRes: Int, action: () -> Unit): View {
        val b = PageLook.main(ui, this, label, iconRes)
        b.setOnClickListener { action() }
        return b
    }

    /** Any other choice: round glass, named below. */
    private fun round(label: String, iconRes: Int, action: () -> Unit): View {
        val b = PageLook.round(ui, this, label, iconRes)
        b.setOnClickListener { action() }
        return b
    }

    private fun add(v: View) = PageLook.add(ui, buttons, v)

    private fun show() {
        val step = steps[index]
        prefs.setupStarted = true
        dots.removeAllViews()
        for (i in steps.indices) {
            val d = View(this)
            d.background = ui.round(if (i == index) Color.WHITE else Color.argb(70, 255, 255, 255), 5)
            dots.addView(d, ui.ll(ui.u(if (i == index) 34 else 10), ui.u(10), left = 6, right = 6))
        }
        status.text = ""
        buttons.removeAllViews()
        val skip = round("Atla", R.drawable.ic_next) { next() }

        when (step) {
            Step.WELCOME -> {
                setTexts(
                    R.drawable.ic_launcher, "LeXia'ya hoş geldin",
                    "Birkaç kısa adımda her şeyi hazırlayalım. Her adımı atlayabilir, " +
                        "sonra ayarlardan değiştirebilirsin."
                )
                add(main("Başla", R.drawable.ic_next) { next() })
            }
            Step.PERMISSION -> {
                setTexts(
                    R.drawable.ic_gear, "Güncelleme izni",
                    "Uygulamanın kendini güncelleyebilmesi için bir kez izin gerekiyor:\n" +
                        "Ayarlar › Uygulamalar › Güvenlik ve kısıtlamalar › Bilinmeyen kaynaklar › " +
                        "LeXia Launcher'ı aç.\nİzni verip geri dönünce kendiliğinden devam eder."
                )
                add(main("Ayarları aç", R.drawable.ic_gear) {
                    SystemSettings.open(this, SystemSettings.Screen.ALL)
                })
                add(skip)
            }
            Step.UPDATE -> {
                setTexts(
                    R.drawable.ic_search, "Tam sürümü kur",
                    "Kurulum sürümü yüklendi. Şimdi Ana Sayfa tuşu özelliği de olan tam sürümü " +
                        "indirip kuralım. Kurulum bitince bu ekran kaldığı yerden devam eder."
                )
                add(main("İndir ve kur", R.drawable.ic_update) { installFull() })
                add(skip)
            }
            Step.HOME -> {
                setTexts(
                    R.drawable.ic_tv, "Ana Sayfa tuşu",
                    "Google TV, kumandadaki Ana Sayfa tuşunu kendi ekranına bağlar. TV ayarlarında bir kez " +
                        "“LeXia Ana Sayfa tuşu”nu açınca tuş doğrudan bu ekranı açar. " +
                        (if (HomeGuide.restricted) "Üç" else "İki") + " kısa adım; birlikte yapalım."
                )
                add(main("Adım adım göster", R.drawable.ic_home) { HomeGuide.open(this) })
                add(skip)
            }
            Step.PERSONAL -> {
                setTexts(R.drawable.ic_gear, "Seni tanıyalım", personalText())
                add(main("Devam", R.drawable.ic_next) { next() })
                add(round("Adın", R.drawable.ic_info) {
                    Dialogs.input(this, "Adın", prefs.name) {
                        prefs.name = it
                        body.text = personalText()
                    }
                })
                add(round("Şehir", R.drawable.ic_compass) {
                    CityPicker.choose(this, prefs) { body.text = personalText() }
                })
            }
            Step.TASTE -> {
                prefs.tasteAsked = true
                setTexts(
                    R.drawable.ic_heart, "Ne tür filmler seversin?",
                    "Birkaç tür seç; ana ekrandaki öneriler ve “Sana göre” satırları ilk günden onlarla başlar. " +
                        "Sonra Ayarlar › Zevkin ve platformların'dan değiştirebilirsin."
                )
                buttons.addView(genreGrid())
            }
            Step.DONE -> {
                setTexts(
                    R.drawable.ic_tv, "Her şey hazır",
                    "• Bir uygulamaya basılı tutarak yerini değiştirebilirsin.\n" +
                        "• Aşağı inince Top 10, sinema ve Listem satırları var.\n" +
                        "• Sağ üstteki dişliden tüm ayarlara ulaşırsın."
                )
                add(main("Ana ekrana git", R.drawable.ic_home) {
                    prefs.setupDone = true
                    finish()
                    overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
                })
            }
        }
        buttons.getChildAt(0)?.requestFocus()

        page.alpha = 0f
        page.translationY = ui.uf(24)
        page.animate().alpha(1f).translationY(0f).setDuration(450)
            .setInterpolator(DecelerateInterpolator(2f)).start()
    }

    /** Every genre as a button that turns on and off, and "Devam" at the end. */
    private fun genreGrid(): View {
        val grid = ui.vbox()
        grid.gravity = Gravity.CENTER_HORIZONTAL
        grid.clipChildren = false
        val chosen = prefs.genres.toMutableSet()
        var line: LinearLayout? = null
        val all = Prefs.GENRES
        for ((i, g) in all.withIndex()) {
            if (i % 6 == 0) {
                line = ui.hbox()
                line.gravity = Gravity.CENTER
                line.clipChildren = false
                grid.addView(line, ui.ll(ui.wrap, ui.wrap, bottom = 14))
            }
            val b = ui.pill((if (g in chosen) "✓  " else "") + genreWord(g), 60, 22)
            b.setOnClickListener {
                if (!chosen.remove(g)) chosen.add(g)
                prefs.genres = chosen
                b.text = (if (g in chosen) "✓  " else "") + genreWord(g)
                status.text = if (chosen.isEmpty()) "" else "${chosen.size} tür seçildi"
            }
            line!!.addView(b, ui.ll(ui.wrap, ui.wrap, left = 7, right = 7))
        }
        val go = main("Devam", R.drawable.ic_next) { next() }
        grid.addView(go, ui.ll(ui.wrap, ui.u(76), top = 22))
        return grid
    }

    private fun setTexts(iconRes: Int, t: String, b: String) {
        icon.setImageResource(iconRes)
        // Line icons are drawn white; the colour emblem stays as it is.
        if (iconRes == R.drawable.ic_launcher) icon.clearColorFilter()
        else icon.setColorFilter(Color.argb(235, 255, 255, 255), PorterDuff.Mode.SRC_IN)
        title.text = t
        HomeLook.tintTitle(title, PageLook.tint())
        body.text = b
    }

    private fun personalText(): String {
        val name = prefs.name.ifEmpty { "—" }
        val city = prefs.city.ifEmpty { "Otomatik" }
        return "Karşılamada adınla seslenelim, hava durumu doğru şehirden gelsin.\n\n" +
            "Adın: $name     ·     Şehir: $city"
    }

    private fun installFull() {
        status.text = "Denetleniyor…"
        Updater.check(this) { newer ->
            if (newer != true) {
                status.text = if (newer == null) "Bağlantı yok, biraz sonra tekrar dene." else "Zaten en yeni sürüm."
                return@check
            }
            Updater.install(this) { status.text = it }
        }
    }
}
