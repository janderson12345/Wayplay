package com.jaylynnconsulting.videoplayer

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import com.jaylynnconsulting.videoplayer.Http.query
import com.jaylynnconsulting.videoplayer.Http.segment
import java.io.IOException

data class Login(val token: String, val userId: String)

/** How a server is known again: [network] is the one the phone is on, [id] what the server called itself before. */
class Known(val network: () -> Any?, val id: () -> String?, val keep: (String) -> Unit)

/** A Jellyfin server. */
class Jellyfin(
    override val base: String, client: Client, private val login: Login? = null, private val known: Known? = null,
) : Source {
    override val headers = headers(client, login)
    private val visitor = headers(client, null)
    override val addresses get() = listOf(base)

    private fun headers(client: Client, login: Login?) = mapOf(
        "Accept" to "application/json, image/*",
        "Authorization" to buildString {
            append("MediaBrowser Client=\"${Client.APP}\", Device=\"${Http.plain(client.device)}\", ")
            append("DeviceId=\"${Http.plain(client.deviceId)}\", Version=\"${Http.plain(client.version)}\"")
            if (login != null) append(", Token=\"${Http.plain(login.token)}\"")
        },
    )

    /** What its owner called it, and the id it gave itself. */
    data class About(val name: String, val id: String?)

    /** Asked without the sign-in. */
    fun about(): About {
        val answer = try {
            JSONObject(Http.text("GET", "$base/System/Info/Public", visitor))
        } catch (_: JSONException) {
            throw IOException(ANOTHER)
        }
        return About(answer.text("ServerName") ?: "Jellyfin", answer.text("Id"))
    }

    /** The network where this server was last seen to be itself. */
    @Volatile private var confirmed: Any? = null

    /**
     * Over https the certificate says who answers. Over plain http, at a home address, anything can: on another Wi-Fi
     * 192.168.1.5 is someone else's. So on each network the server first says who it is, before the sign-in is sent.
     * (It keeps the sign-in from strangers; it doesn't stop one who copies this server's id. Only https does.)
     */
    override fun confirm() {
        if (login == null || known == null || !base.startsWith("http://")) return
        val here = known.network()
        if (here != null && here == confirmed) return
        val id = about().id ?: throw IOException(ANOTHER)
        val before = known.id()
        if (before == null) known.keep(id) else if (before != id) throw IOException(ANOTHER)
        confirmed = here
    }

    // --- Signing in with Quick Connect: a code is shown here and approved on a device already signed in.

    data class Code(val code: String, val secret: String)

    fun startQuickConnect(): Code {
        val answer = JSONObject(send("POST", "/QuickConnect/Initiate"))
        return Code(answer.getString("Code"), answer.getString("Secret"))
    }

    /** Null while the code waits to be approved. */
    fun finishQuickConnect(code: Code): Login? {
        val state = JSONObject(send("GET", "/QuickConnect/Connect" + query("secret" to code.secret)))
        if (!state.optBoolean("Authenticated")) return null
        val body = JSONObject().put("Secret", code.secret)
        val answer = JSONObject(send("POST", "/Users/AuthenticateWithQuickConnect", body))
        return Login(answer.getString("AccessToken"), answer.getJSONObject("User").getString("Id"))
    }

    override fun signOut() {
        send("POST", "/Sessions/Logout")
    }

    // --- The library

    override fun home(): List<Item> {
        val left = items("/UserItems/Resume" + query("userId" to user, "limit" to "12", "mediaTypes" to "Video"))
        val libraries = items("/UserViews" + query("userId" to user))
        return left.items + libraries.items.filter { it.collection !in NOT_VIDEO }
    }

    override fun children(parentId: String, collection: String?, start: Int): Page {
        val only = when (collection) {
            "movies" -> "Movie"
            "tvshows" -> "Series"
            else -> null
        }
        return items(
            "/Items" + query(
                "userId" to user,
                "parentId" to parentId,
                "startIndex" to start.toString(),
                "limit" to Source.PAGE.toString(),
                "recursive" to if (only != null) "true" else null,
                "includeItemTypes" to only,
                // (Seasons and episodes have numbers; films and series go by name.)
                "sortBy" to if (only != null) "SortName" else "IsFolder,ParentIndexNumber,IndexNumber,SortName",
            ),
        )
    }

    override fun nextEpisode(item: Item): Item? {
        val series = item.seriesId ?: return null
        val from = "/Shows/${segment(series)}/Episodes" +
            query("userId" to user, "startItemId" to item.id, "limit" to "2")
        return items(from).items.getOrNull(1)
    }

    override fun item(id: String): Item = item(JSONObject(send("GET", "/Items/${segment(id)}" + query("userId" to user))))

    override fun image(path: String): ByteArray {
        confirm()
        return Http.bytes("GET", base + path, headers)
    }

    // --- Playing

    override fun stream(itemId: String, codecs: Codecs): Stream {
        val body = JSONObject()
            .put("UserId", user)
            .put("MaxStreamingBitrate", Codecs.MAX_BITS)
            .put("DeviceProfile", profile(codecs))
        val answer = JSONObject(send("POST", "/Items/${segment(itemId)}/PlaybackInfo", body))
        val source = answer.optJSONArray("MediaSources")?.optJSONObject(0)
            ?: throw IOException("The server can't play this (${answer.text("ErrorCode") ?: "no source"})")
        val sourceId = source.getString("Id")
        val session = answer.text("PlaySessionId").orEmpty()
        val converted = source.text("TranscodingUrl")
        return when {
            source.optBoolean("SupportsDirectPlay") -> Stream(
                url = "$base/Videos/${segment(itemId)}/stream" +
                    query("static" to "true", "mediaSourceId" to sourceId, "playSessionId" to session),
                hls = false, method = "DirectPlay", sourceId, session, subtitles(source),
            )
            converted != null -> Stream(
                url = onServer(converted),
                hls = source.text("TranscodingSubProtocol") == "hls",
                method = "Transcode", sourceId, session, subtitles(source),
            )
            else -> throw IOException("The server can't play this on this phone")
        }
    }

    private fun subtitles(source: JSONObject): List<Subtitle> {
        val chosen = source.optInt("DefaultSubtitleStreamIndex", -1)
        return source.optJSONArray("MediaStreams").objects().filter {
            it.text("Type") == "Subtitle" && it.text("DeliveryMethod") == "External" && !it.optBoolean("IsExternalUrl")
        }.mapNotNull {
            val url = it.text("DeliveryUrl") ?: return@mapNotNull null
            Subtitle(onServer(url), "text/vtt", it.text("Language"), it.text("DisplayTitle") ?: "Subtitles", it.optInt("Index", -2) == chosen)
        }
    }

    override fun report(moment: Moment, item: Item, stream: Stream, positionMs: Long, paused: Boolean) {
        val body = JSONObject()
            .put("ItemId", item.id)
            .put("MediaSourceId", stream.sourceId)
            .put("PlaySessionId", stream.sessionId)
            .put("PositionTicks", positionMs * TICKS)
        if (moment != Moment.STOP) body.put("IsPaused", paused).put("CanSeek", true).put("PlayMethod", stream.method)
        val path = when (moment) {
            Moment.START -> "/Sessions/Playing"
            Moment.GOING -> "/Sessions/Playing/Progress"
            Moment.STOP -> "/Sessions/Playing/Stopped"
        }
        send("POST", path, body)
    }

    // --- Reading what the server says

    private val user get() = login?.userId ?: throw SignedOut()

    private fun items(path: String): Page {
        val answer = JSONObject(send("GET", path))
        val list = answer.optJSONArray("Items").objects().map(::item)
        return Page(list, answer.optInt("TotalRecordCount", list.size))
    }

    private fun item(json: JSONObject): Item {
        val id = json.getString("Id")
        val type = json.text("Type").orEmpty()
        val series = json.text("SeriesName")
        val season = json.optInt("ParentIndexNumber", -1)
        val number = json.optInt("IndexNumber", -1)
        val detail = when {
            type == "Episode" -> listOfNotNull(series, if (season >= 0 && number >= 0) "S$season E$number" else null)
                .joinToString(" · ")
            json.has("ProductionYear") -> json.optInt("ProductionYear").toString()
            else -> ""
        }
        val state = json.optJSONObject("UserData")
        val tag = json.optJSONObject("ImageTags")?.text("Primary")
        return Item(
            id, json.text("Name") ?: "?", type, json.text("CollectionType"), json.optBoolean("IsFolder"), detail,
            imagePath = tag?.let {
                "/Items/${segment(id)}/Images/Primary" +
                    query("fillWidth" to "480", "fillHeight" to "480", "quality" to "85", "tag" to it)
            },
            seriesId = json.text("SeriesId"),
            resumeMs = (state?.optLong("PlaybackPositionTicks") ?: 0) / TICKS,
            lengthMs = json.optLong("RunTimeTicks") / TICKS,
            watched = state?.optBoolean("Played") ?: false,
        )
    }

    /** An address the server gave, which has to be one of its own: our sign-in is sent along. */
    private fun onServer(path: String): String {
        if (!path.startsWith("/")) throw IOException("The server pointed somewhere else")
        return base + path
    }

    private fun send(method: String, path: String, body: JSONObject? = null): String {
        confirm()
        return Http.text(method, base + path, headers, body)
    }

    companion object {
        private const val TICKS = 10_000L   // in a millisecond
        private const val ANOTHER = "Something else answers at this server's address here. The sign-in wasn't sent."
        private val NOT_VIDEO = setOf("music", "books", "photos", "livetv", "playlists")

        /** What the phone can play, as Jellyfin wants it: the file comes as it is if it fits, and converted if not. */
        fun profile(codecs: Codecs): JSONObject {
            val direct = JSONObject().put("Type", "Video").put("Container", Codecs.CONTAINERS.joinToString(","))
                .put("VideoCodec", codecs.video.joinToString(",")).put("AudioCodec", codecs.audio.joinToString(","))
            val converted = JSONObject().put("Type", "Video").put("Context", "Streaming").put("Protocol", "hls")
                .put("Container", "ts").put("VideoCodec", "h264").put("AudioCodec", "aac").put("MaxAudioChannels", "2")
            val subtitles = JSONArray().put(JSONObject().put("Format", "vtt").put("Method", "External"))
            // (Picture subtitles can't be sent apart: the server draws them into the video.)
            for (f in listOf("pgssub", "dvdsub", "dvbsub")) subtitles.put(JSONObject().put("Format", f).put("Method", "Encode"))
            return JSONObject()
                .put("Name", Client.APP)
                .put("MaxStreamingBitrate", Codecs.MAX_BITS)
                .put("MaxStaticBitrate", Codecs.MAX_BITS)
                .put("DirectPlayProfiles", JSONArray().put(direct))
                .put("TranscodingProfiles", JSONArray().put(converted))
                .put("SubtitleProfiles", subtitles)
        }
    }
}
