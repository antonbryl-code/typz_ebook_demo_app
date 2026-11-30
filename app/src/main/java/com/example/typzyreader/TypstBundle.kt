package com.example.typzyreader

import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs

/**
 * A compiled document: its pages in order, Typst's warnings (empty if none), the title set with
 * `#set document(title: ..)` as plain text (null if none), and its top-level sections.
 */
class TypstDocument(
    val pages: List<TypstPage>,
    val warnings: String,
    val title: String? = null,
    val sections: List<TypstSection> = emptyList(),
) {
    /**
     * Why the document can't be shown on pages [widthPt] by [heightPt], the size it was compiled
     * for: the format requires every page to be exactly that size. Null if they all are.
     */
    fun pageSizeProblem(widthPt: Float, heightPt: Float): String? {
        val index = pages.indexOfFirst {
            abs(it.widthPt - widthPt) > PAGE_SIZE_TOLERANCE_PT || abs(it.heightPt - heightPt) > PAGE_SIZE_TOLERANCE_PT
        }
        if (index < 0) return null
        val page = pages[index]
        return "Page ${index + 1} is ${size(page.widthPt, page.heightPt)}, but every page must be " +
            "${size(widthPt, heightPt)} (ebook-page-width by ebook-page-height)."
    }

    private fun size(widthPt: Float, heightPt: Float) =
        String.format(Locale.ROOT, "%.2f × %.2f pt", widthPt, heightPt)

    companion object {
        /** How far a page's size may be off the one asked for, in points: rounding, not design. */
        const val PAGE_SIZE_TOLERANCE_PT = 0.01f
    }
}

/**
 * What a document is compiled with besides its page size (see [TypstBundle.compile]): the size of
 * its body text, which the reader picks, and whether it's shown in grayscale and should leave out
 * ornaments it can do without, which depend on the device (for now, always full color with
 * ornaments).
 */
data class ReadingOptions(
    val baseFontSizePt: Int = DEFAULT_BASE_FONT_SIZE_PT,
    val grayscale: Boolean = false,
    val skipOptionalOrnaments: Boolean = false,
) {
    /** The text size the reader picks in the settings: 1 to 8, standing for 7pt to 14pt. */
    val textSize: Int get() = baseFontSizePt - TEXT_SIZE_OFFSET_PT

    companion object {
        /** The range the format allows for `ebook-base-font-size`, in points. */
        const val MIN_BASE_FONT_SIZE_PT = 7
        const val MAX_BASE_FONT_SIZE_PT = 14
        const val DEFAULT_BASE_FONT_SIZE_PT = 10

        /**
         * The text sizes offered in the settings instead of font sizes, as the specification's
         * guidelines suggest: text size n is a base font size of 6 + n points.
         */
        const val MIN_TEXT_SIZE = 1
        const val MAX_TEXT_SIZE = 8
        private const val TEXT_SIZE_OFFSET_PT = 6

        /** The base font size, in points, that text size [textSize] stands for. */
        fun baseFontSizeFor(textSize: Int): Int = TEXT_SIZE_OFFSET_PT + textSize
    }
}

/** A top-level section: its name, and where it starts: a page index and points from that page's top. */
class TypstSection(val name: String, val pageIndex: Int, val yPt: Float)

/**
 * A page as a standalone SVG, `width="[widthPt]pt"` with a matching viewBox, plus [textLayer]:
 * HTML with the page's text, invisible but selectable, to lay over the SVG (see
 * text_layer.rs and [DocumentHtml]).
 */
class TypstPage(val svg: String, val textLayer: String, val widthPt: Float, val heightPt: Float)

/**
 * A bundle's files held in native memory, ready to compile. Reuse one instance across
 * recompiles (e.g. width changes) and [close] it when the document is no longer shown.
 */
class TypstBundle private constructor(
    private var handle: Long,
    private val packageCache: File?,
    /** The undecoded cover image, null if the default cover applies; see [TypzContents.coverImage]. */
    val coverImage: ByteArray?,
    /** Which edge the book is bound at, as its manifest says. */
    val binding: Binding,
) : AutoCloseable {
    val entrypoint: String
        @Synchronized get() = TypstNative.bundleEntrypoint(checkOpen())

    val fileCount: Int
        @Synchronized get() = TypstNative.bundleFileCount(checkOpen())

    /** Size in bytes of the file at [path], or -1 if the bundle has no such file. */
    @Synchronized
    fun fileSize(path: String): Long = TypstNative.bundleFileSize(checkOpen(), path)

    /**
     * Compiles the entrypoint and renders each page to SVG. Slow (especially the first call in a
     * process, which scans fonts), so call it off the main thread.
     *
     * The document is told how it's shown through `sys.inputs` strings, as the format
     * specification says: `ebook-page-width` ("[widthPt]pt"), `ebook-page-height` ("[heightPt]pt"),
     * `ebook-base-font-size`, `ebook-color-mode` and `ebook-skip-optional-ornaments` (from
     * [options]), and `ebook-layout` ("two-page" if [twoPage], else "one-page"). See
     * viewer_inputs.rs for the details and an example. The page size isn't enforced here; see
     * [TypstDocument.pageSizeProblem].
     *
     * Packages (`#import "@preview/…"`) come from the bundle's `packages/` directory, else from
     * the package cache given to [open]; `@preview` packages found in neither are obtained with
     * [fetcher], installed into the cache, and the compile is retried. That may need network
     * access, so this can block for a while too.
     * @throws TypstCompileException if the document has errors, or a package can't be had.
     */
    @Synchronized
    fun compile(
        widthPt: Float,
        heightPt: Float,
        options: ReadingOptions = ReadingOptions(),
        twoPage: Boolean = false,
        fetcher: PackageFetcher? = null,
    ): TypstDocument {
        val installed = mutableSetOf<String>()
        while (true) {
            val result = TypstNative.compile(
                checkOpen(), widthPt, heightPt, options.baseFontSizePt.toFloat(),
                options.grayscale, twoPage, options.skipOptionalOrnaments,
            )
            val (sizes, svgs, layers, warnings, missing) = result
            if (missing == null) {
                sizes as FloatArray
                @Suppress("UNCHECKED_CAST")
                svgs as Array<String>
                @Suppress("UNCHECKED_CAST")
                layers as Array<String>
                val pages = svgs.mapIndexed { i, svg -> TypstPage(svg, layers[i], sizes[2 * i], sizes[2 * i + 1]) }
                @Suppress("UNCHECKED_CAST")
                val names = result[6] as Array<String>
                val positions = result[7] as FloatArray
                val sections = names.mapIndexed { i, name ->
                    TypstSection(name, positions[2 * i].toInt(), positions[2 * i + 1])
                }
                return TypstDocument(pages, warnings as String, result[5] as String?, sections)
            }
            @Suppress("UNCHECKED_CAST")
            missing as Array<String>
            // Each round can reveal packages that the packages just installed import in turn.
            val needed = missing.filter { it !in installed }
            if (fetcher == null || packageCache == null || needed.isEmpty() || installed.size >= MAX_PACKAGES) {
                throw TypstCompileException("Packages not available: ${missing.joinToString()}")
            }
            for (spec in needed) {
                val archive = try {
                    fetcher.fetch(spec)
                } catch (e: IOException) {
                    throw TypstCompileException("Couldn't download $spec: ${e.message}")
                }
                TypstNative.installPackage(packageCache.path, spec, archive)
                installed += spec
            }
        }
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            TypstNative.closeBundle(handle)
            handle = 0L
        }
    }

    private fun checkOpen(): Long {
        check(handle != 0L) { "TypstBundle is closed" }
        return handle
    }

    companion object {
        /** Upper bound on packages downloaded for one compile, against runaway dependency chains. */
        private const val MAX_PACKAGES = 50

        /**
         * Copies [contents] into native memory. Packages downloaded during [compile] are kept in
         * [packageCache] (and found there by later bundles); without it, only packages bundled
         * under `packages/<namespace>/<name>/<version>/` are available. [fonts] are font files the
         * document can use besides Typst's and the device's, e.g. its required fonts.
         */
        fun open(contents: TypzContents, packageCache: File? = null, fonts: List<ByteArray> = emptyList()): TypstBundle {
            val paths = contents.files.keys.toTypedArray()
            val data = Array(paths.size) { contents.files.getValue(paths[it]) }
            val handle = TypstNative.openBundle(paths, data, contents.entrypoint, packageCache?.path, fonts.toTypedArray())
            return TypstBundle(handle, packageCache, contents.coverImage, contents.binding)
        }
    }
}
