package tv.lexia.launcher

import android.annotation.SuppressLint
import android.webkit.WebView

/** YouTube's embedded player as the trailer page shows it: its web page and its script. */
internal object TrailerWebPage {
    /** [w] as this page needs it. */
    @SuppressLint("SetJavaScriptEnabled")
    fun dress(w: WebView) {
        w.isFocusable = false
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.setSupportZoom(false)
    }

    /**
     * YouTube's own iframe player. The page address is LeXia's site, so YouTube knows where it is embedded.
     * The frame is taller than the screen (same width): the video keeps the full width with no zoom, while
     * YouTube's title (frame top) and logo and "more videos" (frame bottom) fall off the screen.
     * A marathon keeps a second, hidden player with the next trailer ready, so the next one starts at once.
     * The sound rises softly at the start and falls at the end.
     * [held]: everything is there and it plays only when `play` is called (kullanıcı, 29 Aralık: no empty wait).
     */
    fun load(w: WebView, id: String, start: Int, dubbed: Boolean, sharp: String, held: Boolean) =
        w.loadDataWithBaseURL(Net.OLD_SITE + "/", html(jsId(id), start, dubbed, sharp, held), "text/html", "utf-8", null)

    /**
     * A YouTube id as it may stand in the page's code: only its own letters. Ids come from add-ons and
     * searches too; one with a quote in it could have run its own code in the player page.
     */
    fun jsId(v: String) = v.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }.take(64)

    private fun html(first: String, start: Int, dubbed: Boolean, sharp: String, held: Boolean): String {
        return """
            <!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
            <style>html,body{margin:0;height:100%;background:#000;overflow:hidden}.f{position:fixed;left:0;top:-20vh;width:100vw;height:140vh;pointer-events:none}.f iframe{width:100%;height:100%;border:0}</style>
            </head><body><div class="f" id="w0"><div id="p0"></div></div><div class="f" id="w1" style="visibility:hidden"><div id="p1"></div></div>
            <script>
            // YouTube's script holds back all that stands after it: what the TV says meanwhile is kept, not lost (30 Aralık).
            var told=null;function sharp(){}function play(v,s){told=[v,s,window.noSubs===true];}
            if($held)document.title='l';
            </script>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
            // held: made ready, not to be played until it is asked for (play).
            var held=$held,wantAt=0;
            // bad: the error it had while it was made ready; nobody listened then (30 Aralık).
            var bad=0;
            // want: a trailer asked for while YouTube's player was still loading; it plays, not the first (it was lost, 22 Aralık).
            var P=[null,null],cur=0,cued=['',''],ready=[false,false],player=null,fading=null,faded=false,cut=0,want='';
            // What the channel puts around the trailer (TrailerTrim): from, to = the film's own part of the video.
            ${TrailerTrim.JS}
            var begun=false,from=0,to=0,turn=0,soon=null,who='',what='',which='';
            // YouTube knows the length exactly only once the trailer plays, and its end screen may be told later: the cut follows.
            function sized(){if(!begun||ending)return;var len=0;try{len=player.getDuration();}catch(x){}if(!(len>0))return;
              var tr=lexiaTrim(who,what,len,ends[which]);cut=to=tr.to;from=tr.from;}
            var lastQ='';
            setInterval(function(){try{if(!player||player.getPlayerState()!==1)return;var q=player.getPlaybackQuality()||'';if(q&&q!==lastQ){lastQ=q;document.title='q:'+q;}}catch(x){}},2000);
            // ending: the pause made here to cut the end card is not the viewer's (it would draw the pause look over the end).
            var ending=false;
            function left(){return cut>0&&player&&player.getPlayerState()===1?cut-player.getCurrentTime():99;}
            function atEnd(){try{if(left()<=0.05){cut=0;ending=true;document.title='end';player.pauseVideo();}}catch(x){}}
            // Its last sound goes down with the cut (low), not off like a switch; gone back, it is heard again.
            var low=false;
            function heard(){if(low){low=false;fadeTo(100,300);}}
            // Looked at once a second; in the last one, just as the card would come up.
            function lastLook(){clearTimeout(soon);var l=left();if(l<=0.05){atEnd();return;}
              if(l<=0.35&&!low){low=true;fadeTo(0,l*1000);}soon=setTimeout(lastLook,(l>0.35?l-0.35:l)*1000);}
            setInterval(function(){sized();atEnd();try{var l=left();if(l>1)heard();if(l<1.1)lastLook();else clearTimeout(soon);}catch(x){}},1000);
            var PV={autoplay:0,controls:0,rel:0,playsinline:1,iv_load_policy:3,modestbranding:1,fs:0,disablekb:1,cc_load_policy:0,cc_lang_pref:'tr',hl:'tr'};
            function mk(i,v,start){
              var pv={};for(var k in PV)pv[k]=PV[k];if(start>0)pv.start=start;
              P[i]=new YT.Player('p'+i,{videoId:v,playerVars:pv,
                events:{
                  onReady:function(e){ready[i]=true;subs(e.target);
                    if(i===cur){player=e.target;e.target.setVolume(0);if(held)return;if(want&&(want!==v||wantAt!==start))lexiaLoad(want,wantAt);else e.target.playVideo();want='';}
                    else if(cued[i]&&cued[i]!==v){e.target.cueVideoById(cued[i]);}},
                  onApiChange:function(e){subs(e.target);},
                  onStateChange:function(e){if(i!==cur||lexiaFlow(e.target,e.data))return;
                    if(e.data===1){ending=false;var d={};try{d=e.target.getVideoData()||{};}catch(x){}var a=String(d.author||'');
                      var len=0,now=0;try{len=e.target.getDuration();now=e.target.getCurrentTime()||0;}catch(x){}
                      who=a;what=d.title;which=d.video_id;var tr=lexiaTrim(a,d.title,len,ends[which]);cut=to=tr.to;from=tr.from;
                      if(!begun){begun=true;
                        // Past the channel's logo while the film's picture still covers the screen; told once the film itself plays.
                        if(now<from-0.3||(to>0&&now>=to-1)){var n=turn;e.target.seekTo(from,true);
                          setTimeout(function(){try{if(n===turn&&!faded&&!flow&&e.target.getPlayerState()===1)first(e,a,d);}catch(x){}},900);return;}}
                      if(faded)shown(e,a,d);else first(e,a,d);}
                    else if(e.data===0)document.title='end';else if(e.data===2&&!ending&&(faded||!begun))document.title='pause';},
                  onError:function(e){if(i!==cur)return;if(held)bad=e.data;else document.title='e:'+e.data;}
                }});
            }
            // Shown once its first seconds are in (HeroWeb.FLOW_JS).
            function first(e,a,d){lexiaReady(e.target,function(){shown(e,a,d);});}
            function shown(e,a,d){document.title='p|'+a.replace(/\|/g,' ')+'|'+String(d.title||'');if(!faded){faded=true;fadeTo(100,1600);}setTimeout(function(){subs(e.target);},400);setTimeout(function(){subs(e.target);},2500);}
            function onYouTubeIframeAPIReady(){if(want)mk(0,want,wantAt);else mk(0,'$first',$start);}
            // Subtitles: the trailer's own Turkish ones, else another language's translated to Turkish (HeroWeb.SUBS_JS).
            // A Turkish-dubbed trailer: no subtitles at all (noSubs, set by the app for each trailer).
            var noSubs=$dubbed;
            ${HeroWeb.SUBS_JS}
            // YouTube's words hidden inside its own frame, and where its end screen starts.
            ${TubeInside.PAGE_JS}
            sharp('$sharp');
            // It does not come fast enough: the film's picture covers it ("w") until it goes on ("c").
            ${HeroWeb.FLOW_JS}
            function flSay(m){document.title=m;}
            function flUp(){fadeTo(aim,600);}
            function subs(pl){lexiaSubs(pl,!noSubs&&(!inside||tubeSubs));}
            // Both players' boxes fit the screen while captions show (HeroWeb.SUBS_JS `fit`).
            function lexiaBoxes(){return [document.getElementById('w0'),document.getElementById('w1')];}
            var aim=100;
            function fadeTo(t,ms){clearInterval(fading);aim=t;var p=player;if(!p||!p.setVolume)return;var v=0;try{v=p.getVolume();}catch(x){}
              var n=Math.max(1,Math.round(ms/50)),d=(t-v)/n,k=0;
              fading=setInterval(function(){k++;v+=d;try{p.setVolume(Math.max(0,Math.min(100,Math.round(v))));}catch(x){}if(k>=n)clearInterval(fading);},50);}
            // Paused while nothing comes, YouTube goes on telling that it waits (3): the viewer's pause is kept in flHeld.
            function going(){var s=player.getPlayerState();return s===1||(s===3&&!flHeld);}
            // Yumuşak duraklatma: the sound goes down first, in under a tenth of a second, and comes up again as softly.
            var hush=null;
            function hushed(){clearInterval(hush);hush=null;}
            function pauseNow(){if(!player||flow>1)return;if(flow)lexiaPause(player);else if(going()&&!hush){flHeld=true;clearInterval(fading);
              var p=player,k=0,v=100;try{v=p.getVolume();}catch(x){}
              hush=setInterval(function(){k++;try{p.setVolume(Math.round(v*(4-k)/4));}catch(x){}if(k>3){hushed();p.pauseVideo();}},20);}}
            function playNow(){if(!player||flow||player.getPlayerState()===1)return;flMine=true;flHeld=false;player.playVideo();if(faded)fadeTo(aim,250);}
            function toggle(){if(!player)return;if(flow||going())pauseNow();else playNow();}
            // Left (Home, another app) and back: a wait goes on where it was.
            function rest(){if(!player)return false;if(hush){hushed();player.pauseVideo();return false;}if(flow)flSeq++;else if(!going())return false;player.pauseVideo();return true;}
            function goOn(){if(!player)return;if(flow>1)flHold(player);else if(flow)flGather(player);else playNow();}
            function halt(){hushed();lexiaReset(player);if(player)player.stopVideo();}
            function seek(s){if(!player||flow>1)return;var waits=flow>0,now=lexiaAt(player),t=Math.max(from,now+s);if(to>0)t=Math.min(t,to-1);
              if(t<flBase||t>now+flAhead(player,now))flBase=t;
              if(waits){flFree(player);flLoudAgain(player);}
              if(cut-t>1)heard();
              flMine=true;lexiaJump(player,t);if(waits)player.playVideo();}
            // Where it is, its end, its state, where the film starts: "72.4|140|1|2".
            function place(){return (player&&player.getDuration)?(lexiaAt(player)+'|'+(to>0?to:player.getDuration())+'|'+player.getPlayerState()+'|'+from):'';}
            function lexiaLoad(v,s){if(s>0)player.loadVideoById(v,s);else player.loadVideoById(v);}
            function play(v,s){s=s||0;var first=held&&v==='$first'&&s===$start;held=false;hushed();lexiaReset(player);tubeSubs=false;document.title='';faded=false;low=false;cut=0;ending=false;begun=false;from=0;to=0;turn++;clearTimeout(soon);subTries=0;fit(false);lastQ='';clearInterval(fading);var o=1-cur,b=bad;bad=0;
              // Gone or closed: said at once. Anything else may have passed: loaded anew.
              if(b){if(v==='$first'&&b>=100){document.title='e:'+b;return;}first=false;}
              if(P[o]&&ready[o]&&cued[o]===v){try{player.stopVideo();}catch(x){}
                document.getElementById('w'+cur).style.visibility='hidden';document.getElementById('w'+o).style.visibility='visible';
                cur=o;player=P[o];cued[o]='';player.setVolume(0);player.playVideo();subs(player);}
              else{if(!player){want=v;wantAt=s;return;}player.setVolume(0);if(first){player.playVideo();subs(player);}else lexiaLoad(v,s);}}
            function prep(v){var o=1-cur;if(cued[o]===v)return;cued[o]=v;if(!P[o]){mk(o,v,0);}else if(ready[o]){P[o].cueVideoById(v);}}
            if(typeof told!=='undefined'&&told){noSubs=told[2];play(told[0],told[1]);}
            </script></body></html>
        """.trimIndent()
    }
}
