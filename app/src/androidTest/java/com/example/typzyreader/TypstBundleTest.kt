package com.example.typzyreader

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class TypstBundleTest {
    private val contents = TypzContents(
        entrypoint = "src/main.typ",
        files = mapOf(
            "typst.toml" to "[project]\nentrypoint = \"src/main.typ\"\n".toByteArray(),
            "src/main.typ" to "= Hello".toByteArray(),
            "img/logo.png" to ByteArray(1234),
        ),
    )

    @Test
    fun copiesFilesToNative() {
        TypstBundle.open(contents).use { bundle ->
            assertEquals("src/main.typ", bundle.entrypoint)
            assertEquals(3, bundle.fileCount)
            assertEquals(7L, bundle.fileSize("src/main.typ"))
            assertEquals(1234L, bundle.fileSize("img/logo.png"))
            assertEquals(-1L, bundle.fileSize("missing.typ"))
        }
    }

    @Test
    fun handlesManyFiles() {
        // More files than Android's 512 local JNI references per native frame.
        val files = (0 until 2000).associate { "f$it.typ" to ByteArray(it) }
        TypstBundle.open(TypzContents("f1.typ", files)).use { bundle ->
            assertEquals(2000, bundle.fileCount)
            assertEquals(1999L, bundle.fileSize("f1999.typ"))
        }
    }

    private fun open(vararg files: Pair<String, String>): TypstBundle {
        val map = files.associate { (path, text) -> path to text.toByteArray() }
        return TypstBundle.open(TypzContents(files.first().first, map))
    }

    private fun compileDocument(vararg files: Pair<String, String>): TypstDocument =
        open(*files).use { it.compile(WIDTH, HEIGHT) }

    private fun compile(vararg files: Pair<String, String>): List<TypstPage> =
        compileDocument(*files).pages

    /** Typst code that fails compilation unless the text area is [width] minus both margins. */
    private fun assertTextWidth(width: Float = WIDTH) =
        "#context layout(size => assert(calc.abs((size.width - ${width - 2 * MARGIN}pt) / 1pt) < 0.01, " +
            "message: \"text width \" + repr(size.width)))"

    /** Every page is [WIDTH] by [HEIGHT], as offered. */
    private fun assertFitsTheView(pages: List<TypstPage>) {
        for (page in pages) {
            assertEquals(WIDTH, page.widthPt, 0.01f)
            assertEquals(HEIGHT, page.heightPt, 0.01f)
        }
    }

    /** A document that opts into reflowing, with its template in a separate file. */
    private fun reflowable(body: String) = arrayOf(
        "main.typ" to "#import \"template.typ\": conf\n#show: conf\n$body",
        "template.typ" to """
            #let conf(doc, paper: "a4", margin: 2.5cm) = {
              let width = sys.inputs.at("ebook-page-width", default: none)
              if width == none {
                set page(paper: paper, margin: margin)
                doc
              } else {
                let height = eval(sys.inputs.at("ebook-page-height"))
                set page(width: eval(width), height: height, margin: ${MARGIN}pt)
                doc
              }
            }
        """.trimIndent(),
    )

    @Test
    fun passesTheSpecifiedInputs() {
        val text = """
            #assert.eq(sys.inputs.at("ebook-page-width"), "300.5pt")
            #assert.eq(sys.inputs.at("ebook-page-height"), "420.5pt")
            #assert.eq(sys.inputs.at("ebook-base-font-size"), "10pt")
            #assert.eq(sys.inputs.at("ebook-color-mode"), "full-color")
            #assert.eq(sys.inputs.at("ebook-layout"), "one-page")
            #assert.eq(sys.inputs.at("ebook-skip-optional-ornaments"), "false")
            #assert.eq(sys.inputs.keys().len(), 6)
        """.trimIndent()
        open("main.typ" to text).use { it.compile(300.5f, 420.5f) }
    }

    @Test
    fun passesTheReadersOptions() {
        val text = """
            #assert.eq(sys.inputs.at("ebook-base-font-size"), "13pt")
            #assert.eq(sys.inputs.at("ebook-color-mode"), "grayscale")
            #assert.eq(sys.inputs.at("ebook-layout"), "two-page")
            #assert.eq(sys.inputs.at("ebook-skip-optional-ornaments"), "true")
        """.trimIndent()
        open("main.typ" to text).use {
            it.compile(WIDTH, HEIGHT, ReadingOptions(13, grayscale = true, skipOptionalOrnaments = true), twoPage = true)
        }
    }

    @Test
    fun rejectsBaseFontSizesOutsideTheSpecifiedRange() {
        open("main.typ" to "Hello").use { bundle ->
            for (pt in listOf(6, 15)) {
                assertThrows(IllegalArgumentException::class.java) { bundle.compile(WIDTH, HEIGHT, ReadingOptions(pt)) }
            }
            bundle.compile(WIDTH, HEIGHT, ReadingOptions(7))
            bundle.compile(WIDTH, HEIGHT, ReadingOptions(14))
        }
    }

    @Test
    fun textWidthCheckDetectsWrongWidth() {
        // Guards the tests below: the in-document assertion must actually run and fail.
        val e = assertThrows(TypstCompileException::class.java) {
            compile(*reflowable("Hello\n${assertTextWidth(WIDTH + 10f)}"))
        }
        assertTrue(e.message, e.message!!.contains("text width 276pt"))
    }

    @Test
    fun reflowsDocumentsThatOptIn() {
        val pages = compile(*reflowable("Hello\n${assertTextWidth()}\n#pagebreak()\nWorld"))
        assertEquals(2, pages.size)
        assertFitsTheView(pages)
    }

    @Test
    fun reportsTopLevelSections() {
        val document = compileDocument(
            "main.typ" to """
                = One
                == Not top-level
                #heading(outlined: false)[Not outlined]
                = Two *bold*
                #page(width: 600pt)[= On a wide page]
            """.trimIndent()
        )
        assertEquals(listOf("One", "Two bold", "On a wide page"), document.sections.map { it.name })
        assertEquals(0, compileDocument("main.typ" to "No headings").sections.size)
    }

    @Test
    fun numbersSectionsAsTheDocumentDoes() {
        val document = compileDocument(
            "main.typ" to """
                #set heading(numbering: "1.")
                = One
                == Sub
                = Two
                #counter(heading).update(6)
                = Seven
                #heading(numbering: none)[Unnumbered]
                #set heading(numbering: "I")
                = Roman
                #set heading(numbering: n => [Chapter #n \ ])
                = Broken
            """.trimIndent()
        )
        assertEquals(
            listOf("1. One", "2. Two", "7. Seven", "Unnumbered", "VIII Roman", "Chapter 9 Broken"),
            document.sections.map { it.name },
        )
    }

    @Test
    fun reportsWhereSectionsStart() {
        val sections = compileDocument(
            "main.typ" to "#set page(margin: 20pt)\n= One\nText\n= Two\n#pagebreak()\n= Three"
        ).sections
        assertEquals(listOf(0, 0, 1), sections.map { it.pageIndex })
        assertTrue("first ${sections[0].yPt}", sections[0].yPt >= 20f && sections[0].yPt < 30f)
        assertTrue("second ${sections[1].yPt}", sections[1].yPt > sections[0].yPt)
        assertTrue("third ${sections[2].yPt}", sections[2].yPt >= 20f && sections[2].yPt < 30f)
    }

    @Test
    fun knowsTheDevicesFontFamilies() {
        assertTrue(TypstNative.hasFontFamily("Roboto"))
        assertTrue(TypstNative.hasFontFamily("roboto")) // any case
        assertFalse(TypstNative.hasFontFamily("Lobster"))
    }

    @Test
    fun usesFontsDownloadedFromGoogleFonts() {
        val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test-google-fonts")
        cache.deleteRecursively()
        val fonts = try {
            GoogleFonts(cache).fetch("Lobster")
        } catch (e: IOException) {
            assumeTrue("Google Fonts unreachable: ${e.message}", false)
            return
        }
        assertTrue("Lobster from Google Fonts", fonts.isNotEmpty())
        val main = "main.typ" to "#set text(font: \"Lobster\", fallback: false)\nHello".toByteArray()
        // Without the downloaded font, Typst warns that it doesn't know the family; with it, not.
        TypstBundle.open(TypzContents("main.typ", mapOf(main))).use {
            assertTrue(it.compile(WIDTH, HEIGHT).warnings.contains("unknown font family: lobster"))
        }
        TypstBundle.open(TypzContents("main.typ", mapOf(main)), fonts = fonts).use {
            assertEquals("", it.compile(WIDTH, HEIGHT).warnings)
        }
        // Fetched again, it comes from the cache.
        assertEquals(fonts.size, GoogleFonts(cache).fetch("Lobster").size)
        cache.deleteRecursively()
    }

    @Test
    fun downloadsCompleteFontsWithSmallCapsAndEveryWeight() {
        // EB Garamond comes as variable fonts, with small capitals, which the files Google Fonts
        // serves to web pages lack.
        val cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "test-google-fonts-full")
        cache.deleteRecursively()
        val fonts = try {
            GoogleFonts(cache).fetch("EB Garamond")
        } catch (e: IOException) {
            assumeTrue("Google Fonts unreachable: ${e.message}", false)
            return
        }
        assertEquals("the upright and the italic variable font", 2, fonts.size)
        fun svg(body: String): String {
            val main = "main.typ" to "#set text(font: \"EB Garamond\", fallback: false)\n$body".toByteArray()
            return TypstBundle.open(TypzContents("main.typ", mapOf(main)), fonts = fonts).use { bundle ->
                val document = bundle.compile(WIDTH, HEIGHT)
                assertEquals("", document.warnings)
                document.pages.single().svg
            }
        }
        val plain = svg("Marley")
        // Small caps are other glyphs; without them in the font, Typst would draw the same ones.
        assertNotEquals(plain, svg("#smallcaps[Marley]"))
        // Bold and italic come from the variable fonts.
        assertNotEquals(plain, svg("#strong[Marley]"))
        assertNotEquals(plain, svg("#emph[Marley]"))
        cache.deleteRecursively()
    }

    @Test
    fun keepsCoverImage() {
        val files = mapOf("main.typ" to "= Hello".toByteArray(), "c.png" to byteArrayOf(1, 2))
        TypstBundle.open(TypzContents("main.typ", files, "c.png")).use { assertEquals(2, it.coverImage?.size) }
        TypstBundle.open(TypzContents("main.typ", files)).use { assertEquals(null, it.coverImage) }
    }

    @Test
    fun decodesCoversAndShrinksLargeOnes() {
        val png = ByteArrayOutputStream().also {
            Bitmap.createBitmap(1000, 1500, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val cover = decodeCover(png, 200, 300)!!
        // Shrunk by 4, the most that keeps it at least 200 x 300.
        assertEquals(250, cover.width)
        assertEquals(375, cover.height)
        assertEquals(null, decodeCover("not an image".toByteArray(), 200, 300))
    }

    @Test
    fun keepsPagesThatDocumentsMakeWider() {
        // E.g. a big table on a page of its own, wider than the view; it's scaled down to show.
        val pages = compile(*reflowable("Hello\n#page(width: 600pt, height: auto)[Wide table]\nWorld"))
        assertEquals(listOf(WIDTH, 600f, WIDTH), pages.map { it.widthPt })
    }

    @Test
    fun rendersOtherDocumentsAsAuthored() {
        val a5 = compile("main.typ" to "#set page(paper: \"a5\", flipped: true)\nHello").single()
        assertEquals(595.28f, a5.widthPt, 0.01f)
        assertEquals(419.53f, a5.heightPt, 0.01f)
        // Typst's default page is A4.
        val default = compile("main.typ" to "Hello").single()
        assertEquals(595.28f, default.widthPt, 0.01f)
        assertEquals(841.89f, default.heightPt, 0.01f)
    }

    @Test
    fun recompilesAtNewWidth() {
        open(*reflowable("Hello")).use { bundle ->
            assertEquals(300f, bundle.compile(300f, HEIGHT).pages.single().widthPt, 0.01f)
            assertEquals(420f, bundle.compile(420f, HEIGHT).pages.single().widthPt, 0.01f)
            assertEquals(300f, bundle.compile(300f, HEIGHT).pages.single().widthPt, 0.01f)
        }
    }

    @Test
    fun rendersEachPageToSvg() {
        val pages = compile(*reflowable("Hello\n#pagebreak()\nWorld"))
        assertEquals(2, pages.size)
        for (page in pages) {
            assertTrue(page.svg, page.svg.startsWith("<svg"))
            assertTrue(page.svg, page.svg.trimEnd().endsWith("</svg>"))
            assertTrue(page.svg, page.svg.contains("width=\"300pt\""))
            assertTrue(page.svg, page.svg.contains("viewBox=\"0 0 300 "))
        }
        assertNotEquals(pages[0].svg, pages[1].svg)
    }

    @Test
    fun embedsImagesInSvg() {
        val page = compile(
            "main.typ" to "#image(\"dot.svg\", width: 1cm)",
            "dot.svg" to """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><circle cx="5" cy="5" r="5"/></svg>""",
        ).single()
        assertTrue(page.svg, page.svg.contains("<image"))
    }

    @Test
    fun reportsWarnings() {
        assertEquals("", compileDocument("main.typ" to "Hello").warnings)
        val document = compileDocument("main.typ" to "#set text(font: \"No Such Font\")\nHello")
        assertTrue(document.warnings, document.warnings.contains("main.typ:1:"))
        assertTrue(document.warnings, document.warnings.contains("unknown font family: no such font"))
    }

    @Test
    fun reportsTitle() {
        assertEquals(null, compileDocument("main.typ" to "Hello").title)
        assertEquals(null, compileDocument("main.typ" to "#set document(title: \"  \")\nHello").title)
        // Markup is reduced to plain text.
        val titled = compileDocument("main.typ" to "#set document(title: [The _Typst_ Book])\nHello")
        assertEquals("The Typst Book", titled.title)
    }

    @Test
    fun findsEmbeddedFonts() {
        // The default fonts are embedded compressed (embedded_fonts.rs); each must load.
        val document = compileDocument(
            "main.typ" to """
                #text(font: "Libertinus Serif", fallback: false)[Serif *bold* _italic_]
                #text(font: "New Computer Modern", fallback: false)[Modern *bold* _italic_]
                #text(font: "DejaVu Sans Mono", fallback: false)[Mono *bold* _italic_]
                $ integral_0^1 x^2 dif x = 1/3 $
            """.trimIndent()
        )
        assertEquals("", document.warnings)
        assertTrue(document.pages.single().svg.contains("<path"))
    }

    @Test
    fun findsSystemFonts() {
        // Roboto ships only with Android, so no warning means /system/fonts was scanned.
        val document = compileDocument("main.typ" to "#set text(font: \"Roboto\")\nHello")
        assertEquals("", document.warnings)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadWidth() {
        open("main.typ" to "Hello").use { it.compile(0f, HEIGHT) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBadHeight() {
        open("main.typ" to "Hello").use { it.compile(WIDTH, 0f) }
    }

    private companion object {
        const val WIDTH = 300f
        const val HEIGHT = 420f
        const val MARGIN = 12f
    }

    @Test
    fun compilesWithImportsAndImages() {
        val pages = compile(
            "src/main.typ" to """
                #import "lib.typ": greet
                #import "/shared/style.typ": accent
                = #greet("Typst")
                #text(fill: accent)[Today is #datetime.today().display().]
                #image("/img/dot.svg", width: 1cm)
                #pagebreak()
                $ sum_(i=1)^n i = (n(n+1))/2 $
            """.trimIndent(),
            "src/lib.typ" to "#let greet(name) = [Hello, #name!]",
            "shared/style.typ" to "#let accent = blue",
            "img/dot.svg" to """<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10"><circle cx="5" cy="5" r="5"/></svg>""",
        )
        assertEquals(2, pages.size)
    }

    @Test
    fun reportsErrorsWithPositions() {
        val e = assertThrows(TypstCompileException::class.java) {
            compile("main.typ" to "= Title\n\n#undefined-function()")
        }
        assertTrue(e.message, e.message!!.contains("main.typ:3:2: unknown variable: undefined-function"))
    }

    @Test
    fun reportsMissingFile() {
        val e = assertThrows(TypstCompileException::class.java) {
            compile("main.typ" to "#include \"chapter.typ\"")
        }
        assertTrue(e.message, e.message!!.contains("chapter.typ"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingEntrypoint() {
        TypstBundle.open(TypzContents("nope.typ", contents.files))
    }

    @Test(expected = IllegalStateException::class)
    fun failsAfterClose() {
        val bundle = TypstBundle.open(contents)
        bundle.close()
        bundle.close() // idempotent
        bundle.fileCount
    }
}
