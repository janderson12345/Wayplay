package com.jaylynnconsulting.videoplayer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView

/** The start screen: the servers added and a tile to add a server. */
class MainActivity : Activity() {
    private class Tile(val name: String, val detail: String, val color: Int, val icon: Int, val open: () -> Unit)

    private var tiles = emptyList<Tile>()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = tiles.size
        override fun getItem(at: Int) = tiles[at]
        override fun getItemId(at: Int) = at.toLong()
        override fun getView(at: Int, old: View?, parent: ViewGroup): View {
            val view = old ?: layoutInflater.inflate(R.layout.item_tile, parent, false)
            val tile = tiles[at]
            view.findViewById<ImageView>(R.id.icon).apply {
                setImageResource(tile.icon)
                imageTintList = android.content.res.ColorStateList.valueOf(getColor(tile.color))
            }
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
        // The car map needs the phone's location; Android may block asking from the car itself.
        if (!hasLocationPermission()) {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                LOCATION_PERMISSION_REQUEST,
            )
        }
    }

    companion object {
        const val LOCATION_PERMISSION_REQUEST = 1
        const val OPEN_ADD_SERVER = "open_add_server"
    }

    override fun onStart() {
        super.onStart()
        tiles = Servers(this).list().map { server ->
            val color = if (server.kind == Kind.PLEX) R.color.plex else R.color.jellyfin
            val icon = if (server.kind == Kind.PLEX) R.drawable.ic_plex else R.drawable.ic_jellyfin
            Tile(server.name, server.kind.label, color, icon) {
                startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.SERVER, server.id).putExtra(LibraryActivity.NAME, server.name))
            }
        } + Tile(getString(R.string.add_server), "Plex or Jellyfin", R.color.add, R.drawable.ic_add, ::add)
        adapter.notifyDataSetChanged()
        showRequestedAddDialog(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showRequestedAddDialog(intent)
    }

    private fun showRequestedAddDialog(intent: Intent) {
        if (!intent.getBooleanExtra(OPEN_ADD_SERVER, false)) return
        intent.removeExtra(OPEN_ADD_SERVER)
        findViewById<View>(R.id.root).post {
            if (!isFinishing) add()
        }
    }

    private fun add() {
        AlertDialog.Builder(this)
            .setTitle(R.string.add_server)
            .setItems(Kind.entries.map { it.label }.toTypedArray()) { _, at ->
                startActivity(Intent(this, SignInActivity::class.java).putExtra(SignInActivity.KIND, Kind.entries[at].name))
            }
            .show()
    }

}
