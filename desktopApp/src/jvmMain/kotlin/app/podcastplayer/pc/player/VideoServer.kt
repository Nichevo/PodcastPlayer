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
    private val onState: (key: String, positionMs: Long, playing: Boolean, ended: Boolean, rate: Float) -> Unit,
) {
    private val token = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server: HttpServer = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "video-server").apply { isDaemon = true } }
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
        val profile = if (accountOn()) listOf("--user-data-dir=${youtube.profile.absolutePath}", "--no-first-run") else emptyList()
        if (edge != null) ProcessBuilder(listOf(edge.absolutePath) + profile + listOf("--app=$url", "--window-size=1280,780")).start()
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
            path.startsWith("/state/") && ex.requestMethod == "POST" -> {
                val body = ex.requestBody.readBytes().toString(Charsets.UTF_8).split(',')
                val pos = (body.getOrNull(0)?.toDoubleOrNull() ?: 0.0) * 1000
                onState(key, pos.toLong(), body.getOrNull(1) == "1", body.getOrNull(2) == "1", body.getOrNull(3)?.toFloatOrNull() ?: 1f)
                send(ex, 204, "text/plain", ByteArray(0))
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

    /** The video's own transcript when the helper has made one, else the episode's: [[startMs, text], ...]. */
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
  aside { width:340px; border-left:1px solid #E6E3F5; overflow-y:auto; background:#fff; padding:8px; }
  aside h2 { font-size:13px; color:var(--quiet); margin:6px 8px; }
  .line { display:flex; gap:8px; padding:6px 8px; border-radius:8px; cursor:pointer; font-size:13px; line-height:1.4; }
  .line:hover { background:#F7F6FD; } .line.cur { background:var(--soft); }
  .line time { color:var(--quiet); font-size:11px; min-width:44px; padding-top:2px; }
</style></head>
<body>
<main>
  <header><h1>{{TITLE}}</h1><p>{{SHOW}}</p></header>
  <div class="stage">{{PLAYER}}</div>
  <div class="bar">
    <button id="back">⟲ 15</button><button id="fwd">30 ⟳</button>
    <span style="flex:1"></span>
    <span>Speed</span><span id="speeds"></span>
    <button id="tx">Transcript</button>
  </div>
</main>
<aside id="side"><h2>Transcript</h2><div id="lines"><p style="color:#6B6790;font-size:13px;margin:8px">The transcript appears here once the PC has transcribed this video.</p></div></aside>
<script>
const KEY="{{KEY}}", TOKEN="{{TOKEN}}", START={{START}}, SAVED={{SAVED}}, YT="{{YT}}";
let rate={{RATE}}, ytPlayer=null, lines=[], lastSent=0;
const v=document.getElementById("v");
function now(){ return v ? v.currentTime : (ytPlayer && ytPlayer.getCurrentTime ? ytPlayer.getCurrentTime() : 0); }
function playing(){ return v ? !v.paused && !v.ended : (ytPlayer && ytPlayer.getPlayerState && ytPlayer.getPlayerState()===1); }
function ended(){ return v ? v.ended : (ytPlayer && ytPlayer.getPlayerState && ytPlayer.getPlayerState()===0); }
function seek(s){ s=Math.max(0,s); if(v) v.currentTime=s; else if(ytPlayer) ytPlayer.seekTo(s,true); report(true); }
function setRate(r){ rate=r; if(v) v.playbackRate=r; else if(ytPlayer && ytPlayer.setPlaybackRate) ytPlayer.setPlaybackRate(Math.min(r,2)); drawSpeeds(); report(true); }
function report(force){
  const t=Date.now(); if(!force && t-lastSent<2000) return; lastSent=t;
  fetch("/state/"+KEY+"?k="+TOKEN,{method:"POST",body:[now().toFixed(2),playing()?1:0,ended()?1:0,rate].join(",")}).catch(()=>{});
}
function drawSpeeds(){
  const el=document.getElementById("speeds"); el.innerHTML="";
  [1,1.5,1.8,2,2.2,2.5,3].forEach(s=>{ const b=document.createElement("button"); b.textContent=s+"x"; if(Math.abs(s-rate)<0.01) b.className="on"; b.onclick=()=>setRate(s); el.appendChild(b); });
}
document.getElementById("back").onclick=()=>seek(now()-15);
document.getElementById("fwd").onclick=()=>seek(now()+30);
document.getElementById("tx").onclick=()=>{ const a=document.getElementById("side"); a.style.display=a.style.display==="none"?"":"none"; };
document.addEventListener("keydown",e=>{
  if(e.key===" "){ e.preventDefault(); if(v){ v.paused?v.play():v.pause(); } else if(ytPlayer){ playing()?ytPlayer.pauseVideo():ytPlayer.playVideo(); } report(true); }
  if(e.key==="ArrowLeft"){ e.preventDefault(); seek(now()-15); }
  if(e.key==="ArrowRight"){ e.preventDefault(); seek(now()+30); }
});
if(v){
  v.addEventListener("loadedmetadata",()=>{ if(START>0) v.currentTime=START; v.playbackRate=rate; v.preservesPitch=true; });
  ["play","pause","seeked","ended","ratechange"].forEach(n=>v.addEventListener(n,()=>{ if(n==="ratechange") rate=v.playbackRate; report(true); }));
}
if(!SAVED && YT){
  const s=document.createElement("script"); s.src="https://www.youtube.com/iframe_api"; document.head.appendChild(s);
  window.onYouTubeIframeAPIReady=()=>{
    ytPlayer=new YT.Player("yt",{ videoId:YT, host:"{{HOST}}",
      playerVars:{ start:START, autoplay:1, rel:0, origin:location.origin },
      events:{ onReady:e=>{ e.target.setPlaybackRate(Math.min(rate,2)); e.target.playVideo(); }, onStateChange:()=>report(true) } });
  };
}
setInterval(()=>{ report(false); follow(); },1000);
window.addEventListener("beforeunload",()=>{ navigator.sendBeacon && navigator.sendBeacon("/state/"+KEY+"?k="+TOKEN,[now().toFixed(2),0,ended()?1:0,rate].join(",")); });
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
    if(!j){ setTimeout(loadLines,60000); return; }
    lines=j; const box=document.getElementById("lines"); box.innerHTML="";
    j.forEach((l,i)=>{ const d=document.createElement("div"); d.className="line"; d.id="l"+i;
      const tm=document.createElement("time"); tm.textContent=clock(l[0]); const p=document.createElement("span"); p.textContent=l[1];
      d.appendChild(tm); d.appendChild(p); d.onclick=()=>seek(l[0]/1000); box.appendChild(d); });
  }).catch(()=>setTimeout(loadLines,60000));
}
drawSpeeds(); loadLines();
</script>
</body></html>
""".trimIndent()
    }
}
