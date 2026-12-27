package com.jaylynnconsulting.videoplayer

import android.view.View
import android.view.WindowInsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.IOException

/** Reports to the server, one after the other: they go on when the screen that sent them is gone. */
val reports = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

/** Keeps a screen's content clear of the status bar, the camera and the car's own buttons at the side. */
fun View.clearOfBars() {
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            view.setPadding(left + i.left, top + i.top, right + i.right, bottom + i.bottom)
        } else {
            @Suppress("DEPRECATION")
            view.setPadding(
                left + insets.systemWindowInsetLeft, top + insets.systemWindowInsetTop,
                right + insets.systemWindowInsetRight, bottom + insets.systemWindowInsetBottom,
            )
        }
        insets
    }
}

/** What went wrong, for the screen. */
fun Exception.said(): String = when (this) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException,
    -> "Can't reach the server. Is it on, and is the phone connected?"
    is javax.net.ssl.SSLException -> "The server's secure connection (https) isn't valid."
    is IOException -> message ?: "Something went wrong with the connection."
    else -> "The server gave an answer this app doesn't understand."
}
