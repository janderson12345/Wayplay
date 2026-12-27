package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Fills the grid: a picture, the name, and a bar for how far it was watched. */
class Posters(
    private val screen: Activity, private val api: Source, private val server: String, private val scope: CoroutineScope,
) : BaseAdapter() {
    var items: List<Item> = emptyList()
        private set

    private class Cell(val view: View) {
        val image: ImageView = view.findViewById(R.id.image)
        val name: TextView = view.findViewById(R.id.name)
        val detail: TextView = view.findViewById(R.id.detail)
        val progress: ProgressBar = view.findViewById(R.id.progress)
        var loading: Job? = null
    }

    fun show(items: List<Item>) {
        this.items = items
        notifyDataSetChanged()
    }

    override fun getCount() = items.size
    override fun getItem(at: Int) = items[at]
    override fun getItemId(at: Int) = at.toLong()

    override fun getView(at: Int, old: View?, parent: ViewGroup): View {
        val cell = old?.tag as? Cell
            ?: Cell(screen.layoutInflater.inflate(R.layout.item_poster, parent, false)).also { it.view.tag = it }
        val item = items[at]
        cell.name.text = item.name
        cell.detail.text = if (item.watched) listOf(item.detail, "✓").filter { it.isNotEmpty() }.joinToString(" ") else item.detail
        cell.progress.visibility = if (item.resumeMs > 0 && item.lengthMs > 0) View.VISIBLE else View.INVISIBLE
        if (item.lengthMs > 0) cell.progress.progress = (item.resumeMs * 100 / item.lengthMs).toInt()

        cell.loading?.cancel()
        val path = item.imagePath
        val known = path?.let { pictures[server + it] }
        cell.image.setImageBitmap(known)
        if (path != null && known == null) {
            cell.loading = scope.launch {
                val picture = withContext(Dispatchers.IO) {
                    runCatching { api.image(path).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
                } ?: return@launch
                pictures.put(server + path, picture)
                cell.image.setImageBitmap(picture)
            }
        }
        return cell.view
    }

    private companion object {
        val pictures = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    }
}
