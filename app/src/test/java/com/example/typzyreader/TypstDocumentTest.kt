package com.example.typzyreader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TypstDocumentTest {
    private fun document(vararg sizes: Pair<Float, Float>) =
        TypstDocument(sizes.map { (width, height) -> TypstPage("", "", width, height) }, "")

    @Test
    fun acceptsPagesOfTheSizeAskedFor() {
        assertNull(document(300f to 420f, 300f to 420f).pageSizeProblem(300f, 420f))
        // Rounding is no problem.
        assertNull(document(300.004f to 419.996f).pageSizeProblem(300f, 420f))
        assertNull(document().pageSizeProblem(300f, 420f))
    }

    @Test
    fun refusesAnyPageOfAnotherSize() {
        assertEquals(
            "Page 2 is 595.28 × 841.89 pt, but every page must be 300.00 × 420.00 pt (ebook-page-width by ebook-page-height).",
            document(300f to 420f, 595.28f to 841.89f).pageSizeProblem(300f, 420f),
        )
        // Too narrow, or too short, as much as too large.
        assertEquals(true, document(299f to 420f).pageSizeProblem(300f, 420f)?.startsWith("Page 1 is 299.00 × 420.00 pt"))
        assertEquals(true, document(300f to 420f, 300f to 420f, 300f to 100f).pageSizeProblem(300f, 420f)?.startsWith("Page 3 "))
    }
}
