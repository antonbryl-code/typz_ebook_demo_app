package com.example.typzyreader

import java.util.Locale
import kotlin.math.roundToInt

/**
 * A reader's place in a document that carries over to any layout of it: the index of the section
 * being read (-1 before the first one) and how far through it, from 0 to 1.
 */
data class ReadingPosition(val section: Int, val fraction: Float)

/**
 * Where the view is in a document, for the slider in the bottom bar: [value] from 0 to [max]
 * (screens of swiped pages, or the fraction scrolled), and a [label] like "Page 3 of 12".
 */
data class DocumentProgress(val value: Float, val max: Float, val label: String)

/**
 * Where a document's sections start in one of its layouts ([starts], in order) and where it
 * [end]s; see [DocumentHtml.sectionBounds].
 */
class SectionBounds(val starts: List<Float>, val end: Float) {
    /** Where section [index] starts and the next one (or the end) begins; -1 is before the first. */
    fun span(index: Int): Pair<Float, Float> =
        (if (index >= 0) starts[index] else 0f) to (starts.getOrNull(index + 1) ?: end)
}

/**
 * Builds the page shown in the document WebView: the page SVGs inlined, in one of the
 * [PageMode]s.
 *
 * The viewport is `device-width`, so 1 CSS px = 1 dp, showing pages at their printed size (see
 * [ViewGeometry]). Documents are only shown once every page is the size they were compiled for
 * (see [TypstDocument.pageSizeProblem]), so pages fill their place exactly.
 *
 * In [PageMode.SCROLLED], pages are stacked vertically with gaps between them. In the swiped
 * modes, pages sit side by side, one or two to a screen, and the page itself scrolls sideways a
 * whole screen at a time (CSS scroll snapping, so no JavaScript is needed). A book bound on the
 * right reads from right to left: its screens run that way, and its spreads are mirrored.
 */
object DocumentHtml {
    /**
     * Pages with SVGs up to this long (in chars) are shown as images; larger ones inline, as
     * WebViews may refuse very long `data:` URLs. A page rarely comes near it.
     */
    private const val MAX_IMAGE_SVG_CHARS = 1_500_000

    /** Space between the pages of a book in [PageMode.SCROLLED], in CSS px. */
    const val BOOK_PAGE_GAP_PX = 12

    /**
     * Pages are shown on black, which fills the view around pages narrower than it and the gaps
     * between scrolled pages. [topPaddingPx] keeps the top of the document clear of a toolbar
     * laid over the view. In [PageMode.SCROLLED],
     * [ptPerCssPx] sets the size pages appear at; the default is CSS's own 96 px per 72pt. In the
     * swiped [mode]s, pages are sized to fill their place on screen instead, and the [binding]
     * sets which way they run.
     */
    fun build(
        document: TypstDocument,
        mode: PageMode,
        topPaddingPx: Int = 0,
        ptPerCssPx: Float = 0.75f,
        bottomPaddingPx: Int = 0,
        binding: Binding = Binding.LEFT,
    ): String = if (mode.swiped) {
        buildSwiped(document, mode, binding)
    } else {
        buildScrolled(document, topPaddingPx, bottomPaddingPx, ptPerCssPx)
    }

    private fun buildScrolled(
        document: TypstDocument,
        topPaddingPx: Int,
        bottomPaddingPx: Int,
        ptPerCssPx: Float,
    ): String = buildString {
        appendHead("""
              body { padding-top: ${topPaddingPx}px; padding-bottom: ${bottomPaddingPx}px; }
              .page { margin: 0 auto ${BOOK_PAGE_GAP_PX}px; }
              .page:last-child { margin-bottom: 0; }
        """)
        for (page in document.pages) {
            // Typst sizes pages in pt; centered in the view if narrower than it.
            appendPage(page, "${css(page.widthPt / ptPerCssPx)}px")
            append("\n")
        }
        append("</body></html>")
    }

    private fun buildSwiped(document: TypstDocument, mode: PageMode, binding: Binding): String = buildString {
        appendHead("""
              /* The page itself scrolls sideways, so the WebView reports the scroll position. */
              html { overflow-x: auto; overflow-y: hidden; scroll-snap-type: x mandatory; }
              body { display: flex; width: max-content; height: 100vh; }
              /* One screen; a page turn always moves exactly one. */
              .spread {
                flex: 0 0 100vw; height: 100vh; display: flex;
                scroll-snap-align: start; scroll-snap-stop: always;
              }
              .slot { flex: 1 1 0; min-width: 0; display: flex; align-items: center; justify-content: center; }
              /* The two pages of a spread meet in the middle, like a book's. */
              .spread > .slot:first-child:not(:last-child) { justify-content: flex-end; }
              .spread > .slot:last-child:not(:first-child) { justify-content: flex-start; }
              .page { flex: none; }
        """ + if (mode == PageMode.SPREAD) SPREAD_DIVIDER_CSS else "")
        val screens = screens(document.pages.size, mode, binding)
        // Left to right on the page: the first screen leftmost, or rightmost if bound on the right.
        for (screen in if (binding == Binding.RIGHT) screens.asReversed() else screens) {
            append("<div class=\"spread\">")
            for (index in screen) {
                append("<div class=\"slot\">")
                if (index != null) {
                    val page = document.pages[index]
                    // As large as fits the slot, which every page is the size of.
                    appendPage(page, "min(100%, calc(100vh * ${css(page.widthPt)} / ${css(page.heightPt)}))")
                }
                append("</div>")
            }
            append("</div>\n")
        }
        append("</body></html>")
    }

    private fun StringBuilder.appendHead(css: String) {
        // Books are laid out for the view; zooming out would only show the next pages, small.
        val viewport = "width=device-width, initial-scale=1, minimum-scale=1"
        append(
            """
            <!DOCTYPE html>
            <html><head>
            <meta charset="utf-8">
            <meta name="viewport" content="$viewport">
            <meta name="color-scheme" content="dark">
            <style>
              html, body { margin: 0; padding: 0; background: $BACKGROUND; scrollbar-width: none; }
            """.trimIndent()
        )
        append("\n")
        append(css.trimIndent())
        append("\n")
        append(
            """
              .page { background: white; position: relative; container-type: inline-size; }
              .page > svg, .page > img.svg { display: block; width: 100%; height: 100%; }
              /* The invisible, selectable text layer over each page (see text_layer.rs). Its
                 lengths are in --u, one Typst point at the page's current size. */
              .t {
                position: absolute; inset: 0; overflow: hidden;
                color: transparent; font-family: monospace; line-height: 1; white-space: pre;
              }
              .t .l { position: absolute; white-space: pre; }
              .t .r { display: inline-block; vertical-align: top; }
              /* Words: letter-spaced to fill their box exactly, so nothing is clipped (Chromium
                 hides selection handles that fall into clipped content). */
              .t .l > span, .t .r > span { display: inline-block; vertical-align: top; height: 1em; }
              .t .k { position: absolute; transform-origin: 0 0; }
              /* Highlight selections, but keep the stand-in font hidden while selected. */
              .t ::selection { color: transparent; background: rgba(66, 133, 244, 0.35); }
            </style>
            </head><body>
            """.trimIndent()
        )
        append("\n")
    }

    /** A page, [width] wide (CSS), its height following from its aspect ratio. */
    private fun StringBuilder.appendPage(page: TypstPage, width: String) {
        append("<div class=\"page\" style=\"width: ")
        append(width)
        append("; aspect-ratio: ")
        append(css(page.widthPt))
        append(" / ")
        append(css(page.heightPt))
        // The text layer's unit: one Typst point at the page's actual width.
        append("; --u: calc(100cqw / ")
        append(css(page.widthPt))
        append(")\">")
        if (page.svg.length <= MAX_IMAGE_SVG_CHARS) {
            // As an image, a page's SVG is only read when it's about to be seen, so the WebView
            // lays out a long document at once. Its links are in the text layer anyway.
            append("<img class=\"svg\" alt=\"\" loading=\"lazy\" decoding=\"async\" src=\"data:image/svg+xml,")
            appendDataUrlEncoded(page.svg)
            append("\">")
        } else {
            append(page.svg)
        }
        append("<div class=\"t\">")
        append(page.textLayer)
        append("</div></div>")
    }

    /**
     * Appends [text] for a `data:` URL in a double-quoted HTML attribute: escapes what would end
     * the attribute, start a character reference or a fragment, or be dropped from URLs (line
     * breaks, which can separate SVG attributes), and the escape character itself.
     */
    internal fun StringBuilder.appendDataUrlEncoded(text: String) {
        for (c in text) {
            when (c) {
                '%' -> append("%25")
                '#' -> append("%23")
                '"' -> append("%22")
                '&' -> append("%26")
                '<' -> append("%3C")
                '>' -> append("%3E")
                '\n' -> append("%0A")
                '\r' -> append("%0D")
                '\t' -> append("%09")
                else -> append(c)
            }
        }
    }

    /** Around and between the pages. */
    private const val BACKGROUND = "#000"

    /**
     * A thin light-gray line down the middle of each spread, where its two pages meet (or the one
     * page meets the blank slot beside it), laid over their edges so it takes no room from them.
     */
    private const val SPREAD_DIVIDER_CSS = """
              .spread { position: relative; }
              .spread::after {
                content: ""; position: absolute; top: 0; bottom: 0; left: 50%;
                width: 1px; margin-left: -0.5px; background: #c8c8c8; z-index: 1;
              }
    """

    /**
     * The pages on each screen of a swiped [mode], screens in reading order and each one's pages
     * from left to right, by index; null leaves a slot blank. A spread starts like a book block:
     * bound on the left, the first page alone on the right, then pairs with the even pages (the
     * odd indices) on the left; bound on the right, all mirrored.
     */
    fun screens(pageCount: Int, mode: PageMode, binding: Binding = Binding.LEFT): List<List<Int?>> = when (mode) {
        PageMode.SPREAD -> (0..(pageCount / 2)).map { screen ->
            val pages = listOf(2 * screen - 1, 2 * screen).map { it.takeIf { index -> index in 0 until pageCount } }
            if (binding == Binding.RIGHT) pages.asReversed() else pages
        }.filter { screen -> screen.any { it != null } }
        else -> (0 until pageCount).map { listOf(it) }
    }

    /** The screen of a swiped [mode] that shows the page [pageIndex]. */
    fun screenOfPage(pageIndex: Int, mode: PageMode): Int =
        if (mode == PageMode.SPREAD) (pageIndex + 1) / 2 else pageIndex

    /**
     * The index of the section being read on [screen] of a swiped [mode]: the last one starting
     * on that screen's pages or before. Null if none has started yet.
     */
    fun currentSectionOnScreen(sections: List<TypstSection>, screen: Int, mode: PageMode): Int? {
        val lastPage = if (mode == PageMode.SPREAD) 2 * screen else screen
        return sections.indexOfLast { it.pageIndex <= lastPage }.takeIf { it >= 0 }
    }

    /** The page at the top of the view when it's scrolled [scrollTopCssPx] down (not swiped). */
    fun pageAt(document: TypstDocument, layout: ViewLayout, scrollTopCssPx: Float): Int {
        fun top(page: Int) = sectionTopPx(document, TypstSection("", page, 0f), layout.ptPerCssPx)
        return document.pages.indices.lastOrNull { top(it) <= scrollTopCssPx + 1f } ?: 0
    }

    /** E.g. "Page 3 of 12", or "Pages 2–3 of 12" for a spread (either way round); empty for no [pages]. */
    fun pagesLabel(pages: List<Int>, pageCount: Int): String = when (pages.size) {
        0 -> ""
        1 -> "Page ${pages[0] + 1} of $pageCount"
        else -> "Pages ${pages.min() + 1}\u2013${pages.max() + 1} of $pageCount"
    }

    /**
     * The first page shown on [screen] of a swiped [mode]: the page whose top a reader starts at.
     */
    fun firstPageOnScreen(screen: Int, mode: PageMode): Int =
        if (mode == PageMode.SPREAD) maxOf(0, 2 * screen - 1) else screen

    /**
     * Where the sections of [document] start in [layout], and where it ends, in the units its
     * position is measured in: CSS px from the top of the first page when scrolled, pages (with
     * fractions for how far down one) when swiped.
     */
    fun sectionBounds(document: TypstDocument, layout: ViewLayout): SectionBounds {
        if (layout.mode.swiped) {
            val starts = document.sections.map { section ->
                val pageHeight = document.pages.getOrNull(section.pageIndex)?.heightPt ?: 1f
                section.pageIndex + section.yPt / pageHeight
            }
            return SectionBounds(starts, document.pages.size.toFloat())
        }
        fun top(section: TypstSection) = sectionTopPx(document, section, layout.ptPerCssPx)
        return SectionBounds(document.sections.map(::top), top(TypstSection("", document.pages.size, 0f)))
    }

    /** Where [at] is in terms of [bounds]'s sections, which holds in any layout of the document. */
    fun readingPosition(bounds: SectionBounds, at: Float): ReadingPosition {
        val section = bounds.starts.indexOfLast { it <= at }
        val (from, to) = bounds.span(section)
        val fraction = if (to > from) ((at - from) / (to - from)).coerceIn(0f, 1f) else 0f
        return ReadingPosition(section, fraction)
    }

    /** Where [position] is in [bounds]'s layout, in its units (see [sectionBounds]). */
    fun locate(bounds: SectionBounds, position: ReadingPosition): Float {
        val (from, to) = bounds.span(position.section.coerceAtMost(bounds.starts.size - 1))
        return from + position.fraction * (to - from)
    }

    /**
     * How far below the first page's top [section] starts, in CSS px at no zoom, in
     * [PageMode.SCROLLED]. Follows the page sizes that [build] asks for with the same [ptPerCssPx].
     */
    fun sectionTopPx(document: TypstDocument, section: TypstSection, ptPerCssPx: Float): Float {
        val gap = BOOK_PAGE_GAP_PX.toFloat()
        val above = document.pages.take(section.pageIndex)
        val pagesAbove = above.sumOf { (it.heightPt / ptPerCssPx).toDouble() }.toFloat() + above.size * gap
        if (section.pageIndex !in document.pages.indices) return pagesAbove
        return pagesAbove + section.yPt / ptPerCssPx
    }

    /**
     * The index of the section being read, given where the sections start ([sectionTops], from
     * [sectionTopPx]) and what's on screen, all in CSS px: [scrollTopCssPx] scrolled down, in a
     * view [viewportHeightCssPx] tall whose top [topPaddingCssPx] are covered by the toolbar.
     *
     * It's the last section whose heading has reached the top of the visible area, where jumping
     * to a section puts it. Near the start, before any has, it's the first section if that's on
     * screen; at the [atEnd] of the document, the last one on screen, since a section too close to
     * the end can't scroll up that far. Null if there are no sections, or none of these applies.
     */
    fun currentSection(
        sectionTops: List<Float>,
        scrollTopCssPx: Float,
        viewportHeightCssPx: Float,
        topPaddingCssPx: Float,
        atEnd: Boolean,
    ): Int? {
        // Where a section's top is on screen, measured from the bottom of the toolbar.
        fun onScreen(top: Float) = top - scrollTopCssPx
        val visibleHeight = viewportHeightCssPx - topPaddingCssPx
        if (atEnd) {
            val last = sectionTops.indexOfLast { onScreen(it) < visibleHeight }
            if (last >= 0) return last
        }
        val reached = sectionTops.indexOfLast { onScreen(it) <= READING_LINE_PX }
        if (reached >= 0) return reached
        return sectionTops.firstOrNull()?.takeIf { onScreen(it) < visibleHeight }?.let { 0 }
    }

    /**
     * How far below the toolbar a section's top can be and still count as reached, in CSS px:
     * more than the gap a jump leaves above it (see DocumentView), less than a line of text.
     */
    private const val READING_LINE_PX = 16f

    private fun css(value: Float) = String.format(Locale.ROOT, "%.3f", value)
}
