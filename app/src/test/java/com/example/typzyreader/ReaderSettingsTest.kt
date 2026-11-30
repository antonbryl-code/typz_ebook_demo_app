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
    fun offersTextSizes1To8For7To14pt() {
        assertEquals(7, ReadingOptions.baseFontSizeFor(1))
        assertEquals(8, ReadingOptions.baseFontSizeFor(2))
        assertEquals(14, ReadingOptions.baseFontSizeFor(8))
        assertEquals(1, ReadingOptions(7).textSize)
        assertEquals(8, ReadingOptions(14).textSize)
        // The default is text size 4.
        assertEquals(4, ReadingOptions().textSize)
    }

    @Test
    fun startsPhonesAtTextSize2AndLargerDevicesAt4() {
        // A phone, 411 dp across, and the largest phone-sized screen.
        assertEquals(8, ReaderSettings.defaultBaseFontSize(411))
        assertEquals(8, ReaderSettings.defaultBaseFontSize(599))
        // Tablets.
        assertEquals(10, ReaderSettings.defaultBaseFontSize(600))
        assertEquals(10, ReaderSettings.defaultBaseFontSize(800))
    }

    @Test
    fun defaultsTo10ptInFullColorWithOrnaments() {
        assertEquals(ReadingOptions(10, grayscale = false, skipOptionalOrnaments = false), ReadingOptions())
    }
}
