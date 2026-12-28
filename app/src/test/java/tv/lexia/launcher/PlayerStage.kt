package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.Choreographer
import android.view.KeyEvent
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaCinema
import com.nuvio.tv.LeXiaImages
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.ui.screens.player.PlaybackTimelineState
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import com.nuvio.tv.ui.screens.player.TrackInfo
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.time.Duration

/**
 * The real player page, for the tests that look at it and press its keys. Without a [film] a [still]
 * lies over it: [state] and [time] put it in any moment of a film, [text] tells where a word is,
 * [shot] draws it. With one the film plays for real ([plays]; its sound on the clock [step] moves).
 */
internal class PlayerStage(
    still: Bitmap, logo: String? = null, series: Boolean = false, backdrop: String? = null, film: java.io.File? = null,
    private val line: Line = Line(), extra: android.content.Intent.() -> Unit = {}
) {
    /** The way between the film and its server, for a test that cuts it: everything goes, but for the bytes in [kept] while they are. */
    class Line {
        @Volatile private var whole = true
        /** Bytes of the film the server has not sent yet: who asks for them waits. */
        @Volatile var kept: IntRange = IntRange.EMPTY
        private val open = java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>()
        /** How many times it was asked for the film since it was mended. */
        val asked = java.util.concurrent.atomic.AtomicInteger()

        /** What is open closes and whoever comes is turned away. */
        fun cut() { whole = false; open.forEach { runCatching { it.close() } }; open.clear() }
        fun mend() { whole = true; asked.set(0) }
        internal fun takes(c: java.net.Socket): Boolean { if (!whole) return false; open += c; asked.incrementAndGet(); return true }
        internal fun left(c: java.net.Socket) { open -= c }
        internal fun send(o: java.io.OutputStream, bytes: ByteArray, from: Int, to: Int) {
            var at = from
            while (at <= to) {
                while (at in kept) Thread.sleep(20)
                val next = minOf(to, at + 4095, if (kept.isEmpty() || at > kept.first) Int.MAX_VALUE else kept.first - 1)
                o.write(bytes, at, next - at + 1); o.flush()
                at = next + 1
            }
        }
    }

    private val app = ApplicationProvider.getApplicationContext<Application>()
    /** The film's bytes as a video server gives them; without one a film that never starts and never ends (a dead address would bring the player's rescue in). */
    private val server = java.net.ServerSocket(0).also { s ->
        val bytes = film?.readBytes()
        Thread { while (true) { val c = runCatching { s.accept() }.getOrNull() ?: break; Thread { runCatching { c.use {
            if (!line.takes(c)) return@use
            val i = c.getInputStream().bufferedReader()
            val asked = generateSequence { i.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            val o = c.getOutputStream()
            if (bytes == null) {
                o.write("HTTP/1.1 200 OK\r\nContent-Type: video/x-matroska\r\nContent-Length: 4000000000\r\nAccept-Ranges: bytes\r\n\r\n".toByteArray()); o.flush()
                while (true) { o.write(0); o.flush(); Thread.sleep(1500) }
            }
            val (a, b) = asked.firstNotNullOfOrNull { Regex("(?i)range: bytes=(\\d+)-(\\d*)").find(it) }?.destructured?.let { (a, b) -> a.toInt() to (b.toIntOrNull() ?: bytes.lastIndex) } ?: (0 to bytes.lastIndex)
            val to = minOf(b, bytes.lastIndex)
            if (a > to) o.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */${bytes.size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            else {
                o.write("HTTP/1.1 206 Partial Content\r\nContent-Type: video/x-matroska\r\nAccept-Ranges: bytes\r\nContent-Range: bytes $a-$to/${bytes.size}\r\nContent-Length: ${to - a + 1}\r\nConnection: close\r\n\r\n".toByteArray())
                if (asked.first().startsWith("GET")) line.send(o, bytes, a, to)
            }
            o.flush()
        } }; line.left(c) }.apply { isDaemon = true }.start() } }.apply { isDaemon = true }.start()
    }
    private val control: org.robolectric.android.controller.ActivityController<LeXiaPlayerActivity>
    val page: LeXiaPlayerActivity

    init {
        freshCompose()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        warm()
        if (film != null) chip()
        // On the TV these come from the settings before the player opens; here a test before this one left them.
        for (kept in listOf("dialogueDb", "centreDb")) com.nuvio.tv.LeXiaSoundPath::class.java.getDeclaredField(kept).apply { isAccessible = true }.setInt(null, 0)
        com.nuvio.tv.LeXiaSoundCharacter.run { mode = ""; speaker = false; voiceDb = 0; stereoSource = false; ownMix = false; hall = "" }
        // Another test of this run may have asked for a picture already: the app sets its loader before anything does.
        Class.forName("coil3.SingletonImageLoader").getMethod("reset").invoke(null)
        LeXiaImages.install(app)
        LeXiaCinema.accent = ACCENT
        LeXiaCinema.description = "Bir film."
        LeXiaCinema.descriptionOf = if (series) "2:5" else ""
        val intent = LeXiaPlayerActivity.intent(
            app, "http://127.0.0.1:${server.localPort}/film.mkv", "Deneme Filmi", "tt0000001", if (series) "series" else "movie",
            "tt0000001" + if (series) ":2:5" else "", if (series) 2 else null, if (series) 5 else null, if (series) "Kayıp Mektup" else null,
            "2026", null, backdrop, logo, streamName = "Vidmody - 1080p", addonName = "Imu"
        ).putExtra(LeXiaPlayerActivity.EXTRA_AGE, "16+").putExtra(LeXiaPlayerActivity.EXTRA_SOUND, "wide").apply(extra)
        internet(on = true, app)
        control = Robolectric.buildActivity(LeXiaPlayerActivity::class.java, intent)
        page = control.setup().get()
        internet(on = true)
        // The picture is there once the page has made its video surface; the film's still goes over it.
        val end = System.currentTimeMillis() + 20_000
        while (surface() == null) { check(System.currentTimeMillis() < end) { "the player never showed its picture" }; if (film == null) playing(); step(60) }
        val s = surface()!!
        val frame = s.parent as android.view.ViewGroup
        for (i in 0 until frame.childCount) frame.getChildAt(i).let { if (it.javaClass == View::class.java) it.alpha = 0f }
        frame.addView(android.widget.ImageView(page).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setImageBitmap(still) },
            frame.indexOfChild(s) + 1, android.view.ViewGroup.LayoutParams(-1, -1))
    }

    /** What Android says of the line; without a word of it a test's TV has none. Each page has its own copy of the one who says it here. */
    fun internet(on: Boolean, vararg to: android.content.Context = arrayOf<android.content.Context>(app, page)) {
        for (who in to) {
            val cm = who.getSystemService(ConnectivityManager::class.java)
            val caps = ShadowNetworkCapabilities.newInstance()
            if (on) for (c in listOf(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_VALIDATED)) shadowOf(caps).addCapability(c)
            shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        }
    }

    /** Another page comes over the player, and goes again. */
    fun away() { control.pause().stop() }
    fun back() { control.restart().start().resume() }

    fun close() {
        page.finish()
        runCatching { vm.exoPlayer?.release() }
        control.pause().stop().destroy()
        PlayerStores.forget()
        freshDecoders()
        runCatching { server.close() }
        LeXiaCinema.accent = 0; LeXiaCinema.description = ""; LeXiaCinema.descriptionOf = ""
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun surface() = views(page.window.decorView).firstOrNull { it is android.view.SurfaceView }
    private val vm get() = LeXiaPlayerActivity::class.java.getDeclaredField("playerViewModel").apply { isAccessible = true }.get(page) as PlayerViewModel
    private val controller: Any get() = PlayerViewModel::class.java.methods.first { it.name.startsWith("getController") }.invoke(vm)!!
    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(name: String) = controller.javaClass.methods.first { it.name.startsWith("get$name") && it.parameterCount == 0 }.invoke(controller) as MutableStateFlow<T>

    val now: PlayerUiState get() = flow<PlayerUiState>("_uiState").value
    val exo: androidx.media3.exoplayer.ExoPlayer? get() = vm.exoPlayer
    fun tell(setter: String, value: Any?) { controller.javaClass.methods.first { it.name.startsWith(setter) && it.parameterCount == 1 }.invoke(controller, value) }
    /** What the player itself has under [getter]. */
    fun said(getter: String): Any? = controller.javaClass.methods.first { it.name.startsWith(getter) && it.parameterCount == 0 }.invoke(controller)
    fun event(e: com.nuvio.tv.ui.screens.player.PlayerEvent) = vm.onEvent(e)
    /** This film again from another address, as the list of sources gives it. */
    fun source(name: String) = com.nuvio.tv.domain.model.Stream(name, null, null, "http://127.0.0.1:${server.localPort}/${name.hashCode()}.mkv", null, null, null, null, null, name, null)
    /** The episode after this one, as the player learns it from the net. */
    fun next(v: com.nuvio.tv.domain.model.Video) { controller.javaClass.methods.first { it.name.startsWith("setNextEpisodeVideo") }.invoke(controller, v) }
    /** The film's marks (its beginning, its credits), as the player gets them from the net. */
    fun marks(vararg m: com.nuvio.tv.data.repository.SkipInterval) =
        controller.javaClass.methods.first { it.name.startsWith("setSkipIntervals") }.invoke(controller, m.toList())

    /** Until the film's picture is on. The stand-in decoder shows none, so the player hears of its first frame from here. */
    fun plays(): Boolean {
        val address = page.intent.getStringExtra("streamUrl")
        if (!until(30_000) { exo?.let { it.playbackState == androidx.media3.common.Player.STATE_READY && it.currentMediaItem?.localConfiguration?.uri.toString() == address } == true }) return false
        firstFrame()
        return until(10_000) { now.let { it.isPlaying && !it.isBuffering && !it.showLoadingOverlay } }
    }

    fun firstFrame() {
        val screen = android.view.Surface(android.graphics.SurfaceTexture(0))
        val player = exo!!.apply { setVideoSurface(screen) }
        val frames = generateSequence<Class<*>>(player.javaClass) { it.superclass }
            .firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == "componentListener" } }.apply { isAccessible = true }.get(player)!!
        frames.javaClass.getMethod("onRenderedFirstFrame", Any::class.java, Long::class.javaPrimitiveType).apply { isAccessible = true }.invoke(frames, screen, 0L)
    }

    /** What the remote stands on: its words (or its picture's name), "" when nothing on the page has it. */
    fun chosen(): String {
        fun words(n: SemanticsNode): List<String> = listOfNotNull(n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text },
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("")).filter { it.isNotEmpty() } + n.children.flatMap(::words)
        return nodes().filter { it.config.getOrNull(SemanticsProperties.Focused) == true }.minByOrNull { it.size.width.toLong() * it.size.height }
            ?.let { n -> words(n).joinToString(" | ").ifEmpty { "?${n.size.width}x${n.size.height}" } } ?: ""
    }

    fun state(f: (PlayerUiState) -> PlayerUiState) { val u = flow<PlayerUiState>("_uiState"); u.value = f(u.value) }
    fun time(at: Long, of: Long, ahead: Long = 90_000) { flow<PlaybackTimelineState>("_playbackTimeline").value = PlaybackTimelineState(at, of, at + ahead) }

    /** The film runs, nothing over it but what [f] puts there. */
    fun playing(f: (PlayerUiState) -> PlayerUiState = { it }) = state {
        f(it.copy(
            isPlaying = true, isBuffering = false, showLoadingOverlay = false, error = null, showControls = false, showPauseOverlay = false,
            showSeekOverlay = false, showAudioOverlay = false, showSourcesPanel = false, showEpisodesPanel = false, activeSkipInterval = null,
            postPlayMode = null, showParentalGuide = false,
            audioTracks = listOf(TrackInfo(0, "Türkçe", "tr", codec = "Dolby Digital+", channelCount = 6, isSelected = true), TrackInfo(1, "English", "en", codec = "Dolby Digital+", channelCount = 6)),
            subtitleTracks = listOf(TrackInfo(0, "Türkçe", "tr"), TrackInfo(1, "English", "en")), selectedAudioTrackIndex = 0
        ))
    }

    /** What works on the sound on its way to the speaker now ("NightModeAudioProcessor"…), in order. */
    fun soundWork(): List<String> {
        fun field(o: Any, name: String): Any? {
            var c: Class<*>? = o.javaClass
            while (c != null) { c.declaredFields.firstOrNull { it.name == name }?.let { it.isAccessible = true; return it.get(o) }; c = c.superclass }
            return null
        }
        var sink: Any? = controller.javaClass.methods.first { it.name.startsWith("getPlaybackSpeedAwareAudioSink") }.invoke(controller)
        while (sink != null && field(sink, "audioProcessingPipeline") == null) sink = field(sink, "sink")
        val line = field(sink ?: return emptyList(), "audioProcessingPipeline") ?: return emptyList()
        return (field(line, "activeAudioProcessors") as List<*>).map { it!!.javaClass.name.substringAfterLast('.') }
    }

    /** One frame on the TV's clock: put together, then laid out (a test's window never draws by itself, and Compose lays out as it draws). */
    fun frame() {
        // Who tells Compose of a changed state belongs to the first test's screen clock too ([freshCompose]).
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)); roots().forEach { it.measureAndLayoutForTest() }
    }
    private fun roots() = views(page.window.decorView).filterIsInstance<RootForTest>()

    /** [ms] go by on the TV's clock, frame by frame, with [f] said again before each (the player's own watch may change the state). */
    fun step(ms: Long, f: () -> Unit = {}) { var t = 0L; while (t < ms) { f(); frame(); Thread.sleep(3); t += 16 } }

    /** Frames until [done], at most [ms] of real time, three times that on a machine with other work. */
    fun until(ms: Long = 10_000, f: () -> Unit = {}, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms * 3
        while (!done()) { if (System.currentTimeMillis() > end) return false; f(); frame(); Thread.sleep(3) }
        return true
    }

    /** The controls stay: the player takes them away three seconds of real time after the last key, which on a busy machine is any moment. */
    fun stay() { (controller.javaClass.methods.first { it.name.startsWith("getHideControlsJob") }.invoke(controller) as kotlinx.coroutines.Job?)?.cancel() }

    fun key(k: Int) { for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) page.dispatchKeyEvent(KeyEvent(a, k)) }

    /**
     * The other engine (mpv) is a library of the TV's own processor; without it here its screen brought down the
     * drawing of the whole page, unseen, and what came after was tested on a page that stood still (pr-build, 28
     * Aralık). This one takes every word and plays nothing.
     */
    @org.robolectric.annotation.Implements(className = "is.xyz.mpv.MPV")
    class OtherEngine {
        companion object {
            @JvmStatic @org.robolectric.annotation.Implementation fun __staticInitializer__() = Unit
        }
    }

    fun shot(): Bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { page.window.decorView.draw(Canvas(it)) }

    private fun nodes(): List<SemanticsNode> {
        val all = ArrayList<SemanticsNode>()
        fun walk(n: SemanticsNode) { all += n; n.children.forEach(::walk) }
        roots().forEach { walk(it.semanticsOwner.unmergedRootSemanticsNode) }
        return all
    }

    /** Where a word stands on the screen, in pixels; null when it is not there. */
    fun text(of: String): Rect? = texts().firstOrNull { it.first == of }?.second

    /** Every word on the page with its whole place (also what a list's edge cuts off). */
    fun texts(): List<Pair<String, Rect>> = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.takeIf { it.isNotEmpty() }?.let { it to place(n) } }

    /** Every described picture on the page with its place. */
    fun pictures(): List<Pair<String, Rect>> = nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("")?.takeIf { it.isNotEmpty() }?.let { it to place(n) } }

    private fun place(n: SemanticsNode) = Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat()))

    companion object {
        /** The drawing library opens here, on this thread: opened by a picture loader's thread it brought the whole run down. */
        private fun warm() {
            val b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            Canvas(b).drawText("a", 0f, 5f, android.graphics.Paint().apply {
                shader = android.graphics.LinearGradient(0f, 0f, 8f, 8f, intArrayOf(1, 2), floatArrayOf(0f, 1f), android.graphics.Shader.TileMode.CLAMP)
            })
            // Read from a file too: that way in is the one that failed on another thread.
            val f = java.io.File.createTempFile("ilk", ".png")
            f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(f)); f.delete()
            android.graphics.Matrix().setValues(FloatArray(9))
            android.graphics.Path().op(android.graphics.Path(), android.graphics.Path.Op.UNION)
        }

        val ACCENT = Color.parseColor("#D9A15B")

        /** A TV that shows H.264 and plays AAC: the stand-ins take what comes, show no picture and give silence as long as the sound was. */
        private fun chip() {
            fun add(name: String, f: android.media.MediaFormat, level: android.media.MediaCodecInfo.CodecProfileLevel, colours: IntArray?) =
                org.robolectric.shadows.ShadowMediaCodecList.addCodec(org.robolectric.shadows.MediaCodecInfoBuilder.newBuilder().setName(name).setCapabilities(
                    org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(f).setProfileLevels(arrayOf(level))
                        .apply { colours?.let { setColorFormats(it) } }.build()).build())
            fun level(p: Int, l: Int) = android.media.MediaCodecInfo.CodecProfileLevel().apply { profile = p; level = l }
            add("c2.test.avc.decoder", android.media.MediaFormat.createVideoFormat("video/avc", 1920, 1080),
                level(android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh, android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel51),
                intArrayOf(android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible))
            add("c2.test.aac.decoder", android.media.MediaFormat.createAudioFormat("audio/mp4a-latm", 48_000, 6),
                level(android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC, 0), null)
            freshDecoders()
            org.robolectric.shadows.ShadowMediaCodec.addDecoder("c2.test.avc.decoder", org.robolectric.shadows.ShadowMediaCodec.CodecConfig(1 shl 20, 16) { i, o -> i.position(i.limit()); o.put(0) })
            org.robolectric.shadows.ShadowMediaCodec.addDecoder("c2.test.aac.decoder", org.robolectric.shadows.ShadowMediaCodec.CodecConfig(1 shl 14, 1 shl 14, object : org.robolectric.shadows.ShadowMediaCodec.CodecConfig.Codec {
                private var channels = 2
                override fun onConfigured(f: android.media.MediaFormat, s: android.view.Surface?, c: android.media.MediaCrypto?, flags: Int) { channels = f.getInteger(android.media.MediaFormat.KEY_CHANNEL_COUNT) }
                override fun process(i: java.nio.ByteBuffer, o: java.nio.ByteBuffer) { i.position(i.limit()); o.put(ByteArray(2048 * channels)) }
            }))
        }

        /**
         * What this TV can play is asked once and kept for the whole JVM: after a test without any decoder the film ran
         * on without picture and sound (25 Aralık, the whole suite in one run). Asked again.
         */
        fun freshDecoders() = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.clearDecoderInfoCache()

        /**
         * Compose's screen clock belongs to the first test's Choreographer in this JVM; a page of a
         * later test would never draw a second frame. A new one on this test's own Choreographer.
         */
        fun freshCompose() {
            val c = Class.forName("androidx.compose.ui.platform.AndroidUiDispatcher")
            val made = c.getDeclaredConstructor(Choreographer::class.java, android.os.Handler::class.java).apply { isAccessible = true }
                .newInstance(Choreographer.getInstance(), androidx.core.os.HandlerCompat.createAsync(Looper.getMainLooper())) as kotlin.coroutines.CoroutineContext
            val clock = c.getMethod("getFrameClock").invoke(made) as kotlin.coroutines.CoroutineContext
            c.declaredFields.first { Lazy::class.java.isAssignableFrom(it.type) }.apply { isAccessible = true }.get(null)!!.let { main ->
                main.javaClass.getDeclaredField("_value").apply { isAccessible = true }.set(main, made + clock)
            }
        }
    }
}
