package app.podcastplayer.pc.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.podcastplayer.core.ads.AdSegment
import app.podcastplayer.core.audio.AdReason
import app.podcastplayer.core.audio.NameSource
import app.podcastplayer.core.audio.NamedVoices
import app.podcastplayer.core.audio.SoundProfile
import app.podcastplayer.core.audio.VoiceSummary
import app.podcastplayer.core.audio.VoiceTurn
import app.podcastplayer.core.sync.SyncEpisode
import kotlinx.coroutines.launch

/** Colours for voice 1, 2, 3, 4. Ads use the theme's tertiary (amber). */
val VoiceColors = listOf(Color(0xFF5B54C9), Color(0xFF1F9D8B), Color(0xFFC2417A), Color(0xFF7A8F1E))

private val AdAmber = Color(0xFFE08A1E)

@Composable
private fun adColor() = AdAmber

private fun voiceColor(v: Int, ad: Color) = if (v == VoiceTurn.AD) ad else VoiceColors[v.coerceIn(0, VoiceColors.lastIndex)]

/**
 * The player's seek bar companion: the episode's loudness as a thin line, who's talking as
 * coloured blocks under it, and ad breaks shaded. Sits right above the slider.
 */
@Composable
fun SoundStrip(profile: SoundProfile, voices: VoiceSummary?, ads: List<AdSegment>, durationMs: Long, modifier: Modifier = Modifier) {
    val line = Indigo
    val ad = adColor()
    val dur = durationMs.coerceAtLeast(profile.seconds * 1000L).coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().height(30.dp).padding(horizontal = 10.dp)) {
        val voiceH = 5.dp.toPx()
        val graphH = size.height - voiceH - 3.dp.toPx()
        shadeAds(ads, dur, ad)
        drawArea(profile, profile.loudDb, LOUD_MIN, LOUD_MAX, dur, 0L, dur, line, graphH, fillAlpha = 0.14f, strokeAlpha = 0.6f)
        voices?.let { drawVoices(it, dur, 0L, dur, size.height - voiceH, voiceH, ad) }
    }
}

/**
 * The Sound tab of the episode panel (same as the phone's Sound page): loudness, tone and who's talking along the whole episode (or the ten minutes
 * around now), with how much each voice talks and why each ad break was marked. Tap or drag to jump.
 */
@Composable
fun SoundPane(
    profile: SoundProfile?,
    named: NamedVoices?,
    onNameVoice: (Int) -> Unit,
    reasons: List<AdReason>,
    ads: List<AdSegment>,
    positionMs: Long,
    durationMs: Long,
    downloaded: Boolean,
    measuring: Float?,
    /** Its turn hasn't come: what's going on instead, and how far along if known. */
    waiting: Pair<String, Float?>?,
    /** Why it couldn't be downloaded or measured. */
    problem: String?,
    onSeek: (Long) -> Unit,
    onMeasure: () -> Unit,
    /** Voices were told apart by the speaker recognition model, not just guessed from their tone. */
    voicesSorted: Boolean,
) {
    val voices = named?.summary
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (profile == null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sound", style = MaterialTheme.typography.titleSmall)
                when {
                    measuring != null -> {
                        Text("Measuring loudness, tone and voices… ${(measuring * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { measuring }, modifier = Modifier.fillMaxWidth())
                    }
                    waiting != null -> {
                        Text(waiting.first, style = MaterialTheme.typography.bodyMedium)
                        val at = waiting.second
                        if (at != null) LinearProgressIndicator(progress = { at }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    problem != null -> {
                        Text("This episode couldn't be measured: $problem", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = onMeasure) { Text("Try again") }
                    }
                    downloaded -> {
                        Text(
                            "See how loud and bright the episode is, who's talking when, and where the ads are. " +
                                "Measured on this PC from the episode itself, so your volume doesn't matter. Takes a few seconds.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = onMeasure) { Text("Measure this episode") }
                    }
                    else -> {
                        Text(
                            "The sound is measured from a copy of the episode on this PC. Episodes in Up Next get one by themselves; " +
                                "this one doesn't have one yet.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = onMeasure) { Text("Get the episode and measure it") }
                    }
                }
            }
            return@Column
        }
        val dur = durationMs.coerceAtLeast(profile.seconds * 1000L).coerceAtLeast(1)
        var near by rememberSaveable { mutableStateOf(false) }
        val (from, to) = if (near) {
            val a = (positionMs - 5 * 60_000).coerceIn(0, (dur - 10 * 60_000).coerceAtLeast(0))
            a to (a + 10 * 60_000).coerceAtMost(dur)
        } else 0L to dur
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !near, onClick = { near = false }, label = { Text("Whole episode") })
            FilterChip(selected = near, onClick = { near = true }, label = { Text("10 min around now") })
        }
        val primary = Indigo
        val tone = VoiceColors[1]
        val ad = adColor()
        Lane("Loudness", "episode audio, not your volume", from, to, positionMs, onSeek) {
            shadeAds(ads, dur, ad, from, to)
            drawArea(profile, profile.loudDb, LOUD_MIN, LOUD_MAX, dur, from, to, primary, size.height)
        }
        Lane("Tone", "darker ↔ brighter", from, to, positionMs, onSeek) {
            shadeAds(ads, dur, ad, from, to)
            drawArea(profile, profile.toneHz, TONE_MIN, TONE_MAX, dur, from, to, tone, size.height)
        }
        Lane("Who's talking", null, from, to, positionMs, onSeek, height = 30.dp) {
            shadeAds(ads, dur, ad, from, to)
            voices?.let { drawVoices(it, dur, from, to, 6.dp.toPx(), size.height - 12.dp.toPx(), ad) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in 0..4) {
                Text(
                    clock(from + (to - from) * i / 4),
                    style = MaterialTheme.typography.labelSmall,
                    color = Quiet,
                )
            }
        }
        if (named != null && voices != null && voices.voices > 0) {
            InfoCard("Who's talking", if (voicesSorted) "click a name to change it" else "rough guess") {
                val talk = voices.talkMs()
                val total = (talk.sum() + voices.adMs).coerceAtLeast(1)
                // A voice joined to another under one name has no time of its own.
                talk.forEachIndexed { v, ms ->
                    if (ms > 0) {
                        if (named.canName(v)) PersonRow(named, v, ms) { onNameVoice(v) }
                        else ShareRow(VoiceColors[v.coerceAtMost(VoiceColors.lastIndex)], "Voice ${v + 1}", ms, total)
                    }
                }
                if (voices.adMs > 0) ShareRow(ad, "Ads", voices.adMs, total)
                if (!voicesSorted) Text(
                    if (measuring != null) "Telling the voices apart… ${(measuring * 100).toInt()}%" else "People who sound alike may show as one voice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Quiet,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (reasons.isNotEmpty()) {
            InfoCard("Ad breaks", "why they were marked") {
                reasons.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).pointerInput(r) { detectTapGestures { onSeek(r.ad.startMs) } }.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${clock(r.ad.startMs)} · ${clock(r.ad.endMs - r.ad.startMs)}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            (if (r.count > 1) listOf("${r.count} ads") else emptyList<String>()).plus(r.reasons).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = Quiet,
                        )
                    }
                }
            }
        }
        Text(
            "Measured on this PC from the episode's audio. Voices can still be mixed up now and then.",
            style = MaterialTheme.typography.labelSmall,
            color = Quiet,
            modifier = Modifier.padding(16.dp),
        )
        Spacer(Modifier.height(64.dp))
    }
}

@Composable
private fun Lane(
    title: String,
    hint: String?,
    fromMs: Long,
    toMs: Long,
    positionMs: Long,
    onSeek: (Long) -> Unit,
    height: Dp = 44.dp,
    draw: DrawScope.() -> Unit,
) {
    val cursor = Indigo
    Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Indigo)
            if (hint != null) Text(
                "  $hint",
                style = MaterialTheme.typography.labelSmall,
                color = Quiet,
            )
        }
        Spacer(Modifier.height(4.dp))
        // The stretch shown moves along as the episode plays: a drag must outlive that, and jumps once, at its end.
        val from by rememberUpdatedState(fromMs)
        val to by rememberUpdatedState(toMs)
        val seek by rememberUpdatedState(onSeek)
        var dragged by remember { mutableStateOf<Long?>(null) }
        fun at(x: Float, w: Int) = from + ((x / w).coerceIn(0f, 1f) * (to - from)).toLong()
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(Unit) { detectTapGestures { seek(at(it.x, size.width)) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragged = at(it.x, size.width) },
                        onDragEnd = { dragged?.let { seek(it) }; dragged = null },
                        onDragCancel = { dragged = null },
                    ) { change, _ -> dragged = at(change.position.x, size.width) }
                },
        ) {
            draw()
            val shown = dragged ?: positionMs
            if (shown in fromMs..toMs) {
                val x = size.width * (shown - fromMs) / (toMs - fromMs).coerceAtLeast(1)
                drawRect(cursor, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, hint: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
        colors = CardDefaults.cardColors(containerColor = Soft),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                Text(hint, style = MaterialTheme.typography.labelSmall, color = Quiet)
            }
            content()
        }
    }
}

/** Someone who talks: their name, how it's known, and for how long. */
@Composable
private fun PersonRow(named: NamedVoices, voice: Int, ms: Long, onClick: () -> Unit) {
    val name = named.names[voice]
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        PersonBadge(named.label(voice), voice, 30.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(named.label(voice), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                if (name?.likely == true) Text("  likely", style = MaterialTheme.typography.labelSmall, color = AdAmber)
            }
            Text(
                listOfNotNull(
                    if (name?.host == true) "Host" else null,
                    when (name?.source) {
                        null -> "Click to say who this is"
                        NameSource.LISTENER -> "named by you"
                        NameSource.SHOW -> if (name.episodes > 1) "voice known from ${name.episodes} episodes" else "voice known from this podcast"
                        NameSource.TRANSCRIPT -> "from what's said"
                        NameSource.INTRODUCED -> "says their name"
                        NameSource.LEFT_OVER -> "the only name left for this voice"
                    },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = Quiet,
            )
        }
        Text("${(ms / 60_000).coerceAtLeast(1)} min", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ShareRow(color: Color, label: String, ms: Long, total: Long) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
        Text("  $label", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text("${(ms / 60_000).coerceAtLeast(if (ms > 0) 1 else 0)} min", style = MaterialTheme.typography.bodyMedium)
        Box(
            Modifier.padding(start = 10.dp).width(100.dp).height(6.dp)
                .background(Color(0xFFE6E3F5), RoundedCornerShape(3.dp)),
        ) {
            Box(Modifier.fillMaxWidth(ms.toFloat() / total).height(6.dp).background(color, RoundedCornerShape(3.dp)))
        }
    }
}

private const val LOUD_MIN = -50f
private const val LOUD_MAX = -6f
private const val TONE_MIN = 150f
private const val TONE_MAX = 3500f

private fun DrawScope.xOf(ms: Long, from: Long, to: Long) = size.width * ((ms - from).toFloat() / (to - from).coerceAtLeast(1)).coerceIn(0f, 1f)

private fun DrawScope.shadeAds(ads: List<AdSegment>, dur: Long, color: Color, from: Long = 0, to: Long = dur) {
    ads.forEach { a ->
        if (a.endMs < from || a.startMs > to) return@forEach
        val x0 = xOf(a.startMs, from, to)
        val x1 = xOf(a.endMs, from, to)
        drawRect(color.copy(alpha = 0.14f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height))
    }
}

/** A filled line of [values] (per second) between [lo] and [hi], one point per ~2 px. */
private fun DrawScope.drawArea(
    profile: SoundProfile,
    values: FloatArray,
    lo: Float,
    hi: Float,
    dur: Long,
    from: Long,
    to: Long,
    color: Color,
    height: Float,
    fillAlpha: Float = 0.13f,
    strokeAlpha: Float = 1f,
) {
    val n = (size.width / 2).toInt().coerceIn(2, 600)
    val fromSec = (from / 1000).toInt()
    val toSec = ((to + 999) / 1000).toInt().coerceAtMost(profile.seconds)
    if (toSec <= fromSec) return
    val bins = profile.bins(values, n, fromSec, toSec)
    val xs = (0 until n).map { i -> xOf(from + ((to - from) * (i + 0.5) / n).toLong(), from, to) }
    fun y(v: Float) = height - height * ((v - lo) / (hi - lo)).coerceIn(0.02f, 1f)
    val line = Path()
    val fill = Path().apply { moveTo(xs.first(), height) }
    var started = false
    bins.forEachIndexed { i, v ->
        val yy = if (v.isNaN()) height else y(v)
        if (!started) { line.moveTo(xs[i], yy); started = true } else line.lineTo(xs[i], yy)
        fill.lineTo(xs[i], yy)
    }
    fill.lineTo(xs.last(), height)
    fill.close()
    drawPath(fill, color.copy(alpha = fillAlpha))
    drawPath(line, color.copy(alpha = strokeAlpha), style = Stroke(width = 1.2.dp.toPx()))
}

private fun DrawScope.drawVoices(v: VoiceSummary, dur: Long, from: Long, to: Long, top: Float, h: Float, ad: Color) {
    val gap = 0.6.dp.toPx()
    v.turns.forEach { t ->
        if (t.endMs < from || t.startMs > to) return@forEach
        val x0 = xOf(t.startMs, from, to)
        val x1 = xOf(t.endMs, from, to)
        drawRoundRect(
            voiceColor(t.voice, ad),
            Offset(x0, top),
            Size((x1 - x0 - gap).coerceAtLeast(1f), h),
            cornerRadius = CornerRadius(1.5.dp.toPx()),
        )
    }
}

/** An episode's measured sound, its ads, and the voices and ad reasons worked out from them. */
class EpisodeSoundState(val profile: SoundProfile?, val named: NamedVoices?, val voices: VoiceSummary?, val ads: List<AdSegment>, val reasons: List<AdReason>, val voicesSorted: Boolean)

@Composable
fun rememberSound(e: SyncEpisode, result: app.podcastplayer.core.pc.PcResult?): EpisodeSoundState = androidx.compose.runtime.key(e.key) {
    val key = e.key
    val profiles by Sound.profiles.collectAsState()
    androidx.compose.runtime.LaunchedEffect(key) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Sound.load(key); Sound.loadPrints(key) } }
    val profile = profiles[key]
    val allPrints by Sound.prints.collectAsState()
    val prints = allPrints[key]
    val ads = remember(result) { app.podcastplayer.core.pc.LlmPass.toAdSegments(result?.ads.orEmpty()) }
    val grouped by androidx.compose.runtime.produceState<VoiceSummary?>(null, profile, prints, ads, result) {
        val p = profile
        value = if (p == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            app.podcastplayer.core.audio.Voices.summarise(p, ads, result?.segments.orEmpty().map { it.startMs to it.endMs }, prints)
        }
    }
    val version by VoiceNames.version.collectAsState()
    val named by androidx.compose.runtime.produceState<NamedVoices?>(null, grouped, result, version) {
        value = grouped?.let { g -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { VoiceNames.name(e, g, result) } }
    }
    val voices = named?.summary
    val reasons = remember(profile, ads, voices) { app.podcastplayer.core.audio.Voices.adReasons(profile, ads, voices) }
    EpisodeSoundState(profile, named, voices, ads, reasons, voicesSorted = prints != null)
}

/** The episode panel's Sound tab. */
@Composable
fun EpisodeSound(e: SyncEpisode, s: EpisodeSoundState, positionMs: Long, durationMs: Long, onJump: (Long) -> Unit, onNameVoice: (Int) -> Unit) {
    val key = e.key
    val measuring by Sound.measuring.collectAsState()
    val have by Offline.have.collectAsState()
    val downloading by Offline.downloading.collectAsState()
    val getting by Offline.asked.collectAsState()
    val noDownload by Offline.failed.collectAsState()
    val asked by Sound.asked.collectAsState()
    val failed by Sound.failed.collectAsState()
    // Measured by itself once the offline copy is there (it may arrive after the episode started).
    val offline = key in have
    androidx.compose.runtime.LaunchedEffect(key, offline, s.profile == null) {
        if (offline) Sound.ask(key)
    }
    SoundPane(
        profile = s.profile,
        named = s.named,
        onNameVoice = onNameVoice,
        reasons = s.reasons,
        ads = s.ads,
        positionMs = positionMs,
        durationMs = durationMs.takeIf { it > 0 } ?: ((s.profile?.seconds ?: 0) * 1000L),
        downloaded = offline,
        measuring = measuring?.takeIf { it.first == key }?.second,
        waiting = when {
            downloading == key -> "Downloading the episode to this PC…" to null
            !offline && key in getting && key !in noDownload -> "Waiting for another download to finish…" to null
            offline && asked == key && key !in failed -> "Up next to be measured. Finishing another episode first…" to measuring?.second
            else -> null
        },
        problem = if (offline) failed[key] else noDownload[key],
        onSeek = onJump,
        onMeasure = { Sound.ask(key, again = true); if (!offline) Offline.ask(e) },
        voicesSorted = s.voicesSorted,
    )
}
