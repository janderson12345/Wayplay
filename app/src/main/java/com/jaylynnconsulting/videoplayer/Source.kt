package com.jaylynnconsulting.videoplayer

/** Something in a library: a library itself, a film, a series, a season or an episode. */
data class Item(
    val id: String,
    val name: String,
    val type: String,
    /** What kind of library it is, in its server's words; null for anything else. */
    val collection: String?,
    val folder: Boolean,
    val detail: String,
    val imagePath: String?,
    val seriesId: String?,
    /** Where it was left, in ms. */
    val resumeMs: Long,
    val lengthMs: Long,
    val watched: Boolean,
)

data class Page(val items: List<Item>, val total: Int)

data class Subtitle(val url: String, val mime: String, val language: String?, val label: String, val selected: Boolean)

/** How the server lets us play something: the file as it is, or converted by the server while it plays. */
data class Stream(
    val url: String,
    val hls: Boolean,
    val method: String,
    val sourceId: String,
    val sessionId: String,
    val subtitles: List<Subtitle>,
)

enum class Moment { START, GOING, STOP }

/** This phone, as a server lists it among its devices. */
data class Client(val device: String, val deviceId: String, val version: String) {
    companion object { const val APP = "Wayplay" }
}

/** A server with videos. The screens only know this, not whether it's Jellyfin or Plex. All of it waits for the network. */
interface Source {
    /** The server's address, without a slash at the end. */
    val base: String

    /** All the addresses this server is known by. */
    val addresses: List<String>

    /** Makes sure it's still this server that answers, before the sign-in is sent; throws when it isn't. */
    fun confirm() = Unit

    /** Goes along with everything asked of [base], and says who is asking. (Not in addresses: those end up in logs.) */
    val headers: Map<String, String>

    /** What was left halfway, then the libraries that hold video. */
    fun home(): List<Item>
    fun children(parentId: String, collection: String?, start: Int): Page
    fun item(id: String): Item

    /** The episode after this one, or null when it was the last. */
    fun nextEpisode(item: Item): Item?
    fun image(path: String): ByteArray
    fun stream(itemId: String, codecs: Codecs): Stream

    /** Tells the server where we are, so any device can go on from there. */
    fun report(moment: Moment, item: Item, stream: Stream, positionMs: Long, paused: Boolean)
    fun signOut()

    companion object { const val PAGE = 60 }
}
