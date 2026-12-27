package com.jaylynnconsulting.videoplayer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.car.app.CarContext
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * The head unit's way to choose something to watch: servers, what was left halfway and the
 * libraries, then the films and episodes. It only uses car list templates, so it needs no phone
 * screen; [onPlay] asks the player to start the chosen item.
 */
class CarLibrary(
    private val carContext: CarContext,
    private val onChanged: () -> Unit,
    private val onPlay: (server: String, item: Item) -> Unit,
    private val onAddServer: () -> Unit,
    private val onRemoveServer: (Saved) -> Unit,
) {
    private sealed class Level {
        abstract val title: String

        class Servers(override val title: String, val servers: List<Saved>) : Level()

        class Notice(override val title: String, val rowTitle: String, val rowText: String?) : Level()

        class Items(
            override val title: String,
            val server: String,
            val folder: String?,
            val collection: String?,
        ) : Level() {
            var items: List<Item> = emptyList()
            var total = 0
            var shown = PAGE_SIZE
            var loading = true
            var loadingMore = false
            var error: String? = null
            var moreError: String? = null
            var version = 0
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stack = ArrayDeque<Level>()
    private val posters = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private var started = false
    private var closed = false
    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var posterJob: Job? = null
    private val servers = Servers(carContext)
    private val serverChanges = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!closed && key == "list") refreshRoot()
    }

    fun isStarted() = started

    /** Starts at the servers (or the one server's home), once. */
    fun open() {
        if (closed || started) return
        started = true
        servers.observe(serverChanges)
        refreshRoot()
    }

    fun canGoBack(): Boolean = stack.size > 1

    fun back(): Boolean {
        if (stack.size <= 1) return false
        cancelLoads()
        stack.removeLast()
        notifyChanged()
        return true
    }

    fun close() {
        closed = true
        servers.stopObserving(serverChanges)
        cancelLoads()
        scope.cancel()
    }

    private fun refreshRoot() {
        cancelLoads()
        stack.clear()
        val servers = this.servers.list()
        when {
            servers.isEmpty() -> {
                stack.addLast(
                    Level.Notice(
                        carContext.getString(R.string.app_name),
                        carContext.getString(R.string.car_library_no_servers),
                        carContext.getString(R.string.car_library_no_servers_hint),
                    ),
                )
                notifyChanged()
            }

            servers.size == 1 -> {
                val server = servers.single()
                val level = Level.Items(server.name.ifBlank { server.kind.label }, server.id, null, null)
                stack.addLast(level)
                load(level)
            }

            else -> {
                stack.addLast(Level.Servers(carContext.getString(R.string.car_library_choose_server), servers))
                notifyChanged()
            }
        }
    }

    private fun load(level: Level.Items) {
        loadJob?.cancel()
        moreJob?.cancel()
        posterJob?.cancel()
        val version = ++level.version
        level.items = emptyList()
        level.total = 0
        level.shown = PAGE_SIZE
        level.loading = true
        level.loadingMore = false
        level.error = null
        level.moreError = null
        notifyChanged()
        loadJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    val api = Servers(carContext).source(level.server)
                        ?: throw IOException(carContext.getString(R.string.car_library_server_removed))
                    if (level.folder == null) api.home().let { Page(it, it.size) }
                    else api.children(level.folder, level.collection, 0)
                }
                if (version != level.version || stack.lastOrNull() !== level) return@launch
                level.loading = false
                level.items = page.items
                level.total = page.total
                level.error = null
                notifyChanged()
                loadPosters(level)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version != level.version || stack.lastOrNull() !== level) return@launch
                level.loading = false
                level.items = emptyList()
                level.total = 0
                level.error = errorText(e)
                notifyChanged()
            }
        }
    }

    private fun more(level: Level.Items) {
        if (level.loadingMore) return
        if (level.shown < level.items.size) {
            level.shown = minOf(level.items.size, level.shown + PAGE_SIZE)
            notifyChanged()
            loadPosters(level)
            return
        }
        val folder = level.folder ?: return
        if (level.items.size >= level.total) return
        level.loadingMore = true
        level.moreError = null
        notifyChanged()
        val version = level.version
        val start = level.items.size
        moreJob?.cancel()
        moreJob = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    val api = Servers(carContext).source(level.server)
                        ?: throw IOException(carContext.getString(R.string.car_library_server_removed))
                    api.children(folder, level.collection, start)
                }
                if (version != level.version || stack.lastOrNull() !== level) return@launch
                level.items = level.items + page.items
                // (An empty page means the end, whatever total the server gave.)
                level.total = if (page.items.isEmpty()) level.items.size else page.total
                level.loadingMore = false
                level.shown = minOf(level.items.size, level.shown + PAGE_SIZE)
                notifyChanged()
                loadPosters(level)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version != level.version || stack.lastOrNull() !== level) return@launch
                level.loadingMore = false
                level.moreError = errorText(e)
                notifyChanged()
            }
        }
    }

    private fun loadPosters(level: Level.Items) {
        posterJob?.cancel()
        val version = level.version
        val visible = level.items.take(minOf(level.shown, level.items.size))
        val missing = visible.filter { item ->
            val path = item.imagePath
            path != null && posters.get(posterKey(level.server, path)) == null
        }
        if (missing.isEmpty()) return
        posterJob = scope.launch {
            val loaded = coroutineScope {
                missing.mapNotNull { item ->
                    val path = item.imagePath ?: return@mapNotNull null
                    async {
                        val key = posterKey(level.server, path)
                        val bitmap = withContext(Dispatchers.IO) {
                            try {
                                loadThumbnail(level.server, path)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        }
                        key to bitmap
                    }
                }.awaitAll()
            }
            if (version != level.version || stack.lastOrNull() !== level) return@launch
            var added = false
            for ((key, bitmap) in loaded) {
                if (bitmap != null && posters.get(key) == null) {
                    posters.put(key, bitmap)
                    added = true
                }
            }
            if (added) notifyChanged()
        }
    }

    private fun loadThumbnail(server: String, path: String): Bitmap? {
        val api = Servers(carContext).source(server) ?: return null
        val bytes = api.image(path)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= POSTER_WIDTH && bounds.outHeight / (sample * 2) >= POSTER_HEIGHT) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val scale = minOf(
            POSTER_WIDTH.toFloat() / decoded.width,
            POSTER_HEIGHT.toFloat() / decoded.height,
            1f,
        )
        if (scale >= 1f) return decoded
        val scaled = decoded.scale(
            (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /** Builds the current list. [loading] shows the host's spinner while a chosen film is starting. */
    fun template(showBack: Boolean, loading: Boolean, loadingTitle: String?): Template {
        val level = stack.lastOrNull()
        val title = if (loading) {
            loadingTitle?.takeIf { it.isNotBlank() } ?: carContext.getString(R.string.loading)
        } else {
            level?.title ?: carContext.getString(R.string.app_name)
        }
        val header = Header.Builder()
            .setTitle(short(title, HEADER_MAX))
            .apply { if (showBack) setStartHeaderAction(Action.BACK) }
            .build()
        if (level == null || loading || (level is Level.Items && level.loading)) {
            return ListTemplate.Builder().setHeader(header).setLoading(true).build()
        }
        val list = ItemList.Builder()
        if (level !is Level.Items || level.folder == null) {
            list.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.add_server))
                    .addText(carContext.getString(R.string.car_server_setup))
                    .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_add)).build(), Row.IMAGE_TYPE_ICON)
                    .setOnClickListener { onAddServer() }
                    .build(),
            )
        }
        when (level) {
            is Level.Notice -> {
                val row = Row.Builder()
                    .setTitle(short(level.rowTitle, TITLE_MAX))
                    .apply { level.rowText?.let { addText(short(it, TEXT_MAX)) } }
                    .build()
                list.addItem(row)
            }

            is Level.Servers -> {
                for (server in level.servers) {
                    val iconRes = if (server.kind == Kind.PLEX) R.drawable.ic_plex else R.drawable.ic_jellyfin
                    val icon = CarIcon.Builder(IconCompat.createWithResource(carContext, iconRes)).build()
                    list.addItem(
                        Row.Builder()
                            .setTitle(short(server.name.ifBlank { server.kind.label }, TITLE_MAX))
                            .addText(server.kind.label)
                            .setImage(icon, Row.IMAGE_TYPE_ICON)
                            .setBrowsable(true)
                            .setOnClickListener { selectServer(server) }
                            .build(),
                    )
                }
            }

            is Level.Items -> {
                if (level.folder == null) {
                    servers.list().firstOrNull { it.id == level.server }?.let { server ->
                        list.addItem(Row.Builder()
                            .setTitle(carContext.getString(R.string.car_remove_server))
                            .setImage(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_car_remove)).build(), Row.IMAGE_TYPE_ICON)
                            .setOnClickListener { onRemoveServer(server) }
                            .build())
                    }
                }
                addItems(list, level)
            }
        }
        return ListTemplate.Builder()
            .setHeader(header)
            .setSingleList(list.build())
            .build()
    }

    private fun addItems(list: ItemList.Builder, level: Level.Items) {
        val error = level.error
        if (error != null && level.items.isEmpty()) {
            list.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_library_error))
                    .addText(short("$error ${carContext.getString(R.string.tap_to_retry)}", TEXT_MAX))
                    .setOnClickListener { load(level) }
                    .build(),
            )
            return
        }
        if (level.items.isEmpty()) {
            list.addItem(Row.Builder().setTitle(carContext.getString(R.string.nothing_here)).build())
            return
        }
        val visible = level.items.take(minOf(level.shown, level.items.size))
        for (item in visible) list.addItem(itemRow(level, item))
        when {
            level.loadingMore -> list.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.loading))
                    .setEnabled(false)
                    .build(),
            )

            level.moreError != null -> list.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_library_error))
                    .addText(short("${level.moreError} ${carContext.getString(R.string.tap_to_retry)}", TEXT_MAX))
                    .setOnClickListener { more(level) }
                    .build(),
            )

            canShowMore(level) -> list.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.car_library_more))
                    .setOnClickListener { more(level) }
                    .build(),
            )
        }
    }

    private fun itemRow(level: Level.Items, item: Item): Row {
        val builder = Row.Builder()
            .setTitle(short(item.name.ifBlank { carContext.getString(R.string.car_library_untitled) }, TITLE_MAX))
        subtitle(item)?.let { builder.addText(short(it, TEXT_MAX)) }
        val path = item.imagePath
        val bitmap = path?.let { posters.get(posterKey(level.server, it)) }
        if (bitmap != null) {
            builder.setImage(
                CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build(),
                Row.IMAGE_TYPE_MEDIUM,
            )
        }
        if (item.folder) builder.setBrowsable(true)
        builder.setOnClickListener {
            if (item.folder) {
                val next = Level.Items(
                    title = item.name.ifBlank { level.title },
                    server = level.server,
                    folder = item.id,
                    collection = item.collection,
                )
                cancelLoads()
                stack.addLast(next)
                load(next)
            } else {
                onPlay(level.server, item)
            }
        }
        return builder.build()
    }

    private fun subtitle(item: Item): String? {
        val parts = ArrayList<String>(2)
        if (item.detail.isNotBlank()) parts.add(item.detail)
        if (item.watched) parts.add(carContext.getString(R.string.car_library_watched))
        else if (item.resumeMs > 0 && item.lengthMs > 0) parts.add(carContext.getString(R.string.car_library_resume))
        return parts.joinToString(" · ").ifBlank { null }
    }

    private fun selectServer(server: Saved) {
        val level = Level.Items(server.name.ifBlank { server.kind.label }, server.id, null, null)
        cancelLoads()
        stack.addLast(level)
        load(level)
    }

    private fun canShowMore(level: Level.Items): Boolean =
        level.shown < level.items.size || (level.folder != null && level.items.size < level.total)

    private fun cancelLoads() {
        loadJob?.cancel()
        loadJob = null
        moreJob?.cancel()
        moreJob = null
        posterJob?.cancel()
        posterJob = null
    }

    private fun notifyChanged() {
        if (!closed) onChanged()
    }

    private fun errorText(e: Exception): String = when (e) {
        is SignedOut -> carContext.getString(R.string.signed_out)
        else -> e.said()
    }

    private fun posterKey(server: String, path: String) = "$server|$path"

    private fun short(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max - 1).trimEnd() + "…"

    private companion object {
        const val PAGE_SIZE = 8
        const val POSTER_WIDTH = 80
        const val POSTER_HEIGHT = 120
        const val HEADER_MAX = 60
        const val TITLE_MAX = 90
        const val TEXT_MAX = 120
    }
}
