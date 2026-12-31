package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionsTest {
    private fun goes(request: String?, place: String) =
        assertEquals("google.navigation:q=$place&mode=d", Directions.mapsUri(request))

    private fun opensMapsOnly(request: String?) = assertEquals(Directions.MAPS_ONLY, Directions.mapsUri(request))

    @Test fun `a place by name`() {
        goes("geo:0,0?q=McDonald%27s", "McDonald%27s")
        goes("geo:0,0?q=1600+Main+St%2C%20Cleveland", "1600%20Main%20St%2C%20Cleveland")
        goes("GEO:0,0?z=10&q=Z%C3%BCrich", "Z%C3%BCrich")
    }

    @Test fun `a name goes before the point beside it`() = goes("geo:41.5,-81.7?q=McDonalds", "McDonalds")

    @Test fun `a point`() {
        goes("geo:41.5,-81.7", "41.5%2C-81.7")
        goes("geo:41.5,-81.7;u=35", "41.5%2C-81.7")
        goes("geo:0,0?q=41.5,-81.7", "41.5%2C-81.7")
        goes("geo:41.5,-81.7?q=", "41.5%2C-81.7")
    }

    @Test fun `a point with a label uses the point`() =
        goes("geo:0,0?q=41.5,-81.7(Stadium%20(north))", "41.5%2C-81.7")

    @Test fun `a name with brackets stays a name`() = goes("geo:0,0?q=Diner%20(5th)", "Diner%20%285th%29")

    @Test fun `the request can't add options of its own`() {
        goes("geo:0,0?q=Home&mode=w&avoid=t", "Home")
        goes("geo:0,0?q=Home%26mode%3Dw", "Home%26mode%3Dw")
        goes("geo:0,0?q=Ho%0Ame", "Home")
    }

    @Test fun `a very long name is cut`() {
        val place = Directions.mapsUri("geo:0,0?q=" + "a".repeat(5000))
        assertTrue(place.length < 250)
    }

    @Test fun `nothing to go to opens Maps by itself`() {
        opensMapsOnly(null)
        opensMapsOnly("")
        opensMapsOnly("geo:0,0")
        opensMapsOnly("geo:0,0?q=%20")
        opensMapsOnly("geo:95,10")
        opensMapsOnly("geo:0,0?q=%zz")
        opensMapsOnly("https://example.com/?q=Home")
    }
}
