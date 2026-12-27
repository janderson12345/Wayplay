package com.jaylynnconsulting.videoplayer

/** What this phone can play. (Jellyfin and Plex use the same short names.) */
class Codecs(canDecode: (mime: String) -> Boolean) {
    val video = VIDEO.filterValues(canDecode).keys
    val audio = AUDIO.filterValues(canDecode).keys

    companion object {
        /** Enough for a car's screen, and about 3.5 GB an hour at most: the phone is on mobile data there. */
        const val MAX_BITS = 8_000_000
        val CONTAINERS = listOf("mp4", "m4v", "mov", "mkv", "webm")

        private val VIDEO = mapOf(
            "h264" to "video/avc", "hevc" to "video/hevc", "vp8" to "video/x-vnd.on2.vp8",
            "vp9" to "video/x-vnd.on2.vp9", "av1" to "video/av01",
        )
        private val AUDIO = mapOf(
            "aac" to "audio/mp4a-latm", "mp3" to "audio/mpeg", "opus" to "audio/opus", "vorbis" to "audio/vorbis",
            "flac" to "audio/flac", "ac3" to "audio/ac3", "eac3" to "audio/eac3",
        )
    }
}
