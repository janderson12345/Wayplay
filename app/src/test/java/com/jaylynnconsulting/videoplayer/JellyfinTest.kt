package com.jaylynnconsulting.videoplayer

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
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

/** Against a small server on this computer that answers the way Jellyfin does. */
class JellyfinTest {
    private data class Asked(val method: String, val path: String, val query: String, val auth: String, val body: String)

    private lateinit var server: HttpServer
    private val asked = mutableListOf<Asked>()
    private val answers = mutableMapOf<String, Pair<Int, String>>()
    private val phone = Client("Pixel \"10\"\n", "id-1", "0.1")
    private val codecs = Codecs { true }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/") { x ->
            val body = x.requestBody.readBytes().toString(Charsets.UTF_8)
            asked += Asked(x.requestMethod, x.requestURI.path, x.requestURI.query.orEmpty(), x.requestHeaders.getFirst("Authorization").orEmpty(), body)
            val (status, text) = answers[x.requestURI.path] ?: (404 to "")
            if (status in 300..399) x.responseHeaders.add("Location", text)
            val bytes = text.toByteArray()
            x.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private fun api(login: Login? = Login("tok", "me")) = Jellyfin("http://127.0.0.1:${server.address.port}/jf", phone, login)
    private fun answer(path: String, text: String, status: Int = 200) { answers["/jf$path"] = status to text }

    @Test
    fun `quick connect waits for the code, then signs in`() {
        answer("/QuickConnect/Initiate", """{"Code":"123456","Secret":"s&1"}""")
        answer("/QuickConnect/Connect", """{"Authenticated":false}""")
        val api = api(login = null)
        val code = api.startQuickConnect()
        assertEquals("123456", code.code)
        assertNull(api.finishQuickConnect(code))
        assertEquals("secret=s&1", asked.last().query)

        answer("/QuickConnect/Connect", """{"Authenticated":true}""")
        answer("/Users/AuthenticateWithQuickConnect", """{"AccessToken":"tok","User":{"Id":"me"}}""")
        assertEquals(Login("tok", "me"), api.finishQuickConnect(code))
        assertEquals("s&1", JSONObject(asked.last().body).getString("Secret"))
        assertFalse(asked.any { "Token=" in it.auth })
    }

    @Test
    fun `the header is safe whatever the phone is called, and carries the token`() {
        answer("/UserViews", """{"Items":[]}""")
        answer("/UserItems/Resume", """{"Items":[]}""")
        api().home()
        assertEquals(
            """MediaBrowser Client="Wayplay", Device="Pixel 10", DeviceId="id-1", Version="0.1", Token="tok"""",
            asked.last().auth,
        )
    }

    @Test
    fun `home shows what was left halfway, then the video libraries`() {
        answer("/UserItems/Resume", """{"Items":[{"Id":"e1","Name":"Pilot","Type":"Episode","SeriesName":"Show","SeriesId":"s1",
            "ParentIndexNumber":1,"IndexNumber":2,"RunTimeTicks":600000000,"UserData":{"PlaybackPositionTicks":300000000}}]}""")
        answer("/UserViews", """{"Items":[{"Id":"m","Name":"Films","CollectionType":"movies","IsFolder":true,"ImageTags":{"Primary":"t"}},
            {"Id":"a","Name":"Music","CollectionType":"music","IsFolder":true},{"Id":"x","Name":"Mixed","CollectionType":null,"IsFolder":true}]}""")
        val home = api().home()
        assertEquals(listOf("Pilot", "Films", "Mixed"), home.map { it.name })
        assertEquals("Show · S1 E2", home[0].detail)
        assertEquals(30_000L to 60_000L, home[0].resumeMs to home[0].lengthMs)
        assertTrue(home[1].imagePath!!.startsWith("/Items/m/Images/Primary?"))
        assertNull(home[2].collection)
    }

    @Test
    fun `a file the phone can play comes as it is, with its subtitles`() {
        answer("/Items/f1/PlaybackInfo", """{"PlaySessionId":"ps","MediaSources":[{"Id":"src","SupportsDirectPlay":true,
            "DefaultSubtitleStreamIndex":3,"MediaStreams":[{"Type":"Video","Index":0},
            {"Type":"Subtitle","Index":3,"DeliveryMethod":"External","DeliveryUrl":"/Videos/f1/3.vtt","Language":"eng","DisplayTitle":"English"},
            {"Type":"Subtitle","Index":4,"DeliveryMethod":"External","IsExternalUrl":true,"DeliveryUrl":"https://elsewhere/x.vtt"}]}]}""")
        val s = api().stream("f1", codecs)
        assertFalse(s.hls)
        assertTrue(s.url.endsWith("/jf/Videos/f1/stream?static=true&mediaSourceId=src&playSessionId=ps"))
        assertEquals(1, s.subtitles.size)
        assertTrue(s.subtitles[0].selected)
        assertFalse("tok" in s.url)
    }

    @Test
    fun `another file is converted, by this server only`() {
        val source = """{"MediaSources":[{"Id":"src","SupportsDirectPlay":false,"TranscodingSubProtocol":"hls","TranscodingUrl":"%s"}]}"""
        answer("/Items/f1/PlaybackInfo", source.format("/videos/f1/master.m3u8?x=1"))
        val s = api().stream("f1", codecs)
        assertTrue(s.hls)
        assertTrue(s.url.endsWith("/jf/videos/f1/master.m3u8?x=1"))
        for (bad in listOf("https://evil.example/x", "@evil.example/x", ".evil.example/x")) {
            answer("/Items/f1/PlaybackInfo", source.format(bad))
            assertThrows(bad, IOException::class.java) { api().stream("f1", codecs) }
        }
    }

    @Test
    fun `nothing playable is said, not crashed on`() {
        answer("/Items/f1/PlaybackInfo", """{"MediaSources":[],"ErrorCode":"NoCompatibleStream"}""")
        assertTrue("NoCompatibleStream" in assertThrows(IOException::class.java) { api().stream("f1", codecs) }.message!!)
    }

    @Test
    fun `the next episode, or none after the last`() {
        val now = Item("e1", "", "Episode", null, false, "", null, "s1", 0, 0, false)
        answer("/Shows/s1/Episodes", """{"Items":[{"Id":"e1"},{"Id":"e2"}]}""")
        assertEquals("e2", api().nextEpisode(now)?.id)
        answer("/Shows/s1/Episodes", """{"Items":[{"Id":"e1"}]}""")
        assertNull(api().nextEpisode(now))
        assertNull(api().nextEpisode(now.copy(seriesId = null)))
    }

    @Test
    fun `the place reached is reported in the server's units`() {
        answer("/Sessions/Playing/Stopped", "", 204)
        api().report(Moment.STOP, Item("f1", "", "Movie", null, false, "", null, null, 0, 0, false), Stream("", false, "DirectPlay", "src", "ps", emptyList()), 1500, false)
        assertEquals(15_000_000L, JSONObject(asked.last().body).getLong("PositionTicks"))
    }

    @Test
    fun `a lost sign-in, an error and a redirect are told apart, and the token isn't sent on`() {
        answer("/Items", "", 401)
        assertThrows(SignedOut::class.java) { api().children("p", null, 0) }
        answer("/Items", "", 500)
        assertTrue("500" in assertThrows(IOException::class.java) { api().children("p", null, 0) }.message!!)
        answer("/Items", "/jf/elsewhere", 302)
        assertThrows(IOException::class.java) { api().children("p", null, 0) }
        assertFalse(asked.any { it.path == "/jf/elsewhere" })
    }

    @Test
    fun `on plain http the server says who it is on each network, before the sign-in is sent`() {
        var network: Any? = "home"
        var kept: String? = null
        val api = Jellyfin(
            "http://127.0.0.1:${server.address.port}/jf", phone, Login("tok", "me"),
            Known({ network }, { kept }, { kept = it }),
        )
        fun signedIn() = asked.count { "Token=" in it.auth }
        fun checks() = asked.count { it.path == "/jf/System/Info/Public" }
        answer("/Items", """{"Items":[]}""")
        answer("/System/Info/Public", """{"ServerName":"Home","Id":"mine"}""")

        api.children("p", null, 0)
        api.children("p", null, 0)
        assertEquals("mine", kept)
        assertEquals("asked once on a network", 1, checks())
        assertEquals(2, signedIn())

        // Another Wi-Fi, where something else has this address: another Jellyfin, a web page, or nothing useful.
        network = "hotel"
        for ((text, status) in listOf("""{"Id":"other"}""" to 200, "<html>Welcome</html>" to 200, "{}" to 200, "" to 404)) {
            answer("/System/Info/Public", text, status)
            assertThrows(IOException::class.java) { api.children("p", null, 0) }
            assertThrows(IOException::class.java) { api.image("/poster") }
            assertThrows(IOException::class.java) { api.confirm() }
        }
        assertEquals("nothing signed in was sent there", 2, signedIn())
        assertEquals("mine", kept)

        network = "home again"
        answer("/System/Info/Public", """{"ServerName":"Home","Id":"mine"}""")
        api.children("p", null, 0)
        assertEquals(3, signedIn())
    }

    @Test
    fun `the profile only names what the phone can decode`() {
        val p = Jellyfin.profile(Codecs { it == "video/avc" || it == "audio/mp4a-latm" }).getJSONArray("DirectPlayProfiles").getJSONObject(0)
        assertEquals("h264" to "aac", p.getString("VideoCodec") to p.getString("AudioCodec"))
    }
}
