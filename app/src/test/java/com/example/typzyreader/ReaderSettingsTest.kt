package com.example.typzyreader

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderSettingsTest {
    @Test
    fun keepsBaseFontSizesTheFormatAllows() {
        for (pt in 7..14) assertEquals(pt, ReaderSettings.validBaseFontSize(pt))
    }

    @Test
    fun bringsOtherBaseFontSizesIntoTheRange() {
        assertEquals(7, ReaderSettings.validBaseFontSize(0))
        assertEquals(14, ReaderSettings.validBaseFontSize(70))
    }

    @Test
    fun defaultsTo10ptInFullColorWithOrnaments() {
        assertEquals(ReadingOptions(10, grayscale = false, skipOptionalOrnaments = false), ReadingOptions())
    }
}
