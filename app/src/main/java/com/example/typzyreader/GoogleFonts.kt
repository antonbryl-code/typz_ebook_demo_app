package com.example.typzyreader

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Font families from Google Fonts, for documents whose manifest lists them as `required-fonts`,
 * kept in [cacheDir] so each family is downloaded once. Blocks, so call it off the main thread.
 *
 * They come from Google's fonts repository on GitHub (github.com/google/fonts), which has the
 * complete font files: the files Google Fonts' CSS API serves to web pages are cut down, without
 * small capitals (which Typst's `smallcaps` needs), old-style figures and the like. Families the
 * repository doesn't have (or not where expected) still come through the CSS API.
 */
class GoogleFonts(private val cacheDir: File) {
    /**
     * The font files of [family] (spelled as Google Fonts does, e.g. "Noto Serif"): its regular,
     * bold, italic and bold italic styles, those it has, which for a variable font are the one or
     * two files that cover every weight. Empty if Google Fonts doesn't have it.
     * @throws IOException if Google Fonts can't be reached.
     */
    fun fetch(family: String): List<ByteArray> {
        val dir = File(cacheDir, family.lowercase().replace(Regex("[^a-z0-9]+"), "-"))
        dir.listFiles { file -> file.extension == "ttf" }?.takeIf { it.isNotEmpty() }?.let { cached ->
            return cached.sortedBy { it.name }.map { it.readBytes() }
        }
        val fonts = fromRepository(family) ?: fromCssApi(family)
        if (fonts.isEmpty()) return emptyList()
        // Written to a new directory that's then moved into place, so a cut-off download isn't
        // later taken for the whole family.
        val partial = File(cacheDir, "${dir.name}.partial").apply { deleteRecursively(); mkdirs() }
        fonts.forEachIndexed { i, data -> File(partial, "$i.ttf").writeBytes(data) }
        if (!partial.renameTo(dir)) partial.deleteRecursively()
        return fonts
    }

    /**
     * The files of [family] from Google's fonts repository, found through the `METADATA.pb` in its
     * folder; null if the repository has no such family.
     */
    private fun fromRepository(family: String): List<ByteArray>? {
        val folder = repositoryFolder(family) ?: return null
        for (license in LICENSE_FOLDERS) {
            val base = "$REPOSITORY/$license/$folder"
            val metadata = get("$base/METADATA.pb")?.decodeToString() ?: continue
            val files = repositoryFiles(metadata, family)
            if (files.isNullOrEmpty()) continue
            return files.map { name -> get("$base/${encodePathSegment(name)}") ?: throw IOException("$base/$name is missing") }
        }
        return null
    }

    /** The files of [family] from the CSS API web pages use, which serves static TrueType files. */
    private fun fromCssApi(family: String): List<ByteArray> {
        val urls = LinkedHashSet<String>()
        // One request per style: asking for a style the family lacks fails the whole request.
        for ((italic, weight) in STYLES) {
            stylesheet("$family:ital,wght@$italic,$weight")?.let { urls += fontUrls(it) }
        }
        // E.g. families with only lighter or heavier weights: whatever Google serves by default.
        if (urls.isEmpty()) stylesheet(family)?.let { urls += fontUrls(it) }
        return urls.map { get(it) ?: throw IOException("$it is missing") }
    }

    /** The stylesheet for [query] (a `family` value of the CSS API), null if Google Fonts refuses it. */
    private fun stylesheet(query: String): String? {
        val connection = open("$CSS_API?family=${URLEncoder.encode(query, "UTF-8")}")
        try {
            return when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> connection.inputStream.use { it.readBytes().decodeToString() }
                // Unknown family, or a style it doesn't have.
                HttpURLConnection.HTTP_BAD_REQUEST, HttpURLConnection.HTTP_NOT_FOUND -> null
                else -> throw IOException("Google Fonts answered HTTP $code for $query")
            }
        } finally {
            connection.disconnect()
        }
    }

    /** What's at [url], or null if there's nothing there (HTTP 404). */
    private fun get(url: String): ByteArray? {
        val connection = open(url)
        try {
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {}
                HttpURLConnection.HTTP_NOT_FOUND -> return null
                else -> throw IOException("HTTP $code for $url")
            }
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_FONT_SIZE) throw IOException("$url is larger than 32 MB")
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "TypzyReader")
    }

    companion object {
        private const val CSS_API = "https://fonts.googleapis.com/css2"
        private const val MAX_FONT_SIZE = 32 * 1024 * 1024

        /** Google's fonts repository, as raw files. */
        private const val REPOSITORY = "https://raw.githubusercontent.com/google/fonts/main"

        /** The repository's top folders, one per license, each with a folder per family. */
        private val LICENSE_FOLDERS = listOf("ofl", "apache", "ufl")

        /** The styles fetched: (italic, weight) for regular, bold, italic and bold italic. */
        private val STYLES = listOf(0 to 400, 0 to 700, 1 to 400, 1 to 700)

        private val FONT_URL = Regex("""url\((https://fonts\.gstatic\.com/[^)\s]+\.ttf)\)""")

        /** A font file name as the repository has them, e.g. `EBGaramond-Italic[wght].ttf`; nothing that leaves the folder. */
        private val FONT_FILE_NAME = Regex("""[A-Za-z0-9_\-\[\],.]+\.(ttf|otf)""")

        /** The TrueType files a stylesheet points to; only Google's own font host is trusted. */
        internal fun fontUrls(css: String): List<String> = FONT_URL.findAll(css).map { it.groupValues[1] }.toList()

        /**
         * The repository's folder for [family]: its name in lowercase without spaces or other
         * punctuation, e.g. `sourcesans3` for "Source Sans 3". Null if nothing's left of it.
         */
        internal fun repositoryFolder(family: String): String? =
            family.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { null }

        /**
         * The files to download of the family a `METADATA.pb` describes, by name: its regular and
         * bold styles, upright and italic, or, for a variable font, the files that cover them (the
         * ones with axes in their names, like `EBGaramond[wght].ttf`); all of its files if it has
         * neither weight. Null if [metadata] is about another family than [family].
         */
        internal fun repositoryFiles(metadata: String, family: String): List<String>? {
            val name = Regex("""(?m)^name:\s*"([^"]*)"""").find(metadata)?.groupValues?.get(1)
            if (name == null || !name.equals(family.trim(), ignoreCase = true)) return null
            val fonts = Regex("""(?s)\bfonts\s*\{(.*?)\}""").findAll(metadata).mapNotNull { block ->
                val body = block.groupValues[1]
                val file = Regex("""filename:\s*"([^"]*)"""").find(body)?.groupValues?.get(1) ?: return@mapNotNull null
                val weight = Regex("""weight:\s*(\d+)""").find(body)?.groupValues?.get(1)?.toInt()
                (file to weight).takeIf { FONT_FILE_NAME.matches(file) }
            }.toList()
            val wanted = fonts.filter { (file, weight) -> '[' in file || weight == 400 || weight == 700 }
            return (wanted.ifEmpty { fonts }).map { it.first }.distinct()
        }

        /** [name] for a URL path: brackets and commas (as in variable fonts' names) escaped. */
        private fun encodePathSegment(name: String): String =
            name.replace("[", "%5B").replace("]", "%5D").replace(",", "%2C")
    }
}
