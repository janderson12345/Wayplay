package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class MapMathTest {
    @Test
    fun `scale factors become zoom levels, and bad ones leave the map alone`() {
        assertEquals(1.0, MapMath.zoomDelta(2f), 1e-6)
        assertEquals(-1.0, MapMath.zoomDelta(0.5f), 1e-6)
        assertEquals(0.0, MapMath.zoomDelta(1f), 1e-6)
        assertEquals(0.0, MapMath.zoomDelta(0f), 1e-6)
        assertEquals(0.0, MapMath.zoomDelta(-2f), 1e-6)
        assertEquals(0.0, MapMath.zoomDelta(Float.NaN), 1e-6)
    }

    @Test
    fun `zoom stays between the map's own limits`() {
        assertEquals(17.0, MapMath.clampZoom(16.0, 1.0, 3.0, 17.0), 1e-6)
        assertEquals(3.0, MapMath.clampZoom(4.0, -2.0, 3.0, 17.0), 1e-6)
        assertEquals(12.5, MapMath.clampZoom(12.0, 0.5, 3.0, 17.0), 1e-6)
    }
}
