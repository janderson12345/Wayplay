package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PicturesTest {
    @Test
    fun `a poster is opened as it is, a huge picture smaller, and nonsense not at all`() {
        assertEquals(1, Pictures.shrink(480, 480))
        assertEquals(1, Pictures.shrink(480, 720))
        assertEquals(4, Pictures.shrink(3000, 3000))
        for ((w, h) in listOf(65_000 to 65_000, 1_000_000 to 10, Int.MAX_VALUE to Int.MAX_VALUE)) {
            val by = Pictures.shrink(w, h)!!
            assert((w.toLong() / by) * (h.toLong() / by) <= 960L * 960)
        }
        assertNull(Pictures.shrink(-1, -1))
        assertNull(Pictures.shrink(0, 480))
    }
}
