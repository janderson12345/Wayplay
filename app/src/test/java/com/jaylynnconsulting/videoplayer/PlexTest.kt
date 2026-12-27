package com.jaylynnconsulting.videoplayer

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress

/** Against a small server on this computer that answers the way Plex does. */
class PlexTest {
    private data class Asked(val method: String, val path: String, val query: String, val token: String?)

    private lateinit var server: HttpServer
    private val asked = java.util.Collections.synchronizedList(mutableListOf<Asked>())
    private val answers = mutableMapOf("/identity" to (200 to """{"MediaContainer":{"machineIdentifier":"srv"}}"""))
    private val phone = Client("Pixel", "id-1", "0.1")
    private val here get() = "http://127.0.0.1:${server.address.port}"

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { x ->
            asked += Asked(x.requestMethod, x.requestURI.path, x.requestURI.query.orEmpty(), x.requestHeaders.getFirst("X-Plex-Token"))
            val (status, text) = answers[x.requestURI.path] ?: (404 to "")
            val bytes = text.toByteArray()
            x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun answer(path: String, text: String, status: Int = 200) { answers[path] = status to text }
    private fun known(vararg addresses: String) = PlexServer("srv", "Home", "tok", addresses.toList(), emptyList())
    private fun api() = Plex(known(here), phone)

    @Test
    fun `the code waits, then gives the account`() {
        answer("/api/v2/pins", """{"id":7,"code":"AB12","authToken":null}""", 201)
        answer("/api/v2/pins/7", """{"id":7,"code":"AB12","authToken":null}""")
        val account = PlexAccount(phone, here)
        val code = account.start()
        assertEquals("AB12", code.code)
        assertNull(account.finish(code))
        answer("/api/v2/pins/7", """{"id":7,"code":"AB12","authToken":"acc"}""")
        assertEquals("acc", account.finish(code))
    }

    @Test
    fun `only servers, and only their encrypted addresses`() {
        answer("/api/v2/resources", """[{"name":"Phone","provides":"client,player","clientIdentifier":"p","accessToken":"t"},
            {"name":"Home","provides":"server","clientIdentifier":"srv","accessToken":"tok","connections":[
            {"uri":"http://192.168.1.5:32400","relay":false},{"uri":"https://a.plex.direct:32400","relay":false},{"uri":"https://r.plex.direct:443","relay":true}]}]""")
        val s = PlexAccount(phone, here).servers("acc").single()
        assertEquals(listOf("https://a.plex.direct:32400"), s.addresses)
        assertEquals(listOf("https://r.plex.direct:443"), s.relays)
        assertEquals("acc", asked.last().token)
    }

    @Test
    fun `the address that answers is used, and the sign-in isn't sent while looking`() {
        val dead = "http://127.0.0.1:1"
        assertEquals(here, Plex(known(dead, here), phone).base)
        assertTrue(asked.all { it.token == null })
    }

    @Test
    fun `another server at the address isn't trusted, and new addresses are asked for`() {
        answer("/identity", """{"MediaContainer":{"machineIdentifier":"other"}}""")
        assertThrows(IOException::class.java) { api().home() }
        assertTrue(asked.all { it.token == null })
        answer("/identity", """{"MediaContainer":{"machineIdentifier":"srv"}}""")
        val moved = Plex(known("http://127.0.0.1:1"), phone) { known(here).copy(token = "new") }
        assertEquals(here, moved.base)
        assertEquals("new", moved.headers["X-Plex-Token"])
    }

    @Test
    fun `home shows what was left halfway, then the video libraries`() {
        answer("/hubs/continueWatching", """{"MediaContainer":{"Hub":[{"Metadata":[{"ratingKey":"9","type":"episode","title":"Pilot",
            "grandparentTitle":"Show","grandparentRatingKey":"5","parentIndex":1,"index":2,"viewOffset":30000,"duration":60000,"thumb":"/library/metadata/9/thumb/1"}]}]}}""")
        answer("/library/sections", """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"artist","title":"Music"},{"key":"3","type":"show","title":"TV"}]}}""")
        val home = api().home()
        assertEquals(listOf("Pilot", "Films", "TV"), home.map { it.name })
        assertEquals("Show · S1 E2", home[0].detail)
        assertEquals(30_000L, home[0].resumeMs)
        assertFalse(home[0].folder)
        assertTrue(home[1].folder)
        assertEquals("tok", asked.last().token)

        answer("/hubs/continueWatching", "", 404)
        assertEquals(listOf("Films", "TV"), api().home().map { it.name })
        answer("/hubs/continueWatching", "", 401)
        assertThrows(SignedOut::class.java) { api().home() }
    }

    @Test
    fun `a library comes in pages, a series by its children`() {
        answer("/library/sections/1/all", """{"MediaContainer":{"totalSize":150,"Metadata":[{"ratingKey":"4","type":"movie","title":"Film","year":1987,"viewCount":1}]}}""")
        val page = api().children("1", "movie", 60)
        assertEquals(150, page.total)
        assertEquals("1987", page.items[0].detail)
        assertTrue(page.items[0].watched)
        assertTrue("type=1" in asked.last().query && "X-Plex-Container-Start=60" in asked.last().query)
        answer("/library/metadata/5/children", """{"MediaContainer":{"Metadata":[{"type":"season","title":"All episodes"},{"ratingKey":"6","type":"season","title":"Season 1"}]}}""")
        assertEquals(listOf("Season 1"), api().children("5", null, 0).items.map { it.name })
    }

    private fun film(container: String = "mkv", audio: String = "aac", bitrate: Int = 5000, key: String = "/library/parts/1/2/file.mkv") = answer(
        "/library/metadata/4",
        """{"MediaContainer":{"Metadata":[{"ratingKey":"4","type":"movie","Media":[{"container":"$container","videoCodec":"h264","audioCodec":"$audio","bitrate":$bitrate,
            "Part":[{"key":"$key","Stream":[{"streamType":2,"codec":"aac"},{"streamType":3,"codec":"srt","key":"/library/streams/8","languageTag":"en","displayTitle":"English","selected":true},{"streamType":3,"codec":"pgs"}]}]}]}]}}""",
    )

    @Test
    fun `a file the phone can play comes as it is, with its subtitles`() {
        film()
        val s = api().stream("4", Codecs { true })
        assertEquals("$here/library/parts/1/2/file.mkv", s.url)
        assertFalse(s.hls)
        assertEquals("$here/library/streams/8", s.subtitles.single().url)
        assertFalse("tok" in s.url)
    }

    @Test
    fun `what doesn't fit is converted, or the server's reason is said`() {
        answer("/video/:/transcode/universal/decision", """{"MediaContainer":{"generalDecisionCode":1001}}""")
        for (change in listOf({ film(container = "avi") }, { film(audio = "dca") }, { film(bitrate = 20_000) })) {
            change()
            val s = api().stream("4", Codecs { true })
            assertTrue(s.hls && s.url.startsWith("$here/video/:/transcode/universal/start.m3u8?"))
            assertFalse("tok" in s.url)
        }
        answer("/video/:/transcode/universal/decision", """{"MediaContainer":{"generalDecisionCode":2000,"generalDecisionText":"Too busy"}}""")
        assertEquals("Too busy", assertThrows(IOException::class.java) { api().stream("4", Codecs { true }) }.message)
    }

    @Test
    fun `a file somewhere else is refused`() {
        for (bad in listOf("https://evil.example/x", "@evil.example/x")) {
            film(key = bad)
            assertThrows(bad, IOException::class.java) { api().stream("4", Codecs { true }) }
        }
    }

    @Test
    fun `the next episode, also in the next season`() {
        answer("/library/metadata/5/allLeaves", """{"MediaContainer":{"Metadata":[{"ratingKey":"9","type":"episode"},{"ratingKey":"10","type":"episode"}]}}""")
        val now = Item("9", "", "episode", null, false, "", null, "5", 0, 0, false)
        assertEquals("10", api().nextEpisode(now)?.id)
        assertNull(api().nextEpisode(now.copy(id = "10")))
        assertNull(api().nextEpisode(now.copy(seriesId = null)))
    }

    @Test
    fun `the place reached is reported`() {
        answer("/:/timeline", "{}")
        val film = Item("4", "", "movie", null, false, "", null, null, 0, 9000, false)
        api().report(Moment.STOP, film, Stream("", false, "", "4", "s", emptyList()), 1500, false)
        val last = asked.last()
        assertEquals("POST", last.method)
        assertTrue("state=stopped" in last.query && "time=1500" in last.query && "duration=9000" in last.query)
    }
}
