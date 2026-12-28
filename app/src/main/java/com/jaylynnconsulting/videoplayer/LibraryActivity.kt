package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AbsListView
import android.widget.GridView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A server's library as a grid of posters: first what was left halfway and the libraries, then what is inside one. */
class LibraryActivity : Activity() {
    private val scope = MainScope()
    private var loading: Job? = null
    private var api: Source? = null
    private lateinit var server: String
    private var folder: String? = null
    private var total = 0
    private lateinit var posters: Posters
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        server = intent.getStringExtra(SERVER) ?: return finish()
        val api = Servers(this).source(server) ?: return finish()
        this.api = api
        setContentView(R.layout.activity_library)
        findViewById<View>(R.id.root).clearOfBars()
        folder = intent.getStringExtra(FOLDER)
        findViewById<TextView>(R.id.title).text = intent.getStringExtra(NAME) ?: getString(R.string.app_name)
        status = findViewById(R.id.status)
        status.setOnClickListener { load(0) }
        findViewById<View>(R.id.remove).apply {
            visibility = if (folder == null) View.VISIBLE else View.GONE
            setOnClickListener { askRemove(api) }
        }
        posters = Posters(this, api, server, scope)
        findViewById<GridView>(R.id.grid).apply {
            adapter = posters
            setOnItemClickListener { _, _, at, _ -> open(posters.getItem(at)) }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScrollStateChanged(view: AbsListView, state: Int) = Unit
                override fun onScroll(view: AbsListView, first: Int, visible: Int, count: Int) {
                    if (count in 1 until total && first + visible > count - 12 && loading?.isActive != true) load(count)
                }
            })
        }
        if (folder != null) load(0)
    }

    /** Coming back from a film, the home screen shows where it was left. */
    override fun onStart() {
        super.onStart()
        if (api != null && folder == null) load(0)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun load(from: Int) {
        val api = api ?: return
        val folder = folder
        loading?.cancel()
        if (posters.count == 0) say(getString(R.string.loading))
        loading = scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    if (folder == null) api.home().let { Page(it, it.size) }
                    else api.children(folder, intent.getStringExtra(COLLECTION), from)
                }
                // (An empty page means the end, whatever total the server gave.)
                total = if (page.items.isEmpty()) 0 else page.total
                posters.show(if (from == 0) page.items else posters.items + page.items)
                say(if (posters.count == 0) getString(R.string.nothing_here) else null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: SignedOut) {
                total = 0
                say(getString(R.string.signed_out))
            } catch (e: Exception) {
                total = 0
                say(e.said() + "\n" + getString(R.string.tap_to_retry))
            }
        }
    }

    private fun say(text: String?) {
        status.text = text
        status.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private fun open(item: Item) {
        startActivity(
            if (item.folder) {
                Intent(this, LibraryActivity::class.java)
                    .putExtra(SERVER, server).putExtra(FOLDER, item.id).putExtra(NAME, item.name).putExtra(COLLECTION, item.collection)
            } else {
                Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.SERVER, server).putExtra(PlayerActivity.ITEM, item.id)
            },
        )
    }

    private fun askRemove(api: Source) {
        AlertDialog.Builder(this)
            .setTitle(R.string.remove_title)
            .setMessage(if (api is Plex) R.string.remove_message_plex else R.string.remove_message)
            .setPositiveButton(R.string.remove) { _, _ ->
                reports.launch {
                    runCatching { api.signOut() }.fold(onSuccess = {}, onFailure = {})
                }
                Servers(this).remove(server)
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    companion object {
        const val SERVER = "server"
        const val NAME = "name"
        private const val FOLDER = "folder"
        private const val COLLECTION = "collection"
    }
}
