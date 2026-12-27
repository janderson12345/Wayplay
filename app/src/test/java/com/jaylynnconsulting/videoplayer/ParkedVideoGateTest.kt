package com.jaylynnconsulting.videoplayer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParkedVideoGateTest {
    @Test
    fun `stays closed until the phone has been still for a few seconds`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        assertFalse(gate.isParked(1_000L, true))
        gate.onLocation(40.0, -74.0, 0f, 2_000L)
        assertFalse(gate.isParked(3_999L, true))
        assertTrue(gate.isParked(4_000L, true))
    }

    @Test
    fun `one fix alone never says the phone is parked`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        assertFalse(gate.isParked(3_500L, true))
        assertFalse(gate.isParked(4_000L, true))
    }

    @Test
    fun `speed above a few km per hour closes it straight away`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, 0f, 0L)
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        assertTrue(gate.isParked(3_000L, true))
        gate.onLocation(40.0001, -74.0, 2f, 3_500L)
        assertFalse(gate.isParked(3_500L, true))
        gate.onLocation(40.0001, -74.0, 0f, 4_000L)
        gate.onLocation(40.0001, -74.0, 0f, 5_000L)
        assertFalse(gate.isParked(6_999L, true))
        assertTrue(gate.isParked(7_000L, true))
    }

    @Test
    fun `a normal gap between fixes while standing still keeps it parked`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, 0f, 0L)
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        assertTrue(gate.isParked(3_000L, true))
        // The network provider can go 20 seconds between fixes at a standstill.
        assertTrue(gate.isParked(21_000L, true))
        // Beyond the stale limit the location is treated as lost.
        assertFalse(gate.isParked(26_000L, true))
    }

    @Test
    fun `missing permission or an old fix closes it and starts the wait over`() {
        val gate = ParkedVideoGate(staleMs = 3_000L)
        gate.onLocation(40.0, -74.0, 0f, 0L)
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        assertTrue(gate.isParked(3_000L, true))
        assertFalse(gate.isParked(3_000L, false))
        gate.onLocation(40.0, -74.0, 0f, 4_000L)
        gate.onLocation(40.0, -74.0, 0f, 5_000L)
        assertFalse(gate.isParked(6_999L, true))
        assertTrue(gate.isParked(7_000L, true))
        // No fix for the stale limit: not parked any more.
        assertFalse(gate.isParked(8_000L, true))
        gate.onLocation(40.0, -74.0, 0f, 9_000L)
        gate.onLocation(40.0, -74.0, 0f, 10_000L)
        assertFalse(gate.isParked(11_999L, true))
        assertTrue(gate.isParked(12_000L, true))
    }

    @Test
    fun `without a reported speed, position changes stand in for speed`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, null, 0L)
        assertFalse(gate.isParked(3_000L, true))
        // About 11 m in a second: clearly moving.
        gate.onLocation(40.0001, -74.0, null, 1_000L)
        assertFalse(gate.isParked(4_000L, true))
        // Still in the same place for a while.
        gate.onLocation(40.0001, -74.0, null, 2_000L)
        gate.onLocation(40.0001, -74.0, null, 3_000L)
        assertFalse(gate.isParked(4_999L, true))
        assertTrue(gate.isParked(5_000L, true))
    }

    @Test
    fun `reset needs fresh fixes and the full wait again`() {
        val gate = ParkedVideoGate()
        gate.onLocation(40.0, -74.0, 0f, 0L)
        gate.onLocation(40.0, -74.0, 0f, 1_000L)
        gate.reset()
        assertFalse(gate.isParked(3_000L, true))
        gate.onLocation(40.0, -74.0, 0f, 4_000L)
        gate.onLocation(40.0, -74.0, 0f, 5_000L)
        assertFalse(gate.isParked(6_999L, true))
        assertTrue(gate.isParked(7_000L, true))
    }
}
