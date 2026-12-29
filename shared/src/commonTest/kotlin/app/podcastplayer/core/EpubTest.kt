package app.podcastplayer.core

import app.podcastplayer.core.reader.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EpubTest {
    private fun book(vararg pages: String, css: String = "", nav: String? = null, ncx: String? = null) = Epub(object : Packed {
        val files = buildMap {
            put("META-INF/container.xml", """<container><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""")
            put("OEBPS/book.opf", """<?xml version="1.0"?><package xmlns:dc="x"><metadata><dc:title>Salt &amp; Sea</dc:title><dc:creator>Mara Ellison</dc:creator><meta name="a" content="b"/></metadata><manifest>
                <item id="css" href="s.css" media-type="text/css"/>${pages.indices.joinToString("") { """<item id="p$it" href="text/page%20$it.xhtml" media-type="application/xhtml+xml"/>""" }}
                ${if (nav != null) """<item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>""" else ""}<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/></manifest>
                <spine toc="ncx">${pages.indices.joinToString("") { """<itemref idref="p$it"/>""" }}</spine></package>""")
            pages.forEachIndexed { i, p -> put("OEBPS/text/page $i.xhtml", """<?xml version="1.0"?><!DOCTYPE html [<!ENTITY x "y">]><html><head><title>no</title><link rel="stylesheet" href="../s.css"/></head><body>$p</body></html>""") }
            put("OEBPS/s.css", css)
            nav?.let { put("OEBPS/nav.xhtml", it) }
            ncx?.let { put("OEBPS/toc.ncx", it) }
        }
        override val names = files.keys
        override fun size(name: String) = files[name]?.length?.toLong() ?: 0
        override fun bytes(name: String) = files[name]?.encodeToByteArray()
    })

    private fun lines(p: Part) = p.blocks.map { it.text }

    @Test fun paragraphsAndWhatTheyLookLike() {
        val p = book(
            """<h1 id="top">One</h1>
               <p class="first">It was <i>late</i>,&nbsp;and   the
               <b><i>sea</i></b> rose.<br/>Twice.</p><p>Then<span class="gone">hidden</span> <span class="em">not</span>.</p><hr/>
               <blockquote><p>Said so.</p></blockquote><ol start="3"><li>Three</li><li><p>Four</p></li></ol><p><img src="../img/a.png" alt="A map"/></p><p/><div></div><p>x &lt; y &mdash; <a id="here"></a>end</p>""",
            css = "/* p{} */ p { text-indent: 1.5em; margin: 0 } p.first { text-indent: 0; text-align: center } h1 + p { margin-top: 2em } .gone { display: none } span.em { font-style: italic } @media print { p { display: none } } p:first-child { font-weight: bold }",
        ).part(0)
        assertEquals(listOf("One", "It was late,\u00A0and the sea rose.\nTwice.", "Then not.", "", "Said so.", "Three", "Four", "\uFFFC", "x < y — end"), lines(p))
        val (h, first, then) = p.blocks
        assertEquals(1, h.level)
        assertEquals(Align.CENTER, first.align); assertEquals(0f, first.indent); assertEquals(2f, first.before)
        assertEquals(1.5f, then.indent); assertEquals(null, then.align); assertEquals(0f, then.before)
        assertEquals(listOf(Span(7, 11, Span.ITALIC), Span(21, 24, Span.ITALIC or Span.BOLD)), first.spans)
        assertEquals("not", then.spans.single().let { then.text.substring(it.from, it.to) })
        assertEquals(listOf("3.", "4."), p.blocks.filter { it.marker?.endsWith(".") == true }.map { it.marker })
        assertEquals("OEBPS/img/a.png", p.blocks.first { it.kind == Block.Kind.IMAGE }.image)
        assertTrue(p.blocks[4].left > 0)
        // A letter's number is the same in the text, the blocks and the links.
        p.blocks.forEach { assertTrue(p.text.startsWith(it.text, it.at)) }
        assertEquals("end", p.text.substring(p.ids.getValue("here")))
        assertEquals(0, p.ids["top"])
        assertEquals(p.length, p.text.length)
        assertEquals(1, p.block(first.at + 3)); assertEquals(1, p.block(first.end)); assertEquals(0, p.block(0))
    }

    @Test fun footnotesAndLinks() {
        val b = book("""<p>So it is.<a href="page%201.xhtml#n1"><sup>1</sup></a> See <a href="https://a.example/x">this</a>, <a href="#p2">below</a><a epub:type="noteref" href="#f">note</a>.</p><p id="p2">Two</p><aside epub:type="footnote" id="f"><p>Kept apart.</p></aside>""", """<p id="n1">1. A note.</p>""")
        val p = b.part(0)
        assertEquals(listOf("So it is.1 See this, belownote.", "Two"), lines(p))
        val links = p.blocks[0].spans.filter { it.link != null }
        assertEquals(listOf("OEBPS/text/page 1.xhtml#n1", "https://a.example/x", "OEBPS/text/page 0.xhtml#p2", "OEBPS/text/page 0.xhtml#f"), links.map { it.link })
        assertEquals(listOf(true, false, false, true), links.map { it.style and Span.NOTE != 0 })
        assertEquals(mapOf("f" to "Kept apart."), p.notes)
        assertEquals("OEBPS/text/page 1.xhtml", b.spine[1])
    }

    @Test fun contents() {
        val nav = """<nav epub:type="landmarks"><ol><li><a href="x">no</a></li></ol></nav><nav epub:type="toc"><h2>Contents</h2><ol><li><span>Part one</span><ol><li><a href="text/page%200.xhtml">A <i>start</i></a></li></ol></li><li><a href="text/page%201.xhtml#x">B</a></li><li><a href="gone.xhtml">C</a></li></ol></nav>"""
        val ncx = """<ncx><navMap><navPoint><navLabel><text>A start</text></navLabel><content src="text/page%200.xhtml"/><navPoint><navLabel><text>Deeper</text></navLabel><content src="text/page%201.xhtml"/></navPoint></navPoint></navMap></ncx>"""
        assertEquals(listOf("Part one 0 0", "A start 1 0", "B 0 1"), book("<p>a</p>", "<p>b</p>", nav = nav, ncx = ncx).toc.map { "${it.title} ${it.depth} ${it.part}" })
        book("<p>a</p>", "<p>b</p>", ncx = ncx).let { assertEquals(listOf("A start 0 0", "Deeper 1 1"), it.toc.map { t -> "${t.title} ${t.depth} ${t.part}" }); assertEquals("Salt & Sea", it.title) }
    }

    @Test fun howFar() {
        val b = book("<p>${"a".repeat(1000)}</p>", "<p>${"b".repeat(3000)}</p>")
        assertEquals(0.0, b.progress(Place(0, 0), 1000))
        val half = b.at(b.progress(Place(1, 1500), 3000))
        assertEquals(1, half.first); assertEquals(.5, half.second, .001)
        assertEquals(1.0, b.progress(Place(1, 3000), 3000))
        assertTrue(Place(1, 0) > Place(0, 99))
    }

    @Test fun searching() {
        val p = book("<p>The café by the sea’s edge.</p><p>A CAFE again.</p>").part(0)
        assertEquals(listOf(4, p.text.indexOf("CAFE")), Epub.search(p, "cafe").map { it.place.at })
        assertEquals("sea’s", Epub.search(p, "sea's").single().let { p.text.substring(it.place.at, it.place.at + it.length) })
        assertEquals("CAFE", Epub.search(p, "cafe")[1].let { it.around.substring(it.from, it.from + it.length) })
        assertEquals(emptyList(), Epub.search(p, "x"))
    }

    @Test fun carelessPages() {
        // Tags that aren't closed, stray signs, and a page in one table.
        assertEquals(listOf("One", "Two & three < four", "a  |  b", "c  |  d"), lines(book("<p>One<p>Two & three < four<table><tr><td>a</td><td>b</td></tr><tr><td>c<td>d</tr></table></i>").part(0)))
        assertEquals(0, book("").part(0).length)
    }
}
