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

    /** Where the trailer is, in seconds, as last reported. */
    var at = 0
        private set

    private var loaded = false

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
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, t: String?) {
                when {
                    t == null -> Unit
                    t.startsWith("p|") -> onPlaying?.invoke(t.substring(2))
                    t.startsWith("t:") -> at = t.substring(2).toIntOrNull() ?: at
                    t == "end" -> onEnd?.invoke()
                    t.startsWith("e:") -> onError?.invoke()
                }
            }
        }
        stage.addView(w, FrameLayout.LayoutParams(-1, -1))
        view = w
        return w
    }

    /** Starts [id] from [startSec], silent; [subtitles]: Turkish captions when the video has them. False without a web view. */
    fun play(id: String, startSec: Int, subtitles: Boolean): Boolean {
        val w = ensure() ?: return false
        val key = id.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(64)
        at = startSec
        w.animate().cancel()
        w.alpha = 0f
        w.visibility = View.VISIBLE
        if (loaded) {
            w.evaluateJavascript("subsOn=$subtitles;go('$key',$startSec)", null)
            return true
        }
        loaded = true
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}#w{position:fixed;left:0;top:-20vh;width:100vw;height:140vh;pointer-events:none}#w iframe{width:100%;height:100%;border:0}</style>
            </head><body><div id="w"><div id="p"></div></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            var pl=null,subsOn=$subtitles,said=false,cut=0,fading=null,tick=null;
            function onYouTubeIframeAPIReady(){
              pl=new YT.Player('p',{videoId:'$key',playerVars:{autoplay:1,mute:1,controls:0,rel:0,playsinline:1,iv_load_policy:3,modestbranding:1,fs:0,disablekb:1,cc_load_policy:0,cc_lang_pref:'tr',hl:'tr',start:$startSec},
                events:{
                  onReady:function(e){e.target.mute();e.target.setVolume(0);e.target.playVideo();},
                  onApiChange:function(e){subs(e.target);},
                  onStateChange:function(e){
                    if(e.data===1&&!said){said=true;var d={};try{d=pl.getVideoData()||{};}catch(x){}
                      var a=String(d.author||'');var len=0;try{len=pl.getDuration();}catch(x){}
                      // Netflix and a few others draw a "SUBSCRIBE" card into the last seconds.
                      cut=(/netflix/i.test(a)&&len>60)?len-13:0;
                      document.title='p|'+a;subs(pl);setTimeout(function(){subs(pl);},2000);}
                    else if(e.data===0){document.title='end';}},
                  onError:function(e){document.title='e:'+e.data;}
                }});
              clearInterval(tick);
              tick=setInterval(function(){if(!pl||!pl.getCurrentTime)return;var t=0;try{t=pl.getCurrentTime();}catch(x){return;}
                if(said)document.title='t:'+Math.floor(t);
                // The end comes 2.5 seconds early so the picture can melt into the film's still.
                var len=0;try{len=pl.getDuration();}catch(x){}var stopAt=cut>0?cut:len;
                if(said&&stopAt>10&&t>=stopAt-2.5){said=false;document.title='end';}},1000);
            }
            ${SUBS_JS}
            function subs(p){lexiaSubs(p,subsOn);}
            function go(v,s){said=false;cut=0;subTries=0;document.title='';if(!pl||!pl.loadVideoById)return;pl.mute();pl.setVolume(0);pl.loadVideoById({videoId:v,startSeconds:s});}
            function vol(t,ms){clearInterval(fading);if(!pl||!pl.setVolume)return;if(t>0)pl.unMute();var v=0;try{v=pl.isMuted()?0:pl.getVolume();}catch(x){}
              var n=Math.max(1,Math.round(ms/50)),d=(t-v)/n,k=0;
              fading=setInterval(function(){k++;v+=d;try{pl.setVolume(Math.max(0,Math.min(100,Math.round(v))));}catch(x){}if(k>=n){clearInterval(fading);if(t<=0)try{pl.mute();}catch(x){}}},50);}
            function halt(){said=false;try{if(pl)pl.stopVideo();}catch(x){}}
            </script></body></html>
        """.trimIndent()
        w.loadDataWithBaseURL(Net.OLD_SITE + "/", html, "text/html", "utf-8", null)
        return true
    }

    /** The trailer's sound to [level] (0..1) over [ms]. */
    fun volume(level: Float, ms: Int) {
        view?.evaluateJavascript("vol(${(level * 100).toInt().coerceIn(0, 100)},$ms)", null)
    }

    /** Stops the trailer; the view fades out and waits for the next one. */
    fun stop() {
        val w = view ?: return
        onPlaying = null
        onEnd = null
        onError = null
        w.evaluateJavascript("halt()", null)
        w.animate().cancel()
        if (w.alpha > 0f) w.animate().alpha(0f).setDuration(600).withEndAction { w.visibility = View.INVISIBLE }.start()
        else w.visibility = View.INVISIBLE
    }

    fun release() {
        val w = view ?: return
        view = null
        loaded = false
        try {
            stage.removeView(w)
            w.stopLoading()
            w.destroy()
        } catch (_: Throwable) {}
    }

    companion object {
        /**
         * Subtitles in YouTube's embedded player, as in LeXia's own: the trailer's own Turkish ones;
         * none over a dubbed trailer, one already subtitled in Turkish ("altyazılı" in its title) or
         * one that speaks Turkish (YouTube's Turkish speech captions); otherwise another language's
         * (English first, people-made before machine-made) translated to Turkish by YouTube. The
         * translation is not part of YouTube's documented interface: if it is refused, no subtitles.
         * The caption list comes only once the captions module is loaded: it is loaded and asked
         * again, twice at most.
         */
        const val SUBS_JS = """var subTries=0;
            function subsOff(p){try{p.setOption('captions','track',{});p.unloadModule('captions');p.unloadModule('cc');}catch(x){}}
            function lexiaSubs(p,on){try{if(!p||!p.getOption)return;if(!on){subsOff(p);return;}
              var l=p.getOption('captions','tracklist')||[];
              if(!l.length){if(subTries<2){subTries++;try{p.loadModule('captions');}catch(x){}setTimeout(function(){lexiaSubs(p,on);},1500);return;}subsOff(p);return;}
              var title='';try{title=String((p.getVideoData()||{}).title||'').toLowerCase();}catch(x){}
              if(title.indexOf('dubla')>=0||title.indexOf('altyaz')>=0){subsOff(p);return;}
              function asr(t){return t.kind==='asr'||String(t.vss_id||'').indexOf('a.')===0;}
              function lang(t){return String(t.languageCode||'').toLowerCase();}
              var own=null,spoken=false,en=null,other=null,enAsr=null,anyAsr=null;
              for(var i=0;i<l.length;i++){var t=l[i],c=lang(t);
                if(c.indexOf('tr')===0){if(asr(t))spoken=true;else if(!own)own=t;continue;}
                if(asr(t)){if(c.indexOf('en')===0){if(!enAsr)enAsr=t;}else if(!anyAsr)anyAsr=t;}
                else if(c.indexOf('en')===0){if(!en)en=t;}else if(!other)other=t;}
              if(own){p.setOption('captions','track',{languageCode:own.languageCode});return;}
              if(spoken){subsOff(p);return;}
              var from=en||other||enAsr||anyAsr;if(!from){subsOff(p);return;}
              p.setOption('captions','track',{languageCode:from.languageCode,translationLanguage:{languageCode:'tr',languageName:'Türkçe'}});
            }catch(x){subsOff(p);}}"""
    }
}
