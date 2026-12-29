package app.podcastplayer.core

import app.podcastplayer.core.reader.Epub
import app.podcastplayer.core.reader.Packed
import app.podcastplayer.core.reader.Spoken
import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenTest {
    private fun said(text: String, want: String) = assertEquals(want, Spoken.say(text))

    @Test fun numbers() {
        assertEquals(listOf("zero", "twenty-one", "one hundred and five", "one thousand and one", "two million three hundred thousand and seven"), listOf(0L, 21L, 105L, 1001L, 2_300_007L).map(Spoken::number))
        assertEquals(listOf("first", "twelfth", "twentieth", "twenty-third", "one hundredth"), listOf(1L, 12L, 20L, 23L, 100L).map(Spoken::nth))
        assertEquals(listOf("eighteen fifty-one", "nineteen oh five", "nineteen hundred", "two thousand", "two thousand and one", "twenty twenty-six"), listOf(1851, 1905, 1900, 2000, 2001, 2026).map(Spoken::year))
    }

    @Test fun datesMoneyAndTimes() {
        said("He paid $5.50 in 1851, on the 3rd of March.", "He paid five dollars and fifty cents in eighteen fifty-one, on the third of March.")
        said("£1.2 million, €1 and $0.05", "one point two million pounds, one euro and five cents")
        said("At 10:30 a.m. with 1,200 men.", "At ten thirty AM with one thousand two hundred men.")
        said("We left at 9:05 p.m. She stayed.", "We left at nine oh five PM. She stayed.")
        said("In the 1840s, the 1900s and the '60s", "In the eighteen forties, the nineteen hundreds and the sixties")
        said("The war of 1914–18", "The war of nineteen fourteen to eighteen")
        said("25% more, or 3.75 miles, at 20°C", "twenty-five percent more, or three point seven five miles, at twenty degrees Celsius")
        said("It was over. 12 men left, see 2.1.4 and/or 3", "It was over. Twelve men left, see two point one point four and or three")
        said("Agent 007 took 1½ of them", "Agent zero zero seven took one and a half of them")
    }

    @Test fun namesAndNumerals() {
        said("Dr. Smith and Mrs. Hale met Mr. Coffin at St. Paul's.", "Doctor Smith and Missus Hale met Mister Coffin at Saint Paul's.")
        said("Louis XIV, Henry V and World War II", "Louis the fourteenth, Henry the fifth and World War two")
        said("CHAPTER IV. THE COUNTERPANE.", "Chapter four. The Counterpane.")
        said("XII", "Twelve.")
        said("I saw him, etc. Then i.e. nothing, e.g. this", "I saw him, et cetera. Then that is, nothing, for example, this")
        said("The U.S. Navy took George F. Hale and J.R.R. Lee.", "The US Navy took George F Hale and JRR Lee.")
        said("I read it. Did I?", "I read it. Did I?")
    }

    @Test fun signs() {
        said("“Whenever,” he said—an old man—“I go.”", "“Whenever,” he said — an old man — “I go.”")
        said("“But I—”", "“But I—”")
        said("Salt & pep\u00ADper * here", "Salt and pepper here")
        said("a well-known man-of-war", "a well-known man-of-war")
    }

    @Test fun sentences() {
        assertEquals(listOf("No. What? Never in all my life.", "“It's J. R. Hale,” she said.", "Then she left the room again."), Spoken.sentences("No. What? Never in all my life. “It's J. R. Hale,” she said. Then she left the room again."))
        val long = "the ship went on over the water, ".repeat(30).trim()
        val cut = Spoken.sentences(long)
        assertEquals(long, cut.joinToString(" "))
        assertEquals(true, cut.all { it.length <= 320 })
    }

    @Test fun chapters() {
        val long = "<p>It was a long day at sea, and nobody said a word.</p>".repeat(80)
        val files = mapOf(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="b.opf"/></rootfiles></container>""",
            "b.opf" to """<package><metadata><title>T</title></metadata><manifest><item id="n" href="nav.html" properties="nav" media-type="application/xhtml+xml"/>${(0..4).joinToString("") { """<item id="p$it" href="p$it.html" media-type="application/xhtml+xml"/>""" }}</manifest><spine>${(0..4).joinToString("") { """<itemref idref="p$it"/>""" }}</spine></package>""",
            "nav.html" to """<nav epub:type="toc"><ol><li><a href="p1.html">Part One</a><ol><li><a href="p1.html#a">Chapter 1</a></li><li><a href="p2.html">2. The Boat</a></li></ol></li><li><a href="p3.html">Notes</a></li><li><a href="p4.html">Epilogue</a></li></ol></nav>""",
            "p0.html" to "<body><p>The Title</p></body>",
            "p1.html" to """<body><h1 id="a">Chapter 1</h1><p>He sat<sup><a href="p3.html#n1">12</a></sup> down.</p>$long</body>""",
            "p2.html" to """<body><img src="two.png"/>$long</body>""",
            "p3.html" to """<body><p id="n1">12. A note.</p></body>""",
            "p4.html" to "<body><h2>Epilogue</h2><hr/><p>* * *</p>$long</body>",
        )
        val book = Epub(object : Packed { override val names = files.keys; override fun size(name: String) = files[name]?.length?.toLong() ?: 0; override fun bytes(name: String) = files[name]?.encodeToByteArray() })
        val c = Spoken.chapters(book)
        assertEquals(listOf(Spoken.START, "Part One: Chapter 1", "2. The Boat", "Notes", "Epilogue"), c.map { it.title })
        assertEquals(listOf(false, true, true, false, true), c.map { it.read })
        assertEquals(listOf("Chapter 1.", "He sat down."), c[1].text.take(2))
        assertEquals("2. The Boat", c[2].text.first())
        assertEquals("Epilogue.", c[4].text.first())
        assertEquals(81, c[4].text.size)
    }
}
