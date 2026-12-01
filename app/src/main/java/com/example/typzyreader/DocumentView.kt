package com.example.typzyreader

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shows a compiled document in a WebView; see [DocumentHtml] for the page layout.
 * [layout] is what the document was compiled for, [topPadding] leaves room above the document
 * for a toolbar laid over the view, and [onScroll] gets each vertical scroll step in pixels
 * (positive when scrolling down). Each section from [sectionJumps] is scrolled to, leaving it just
 * below that toolbar (or turned to, in the swiped [PageMode]s), and [onCurrentSectionChange] gets
 * the index in [TypstDocument.sections] of the one being read (see [DocumentHtml.currentSection])
 * whenever the view settles on content. [onTap] gets taps that aren't part of a scroll or a long
 * press, and [onPageTurn] each step of a sideways scroll in the swiped modes.
 *
 * The document is hidden while it's [stale] (laid out for a size the view no longer has) and
 * while new content is put in place; [onShowingChange] says when it's hidden or shown again.
 *
 * [onProgressChange] gets where the view is, for a slider, and each value from [slides] (in the
 * same units, see [DocumentProgress]) moves it there as the reader's own scrolling would.
 * [bottomPadding] leaves room below scrolled pages for a bar laid over the view. The book's
 * [binding] sets which way swiped pages run (see [DocumentHtml.screens]).
 *
 * The document opens at [initialPosition] (the start if null), and [onReadingPositionChange] gets
 * where the reader is whenever the view settles, with how far through the document that is, 0 to
 * 1, as the position bar shows it.
 */
@Composable
fun DocumentView(
    document: TypstDocument,
    layout: ViewLayout,
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    onScroll: (Int) -> Unit = {},
    sectionJumps: Flow<TypstSection> = emptyFlow(),
    onCurrentSectionChange: (Int?) -> Unit = {},
    onTap: () -> Unit = {},
    onPageTurn: () -> Unit = {},
    stale: Boolean = false,
    onShowingChange: (Boolean) -> Unit = {},
    bottomPadding: Dp = 0.dp,
    onProgressChange: (DocumentProgress) -> Unit = {},
    slides: Flow<Float> = emptyFlow(),
    binding: Binding = Binding.LEFT,
    initialPosition: ReadingPosition? = null,
    onReadingPositionChange: (ReadingPosition, Float) -> Unit = { _, _ -> },
) {
    // With the device-width viewport, 1 CSS px = 1 dp.
    val html = remember(document, layout, topPadding, bottomPadding, binding) {
        DocumentHtml.build(
            document, layout.mode, topPadding.value.roundToInt(), layout.ptPerCssPx, bottomPadding.value.roundToInt(),
            binding,
        )
    }
    val screenCount = remember(document, layout) { DocumentHtml.screens(document.pages.size, layout.mode).size }
    var webView by remember { mutableStateOf<DocumentWebView?>(null) }
    // Where the reader is, carried over when the document is laid out anew (e.g. on rotation).
    val reading = remember { mutableStateOf(initialPosition) }
    LaunchedEffect(webView, document, layout, sectionJumps) {
        val view = webView ?: return@LaunchedEffect
        sectionJumps.collect { section ->
            val index = document.sections.indexOf(section)
            if (index >= 0) reading.value = ReadingPosition(index, 0f)
            if (layout.mode.swiped) {
                view.turnTo(DocumentHtml.screenOfPage(section.pageIndex, layout.mode))
            } else {
                val top = DocumentHtml.sectionTopPx(document, section, layout.ptPerCssPx)
                view.jumpTo(top - SECTION_GAP_PX)
            }
        }
    }
    LaunchedEffect(webView, layout, slides) {
        val view = webView ?: return@LaunchedEffect
        slides.collect { value ->
            if (layout.mode.swiped) view.slideToScreen(value.roundToInt()) else view.slideToFraction(value)
        }
    }
    AndroidView(
        factory = { context ->
            DocumentWebView(context).also {
                // With AndroidView's default wrap_content, the WebView lays out its content for a
                // viewport 0 px tall, leaving books (whose pages are sized by its height) blank.
                it.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                webView = it
            }
        },
        update = { view ->
            view.onScroll = onScroll
            view.onTap = onTap
            view.onPageTurn = onPageTurn
            view.onShowingChange = onShowingChange
            view.stale = stale
            // Set before new content is shown, so the place in it is found the right way round.
            view.screens = if (layout.mode.swiped) screenCount else 0
            view.rightToLeft = layout.mode.swiped && binding == Binding.RIGHT
            view.onPositionChange = { position ->
                val current = if (layout.mode.swiped) {
                    DocumentHtml.currentSectionOnScreen(document.sections, position.screen, layout.mode)
                } else {
                    val tops = document.sections.map { section ->
                        DocumentHtml.sectionTopPx(document, section, layout.ptPerCssPx)
                    }
                    DocumentHtml.currentSection(
                        tops, position.scrollTopCssPx, position.viewportHeightCssPx, topPadding.value, position.atEnd,
                    )
                }
                onCurrentSectionChange(current)
                val shownProgress = progress(document, layout, position)
                onProgressChange(shownProgress)
                // Only from the reader's own scrolling (a restored place stays as it was, rather
                // than drifting with rounding), and only while the view shows this layout: not
                // mid-rotation, when it has already changed size, nor while the next one loads.
                if (position.byUser && !position.loading && view.shows(layout)) {
                    val at = if (layout.mode.swiped) {
                        DocumentHtml.firstPageOnScreen(position.screen, layout.mode).toFloat()
                    } else {
                        position.scrollTopCssPx
                    }
                    reading.value = DocumentHtml.readingPosition(DocumentHtml.sectionBounds(document, layout), at)
                }
                // Once the view shows the reader's place in this layout; before they've moved, the start.
                if (!position.loading && view.shows(layout)) {
                    val fraction = if (shownProgress.max > 0f) shownProgress.value / shownProgress.max else 1f
                    onReadingPositionChange(reading.value ?: ReadingPosition(-1, 0f), fraction.coerceIn(0f, 1f))
                }
            }
            // The one place new content is shown, and the reader put back where they were in it:
            // a book (re)opened, at [initialPosition]; and the same book laid out anew, for a new
            // view size or text size, at [reading]. Content replaced (or the view destroyed) before
            // that's done makes its pending steps give up (see DocumentWebView.show).
            view.show(html, document.pages) { restoreTarget(document, layout, reading.value, screenCount) }
        },
        onRelease = { it.destroy() },
        modifier = modifier,
    )
}

/**
 * Where to put the view so it shows [position] (the start if null) in [document] as laid out in
 * [layout], which has [screenCount] screens when swiped. Worked out once the content is drawn.
 */
private fun restoreTarget(document: TypstDocument, layout: ViewLayout, position: ReadingPosition?, screenCount: Int): RestoreTarget {
    val bounds = DocumentHtml.sectionBounds(document, layout)
    val target = position?.let { DocumentHtml.locate(bounds, it) } ?: 0f
    return if (layout.mode.swiped) {
        // The page the place is on; the margin absorbs float error at page tops.
        val page = (target + 0.001f).toInt().coerceIn(0, maxOf(0, document.pages.size - 1))
        RestoreTarget.Screen(DocumentHtml.screenOfPage(page, layout.mode), screenCount)
    } else {
        RestoreTarget.Scroll(target, bounds.end)
    }
}

/** Where [position] is in [document], as laid out in [layout]. */
private fun progress(document: TypstDocument, layout: ViewLayout, position: ViewPosition): DocumentProgress {
    val pageCount = document.pages.size
    if (layout.mode.swiped) {
        val screens = DocumentHtml.screens(pageCount, layout.mode)
        val screen = position.screen.coerceIn(0, maxOf(0, screens.size - 1))
        val label = DocumentHtml.pagesLabel(screens.getOrNull(screen).orEmpty().filterNotNull(), pageCount)
        return DocumentProgress(screen.toFloat(), maxOf(0, screens.size - 1).toFloat(), label)
    }
    val fraction = if (position.maxScrollCssPx > 0) (position.scrollTopCssPx / position.maxScrollCssPx).coerceIn(0f, 1f) else 0f
    val label = DocumentHtml.pagesLabel(listOf(DocumentHtml.pageAt(document, layout, position.scrollTopCssPx)), pageCount)
    return DocumentProgress(fraction, 1f, label)
}

/**
 * Where the document WebView says its content is, though nothing is fetched from there: requests
 * for it are answered by the view itself (see DocumentWebView.show). A host reserved for this.
 */
private const val CONTENT_ORIGIN = "https://appassets.androidplatform.net/book"

/** Space kept between the toolbar and a section scrolled to, in CSS px. */
private const val SECTION_GAP_PX = 8f

/**
 * How long, and how often, to wait after new content is drawn for the WebView to have laid it all
 * out (a long book takes it a while), before restoring the reader's place in it: up to 10 s.
 */
private const val RESTORE_ATTEMPTS = 300
private const val RESTORE_RETRY_MS = 33L

/**
 * How much of the expected size the scroll range must reach for new content to count as laid
 * out, allowing for rounding.
 */
private const val LAID_OUT_SHARE = 0.99f

/**
 * How long, and how often, to check after restoring that the view stayed there: the WebView can
 * still move it (clamping it to a scroll range it hasn't updated yet, or re-snapping), and then
 * it's put back.
 */
private const val VERIFY_CHECKS = 10
private const val VERIFY_INTERVAL_MS = 50L

/**
 * How long after the reader last touched the view its scrolling counts as theirs (a fling goes on
 * after the finger lifts); other scrolling is the WebView's own, e.g. clamping or re-snapping.
 */
private const val USER_SCROLL_WINDOW_MS = 3000L

/**
 * Where to put the view once new content is shown: a scroll position, or a screen of pages. Each
 * also says how large the content is, so the view can tell when it's laid out.
 */
private sealed interface RestoreTarget {
    /** [cssPx] from the top of the first page, in pages [contentCssPx] tall in all. */
    class Scroll(val cssPx: Float, val contentCssPx: Float) : RestoreTarget

    /** Screen [index] of [count] screens of swiped pages (see [DocumentHtml.screens]). */
    class Screen(val index: Int, val count: Int) : RestoreTarget
}

private fun View.widthCssPx() = width / resources.displayMetrics.density

/** Whether the view is the size [layout] was made for, give or take the rounding to whole dp. */
private fun View.shows(layout: ViewLayout): Boolean =
    abs(layout.viewWidthDp - widthCssPx()) < SIZE_TOLERANCE_CSS_PX &&
        abs(layout.viewHeightDp - height / resources.displayMetrics.density) < SIZE_TOLERANCE_CSS_PX

/** More than the rounding of a layout to whole dp (see [ViewGeometry]), in CSS px. */
private const val SIZE_TOLERANCE_CSS_PX = 1.5f

/**
 * What a [DocumentWebView] shows: how far down it's scrolled and how tall it is, both in CSS px
 * at no zoom, whether it's at the end, which screen it's on when pages are swiped, and whether
 * new content is still [loading], in which case the position isn't the reader's.
 */
private class ViewPosition(
    val scrollTopCssPx: Float,
    /** How far down it can scroll, in CSS px at no zoom. */
    val maxScrollCssPx: Float,
    val viewportHeightCssPx: Float,
    val atEnd: Boolean,
    val screen: Int,
    val loading: Boolean,
    /** Whether the reader moved there (not [DocumentWebView.show], a jump or a page turn to a section). */
    val byUser: Boolean,
)

/**
 * A WebView locked down for untrusted content: no JavaScript, file, content or network access,
 * and links open outside the app. New content (a recompile at a new size, e.g. on rotation) is
 * shown at a place its caller works out, once the view has measured it (see [show]).
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class DocumentWebView(context: Context) : WebView(context) {
    private var shownHtml: String? = null
    var onScroll: (Int) -> Unit = {}
    var onTap: () -> Unit = {}
    var onPageTurn: () -> Unit = {}

    /** How many screens of swiped pages the content has; 0 when it's scrolled. */
    var screens = 0

    /**
     * Whether the screens run right to left (a book bound on the right): the first is then the
     * rightmost, and [screens] says where that is.
     */
    var rightToLeft = false

    /** Gets what's on screen after each scroll and once new content is shown. */
    var onPositionChange: (ViewPosition) -> Unit = {}

    /** Gets whether the content is shown, or hidden while it's out of date or being put in place. */
    var onShowingChange: (Boolean) -> Unit = {}

    /** Whether the content is laid out for a size the view no longer has, so it's hidden. */
    var stale = false
        set(value) {
            field = value
            updateShowing()
        }

    /** Whether new content is loading or being scrolled to the reader's place, so it's hidden. */
    private var settingUp = false
    private var showing = true

    private fun updateShowing() {
        val shown = !stale && !settingUp
        if (shown == showing) return
        showing = shown
        // Hidden rather than gone, so it still lays out and draws the content being set up.
        alpha = if (shown) 1f else 0f
        onShowingChange(shown)
    }

    /**
     * Where [show], [jumpTo] or [turnTo] scrolls to; reaching it isn't reported to [onScroll] or
     * [onPageTurn].
     */
    private var restoringTo: Int? = null
    private var restoringToX: Int? = null

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap()
            return false
        }
    })

    init {
        settings.apply {
            javaScriptEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            useWideViewPort = true // honor the page's viewport meta tag
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            textZoom = 100 // SVG text doesn't scale with it anyway; keep the layout as compiled
        }
        setBackgroundColor(Color.TRANSPARENT) // the HTML paints the background (see DocumentHtml)
        // The app's bottom bar shows the position instead.
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        webViewClient = PageServingClient()
    }

    /** When the reader last touched the view, in [SystemClock.uptimeMillis]. */
    private var lastTouchMs = Long.MIN_VALUE / 2

    private fun touchedRecently() = SystemClock.uptimeMillis() - lastTouchMs < USER_SCROLL_WINDOW_MS

    /** Whether the reader has touched the view since the current content started loading. */
    private fun touchedSinceShown() = lastTouchMs > shownAtMs

    override fun onTouchEvent(event: MotionEvent): Boolean {
        lastTouchMs = SystemClock.uptimeMillis()
        taps.onTouchEvent(event) // only watches; the WebView still handles every event
        return super.onTouchEvent(event)
    }

    /**
     * Counts [show]s (and [destroy]), so a restore for content that's since been replaced, or a
     * view that's gone, can tell.
     */
    private var loads = 0

    /** Whether the view has been destroyed, after which it mustn't be asked to do anything more. */
    private var destroyed = false

    override fun destroy() {
        // Restore steps still waiting (posted with delays) then find their load is over.
        loads++
        destroyed = true
        served = null
        super.destroy()
    }

    /**
     * The pages whose images the current content shows, and the [loads] count it was shown at,
     * which is part of their addresses (see [show]); read on the WebView's own threads.
     */
    @Volatile
    private var served: Pair<Int, List<TypstPage>>? = null
    private var shownPages: List<TypstPage>? = null

    /** Whether new content is loading, and the reader's place not yet restored in it. */
    private var loading = false

    /** When the current content started loading, in [SystemClock.uptimeMillis]. */
    private var shownAtMs = 0L

    /**
     * Shows [html], whose page images are those of [pages] (see [DocumentHtml]), then puts the
     * view where [restoreTo] says (asked once the content is drawn, so it can measure the view as
     * it is then).
     *
     * The HTML is given an address of its own for each load, under which [PageServingClient]
     * serves its page images from [pages]: they stay out of the HTML, which the WebView would
     * refuse whole beyond about 15 MB, and an image asked for late, by content since replaced,
     * can't be taken from the new pages.
     */
    fun show(html: String, pages: List<TypstPage>, restoreTo: () -> RestoreTarget) {
        if (destroyed || (html == shownHtml && pages === shownPages)) return
        val load = ++loads
        loading = true
        settingUp = true
        updateShowing()
        shownAtMs = SystemClock.uptimeMillis()
        shownHtml = html
        shownPages = pages
        served = load to pages
        loadDataWithBaseURL("$CONTENT_ORIGIN/$load/", html, "text/html", "utf-8", null)
        // Fires once the new content is drawn.
        postVisualStateCallback(0, object : VisualStateCallback() {
            override fun onComplete(requestId: Long) = restore(load, restoreTo, RESTORE_ATTEMPTS)
        })
    }

    /**
     * Restores the reader's place once the new content is laid out, all of it, which the view
     * learns a little after it's drawn (or later still for a long book, which it reads bit by
     * bit): until then its scroll range is the old content's, or partial, and a scroll beyond it
     * would be clamped (to the start, say). The content stays hidden meanwhile, and the reader
     * can't move to where it isn't laid out yet (with the slider, say) once it shows.
     */
    private fun restore(load: Int, restoreTo: () -> RestoreTarget, attemptsLeft: Int) {
        if (load != loads) return // other content has replaced it meanwhile
        val target = restoreTo()
        val laidOut = when (target) {
            is RestoreTarget.Scroll ->
                computeVerticalScrollRange() >= target.contentCssPx * resources.displayMetrics.density * LAID_OUT_SHARE
            is RestoreTarget.Screen ->
                width > 0 && computeHorizontalScrollRange() >= target.count * width * LAID_OUT_SHARE
        }
        if (!laidOut && attemptsLeft > 0) {
            postDelayed({ restore(load, restoreTo, attemptsLeft - 1) }, RESTORE_RETRY_MS)
            return
        }
        moveTo(target)
        // What's on screen is known now, for the position bar and the section being read, as the
        // view shows (a move to the start reports nothing by itself). Still loading, so it's not
        // taken for where the reader is.
        reportPosition(byUser = false)
        // Shown once a frame at the reader's place is ready, not the first one at the top.
        postVisualStateCallback(0, object : VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (load != loads) return
                settingUp = false
                updateShowing()
            }
        })
        verify(load, target, VERIFY_CHECKS)
    }

    /**
     * Puts the view back at [target] whenever the WebView has moved it since, until it stays put
     * or the reader takes over; only then does the reader's place follow the view again.
     */
    private fun verify(load: Int, target: RestoreTarget, checksLeft: Int) {
        if (load != loads) return
        if (!touchedSinceShown()) {
            val (x, y) = scrollFor(target)
            if (scrollX != x || scrollY != y) moveTo(target)
            if (checksLeft > 0) {
                postDelayed({ verify(load, target, checksLeft - 1) }, VERIFY_INTERVAL_MS)
                return
            }
        }
        loading = false
        reportOnceMeasured(load) // also if that didn't scroll
    }

    /**
     * Reports the position once the WebView has measured the content: a touch can end [verify]
     * before it has, and nothing else reports until the view scrolls.
     */
    private fun reportOnceMeasured(load: Int) {
        if (load != loads) return
        if (contentHeight == 0) {
            postDelayed({ reportOnceMeasured(load) }, RESTORE_RETRY_MS)
            return
        }
        reportPosition(byUser = false)
    }

    private fun moveTo(target: RestoreTarget) = when (target) {
        is RestoreTarget.Scroll -> jumpTo(target.cssPx)
        is RestoreTarget.Screen -> turnTo(target.index)
    }

    /** Where [target] puts the view, as scroll offsets in pixels. */
    private fun scrollFor(target: RestoreTarget): Pair<Int, Int> = when (target) {
        is RestoreTarget.Scroll -> 0 to scrollYFor(target.cssPx)
        is RestoreTarget.Screen -> scrollXFor(target.index) to 0
    }

    private fun reportPosition(byUser: Boolean) {
        if (contentHeight == 0) return
        // Allows for pinch zoom, which changes the pixels per CSS px.
        val pxPerCssPx = computeVerticalScrollRange().toFloat() / contentHeight
        val maxY = computeVerticalScrollRange() - computeVerticalScrollExtent()
        val leftToRight = if (width > 0) (scrollX.toFloat() / width).roundToInt() else 0
        val screen = if (rightToLeft) maxOf(0, screens - 1 - leftToRight) else leftToRight
        val atEnd = maxY > 0 && scrollY >= maxY - 1
        onPositionChange(ViewPosition(scrollY / pxPerCssPx, maxOf(0, maxY) / pxPerCssPx, height / pxPerCssPx, atEnd, screen, loading, byUser))
    }

    /** Scrolls to [cssPxBelowTop] CSS px from the top of the page, as far as the document allows. */
    fun jumpTo(cssPxBelowTop: Float) {
        if (destroyed || contentHeight == 0) return
        val y = scrollYFor(cssPxBelowTop)
        if (y != scrollY) restoringTo = y
        scrollTo(0, y)
    }

    private fun scrollYFor(cssPxBelowTop: Float): Int {
        if (contentHeight == 0) return 0
        // Allows for pinch zoom, which changes the pixels per CSS px.
        val pxPerCssPx = computeVerticalScrollRange().toFloat() / contentHeight
        val maxY = (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)
        return (cssPxBelowTop * pxPerCssPx).roundToInt().coerceIn(0, maxY)
    }

    /** Shows [screen] of swiped pages (see [DocumentHtml.screens]), or the nearest one there is. */
    /** Turns to [screen] for the reader, as if they had swiped there (see [DocumentProgress]). */
    fun slideToScreen(screen: Int) {
        if (destroyed) return
        lastTouchMs = SystemClock.uptimeMillis()
        scrollTo(scrollXFor(screen), 0)
    }

    /** Scrolls [fraction] of the way down for the reader, as if they had scrolled there. */
    fun slideToFraction(fraction: Float) {
        if (destroyed) return
        lastTouchMs = SystemClock.uptimeMillis()
        val maxY = (computeVerticalScrollRange() - computeVerticalScrollExtent()).coerceAtLeast(0)
        scrollTo(0, (fraction.coerceIn(0f, 1f) * maxY).roundToInt())
    }

    fun turnTo(screen: Int) {
        if (destroyed) return
        val x = scrollXFor(screen)
        if (x != scrollX) restoringToX = x
        scrollTo(x, 0)
    }

    private fun scrollXFor(screen: Int): Int {
        val maxX = (computeHorizontalScrollRange() - width).coerceAtLeast(0)
        val fromLeft = if (rightToLeft) screens - 1 - screen else screen
        return (fromLeft * width).coerceIn(0, maxX)
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        var moved = false
        if (l == restoringToX) {
            restoringToX = null
        } else if (l != oldl) {
            onPageTurn()
            moved = true
        }
        if (t == restoringTo) {
            restoringTo = null
        } else if (t != oldt) {
            onScroll(t - oldt)
            moved = true
        }
        // A touch before the content was replaced (e.g. a swipe just before rotating) isn't one.
        reportPosition(byUser = moved && touchedRecently() && touchedSinceShown())
    }

    /**
     * Serves the page images of the content shown (see [show]) and nothing else: any other
     * request, to the network or anywhere, gets an empty "not found". Links open outside the app.
     */
    private inner class PageServingClient : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // The HTML itself, which the WebView passes along as a data: URL of its own (see
            // show); no other page is ever navigated to (see shouldOverrideUrlLoading).
            if (request.isForMainFrame) return null
            val url = request.url.toString()
            val (load, pages) = served ?: return notFound()
            val path = url.removePrefix("$CONTENT_ORIGIN/$load/").takeIf { it != url } ?: return notFound()
            val page = DocumentHtml.pageIndexOf(path)?.let(pages::getOrNull) ?: return notFound()
            return WebResourceResponse("image/svg+xml", "utf-8", ByteArrayInputStream(page.svg.toByteArray()))
        }

        private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            if (uri.scheme in setOf("http", "https", "mailto", "tel")) {
                try {
                    view.context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: ActivityNotFoundException) {
                    // Nothing on the device handles it; ignore the tap.
                }
            }
            return true // never navigate away from the document
        }
    }
}
