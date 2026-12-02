package com.example.typzyreader

import android.content.Context
import androidx.core.content.edit

/** The user's settings, kept between sessions. */
class ReaderSettings(context: Context) {
    private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** The base font size until the reader picks one, which depends on the kind of device. */
    private val defaultBaseFontSizePt =
        defaultBaseFontSize(context.resources.configuration.smallestScreenWidthDp)

    /**
     * The size of books' body text when their pages are turned, in points (see
     * [ReadingOptions.baseFontSizePt]): the one the reader picked, else the device's default (see
     * [defaultBaseFontSize]).
     */
    var baseFontSizePt: Int
        get() = validBaseFontSize(preferences.getInt(KEY_BASE_FONT_SIZE, defaultBaseFontSizePt))
        set(value) = preferences.edit { putInt(KEY_BASE_FONT_SIZE, validBaseFontSize(value)) }

    /**
     * The size of books' body text when their pages are scrolled, in points: the one the reader
     * picked, else that of text size 4 on any device.
     */
    var scrolledBaseFontSizePt: Int
        get() = validBaseFontSize(preferences.getInt(KEY_SCROLLED_BASE_FONT_SIZE, ReadingOptions.DEFAULT_BASE_FONT_SIZE_PT))
        set(value) = preferences.edit { putInt(KEY_SCROLLED_BASE_FONT_SIZE, validBaseFontSize(value)) }

    /**
     * What books are compiled with when their pages are turned, as far as it's the reader's
     * choice: the base font size. The color mode and optional ornaments depend on the device, not
     * on settings, and keep their defaults for now.
     */
    val readingOptions: ReadingOptions get() = ReadingOptions(baseFontSizePt)

    /** The same, when their pages are scrolled. */
    val scrolledReadingOptions: ReadingOptions get() = ReadingOptions(scrolledBaseFontSizePt)

    companion object {
        const val FILE_NAME = "settings"
        private const val KEY_BASE_FONT_SIZE = "base_font_size_pt"
        private const val KEY_SCROLLED_BASE_FONT_SIZE = "scrolled_base_font_size_pt"

        /** Below this smallest screen width, in dp, a device counts as a phone (Android's usual tablet boundary). */
        const val PHONE_MAX_SMALLEST_WIDTH_DP = 600

        /** The text size phones start at: their screens are small, so books start small too. */
        const val PHONE_DEFAULT_TEXT_SIZE = 2

        /**
         * The base font size, in points, for a device whose smallest screen width is
         * [smallestScreenWidthDp]: text size 2 (8pt) on phones, [ReadingOptions.DEFAULT_BASE_FONT_SIZE_PT]
         * (text size 4) on larger devices.
         */
        fun defaultBaseFontSize(smallestScreenWidthDp: Int): Int =
            if (smallestScreenWidthDp < PHONE_MAX_SMALLEST_WIDTH_DP) {
                ReadingOptions.baseFontSizeFor(PHONE_DEFAULT_TEXT_SIZE)
            } else {
                ReadingOptions.DEFAULT_BASE_FONT_SIZE_PT
            }

        /** [pt] if the format allows it as a base font size, else the nearest size it does. */
        fun validBaseFontSize(pt: Int): Int =
            pt.coerceIn(ReadingOptions.MIN_BASE_FONT_SIZE_PT, ReadingOptions.MAX_BASE_FONT_SIZE_PT)
    }
}
