package com.example.typzyreader

import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap

/** What a WebView without JavaScript, like the document view's, loads of [DocumentHtml]'s pages. */
@RunWith(AndroidJUnit4::class)
class PageLoadingTest {
    @get:Rule
    val rule = ActivityScenarioRule(ComponentActivity::class.java)

    private val origin = "https://appassets.androidplatform.net/book/1/"

    @Test
    fun loadsOnlyTheImagesOfPagesNearTheScreen() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="300pt" height="600pt"><rect width="300" height="600" fill="red"/></svg>"""
        val document = TypstDocument(List(60) { TypstPage(svg, "", 300f, 600f) }, "")
        for (mode in PageMode.entries) {
            val asked = ConcurrentHashMap.newKeySet<Int>()
            lateinit var view: WebView
            rule.scenario.onActivity { activity ->
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                view = WebView(activity)
                view.settings.useWideViewPort = true
                view.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.isForMainFrame) return null
                        DocumentHtml.pageIndexOf(request.url.toString().removePrefix(origin))?.let(asked::add)
                        return WebResourceResponse("image/svg+xml", "utf-8", ByteArrayInputStream(svg.toByteArray()))
                    }
                }
                activity.setContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                view.loadDataWithBaseURL(origin, DocumentHtml.build(document, mode), "text/html", "utf-8", null)
            }
            Thread.sleep(3_000)
            assertTrue("$mode: first page in $asked", 0 in asked)
            assertTrue("$mode: ${asked.size} of 60 images loaded", asked.size <= 15)
            rule.scenario.onActivity {
                (view.parent as ViewGroup).removeView(view)
                view.destroy()
            }
        }
    }
}
