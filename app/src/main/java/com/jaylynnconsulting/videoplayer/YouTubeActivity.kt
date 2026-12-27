package com.jaylynnconsulting.videoplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher

/** YouTube's own site, with its search and its own player: for the car, where this app can't open the YouTube app. */
class YouTubeActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var web: WebView

    /** A video made full screen by the site, and what tells the site that it no longer is. */
    private var full: View? = null
    private var leaveFull: WebChromeClient.CustomViewCallback? = null

    @SuppressLint("SetJavaScriptEnabled")   // YouTube needs it, and no other site is opened here.
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // (The room for the bars is made around it: not once more inside the page.)
            @Suppress("DEPRECATION")
            setOnApplyWindowInsetsListener { _, insets -> insets.consumeSystemWindowInsets() }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame || isYouTube(request.url)) return false
                    // (Google refuses sign-in inside other apps.)
                    if (request.url.host == "accounts.google.com") say(R.string.youtube_sign_in)
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                    if (full != null) return callback.onCustomViewHidden()
                    full = view
                    leaveFull = callback
                    view.setBackgroundColor(Color.BLACK)
                    root.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }

                override fun onHideCustomView() {
                    full?.let(root::removeView)
                    full = null
                    leaveFull = null
                }
            }
        }
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
            addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            clearOfBars()
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
        }
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(HOME)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onStart() {
        super.onStart()
        web.onResume()
    }

    /** Off screen (closed, or the car is moving): nothing plays on. */
    override fun onStop() {
        web.onPause()
        super.onStop()
    }

    override fun onDestroy() {
        root.removeAllViews()
        web.destroy()
        super.onDestroy()
    }

    @Deprecated("Only called before Android 16")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() = back()

    /** Out of full screen first, then back through the pages, then out of YouTube. */
    private fun back() {
        val leave = leaveFull
        when {
            leave != null -> leave.onCustomViewHidden()
            web.canGoBack() -> web.goBack()
            else -> finish()
        }
    }

    private fun say(text: Int) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    private companion object {
        const val HOME = "https://m.youtube.com/"

        /** (consent.*: the cookie question that YouTube asks first in some countries.) */
        fun isYouTube(url: Uri): Boolean {
            val host = url.host ?: return false
            return url.scheme == "https" && (host == "youtube.com" || host.endsWith(".youtube.com") || host == "consent.google.com")
        }
    }
}
