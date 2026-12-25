package com.voxareader.app.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class EdgeTtsDrmTest {

    @Before
    fun setUp() {
        EdgeTtsDrm.resetClockSkewForTesting()
    }

    @Test
    fun matchesGoldenPythonV2Tokens() {
        assertEquals(
            "2CD23A2CA0B2595A-F3C846C370E05F9CC83ACC5F995C5F5D87A4D0F14CE8936A0F902E64099E38A2",
            EdgeTtsDrm.generateSecMsGec(1_700_000_000.0),
        )
        assertEquals(
            "0919602B5750900A-EC9DD394F23CB5635CF62A0E8E24136DCD32B26D10C543B10082E482D7516397",
            EdgeTtsDrm.generateSecMsGec(1_700_000_100.0),
        )
        assertEquals(
            "0919602B5750900A-EC9DD394F23CB5635CF62A0E8E24136DCD32B26D10C543B10082E482D7516397",
            EdgeTtsDrm.generateSecMsGec(1_700_000_399.0),
        )
        assertEquals(
            "73C7C85FE76CF347-452672184D494A9F80E179C2FBFEE2E98480C4D4AAFC1F4A577E43B023BEEEC9",
            EdgeTtsDrm.generateSecMsGec(1_700_000_400.0),
        )
    }

    @Test
    fun deterministicWithinFiveMinuteWindow() {
        val base = 1_700_000_100.0
        assertEquals(EdgeTtsDrm.generateSecMsGec(base), EdgeTtsDrm.generateSecMsGec(base + 299.0))
        assertNotEquals(EdgeTtsDrm.generateSecMsGec(base), EdgeTtsDrm.generateSecMsGec(base + 300.0))
    }

    @Test
    fun parsesRfc2616DateAndAdjustsSkew() {
        assertEquals(1_700_000_000.0, EdgeTtsDrm.parseRfc2616Date("Tue, 14 Nov 2023 22:13:20 GMT")!!, 0.5)
        assertNull(EdgeTtsDrm.parseRfc2616Date("not a date"))
        assertNull(EdgeTtsDrm.parseRfc2616Date(""))

        EdgeTtsDrm.adjustClockSkewSeconds(5.0)
        EdgeTtsDrm.adjustClockSkewSeconds(-2.0)
        assertEquals(3.0, EdgeTtsDrm.clockSkewSeconds, 0.001)
    }

    @Test
    fun generatesValidMuidFormat() {
        val muid = EdgeTtsDrm.generateMuid()
        assertTrue(Regex("^[0-9A-F]{32}$").matches(muid))
    }
}
