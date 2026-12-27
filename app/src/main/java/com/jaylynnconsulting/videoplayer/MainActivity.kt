package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.TextView

/** The start screen: the servers added, YouTube, and a tile to add a server. */
class MainActivity : Activity() {
    private class Tile(val name: String, val detail: String, val color: Int, val open: () -> Unit)

    private var tiles = emptyList<Tile>()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = tiles.size
        override fun getItem(at: Int) = tiles[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun getView(at: Int, old: View?, parent: ViewGroup): View {
            val view = old ?: layoutInflater.inflate(R.layout.item_tile, parent, false)
            val tile = tiles[at]
            view.findViewById<View>(R.id.tile).setBackgroundColor(getColor(tile.color))
            view.findViewById<TextView>(R.id.name).text = tile.name
            view.findViewById<TextView>(R.id.detail).text = tile.detail
            return view
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).clearOfBars()
        findViewById<GridView>(R.id.grid).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, at, _ -> tiles[at].open() }
        }
    }

    override fun onStart() {
        super.onStart()
        tiles = Servers(this).list().map { server ->
            val color = if (server.kind == Kind.PLEX) R.color.plex else R.color.jellyfin
            Tile(server.name, server.kind.label, color) {
                startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.SERVER, server.id).putExtra(LibraryActivity.NAME, server.name))
            }
        } + Tile("YouTube", getString(R.string.youtube_detail), R.color.youtube, ::youTube) +
            Tile(getString(R.string.add_server), "Plex or Jellyfin", R.color.add, ::add)
        adapter.notifyDataSetChanged()
    }

    private fun add() {
        AlertDialog.Builder(this)
            .setTitle(R.string.add_server)
            .setItems(Kind.entries.map { it.label }.toTypedArray()) { _, at ->
                startActivity(Intent(this, SignInActivity::class.java).putExtra(SignInActivity.KIND, Kind.entries[at].name))
            }
            .show()
    }

    /** Google's own app, with the user's account in it. In the car, where one app can't open another, its site instead. */
    private fun youTube() {
        @Suppress("DEPRECATION")
        if (windowManager.defaultDisplay.displayId != Display.DEFAULT_DISPLAY) return startActivity(Intent(this, YouTubeActivity::class.java))
        val open = packageManager.getLaunchIntentForPackage("com.google.android.youtube") ?: return say(R.string.no_youtube)
        startActivity(open)
    }

    private fun say(text: Int) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }
}
