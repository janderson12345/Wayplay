package com.jaylynnconsulting.videoplayer

import java.net.URI
import java.net.URISyntaxException

/** The server's address as typed, made into a base URL without a slash at the end. */
object Address {
    class Refused(message: String) : Exception(message)

    /**
     * Without "http" in front, a home address gets http and any other https. Plain http to the internet is refused:
     * the sign-in would travel where anyone on the way can read it.
     */
    fun parse(typed: String): String {
        val text = typed.trim().trimEnd('/')
        val hasScheme = Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val uri = try {
            URI(if (hasScheme) text else "https://$text")
        } catch (_: URISyntaxException) {
            throw Refused("That doesn't look like an address.")
        }
        val host = uri.host ?: throw Refused("That doesn't look like an address.")
        // (What is left of "https://" or of another scheme, "ftp:", would pass for a name without its port.)
        if (uri.rawAuthority.endsWith(":")) throw Refused("That doesn't look like an address.")
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
            throw Refused("Type only the server's address, like jellyfin.example.com")
        }
        val home = isHome(host)
        val scheme = if (hasScheme) uri.scheme.lowercase() else if (home) "http" else "https"
        if (scheme == "http" && !home) {
            throw Refused("Over the internet the address has to start with https://")
        }
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return "$scheme://$host$port${uri.path.orEmpty()}"
    }

    /** On the home network, or in a Tailscale one (100.64 to 100.127, encrypted by itself). Decided from the text alone. */
    fun isHome(host: String): Boolean {
        val name = host.lowercase().removeSurrounding("[", "]")
        if (':' in name) return name == "::1" || name.startsWith("fc") || name.startsWith("fd")
        val parts = name.split('.')
        val ip = parts.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
        if (parts.size == 4 && ip.size == 4) {
            return ip[0] == 10 || ip[0] == 127 || (ip[0] == 192 && ip[1] == 168) ||
                (ip[0] == 172 && ip[1] in 16..31) || (ip[0] == 100 && ip[1] in 64..127)
        }
        // A name without dots, or with one of the endings kept for home networks. (A bare number is an address too.)
        return (parts.size == 1 && name.any { it.isLetter() } && !name.startsWith("0x")) ||
            listOf(".local", ".lan", ".home.arpa", ".internal").any { name.endsWith(it) }
    }
}
