package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import androidx.core.graphics.createBitmap
import androidx.core.view.isVisible
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** The screen of the player in [CustomAutoService]: it says which film, and shows the picture and the buttons. */
class PlayerActivity : Activity() {
    private var connection: ListenableFuture<MediaController>? = null
    private lateinit var view: PlayerView
    private lateinit var status: TextView
    private lateinit var back: View

    private lateinit var server: String
    private lateinit var itemId: String

    /** Just opened: the film starts by itself. Back on the screen later, whatever is on goes on. */
    private var fresh = true
    private var videoScreenVisible = true

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = intent.getStringExtra(SERVER) ?: return finish()
        itemId = savedInstanceState?.getString(ITEM) ?: intent.getStringExtra(ITEM) ?: return finish()
        fresh = savedInstanceState == null
        setContentView(R.layout.activity_player)
        view = findViewById(R.id.player)
        status = findViewById(R.id.status)
        back = findViewById(R.id.back)
        back.setOnClickListener { finish() }
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { showBack() })
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.apply {
                hide(WindowInsets.Type.systemBars())
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Log.i(TAG, "PlayerActivity onStart: finishing=$isFinishing, playerViewInitialized=${::view.isInitialized}")
        if (isFinishing) return
        videoScreenVisible = true
        CustomAutoService.instance?.setVideoScreenVisible(true)
        connection?.let { existing ->
            if (!existing.isCancelled) {
                if (existing.isDone) view.keepScreenOn = existing.get().isPlaying
                return
            }
        }
        say(getString(R.string.loading))
        val connection = MediaController.Builder(this, SessionToken(this, ComponentName(this, CustomAutoService::class.java)))
            .setListener(messages)
            .buildAsync()
        this.connection = connection
        connection.addListener({ if (this.connection == connection && !connection.isCancelled) connected(connection.get()) }, mainExecutor)
    }

    /** Closed: it stops. Only off the screen: the sound goes on, with its buttons among the notifications. */
    override fun onStop() {
        Log.i(TAG, "PlayerActivity onStop: finishing=$isFinishing, controllerConnected=${connection?.isDone == true && connection?.isCancelled == false}")
        if (isFinishing) {
            videoScreenVisible = true
            CustomAutoService.instance?.setVideoScreenVisible(true)
            connection?.let {
                if (it.isDone && !it.isCancelled) {
                    it.get().stop()
                    it.get().clearMediaItems()
                }
                if (::view.isInitialized) {
                    view.player = null
                    view.keepScreenOn = false
                }
                MediaController.releaseFuture(it)
            }
            connection = null
        } else {
            videoScreenVisible = false
            view.keepScreenOn = false
            CustomAutoService.instance?.setVideoScreenVisible(false)
        }
        super.onStop()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString(ITEM, itemId)
    }

    @OptIn(UnstableApi::class)
    private fun connected(player: MediaController) {
        view.player = player
        CustomAutoService.instance?.frameCaptor = { capturePlayerFrame() }
        CustomAutoService.instance?.setVideoScreenVisible(videoScreenVisible)
        Log.i(TAG, "Frame captor registered: service=${CustomAutoService.instance != null}, surface=${view.videoSurfaceView?.javaClass?.simpleName}, mediaItem=${player.currentMediaItem?.mediaId}, playing=${player.isPlaying}")
        view.setShowSubtitleButton(true)   // (also for the ones inside the video)
        view.keepScreenOn = player.isPlaying
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { view.keepScreenOn = isPlaying }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) say(null)
            }

            /** The next episode started. */
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) { item?.let { itemId = it.mediaId } }

            override fun onPlayerError(error: PlaybackException) = say(getString(R.string.cant_play, error.errorCodeName))
        })
        if (fresh || player.mediaItemCount == 0) {
            val extras = Bundle().apply { putString(CustomAutoService.SERVER, server) }
            player.setMediaItem(
                MediaItem.Builder().setMediaId(itemId)
                    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(extras).build())
                    .build(),
            )
            player.playWhenReady = fresh
            player.prepare()
            fresh = false
        } else {
            player.currentMediaItem?.let { itemId = it.mediaId }
            val error = player.playerError
            say(if (error != null) getString(R.string.cant_play, error.errorCodeName) else null)
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun capturePlayerFrame(): ByteArray? {
        val surface = view.videoSurfaceView as? android.view.SurfaceView ?: run {
            Log.w(TAG, "Motion snapshot unavailable: video view is not a SurfaceView; view=${view.videoSurfaceView?.javaClass?.name}, activityActive=${!isFinishing && !isDestroyed}")
            return null
        }
        val width = surface.width
        val height = surface.height
        if (width <= 0 || height <= 0) {
            Log.w(TAG, "Motion snapshot unavailable: video surface size is ${width}x$height, valid=${surface.holder.surface.isValid}, activityActive=${!isFinishing && !isDestroyed}")
            return null
        }
        val scale = minOf(480f / width, 480f / height, 1f)
        val bitmap = createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        return try {
            val result = suspendCancellableCoroutine { continuation ->
                android.view.PixelCopy.request(surface, android.graphics.Rect(0, 0, width, height), bitmap, { result ->
                    if (continuation.isActive) continuation.resume(result)
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            }
            if (result != android.view.PixelCopy.SUCCESS) {
                Log.w(TAG, "PixelCopy failed with result=$result, size=${width}x$height, surfaceValid=${surface.holder.surface.isValid}, activityActive=${!isFinishing && !isDestroyed}")
                return null
            }
            val bytes = withContext(Dispatchers.Default) {
                java.io.ByteArrayOutputStream().use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 70, out)
                    out.toByteArray()
                }
            }
            Log.i(TAG, "PixelCopy captured motion frame: size=${width}x$height, outputBytes=${bytes.size}, activityActive=${!isFinishing && !isDestroyed}")
            bytes
        } catch (e: Exception) {
            Log.e(TAG, "Motion frame capture threw ${e.javaClass.simpleName}; size=${width}x$height, surfaceValid=${surface.holder.surface.isValid}, activityActive=${!isFinishing && !isDestroyed}", e)
            null
        } finally { bitmap.recycle() }
    }

    private val messages = object : MediaController.Listener {
        override fun onCustomCommand(controller: MediaController, command: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
            when (command.customAction) {
                CustomAutoService.FINISHED -> finish()
                CustomAutoService.FAILED -> say(args.getString(CustomAutoService.MESSAGE))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    /** With the player's buttons, and while it's loading or can't play. */
    @OptIn(UnstableApi::class)
    private fun showBack() {
        back.visibility = if (view.isControllerFullyVisible || status.isVisible) View.VISIBLE else View.GONE
    }

    private fun say(text: String?) {
        status.text = text
        status.visibility = if (text == null) View.GONE else View.VISIBLE
        showBack()
    }

    companion object {
        private const val TAG = "PlayerActivity"
        const val SERVER = "server"
        const val ITEM = "item"
    }
}
