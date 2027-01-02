package com.tapprentice.web.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.tapprentice.web.PageScript
import com.tapprentice.web.WebPage
import com.tapprentice.web.WebScreen
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWindowFeatures
import platform.darwin.NSObject
import kotlin.coroutines.resume

@Composable
actual fun PageView(onReady: (WebPage) -> Unit, modifier: Modifier) {
    val page = remember { IosPage() }
    LaunchedEffect(page) { onReady(page) }
    UIKitView(factory = { page.view }, modifier = modifier, onRelease = { it.stopLoading() })
}

@OptIn(ExperimentalForeignApi::class)
private class IosPage : WebPage {
    /** Held here, because a web view does not hold its delegates. */
    private val rules = PageRules()

    val view = WKWebView(CGRectZero.readValue(), WKWebViewConfiguration().apply {
        userContentController.addUserScript(WKUserScript(PageScript.AT_START, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, forMainFrameOnly = true))
        allowsInlineMediaPlayback = true
    }).apply {
        navigationDelegate = rules
        UIDelegate = rules
        allowsBackForwardNavigationGestures = true
    }

    override suspend fun load(url: String): String? {
        val address = NSURL.URLWithString(url)?.takeIf { WebScreen.isAllowed(url) } ?: return "Only https pages can be opened."
        view.loadRequest(NSURLRequest.requestWithURL(address))
        // Some pages load advertisements for ever. What is there by then is enough to start with.
        repeat(LOAD_TRIES) { delay(200); if (!view.loading) return if (view.URL == null) "The page could not be opened. Is the address right, and is there internet?" else null }
        return null
    }

    override suspend fun eval(script: String): String? = suspendCancellableCoroutine { c ->
        view.evaluateJavaScript(script) { answer, _ -> if (c.isActive) c.resume(answer as? String) }
    }

    override fun back(): Boolean = view.canGoBack.also { if (it) view.goBack() }

    /** Apple offers no way to make one, so the page is told of the press instead. */
    override suspend fun touch(x: Float, y: Float) = false

    private companion object { const val LOAD_TRIES = 75 }
}

private class PageRules : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val url = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
        val main = decidePolicyForNavigationAction.targetFrame?.mainFrame != false
        decisionHandler(if (main && !WebScreen.isAllowed(url)) WKNavigationActionPolicy.WKNavigationActionPolicyCancel else WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
    }

    /** A page that opens a new window stays in this one. */
    override fun webView(webView: WKWebView, createWebViewWithConfiguration: WKWebViewConfiguration, forNavigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures): WKWebView? {
        if (WebScreen.isAllowed(forNavigationAction.request.URL?.absoluteString.orEmpty())) webView.loadRequest(forNavigationAction.request)
        return null
    }
}
