package com.jaylynnconsulting.videoplayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The server no longer knows this sign-in. */
class SignedOut : IOException("Signed out by the server")

/** Requests to a server. Every call waits for the network: not for the main thread. */
object Http {
    private const val MAX_ANSWER = 8 * 1024 * 1024

    fun text(method: String, url: String, headers: Map<String, String>, body: JSONObject? = null, wait: Int = 10_000): String =
        bytes(method, url, headers, body, MAX_ANSWER, wait).toString(Charsets.UTF_8)

    fun bytes(
        method: String, url: String, headers: Map<String, String>,
        body: JSONObject? = null, most: Int = 4 * 1024 * 1024, wait: Int = 10_000,
    ): ByteArray {
        val to = URL(url).openConnection() as HttpURLConnection
        try {
            to.requestMethod = method
            to.connectTimeout = wait
            to.readTimeout = wait * 2
            to.instanceFollowRedirects = false   // the sign-in goes along, and is only for this server
            headers.forEach(to::setRequestProperty)
            if (method == "POST") {
                val sent = body?.toString()?.toByteArray() ?: ByteArray(0)
                to.doOutput = true
                to.setFixedLengthStreamingMode(sent.size)
                if (body != null) to.setRequestProperty("Content-Type", "application/json")
                to.outputStream.use { it.write(sent) }
            }
            return when (val status = to.responseCode) {
                in 200..299 -> to.inputStream.use { it.atMost(most) }
                401 -> throw SignedOut()
                in 300..399 -> throw IOException("The server's address has moved. Check it, with https:// in front.")
                else -> throw IOException("The server answered with error $status")
            }
        } finally {
            to.disconnect()
        }
    }

    private fun InputStream.atMost(most: Int): ByteArray {
        val all = ByteArrayOutputStream()
        val some = ByteArray(16 * 1024)
        while (true) {
            val n = read(some)
            if (n < 0) return all.toByteArray()
            if (all.size() + n > most) throw IOException("The server's answer is too big")
            all.write(some, 0, n)
        }
    }

    /** A header can't hold line ends or quotes, whatever the phone is called. */
    fun plain(text: String) = text.filter { it in ' '..'~' && it != '"' && it != '\\' }

    /** An id as one part of a path. */
    fun segment(id: String): String = URLEncoder.encode(id, "UTF-8")

    fun query(vararg pairs: Pair<String, String?>) =
        pairs.filter { it.second != null }.joinToString("&", "?") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
}

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** (Android's own optString turns a null into the word "null".) */
fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).ifEmpty { null }
