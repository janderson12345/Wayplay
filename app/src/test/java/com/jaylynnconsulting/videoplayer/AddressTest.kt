package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AddressTest {
    @Test
    fun `the scheme is filled in, http only at home`() {
        assertEquals("https://jellyfin.example.com", Address.parse(" jellyfin.example.com/ "))
        assertEquals("https://example.com:8920/jellyfin", Address.parse("example.com:8920/jellyfin/"))
        assertEquals("http://192.168.1.5:8096", Address.parse("192.168.1.5:8096"))
        assertEquals("http://mediaserver:8096", Address.parse("mediaserver:8096"))
        assertEquals("http://100.101.1.2:8096", Address.parse("http://100.101.1.2:8096"))
        assertEquals("https://192.168.1.5", Address.parse("HTTPS://192.168.1.5"))
        assertEquals("http://[fd00::1]:8096", Address.parse("http://[fd00::1]:8096"))
    }

    @Test
    fun `plain http to the internet is refused, also when dressed up as home`() {
        for (bad in listOf(
            "http://example.com", "http://8.8.8.8:8096", "http://172.32.0.1", "http://192.168.1.5.example.com",
            "http://100.128.0.1", "http://192.168.1.5@example.com", "http://134744072", "http://0x08080808",
            "http://10.0.0.1.nip.io", "http://[2001:db8::1]", "http://fd.example.com",
        )) assertThrows(bad, Address.Refused::class.java) { Address.parse(bad) }
    }

    @Test
    fun `what isn't an address is refused`() {
        for (bad in listOf("", "   ", "two words", "https://", "ftp://example.com", "example.com?x=1")) {
            assertThrows(bad, Address.Refused::class.java) { Address.parse(bad) }
        }
    }
}
