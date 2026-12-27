package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertEquals
import org.junit.Test

class CarWindowTest {
    @Test
    fun movingAlwaysShowsTheMap() {
        assertEquals(CarWindow.MAP, carWindow(parked = false, activePlayback = false, libraryOpen = false))
        assertEquals(CarWindow.MAP, carWindow(parked = false, activePlayback = true, libraryOpen = false))
        assertEquals(CarWindow.MAP, carWindow(parked = false, activePlayback = true, libraryOpen = true))
    }

    @Test
    fun parkedWithNothingLoadedShowsTheLibrary() {
        assertEquals(CarWindow.BROWSER, carWindow(parked = true, activePlayback = false, libraryOpen = false))
        assertEquals(CarWindow.BROWSER, carWindow(parked = true, activePlayback = false, libraryOpen = true))
    }

    @Test
    fun parkedWithLoadedVideoShowsTheVideoUnlessChoosingAnother() {
        assertEquals(CarWindow.VIDEO, carWindow(parked = true, activePlayback = true, libraryOpen = false))
        assertEquals(CarWindow.BROWSER, carWindow(parked = true, activePlayback = true, libraryOpen = true))
    }
}
