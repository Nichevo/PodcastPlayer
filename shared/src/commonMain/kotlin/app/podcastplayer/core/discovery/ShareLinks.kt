package app.podcastplayer.core.discovery

/** What a pasted link or text turns out to be. */
sealed interface AddInput {
    data class FeedUrl(val url: String) : AddInput
    data class ApplePodcastsId(val id: Long) : AddInput
    data class SearchTerm(val term: String) : AddInput
}

object ShareLinks {
    private val appleId = Regex("""podcasts\.apple\.com/.*?/id(\d+)""")
    private val itunesId = Regex("""itunes\.apple\.com/.*?/id(\d+)""")
    private val urlInText = Regex("""https?://\S+""")

    /**
     * Classifies what the user typed or shared: an Apple Podcasts link (resolved to RSS
     * through the iTunes lookup API), a direct feed URL, or a search term.
     */
    fun classify(input: String): AddInput {
        val text = input.trim()
        appleId.find(text)?.let { return AddInput.ApplePodcastsId(it.groupValues[1].toLong()) }
        itunesId.find(text)?.let { return AddInput.ApplePodcastsId(it.groupValues[1].toLong()) }
        if (text.startsWith("feed://")) return AddInput.FeedUrl("https://" + text.removePrefix("feed://"))
        if (text.startsWith("pcast://")) return AddInput.FeedUrl("https://" + text.removePrefix("pcast://"))
        if (text.startsWith("podcast://")) return AddInput.FeedUrl("https://" + text.removePrefix("podcast://"))
        val url = urlInText.find(text)?.value?.trimEnd('.', ',', ')')
        if (url != null) return AddInput.FeedUrl(url)
        if (!text.contains(' ') && text.contains('.') && text.contains('/')) return AddInput.FeedUrl("https://$text")
        return AddInput.SearchTerm(text)
    }
}
