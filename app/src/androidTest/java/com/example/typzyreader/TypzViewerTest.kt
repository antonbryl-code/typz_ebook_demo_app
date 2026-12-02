package com.example.typzyreader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isNotDisplayed
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class TypzViewerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun resetSettings() {
        context.getSharedPreferences(ReaderSettings.FILE_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(RecentFiles.FILE_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, RecentFiles.COVER_DIR).deleteRecursively()
    }

    /**
     * Keeps the screen on while the test's window shows, as a reader would by touching it: the
     * tests take longer than a short screen timeout, and they fail once the screen goes off.
     */
    @Before
    fun keepScreenOn() {
        compose.activityRule.scenario.onActivity { it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    /** How a one-page document describes itself laid out in a view [dp] wide. */
    private fun laidOut(dp: Int): String {
        val metrics = context.resources.displayMetrics
        val dpi = ViewGeometry.physicalDpi(metrics.xdpi, metrics.densityDpi)
        val widthPt = dp * ViewGeometry.ptPerCssPx(metrics.density, dpi)
        return "1 page laid out for a ${"%.2f".format(widthPt)}pt wide view: "
    }

    /**
     * Writes a .typz whose manifest has [tool] in its `[tool.typz-ebook]` section, or no such
     * section if [tool] is null. Its pages are the size the reader asks for, as the format
     * requires, unless [mainTyp] reads `ebook-page-width` and sets the size itself.
     */
    private fun writeTypz(
        mainTyp: String = """
            #set page(width: eval(sys.inputs.at("ebook-page-width")), height: eval(sys.inputs.at("ebook-page-height")))
            Hello
        """.trimIndent(),
        tool: String? = "",
        name: String = "viewer-test.typz",
        extraFiles: Map<String, ByteArray> = emptyMap(),
    ): File {
        val manifest = "[project]\nentrypoint = \"main.typ\"\n" +
            tool?.let { "[tool.typz-ebook]\n$it" }.orEmpty()
        val source = if ("ebook-page-width" in mainTyp) mainTyp else "$PAGE_SETUP\n$mainTyp"
        val files = mapOf(
            "typst.toml" to manifest.toByteArray(),
            "main.typ" to source.toByteArray(),
        ) + extraFiles
        val file = File(context.cacheDir, name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, data) in files) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return file
    }

    /** What [showViewer] shows: a new viewer opening this file, or the start view if null. */
    private var viewerUri by mutableStateOf<Uri?>(null)

    /** Shows a viewer of [viewerUri], anew each time that changes, like starting the app again. */
    private fun showViewer() {
        compose.setContent {
            key(viewerUri) {
                Box(Modifier.width(400.dp)) { TypzViewer(initialUri = viewerUri) }
            }
        }
    }

    /** Has [showViewer] show [file] until it's laid out and recorded as the most recent file. */
    private fun open(file: File) {
        val uri = Uri.fromFile(file)
        compose.runOnIdle { viewerUri = uri }
        waitForDocument("1 page laid out")
        compose.waitUntil(timeoutMillis = 5_000) { RecentFiles(context).files.firstOrNull()?.uri == uri.toString() }
    }

    /** Has [showViewer] show the start view, as when the app starts with no file. */
    private fun showStartView() {
        compose.runOnIdle { viewerUri = null }
    }

    /**
     * Shows the toolbar and the position bar, which start hidden over a document, with a tap on
     * it (unless they're shown already, as a tap would hide them).
     */
    private fun showBars() {
        if (compose.onNodeWithContentDescription("Book contents").isDisplayed()) return
        compose.onNodeWithContentDescription("Typst document").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Book contents").isDisplayed() }
    }

    /** Waits until the document view describes its state as containing [text]. */
    private fun waitForDocument(text: String) {
        val matcher = SemanticsMatcher("document state contains \"$text\"") { node ->
            node.config.getOrNull(SemanticsProperties.StateDescription)?.contains(text) == true
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Opens a .typz whose manifest has [tool] as its `[tool.typz-ebook]` section (none if null)
     * and expects a dialog with [message] and no document behind it.
     */
    private fun assertRefused(tool: String?, message: String) {
        val uri = Uri.fromFile(writeTypz(tool = tool))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Can't open this file").assertExists()
        compose.onNodeWithText("Open a .typz file to view it.").assertExists()
        compose.onNodeWithContentDescription("Typst document").assertDoesNotExist()

        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.onNodeWithText("Open a .typz file to view it.").assertExists()
    }

    @Test
    fun opensBooksWithPagesSizedForTheView() {
        val mainTyp = """
            #set page(width: eval(sys.inputs.at("ebook-page-width")), height: eval(sys.inputs.at("ebook-page-height")))
            = One
            #pagebreak()
            = Two
        """.trimIndent()
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        compose.setContent {
            // Taller than 1.25 times its width: one page at a time, as large as the view.
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("2 pages laid out")
        compose.onNodeWithText("Can't open this file").assertDoesNotExist()
        // The toolbar starts hidden, so it doesn't cover the first page.
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Book contents").isNotDisplayed() }

        // A page as wide as the view (system bars may take some of its height, so that's not checked).
        val metrics = context.resources.displayMetrics
        val dpi = ViewGeometry.physicalDpi(metrics.xdpi, metrics.densityDpi)
        val widthPt = 400 * ViewGeometry.ptPerCssPx(metrics.density, dpi)
        waitForDocument(": %.0f × ".format(widthPt))
    }

    @Test
    fun keepsTheReadersPlaceWhenTheViewTurns() {
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(500)" }
        val mainTyp = """
            #set page(
              width: eval(sys.inputs.at("ebook-page-width")),
              height: eval(sys.inputs.at("ebook-page-height")),
              margin: 12pt,
            )
        """.trimIndent() + "\n" + chapters
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        var portrait by mutableStateOf(true)
        compose.setContent {
            // Like a phone turning: one page at a time upright, pages scrolled sideways.
            val size = if (portrait) Modifier.width(400.dp).height(700.dp) else Modifier.width(700.dp).height(400.dp)
            Box(size) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        val portraitWidth = compose.onNodeWithContentDescription("Typst document").fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription].substringBefore("pt wide")

        // Show the toolbar with a tap, and jump to Chapter 3.
        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithText("Chapter 3").performClick()
        waitForDocument("; reading Chapter 3")

        portrait = false
        compose.waitUntil(timeoutMillis = 15_000) {
            val state = compose.onNodeWithContentDescription("Typst document").fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription]
            !state.startsWith(portraitWidth) && state.endsWith("; reading Chapter 3")
        }

        portrait = true
        compose.waitUntil(timeoutMillis = 15_000) {
            val state = compose.onNodeWithContentDescription("Typst document").fetchSemanticsNode()
                .config[SemanticsProperties.StateDescription]
            state.startsWith(portraitWidth) && state.endsWith("; reading Chapter 3")
        }
    }

    /** The page and page count the bottom bar shows, e.g. 3 to 12 for "Page 3 of 12". */
    private fun shownPage(): Pair<Int, Int>? {
        val texts = compose.onAllNodesWithText("Page ", substring = true).fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        val match = texts.firstNotNullOfOrNull { Regex("""^Page (\d+) of (\d+)$""").find(it) } ?: return null
        return match.groupValues[1].toInt() to match.groupValues[2].toInt()
    }

    @Test
    fun keepsTheReadersPlaceInAChapterWhenTheTextSizeChanges() {
        // Paged halfway into a long book, as a reader would (not by jumping to a chapter), the
        // reader stays about halfway through it at a smaller and a larger text size.
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(1500)" }
        val uri = Uri.fromFile(writeTypz(mainTyp = BASE_FONT_SIZE_SETUP + "\n" + chapters))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        showBars()
        compose.waitUntil(timeoutMillis = 5_000) { shownPage() != null }
        val pageCount = shownPage()!!.second
        val page = pageCount * 5 / 8 // well into Chapter 3
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it((page - 1).toFloat())
        }
        compose.waitUntil(timeoutMillis = 5_000) { shownPage()?.first == page }
        waitForDocument("; reading Chapter 3")
        val state = compose.onNodeWithContentDescription("Typst document").fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
        val before = page.toFloat() / pageCount

        for (textSize in listOf(1f, 8f)) {
            showBars()
            compose.onNodeWithContentDescription("Menu").performClick()
            compose.onNodeWithText("Settings").performClick()
            compose.onNodeWithContentDescription("Text size for page turning mode").performSemanticsAction(SemanticsActions.SetProgress) { it(textSize) }
            compose.onNodeWithText("Close").performClick()
            // Recompiled, on another number of pages.
            compose.waitUntil(timeoutMillis = 30_000) {
                val shown = shownPage()
                shown != null && shown.second != pageCount &&
                    compose.onAllNodesWithContentDescription("Laying out document").fetchSemanticsNodes().isEmpty()
            }
            waitForDocument("; reading Chapter 3")
            val (newPage, newCount) = shownPage()!!
            val after = newPage.toFloat() / newCount
            assertTrue("$state: page $page of $pageCount became $newPage of $newCount", abs(after - before) < 0.05f)
        }
    }

    @Test
    fun keepsTheReadersPlaceThroughQuickTextSizeChanges() {
        // The text size changed again and again, as dragging the slider does: each new layout
        // replaces the last before it's been put at the reader's place, and the place survives.
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(1500)" }
        val uri = Uri.fromFile(writeTypz(mainTyp = BASE_FONT_SIZE_SETUP + "\n" + chapters))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        showBars()
        compose.waitUntil(timeoutMillis = 5_000) { shownPage() != null }
        val pageCount = shownPage()!!.second
        val page = pageCount * 5 / 8 // well into Chapter 3
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it((page - 1).toFloat())
        }
        compose.waitUntil(timeoutMillis = 5_000) { shownPage()?.first == page }
        waitForDocument("; reading Chapter 3")
        val before = page.toFloat() / pageCount

        showBars()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Settings").performClick()
        val slider = compose.onNodeWithContentDescription("Text size for page turning mode")
        for (textSize in listOf(3f, 5f, 1f, 7f, 4f, 6f)) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(textSize) }
            // Long enough for some to be compiled and start being shown, not to settle.
            Thread.sleep(150)
        }
        compose.onNodeWithText("Close").performClick()
        compose.waitUntil(timeoutMillis = 30_000) {
            val shown = shownPage()
            shown != null && shown.second != pageCount &&
                compose.onAllNodesWithContentDescription("Laying out document").fetchSemanticsNodes().isEmpty()
        }
        waitForDocument("; reading Chapter 3")
        val (newPage, newCount) = shownPage()!!
        assertTrue("page $page of $pageCount became $newPage of $newCount", abs(newPage.toFloat() / newCount - before) < 0.05f)
        assertEquals(ReadingOptions.baseFontSizeFor(6), ReaderSettings(context).baseFontSizePt)
    }

    @Test
    fun keepsTheReadersPlaceWhenTheTextSizeChanges() {
        // A four-chapter book: jump to Chapter 3, change the text size in the settings, and the
        // reader is still in Chapter 3, now on more pages.
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(500)" }
        val setup = """#set page(width: eval(sys.inputs.at("ebook-page-width")), height: eval(sys.inputs.at("ebook-page-height")), margin: 12pt)""" +
            "\n" + BASE_FONT_SIZE_SETUP
        val uri = Uri.fromFile(writeTypz(mainTyp = setup + "\n" + chapters))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        fun state() = compose.onNodeWithContentDescription("Typst document").fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
        val before = state().substringBefore("pt wide")

        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithText("Chapter 3").performClick()
        waitForDocument("; reading Chapter 3")

        showBars()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Settings").performClick()
        compose.onNodeWithContentDescription("Text size for page turning mode").performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
        compose.onNodeWithText("Close").performClick()

        compose.waitUntil(timeoutMillis = 20_000) {
            val state = state()
            !state.startsWith(before) && state.endsWith("; reading Chapter 3")
        }
    }

    /** The color drawn at the middle of the test's own window (not the rest of the screen). */
    private fun middleColor(): Int {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        compose.activityRule.scenario.onActivity { activity ->
            val view = activity.window.decorView
            val middle = Rect(view.width / 2, view.height / 2, view.width / 2 + 1, view.height / 2 + 1)
            PixelCopy.request(activity.window, middle, bitmap, { done.countDown() }, Handler(Looper.getMainLooper()))
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        return bitmap.getPixel(0, 0)
    }

    /** Waits until the middle of the window shows the red of the test books' pages. */
    private fun waitForRedPage() {
        compose.waitUntil(timeoutMillis = 10_000) {
            val color = middleColor()
            Color.red(color) > 200 && Color.green(color) < 60 && Color.blue(color) < 60
        }
    }

    @Test
    fun drawsThePageImagesTheViewServes() {
        // The pages' images come to the WebView from the app, not in its HTML; without them, the
        // white behind each page would show instead of its red.
        val uri = Uri.fromFile(writeTypz(mainTyp = "#set page(fill: rgb(255, 0, 0))\nHello"))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument(laidOut(400))
        waitForRedPage()
    }

    @Test
    fun showsBooksTooLargeForTheWebViewToTakeWhole() {
        // 160 full pages, whose images together are well beyond the 15 MB or so of HTML a WebView
        // shows at all: served apart, the book still shows, and pages to its end.
        val mainTyp = "#set page(fill: rgb(255, 0, 0))\n" +
            (1..160).joinToString("\n") { "#lorem(60)\n#pagebreak(weak: true)" }
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodes(SemanticsMatcher("laid out") { node ->
                node.config.getOrNull(SemanticsProperties.StateDescription)?.contains("pages laid out") == true
            }).fetchSemanticsNodes().isNotEmpty()
        }
        // Shown once it's all laid out.
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodesWithContentDescription("Laying out document").fetchSemanticsNodes().isEmpty()
        }
        showBars()
        compose.waitUntil(timeoutMillis = 10_000) { shownPage() != null }
        val pageCount = shownPage()!!.second
        assertTrue("$pageCount pages", pageCount >= 160)
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it((pageCount - 3).toFloat())
        }
        compose.waitUntil(timeoutMillis = 10_000) { shownPage()?.first == pageCount - 2 }
        waitForRedPage()
    }

    @Test
    fun turnsBookPagesWithTheBottomSlider() {
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(300)" }
        val mainTyp = """
            #set page(
              width: eval(sys.inputs.at("ebook-page-width")),
              height: eval(sys.inputs.at("ebook-page-height")),
              margin: 12pt,
            )
        """.trimIndent() + "\n" + chapters
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        // Hidden with the toolbar; a tap shows both.
        showBars()
        compose.onNodeWithText("Page 1 of", substring = true).assertIsDisplayed()

        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it(2f)
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Page 3 of", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun refusesManifestsWithoutTheTypzEbookSection() {
        assertRefused(null, "No [tool.typz-ebook] section in typst.toml")
    }

    @Test
    fun refusesInvalidManifestSettings() {
        assertRefused("binding = \"top\"\n", "binding in typst.toml must be \"left\" or \"right\", not \"top\"")
    }

    @Test
    fun bookPanelShowsCoverTitleAndSections() {
        val mainTyp = "#set document(title: \"My Book\")\n= Chapter One\n== Part\n= Chapter Two"
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.onNodeWithText("MY BOOK").assertIsNotDisplayed()

        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithContentDescription("Book cover").assertIsDisplayed()
        compose.onNodeWithText("MY BOOK").assertIsDisplayed()
        compose.onNodeWithText("Chapter One").assertIsDisplayed()
        compose.onNodeWithText("Chapter Two").assertIsDisplayed()
        compose.onNodeWithText("Part").assertDoesNotExist()
    }

    @Test
    fun tappingASectionClosesThePanel() {
        val uri = Uri.fromFile(writeTypz(mainTyp = "= Chapter One\n#pagebreak()\n= Chapter Two"))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("2 pages laid out")
        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithText("Chapter Two").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Chapter Two").assertIsNotDisplayed()
    }

    @Test
    fun highlightsTheSectionBeingRead() {
        val mainTyp = """
            #set page(width: eval(sys.inputs.at("ebook-page-width")), height: eval(sys.inputs.at("ebook-page-height")))
            = Chapter One
            #lorem(600)
            = Chapter Two
            #lorem(600)
        """.trimIndent()
        val uri = Uri.fromFile(writeTypz(mainTyp = mainTyp))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("pages laid out")
        showBars() // straight away: a tap while the document is still being set up mustn't lose its place
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Chapter One") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Chapter Two").assertIsNotSelected().performClick()

        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText("Chapter Two") and isSelected()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Chapter One").assertIsNotSelected()
    }

    @Test
    fun bookPanelFallsBackToFileName() {
        val uri = Uri.fromFile(writeTypz())
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        showBars()
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithText("VIEWER-TEST.TYPZ").assertIsDisplayed()
    }

    @Test
    fun recompilesWhenWidthChanges() {
        val uri = Uri.fromFile(writeTypz())
        var width by mutableStateOf(400.dp)
        compose.setContent {
            Box(Modifier.width(width)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument(laidOut(400))

        width = 320.dp
        waitForDocument(laidOut(320))
    }

    /** A book whose only section is named after the inputs the reader gave it. */
    private fun writeInputsBook(): File = writeTypz(
        mainTyp = "= #sys.inputs.at(\"ebook-base-font-size\") #sys.inputs.at(\"ebook-color-mode\") " +
            "#sys.inputs.at(\"ebook-layout\") #sys.inputs.at(\"ebook-skip-optional-ornaments\")",
    )

    private fun openSettings() {
        showBars()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Settings").performClick()
    }

    @Test
    fun appliesAndRemembersTextSize() {
        val uri = Uri.fromFile(writeInputsBook())
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        // The test phone starts at text size 2, 8pt.
        waitForDocument("; reading 8pt full-color one-page false")
        // The text size leaves the page size as it was.
        waitForDocument(laidOut(400))

        openSettings()
        compose.onNodeWithText("Page turning mode: 2").assertExists()
        compose.onNodeWithContentDescription("Text size for page turning mode").performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
        compose.onNodeWithText("Page turning mode: 7").assertExists()
        waitForDocument("; reading 13pt full-color one-page false")
        waitForDocument(laidOut(400))
        assertEquals(13, ReaderSettings(context).baseFontSizePt)
    }

    @Test
    fun startsAtTheRememberedSettings() {
        ReaderSettings(context).baseFontSizePt = 12
        val uri = Uri.fromFile(writeInputsBook())
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading 12pt full-color one-page false")
    }

    /** Whether the "In use" mark in the settings is on the same line as [label]. */
    private fun inUseBy(label: String): Boolean {
        val mark = compose.onAllNodesWithText("In use").fetchSemanticsNodes().singleOrNull() ?: return false
        val line = compose.onNodeWithText(label).fetchSemanticsNode()
        return abs(mark.boundsInRoot.center.y - line.boundsInRoot.center.y) < 4f
    }

    @Test
    fun keepsATextSizeForTurnedAndForScrolledPages() {
        val uri = Uri.fromFile(writeInputsBook())
        var portrait by mutableStateOf(true)
        compose.setContent {
            // Upright, pages turned; on its side (6 cm tall), pages scrolled.
            val size = if (portrait) Modifier.width(400.dp).height(700.dp) else Modifier.width(700.dp).height(400.dp)
            Box(size) { TypzViewer(initialUri = uri) }
        }
        // Turned at text size 2 (8pt), as phones start; scrolled at 4 (10pt), on any device.
        waitForDocument("; reading 8pt full-color one-page false")
        openSettings()
        compose.onNodeWithText("Page turning mode: 2").assertExists()
        compose.onNodeWithText("Vertical scrolling mode: 4").assertExists()
        assertTrue(inUseBy("Page turning mode: 2"))
        compose.onNodeWithText("Close").performClick()

        compose.runOnIdle { portrait = false }
        waitForDocument("; reading 10pt full-color one-page false")
        openSettings()
        assertTrue(inUseBy("Vertical scrolling mode: 4"))
        compose.onNodeWithContentDescription("Text size for vertical scrolling mode").performSemanticsAction(SemanticsActions.SetProgress) { it(6f) }
        compose.onNodeWithText("Vertical scrolling mode: 6").assertExists()
        waitForDocument("; reading 12pt full-color one-page false")
        compose.onNodeWithText("Close").performClick()

        // Back upright, at its own size still; both remembered.
        compose.runOnIdle { portrait = true }
        waitForDocument("; reading 8pt full-color one-page false")
        assertEquals(8, ReaderSettings(context).baseFontSizePt)
        assertEquals(12, ReaderSettings(context).scrolledBaseFontSizePt)
    }

    @Test
    fun showsDocumentsWithPagesOfAnotherSizeAsAnError() {
        val uri = Uri.fromFile(writeTypz(mainTyp = "// ebook-page-width is ignored here\n#set page(width: 100pt, height: 150pt)\nHello"))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("Page 1 is 100.00 × 150.00 pt, but every page must be", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Typst document").assertDoesNotExist()
    }

    @Test
    fun turnsThePagesOfBooksBoundOnTheRightFromRightToLeft() {
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(300)" }
        val uri = Uri.fromFile(writeTypz(mainTyp = chapters, tool = "binding = \"right\"\n"))
        compose.setContent {
            Box(Modifier.width(400.dp).height(700.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("; reading Chapter 1")
        showBars()
        compose.onNodeWithText("Page 1 of", substring = true).assertIsDisplayed()

        // The slider still goes by pages, and the view follows it to them and back.
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it(2f)
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText("Page 3 of", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("Book contents").performClick()
        compose.onNodeWithText("Chapter 3").performClick()
        waitForDocument("; reading Chapter 3")
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it(0f)
        }
        waitForDocument("; reading Chapter 1")
    }

    @Test
    fun showsTypstErrorsInPlaceOfTheDocument() {
        val uri = Uri.fromFile(writeTypz(mainTyp = "= Title\n\n#undefined-function()"))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        // Line 4: writeTypz puts the page setup above it.
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("main.typ:4:2: unknown variable", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Typst errors:", substring = true).assertExists()
    }

    @Test
    fun promptsToOpenFileWhenNoneIsOpen() {
        compose.setContent { TypzViewer(initialUri = null) }
        compose.onNodeWithText("Open file").assertExists()
        compose.onNodeWithContentDescription("Menu").assertDoesNotExist() // no toolbar
    }

    @Test
    fun showsFileNameAndMenuInToolbar() {
        val uri = Uri.fromFile(writeTypz())
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.onNodeWithText("viewer-test.typz").assertExists()
        compose.onNodeWithContentDescription("Menu").assertExists()
        compose.onNodeWithText("Open file").assertDoesNotExist() // the prompt is gone
        compose.onNodeWithContentDescription("Show warnings").assertDoesNotExist()
    }

    @Test
    fun documentsStartWithTheBarsHiddenAndATapTogglesThem() {
        val uri = Uri.fromFile(writeTypz())
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Book contents").isNotDisplayed() }
        compose.onNodeWithContentDescription("Typst document").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Book contents").isDisplayed() }
        // The position bar too, once the document is in place.
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Position in document").isDisplayed() }
        compose.onNodeWithContentDescription("Typst document").performClick()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onNodeWithContentDescription("Book contents").isNotDisplayed() }
    }

    @Test
    fun menuOffersOpenFileAndOpensSettings() {
        val uri = Uri.fromFile(writeTypz())
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.onNodeWithText("Open File").assertDoesNotExist()

        showBars()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("Open File").assertExists()
        compose.onNodeWithText("Settings").performClick()

        compose.onNodeWithText("Open File").assertDoesNotExist() // the menu closed
        compose.onNodeWithText("Settings").assertExists() // now the dialog's title
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithText("Settings").assertDoesNotExist()
    }

    @Test
    fun prefersDocumentTitleToFileName() {
        val uri = Uri.fromFile(writeTypz(mainTyp = "#set document(title: \"My Book\")\nHello"))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.onNodeWithText("My Book").assertExists()
        compose.onNodeWithText("viewer-test.typz").assertDoesNotExist()
    }

    @Test
    fun showsWarningsOnRequest() {
        val uri = Uri.fromFile(writeTypz(mainTyp = "#set text(font: \"No Such Font\")\nHello"))
        compose.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument("1 page laid out")
        compose.onNodeWithText("unknown font family", substring = true).assertDoesNotExist()
        showBars()
        compose.onNodeWithContentDescription("Show warnings").performClick()
        compose.onNodeWithText("unknown font family: no such font", substring = true).assertExists()
    }

    @Test
    fun reopensRecentBooksWhereTheReaderWas() {
        // Read into a book, and the start view shows how far; opened from there, it's at that page.
        val chapters = (1..4).joinToString("\n") { "#pagebreak(weak: true)\n= Chapter $it\n#lorem(600)" }
        val book = writeTypz(mainTyp = chapters, name = "recent-place.typz")
        showViewer()
        compose.runOnIdle { viewerUri = Uri.fromFile(book) }
        waitForDocument("; reading Chapter 1")
        showBars()
        compose.waitUntil(timeoutMillis = 5_000) { shownPage() != null }
        val pageCount = shownPage()!!.second
        val page = pageCount * 2 / 3
        compose.onNodeWithContentDescription("Position in document").performSemanticsAction(SemanticsActions.SetProgress) {
            it((page - 1).toFloat())
        }
        compose.waitUntil(timeoutMillis = 5_000) { shownPage()?.first == page }
        // As the position bar has it: page 1 is 0%, the last page 100%.
        val percent = (page - 1) * 100 / (pageCount - 1)
        compose.waitUntil(timeoutMillis = 5_000) { RecentFiles(context).files.firstOrNull()?.percent == percent }

        showStartView()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("$percent%").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("recent-place.typz").performClick()
        waitForDocument("pages laid out")
        showBars()
        compose.waitUntil(timeoutMillis = 10_000) { shownPage() == page to pageCount }
    }

    @Test
    fun startViewListsTheThreeMostRecentFiles() {
        val cover = ByteArrayOutputStream().also {
            Bitmap.createBitmap(20, 28, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        showViewer()
        val first = writeTypz(name = "recent-1.typz")
        open(first)
        val second = writeTypz(
            mainTyp = "#set document(title: \"Second Book\")\nHello",
            tool = "cover-image = \"cover.png\"\n",
            name = "recent-2.typz",
            extraFiles = mapOf("cover.png" to cover),
        )
        open(second)
        val third = writeTypz(name = "recent-3.typz")
        open(third)
        val fourth = writeTypz(name = "recent-4.typz")
        open(fourth)

        showStartView()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("Recent").fetchSemanticsNodes().isNotEmpty() }
        // Newest first, under the document's own title if it has one, above where the file is.
        compose.onNodeWithText("recent-4.typz").assertIsDisplayed()
        compose.onNodeWithText(fourth.path).assertIsDisplayed()
        compose.onNodeWithText("recent-3.typz").assertIsDisplayed()
        compose.onNodeWithText("Second Book").assertIsDisplayed()
        compose.onNodeWithText(second.path).assertIsDisplayed()
        compose.onNodeWithText("recent-1.typz").assertDoesNotExist()
        assertEquals(listOf(fourth, third, second).map { Uri.fromFile(it).toString() }, RecentFiles(context).files.map { it.uri })
        assertTrue(RecentFiles(context).files.last().cover!!.isFile)
        assertEquals(null, RecentFiles(context).files.first().cover)

        compose.onNodeWithText("Second Book").performClick()
        waitForDocument("1 page laid out")
        compose.onNodeWithText("Open file").assertDoesNotExist()
    }

    @Test
    fun startViewForgetsRecentFilesThatAreGone() {
        showViewer()
        val kept = writeTypz(name = "recent-kept.typz")
        open(kept)
        val gone = writeTypz(name = "recent-gone.typz")
        open(gone)
        gone.delete()

        showStartView()
        compose.waitUntil(timeoutMillis = 5_000) { compose.onAllNodesWithText("recent-kept.typz").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("recent-gone.typz").assertDoesNotExist()
        assertEquals(listOf(Uri.fromFile(kept).toString()), RecentFiles(context).files.map { it.uri })
    }

    @Test
    fun menuListsRecentFilesByName() {
        showViewer()
        val first = writeTypz(mainTyp = "#set document(title: \"First Book\")\nHello", name = "recent-first.typz")
        open(first)
        open(writeTypz(mainTyp = "#set document(title: \"Second Book\")\nHello", name = "recent-second.typz"))

        showBars()
        compose.onNodeWithContentDescription("Menu").performClick()
        compose.onNodeWithText("recent-second.typz").assertIsDisplayed()
        compose.onNodeWithText(first.path).assertDoesNotExist() // names only
        compose.onNodeWithText("recent-first.typz").performClick()
        compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodesWithText("First Book").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("recent-second.typz").assertDoesNotExist() // the menu closed
    }

    @Test
    fun reopensDocumentAfterStateRestoration() {
        val uri = Uri.fromFile(writeTypz())
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            Box(Modifier.width(400.dp)) { TypzViewer(initialUri = uri) }
        }
        waitForDocument(laidOut(400))

        // Like an activity recreation: remembered state (and the open bundle) is gone, saved
        // state comes back, and the viewer must reopen and recompile the document.
        restoration.emulateSavedInstanceStateRestore()
        waitForDocument(laidOut(400))
    }

    private companion object {
        /** Sets every page to the size the reader asks for. */
        const val PAGE_SETUP =
            """#set page(width: eval(sys.inputs.at("ebook-page-width")), height: eval(sys.inputs.at("ebook-page-height")))"""

        /** Sets the body text to the size the reader asks for. */
        const val BASE_FONT_SIZE_SETUP = """#set text(size: eval(sys.inputs.at("ebook-base-font-size")))"""
    }
}
