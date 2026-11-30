package com.example.typzyreader

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoogleFontsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun findsTheTrueTypeFilesOfAStylesheet() {
        val css = """
            /* latin */
            @font-face {
              font-family: 'Inter';
              font-style: normal;
              font-weight: 400;
              src: url(https://fonts.gstatic.com/s/inter/v20/a.ttf) format('truetype');
            }
            @font-face {
              font-family: 'Inter';
              font-style: italic;
              src: url(https://fonts.gstatic.com/s/inter/v20/b.ttf) format('truetype');
            }
        """.trimIndent()
        assertEquals(
            listOf("https://fonts.gstatic.com/s/inter/v20/a.ttf", "https://fonts.gstatic.com/s/inter/v20/b.ttf"),
            GoogleFonts.fontUrls(css),
        )
    }

    @Test
    fun ignoresFilesFromElsewhereOrInOtherFormats() {
        val css = "src: url(https://example.com/evil.ttf); src: url(https://fonts.gstatic.com/s/inter/a.woff2);"
        assertEquals(emptyList<String>(), GoogleFonts.fontUrls(css))
    }

    @Test
    fun findsTheRepositoryFolderOfAFamily() {
        assertEquals("ebgaramond", GoogleFonts.repositoryFolder("EB Garamond"))
        assertEquals("sourcesans3", GoogleFonts.repositoryFolder("Source Sans 3"))
        assertEquals(null, GoogleFonts.repositoryFolder(" - "))
    }

    private fun metadata(family: String, vararg fonts: Triple<String, String, Int>) =
        "name: \"$family\"\ndesigner: \"Someone\"\n" + fonts.joinToString("") { (style, file, weight) ->
            "fonts {\n  name: \"$family\"\n  style: \"$style\"\n  weight: $weight\n  filename: \"$file\"\n  full_name: \"x\"\n}\n"
        } + "subsets: \"latin\"\naxes {\n  tag: \"wght\"\n  min_value: 400.0\n}\n"

    @Test
    fun takesTheVariableFontsOfAFamily() {
        val metadata = metadata(
            "EB Garamond",
            Triple("normal", "EBGaramond[wght].ttf", 400),
            Triple("italic", "EBGaramond-Italic[wght].ttf", 400),
        )
        assertEquals(listOf("EBGaramond[wght].ttf", "EBGaramond-Italic[wght].ttf"), GoogleFonts.repositoryFiles(metadata, "EB Garamond"))
        // Any case, as in the manifest.
        assertEquals(2, GoogleFonts.repositoryFiles(metadata, "eb garamond")?.size)
    }

    @Test
    fun takesTheRegularAndBoldStaticFontsOfAFamily() {
        val metadata = metadata(
            "Merriweather",
            Triple("normal", "Merriweather-Light.ttf", 300),
            Triple("normal", "Merriweather-Regular.ttf", 400),
            Triple("italic", "Merriweather-Italic.ttf", 400),
            Triple("normal", "Merriweather-Bold.ttf", 700),
            Triple("italic", "Merriweather-BoldItalic.ttf", 700),
            Triple("normal", "Merriweather-Black.ttf", 900),
        )
        assertEquals(
            listOf("Merriweather-Regular.ttf", "Merriweather-Italic.ttf", "Merriweather-Bold.ttf", "Merriweather-BoldItalic.ttf"),
            GoogleFonts.repositoryFiles(metadata, "Merriweather"),
        )
        // A family with neither weight: all of it.
        val light = metadata("Thin Only", Triple("normal", "ThinOnly-Thin.ttf", 100))
        assertEquals(listOf("ThinOnly-Thin.ttf"), GoogleFonts.repositoryFiles(light, "Thin Only"))
    }

    @Test
    fun refusesOtherFamiliesAndFilesOutsideTheFolder() {
        val metadata = metadata("Lobster", Triple("normal", "Lobster-Regular.ttf", 400), Triple("normal", "../evil.ttf", 700))
        assertEquals(null, GoogleFonts.repositoryFiles(metadata, "Lobster Two"))
        assertEquals(listOf("Lobster-Regular.ttf"), GoogleFonts.repositoryFiles(metadata, "Lobster"))
    }

    @Test
    fun servesCachedFamiliesWithoutDownloading() {
        // Cached under the family's name in lowercase with dashes; no network is involved.
        val dir = folder.newFolder("noto-serif")
        dir.resolve("0.ttf").writeBytes(byteArrayOf(1))
        dir.resolve("1.ttf").writeBytes(byteArrayOf(2))
        val fonts = GoogleFonts(folder.root).fetch("Noto Serif")
        assertEquals(2, fonts.size)
        assertArrayEquals(byteArrayOf(1), fonts[0])
        assertArrayEquals(byteArrayOf(2), fonts[1])
    }
}
