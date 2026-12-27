package com.jaylynnconsulting.videoplayer

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Adds a server. Both kinds sign in with a code shown here and approved elsewhere, so no password is typed in this app:
 * Jellyfin's Quick Connect, after typing the server's address, or plex.tv/link.
 */
class SignInActivity : Activity() {
    private val scope = MainScope()
    private var work: Job? = null
    private lateinit var servers: Servers
    private lateinit var kind: Kind
    private lateinit var address: EditText
    private lateinit var code: TextView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_sign_in)
        findViewById<View>(R.id.root).clearOfBars()
        servers = Servers(this)
        kind = Kind.valueOf(intent.getStringExtra(KIND) ?: return finish())
        findViewById<TextView>(R.id.title).text = getString(R.string.add_kind, kind.label)
        code = findViewById(R.id.code)
        status = findViewById(R.id.status)
        address = findViewById(R.id.address)
        if (kind == Kind.JELLYFIN) {
            if (savedInstanceState == null) address.setText(servers.typed)
        } else {
            address.visibility = View.GONE
        }
        findViewById<Button>(R.id.connect).setOnClickListener { connect() }
        if (kind == Kind.PLEX) connect()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun connect() {
        work?.cancel()
        code.text = ""
        status.setText(R.string.connecting)
        work = scope.launch {
            try {
                if (kind == Kind.PLEX) plex() else jellyfin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Address.Refused) {
                status.text = e.message
            } catch (e: Exception) {
                code.text = ""
                status.text = e.said()
            }
        }
    }

    private suspend fun jellyfin() {
        val typed = address.text.toString()
        val base = Address.parse(typed)
        servers.typed = typed
        val visitor = Jellyfin(base, servers.client)
        val asked = try {
            withContext(Dispatchers.IO) { visitor.startQuickConnect() }
        } catch (_: SignedOut) {
            status.setText(R.string.quick_connect_off)   // how Jellyfin answers when it's turned off
            return
        }
        show(asked.code, R.string.approve_jellyfin)
        val login = approved { visitor.finishQuickConnect(asked) } ?: return
        val name = withContext(Dispatchers.IO) { runCatching { visitor.name() }.getOrDefault(kind.label) }
        servers.addJellyfin(name, base, login)
        finish()
    }

    private suspend fun plex() {
        val account = PlexAccount(servers.client)
        val asked = withContext(Dispatchers.IO) { account.start() }
        show(asked.code, R.string.approve_plex)
        val token = approved { account.finish(asked) } ?: return
        code.text = ""
        status.setText(R.string.finding_servers)
        val found = withContext(Dispatchers.IO) { account.servers(token) }
        when (found.size) {
            0 -> status.setText(R.string.no_plex_server)
            1 -> add(found[0], token)
            else -> AlertDialog.Builder(this)
                .setTitle(R.string.which_server)
                .setItems(found.map { it.name }.toTypedArray()) { _, at -> add(found[at], token) }
                .setOnCancelListener { finish() }
                .show()
        }
    }

    private fun add(server: PlexServer, account: String) {
        servers.addPlex(server, account)
        finish()
    }

    private fun show(text: String, how: Int) {
        code.text = text
        status.setText(how)
    }

    /** Asks every 3 seconds, for 10 minutes. Null, and said so, when the code wasn't used in time. */
    private suspend fun <T : Any> approved(check: () -> T?): T? {
        repeat(200) {
            delay(3000)
            try {
                withContext(Dispatchers.IO) { check() }?.let { return it }
            } catch (_: java.net.SocketException) {
                // The connection comes and goes while switching apps to approve the code.
            } catch (_: java.net.UnknownHostException) {
            } catch (_: java.net.SocketTimeoutException) {
            }
        }
        code.text = ""
        status.setText(R.string.code_expired)
        return null
    }

    companion object { const val KIND = "kind" }
}
