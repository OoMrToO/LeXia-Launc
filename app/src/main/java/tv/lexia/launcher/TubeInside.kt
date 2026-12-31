package tv.lexia.launcher

import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject

/**
 * LeXia's own small script inside YouTube's embedded player (kullanıcı, 24 Aralık: "fragman ekranları
 * kusursuz görsellikte olmalı", "altyazı bulamadığımız fragmanlara"). It runs in YouTube's frame, before
 * YouTube's own page does ([FRAME_JS]):
 * - only the picture is drawn: no title, logo, other videos or sign, however long the trailer waits;
 * - the trailer's texts and where its end screen starts are read where the player already has them,
 *   with no request of their own;
 * - the picture comes as sharp as "Fragman kalitesi" says ([sharpness]);
 * - LeXia's Turkish lines ([TrailerWords]) keep time with the picture there, and are written by LeXia.
 *
 * A TV whose web engine is too old for it goes on as before (YouTube's words kept outside the screen,
 * [HeroWeb.SUBS_JS]).
 */
internal class TubeInside private constructor() {

    /** The player has a trailer: its id, and what YouTube tells of it. */
    var onTrailer: ((id: String, facts: TrailerFacts) -> Unit)? = null

    /** The line due now, by its place in the list given to [lines]; -1: none. */
    var onLine: ((id: String, line: Int) -> Unit)? = null

    /** Each trailer's own frame (the trailer page keeps two players). */
    private val frames = LinkedHashMap<String, JavaScriptReplyProxy>()

    /** The last trailer told of: played again in the same player, it is not told again. */
    private var told: Pair<String, TrailerFacts>? = null

    fun told(id: String): TrailerFacts? = told?.takeIf { it.first == id }?.second

    private fun heard(message: String, frame: JavaScriptReplyProxy) {
        val kind = message.substringBefore('|')
        val id = message.substringAfter('|').substringBefore('|')
        val rest = message.substringAfter('|').substringAfter('|')
        when (kind) {
            "v" -> {
                frames.remove(id)
                frames[id] = frame
                while (frames.size > 4) frames.remove(frames.keys.first())
                val facts = facts(rest) ?: return
                told = id to facts
                onTrailer?.invoke(id, facts)
            }
            "c" -> onLine?.invoke(id, rest.toIntOrNull() ?: -1)
        }
    }

    /** The lines of trailer [id]: only their times go to the player. */
    fun lines(id: String, lines: List<TrailerLine>) {
        val times = JSONArray()
        for (l in lines) times.put(JSONArray().put(l.from).put(l.to))
        tell(id, JSONObject().put("v", id).put("l", times))
    }

    /** LeXia could not have them: YouTube's own captions may be seen on this one, until [lines] come after all. */
    fun youTubesOwn(id: String) = tell(id, JSONObject().put("v", id).put("y", 1))

    private fun tell(id: String, what: JSONObject) {
        try { frames[id]?.postMessage(what.toString()) } catch (_: Throwable) {}
    }

    companion object {
        private val YOUTUBE = setOf("https://www.youtube.com")

        /** Into [web], before its page is loaded; null when this TV's web engine cannot. */
        fun into(web: WebView): TubeInside? = try {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
                !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) null
            else TubeInside().also { me ->
                WebViewCompat.addWebMessageListener(web, "lexia", YOUTUBE) { _, message, _, _, frame ->
                    message.data?.let { me.heard(it, frame) }
                }
                WebViewCompat.addDocumentStartJavaScript(web, FRAME_JS, YOUTUBE)
            }
        } catch (_: Throwable) {
            null
        }

        /** "Fragman kalitesi" in YouTube's words: [height] 720, 1080, 1440 (2K) or 2160 (4K). */
        fun sharpness(height: Int): String = when {
            height >= 2160 -> "hd2160"
            height >= 1440 -> "hd1440"
            height >= 1080 -> "hd1080"
            else -> "hd720"
        }

        /** What the player told of a trailer: `[title, channel, [[language, kind, address], …]]`. */
        internal fun facts(json: String): TrailerFacts? = try {
            val all = JSONArray(json)
            val list = all.getJSONArray(2)
            TrailerFacts(all.optString(0), all.optString(1), (0 until list.length()).map { i ->
                val t = list.getJSONArray(i)
                TrailerText(t.optString(0), t.optString(1) == "asr", t.optString(2))
            })
        } catch (_: Exception) {
            null
        }

        /**
         * In YouTube's frame. To the page around it: "lexia|in" (its words are hidden here), then
         * "lexia|<trailer>|<where its end screen starts, ms>". To LeXia (`lexia`, [heard]):
         * "v|<trailer>|<[title, channel, texts]>" and "c|<trailer>|<the line due>".
         * Tested in scripts/test_tubeinside.js.
         */
        const val FRAME_JS = """(function(){
            if(window.top===window||location.pathname.indexOf('/embed/')!==0)return;
            var sheet=null,id='',track=null,on=null,CC='lexia-cc',most='',told='';
            // H.264 only: every TV's picture chip takes it, and it has the same 1080p. AV1 and VP9, which YouTube sends
            // first, may be worked out on the processor: trailers opened late and stuttered (kullanıcı, 31 Aralık).
            (function(){try{var M=window.MediaSource,no=/av01|vp0?9/i;if(!M||!M.isTypeSupported('video/mp4; codecs="avc1.640028"'))return;
              var t=M.isTypeSupported.bind(M);M.isTypeSupported=function(m){return !no.test(m)&&t(m);};
              var e=HTMLMediaElement.prototype,p=e.canPlayType;e.canPlayType=function(m){return no.test(m)?'':p.call(this,m);};
              var c=navigator.mediaCapabilities;if(c&&c.decodingInfo){var d=c.decodingInfo.bind(c);c.decodingInfo=function(q){
                return q&&q.video&&no.test(q.video.contentType)?Promise.resolve({supported:false,smooth:false,powerEfficient:false}):d(q);};}}catch(x){}})();
            // Hidden, not covered: what is not drawn costs the TV nothing.
            var css='*{visibility:hidden!important}html,body{background:#000!important}video{visibility:visible!important}'+
              'html.'+CC+' .ytp-caption-window-container *{visibility:visible!important}';
            function dress(){
              try{if(!sheet){sheet=new CSSStyleSheet();sheet.replaceSync(css);}
                var l=Array.from(document.adoptedStyleSheets||[]);if(l.indexOf(sheet)<0)document.adoptedStyleSheets=l.concat(sheet);return;}catch(x){}
              if(sheet&&sheet.isConnected)return;var r=document.documentElement;if(!r){setTimeout(dress,0);return;}
              sheet=document.createElement('style');sheet.textContent=css;r.appendChild(sheet);}
            function page(m){try{parent.postMessage('lexia|'+m,'*');}catch(x){}}
            function app(m){try{lexia.postMessage(m);}catch(x){}}
            function player(){return document.getElementById('movie_player');}
            // "Fragman kalitesi": left alone, YouTube picks the picture by itself, often a small one.
            // The one asked for, else the best below it; told once for each trailer.
            var SHARP=['highres','hd2880','hd2160','hd1440','hd1080','hd720','large','medium','small','tiny'];
            // 'auto': YouTube's own choice, by the size it is drawn at; one held before is let go.
            function sharp(){try{if(most==='auto'){if(told&&told!=='auto'){player().setPlaybackQualityRange('auto','auto');told='auto';}return;}
              var p=player(),l=most&&p.getAvailableQualityLevels()||[],v=(p.getVideoData()||{}).video_id||'';
              for(var i=SHARP.indexOf(most);i>=0&&i<SHARP.length;i++)if(l.indexOf(SHARP[i])>=0){
                if(told!==v+SHARP[i]){told=v+SHARP[i];p.setPlaybackQualityRange(SHARP[i],SHARP[i]);}return;}}catch(x){}}
            window.addEventListener('message',function(e){if(e.source!==parent||String(e.data).indexOf('lexia-q|')!==0)return;
              most=e.data.split('|')[1];sharp();});
            dress();page('in');
            // A trailer came into the player: what it knows of it is told once.
            function look(){
              dress();sharp();var r=null;try{r=player().getPlayerResponse();}catch(x){}
              var d=r&&r.videoDetails;if(!d||!d.videoId)return false;if(d.videoId===id)return true;
              put([]);id=d.videoId;try{document.documentElement.classList.remove(CC);}catch(x){}
              var e=(r.endscreen||{}).endscreenRenderer||{},c=((r.captions||{}).playerCaptionsTracklistRenderer||{}).captionTracks||[],l=[];
              for(var i=0;i<c.length;i++)l.push([c[i].languageCode||'',c[i].kind||'',c[i].baseUrl||'']);
              page(id+'|'+(+e.startMs||0));app('v|'+id+'|'+JSON.stringify([String(d.title||''),String(d.author||''),l]));return true;}
            ['loadstart','loadedmetadata','playing'].forEach(function(n){document.addEventListener(n,look,true);});
            // The first one as soon as it is known: its lines are readied while it opens.
            (function first(n){if(!look()&&n<150)setTimeout(function(){first(n+1);},200);})(0);
            // LeXia's lines: a hidden list of their times on YouTube's own picture; which one is due goes back.
            function put(l){var v=document.querySelector('video');
              if(v&&on!==v&&l.length){on=v;track=v.addTextTrack('metadata','lexia');track.mode='hidden';track.addEventListener('cuechange',due);}
              if(!track)return;var c=track.cues;while(c&&c.length)track.removeCue(c[0]);
              for(var i=0;i<l.length;i++)track.addCue(new VTTCue(l[i][0]/1000,l[i][1]/1000,String(i)));
              if(l.length)due();}
            function due(){var a=track.activeCues,n=a&&a.length?a[a.length-1].text:-1;
              if(/ad-showing/.test((player()||{}).className||''))n=-1;app('c|'+id+'|'+n);}
            try{lexia.onmessage=function(e){var m=JSON.parse(e.data);if(m.v!==id)return;
              var h=document.documentElement.classList;if(m.y)h.add(CC);else{h.remove(CC);put(m.l);}};}catch(x){}
            })();"""

        /**
         * In the page around YouTube's player (after [HeroWeb.SUBS_JS]): `inside`, YouTube's words are
         * hidden in there; `ends`, where each trailer's end screen starts (seconds); `tubeSubs`, LeXia
         * could not have the lines, so YouTube's own captions are asked for this trailer.
         */
        const val PAGE_JS = """var ends={},tubeSubs=false,tubes=[],most='';
            // How sharp the trailers are to be, YouTube's word for it; for the ones playing and the ones to come.
            function sharp(q){most=q;if(q)tubes.forEach(function(t){try{t.postMessage('lexia-q|'+q,'https://www.youtube.com');}catch(x){}});}
            window.addEventListener('message',function(e){
              if(e.origin!=='https://www.youtube.com'||String(e.data).indexOf('lexia|')!==0)return;
              var m=e.data.split('|');if(m[1]==='in'){inside=true;fitSet(true);if(e.source&&tubes.indexOf(e.source)<0)tubes.push(e.source);sharp(most);}else ends[m[1]]=(+m[2]||0)/1000;});"""
    }
}
