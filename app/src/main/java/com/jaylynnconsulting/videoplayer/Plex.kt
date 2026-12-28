package com.jaylynnconsulting.videoplayer

import com.jaylynnconsulting.videoplayer.Http.query
import com.jaylynnconsulting.videoplayer.Http.segment
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** A Plex server as plex.tv lists it: it has several addresses, for at home and away. */
data class PlexServer(val id: String, val name: String, val token: String, val addresses: List<String>, val relays: List<String>)

private fun plexHeaders(client: Client, token: String?) = buildMap {
    put("Accept", "application/json")
    put("X-Plex-Product", Client.APP)
    put("X-Plex-Version", Http.plain(client.version))
    put("X-Plex-Client-Identifier", Http.plain(client.deviceId))
    put("X-Plex-Device", Http.plain(client.device))
    put("X-Plex-Device-Name", Http.plain(client.device))
    put("X-Plex-Platform", "Android")
    if (token != null) put("X-Plex-Token", Http.plain(token))
}

/** Signing in at plex.tv: a code is shown here and typed at plex.tv/link. Then the servers that account can use. */
class PlexAccount(private val client: Client, private val site: String = "https://plex.tv") {
    data class Code(val code: String, val id: Long)

    fun start(): Code {
        val answer = JSONObject(Http.text("POST", "$site/api/v2/pins", plexHeaders(client, null)))
        return Code(answer.getString("code"), answer.getLong("id"))
    }

    /** The account's token, or null while the code waits. */
    fun finish(code: Code): String? =
        JSONObject(Http.text("GET", "$site/api/v2/pins/${code.id}", plexHeaders(client, null))).text("authToken")

    fun servers(token: String): List<PlexServer> {
        val url = "$site/api/v2/resources" + query("includeHttps" to "1", "includeRelay" to "1")
        return JSONArray(Http.text("GET", url, plexHeaders(client, token))).objects()
            .filter { "server" in it.text("provides").orEmpty().split(",") }
            .mapNotNull { server ->
                // Only encrypted addresses: the sign-in goes along with every request.
                val ways = server.optJSONArray("connections").objects()
                    .filter { it.text("uri").orEmpty().startsWith("https://") }
                val (relays, direct) = ways.partition { it.optBoolean("relay") }
                PlexServer(
                    id = server.text("clientIdentifier") ?: return@mapNotNull null,
                    name = server.text("name") ?: "Plex",
                    token = server.text("accessToken") ?: return@mapNotNull null,
                    addresses = direct.mapNotNull { it.text("uri")?.trimEnd('/') },
                    relays = relays.mapNotNull { it.text("uri")?.trimEnd('/') },
                )
            }
    }
}

/** A Plex server. [renew] asks plex.tv for its addresses again, for when none of the known ones answers. */
class Plex(@Volatile private var server: PlexServer, private val client: Client, private val renew: () -> PlexServer? = { null }) : Source {
    /** (Read each time: [renew] can bring a new token.) */
    override val headers get() = plexHeaders(client, server.token)
    override val addresses get() = server.addresses + server.relays
    private val visitor = plexHeaders(client, null)
    private var found: String? = null

    /** The address that answers from where the phone is now: it differs between home and the road. */
    override val base: String
        @Synchronized get() {
            found?.let { return it }
            val address = answering(server.addresses) ?: answering(server.relays) ?: run {
                val new = runCatching(renew).getOrNull() ?: return@run null
                server = new
                answering(new.addresses) ?: answering(new.relays)
            }
            found = address
            return address ?: throw IOException("Can't reach the Plex server. Is it on, with remote access set up?")
        }

    /** The first to answer, all asked at once, and only if it's really this server. The sign-in isn't sent yet. */
    private fun answering(addresses: List<String>): String? {
        if (addresses.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(addresses.size.coerceAtMost(8))
        return try {
            pool.invokeAny(
                addresses.map { address ->
                    Callable {
                        val answer = JSONObject(Http.text("GET", "$address/identity", visitor, wait = 4_000))
                        if (answer.getJSONObject("MediaContainer").text("machineIdentifier") != server.id) throw IOException("Another server")
                        address
                    }
                },
                10, TimeUnit.SECONDS,
            )
        } catch (_: ExecutionException) {
            null
        } catch (_: TimeoutException) {
            null
        } finally {
            pool.shutdownNow()
        }
    }

    @Synchronized private fun lost(address: String) { if (found == address) found = null }

    /** Asks the server; when its address stopped working (the phone left home), once more at another. */
    private fun <T> ask(how: (base: String) -> T): T {
        val address = base
        return try {
            how(address)
        } catch (e: java.net.SocketException) {
            lost(address)
            how(base)
        } catch (e: java.net.SocketTimeoutException) {
            lost(address)
            how(base)
        } catch (e: java.net.UnknownHostException) {
            lost(address)
            how(base)
        }
    }

    private fun get(path: String): JSONObject =
        JSONObject(ask { Http.text("GET", it + path, headers) }).getJSONObject("MediaContainer")

    // --- The library

    override fun home(): List<Item> {
        // (Without this list there are still the libraries.)
        val left = try {
            val hub = get("/hubs/continueWatching" + query("count" to "12"))
            (hub.optJSONArray("Hub").objects().flatMap { it.optJSONArray("Metadata").objects() } + hub.optJSONArray("Metadata").objects())
                .filter { it.text("type") in PLAYABLE }.map(::item)
        } catch (e: SignedOut) {
            throw e
        } catch (_: IOException) {
            emptyList()
        }
        val libraries = get("/library/sections").optJSONArray("Directory").objects()
            .filter { it.text("type") in KINDS }
            .map {
                Item(
                    it.getString("key"), it.text("title") ?: "?", "library", it.text("type"), folder = true, detail = "",
                    imagePath = it.text("composite")?.let(::picture), seriesId = null, resumeMs = 0, lengthMs = 0, watched = false,
                )
            }
        return left + libraries
    }

    override fun children(parentId: String, collection: String?, start: Int): Page {
        val piece = arrayOf("X-Plex-Container-Start" to start.toString(), "X-Plex-Container-Size" to Source.PAGE.toString())
        val kind = KINDS[collection]
        val answer = get(
            if (kind != null) "/library/sections/${segment(parentId)}/all" + query("type" to kind, "sort" to "titleSort", *piece)
            else "/library/metadata/${segment(parentId)}/children" + query(*piece),
        )
        val list = answer.optJSONArray("Metadata").objects().filter { it.text("ratingKey") != null }.map(::item)
        return Page(list, answer.optInt("totalSize", start + list.size))
    }

    private fun details(id: String): JSONObject = get("/library/metadata/${segment(id)}")
        .optJSONArray("Metadata")?.optJSONObject(0) ?: throw IOException("This is no longer in the library")

    override fun item(id: String) = item(details(id))

    override fun nextEpisode(item: Item): Item? {
        val series = item.seriesId ?: return null
        val all = get("/library/metadata/${segment(series)}/allLeaves").optJSONArray("Metadata").objects()
        val at = all.indexOfFirst { it.text("ratingKey") == item.id }
        return if (at < 0) null else all.getOrNull(at + 1)?.let(::item)
    }

    override fun image(path: String): ByteArray = ask { Http.bytes("GET", it + path, headers) }

    private fun picture(path: String) =
        "/photo/:/transcode" + query("width" to "480", "height" to "480", "format" to "jpg", "quality" to "85", "url" to path)

    private fun item(json: JSONObject): Item {
        val type = json.text("type").orEmpty()
        val season = json.optInt("parentIndex", -1)
        val number = json.optInt("index", -1)
        return Item(
            id = json.getString("ratingKey"),
            name = json.text("title") ?: "?",
            type = type,
            collection = null,
            folder = type !in PLAYABLE,
            detail = if (type == "episode") {
                listOfNotNull(json.text("grandparentTitle"), if (season >= 0 && number >= 0) "S$season E$number" else null).joinToString(" · ")
            } else {
                json.text("year").orEmpty()
            },
            imagePath = json.text("thumb")?.let(::picture),
            seriesId = json.text("grandparentRatingKey"),
            resumeMs = json.optLong("viewOffset"),
            lengthMs = json.optLong("duration"),
            watched = if (type in PLAYABLE) json.optInt("viewCount") > 0
            else json.optInt("leafCount") > 0 && json.optInt("viewedLeafCount") >= json.optInt("leafCount"),
        )
    }

    // --- Playing

    override fun stream(itemId: String, codecs: Codecs): Stream {
        val media = details(itemId).optJSONArray("Media")?.optJSONObject(0) ?: throw IOException("There is no file for this")
        val parts = media.optJSONArray("Part").objects()
        val file = parts.firstOrNull()?.text("key") ?: throw IOException("There is no file for this")
        val session = UUID.randomUUID().toString()
        val fits = parts.size == 1 && media.text("container") in Codecs.CONTAINERS && media.text("videoCodec") in codecs.video &&
            (media.text("audioCodec") == null || media.text("audioCodec") in codecs.audio) &&
            media.optInt("bitrate", Int.MAX_VALUE) <= Codecs.MAX_BITS / 1000
        if (fits) return Stream(onServer(file), false, "DirectPlay", itemId, session, subtitles(parts[0]))

        val wish = query(
            "path" to "/library/metadata/${segment(itemId)}",
            "mediaIndex" to "0",
            "partIndex" to if (parts.size == 1) "0" else "-1",
            "protocol" to "hls",
            "directPlay" to "0",
            "directStream" to "1",
            "directStreamAudio" to "1",
            "subtitles" to "auto",
            "videoBitrate" to (Codecs.MAX_BITS / 1000).toString(),
            "videoResolution" to "1920x1080",
            "audioChannelCount" to "2",
            "transcodeSessionId" to session,
            // (Here and not in a header: the player's own requests need them too.)
            "X-Plex-Session-Identifier" to session,
            "X-Plex-Client-Profile-Name" to "Generic",
            "X-Plex-Client-Profile-Extra" to "add-transcode-target(type=videoProfile&context=streaming&protocol=hls" +
                "&container=mpegts&videoCodec=h264&audioCodec=aac)",
        )
        val answer = get("/video/:/transcode/universal/decision$wish")
        if (answer.optInt("generalDecisionCode") >= 2000) {
            throw IOException(answer.text("generalDecisionText") ?: "The server can't play this")
        }
        return Stream(onServer("/video/:/transcode/universal/start.m3u8$wish"), true, "Transcode", itemId, session, emptyList())
    }

    /** Subtitles in a file of their own; the ones inside the video the player finds by itself. */
    private fun subtitles(part: JSONObject): List<Subtitle> = part.optJSONArray("Stream").objects().mapNotNull {
        val key = it.text("key") ?: return@mapNotNull null
        val mime = SUBTITLES[it.text("codec")] ?: return@mapNotNull null
        Subtitle(onServer(key), mime, it.text("languageTag"), it.text("displayTitle") ?: "Subtitles", it.optBoolean("selected"))
    }

    override fun report(moment: Moment, item: Item, stream: Stream, positionMs: Long, paused: Boolean) {
        val state = if (moment == Moment.STOP) "stopped" else if (paused) "paused" else "playing"
        val path = "/:/timeline" + query(
            "ratingKey" to item.id, "key" to "/library/metadata/${segment(item.id)}", "state" to state,
            "time" to positionMs.toString(), "duration" to item.lengthMs.toString(),
        )
        ask { Http.text("POST", it + path, headers + ("X-Plex-Session-Identifier" to stream.sessionId)) }
    }

    /** (Plex has no call for this: the phone stays under plex.tv > Authorized Devices until removed there.) */
    override fun signOut() = Unit

    /** An address the server gave, which has to be one of its own: our sign-in is sent along. */
    private fun onServer(path: String): String {
        if (!path.startsWith("/")) throw IOException("The server pointed somewhere else")
        return base + path
    }

    private companion object {
        val PLAYABLE = setOf("movie", "episode", "clip")
        val KINDS = mapOf("movie" to "1", "show" to "2")
        val SUBTITLES = mapOf("srt" to "application/x-subrip", "subrip" to "application/x-subrip", "vtt" to "text/vtt", "ass" to "text/x-ssa", "ssa" to "text/x-ssa")
    }
}
