package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView

/** The start screen: the servers added, YouTube, and a tile to add a server. */
class MainActivity : Activity() {
    private class Tile(val name: String, val detail: String, val color: Int, val icon: Int, val open: () -> Unit)

    private var tiles = emptyList<Tile>()
    private lateinit var speedPermissionButton: Button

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
        speedPermissionButton = findViewById(R.id.speed_permission)
        speedPermissionButton.setOnClickListener {
            Log.i(TAG, "Requesting car speed permission from the phone")
            requestPermissions(arrayOf(CAR_SPEED_PERMISSION), SPEED_PERMISSION_REQUEST)
        }
        findViewById<GridView>(R.id.grid).apply {
            adapter = this@MainActivity.adapter
            setOnItemClickListener { _, _, at, _ -> tiles[at].open() }
        }
    }

    override fun onStart() {
        super.onStart()
        updateSpeedPermissionButton()
        tiles = Servers(this).list().map { server ->
            val color = if (server.kind == Kind.PLEX) R.color.plex else R.color.jellyfin
            val icon = if (server.kind == Kind.PLEX) R.drawable.ic_plex else R.drawable.ic_jellyfin
            Tile(server.name, server.kind.label, color, icon) {
                startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.SERVER, server.id).putExtra(LibraryActivity.NAME, server.name))
            }
        } + Tile("YouTube", getString(R.string.youtube_detail), R.color.youtube, R.drawable.ic_youtube, ::youTube) +
            Tile(getString(R.string.add_server), "Plex or Jellyfin", R.color.add, R.drawable.ic_add, ::add)
        adapter.notifyDataSetChanged()
    }

    @Deprecated("Deprecated in Android")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == SPEED_PERMISSION_REQUEST) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            Log.i(TAG, "Phone car speed permission result: granted=$granted")
            updateSpeedPermissionButton()
        }
    }

    private fun updateSpeedPermissionButton() {
        speedPermissionButton.visibility = if (checkSelfPermission(CAR_SPEED_PERMISSION) == PackageManager.PERMISSION_GRANTED) View.GONE else View.VISIBLE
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

    companion object {
        private const val TAG = "MainActivity"
        private const val CAR_SPEED_PERMISSION = "com.google.android.gms.permission.CAR_SPEED"
        private const val SPEED_PERMISSION_REQUEST = 7001
    }
}
