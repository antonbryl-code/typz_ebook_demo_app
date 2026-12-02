package com.example.typzyreader

import kotlin.math.roundToInt

/** How a book's pages are shown. */
enum class PageMode {
    /** One page at a time, as tall as the view, turned by swiping sideways. */
    SINGLE,

    /** Pages one below the other with gaps between them, scrolled vertically like a PDF. */
    SCROLLED,

    /** Two pages side by side, as tall as the view, turned by swiping sideways. */
    SPREAD;

    /** Whether pages are turned by swiping sideways, a screen at a time. */
    val swiped: Boolean get() = this == SINGLE || this == SPREAD
}

/**
 * How documents are laid out for the view: the page width and height in Typst points offered to
 * documents (see [TypstBundle.compile]), how many of those points one CSS px shows (see
 * [DocumentHtml]), how the pages are shown, and the reader's [options] they're compiled with.
 * Pages can be narrower than the view; [viewWidthDp] and [viewHeightDp] are the size of the view
 * it was made for.
 */
data class ViewLayout(
    val widthPt: Float,
    val ptPerCssPx: Float,
    val heightPt: Float,
    val mode: PageMode,
    val viewWidthDp: Int,
    val viewHeightDp: Int,
    val options: ReadingOptions = ReadingOptions(),
) {
    /** Whether documents are told they're shown two pages at a time (`ebook-layout`). */
    val twoPage: Boolean get() = mode == PageMode.SPREAD
}

/**
 * Geometry offered to documents, derived from the document view's size and the screen, as the
 * format specification's guidelines for a simple reading system suggest.
 */
object ViewGeometry {
    /** Below this width-to-height ratio, a book shows one page at a time. */
    const val SINGLE_PAGE_MAX_ASPECT = 0.9f

    /** From this view height, in centimeters, a wide view shows two-page spreads; below it, scrolled pages. */
    const val SPREAD_MIN_HEIGHT_CM = 12.5f

    /** The widest a page may be, as a share of its height, when it's as tall as the view. */
    const val MAX_PAGE_ASPECT = 0.75f

    /** The widest a scrolled page may be, in centimeters. */
    const val SCROLLED_MAX_WIDTH_CM = 10f

    /**
     * The layout for a book in a view [widthPx] by [heightPx] pixels, on a screen of [dpi] and
     * [verticalDpi] physical pixels per inch across and down:
     * - narrower than 0.9 times its height: one page at a time, as tall as the view and at most
     *   as wide, or 0.75 times as wide as it's tall;
     * - otherwise, at least 12.5 cm tall: two-page spreads, each page as tall as the view and at
     *   most half as wide, or 0.75 times as wide as it's tall;
     * - otherwise: scrolled pages as wide as the view but at most 10 cm, 1/0.75 times as tall.
     *
     * Pages are shown at their printed size, so the reader's [options] (the base font size above
     * all) set how large things look: [scrolledOptions] when pages are scrolled, as the reader can
     * pick another text size for that. Rounding to whole dp keeps sub-pixel layout jitter from
     * triggering recompiles. See [ptPerCssPx] for [density].
     */
    fun bookLayout(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        dpi: Float,
        verticalDpi: Float,
        options: ReadingOptions = ReadingOptions(),
        scrolledOptions: ReadingOptions = options,
    ): ViewLayout {
        val ptPerCssPx = ptPerCssPx(density, dpi)
        val widthDp = (widthPx / density).roundToInt()
        val heightDp = (heightPx / density).roundToInt()
        val widthPt = widthDp * ptPerCssPx
        val heightPt = heightDp * ptPerCssPx
        val heightCm = heightPx / verticalDpi * 2.54f
        val (pageWidthPt, pageHeightPt, mode) = when {
            widthPx < SINGLE_PAGE_MAX_ASPECT * heightPx ->
                Triple(minOf(widthPt, MAX_PAGE_ASPECT * heightPt), heightPt, PageMode.SINGLE)
            heightCm >= SPREAD_MIN_HEIGHT_CM ->
                Triple(minOf(widthPt / 2, MAX_PAGE_ASPECT * heightPt), heightPt, PageMode.SPREAD)
            else -> {
                val pageWidthPt = minOf(widthPt, SCROLLED_MAX_WIDTH_CM / 2.54f * 72f)
                Triple(pageWidthPt, pageWidthPt / MAX_PAGE_ASPECT, PageMode.SCROLLED)
            }
        }
        val modeOptions = if (mode == PageMode.SCROLLED) scrolledOptions else options
        return ViewLayout(pageWidthPt, ptPerCssPx, pageHeightPt, mode, widthDp, heightDp, modeOptions)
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
