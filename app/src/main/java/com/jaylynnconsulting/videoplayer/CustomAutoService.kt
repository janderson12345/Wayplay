package com.jaylynnconsulting.videoplayer

import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer
import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodecList
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.SessionCommand
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Owns the app's only player, so the sound can go on when the player's screen is gone. [PlayerActivity] connects to it
 * and only says which film; the address, the sign-in, the place reached and the next episode are looked after here.
 */
@OptIn(UnstableApi::class)
class CustomAutoService : MediaLibraryService() {
    /** What is on: goes along with the item in the player. */
    private class Playing(val server: String, val api: Source, val item: Item, val stream: Stream, val poster: ByteArray, val useCarPoster: Boolean = false)

    private val scope = MainScope()
    private var work: Job? = null
    private var session: MediaLibrarySession? = null
    private lateinit var player: ExoPlayer
    private var isDrivingMode = false
	@Volatile private var isCarConnected = false
	private var snapshotDiagnosticLogged = false
	private var carConnection: CarConnection? = null
	private val carConnectionObserver = Observer<Int> { type ->
		// PROJECTION = phone → Android Auto, NATIVE = AAOS
		val inCar = type == CarConnection.CONNECTION_TYPE_PROJECTION ||
			type == CarConnection.CONNECTION_TYPE_NATIVE
		val connectionChanged = isCarConnected != inCar
		isCarConnected = inCar
		if (!inCar) setDrivingMode(false)
		if (connectionChanged) {
			Log.i(TAG, "Car connection changed: $inCar")
			player.currentMediaItem.playing()?.let { updateSessionArtwork(it, useCarPoster = inCar) }
		}
	}

    /** The server playing now, and its address. (Read by the player's loading threads.) */
    @Volatile private var signIn: Pair<String, Source>? = null

	/** Optional: supplies a JPEG/PNG of the current video frame (from PlayerActivity). */
	@Volatile var frameCaptor: (suspend () -> ByteArray?)? = null
	private var snapshotJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        carConnection = CarConnection(applicationContext)
        instance = this
        // The sign-in goes along to that server only, also when a playlist names another.
        val source = ResolvingDataSource.Factory(DefaultHttpDataSource.Factory()) { spec ->
            val (base, api) = signIn ?: return@Factory spec
            if (spec.uri.toString().startsWith("$base/")) spec.withAdditionalHeaders(api.headers) else spec
        }
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            // (True: it waits for calls and other apps that take the sound.)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        val open = PendingIntent.getActivity(this, 0, packageManager.getLaunchIntentForPackage(packageName), PendingIntent.FLAG_IMMUTABLE)
        session = MediaLibrarySession.Builder(this, player, callback).setSessionActivity(open).build()
        carConnection?.type?.observeForever(carConnectionObserver)
        scope.launch {
            while (true) {
                delay(10_000)
                if (player.isPlaying) report(Moment.GOING)
            }
        }
    }

    override fun onGetSession(controller: MediaSession.ControllerInfo): MediaLibrarySession? = session

	/** Platform token used by Android Auto's media playback template. */
	fun platformSessionToken(): android.media.session.MediaSession.Token? = session?.platformToken

    override fun onDestroy() {
        scope.cancel()
        report(Moment.STOP)
        session?.release()
        session = null
        player.removeListener(listener)
        player.release()
        instance = null
        carConnection?.type?.removeObserver(carConnectionObserver)
        carConnection = null
        super.onDestroy()
    }

    private val callback = object : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = MediaItem.Builder()
                .setMediaId(LIBRARY_ROOT)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(getString(R.string.app_name))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .build(),
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = if (parentId == LIBRARY_ROOT && page == 0) {
                player.currentMediaItem?.let { ImmutableList.of(it) } ?: ImmutableList.of()
            } else {
                ImmutableList.of()
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(children, params))
        }

        /** A screen asks for a film by its server and id: that is looked up before the player gets it. */
        override fun onSetMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long,
        ): ListenableFuture<MediaItemsWithStartPosition> {
            val answer = SettableFuture.create<MediaItemsWithStartPosition>()
            work?.cancel()
            work = scope.launch {
                try {
                    val wanted = mediaItems.singleOrNull()
                    val server = wanted?.requestMetadata?.extras?.getString(SERVER) ?: throw IOException("Nothing to play")
                    val playing = find(server, wanted.mediaId)
                    val from = if (startPositionMs == C.TIME_UNSET) playing.item.resumeMs else startPositionMs
                    answer.set(MediaItemsWithStartPosition(listOf(playing.forPlayer()), 0, from))
                } catch (e: CancellationException) {
                    answer.cancel(false)
                    throw e
                } catch (e: Exception) {
                    tell(FAILED, e.said())
                    answer.setException(e)
                }
            }
            return answer
        }
    }

    /** For what has no poster, or one that is too big: the app's own picture. */
    private val fallbackPoster by lazy {
        ByteArrayOutputStream().also {
            getDrawable(R.drawable.ic_app)!!.toBitmap(480, 480).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
    }

    private suspend fun find(server: String, id: String): Playing = withContext(Dispatchers.IO) {
        val api = Servers(this@CustomAutoService).source(server) ?: throw IOException("This server was removed")
        val item = api.item(id)
        val poster = async { item.imagePath?.let { runCatching { api.image(it) }.getOrNull() } }
        val stream = api.stream(id, codecs)
        signIn = api.base to api
        // (It goes from one process to another with the title: a very big one wouldn't fit.)
        Playing(server, api, item, stream, poster.await()?.takeIf { it.size <= MAX_POSTER } ?: fallbackPoster, isCarConnected)
    }

    private fun Playing.forPlayer() = MediaItem.Builder()
        .setMediaId(item.id)
        .setTag(this)
        .setUri(stream.url)
        .setMimeType(if (stream.hls) MimeTypes.APPLICATION_M3U8 else null)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(Bundle().apply { putString(SERVER, server) }).build())
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(item.name).setArtist(item.detail)
                .setArtworkData(getDynamicPoster(), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                .setIsBrowsable(false).setIsPlayable(true).build(),
        )
        .setSubtitleConfigurations(
            stream.subtitles.map {
                MediaItem.SubtitleConfiguration.Builder(it.url.toUri())
                    .setMimeType(it.mime)
                    .setLanguage(it.language)
                    .setLabel(it.label)
                    .setSelectionFlags(if (it.selected) C.SELECTION_FLAG_DEFAULT else 0)
                    .build()
            },
        )
        .build()

    private fun Playing.getDynamicPoster(): ByteArray {
        return if (useCarPoster) {
            getDrivingModePoster() ?: poster
        } else {
            poster
        }
    }

    /** Simple high-contrast title card used while driving / on Android Auto. */
    private fun Playing.getDrivingModePoster(): ByteArray? {
        return try {
            val size = 480
            val bitmap = createBitmap(size, size)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.BLACK)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                textSize = 42f
            }
            // A title too long for the card: the server's poster is used instead.
            if (paint.measureText(item.name) > size - 40) return null
            canvas.drawText(item.name, size / 2f, size / 2f, paint)

            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, out)
                out.toByteArray()
            }
        } catch (e: Exception) {
            null // fall back to the original poster
        }
    }

    private fun MediaItem?.playing() = this?.localConfiguration?.tag as? Playing

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(item: MediaItem?, reason: Int) = report(Moment.START)

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (player.playbackState == Player.STATE_READY) report(Moment.GOING)
        }

        /** Taken out of the player, for another or for none: this is how far it came. */
        override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_REMOVE) report(Moment.STOP, old.mediaItem.playing(), old.positionMs)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) player.currentMediaItem.playing()?.let(::next)
        }
    }

    private fun next(last: Playing) {
        work?.cancel()
        work = scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { runCatching { last.api.nextEpisode(last.item) }.getOrNull() }
                if (next == null) {
                    player.clearMediaItems()
                    tell(FINISHED)
                } else {
                    player.setMediaItem(find(last.server, next.id).forPlayer(), 0)
                    player.prepare()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                tell(FAILED, e.said())
            }
        }
    }

    private fun report(moment: Moment, playing: Playing? = player.currentMediaItem.playing(), at: Long = player.currentPosition) {
        playing ?: return
        val paused = !player.isPlaying
        // (Only a report: if it doesn't arrive, the film goes on.)
        reports.launch {
            runCatching { playing.api.report(moment, playing.item, playing.stream, at, paused) }
                .fold(onSuccess = {}, onFailure = {})
        }
    }

    private fun tell(what: String, message: String? = null) {
        session?.broadcastCustomCommand(SessionCommand(what, Bundle.EMPTY), Bundle().apply { putString(MESSAGE, message) })
    }

    /** Call this method when driving mode is detected */
	fun setDrivingMode(isDriving: Boolean) {
		if (isDrivingMode == isDriving) return
		isDrivingMode = isDriving
		Log.i(TAG, "Driving mode changed: $isDriving")
		if (isDriving) startSnapshotLoop() else {
			stopSnapshotLoop()
			player.currentMediaItem.playing()?.let { updateSessionArtwork(it, useCarPoster = isCarConnected) }
		}
	}

	private fun startSnapshotLoop() {
		snapshotJob?.cancel()
		snapshotDiagnosticLogged = false
		snapshotJob = scope.launch {
			var lastArtworkUpdateMs = 0L
			while (isActive && isDrivingMode) {
				val frame = try {
					frameCaptor?.invoke()
				} catch (e: CancellationException) {
					throw e
				} catch (_: Exception) {
					null
				}
				if (!snapshotDiagnosticLogged) {
					Log.i(TAG, "First motion snapshot: ${frame?.size ?: 0} bytes; zero means poster fallback")
					snapshotDiagnosticLogged = true
				}
				val now = SystemClock.elapsedRealtime()
				if (frame != null && now - lastArtworkUpdateMs >= SNAPSHOT_ARTWORK_INTERVAL_MS) {
					player.currentMediaItem.playing()?.let { playing -> updateArtworkBytes(playing, frame) }
					lastArtworkUpdateMs = now
				}
				delay(SNAPSHOT_CAPTURE_INTERVAL_MS)
			}
		}
	}

	private fun stopSnapshotLoop() {
		snapshotJob?.cancel()
		snapshotJob = null
	}

	private fun updateArtworkBytes(playing: Playing, artwork: ByteArray) {
		val index = player.currentMediaItemIndex
		if (index == C.INDEX_UNSET) return
		val metadata = MediaMetadata.Builder().setTitle(playing.item.name).setArtist(playing.item.detail)
			.setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
		val updatedItem = player.currentMediaItem!!.buildUpon().setTag(playing.copy(useCarPoster = true))
			.setMediaMetadata(metadata).build()
		val position = player.currentPosition
		player.replaceMediaItem(index, updatedItem)
		player.seekTo(position)
	}

    private fun updateSessionArtwork(playing: Playing, useCarPoster: Boolean) {
        val index = player.currentMediaItemIndex
        if (index == C.INDEX_UNSET) return

        val updatedPlaying = playing.copy(useCarPoster = useCarPoster)
        val metadata = MediaMetadata.Builder()
            .setTitle(playing.item.name)
            .setArtist(playing.item.detail)
            .setArtworkData(updatedPlaying.getDynamicPoster(), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()

        val updatedItem = player.currentMediaItem!!
            .buildUpon()
            .setTag(updatedPlaying)
            .setMediaMetadata(metadata)
            .build()

        // Preserve playback position while swapping the item
        val position = player.currentPosition
        player.replaceMediaItem(index, updatedItem)
        player.seekTo(position)
    }

    // Helper method to copy Playing object with the current Android Auto artwork mode
    private fun Playing.copy(useCarPoster: Boolean = this.useCarPoster): Playing {
        return Playing(server, api, item, stream, poster, useCarPoster)
    }

    companion object {
		private const val TAG = "CustomAutoService"
		@Volatile var instance: CustomAutoService? = null
		private set

		/** In a request: the server's id in [Servers]. */
        const val SERVER = "server"

        /** Told to the screen: the last one is over; or it can't be played, with a [MESSAGE]. */
        const val FINISHED = "finished"
        const val FAILED = "failed"
        const val MESSAGE = "message"

        private const val MAX_POSTER = 300 * 1024
		private const val LIBRARY_ROOT = "video-player-root"
		private const val SNAPSHOT_CAPTURE_INTERVAL_MS = 500L
		private const val SNAPSHOT_ARTWORK_INTERVAL_MS = 1_000L

        private val codecs by lazy {
            val types = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }.flatMap { it.supportedTypes.toList() }.map { it.lowercase() }.toSet()
            Codecs { it in types }
        }
    }
}
