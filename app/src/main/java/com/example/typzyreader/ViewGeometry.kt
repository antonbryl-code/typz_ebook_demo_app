package com.example.typzyreader

import kotlin.math.roundToInt

/** How a book's pages are shown. */
enum class PageMode {
    /** A book, a page filling the view at a time, turned by swiping sideways. */
    SINGLE,

    /** A book with pages as wide as the view and √2 times as tall, scrolled vertically with gaps. */
    SCROLLED,

    /** A book, two pages side by side filling the view, turned by swiping sideways. */
    SPREAD;

    /** Whether pages are turned by swiping sideways, a screen at a time. */
    val swiped: Boolean get() = this == SINGLE || this == SPREAD
}

/**
 * How documents are laid out for the view: the page width and height in Typst points offered to
 * documents (see [TypstBundle.compile]), how many of those points one CSS px shows (see
 * [DocumentHtml]), how the pages are shown, and the reader's [options] they're compiled with.
 */
data class ViewLayout(
    val widthPt: Float,
    val ptPerCssPx: Float,
    val heightPt: Float,
    val mode: PageMode,
    val options: ReadingOptions = ReadingOptions(),
) {
    /** Whether documents are told they're shown two pages at a time (`ebook-layout`). */
    val twoPage: Boolean get() = mode == PageMode.SPREAD
}

/** Geometry offered to documents, derived from the document view's size and the screen. */
object ViewGeometry {
    /** Below this width-to-height ratio, a book shows one page filling the view. */
    const val SINGLE_PAGE_MAX_ASPECT = 0.8f

    /** Up to this view height, in centimeters, a wide view scrolls a book's pages instead of showing spreads. */
    const val SCROLLED_MAX_HEIGHT_CM = 9f

    /** The height-to-width ratio of a book's pages when scrolled, that of A-series paper. */
    const val SCROLLED_PAGE_ASPECT = 1.414f

    /**
     * The layout for a book in a view [widthPx] by [heightPx] pixels, on a screen of [dpi] and
     * [verticalDpi] physical pixels per inch across and down. A view narrower than 0.8 times its
     * height shows one page at a time; a wider one scrolls pages if it's at most 9 cm tall, and
     * shows two-page spreads otherwise. Pages are shown at their printed size, so the reader's
     * [options] (the base font size above all) set how large things look. Rounding to whole dp
     * keeps sub-pixel layout jitter from triggering recompiles. See [ptPerCssPx] for [density].
     */
    fun bookLayout(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        dpi: Float,
        verticalDpi: Float,
        options: ReadingOptions = ReadingOptions(),
    ): ViewLayout {
        val ptPerCssPx = ptPerCssPx(density, dpi)
        val widthPt = (widthPx / density).roundToInt() * ptPerCssPx
        val heightPt = (heightPx / density).roundToInt() * ptPerCssPx
        val heightCm = heightPx / verticalDpi * 2.54f
        val (pageWidthPt, pageHeightPt, mode) = when {
            widthPx < SINGLE_PAGE_MAX_ASPECT * heightPx -> Triple(widthPt, heightPt, PageMode.SINGLE)
            heightCm <= SCROLLED_MAX_HEIGHT_CM -> Triple(widthPt, widthPt * SCROLLED_PAGE_ASPECT, PageMode.SCROLLED)
            else -> Triple(widthPt / 2, heightPt, PageMode.SPREAD)
        }
        return ViewLayout(pageWidthPt, ptPerCssPx, pageHeightPt, mode, options)
    }

    /**
     * Typst points per CSS px, such that a document appears at its printed size on a screen of
     * [dpi] physical pixels per inch. A WebView with a `device-width` viewport has 1 CSS px per
     * dp, which is [density] pixels, or [density] / [dpi] inches, and an inch is 72pt.
     */
    fun ptPerCssPx(density: Float, dpi: Float): Float = 72f * density / dpi

    /**
     * The screen's physical pixels per inch: [xdpi] as the device reports it (or its ydpi, for
     * the vertical), unless that's implausibly far from its [densityDpi] (some devices report
     * wrong values).
     */
    fun physicalDpi(xdpi: Float, densityDpi: Int): Float =
        if (xdpi >= densityDpi / 2f && xdpi <= densityDpi * 2f) xdpi else densityDpi.toFloat()
}
