package com.av123.video.ui.components.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NetworkSpeedMonitorTest {

    @Test
    fun computeBytesPerSecond_calculatesExpectedRate() {
        assertEquals(2048L, computeBytesPerSecond(prevBytes = 1000L, currBytes = 3048L, elapsedMs = 1000L))
        assertEquals(4096L, computeBytesPerSecond(prevBytes = 1000L, currBytes = 3048L, elapsedMs = 500L))
        assertEquals(0L, computeBytesPerSecond(prevBytes = 5000L, currBytes = 5000L, elapsedMs = 1000L))
    }

    @Test
    fun computeBytesPerSecond_returnsNullForInvalidSamples() {
        assertNull(computeBytesPerSecond(prevBytes = -1L, currBytes = 1000L, elapsedMs = 1000L))
        assertNull(computeBytesPerSecond(prevBytes = 1000L, currBytes = -1L, elapsedMs = 1000L))
        assertNull(computeBytesPerSecond(prevBytes = 1000L, currBytes = 2000L, elapsedMs = 0L))
        assertNull(computeBytesPerSecond(prevBytes = 2000L, currBytes = 1000L, elapsedMs = 1000L))
    }

    @Test
    fun formatNetworkSpeed_formatsAcrossUnits() {
        assertEquals("0 KB/s", formatNetworkSpeed(-50L))
        assertEquals("0 KB/s", formatNetworkSpeed(0L))
        assertEquals("0 KB/s", formatNetworkSpeed(1023L))
        assertEquals("1 KB/s", formatNetworkSpeed(1024L))
        assertEquals("512 KB/s", formatNetworkSpeed(512L * 1024L))
        assertEquals("1.0 MB/s", formatNetworkSpeed(1024L * 1024L))
        assertEquals("2.5 MB/s", formatNetworkSpeed((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.0 GB/s", formatNetworkSpeed(1024L * 1024L * 1024L))
    }
}
