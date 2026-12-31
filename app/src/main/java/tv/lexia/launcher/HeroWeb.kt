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
 * "e:<code>" an error, "t:<seconds>" where it is; "h" it gathers its first seconds, "w" it stuck and
 * gathers more, "c" it goes on ([FLOW_JS]).
 */
internal class HeroWeb(private val activity: Activity, private var stage: FrameLayout) {

    /**
     * The next trailer is seen in [place]: the player goes there with YouTube's page loaded. A page with two
     * places for a trailer (Keşfet's showcase and its opened poster) keeps one player, not two.
     */
    fun sitIn(place: FrameLayout) {
        if (place === stage) return
        stage.removeCallbacks(idleRelease)
        val w = view
        w?.animate()?.cancel()
        w?.let { stage.removeView(it) }
        stage = place
        w?.let { stage.addView(it, FrameLayout.LayoutParams(-1, -1)) }
    }

    var view: WebView? = null
        private set

    /** Playing (channel name), ended, failed; only for the trailer of the latest [play]. */
    var onPlaying: ((String) -> Unit)? = null
    var onEnd: (() -> Unit)? = null
    var onError: (() -> Unit)? = null
    /** The trailer asked for last. */
    private var playing = ""

    /** It stuck (true: YouTube's player is not to be seen) and goes on where it was (false). */
    var onWait: ((Boolean) -> Unit)? = null

    /** What YouTube tells of a trailer, before it plays; and which of the lines given to [lines] is due. */
    var onTrailer: ((id: String, facts: TrailerFacts) -> Unit)? = null
    var onLine: ((id: String, line: Int) -> Unit)? = null

    /** LeXia's own script in YouTube's frame; null when this TV's web engine is too old for it. */
    private var tube: TubeInside? = null

    /** The browser YouTube's addresses were given to. */
    val agent: String get() = view?.settings?.userAgentString.orEmpty()

    /** The Turkish lines of trailer [id]: they keep time in there, and come back through [onLine]. */
    fun lines(id: String, lines: List<TrailerLine>) {
        tube?.lines(id, lines)
    }

    /** LeXia could not have the lines of [id]: YouTube's own captions, as before. */
    fun youTubesOwn(id: String) {
        tube?.youTubesOwn(id)
        view?.evaluateJavascript("tubeSubs=true;if(pl&&ready)subs(pl)", null)
    }

    /** The trailer asked for last is there and gathers its first seconds: not one that will not open. */
    var coming = false
        private set

    /** The picture YouTube chose ("hd1080", "hd720"...), when it says. */
    var quality = ""
        private set

    /** Where the trailer is, in seconds, as last reported. */
    var at = 0
        private set

    private var loaded = false

    /** The page's YouTube player is ready ("r"); until then a new trailer only waits in `want`. */
    private var ready = false
    /** Nothing plays in it: stopped, or only made ready ([prepare]). */
    private var idle = false
    private var resting = false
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
                    t == "r" -> {
                        ready = true
                        rest()
                    }
                    t.startsWith("p|") -> onPlaying?.invoke(t.substring(2))
                    t.startsWith("t:") -> {
                        val parts = t.substring(2).split(':')
                        at = parts[0].toIntOrNull() ?: at
                        parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { quality = it }
                    }
                    t == "h" -> coming = true
                    t == "w" -> onWait?.invoke(true)
                    t == "c" -> onWait?.invoke(false)
                    t == "end" -> onEnd?.invoke()
                    t.startsWith("e:") -> {
                        OwnTrailers.refused(playing, t.substring(2))
                        onError?.invoke()
                    }
                }
            }
        }
        tube = TubeInside.into(w)?.also { t ->
            t.onTrailer = { id, facts -> if (view === w) onTrailer?.invoke(id, facts) }
            t.onLine = { id, line -> if (view === w) onLine?.invoke(id, line) }
        }
        stage.addView(w, FrameLayout.LayoutParams(-1, -1))
        view = w
        resting = false
        return w
    }

    /** The web engine went away under the page: forget the view, tell the trailer it failed. */
    private fun gone(w: WebView) {
        try { stage.removeView(w) } catch (_: Throwable) {}
        try { w.destroy() } catch (_: Throwable) {}
        // An older page (already let go): the trailer playing now is not its.
        if (view !== w) return
        stage.removeCallbacks(idleRelease)
        view = null
        tube = null
        loaded = false
        ready = false
        val now = System.currentTimeMillis()
        restUntil = restAfter(lastGone, now, restUntil)
        lastGone = now
        val failed = onError
        onPlaying = null
        onEnd = null
        onError = null
        onWait = null
        onTrailer = null
        onLine = null
        // Told after this call: the engine is still tearing down, a new page made inside it could go too.
        if (failed != null) stage.post(failed)
    }

    /**
     * Starts [id] from [startSec], silent; [subtitles]: Turkish captions when the video has them; [height]: how
     * sharp ([TubeInside.sharpness]), 0 behind a page: as YouTube chooses for the size it is drawn at, smaller on a
     * TV that drew late ([shrink]). False without a web view.
     */
    fun play(id: String, startSec: Int, subtitles: Boolean, height: Int): Boolean {
        stage.removeCallbacks(idleRelease)
        // The engine went twice in a short while: the picture alone, until it has rested.
        if (System.currentTimeMillis() < restUntil) return false
        // A page whose YouTube player never came (its script did not load): made again, not asked forever.
        if (loaded && !ready && System.currentTimeMillis() - loadedAt > STUCK_MS) release()
        val w = ensure() ?: return false
        val key = id.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(64)
        at = startSec
        playing = key
        quality = ""
        coming = false
        idle = false
        // Before anything is asked of it.
        if (resting) w.onResume()
        resting = false
        w.animate().cancel()
        w.alpha = 0f
        fit(w, stage, if (height > 0) 1f else shrink)
        val sharpness = if (height > 0) asked(height) else "auto"
        w.visibility = View.VISIBLE
        if (loaded) {
            w.evaluateJavascript("subsOn=$subtitles;sharp('$sharpness');go('$key',$startSec)", null)
            // The same trailer again in the same player: YouTube does not tell it twice.
            tube?.told(key)?.let { facts -> stage.post { onTrailer?.invoke(key, facts) } }
            return true
        }
        load(w, "{v:'$key',s:$startSec}", subtitles, sharpness)
        return true
    }

    /** The TV cannot carry the trailer playing behind a page ([watch]): lighter where it is, without starting again. */
    fun lighter() {
        fit(view ?: return, stage, shrink)
    }

    /** YouTube's page made ready with nothing to play, for a trailer that is about to be asked for ([play]). */
    fun prepare() {
        if (loaded || System.currentTimeMillis() < restUntil) return
        val w = ensure() ?: return
        idle = true
        w.alpha = 0f
        load(w, "null", false, "")
        stage.removeCallbacks(idleRelease)
        stage.postDelayed(idleRelease, IDLE_MS)
    }

    /** The page itself; [want]: the trailer to start with, in its script's words. */
    private fun load(w: WebView, want: String, subtitles: Boolean, sharpness: String) {
        loaded = true
        ready = false
        loadedAt = System.currentTimeMillis()
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#w{position:fixed;left:0;top:-20vh;width:100vw;height:140vh;pointer-events:none}#w iframe{width:100%;height:100%;border:0}</style>
            </head><body><div id="w"><div id="p"></div></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            var subsOn=$subtitles,want=$want;
            ${SUBS_JS}
            ${TubeInside.PAGE_JS}
            sharp('$sharpness');
            ${FLOW_JS}
            ${TrailerTrim.JS}
            ${PAGE_JS}
            </script></body></html>
        """.trimIndent()
        w.loadDataWithBaseURL(Net.OLD_SITE + "/", html, "text/html", "utf-8", null)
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
        stage.postDelayed(idleRelease, IDLE_MS)
        onPlaying = null
        onEnd = null
        onError = null
        onWait = null
        onTrailer = null
        onLine = null
        unwatch()
        w.evaluateJavascript("halt()", null)
        idle = true
        w.animate().cancel()
        if (w.alpha > 0f) w.animate().alpha(0f).setDuration(600).withEndAction { hide(w) }.start()
        else hide(w)
    }

    private fun hide(w: WebView) {
        w.visibility = View.INVISIBLE
        rest()
    }

    /**
     * Out of sight, it does no work at all until the next [play]. Hidden alone, Android's web view goes on as if it were
     * seen: its page kept a tenth to a fifth of the main thread, on every frame, for the 45 seconds it waits here, just
     * while the remote went through the rows (31 Aralık, "Çok kasıyor"). Not before YouTube's player is there: it loads.
     */
    private fun rest() {
        if (!idle || !ready || resting) return
        resting = true
        view?.onPause()
    }

    fun release() {
        stage.removeCallbacks(idleRelease)
        val w = view ?: return
        view = null
        tube = null
        loaded = false
        ready = false
        try {
            stage.removeView(w)
            w.stopLoading()
            w.destroy()
        } catch (_: Throwable) {}
    }

    companion object {
        /** The web player waits this long for the next trailer. */
        private const val IDLE_MS = 45_000L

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
         * The page's own script (after [SUBS_JS] and [FLOW_JS], with `subsOn` and `want` set first). The trailer
         * asked for last is always the one that plays: one asked while YouTube's player is still
         * loading waits in `want` and starts when it is ready (20 Aralık: the home screen moved to
         * another film while the first page loaded, and the first film's trailer came up behind it).
         * Tested in scripts/test_heroweb.js.
         */
        const val PAGE_JS = """var pl=null,ready=false,said=false,begun=false,over=false,who='',what='',fading=null,tick=null,soon=null,seq=0,aim=0;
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
                    if(lexiaFlow(pl,e.data))return;
                    // Melting away already ("end" told): not a start.
                    if(e.data===1&&over)return;
                    if(e.data===1&&!said){if(!want){try{pl.stopVideo();}catch(x){}return;}
                      var d={};try{d=pl.getVideoData()||{};}catch(x){}
                      var a=String(d.author||'');var len=0,now=0;try{len=pl.getDuration();now=pl.getCurrentTime()||0;}catch(x){}
                      // What the channel puts around the trailer ([TrailerTrim]): its logo first, a card at the end.
                      who=a;what=d.title;var tr=lexiaTrim(a,d.title,len,0);
                      if(!begun){begun=true;
                        // Past the logo before anything is shown; told once the film itself plays.
                        if(now<tr.from-0.3){var w=want;pl.seekTo(tr.from,true);
                          setTimeout(function(){try{if(want===w&&!said&&!flow&&pl.getPlayerState()===1)ready1(a);}catch(x){}},900);return;}}
                      ready1(a);}
                    // YouTube's own end shows its other videos: covered.
                    else if(e.data===0){if(!inside)veil(true);if(said)ended();}},
                  onError:function(e){say('e:'+e.data);}
                }});
            }
            // Shown once its first seconds are in ([FLOW_JS]).
            function ready1(a){lexiaReady(pl,function(){shown(a);});}
            function flSay(m){say(m);}
            function flUp(){try{pl.setVolume(0);}catch(x){}vol(aim,600);}
            function shown(a){said=true;say('p|'+a);subs(pl);setTimeout(function(){subs(pl);},2000);}
            // Every two seconds while a trailer plays, nothing while stopped (the TV is not kept busy).
            function run(){clearInterval(tick);
              tick=setInterval(function(){if(!pl||!pl.getCurrentTime||!said)return;var t=0;try{t=lexiaAt(pl);}catch(x){return;}
                var q='';try{q=pl.getPlaybackQuality()||'';}catch(x){}
                say('t:'+Math.floor(t)+':'+q);
                if(!flow)flTrue(pl);
                if(left()<2.2)last();},2000);}
            // To its last moment ("şu tarihte sinemalarda" stands there; 23 Aralık: it went 3.5 seconds early):
            // up to the channel's own card, else to the end but for the blink the picture melts away in.
            // The length is asked each time: YouTube knows it exactly only once the trailer plays.
            function left(){var len=0,t=0;try{len=pl.getDuration();t=pl.getCurrentTime();}catch(x){}if(!(len>10))return 99;
              var to=lexiaTrim(who,what,len,want?ends[want.v]:0).to;return (to>0?to:len-0.4)-t;}
            function last(){clearTimeout(soon);if(!said)return;var l=left();if(l>0.05){soon=setTimeout(last,Math.max(150,l*1000));return;}
              // Its last frames go on slowly while it melts away; paused or over, YouTube would draw on it.
              // Through flPace: the next trailer is put back to its own speed ([FLOW_JS]).
              flPace(pl,0.25);ended();}
            function ended(){said=false;over=true;flOn=false;clearInterval(tick);clearTimeout(soon);say('end');}
            function veil(on){try{document.getElementById('w').style.opacity=on?0:1;}catch(x){}}
            function subs(p){lexiaSubs(p,subsOn&&(!inside||tubeSubs));}
            function start(w){run();try{pl.mute();pl.setVolume(0);}catch(x){}pl.loadVideoById({videoId:w.v,startSeconds:w.s});}
            function go(v,s){lexiaReset(pl);tubeSubs=false;said=false;begun=false;over=false;clearTimeout(soon);clearInterval(fading);aim=0;veil(false);subTries=0;fit(false);document.title='';want={v:v,s:s};if(!pl||!ready||!pl.loadVideoById)return;start(want);}
            function vol(t,ms){clearInterval(fading);aim=t;if(!pl||!pl.setVolume)return;if(flQuiet)flLoud=t>0;else if(t>0)pl.unMute();var v=0;try{v=pl.isMuted()?0:pl.getVolume();}catch(x){}
              var n=Math.max(1,Math.round(ms/50)),d=(t-v)/n,k=0;
              fading=setInterval(function(){k++;v+=d;try{pl.setVolume(Math.max(0,Math.min(100,Math.round(v))));}catch(x){}if(k>=n){clearInterval(fading);if(t<=0)try{pl.mute();}catch(x){}}},50);}
            function halt(){lexiaReset(pl);said=false;want=null;clearInterval(tick);clearTimeout(soon);clearInterval(fading);try{if(pl)pl.stopVideo();}catch(x){}}"""

        /**
         * The trailer that does not come fast enough (kullanıcı, 24 Aralık, TV fotoğrafı: it stuck, and
         * YouTube's title, "Diğer videolar" and logo stood on the screen). YouTube's player draws its
         * words, and a sign in the middle, each time it waits or starts again, and takes them away only
         * after 4.2 seconds of playing (measured with its own player). So:
         * - it starts once five seconds of it are in (after four seconds, with two), the film's picture on meanwhile;
         * - stuck, its words leave the screen at once (`fitSet`) and the page is told ("w": the film's
         *   picture covers it). It goes back 4.7 seconds, within what is loaded, and plays up to the
         *   place it stuck at unseen and unheard, slowly until eight more seconds are in (after twelve
         *   seconds, two). Just there the page is told ("c"): nothing of the trailer is lost or seen
         *   twice, and YouTube's words have gone.
         * Slowly, not paused: paused, YouTube stops telling how much is loaded (measured: it waited
         * for nothing), and starting again brings its words back.
         * All this only where YouTube's words cannot be hidden. Where they are ([TubeInside], `inside`) it starts as soon
         * as YouTube plays it, and a stop stands on its own picture: waiting for five seconds of it kept the screen on
         * "Fragman yükleniyor…" for up to ten, and each short stop drew the film's picture over it (kullanıcı, 30 Aralık:
         * "sürekli bu ekranı gösteriyor"). Only one that stays away for eight seconds is covered.
         * The picture's quality is not touched. The page around it gives `flSay` (tells the app) and
         * `flUp` (its sound up again). `flow`: 0 plays, 1 stuck, 2 looks whether it can start, 3
         * gathers before it starts. Tested in scripts/ with youtube_sim.js.
         */
        const val FLOW_JS = """var flow=0,flOn=false,flMine=false,flSeq=0,flLast=-1,flCalm=null,flAt=0,flBase=0,flQuiet=false,flLoud=false,flGo=null,flRate=1,flWant=null,flLeft=0,flHeld=false;
            function flNow(p){try{return p.getCurrentTime()||0;}catch(x){return 0;}}
            // Seconds loaded past t; 99: to its end, or YouTube does not say.
            function flAhead(p,t){try{var l=p.getDuration();if(!(l>0)||!p.getVideoLoadedFraction)return 99;var e=(p.getVideoLoadedFraction()||0)*l;return e>=l-1?99:e-t;}catch(x){return 99;}}
            function flState(p){try{return p.getPlayerState();}catch(x){return -1;}}
            // Where the trailer is for the viewer. After a jump YouTube tells the old place until it plays.
            function lexiaAt(p){if(flow===1)return flAt;var t=p.getCurrentTime();return flWant!==null&&(flState(p)!==1||Math.abs(t-flLeft)<1)?flWant:t;}
            function lexiaJump(p,t){if(flWant===null)flLeft=flNow(p);flWant=t;p.seekTo(t,true);}
            function flPace(p,r){if(flRate===r)return;flRate=r;try{p.setPlaybackRate(r);}catch(x){}}
            // At its own speed, whatever the player kept from the last trailer (kullanıcı, 26 Aralık: "resmen 0,25'te").
            function flTrue(p){try{if(p.getPlaybackRate()!==1)p.setPlaybackRate(1);}catch(x){}}
            function flWords(){calm=false;clearTimeout(flCalm);fitSet(false);}
            // Every state YouTube tells comes here first; true: it is this wait's own, not the page's.
            function lexiaFlow(p,s){
              if(s===3)flWords();
              else if(s===1){if(flLast!==1){flWords();flCalm=setTimeout(function(){calm=true;if(fitDue)fitSet(true);},4400);}}
              else clearTimeout(flCalm);
              flLast=s;
              if(s===1&&!flow){flWant=null;flHeld=false;}
              if(s===0){lexiaReset(p);return false;}
              if(flow)return true;
              var my=++flSeq;
              // The viewer's own skip or start may take a moment; the trailer's own stop may not. With
              // YouTube's words hidden inside ([TubeInside]) a short stop just stands on its picture.
              if(s===3&&flOn)setTimeout(function(){if(my===flSeq)flStuck(p);},inside?8000:flMine?1000:300);
              if(s===1)flMine=false;
              return false;}
            function flStart(p){flow=0;flOn=true;flPace(p,1);flTrue(p);flBase=flNow(p);var f=flGo;flGo=null;if(f)f();}
            function lexiaReady(p,f){flGo=f;if(inside||flAhead(p,flNow(p))>=5){flStart(p);return;}
              // YouTube tells what is loaded a little late: looked at once more before it is slowed.
              flow=2;var my=++flSeq;setTimeout(function(){if(my!==flSeq)return;var a=flAhead(p,flNow(p));if(a>=5||(a<=0&&flState(p)===1))flStart(p);else flHold(p);},250);}
            function flHold(p){flow=3;var my=++flSeq,n=0;flSay('h');flPace(p,0.25);try{p.playVideo();}catch(x){}
              (function look(){if(my!==flSeq)return;var a=flAhead(p,flNow(p));
                if(flState(p)===1&&(a>=5||(n>=16&&a>=2)||n>=40)){flStart(p);return;}n++;setTimeout(look,250);})();}
            function flStuck(p){flAt=lexiaAt(p)||0;flWant=null;flSay('w');
              if(!flQuiet){flQuiet=true;flLoud=false;try{flLoud=!p.isMuted();p.mute();}catch(x){}}
              flGather(p);}
            function flGather(p){flow=1;var my=++flSeq,n=0,run=false,back=false;
              function again(){var to=Math.max(flBase,flAt-(inside?0.3:4.7));back=flAt-to<1;try{p.seekTo(to,true);}catch(x){}}
              again();flPace(p,0.25);try{p.playVideo();}catch(x){}
              (function look(){if(my!==flSeq)return;var plays=flState(p)===1,t=flNow(p),a=flAhead(p,flAt);
                // Its clock may still tell the old place just after the jump back.
                if(t<flAt-0.5)back=true;
                if(!run&&(a>=(inside?2:8)||(n>=48&&a>=2)||(n>=120&&plays))){run=true;if(t>flAt+0.05)again();flPace(p,1);}
                else if(run&&plays&&back&&t>=flAt-0.05){flow=0;flSay('c');flLoudAgain(p);return;}
                n++;setTimeout(look,run?100:250);})();}
            function flLoudAgain(p){if(!flQuiet)return;flQuiet=false;if(flLoud){try{p.setVolume(0);p.unMute();}catch(x){}flUp();}}
            function flFree(p){flow=0;flSeq++;flPace(p,1);}
            // The viewer's own pause while it waits: it stands where it stuck.
            function lexiaPause(p){flFree(p);flHeld=true;try{p.pauseVideo();lexiaJump(p,flAt);}catch(x){}flLoudAgain(p);flSay('pause');}
            function lexiaReset(p){flFree(p);flOn=false;flMine=false;flGo=null;flWant=null;flHeld=false;calm=false;clearTimeout(flCalm);if(flQuiet){flQuiet=false;try{if(flLoud)p.unMute();}catch(x){}}}"""

        /** Late frames in a trailer's first 20 seconds, or the time they took together, that mean the TV cannot carry it. */
        private const val LATE_FRAMES = 30
        private const val LATE_NS = 3_000_000_000L

        /**
         * How much smaller than its place a trailer behind a page is drawn, then enlarged (1 = full size): YouTube
         * picks the picture by that size, so a TV that draws late gets a lighter one (720p, then 540p) and the page
         * over it goes on moving. For the run. Taken away in 326, with every page held at 2K: the whole of LeXia
         * froze and stuttered (kullanıcı, 29 Aralık).
         */
        @Volatile var shrink = 1f
            private set

        /** The TV's picture chip did not keep up with 2K in LeXia's own player: 1080p there for the rest of the run ([carried]). */
        @Volatile var tired = false
            internal set

        /** [height] as this TV carries it in LeXia's own player, which asks the TV's chip first ([TrailerDecoders.fits]). */
        fun carried(height: Int): Int = if (tired) minOf(height, 1080) else height

        /**
         * What YouTube's embedded player is held at for a trailer alone on the screen, in its own words. Never over
         * 1080p: it is drawn into LeXia's own 1080p page, so more is not seen, and YouTube has more only in VP9 and
         * AV1, which the web engine may work out without the TV's chip; held at 2K the whole TV froze (kullanıcı,
         * 29 Aralık). Never less either: a few late frames as a page opened left every trailer of the run at 720p
         * (kullanıcı, 30 Aralık: "fragmanlar 720p'ye düşüyor").
         */
        fun asked(height: Int): String = TubeInside.sharpness(minOf(height, 1080))

        /** [w] drawn [by] times smaller than [parent] and enlarged back to fill it. */
        private fun fit(w: View, parent: View, by: Float) {
            val small = by > 1f && parent.width > 0 && parent.height > 0
            val wide = if (small) (parent.width / by).toInt() else -1
            if (w.layoutParams?.width != wide) w.layoutParams = FrameLayout.LayoutParams(wide, if (small) (parent.height / by).toInt() else -1)
            if (small) { w.pivotX = 0f; w.pivotY = 0f }
            w.scaleX = if (small) by else 1f
            w.scaleY = w.scaleX
        }

        private var late = 0
        private var lost = 0L
        private var lastFrame = 0L
        private var onHeavy: (() -> Unit)? = null
        private var watching = false
        private val frames = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                if (!watching) return
                if (lastFrame > 0 && now - lastFrame > 50_000_000L) { late++; lost += now - lastFrame }
                lastFrame = now
                if (tooLate(late, lost)) heavy() else android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
        private val calm = Runnable { unwatch() }
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        internal fun tooLate(frames: Int, ns: Long): Boolean = frames >= LATE_FRAMES || ns >= LATE_NS

        /** The TV cannot carry the trailer playing behind a page: it goes on lighter at once, and so do the next ones there. */
        internal fun heavy() {
            val told = onHeavy
            unwatch()
            shrink = if (shrink < 1.5f) 1.5f else 2f
            told?.invoke()
        }

        /** Counts the frames drawn late during the first 20 seconds of a trailer behind a page (main thread); [lighter]: what the one playing does then. */
        fun watch(lighter: () -> Unit) {
            unwatch()
            late = 0
            lost = 0L
            onHeavy = lighter
            lastFrame = 0L
            watching = true
            android.view.Choreographer.getInstance().postFrameCallback(frames)
            main.postDelayed(calm, 20_000)
        }

        /** The trailer is over: what comes late from now on is a page, and no reason for a smaller picture. */
        fun unwatch() {
            watching = false
            onHeavy = null
            main.removeCallbacks(calm)
            android.view.Choreographer.getInstance().removeFrameCallback(frames)
        }

        internal fun restedForTests() {
            unwatch()
            shrink = 1f
            tired = false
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
         * on, the player fits the screen once YouTube's title has gone (3.5 s, and `calm`: [FLOW_JS]); the
         * picture does not move (a 16:9 trailer fills a 16:9 screen either way). Each new trailer
         * starts tall again (`go`), so its title is not seen.
         */
        const val SUBS_JS = """var subTries=0,fitSeq=0,fitDue=false,calm=true,inside=false;
            function lexiaBoxes(){return [document.getElementById&&document.getElementById('w')];}
            function fitSet(on){if(inside)on=true;try{var l=lexiaBoxes();for(var i=0;i<l.length;i++){var e=l[i];if(!e)continue;e.style.top=on?'0':'-20vh';e.style.height=on?'100vh':'140vh';}}catch(x){}}
            function fit(on){var my=++fitSeq;if(!on){fitDue=false;fitSet(false);return;}
              setTimeout(function(){if(my!==fitSeq)return;fitDue=true;if(calm)fitSet(true);},3500);}
            function subsOff(p){fit(false);try{p.setOption('captions','track',{});p.unloadModule('captions');p.unloadModule('cc');}catch(x){}}
            function lexiaSubs(p,on){try{if(!p||!p.getOption)return;if(!on){subsOff(p);return;}
              var l=p.getOption('captions','tracklist')||[];
              if(!l.length){if(subTries<8){subTries++;try{p.loadModule('captions');}catch(x){}setTimeout(function(){lexiaSubs(p,on);},1500);}return;}
              var title='';try{title=String((p.getVideoData()||{}).title||'').toLowerCase();}catch(x){}
              if(/dubla|alt ?yaz/.test(title)){subsOff(p);return;}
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
