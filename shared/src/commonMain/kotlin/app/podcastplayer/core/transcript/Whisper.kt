package app.podcastplayer.core.transcript

/** A Whisper model the app can download for free, on-device transcription. */
data class WhisperModel(
    val id: String,
    val label: String,
    val fileName: String,
    val approxBytes: Long,
    /** English-only models are faster and more accurate for English. */
    val englishOnly: Boolean,
    val note: String,
) {
    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"
}

object WhisperModels {
    private const val MB = 1024L * 1024

    val all = listOf(
        WhisperModel("tiny.en", "Tiny (English)", "ggml-tiny.en.bin", 75 * MB, true, "Fastest, roughest"),
        WhisperModel("base.en", "Base (English)", "ggml-base.en.bin", 142 * MB, true, "Good balance (recommended)"),
        WhisperModel("small.en", "Small (English)", "ggml-small.en.bin", 466 * MB, true, "Most accurate, about 3x slower than Base"),
        WhisperModel("base", "Base (any language)", "ggml-base.bin", 142 * MB, false, "For podcasts not in English"),
    )

    val default = all[1]

    fun byId(id: String?): WhisperModel = all.firstOrNull { it.id == id } ?: default

    /**
     * The native bridge returns one line per segment: "startMs<TAB>endMs<TAB>text".
     * [offsetMs] shifts the times of a chunk back to the episode's timeline.
     */
    fun parseOutput(raw: String, offsetMs: Long = 0): List<TranscriptSegment> =
        raw.lineSequence().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val start = parts[0].toLongOrNull() ?: return@mapNotNull null
            val end = parts[1].toLongOrNull() ?: start
            val text = cleanText(parts[2])
            if (text.isEmpty()) null else TranscriptSegment(start + offsetMs, end + offsetMs, text)
        }.toList()

    /** Whisper marks non-speech as [MUSIC], (laughs), ♪ and so on; those are not words. */
    private val nonSpeech = Regex("""^\s*(\[[^\]]*]|\([^)]*\)|♪+|\*[^*]*\*)\s*$""")

    fun cleanText(s: String): String {
        val t = s.trim()
        if (t.isEmpty() || nonSpeech.matches(t)) return ""
        if (t == "[BLANK_AUDIO]") return ""
        return t
    }

    /** Chunk boundaries for long episodes: transcribe in slices so memory stays small and work can resume. */
    fun chunks(durationMs: Long, chunkMs: Long = 10 * 60_000L): List<LongRange> {
        if (durationMs <= 0) return emptyList()
        val out = ArrayList<LongRange>()
        var s = 0L
        while (s < durationMs) {
            val e = minOf(durationMs, s + chunkMs)
            out += s until e
            s = e
        }
        return out
    }
}
