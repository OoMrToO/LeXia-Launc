package tv.lexia.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * A trailer behind a page (home screen, screensaver, film page...) in YouTube's own embedded
 * player, for when YouTube will not hand its streams to LeXia (20 Aralık 2026: "bot olmadığınızı
 * doğrulayın" to every app, see [YouTubeStreams.blocked]). A browser still gets the embedded
 * player, so the trailers keep playing.
 *
 * The frame is taller than the stage so YouTube's title (top) and logo (bottom) fall outside it;
 * the view never takes focus (the remote stays with the page). The page reports through its title:
 * "p|<channel>" playing (the channel tells an official trailer), "end" its end (or its end card),
 * "e:<code>" an error, "t:<seconds>" where it is.
 */
internal class HeroWeb(private val activity: Activity, private val stage: FrameLayout) {

    var view: WebView? = null
        private set

    /** Playing (channel name), ended, failed; only for the trailer of the latest [play]. */
    var onPlaying: ((String) -> Unit)? = null
    var onEnd: (() -> Unit)? = null
    var onError: (() -> Unit)? = null

    /** The picture YouTube chose ("hd1080", "hd720"...), when it says. */
    var quality = ""
        private set

    val shrink: Float get() = HeroWeb.shrink

    /** Where the trailer is, in seconds, as last reported. */
    var at = 0
        private set

    private var loaded = false

    /** The page's YouTube player is ready ("r"); until then a new trailer only waits in `want`. */
    private var ready = false
    private var loadedAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensure(): WebView? {
        view?.let { return it }
        val w = try { WebView(activity) } catch (_: Throwable) { null } ?: return null
        w.setBackgroundColor(Color.BLACK)
        w.isFocusable = false
        w.isFocusableInTouchMode = false
        w.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        w.alpha = 0f
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setSupportZoom(false)
        w.webViewClient = object : WebViewClient() {
            // Nothing inside the player opens another page.
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = true

            // The web engine's own process died (it crashed, or the TV took its memory back). Unhandled,
            // Android ends LeXia with it: the player goes instead and the trailer counts as failed.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                gone(view)
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, raw: String?) {
                // A page already let go (released, or its engine gone) says nothing to the new one.
                if (view !== this@HeroWeb.view) return
                // Each message carries a number ("…#12"): the same message twice (the next trailer from
                // the same channel) is still a new title, which the page would otherwise not report.
                val t = raw?.substringBeforeLast('#')
                when {
                    t == null -> Unit
                    t == "r" -> ready = true
                    t.startsWith("p|") -> onPlaying?.invoke(t.substring(2))
                    t.startsWith("t:") -> {
                        val parts = t.substring(2).split(':')
                        at = parts[0].toIntOrNull() ?: at
                        parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { quality = it }
                    }
                    t == "end" -> onEnd?.invoke()
                    t.startsWith("e:") -> onError?.invoke()
                }
            }
        }
        stage.addView(w, FrameLayout.LayoutParams(-1, -1))
        view = w
        return w
    }

    private fun size(w: WebView) = fit(w, stage)

    /** Counts late frames for the first 20 seconds of a trailer. */
    fun watchFrames() = watch(stage)

    /** The web engine went away under the page: forget the view, tell the trailer it failed. */
    private fun gone(w: WebView) {
        try { stage.removeView(w) } catch (_: Throwable) {}
        try { w.destroy() } catch (_: Throwable) {}
        // An older page (already let go): the trailer playing now is not its.
        if (view !== w) return
        stage.removeCallbacks(idleRelease)
        view = null
        loaded = false
        ready = false
        val now = System.currentTimeMillis()
        restUntil = restAfter(lastGone, now, restUntil)
        lastGone = now
        val failed = onError
        onPlaying = null
        onEnd = null
        onError = null
        // Told after this call: the engine is still tearing down, a new page made inside it could go too.
        if (failed != null) stage.post(failed)
    }

    /** Starts [id] from [startSec], silent; [subtitles]: Turkish captions when the video has them. False without a web view. */
    fun play(id: String, startSec: Int, subtitles: Boolean): Boolean {
        stage.removeCallbacks(idleRelease)
        // The engine went twice in a short while: the picture alone, until it has rested.
        if (System.currentTimeMillis() < restUntil) return false
        // A page whose YouTube player never came (its script did not load): made again, not asked forever.
        if (loaded && !ready && System.currentTimeMillis() - loadedAt > STUCK_MS) release()
        val w = ensure() ?: return false
        val key = id.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(64)
        at = startSec
        quality = ""
        size(w)
        w.animate().cancel()
        w.alpha = 0f
        w.scaleX = maxOf(1f, shrink); w.scaleY = maxOf(1f, shrink)
        w.visibility = View.VISIBLE
        if (loaded) {
            w.evaluateJavascript("subsOn=$subtitles;go('$key',$startSec)", null)
            return true
        }
        loaded = true
        ready = false
        loadedAt = System.currentTimeMillis()
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#w{position:fixed;left:0;top:-20vh;width:100vw;height:140vh;pointer-events:none}#w iframe{width:100%;height:100%;border:0}</style>
            </head><body><div id="w"><div id="p"></div></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            var subsOn=$subtitles,want={v:'$key',s:$startSec};
            ${SUBS_JS}
            ${TrailerTrim.JS}
            ${PAGE_JS}
            </script></body></html>
        """.trimIndent()
        w.loadDataWithBaseURL(Net.OLD_SITE + "/", html, "text/html", "utf-8", null)
        return true
    }

    /** The trailer's captions on or off now (off while its sound is heard, as LeXia's own captions). */
    fun subtitles(on: Boolean) {
        view?.evaluateJavascript("subsOn=$on;if(pl&&ready)subs(pl)", null)
    }

    /** The trailer's sound to [level] (0..1) over [ms]. */
    fun volume(level: Float, ms: Int) {
        view?.evaluateJavascript("vol(${(level * 100).toInt().coerceIn(0, 100)},$ms)", null)
    }

    /** Nothing played for a while: the web player goes, so the TV's memory is free (made again when needed). */
    private val idleRelease = Runnable { release() }

    /** Stops the trailer; the view fades out and waits for the next one (45 seconds at most). */
    fun stop() {
        val w = view ?: return
        stage.removeCallbacks(idleRelease)
        stage.postDelayed(idleRelease, 45_000)
        onPlaying = null
        onEnd = null
        onError = null
        w.evaluateJavascript("halt()", null)
        w.animate().cancel()
        if (w.alpha > 0f) w.animate().alpha(0f).setDuration(600).withEndAction { w.visibility = View.INVISIBLE }.start()
        else w.visibility = View.INVISIBLE
    }

    fun release() {
        stage.removeCallbacks(idleRelease)
        val w = view ?: return
        view = null
        loaded = false
        ready = false
        try {
            stage.removeView(w)
            w.stopLoading()
            w.destroy()
        } catch (_: Throwable) {}
    }

    companion object {
        private const val LATE_FRAMES = 30

        /** A page whose YouTube player is not ready this long after loading is made again. */
        private const val STUCK_MS = 15_000L

        /** Two engine losses this close together: no web player for [REST_MS] (no crash after crash). */
        internal const val CRASH_WINDOW_MS = 10 * 60_000L
        internal const val REST_MS = 10 * 60_000L

        /** For the whole app: every row's player shares the one web engine. Main thread only. */
        private var lastGone = 0L
        private var restUntil = 0L

        /** When the web player may play again, after a loss at [now] (the one before at [prev]). */
        internal fun restAfter(prev: Long, now: Long, until: Long): Long =
            if (prev > 0L && now - prev < CRASH_WINDOW_MS) maxOf(until, now + REST_MS) else until

        /**
         * The page's own script (after [SUBS_JS], with `subsOn` and `want` set first). The trailer
         * asked for last is always the one that plays: one asked while YouTube's player is still
         * loading waits in `want` and starts when it is ready (20 Aralık: the home screen moved to
         * another film while the first page loaded, and the first film's trailer came up behind it).
         * Tested in scripts/test_heroweb.js.
         */
        const val PAGE_JS = """var pl=null,ready=false,said=false,begun=false,over=false,who='',what='',fading=null,tick=null,soon=null,seq=0;
            function say(m){document.title=m+'#'+(++seq);}
            function onYouTubeIframeAPIReady(){
              var w=want||{v:'',s:0};
              pl=new YT.Player('p',{videoId:w.v,playerVars:{autoplay:0,mute:1,controls:0,rel:0,playsinline:1,iv_load_policy:3,modestbranding:1,fs:0,disablekb:1,cc_load_policy:0,cc_lang_pref:'tr',hl:'tr',start:w.s},
                events:{
                  onReady:function(e){ready=true;say('r');try{e.target.mute();e.target.setVolume(0);}catch(x){}
                    if(!want)return;
                    if(want.v!==w.v||want.s!==w.s)start(want);else{run();e.target.playVideo();}},
                  onApiChange:function(e){subs(e.target);},
                  onStateChange:function(e){
                    // Melting away already ("end" told): not a start.
                    if(e.data===1&&over)return;
                    if(e.data===1&&!said){if(!want){try{pl.stopVideo();}catch(x){}return;}
                      var d={};try{d=pl.getVideoData()||{};}catch(x){}
                      var a=String(d.author||'');var len=0,now=0;try{len=pl.getDuration();now=pl.getCurrentTime()||0;}catch(x){}
                      // What the channel puts around the trailer ([TrailerTrim]): its logo first, a card at the end.
                      who=a;what=d.title;var tr=lexiaTrim(a,d.title,len);
                      if(!begun){begun=true;
                        // Past the logo before anything is shown; told once the film itself plays.
                        if(now<tr.from-0.3){var w=want;pl.seekTo(tr.from,true);
                          setTimeout(function(){try{if(want===w&&!said&&pl.getPlayerState()===1)shown(a);}catch(x){}},900);return;}}
                      shown(a);}
                    // YouTube's own end shows its other videos: covered.
                    else if(e.data===0){veil(true);if(said)ended();}},
                  onError:function(e){say('e:'+e.data);}
                }});
            }
            function shown(a){said=true;say('p|'+a);subs(pl);setTimeout(function(){subs(pl);},2000);}
            // Every two seconds while a trailer plays, nothing while stopped (the TV is not kept busy).
            function run(){clearInterval(tick);
              tick=setInterval(function(){if(!pl||!pl.getCurrentTime||!said)return;var t=0;try{t=pl.getCurrentTime();}catch(x){return;}
                var q='';try{q=pl.getPlaybackQuality()||'';}catch(x){}
                say('t:'+Math.floor(t)+':'+q);
                if(left()<2.2)last();},2000);}
            // To its last moment ("şu tarihte sinemalarda" stands there; 23 Aralık: it went 3.5 seconds early):
            // up to the channel's own card, else to the end but for the blink the picture melts away in.
            // The length is asked each time: YouTube knows it exactly only once the trailer plays.
            function left(){var len=0,t=0;try{len=pl.getDuration();t=pl.getCurrentTime();}catch(x){}if(!(len>10))return 99;
              var to=lexiaTrim(who,what,len).to;return (to>0?to:len-0.4)-t;}
            function last(){clearTimeout(soon);if(!said)return;var l=left();if(l>0.05){soon=setTimeout(last,Math.max(150,l*1000));return;}
              // Its last frames go on slowly while it melts away; paused or over, YouTube would draw on it.
              try{pl.setPlaybackRate(0.25);}catch(x){}ended();}
            function ended(){said=false;over=true;clearInterval(tick);clearTimeout(soon);say('end');}
            function veil(on){try{document.getElementById('w').style.opacity=on?0:1;}catch(x){}}
            function subs(p){lexiaSubs(p,subsOn);}
            function start(w){run();try{pl.mute();pl.setVolume(0);}catch(x){}pl.loadVideoById({videoId:w.v,startSeconds:w.s});}
            function go(v,s){said=false;begun=false;over=false;clearTimeout(soon);veil(false);subTries=0;fit(false);document.title='';want={v:v,s:s};if(!pl||!ready||!pl.loadVideoById)return;start(want);}
            function vol(t,ms){clearInterval(fading);if(!pl||!pl.setVolume)return;if(t>0)pl.unMute();var v=0;try{v=pl.isMuted()?0:pl.getVolume();}catch(x){}
              var n=Math.max(1,Math.round(ms/50)),d=(t-v)/n,k=0;
              fading=setInterval(function(){k++;v+=d;try{pl.setVolume(Math.max(0,Math.min(100,Math.round(v))));}catch(x){}if(k>=n){clearInterval(fading);if(t<=0)try{pl.mute();}catch(x){}}},50);}
            function halt(){said=false;want=null;clearInterval(tick);clearTimeout(soon);clearInterval(fading);try{if(pl)pl.stopVideo();}catch(x){}}"""

        /**
         * How much smaller than its place an embedded player is drawn, then enlarged (1 = full
         * size). YouTube picks the picture by the player's size: a TV that stutters gets a lighter
         * picture (720p, then 540p) instead of dropped frames. For the run, on every screen.
         */
        @Volatile var shrink = 1f
            private set

        /** [w] drawn [shrink] times smaller than [parent] and enlarged back to fill it. */
        fun fit(w: View, parent: View) {
            val pw = parent.width
            val ph = parent.height
            if (shrink <= 1f || pw <= 0 || ph <= 0) {
                if (w.layoutParams?.width != -1) w.layoutParams = FrameLayout.LayoutParams(-1, -1)
                w.scaleX = 1f; w.scaleY = 1f
                return
            }
            w.layoutParams = FrameLayout.LayoutParams((pw / shrink).toInt(), (ph / shrink).toInt())
            w.pivotX = 0f
            w.pivotY = 0f
            w.scaleX = shrink
            w.scaleY = shrink
        }

        private var lateFrames = 0
        private var lastFrame = 0L
        private var watching = false
        private val frames = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (!watching) return
                if (lastFrame > 0 && now - lastFrame > 50_000_000L) lateFrames++
                lastFrame = now
                if (lateFrames >= LATE_FRAMES && shrink < 2f) {
                    // Stutters at this size: the next trailers lighter.
                    shrink = if (shrink < 1.5f) 1.5f else 2f
                    watching = false
                    return
                }
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }

        /** Counts the frames drawn late during the first 20 seconds of an embedded trailer (main thread). */
        fun watch(any: View) {
            lateFrames = 0
            lastFrame = 0L
            if (watching) return
            watching = true
            android.view.Choreographer.getInstance().postFrameCallback(frames)
            any.postDelayed({ watching = false }, 20_000)
        }

        @Volatile private var warmed = false

        /**
         * Readies the TV's web engine while nothing else happens (the main thread idle), so the first
         * trailer in the embedded player does not stall the screen while the engine loads.
         */
        fun warm(ctx: android.content.Context) {
            if (warmed) return
            warmed = true
            val app = ctx.applicationContext
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.os.Looper.myQueue().addIdleHandler {
                    try { android.webkit.WebSettings.getDefaultUserAgent(app) } catch (_: Throwable) {}
                    false
                }
            }
        }

        /**
         * Subtitles in YouTube's embedded player, as in LeXia's own: the trailer's own Turkish ones;
         * none over a dubbed trailer, one already subtitled in Turkish ("altyazılı" in its title) or
         * one that speaks Turkish (YouTube's Turkish speech captions); otherwise another language's
         * (English first, people-made before machine-made) translated to Turkish by YouTube. The
         * translation is not part of YouTube's documented interface: if it is refused, no subtitles.
         * The caption list comes only once the captions module is loaded: it is loaded and asked
         * again, every 1.5 s for 12 s (a slow TV's module came late and the captions were turned off
         * for the whole trailer, 21 Aralık); a module that comes later still is caught by onApiChange.
         *
         * The page is drawn taller than the screen (140vh) so YouTube's own title and logo stay
         * outside it, but YouTube writes its captions at the bottom of its player: they fell under
         * the screen's edge (TV photo, 21 Aralık: no subtitles on an original trailer). With captions
         * on, the player fits the screen once YouTube's title has gone (3.5 s into the trailer); the
         * picture does not move (a 16:9 trailer fills a 16:9 screen either way). Each new trailer
         * starts tall again (`go`), so its title is not seen.
         */
        const val SUBS_JS = """var subTries=0,fitSeq=0;
            function lexiaBoxes(){return [document.getElementById&&document.getElementById('w')];}
            function fit(on){var my=++fitSeq;function set(){if(my!==fitSeq)return;try{var l=lexiaBoxes();for(var i=0;i<l.length;i++){var e=l[i];if(!e)continue;e.style.top=on?'0':'-20vh';e.style.height=on?'100vh':'140vh';}}catch(x){}}
              if(on)setTimeout(set,3500);else set();}
            function subsOff(p){fit(false);try{p.setOption('captions','track',{});p.unloadModule('captions');p.unloadModule('cc');}catch(x){}}
            function lexiaSubs(p,on){try{if(!p||!p.getOption)return;if(!on){subsOff(p);return;}
              var l=p.getOption('captions','tracklist')||[];
              if(!l.length){if(subTries<8){subTries++;try{p.loadModule('captions');}catch(x){}setTimeout(function(){lexiaSubs(p,on);},1500);}return;}
              var title='';try{title=String((p.getVideoData()||{}).title||'').toLowerCase();}catch(x){}
              if(title.indexOf('dubla')>=0||title.indexOf('altyaz')>=0){subsOff(p);return;}
              function asr(t){return t.kind==='asr'||String(t.vss_id||'').indexOf('a.')===0;}
              function lang(t){return String(t.languageCode||'').toLowerCase();}
              var own=null,spoken=false,en=null,other=null,enAsr=null,anyAsr=null;
              for(var i=0;i<l.length;i++){var t=l[i],c=lang(t);
                if(c.indexOf('tr')===0){if(asr(t))spoken=true;else if(!own)own=t;continue;}
                if(asr(t)){if(c.indexOf('en')===0){if(!enAsr)enAsr=t;}else if(!anyAsr)anyAsr=t;}
                else if(c.indexOf('en')===0){if(!en)en=t;}else if(!other)other=t;}
              if(own){p.setOption('captions','track',{languageCode:own.languageCode});fit(true);return;}
              if(spoken){subsOff(p);return;}
              var from=en||other||enAsr||anyAsr;if(!from){subsOff(p);return;}
              p.setOption('captions','track',{languageCode:from.languageCode,translationLanguage:{languageCode:'tr',languageName:'Türkçe'}});fit(true);
            }catch(x){subsOff(p);}}"""
    }
}
