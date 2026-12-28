package com.jaylynnconsulting.videoplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** Pictures from a server. A small file can hold an enormous picture, so its size is looked at before it's opened. */
object Pictures {
    /** Room for twice the 480 x 480 asked for, each way. */
    private const val MOST_PIXELS = 960L * 960

    /** How many times smaller to open it, a power of two; null when it isn't a picture. */
    fun shrink(width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0) return null
        var by = 1
        while ((width.toLong() / by) * (height.toLong() / by) > MOST_PIXELS) by *= 2
        return by
    }

    private fun size(bytes: ByteArray) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, this)
    }

    fun open(bytes: ByteArray): Bitmap? {
        val size = size(bytes)
        val by = shrink(size.outWidth, size.outHeight) ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = by })
    }

    /** For a picture that is handed on as it is, and opened elsewhere. */
    fun fits(bytes: ByteArray): Boolean = size(bytes).let { shrink(it.outWidth, it.outHeight) == 1 }
}
