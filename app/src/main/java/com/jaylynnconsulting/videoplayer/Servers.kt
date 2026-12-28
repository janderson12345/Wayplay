package com.jaylynnconsulting.videoplayer

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.os.Build
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class Kind(val label: String) { PLEX("Plex"), JELLYFIN("Jellyfin") }

/** A server that was added. [id] is the app's own. */
data class Saved(val id: String, val kind: Kind, val name: String)

/** The servers added and their sign-ins, kept in the app's private storage and out of backups. Passwords are never seen. */
class Servers(context: Context) {
    private val kept = context.applicationContext.getSharedPreferences("servers", Context.MODE_PRIVATE)
    private val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)

    fun observe(listener: SharedPreferences.OnSharedPreferenceChangeListener) = kept.registerOnSharedPreferenceChangeListener(listener)
    fun stopObserving(listener: SharedPreferences.OnSharedPreferenceChangeListener) = kept.unregisterOnSharedPreferenceChangeListener(listener)

    val client: Client
        get() {
            val id = kept.getString("device", null)
                ?: UUID.randomUUID().toString().also { kept.edit { putString("device", it) } }
            return Client(Build.MODEL, id, BuildConfig.VERSION_NAME)
        }

    /** The Jellyfin address typed last, to not type it again after a mistake. */
    var typed: String
        get() = kept.getString("typed", null).orEmpty()
        set(value) = kept.edit { putString("typed", value) }

    private fun all() = JSONArray(kept.getString("list", null) ?: "[]").objects()
    private fun keep(list: List<JSONObject>) = kept.edit { putString("list", JSONArray(list).toString()) }

    fun list(): List<Saved> = all().map { Saved(it.getString("id"), Kind.valueOf(it.getString("kind")), it.getString("name")) }

    fun addJellyfin(about: Jellyfin.About?, address: String, login: Login) {
        val id = add(
            JSONObject().put("kind", Kind.JELLYFIN.name).put("name", about?.name ?: Kind.JELLYFIN.label)
                .put("server", address).put("token", login.token).put("user", login.userId),
        )
        kept.edit { putString(ownId(id), about?.id) }
    }

    fun addPlex(server: PlexServer, account: String) { add(plex(server).put("account", account)) }

    /** Where a Jellyfin server's own id is kept. (Apart from the list: a change there makes the car's library start over.) */
    private fun ownId(id: String) = "jellyfin-$id"

    private fun plex(server: PlexServer) = JSONObject().put("kind", Kind.PLEX.name).put("name", server.name)
        .put("server", server.id).put("token", server.token)
        .put("addresses", JSONArray(server.addresses)).put("relays", JSONArray(server.relays))

    /** Signing in again to a server that was already there replaces it. */
    private fun add(new: JSONObject): String {
        val same = { it: JSONObject -> it.text("kind") == new.text("kind") && it.text("server") == new.text("server") }
        val id = all().firstOrNull(same)?.getString("id") ?: UUID.randomUUID().toString()
        open.remove(id)
        keep(all().filterNot(same) + new.put("id", id))
        return id
    }

    fun remove(id: String) {
        open.remove(id)
        keep(all().filterNot { it.getString("id") == id })
        kept.edit { remove(ownId(id)) }
    }

    /** The server, signed in; null when it was removed. The same one each time: Plex remembers which address answered. */
    fun source(id: String): Source? = open[id] ?: all().firstOrNull { it.getString("id") == id }?.let { json ->
        val token = json.getString("token")
        when (Kind.valueOf(json.getString("kind"))) {
            Kind.JELLYFIN -> Jellyfin(
                json.getString("server"), client, Login(token, json.getString("user")),
                Known(
                    network = { connectivity?.activeNetwork },
                    id = { kept.getString(ownId(id), null) },
                    keep = { own -> kept.edit { putString(ownId(id), own) } },
                ),
            )
            Kind.PLEX -> {
                val server = PlexServer(json.getString("server"), json.getString("name"), token, json.texts("addresses"), json.texts("relays"))
                Plex(server, client) { renewed(server.id, json.getString("account")) }
            }
        }
    }?.also { open[id] = it }

    /** The Plex server's addresses as plex.tv knows them now. */
    private fun renewed(server: String, account: String): PlexServer? {
        val new = PlexAccount(client).servers(account).firstOrNull { it.id == server } ?: return null
        keep(all().map { if (it.text("server") == server) plex(new).put("account", account).put("id", it.getString("id")) else it })
        return new
    }

    private fun JSONObject.texts(name: String) = optJSONArray(name).let { a -> if (a == null) emptyList() else (0 until a.length()).map(a::getString) }

    private companion object { val open = ConcurrentHashMap<String, Source>() }
}
