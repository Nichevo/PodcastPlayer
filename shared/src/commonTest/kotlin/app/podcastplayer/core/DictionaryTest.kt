package app.podcastplayer.core

import app.podcastplayer.core.reader.Dictionary
import app.podcastplayer.core.reader.Meaning
import kotlin.test.Test
import kotlin.test.assertEquals

class DictionaryTest {
    private fun page(kind: String, vararg t: String) = """{"en":[{"partOfSpeech":"$kind","language":"English","definitions":[${t.joinToString(",") { """{"definition":"$it"}""" }}]}],"fr":[{"partOfSpeech":"Nom","definitions":[{"definition":"non"}]}]}"""
    private val pages = mapOf(
        "whales" to page("Noun", "<span class=\\\"form-of\\\"><a href=\\\"/wiki/x\\\">plural</a> of <i lang=\\\"en\\\"><a href=\\\"/wiki/whale\\\">whale</a></i></span>"),
        "whale" to page("Noun", "A large <a href=\\\"/wiki/sea\\\">sea</a> mammal.", "", "Something big &amp; heavy."),
        "in_spite_of" to page("Preposition", "Despite."),
    )
    private val asked = ArrayList<String>()
    private fun look(w: String) = Dictionary.look(w) { u -> u.substringAfterLast('/').let { asked += it; pages[it] } }

    @Test fun words() {
        assertEquals(listOf(Meaning("Noun", listOf("A large sea mammal.", "Something big & heavy."))), look("“Whale,”"))
        // The plural says of what, and then what that is.
        assertEquals(listOf(listOf("plural of whale"), listOf("A large sea mammal.", "Something big & heavy.")), look("whales").map { it.meanings })
        assertEquals("Despite.", look("In spite of").single().meanings.single())
        assertEquals(emptyList(), look("…")); assertEquals(emptyList(), look("Queequeg"))
        assertEquals("Fr%C3%BCh%2Fx", Dictionary.url("Früh/x").substringAfterLast('/'))
    }
}
