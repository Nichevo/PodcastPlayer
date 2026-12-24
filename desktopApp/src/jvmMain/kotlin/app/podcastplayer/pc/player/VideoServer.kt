package app.podcastplayer.pc.player

import app.podcastplayer.core.pc.PcResult
import app.podcastplayer.core.sync.SyncEpisode
import app.podcastplayer.pc.AppFiles
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.awt.Desktop
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Plays videos in a browser window of their own (Edge's app mode on Windows: no tabs or address
 * bar), served from this PC only (127.0.0.1, with a random token in every address). A saved file
 * plays from disk; otherwise the YouTube player streams it. The page reports where it is every
 * couple of seconds, so the PC (and from there the phone) keeps the place.
 */
class VideoServer(
    private val videos: Videos,
    private val lib: Library,
    private val youtube: YouTube,
    /** Hears where each window is; true tells the window to pause. */
    private val onState: (key: String, positionMs: Long, playing: Boolean, ended: Boolean, rate: Float) -> Boolean,
) {
    private val token = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        // As many threads as it takes: a paused video holds on to one, and a few of those left none for the reports.
        executor = Executors.newCachedThreadPool { r -> Thread(r, "video-server").apply { isDaemon = true } }
        createContext("/") { ex -> runCatching { handle(ex) }.onFailure { runCatching { ex.sendResponseHeaders(500, -1); ex.close() } } }
        start()
    }
    private val port get() = server.address.port

    /** Opens the video window for [e], starting at [startMs]. */
    fun open(e: SyncEpisode, startMs: Long) {
        val speed = lib.speedFor(e)
        val url = "http://127.0.0.1:$port/watch/${e.key}?k=$token&t=${startMs / 1000}&rate=$speed"
        val edge = YouTube.edge()
        // With the YouTube account on, the window uses its own profile (where you signed in), so videos play as you.
        val profile = if (accountOn()) youtube.browserArgs() else emptyList()
        if (edge != null) ProcessBuilder(listOf(edge.absolutePath) + profile + listOf("--app=$url", "--window-size=${Prefs.value.videoWindowWidth},${Prefs.value.videoWindowHeight}")).start()
        else Desktop.getDesktop().browse(URI(url))
    }

    private fun accountOn() = Prefs.value.youtubeAccount && youtube.lists.value.signedIn

    fun stop() = server.stop(0)

    private fun handle(ex: HttpExchange) {
        val path = ex.requestURI.path
        val q = ex.requestURI.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        if (q["k"] != token) return send(ex, 403, "text/plain", "Forbidden".toByteArray())
        val key = path.substringAfterLast('/').takeIf { it.matches(Regex("[0-9a-f]{16}")) } ?: return send(ex, 404, "text/plain", ByteArray(0))
        when {
            path.startsWith("/watch/") -> send(ex, 200, "text/html; charset=utf-8", page(key, q["t"]?.toLongOrNull() ?: 0, q["rate"]?.toFloatOrNull() ?: 1f).toByteArray())
            path.startsWith("/file/") -> serveFile(ex, videos.saved(key) ?: return send(ex, 404, "text/plain", ByteArray(0)))
            path.startsWith("/transcript/") -> send(ex, 200, "application/json", transcriptJson(key).toByteArray())
            path.startsWith("/prefs/") && ex.requestMethod == "POST" -> {
                val f = ex.requestBody.readBytes().toString(Charsets.UTF_8).split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                fun int(k: String, lo: Int, hi: Int) = f[k]?.toIntOrNull()?.coerceIn(lo, hi)
                Prefs.change { p ->
                    p.copy(
                        videoTranscript = f["tx"]?.let { it == "1" } ?: p.videoTranscript,
                        videoTranscriptWidth = int("w", 200, 900) ?: p.videoTranscriptWidth,
                        videoTextSize = int("font", 10, 24) ?: p.videoTextSize,
                        videoCompact = f["compact"]?.let { it == "1" } ?: p.videoCompact,
                        videoWindowWidth = int("ww", 480, 7680) ?: p.videoWindowWidth,
                        videoWindowHeight = int("wh", 320, 4320) ?: p.videoWindowHeight,
                    )
                }
                send(ex, 204, "text/plain", ByteArray(0))
            }
            path.startsWith("/state/") && ex.requestMethod == "POST" -> {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8).split(',')
                val pos = (body.getOrNull(0)?.toDoubleOrNull() ?: 0.0) * 1000
                val pause = onState(key, pos.toLong(), body.getOrNull(1) == "1", body.getOrNull(2) == "1", body.getOrNull(3)?.toFloatOrNull() ?: 1f)
                if (pause) send(ex, 200, "text/plain", "pause".toByteArray()) else send(ex, 204, "text/plain", ByteArray(0))
            }
            else -> send(ex, 404, "text/plain", ByteArray(0))
        }
    }

    private fun send(ex: HttpExchange, code: Int, type: String, body: ByteArray) {
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Cache-Control", "no-store")
        // YouTube's player refuses to play (error 153) when the page sends no referrer.
        ex.responseHeaders.add("Referrer-Policy", "strict-origin-when-cross-origin")
        ex.sendResponseHeaders(code, if (code == 204 || body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty() && code != 204) ex.responseBody.use { it.write(body) } else ex.close()
    }

    /** Streams a file, honouring Range requests so the video can seek. */
    private fun serveFile(ex: HttpExchange, f: File) {
        val len = f.length()
        val type = when (f.extension.lowercase()) { "webm" -> "video/webm"; "mkv" -> "video/x-matroska"; "mp3" -> "audio/mpeg"; "m4a" -> "audio/mp4"; else -> "video/mp4" }
        ex.responseHeaders.add("Content-Type", type)
        ex.responseHeaders.add("Accept-Ranges", "bytes")
        val range = ex.requestHeaders.getFirst("Range")?.let { Regex("""bytes=(\d*)-(\d*)""").find(it) }
        var start = 0L
        var end = len - 1
        if (range != null) {
            val (a, b) = range.destructured
            if (a.isNotEmpty()) { start = a.toLong(); if (b.isNotEmpty()) end = minOf(b.toLong(), len - 1) } else if (b.isNotEmpty()) start = maxOf(0, len - b.toLong())
            if (start >= len) { ex.responseHeaders.add("Content-Range", "bytes */$len"); ex.sendResponseHeaders(416, -1); ex.close(); return }
            ex.responseHeaders.add("Content-Range", "bytes $start-$end/$len")
            ex.sendResponseHeaders(206, end - start + 1)
        } else ex.sendResponseHeaders(200, len)
        if (ex.requestMethod == "HEAD") { ex.close(); return }
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(256 * 1024)
            var left = end - start + 1
            ex.responseBody.use { out ->
                while (left > 0) {
                    val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) break
                    runCatching { out.write(buf, 0, n) }.onFailure { return } // The page moved on (seek).
                    left -= n
                }
            }
        }
    }

    /** The video's own transcript as [[startMs, text], ...], or null until the helper has made one (the audio's times may not fit). */
    private fun transcriptJson(key: String): String {
        val r = PcResult.parse(videos.transcriptFile(key).takeIf { it.exists() }?.readText()) ?: return "null"
        val sb = StringBuilder("[")
        r.segments.forEachIndexed { i, s ->
            if (i > 0) sb.append(',')
            sb.append('[').append(s.startMs).append(',').append(jsonString(s.text)).append(']')
        }
        return sb.append(']').toString()
    }

    private fun jsonString(s: String): String = buildString {
        append('"')
        s.forEach { c ->
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append(' ')
                c == '<' -> append("\\u003c")
                else -> append(c)
            }
        }
        append('"')
    }

    private fun page(key: String, startSec: Long, rate: Float): String {
        val e = lib.episode(key) ?: videos.data.value.episodes[key]
        val title = htmlEscape(e?.title ?: "Video")
        val show = htmlEscape(e?.podcastTitle.orEmpty())
        val saved = videos.saved(key) != null
        val yt = videos.entry(key)?.source?.youtubeId
        val player = when {
            saved -> """<video id="v" src="/file/$key?k=$token" controls autoplay preload="auto"></video>"""
            yt != null -> """<div id="yt"></div>"""
            else -> """<p class="none">This video isn't saved yet and can't be streamed.</p>"""
        }
        return PAGE
            .replace("{{TITLE}}", title).replace("{{SHOW}}", show).replace("{{PLAYER}}", player)
            .replace("{{KEY}}", key).replace("{{TOKEN}}", token).replace("{{START}}", startSec.toString())
            .replace("{{RATE}}", rate.toString()).replace("{{YT}}", yt.orEmpty()).replace("{{SAVED}}", saved.toString())
            .replace("{{TX}}", if (Prefs.value.videoTranscript) "1" else "0")
            .replace("{{TXW}}", Prefs.value.videoTranscriptWidth.toString())
            .replace("{{FONT}}", Prefs.value.videoTextSize.toString())
            .replace("{{COMPACT}}", if (Prefs.value.videoCompact) "1" else "0")
            .replace("{{BACK}}", Prefs.value.skipBackSec.toString())
            .replace("{{FWD}}", Prefs.value.skipForwardSec.toString())
            .replace("{{HOST}}", if (accountOn()) "https://www.youtube.com" else "https://www.youtube-nocookie.com")
    }

    private fun htmlEscape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private companion object {
        val PAGE = """
<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><title>{{TITLE}}</title>
<meta name="referrer" content="strict-origin-when-cross-origin">
<style>
  :root { --indigo:#2E2A6B; --soft:#F1EFFD; --quiet:#6B6790; }
  * { box-sizing: border-box; }
  body { margin:0; font-family: "Segoe UI", system-ui, sans-serif; background:#FBFAFF; color:#1D1B2C; display:flex; height:100vh; }
  main { flex:1; display:flex; flex-direction:column; min-width:0; }
  header { padding:10px 16px; }
  header h1 { font-size:16px; margin:0; } header p { margin:2px 0 0; color:var(--quiet); font-size:12px; }
  .stage { flex:1; background:#000; display:flex; align-items:center; justify-content:center; min-height:0; }
  video, #yt, iframe { width:100%; height:100%; background:#000; border:0; }
  .none { color:#fff; }
  .bar { display:flex; gap:8px; align-items:center; padding:8px 16px; background:#fff; border-top:1px solid #E6E3F5; font-size:13px; }
  .bar button { border:1px solid #D9D5F0; background:#fff; border-radius:8px; padding:4px 10px; cursor:pointer; }
  .bar .on { background:var(--indigo); color:#fff; }
  aside { width:340px; overflow-y:auto; background:#fff; padding:8px; flex:none; }
  #grip { width:6px; cursor:col-resize; background:#E6E3F5; flex:none; } #grip:hover, #grip.drag { background:#8F86FF; }
  body.notx aside, body.notx #grip { display:none; }
  #showtx { display:none; position:fixed; right:0; top:40%; z-index:6; writing-mode:vertical-rl; background:var(--indigo); color:#fff;
    border:0; border-radius:8px 0 0 8px; padding:12px 6px; cursor:pointer; font-size:12px; opacity:.85; }
  body.notx #showtx { display:block; }
  body.compact header { display:none; }
  body.compact .bar { position:fixed; left:0; right:0; bottom:0; opacity:0; transition:opacity .2s; z-index:5; }
  body.compact .bar:hover, body.compact.show .bar { opacity:1; }
  body.dragging iframe { pointer-events:none; }
  .bar .sep { width:1px; height:20px; background:#E6E3F5; margin:0 4px; }
  .bar, .bar button, .bar span { white-space:nowrap; }
  .bar button, #speeds { flex:none; }
  /* The key list gives way first when the window is narrow, instead of the bar wrapping. */
  .keys { color:var(--quiet); font-size:11px; min-width:0; flex:0 1 auto; overflow:hidden; text-overflow:ellipsis; }
  @media (max-width: 1100px) { .keys { display:none; } }
  .stage:fullscreen { background:#000; }
  aside h2 { font-size:13px; color:var(--quiet); margin:6px 8px; }
  .line { display:flex; gap:8px; padding:6px 8px; border-radius:8px; cursor:pointer; font-size:var(--font,13px); line-height:1.45; }
  .line:hover { background:#F7F6FD; } .line.cur { background:var(--soft); }
  .line time { color:var(--quiet); font-size:11px; min-width:44px; padding-top:2px; }
</style></head>
<body>
<main>
  <header><h1>{{TITLE}}</h1><p>{{SHOW}}</p></header>
  <div class="stage">{{PLAYER}}</div>
  <div class="bar">
    <button id="back">⟲ {{BACK}}</button><button id="fwd">{{FWD}} ⟳</button>
    <span class="keys">Space play · ← → skip · T transcript · F full screen · C compact · P picture in picture · + − speed</span>
    <span style="flex:1"></span>
    <span>Speed</span><span id="speeds"></span>
    <span class="sep"></span>
    <button id="tx" title="Show or hide the transcript (T)">Transcript</button>
    <button id="smaller" title="Smaller transcript text">A−</button><button id="bigger" title="Bigger transcript text">A+</button>
    <button id="compact" title="Hide the title and this bar until you point at it (C)">Compact</button>
    <button id="pip" title="Picture in picture (P)">PiP</button>
    <button id="full" title="Full screen (F)">⛶</button>
  </div>
</main>
<div id="grip" title="Drag to resize the transcript"></div>
<button id="showtx" title="Show the transcript (T)">Transcript ‹</button>
<aside id="side"><h2>Transcript</h2><div id="lines"><p style="color:#6B6790;font-size:13px;margin:8px">The transcript appears here once the PC has transcribed this video.</p></div></aside>
<script>
const KEY="{{KEY}}", TOKEN="{{TOKEN}}", START={{START}}, SAVED={{SAVED}}, YTID="{{YT}}", BACK={{BACK}}, FWD={{FWD}};
let tx={{TX}}===1, txw={{TXW}}, font={{FONT}}, compact={{COMPACT}}===1;
function savePrefs(extra){
  const b="tx="+(tx?1:0)+"&w="+txw+"&font="+font+"&compact="+(compact?1:0)+(extra||"");
  fetch("/prefs/"+KEY+"?k="+TOKEN,{method:"POST",body:b}).catch(()=>{});
}
function applyLayout(){
  document.body.classList.toggle("notx",!tx); document.body.classList.toggle("compact",compact);
  document.getElementById("side").style.width=txw+"px"; document.documentElement.style.setProperty("--font",font+"px");
  document.getElementById("tx").className=tx?"on":""; document.getElementById("compact").className=compact?"on":"";
}
function toggleTx(){ tx=!tx; applyLayout(); savePrefs(); }
function toggleCompact(){ compact=!compact; applyLayout(); savePrefs(); }
function full(){ const s=document.querySelector(".stage"); if(document.fullscreenElement) document.exitFullscreen(); else s.requestFullscreen().catch(()=>{}); }
function pip(){ if(!v) { alertless("Picture in picture works once the video is saved on the PC."); return; }
  if(document.pictureInPictureElement) document.exitPictureInPicture(); else v.requestPictureInPicture().catch(()=>{}); }
function alertless(msg){ const b=document.getElementById("pip"); b.title=msg; b.textContent="PiP (saved videos only)"; setTimeout(()=>{ b.textContent="PiP"; },3000); }
const SPEEDS=[1,1.25,1.5,1.8,2,2.2,2.5,3];
function nudge(up){ const i=SPEEDS.findIndex(s=>s>=rate-0.001); const j=Math.max(0,Math.min(SPEEDS.length-1,(i<0?SPEEDS.length-1:i)+(up?1:-1))); setRate(SPEEDS[j]); }
let rate={{RATE}}, ytPlayer=null, lines=[], lastSent=0, started=false;
const v=document.getElementById("v");
function now(){ return v ? v.currentTime : (ytPlayer && ytPlayer.getCurrentTime ? ytPlayer.getCurrentTime() : 0); }
function playing(){ return v ? !v.paused && !v.ended && v.readyState>0 : (ytPlayer && ytPlayer.getPlayerState && ytPlayer.getPlayerState()===1); }
function ended(){ return v ? v.ended : (ytPlayer && ytPlayer.getPlayerState && ytPlayer.getPlayerState()===0); }
function seek(s){ s=Math.max(0,s); if(v) v.currentTime=s; else if(ytPlayer) ytPlayer.seekTo(s,true); report(true); }
function setRate(r){ rate=r; if(v) v.playbackRate=r; else if(ytPlayer && ytPlayer.setPlaybackRate) ytPlayer.setPlaybackRate(Math.min(r,2)); drawSpeeds(); report(true); }
function report(force){
  // Nothing to say until it has played: a video that never starts would put the episode back to 0:00.
  if(!started){ if(!playing()) return; started=true; }
  const t=Date.now(); if(!force && t-lastSent<2000) return; lastSent=t;
  fetch("/state/"+KEY+"?k="+TOKEN,{method:"POST",body:[now().toFixed(2),playing()?1:0,ended()?1:0,rate].join(",")})
    // The audio was started in the app meanwhile.
    .then(r=>r.text()).then(t=>{ if(t==="pause"){ if(v) v.pause(); else ytPlayer.pauseVideo(); } }).catch(()=>{});
}
function drawSpeeds(){
  const el=document.getElementById("speeds"); el.innerHTML="";
  SPEEDS.forEach(s=>{ const b=document.createElement("button"); b.textContent=s+"x"; if(Math.abs(s-rate)<0.01) b.className="on"; b.onclick=()=>setRate(s); el.appendChild(b); });
}
document.getElementById("back").onclick=()=>seek(now()-BACK);
document.getElementById("fwd").onclick=()=>seek(now()+FWD);
document.getElementById("tx").onclick=toggleTx;
document.getElementById("showtx").onclick=toggleTx;
document.getElementById("compact").onclick=toggleCompact;
document.getElementById("full").onclick=full;
document.getElementById("pip").onclick=pip;
document.getElementById("smaller").onclick=()=>{ font=Math.max(10,font-1); applyLayout(); savePrefs(); };
document.getElementById("bigger").onclick=()=>{ font=Math.min(24,font+1); applyLayout(); savePrefs(); };
// Drag the line between the video and the transcript to resize it.
(function(){
  const g=document.getElementById("grip"); let x0=0,w0=0;
  g.addEventListener("mousedown",e=>{ x0=e.clientX; w0=txw; g.classList.add("drag"); document.body.classList.add("dragging"); e.preventDefault(); });
  window.addEventListener("mousemove",e=>{ if(!g.classList.contains("drag")) return; txw=Math.max(200,Math.min(Math.min(900,window.innerWidth-320),w0+(x0-e.clientX))); applyLayout(); });
  window.addEventListener("mouseup",()=>{ if(!g.classList.contains("drag")) return; g.classList.remove("drag"); document.body.classList.remove("dragging"); savePrefs(); });
})();
// Remember the window size for next time.
let rs=null; window.addEventListener("resize",()=>{ clearTimeout(rs); rs=setTimeout(()=>{ if(!document.fullscreenElement) savePrefs("&ww="+window.outerWidth+"&wh="+window.outerHeight); },800); });
// In compact mode the bar shows for a moment when the mouse moves.
let hide=null; document.addEventListener("mousemove",()=>{ if(!compact) return; document.body.classList.add("show"); clearTimeout(hide); hide=setTimeout(()=>document.body.classList.remove("show"),2000); });
document.addEventListener("keydown",e=>{
  if(e.target && (e.target.tagName==="INPUT" || e.target.tagName==="TEXTAREA")) return;
  const k=e.key.toLowerCase();
  if(e.key===" "){ e.preventDefault(); if(v){ v.paused?v.play():v.pause(); } else if(ytPlayer){ playing()?ytPlayer.pauseVideo():ytPlayer.playVideo(); } report(true); }
  else if(e.key==="ArrowLeft"){ e.preventDefault(); seek(now()-BACK); }
  else if(e.key==="ArrowRight"){ e.preventDefault(); seek(now()+FWD); }
  else if(k==="t") toggleTx();
  else if(k==="c") toggleCompact();
  else if(k==="f") full();
  else if(k==="p") pip();
  else if(e.key==="+"||e.key==="=") nudge(true);
  else if(e.key==="-"||e.key==="_") nudge(false);
});
if(v){
  v.addEventListener("loadedmetadata",()=>{ if(START>0) v.currentTime=START; v.playbackRate=rate; v.preservesPitch=true; });
  ["play","pause","seeked","ended","ratechange"].forEach(n=>v.addEventListener(n,()=>{ if(n==="ratechange") rate=v.playbackRate; report(true); }));
}
// YTID, not YT: YouTube's own script needs that name.
if(!SAVED && YTID){
  const s=document.createElement("script"); s.src="https://www.youtube.com/iframe_api"; document.head.appendChild(s);
  window.onYouTubeIframeAPIReady=()=>{
    ytPlayer=new YT.Player("yt",{ videoId:YTID, host:"{{HOST}}",
      playerVars:{ start:START, autoplay:1, rel:0, origin:location.origin },
      events:{ onReady:e=>{ e.target.setPlaybackRate(Math.min(rate,2)); e.target.playVideo(); }, onStateChange:()=>report(true) } });
  };
}
setInterval(()=>{ report(false); follow(); },1000);
window.addEventListener("beforeunload",()=>{ started && navigator.sendBeacon && navigator.sendBeacon("/state/"+KEY+"?k="+TOKEN,[now().toFixed(2),0,ended()?1:0,rate].join(",")); });
function follow(){
  if(!lines.length) return;
  const t=now()*1000; let cur=-1;
  for(let i=0;i<lines.length;i++){ if(lines[i][0]<=t) cur=i; else break; }
  document.querySelectorAll(".line.cur").forEach(x=>x.classList.remove("cur"));
  const el=document.getElementById("l"+cur);
  if(el){ el.classList.add("cur"); if(playing()) el.scrollIntoView({block:"center",behavior:"smooth"}); }
}
function clock(ms){ const s=Math.floor(ms/1000),h=Math.floor(s/3600),m=Math.floor(s%3600/60),x=s%60; return (h?h+":"+String(m).padStart(2,"0"):m)+":"+String(x).padStart(2,"0"); }
function loadLines(){
  fetch("/transcript/"+KEY+"?k="+TOKEN).then(r=>r.json()).then(j=>{
    if(!j){ setTimeout(loadLines,15000); return; }
    lines=j; const box=document.getElementById("lines"); box.innerHTML="";
    j.forEach((l,i)=>{ const d=document.createElement("div"); d.className="line"; d.id="l"+i;
      const tm=document.createElement("time"); tm.textContent=clock(l[0]); const p=document.createElement("span"); p.textContent=l[1];
      d.appendChild(tm); d.appendChild(p); d.onclick=()=>seek(l[0]/1000); box.appendChild(d); });
  }).catch(()=>setTimeout(loadLines,60000));
}
applyLayout(); drawSpeeds(); loadLines();
</script>
</body></html>
""".trimIndent()
    }
}
