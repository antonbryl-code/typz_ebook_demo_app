package com.example.typzyreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentHtmlTest {
    private fun page(widthPt: Float, heightPt: Float, id: String) =
        TypstPage("<svg id=\"$id\" width=\"${widthPt}pt\"></svg>", "<div class=\"l\">$id</div>", widthPt, heightPt)

    @Test
    fun stacksPagesInOrder() {
        val html = DocumentHtml.build(TypstDocument(listOf(page(300f, 40f, "a"), page(300f, 60f, "b")), ""), mode = PageMode.SCROLLED)
        assertEquals(2, Regex("<div class=\"page\"").findAll(html).count())
        assertTrue(html.indexOf("page/0.svg") < html.indexOf("page/1.svg"))
    }

    @Test
    fun sizesPagesInCssPixels() {
        // 300pt = 400 CSS px, the view's width, which every page has.
        val html = DocumentHtml.build(TypstDocument(listOf(page(300f, 41.5f, "a")), ""), mode = PageMode.SCROLLED)
        assertTrue(html, html.contains("width: 400.000px; aspect-ratio: 300.000 / 41.500"))
    }

    @Test
    fun sizesPagesForTheScreen() {
        // At 0.5pt per CSS px, a 200pt page is 400 CSS px wide.
        val html = DocumentHtml.build(TypstDocument(listOf(page(200f, 40f, "a")), ""), mode = PageMode.SCROLLED, ptPerCssPx = 0.5f)
        assertTrue(html, html.contains("width: 400.000px; aspect-ratio: 200.000 / 40.000"))
    }

    @Test
    fun findsSectionsBelowThePagesAboveThem() {
        val document = TypstDocument(listOf(page(300f, 40f, "a"), page(300f, 60f, "b")), "")
        // At 0.75pt per CSS px: 40pt and 30pt make 70pt, or 93.33 CSS px, plus the gaps above the
        // first page and between the pages.
        val top = DocumentHtml.sectionTopPx(document, TypstSection("S", 1, 30f), 0.75f)
        assertEquals(117.33f, top, 0.01f)
    }

    // Sections starting 100, 600 and 1100 CSS px down, in an 800 px view with a 64 px toolbar.
    private val tops = listOf(100f, 600f, 1100f)
    private fun current(scrollTop: Float, atEnd: Boolean = false) =
        DocumentHtml.currentSection(tops, scrollTop, 800f, 64f, atEnd)

    @Test
    fun takesTheLastSectionThatReachedTheToolbar() {
        assertEquals(0, current(100f))
        assertEquals(0, current(400f))
        assertEquals(1, current(592f)) // where jumping to it puts it: 8 px below the toolbar
        assertEquals(1, current(1000f))
        assertEquals(2, current(1100f))
    }

    @Test
    fun takesTheFirstSectionWhileItIsStillBelow() {
        // At the start, with a title above the first section.
        assertEquals(0, current(0f))
        assertEquals(null, DocumentHtml.currentSection(listOf(2000f), 0f, 800f, 64f, atEnd = false))
        assertEquals(null, DocumentHtml.currentSection(emptyList(), 0f, 800f, 64f, atEnd = false))
    }

    @Test
    fun takesTheLastVisibleSectionAtTheEnd() {
        // A short last section that can't scroll up to the toolbar.
        assertEquals(2, current(700f, atEnd = true))
        // At the end, but the last section starts below the screen: the usual rule.
        assertEquals(1, DocumentHtml.currentSection(listOf(100f, 600f, 5000f), 700f, 800f, 64f, atEnd = true))
    }

    @Test
    fun mirrorsSpreadsOfBooksBoundOnTheRight() {
        // The first page alone on the left, then pairs with the odd pages on the left.
        val right = Binding.RIGHT
        assertEquals(listOf(listOf(0, null), listOf(2, 1), listOf(null, 3)), DocumentHtml.screens(4, PageMode.SPREAD, right))
        assertEquals(listOf(listOf(0), listOf(1)), DocumentHtml.screens(2, PageMode.SINGLE, right))
        // Which pages are on which screen doesn't change.
        assertEquals(
            DocumentHtml.screens(5, PageMode.SPREAD).map { it.filterNotNull().toSet() },
            DocumentHtml.screens(5, PageMode.SPREAD, right).map { it.filterNotNull().toSet() },
        )
    }

    @Test
    fun runsTheScreensOfBooksBoundOnTheRightFromRightToLeft() {
        val document = TypstDocument(listOf(page(300f, 600f, "a"), page(300f, 600f, "b"), page(300f, 600f, "c")), "")
        val html = DocumentHtml.build(document, mode = PageMode.SPREAD, binding = Binding.RIGHT)
        // The last screen (b, c) comes first on the page, mirrored: c on the left of b. Page a,
        // alone on the first screen, is rightmost, on the left of a blank slot.
        assertTrue(html.indexOf("page/2.svg") < html.indexOf("page/1.svg") && html.indexOf("page/1.svg") < html.indexOf("page/0.svg"))
        // Page a ends the last spread on the page, with the blank slot after it, on the right.
        assertTrue(html, html.endsWith("</div></div></div><div class=\"slot\"></div></div>\n</body></html>"))
        val single = DocumentHtml.build(document, mode = PageMode.SINGLE, binding = Binding.RIGHT)
        assertTrue(single.indexOf("page/2.svg") < single.indexOf("page/1.svg") && single.indexOf("page/1.svg") < single.indexOf("page/0.svg"))
        // Scrolled pages read top to bottom either way.
        val scrolled = DocumentHtml.build(document, mode = PageMode.SCROLLED, binding = Binding.RIGHT)
        assertTrue(scrolled.indexOf("page/0.svg") < scrolled.indexOf("page/1.svg"))
    }

    @Test
    fun startsSpreadsWithTheFirstPageAloneOnTheRight() {
        assertEquals(listOf(listOf(null, 0), listOf(1, 2), listOf(3, null)), DocumentHtml.screens(4, PageMode.SPREAD))
        assertEquals(listOf(listOf(null, 0), listOf(1, 2)), DocumentHtml.screens(3, PageMode.SPREAD))
        assertEquals(listOf(listOf(null, 0)), DocumentHtml.screens(1, PageMode.SPREAD))
        assertEquals(emptyList<List<Int?>>(), DocumentHtml.screens(0, PageMode.SPREAD))
        assertEquals(listOf(listOf(0), listOf(1)), DocumentHtml.screens(2, PageMode.SINGLE))
    }

    @Test
    fun findsTheScreenOfEachPage() {
        assertEquals(listOf(0, 1, 1, 2, 2), (0..4).map { DocumentHtml.screenOfPage(it, PageMode.SPREAD) })
        assertEquals(listOf(0, 1, 2), (0..2).map { DocumentHtml.screenOfPage(it, PageMode.SINGLE) })
    }

    @Test
    fun takesTheLastSectionStartedOnOrBeforeTheScreen() {
        val sections = listOf(TypstSection("A", 1, 0f), TypstSection("B", 2, 300f), TypstSection("C", 5, 0f))
        assertEquals(null, DocumentHtml.currentSectionOnScreen(sections, 0, PageMode.SINGLE))
        assertEquals(0, DocumentHtml.currentSectionOnScreen(sections, 1, PageMode.SINGLE))
        assertEquals(1, DocumentHtml.currentSectionOnScreen(sections, 4, PageMode.SINGLE))
        // The second spread shows pages 1 and 2.
        assertEquals(1, DocumentHtml.currentSectionOnScreen(sections, 1, PageMode.SPREAD))
        assertEquals(2, DocumentHtml.currentSectionOnScreen(sections, 3, PageMode.SPREAD))
    }

    @Test
    fun laysSwipedPagesSideBySideAScreenAtATime() {
        val document = TypstDocument(listOf(page(300f, 600f, "a"), page(300f, 600f, "b"), page(300f, 600f, "c")), "")
        val html = DocumentHtml.build(document, mode = PageMode.SPREAD)
        assertTrue(html, html.contains("html { overflow-x: auto; overflow-y: hidden; scroll-snap-type: x mandatory; }"))
        assertTrue(html, html.contains("scroll-snap-align: start; scroll-snap-stop: always;"))
        assertTrue(html, html.contains("minimum-scale=1"))
        assertEquals(2, Regex("<div class=\"spread\">").findAll(html).count())
        // The first spread has a blank slot on the left, then page a.
        assertTrue(html, html.contains("<div class=\"spread\"><div class=\"slot\"></div><div class=\"slot\"><div class=\"page\""))
        assertTrue(html.indexOf("page/0.svg") < html.indexOf("page/1.svg") && html.indexOf("page/1.svg") < html.indexOf("page/2.svg"))
        // Pages as large as fits their slot.
        assertTrue(html, html.contains("width: min(100%, calc(100vh * 300.000 / 600.000)); aspect-ratio: 300.000 / 600.000"))
    }

    @Test
    fun scrollsBookPagesWithGapsBetweenThem() {
        val document = TypstDocument(listOf(page(300f, 424f, "a"), page(300f, 424f, "b")), "")
        val html = DocumentHtml.build(document, mode = PageMode.SCROLLED)
        // Gray gaps before the first page, between the pages and after the last.
        assertTrue(html, html.contains("body { padding-top: 12px; padding-bottom: 0px; }\n.page { margin: 0 auto 12px; }\n"))
        assertFalse(html, html.contains("last-child"))
        assertTrue(html, html.contains("width: 400.000px"))
        // The first page starts below the gap above it; sections below it, lower by the next gap too.
        assertEquals(12f, DocumentHtml.sectionTopPx(document, TypstSection("S", 0, 0f), 0.75f), 0.01f)
        val top = DocumentHtml.sectionTopPx(document, TypstSection("S", 1, 30f), 0.75f)
        assertEquals(12f + 424f * 4 / 3 + 12f + 40f, top, 0.01f)
    }

    @Test
    fun showsPagesAsImagesServedApart() {
        val html = DocumentHtml.build(TypstDocument(listOf(page(300f, 40f, "a"), page(300f, 40f, "b")), ""), mode = PageMode.SCROLLED)
        // Backgrounds, in pages whose content is left out until they're near the screen.
        assertTrue(html, html.contains("<div class=\"svg\" style=\"background-image: url(page/0.svg)\"></div>"))
        assertTrue(html, html.contains("url(page/1.svg)"))
        assertTrue(html, html.contains("content-visibility: auto"))
        // The SVGs themselves stay out of the HTML, whose size the WebView limits.
        assertFalse(html, html.contains("<svg"))
        assertFalse(html, html.contains("data:"))
        // Their text layers are in it.
        assertTrue(html, html.contains("<div class=\"t\"><div class=\"l\">a</div></div>"))
    }

    @Test
    fun findsThePageOfAnImageAddress() {
        assertEquals("page/12.svg", DocumentHtml.pagePath(12))
        assertEquals(12, DocumentHtml.pageIndexOf("page/12.svg"))
        assertEquals(0, DocumentHtml.pageIndexOf(DocumentHtml.pagePath(0)))
        for (other in listOf("page/12.png", "page/x.svg", "page/12.svg?x", "../page/1.svg", "page/-1.svg", "")) {
            assertEquals(other, null, DocumentHtml.pageIndexOf(other))
        }
    }

    @Test
    fun keepsTheHtmlOfALongBookSmall() {
        // 500 pages of 200 kB each would be 100 MB inline; served apart, the HTML hardly grows.
        val pages = List(500) { TypstPage("<svg>" + "x".repeat(200_000) + "</svg>", "", 300f, 400f) }
        val html = DocumentHtml.build(TypstDocument(pages, ""), mode = PageMode.SINGLE)
        assertTrue("${html.length} chars", html.length < 200_000)
    }

    @Test
    fun labelsPositions() {
        assertEquals("Page 3 of 12", DocumentHtml.pagesLabel(listOf(2), 12))
        assertEquals("Pages 2–3 of 12", DocumentHtml.pagesLabel(listOf(1, 2), 12))
        // A mirrored spread shows them the other way round.
        assertEquals("Pages 2–3 of 12", DocumentHtml.pagesLabel(listOf(2, 1), 12))
        assertEquals("", DocumentHtml.pagesLabel(emptyList(), 12))
    }

    @Test
    fun findsThePageAtTheTopOfAScrolledBook() {
        // Pages 400 CSS px tall at 0.75pt per px (300pt), with 12 px gaps around them: page 1
        // starts at 12 + 400 + 12 = 424.
        val document = TypstDocument(List(3) { page(300f, 300f, "p$it") }, "")
        val layout = ViewLayout(300f, 0.75f, 300f, PageMode.SCROLLED, 400, 600)
        assertEquals(0, DocumentHtml.pageAt(document, layout, 0f))
        assertEquals(0, DocumentHtml.pageAt(document, layout, 422f))
        assertEquals(1, DocumentHtml.pageAt(document, layout, 424f))
        assertEquals(2, DocumentHtml.pageAt(document, layout, 2000f))
    }

    @Test
    fun leavesRoomForTheBottomBar() {
        val html = DocumentHtml.build(TypstDocument(emptyList(), ""), mode = PageMode.SCROLLED, topPaddingPx = 64, bottomPaddingPx = 64)
        // Above the gap before the first page, and below the one after the last.
        assertTrue(html, html.contains("body { padding-top: 76px; padding-bottom: 64px; }"))
        // No thin scrollbars.
        assertTrue(html, html.contains("scrollbar-width: none"))
    }

    @Test
    fun keepsTheReadingPositionAcrossLayouts() {
        // Portrait: sections at 100 and 600 CSS px of a 1000 px document; the reader is at 350,
        // halfway through the first section.
        val portrait = SectionBounds(listOf(100f, 600f), 1000f)
        val position = DocumentHtml.readingPosition(portrait, 350f)
        assertEquals(ReadingPosition(0, 0.5f), position)
        // Landscape, swiped: the same sections start on pages 1 and 3.5 of 5; halfway is page 2.25.
        val landscape = SectionBounds(listOf(1f, 3.5f), 5f)
        assertEquals(2.25f, DocumentHtml.locate(landscape, position), 0.001f)
        // And back again.
        assertEquals(350f, DocumentHtml.locate(portrait, DocumentHtml.readingPosition(landscape, 2.25f)), 0.01f)
    }

    @Test
    fun keepsPositionsBeforeTheFirstSectionAndInTheLast() {
        val bounds = SectionBounds(listOf(100f, 600f), 1000f)
        assertEquals(ReadingPosition(-1, 0.5f), DocumentHtml.readingPosition(bounds, 50f))
        assertEquals(ReadingPosition(1, 0.5f), DocumentHtml.readingPosition(bounds, 800f))
        assertEquals(800f, DocumentHtml.locate(bounds, ReadingPosition(1, 0.5f)), 0.001f)
        // A document without sections is one span from start to end.
        val plain = SectionBounds(emptyList(), 400f)
        assertEquals(200f, DocumentHtml.locate(plain, DocumentHtml.readingPosition(plain, 200f)), 0.001f)
    }

    @Test
    fun measuresSwipedDocumentsInPages() {
        val document = TypstDocument(
            listOf(page(300f, 600f, "a"), page(300f, 600f, "b"), page(300f, 600f, "c")), "", null,
            listOf(TypstSection("One", 0, 0f), TypstSection("Two", 1, 300f)),
        )
        val bounds = DocumentHtml.sectionBounds(document, ViewLayout(300f, 0.75f, 600f, PageMode.SINGLE, 400, 800))
        assertEquals(listOf(0f, 1.5f), bounds.starts)
        assertEquals(3f, bounds.end, 0f)
        // The second spread starts at page 1.
        assertEquals(1, DocumentHtml.firstPageOnScreen(1, PageMode.SPREAD))
        assertEquals(0, DocumentHtml.firstPageOnScreen(0, PageMode.SPREAD))
    }

    @Test
    fun laysTextLayerOverEachPage() {
        val html = DocumentHtml.build(TypstDocument(listOf(page(300f, 41.5f, "a")), ""), mode = PageMode.SCROLLED)
        // After the SVG, inside the page, with the page's point unit for its lengths.
        assertTrue(html, html.contains("--u: calc(100cqw / 300.000)\"><div class=\"svg\""))
        assertTrue(html, html.contains("url(page/0.svg)\"></div><div class=\"t\"><div class=\"l\">a</div></div></div>"))
    }

    @Test
    fun showsPagesOnGray() {
        val empty = TypstDocument(emptyList(), "")
        for (mode in PageMode.entries) {
            val html = DocumentHtml.build(empty, mode = mode)
            assertTrue(html, html.contains("html, body { margin: 0; padding: 0; background: #808080;"))
        }
    }

    @Test
    fun dividesTheTwoPagesOfASpread() {
        val document = TypstDocument(listOf(page(300f, 600f, "a"), page(300f, 600f, "b")), "")
        val spread = DocumentHtml.build(document, mode = PageMode.SPREAD)
        assertTrue(spread, spread.contains(".spread::after {"))
        assertTrue(spread, spread.contains("left: 50%;"))
        assertTrue(spread, spread.contains("background: #c8c8c8"))
        // Single pages have no divider.
        assertFalse(DocumentHtml.build(document, mode = PageMode.SINGLE).contains(".spread::after"))
    }

    @Test
    fun leavesRoomForToolbar() {
        val empty = TypstDocument(emptyList(), "")
        // On top of the gap before the first page.
        assertTrue(DocumentHtml.build(empty, mode = PageMode.SCROLLED).contains("body { padding-top: 12px; padding-bottom: 0px; }"))
        assertTrue(DocumentHtml.build(empty, mode = PageMode.SCROLLED, topPaddingPx = 64).contains("body { padding-top: 76px; padding-bottom: 0px; }"))
    }

    @Test
    fun usesDeviceWidthViewport() {
        val html = DocumentHtml.build(TypstDocument(emptyList(), ""), mode = PageMode.SCROLLED)
        assertTrue(html.contains("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, minimum-scale=1\">"))
    }
}
