package com.tapprentice.web.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.tapprentice.web.PageScript
import com.tapprentice.web.WebPage
import com.tapprentice.web.WebScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.coroutines.resume

@Composable
actual fun PageView(onReady: (WebPage) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val page = remember { AndroidPage(context) }
    DisposableEffect(page) { onReady(page); onDispose { page.close() } }
    AndroidView({ page.view }, modifier)
}

/** Nothing of the app is offered to the page: no bridge, no files, no camera or place. */
@SuppressLint("SetJavaScriptEnabled")
private class AndroidPage(context: Context) : WebPage {
    private var loading: CompletableDeferred<String?>? = null
    private val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    val view = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // A page that opens a new window stays in this one.
        settings.setSupportMultipleWindows(false)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame && !WebScreen.isAllowed(r.url.toString())
            override fun onPageStarted(v: WebView, url: String?, icon: Bitmap?) { if (!early) v.evaluateJavascript(PageScript.AT_START, null) }
            override fun onPageFinished(v: WebView, url: String?) { loading?.complete(null) }
            override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (r.isForMainFrame) loading?.complete("The page could not be opened: ${e.description}.") }
        }
        if (early) WebViewCompat.addDocumentStartJavaScript(this, PageScript.AT_START, setOf("*"))
    }

    override suspend fun load(url: String): String? {
        if (!WebScreen.isAllowed(url)) return "Only https pages can be opened."
        val done = CompletableDeferred<String?>().also { loading = it }
        view.loadUrl(url)
        // Some pages load advertisements for ever. What is there by then is enough to start with.
        return withTimeoutOrNull(LOAD_MILLIS) { done.await() }
    }

    override suspend fun eval(script: String): String? = suspendCancellableCoroutine { c ->
        view.evaluateJavascript(script) { answer -> if (c.isActive) c.resume(runCatching { (Json.parseToJsonElement(answer) as? JsonPrimitive)?.contentOrNull }.getOrNull()) }
    }

    override fun back(): Boolean = view.canGoBack().also { if (it) view.goBack() }

    override suspend fun touch(x: Float, y: Float): Boolean {
        val at = SystemClock.uptimeMillis()
        fun send(action: Int, time: Long) = MotionEvent.obtain(at, time, action, x, y, 0).let { e -> view.dispatchTouchEvent(e).also { e.recycle() } }
        if (!send(MotionEvent.ACTION_DOWN, at)) return false
        delay(60)
        return send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
    }

    fun close() {
        view.stopLoading()
        view.destroy()
    }

    private companion object { const val LOAD_MILLIS = 15_000L }
}
