package com.example.typzyreader

import android.content.Context
import androidx.core.content.edit

/** The user's settings, kept between sessions. */
class ReaderSettings(context: Context) {
    private val preferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** The size of books' body text, in points (see [ReadingOptions.baseFontSizePt]). */
    var baseFontSizePt: Int
        get() = validBaseFontSize(preferences.getInt(KEY_BASE_FONT_SIZE, ReadingOptions.DEFAULT_BASE_FONT_SIZE_PT))
        set(value) = preferences.edit { putInt(KEY_BASE_FONT_SIZE, validBaseFontSize(value)) }

    /** Whether books are told to show themselves in grayscale. */
    var grayscale: Boolean
        get() = preferences.getBoolean(KEY_GRAYSCALE, false)
        set(value) = preferences.edit { putBoolean(KEY_GRAYSCALE, value) }

    /** Whether books are told to leave out the ornaments they can do without. */
    var skipOptionalOrnaments: Boolean
        get() = preferences.getBoolean(KEY_SKIP_OPTIONAL_ORNAMENTS, false)
        set(value) = preferences.edit { putBoolean(KEY_SKIP_OPTIONAL_ORNAMENTS, value) }

    /** All of the settings that books are compiled with. */
    var readingOptions: ReadingOptions
        get() = ReadingOptions(baseFontSizePt, grayscale, skipOptionalOrnaments)
        set(value) {
            baseFontSizePt = value.baseFontSizePt
            grayscale = value.grayscale
            skipOptionalOrnaments = value.skipOptionalOrnaments
        }

    companion object {
        const val FILE_NAME = "settings"
        private const val KEY_BASE_FONT_SIZE = "base_font_size_pt"
        private const val KEY_GRAYSCALE = "grayscale"
        private const val KEY_SKIP_OPTIONAL_ORNAMENTS = "skip_optional_ornaments"

        /** [pt] if the format allows it as a base font size, else the nearest size it does. */
        fun validBaseFontSize(pt: Int): Int =
            pt.coerceIn(ReadingOptions.MIN_BASE_FONT_SIZE_PT, ReadingOptions.MAX_BASE_FONT_SIZE_PT)
    }
}
