package com.example.typzyreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewGeometryTest {
    @Test
    fun showsPagesAtTheirPrintedSize() {
        // A Pixel 10a: a CSS px is 2.625 of its 428.625 pixels per inch, or 0.441pt.
        assertEquals(0.441f, ViewGeometry.ptPerCssPx(2.625f, 428.625f), 0.001f)
    }

    @Test
    fun laysOutWholeDpInPoints() {
        // 400 x 800 px at 1x and 96 dpi: 400 x 800 dp, the CSS reference of 0.75pt each.
        assertEquals(ViewLayout(300f, 0.75f, 600f, PageMode.SINGLE, 400, 800), ViewGeometry.bookLayout(400, 800, 1f, 96f, 96f))
    }

    @Test
    fun fillsTheView() {
        // Compiled width over points per CSS px is the view's 411 dp.
        val layout = ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f)
        assertEquals(411f, layout.widthPt / layout.ptPerCssPx, 0.001f)
    }

    @Test
    fun carriesTheReadingOptionsWithoutChangingThePageSize() {
        val options = ReadingOptions(baseFontSizePt = 13, grayscale = true, skipOptionalOrnaments = true)
        val plain = ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f)
        val chosen = ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f, options)
        assertEquals(options, chosen.options)
        assertEquals(plain.copy(options = options), chosen)
        // So a change of options is a new layout, compiled anew.
        assertNotEquals(plain, chosen)
    }

    @Test
    fun takesTheScrolledOptionsForScrolledPages() {
        val turned = ReadingOptions(baseFontSizePt = 8)
        val scrolled = ReadingOptions(baseFontSizePt = 12)
        // Upright, one page at a time; on its side, scrolled.
        assertEquals(turned, ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f, turned, scrolled).options)
        assertEquals(scrolled, ViewGeometry.bookLayout(2152, 1050, 2.625f, 428.625f, 424.6f, turned, scrolled).options)
        // Spreads turn pages too.
        assertEquals(turned, ViewGeometry.bookLayout(2560, 1504, 2f, 274f, 274f, turned, scrolled).options)
    }

    @Test
    fun ignoresSubDpChanges() {
        // 1080 px at 2.625x is 411.43 dp and 1079 px is 411.05 dp, both 411 dp.
        fun layout(widthPx: Int) = ViewGeometry.bookLayout(widthPx, 2152, 2.625f, 428.625f, 424.6f)
        assertEquals(layout(1080), layout(1079))
        assertNotEquals(layout(1080), layout(1070))
    }

    @Test
    fun tellsDocumentsAboutSpreads() {
        assertTrue(ViewGeometry.bookLayout(2560, 1504, 2f, 274f, 274f).twoPage)
        assertFalse(ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f).twoPage)
        assertFalse(ViewGeometry.bookLayout(2152, 1050, 2.625f, 428.625f, 424.6f).twoPage)
    }

    @Test
    fun shrinksCoversToAboutTheMaximum() {
        assertEquals(1, coverSampleSize(100, 150, 300, 450))
        assertEquals(1, coverSampleSize(599, 899, 300, 450))
        assertEquals(2, coverSampleSize(600, 900, 300, 450))
        assertEquals(8, coverSampleSize(2400, 3600, 300, 450))
        // Stays large enough in both directions, however unusual the shape.
        assertEquals(1, coverSampleSize(5000, 100, 300, 450))
    }

    @Test
    fun showsBooksAPageAtATimeOnNarrowViews() {
        // A phone held upright: 411 x 820 dp, narrower than 0.9 of its height, and than 0.75 of it.
        val layout = ViewGeometry.bookLayout(1080, 2152, 2.625f, 428.625f, 424.6f)
        assertEquals(PageMode.SINGLE, layout.mode)
        assertEquals(411 * layout.ptPerCssPx, layout.widthPt, 0.01f)
        assertEquals(820 * layout.ptPerCssPx, layout.heightPt, 0.01f)
        assertEquals(411, layout.viewWidthDp)
        assertEquals(820, layout.viewHeightDp)
    }

    @Test
    fun keepsSinglePagesAtMostThreeQuartersAsWideAsTheyAreTall() {
        // 850 x 1000 dp: one page at a time, but only 750 dp of the width.
        val layout = ViewGeometry.bookLayout(850, 1000, 1f, 160f, 160f)
        assertEquals(PageMode.SINGLE, layout.mode)
        assertEquals(750 * layout.ptPerCssPx, layout.widthPt, 0.01f)
        assertEquals(1000 * layout.ptPerCssPx, layout.heightPt, 0.01f)
        assertEquals(850, layout.viewWidthDp)
    }

    @Test
    fun scrollsBooksOnWideButShortViews() {
        // The same phone on its side: 820 x 400 dp, 6.3 cm tall. Pages at most 10 cm wide, and
        // 1/0.75 times as tall.
        val layout = ViewGeometry.bookLayout(2152, 1050, 2.625f, 428.625f, 424.6f)
        assertEquals(PageMode.SCROLLED, layout.mode)
        assertEquals(10 / 2.54f * 72, layout.widthPt, 0.01f)
        assertEquals(layout.widthPt / 0.75f, layout.heightPt, 0.01f)
        // Narrower views give their whole width: 600 dp at 1x and 160 dpi is 9.5 cm.
        val narrow = ViewGeometry.bookLayout(600, 300, 1f, 160f, 160f)
        assertEquals(PageMode.SCROLLED, narrow.mode)
        assertEquals(600 * narrow.ptPerCssPx, narrow.widthPt, 0.01f)
    }

    @Test
    fun showsSpreadsOnWideAndTallViews() {
        // A tablet on its side: 1280 x 752 dp at 2x and 274 dpi, 13.9 cm tall. Each page is
        // 0.75 times as wide as the view is tall, less than half its width.
        val layout = ViewGeometry.bookLayout(2560, 1504, 2f, 274f, 274f)
        assertEquals(PageMode.SPREAD, layout.mode)
        assertEquals(564 * layout.ptPerCssPx, layout.widthPt, 0.01f)
        assertEquals(752 * layout.ptPerCssPx, layout.heightPt, 0.01f)
        // Nearly square, a page gets half the width.
        val square = ViewGeometry.bookLayout(1000, 1000, 1f, 160f, 160f)
        assertEquals(PageMode.SPREAD, square.mode)
        assertEquals(500 * square.ptPerCssPx, square.widthPt, 0.01f)
    }

    @Test
    fun switchesLayoutsAtTheThresholds() {
        // Exactly 0.9: no longer one page at a time.
        assertNotEquals(PageMode.SINGLE, ViewGeometry.bookLayout(900, 1000, 1f, 160f, 160f).mode)
        assertEquals(PageMode.SINGLE, ViewGeometry.bookLayout(899, 1000, 1f, 160f, 160f).mode)
        // 12.5 cm at 254 dpi is 1250 px: spreads from there, scrolled below.
        assertEquals(PageMode.SPREAD, ViewGeometry.bookLayout(2000, 1250, 1f, 254f, 254f).mode)
        assertEquals(PageMode.SCROLLED, ViewGeometry.bookLayout(2000, 1249, 1f, 254f, 254f).mode)
    }

    @Test
    fun distrustsImplausibleDpi() {
        assertEquals(428.625f, ViewGeometry.physicalDpi(428.625f, 420), 0f)
        assertEquals(420f, ViewGeometry.physicalDpi(0f, 420), 0f)
        assertEquals(420f, ViewGeometry.physicalDpi(160f, 420), 0f)
        assertEquals(420f, ViewGeometry.physicalDpi(1000f, 420), 0f)
    }
}
