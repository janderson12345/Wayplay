package com.jaylynnconsulting.videoplayer

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

/** A server that redirects to another one: another port counts as another server. */
class SignInGuardTest {
    private lateinit var first: HttpServer
    private lateinit var second: HttpServer
    private val seen = mutableListOf<String>()
    private val HttpServer.at get() = "http://127.0.0.1:${address.port}"

    private fun server(name: String, redirect: () -> String?) =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { x ->
                val signIn = listOf("X-Plex-Token", "X-Plex-Client-Identifier", "Authorization").count { x.requestHeaders.containsKey(it) }
                seen += "$name${x.requestURI.path} $signIn ${x.requestHeaders.getFirst("Range")}"
                val to = if (x.requestURI.path == "/film") redirect() else null
                if (to != null) x.responseHeaders.add("Location", to)
                x.sendResponseHeaders(if (to != null) 302 else 200, if (to != null) -1 else 2)
                x.responseBody.use { if (to == null) it.write("ok".toByteArray()) }
            }
            start()
        }

    private var target = ""

    @Before
    fun start() {
        first = server("first") { target }
        second = server("second") { null }
    }

    @After
    fun stop() {
        first.stop(0)
        second.stop(0)
    }

    private fun play(own: List<String>): String {
        val http = OkHttpClient.Builder().addNetworkInterceptor(SignInGuard { own }).followSslRedirects(false).build()
        val request = Request.Builder().url("${first.at}/film").header("Range", "bytes=5-")
            .header("X-Plex-Token", "tok").header("X-Plex-Client-Identifier", "id").header("Authorization", "a").build()
        return http.newCall(request).execute().use { it.body!!.string() }
    }

    @Test
    fun `a redirect to another host is followed, without the sign-in`() {
        target = "${second.at}/copy"
        assertEquals("ok", play(listOf(first.at)))
        assertEquals(listOf("first/film 3 bytes=5-", "second/copy 0 bytes=5-"), seen)
    }

    @Test
    fun `on the same server the sign-in goes along`() {
        target = "/copy"
        assertEquals("ok", play(emptyList()))
        assertEquals(listOf("first/film 3 bytes=5-", "first/copy 3 bytes=5-"), seen)
    }

    @Test
    fun `also at another address of the same server`() {
        target = "${second.at}/copy"
        assertEquals("ok", play(listOf(first.at, second.at)))
        // (OkHttp itself never takes Authorization to another host; Plex signs in with the other two.)
        assertEquals("second/copy 2 bytes=5-", seen.last())
    }
}
