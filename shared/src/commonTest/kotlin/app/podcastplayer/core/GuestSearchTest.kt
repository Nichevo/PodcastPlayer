package app.podcastplayer.core

import app.podcastplayer.core.discovery.GuestEpisode
import app.podcastplayer.core.discovery.GuestMatch
import app.podcastplayer.core.discovery.GuestSearch
import app.podcastplayer.core.discovery.GuestSource
import app.podcastplayer.core.feed.Person
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuestSearchTest {
    @Test fun mentionsWholeNameOnly() {
        assertTrue(GuestSearch.mentions("A chat with Ann Lee about soil", "ann lee"))
        assertTrue(GuestSearch.mentions("<p>Guest: <b>José García</b></p>", "Jose Garcia"))
        assertTrue(GuestSearch.mentions("Talking with Sam O'Neil.", "Sam O’Neil"))
        assertFalse(GuestSearch.mentions("Joanne Leeds on gardens", "Ann Lee"))
        assertFalse(GuestSearch.mentions("Ann and Bob Lee", "Ann Lee"))
        assertFalse(GuestSearch.mentions(null, "Ann Lee"))
        assertFalse(GuestSearch.mentions("anything", "  "))
    }

    @Test fun matchPrefersTagsThenTitleThenNotes() {
        val tagged = listOf(Person("Ann Lee", role = "guest"))
        assertEquals(GuestMatch.TAGGED, GuestSearch.match("ann lee", tagged, "Soil", null))
        assertEquals(GuestMatch.TITLE, GuestSearch.match("Ann Lee", emptyList(), "Soil with Ann Lee", "Ann Lee"))
        assertEquals(GuestMatch.DESCRIPTION, GuestSearch.match("Ann Lee", emptyList(), "Soil", "Our guest is Ann Lee."))
        assertNull(GuestSearch.match("Ann Lee", listOf(Person("Bob Ray")), "Soil", "Nothing"))
    }

    @Test fun decodesPodcastIndexByPerson() {
        val body = """
            {"status":"true","items":[
              {"id":1,"title":"Soil and patience","description":"We talk dirt.","guid":"g1","datePublished":1700000000,
               "enclosureUrl":"https://cdn.example.com/a.mp3","duration":3600,"image":"","feedImage":"https://img.example.com/f.jpg",
               "feedUrl":"https://feeds.example.com/garden","feedTitle":"Garden Hour",
               "persons":[{"name":"Ann Lee","role":"guest"}]},
              {"id":2,"title":"Ann Lee returns","enclosureUrl":"https://cdn.example.com/b.mp3","feedUrl":"https://feeds.example.com/x","feedTitle":"X"},
              {"id":3,"title":"No audio","feedUrl":"https://feeds.example.com/y"}
            ],"count":3}
        """.trimIndent()
        val r = GuestSearch.podcastIndexPerson(body, "Ann Lee")
        assertEquals(2, r.size)
        assertEquals(GuestMatch.TAGGED, r[0].match)
        assertEquals("guest", r[0].role)
        assertEquals(1_700_000_000_000L, r[0].publishedAtMillis)
        assertEquals("https://img.example.com/f.jpg", r[0].imageUrl)
        assertEquals(GuestSource.PODCAST_INDEX, r[0].source)
        assertEquals(GuestMatch.TITLE, r[1].match)
    }

    @Test fun appleKeepsOnlyRealMentions() {
        val body = """
            {"resultCount":3,"results":[
              {"wrapperType":"podcastEpisode","trackName":"Ann Lee on compost","collectionName":"Garden Hour",
               "feedUrl":"https://feeds.example.com/garden","episodeUrl":"https://cdn.example.com/c.mp3",
               "episodeGuid":"g3","releaseDate":"2025-06-10T04:00:00Z","trackTimeMillis":1800000,
               "description":"Compost tips.","artworkUrl600":"https://img.example.com/600.jpg"},
              {"trackName":"Leeks","collectionName":"Veg","feedUrl":"https://feeds.example.com/veg",
               "episodeUrl":"https://cdn.example.com/d.mp3","description":"Ann talks about Lee's farm."},
              {"trackName":"Weeds","collectionName":"Veg","feedUrl":"https://feeds.example.com/veg",
               "episodeUrl":"https://cdn.example.com/e.mp3","description":"Our guest is ann lee."}
            ]}
        """.trimIndent()
        val r = GuestSearch.appleEpisodes(body, "Ann Lee")
        assertEquals(listOf("Ann Lee on compost", "Weeds"), r.map { it.title })
        assertEquals(GuestMatch.TITLE, r[0].match)
        assertEquals(1749528000000L, r[0].publishedAtMillis)
        assertEquals(1800L, r[0].durationSeconds)
        assertEquals(GuestMatch.DESCRIPTION, r[1].match)
    }

    private fun ep(
        title: String, audio: String, source: GuestSource, match: GuestMatch,
        published: Long = 0, id: Long? = null, podcast: String = "Garden Hour", role: String? = null,
    ) = GuestEpisode(
        title = title, podcastTitle = podcast, feedUrl = "https://feeds.example.com/$podcast", audioUrl = audio,
        publishedAtMillis = published, source = source, match = match, episodeId = id, role = role,
    )

    @Test fun mergeDedupesAndRanks() {
        val library = listOf(ep("Soil", "https://cdn.example.com/a.mp3", GuestSource.LIBRARY, GuestMatch.DESCRIPTION, 5, id = 7))
        val index = listOf(
            ep("Soil", "https://cdn.example.com/a.mp3?src=pi", GuestSource.PODCAST_INDEX, GuestMatch.TAGGED, 5, role = "guest"),
            ep("Old talk", "https://cdn.example.com/old.mp3", GuestSource.PODCAST_INDEX, GuestMatch.TITLE, 1),
        )
        val apple = listOf(
            ep("Old talk", "https://other-cdn.example.com/old.mp3", GuestSource.APPLE, GuestMatch.TITLE, 1),
            ep("New talk", "https://cdn.example.com/new.mp3", GuestSource.APPLE, GuestMatch.TITLE, 9, podcast = "Other"),
        )
        val r = GuestSearch.merge(apple, index, library)
        assertEquals(listOf("Soil", "New talk", "Old talk"), r.map { it.title })
        // The library copy wins, upgraded to the tag's stronger match and role.
        assertEquals(7L, r[0].episodeId)
        assertEquals(GuestMatch.TAGGED, r[0].match)
        assertEquals("guest", r[0].role)
        // Same podcast and title from two directories is one row; Podcast Index is preferred.
        assertEquals(GuestSource.PODCAST_INDEX, r[2].source)
    }

    @Test fun guessesNamesFromTitles() {
        assertEquals(listOf("Jane Doe"), GuestSearch.guessNames("Sleep better with Jane Doe"))
        assertEquals(listOf("Jane Doe"), GuestSearch.guessNames("#212: Jane Doe — Why we sleep"))
        assertEquals(listOf("Ludwig van Beethoven"), GuestSearch.guessNames("Music (feat. Ludwig van Beethoven)"))
        assertEquals(listOf("Jane Doe"), GuestSearch.guessNames("A Conversation With Jane Doe About Sleep"))
        assertEquals(listOf("Mary Smith"), GuestSearch.guessNames("Episode 4 - Mary Smith"))
        assertEquals(emptyList(), GuestSearch.guessNames("Why We Sleep: Part Two"))
        assertEquals(emptyList(), GuestSearch.guessNames("Episode 12 | The Big Show"))
        assertEquals(emptyList(), GuestSearch.guessNames("Q&A with listeners"))
        assertEquals(emptyList(), GuestSearch.guessNames("Live With NASA Engineers"))
    }
}
