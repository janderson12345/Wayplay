package com.jaylynnconsulting.videoplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.View
import androidx.core.graphics.withTranslation
import androidx.media3.common.C
import androidx.media3.common.Player

internal fun Player.skipSeconds(seconds: Int) {
    if (!isCurrentMediaItemSeekable) return
    val end = duration.takeIf { it > 0 } ?: Long.MAX_VALUE
    seekTo((currentPosition + seconds * 1000L).coerceIn(0L, end))
}

/** Coordinates are shared by the projected video, the drawn controls and the host's tap callback. */
internal class MovieOverlay(context: Context) : View(context), Player.Listener {
    var onTrackMenu: ((Int) -> Unit)? = null
    companion object {
        const val BACK_SECONDS = 10
        const val FORWARD_SECONDS = 30
        private const val GOLD = 0xFFFFBC41.toInt()
    }

    private val area = Rect()
    private val safe = Rect()
    private val shade = LinearGradient(0f, -148f, 0f, 0f, Color.TRANSPARENT, 0xF5000000.toInt(), Shader.TileMode.CLAMP)
    private val back = RectF()
    private val play = RectF()
    private val forward = RectF()
    private val audio = RectF()
    private val captions = RectF()
    private val timeline = RectF()
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private var player: Player? = null
    private var shown = false
    private val hide = Runnable { if (player?.isPlaying == true) display(false) }
    private val update = object : Runnable {
        override fun run() {
            if (!shown || player == null) return
            invalidate()
            postDelayed(this, 500)
        }
    }

    init { visibility = GONE }

    fun setArea(bounds: Rect?) {
        if (bounds == null) area.setEmpty() else area.set(bounds)
        invalidate()
    }

    fun bind(next: Player?) {
        if (next === player) return
        player?.removeListener(this)
        player = next
        next?.addListener(this)
        visibility = if (next == null) GONE else VISIBLE
        display(next != null)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (shown || player?.playWhenReady == false) display(true)
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady) display(true)
    }

    private fun display(show: Boolean) {
        removeCallbacks(hide)
        removeCallbacks(update)
        shown = show
        animate().cancel()
        if (player == null) {
            alpha = 0f
            return
        }
        animate().alpha(if (show) 1f else 0f).setDuration(180).start()
        if (show) {
            update.run()
            if (player?.isPlaying == true) postDelayed(hide, 4000)
        }
    }

    fun tap(x: Float, y: Float) {
        val p = player ?: return
        if (!shown) return display(true)
        when {
            play.contains(x, y) -> if (p.playWhenReady) p.pause() else p.play()
            back.contains(x, y) -> p.skipSeconds(-BACK_SECONDS)
            forward.contains(x, y) -> p.skipSeconds(FORWARD_SECONDS)
            audio.contains(x, y) -> onTrackMenu?.invoke(C.TRACK_TYPE_AUDIO)
            captions.contains(x, y) -> onTrackMenu?.invoke(C.TRACK_TYPE_TEXT)
            timeline.contains(x, y) && p.isCurrentMediaItemSeekable && p.duration > 0 ->
                p.seekTo((p.duration * ((x - timeline.left) / timeline.width()).coerceIn(0f, 1f)).toLong())
            else -> return display(false)
        }
        if (player === p) display(true)
    }

    override fun onDraw(canvas: Canvas) {
        val p = player ?: return
        safe.set(0, 0, width, height)
        if (!area.isEmpty && !safe.intersect(area)) return
        val scale = minOf(resources.displayMetrics.density, safe.width() / 420f, safe.height() / 250f)
        if (scale <= 0f) return
        canvas.drawColor(0x42000000)
        canvas.withTranslation(safe.left.toFloat(), safe.top.toFloat()) {
            scale(scale, scale)
            drawControls(this, p, scale)
        }
    }

    private fun drawControls(canvas: Canvas, p: Player, scale: Float) {
        val w = safe.width() / scale
        val h = safe.height() / scale
        val center = w / 2
        val cy = (h - 52) / 2
        val bottom = h - 30
        fun target(rect: RectF, x: Float, y: Float, halfWidth: Float, halfHeight: Float) {
            rect.set(safe.left + (x - halfWidth) * scale, safe.top + (y - halfHeight) * scale,
                safe.left + (x + halfWidth) * scale, safe.top + (y + halfHeight) * scale)
        }
        paint.style = Paint.Style.FILL
        paint.shader = shade
        paint.color = Color.WHITE
        canvas.withTranslation(y = h) { drawRect(0f, -148f, w, 0f, paint) }
        paint.shader = null

        target(play, center, cy, 40f, 40f)
        target(back, center - 108, cy, 36f, 36f)
        target(forward, center + 108, cy, 36f, 36f)
        canvas.drawCircle(center, cy, 36f, paint)
        paint.color = Color.BLACK
        if (p.playWhenReady) {
            repeat(2) {
                val offset = it * 13f - 10f
                canvas.drawRoundRect(center + offset, cy - 13, center + offset + 7, cy + 13, 2f, 2f, paint)
            }
        } else {
            path.rewind()
            path.moveTo(center - 8, cy - 15)
            path.lineTo(center + 16, cy)
            path.lineTo(center - 8, cy + 15)
            path.close()
            canvas.drawPath(path, paint)
        }
        skip(canvas, center - 108, cy, BACK_SECONDS, false, p.isCurrentMediaItemSeekable)
        skip(canvas, center + 108, cy, FORWARD_SECONDS, true, p.isCurrentMediaItemSeekable)

        val row = h - 76
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = 21f
        val title = p.mediaMetadata.title ?: ""
        canvas.drawText(TextUtils.ellipsize(title, paint, w - 190, TextUtils.TruncateAt.END).toString(), 24f, row + 7, paint)
        target(audio, w - 116, row, 43f, 24f)
        target(captions, w - 46, row, 26f, 24f)
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 16f
        canvas.drawText(context.getString(R.string.car_audio), w - 116, row + 6, paint)
        paint.color = if (p.currentTracks.isTypeSelected(C.TRACK_TYPE_TEXT)) GOLD else Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        canvas.drawRoundRect(w - 64, row - 12, w - 28, row + 12, 4f, 4f, paint)
        paint.style = Paint.Style.FILL
        paint.textSize = 14f
        canvas.drawText("CC", w - 46, row + 5, paint)

        val duration = p.duration
        val position = p.currentPosition.coerceAtLeast(0L)
        paint.color = Color.WHITE
        paint.textSize = 15f
        canvas.drawText(DateUtils.formatElapsedTime(position / 1000), 52f, bottom + 5, paint)
        canvas.drawText(if (duration > 0) DateUtils.formatElapsedTime(duration / 1000) else "–:––", w - 52, bottom + 5, paint)
        val start = 96f
        val end = w - start
        target(timeline, center, bottom, center - start, 24f)
        paint.strokeWidth = 5f
        paint.color = 0x55FFFFFF
        canvas.drawLine(start, bottom, end, bottom, paint)
        if (duration > 0) {
            fun point(time: Long) = start + (end - start) * (time.toFloat() / duration).coerceIn(0f, 1f)
            paint.color = 0x99FFFFFF.toInt()
            canvas.drawLine(start, bottom, point(p.bufferedPosition), bottom, paint)
            paint.color = GOLD
            canvas.drawLine(start, bottom, point(position), bottom, paint)
            if (p.isCurrentMediaItemSeekable) canvas.drawCircle(point(position), bottom, 8f, paint)
        }
    }

    private fun skip(canvas: Canvas, x: Float, y: Float, seconds: Int, forward: Boolean, enabled: Boolean) {
        paint.color = 0x88000000.toInt()
        canvas.drawCircle(x, y, 29f, paint)
        paint.color = if (enabled) Color.WHITE else 0x66FFFFFF
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        canvas.withTranslation(x, y) {
            if (!forward) scale(-1f, 1f)
            drawArc(-17f, -17f, 17f, 17f, -32f, 312f, false, paint)
            drawLine(3f, -17f, -3f, -22f, paint)
            drawLine(3f, -17f, -3f, -12f, paint)
        }
        paint.style = Paint.Style.FILL
        paint.textSize = 14f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(seconds.toString(), x, y + 6, paint)
    }
}
