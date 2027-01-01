package io.github.piyushambhore.universalremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteDesktopProtocolTest {

    @Test
    fun mapsTouchCoordinatesAccuratelyIncludingLetterboxAndZoom() {
        // 16:9 image inside a 1080x1920 portrait screen -> drawW=1080, drawH=607.5, top=656.25
        assertNull(CoordinateMapper.mapTouchToNormalized(540f, 100f, 1080f, 1920f, 1280, 720))
        assertNull(CoordinateMapper.mapTouchToNormalized(540f, 1800f, 1080f, 1920f, 1280, 720))
        val center = CoordinateMapper.mapTouchToNormalized(540f, 960f, 1080f, 1920f, 1280, 720)
        assertNotNull(center)
        assertTrue(center!!.first in 4990..5010 && center.second in 4990..5010)

        // Exact landscape fit -> corners map cleanly to 0..10000.
        assertEquals(0 to 0, CoordinateMapper.mapTouchToNormalized(0f, 0f, 1280f, 720f, 1280, 720))
        assertEquals(10000 to 10000, CoordinateMapper.mapTouchToNormalized(1280f, 720f, 1280f, 720f, 1280, 720))

        // Zoom 2x centered -> touching center still maps to (5000, 5000); shifting pan moves target.
        val zoomedCenter = CoordinateMapper.mapTouchToNormalized(640f, 360f, 1280f, 720f, 1280, 720, zoom = 2f, panX = 0f, panY = 0f)
        assertEquals(5000 to 5000, zoomedCenter)
        val zoomedLeft = CoordinateMapper.mapTouchToNormalized(640f, 360f, 1280f, 720f, 1280, 720, zoom = 2f, panX = 640f, panY = 0f)
        assertEquals(2500 to 5000, zoomedLeft)

        // Fill mode on portrait phone (1080x2400) streaming 16:9 (1280x720):
        // scale = max(1080/1280, 2400/720) = 3.3333 -> renderedW = 4266.67, overflowX = (4266.67-1080)/2 = 1593.33
        val (fillMaxX, fillMaxY) = CoordinateMapper.maxPan(1080f, 2400f, 1280, 720, zoom = 1f, fillMode = true)
        assertTrue("Expected horizontal pan overflow in Fill portrait, got $fillMaxX", fillMaxX > 1500f)
        assertEquals(0f, fillMaxY, 0.5f)
        val fillCenter = CoordinateMapper.mapTouchToNormalized(540f, 1200f, 1080f, 2400f, 1280, 720, fillMode = true)
        assertNotNull(fillCenter)
        assertTrue(fillCenter!!.first in 4990..5010 && fillCenter.second in 4990..5010)
        // Panning all the way to the left edge exposes x=0 at the left side of the phone screen.
        val fillLeftEdge = CoordinateMapper.mapTouchToNormalized(0f, 1200f, 1080f, 2400f, 1280, 720, zoom = 1f, panX = fillMaxX, panY = 0f, fillMode = true)
        assertNotNull(fillLeftEdge)
        assertTrue("Expected left edge near 0, got ${fillLeftEdge!!.first}", fillLeftEdge.first <= 10)
        // Fit mode on portrait phone at zoom=1 has zero pan overflow.
        val (fitMaxX, fitMaxY) = CoordinateMapper.maxPan(1080f, 2400f, 1280, 720, zoom = 1f, fillMode = false)
        assertEquals(0f, fitMaxX, 0.5f)
        assertEquals(0f, fitMaxY, 0.5f)
    }

    @Test
    fun overlayControlsStateTogglesCleanly() {
        val initial = OverlayControlsState()
        assertTrue(initial.visible)
        val hidden = initial.hide()
        assertTrue(!hidden.visible)
        val restored = hidden.show()
        assertTrue(restored.visible)
        assertTrue(!restored.toggle().visible)
    }

    @Test
    fun parsesValidAndRejectsInvalidVideoFrames() {
        val valid = byteArrayOf(
            0x00, 0x00, 0x00, 0x07, // seq = 7
            0x05, 0x00,             // width = 1280
            0x02, 0xD0.toByte(),             // height = 720
            0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte()
        )
        val parsed = VideoProtocol.parseFrame(valid)
        assertEquals(7L, parsed.seq)
        assertEquals(1280, parsed.width)
        assertEquals(720, parsed.height)
        assertEquals(6, parsed.jpeg.size)

        // Bad magic
        val badMagic = valid.copyOf().apply { this[8] = 0x00 }
        try { VideoProtocol.parseFrame(badMagic); throw AssertionError("Accepted bad magic") }
        catch (_: IllegalArgumentException) {}

        // Seq 0
        val badSeq = valid.copyOf().apply { this[3] = 0x00 }
        try { VideoProtocol.parseFrame(badSeq); throw AssertionError("Accepted seq 0") }
        catch (_: IllegalArgumentException) {}

        // Too short
        try { VideoProtocol.parseFrame(ByteArray(8)); throw AssertionError("Accepted empty frame") }
        catch (_: IllegalArgumentException) {}
    }

    @Test
    fun encodesDesktopControlsAndValidatesDesktopGrant() {
        assertEquals("[1,3,\"abs\",5000,2500]", WireProtocol.encodeAbs(3, 5000, 2500))
        assertEquals("[1,4,\"desktop\",\"start\"]", WireProtocol.encodeDesktop(4, "start"))
        assertEquals("[1,5,\"desktop\",\"stop\"]", WireProtocol.encodeDesktop(5, "stop"))
        assertEquals("[1,6,\"key\",\"esc\"]", WireProtocol.encodeLive(6, "key", "esc"))
        assertEquals("[1,7,\"rclick\"]", WireProtocol.encodeRightClick(7))

        val token = "AAAAAAAAAAAAAAAAAAAAAA"
        val grant = WireProtocol.parseServerMessage("[1,\"desktop\",\"$token\",1920,1080,0]") as ServerMessage.Desktop
        assertEquals(token, grant.token)
        assertEquals(1920, grant.width)
        assertEquals(1080, grant.height)
        assertEquals(0, grant.monitorIndex)

        // Desktop grant must be rejected without desktop1 capability.
        val m = ProtocolStateMachine()
        m.beginPairing()
        m.onServerMessage(ServerMessage.Verify("123456"))
        m.onServerMessage(ServerMessage.Approved("0123456789ABCDEF0123456789ABCDEF"))
        m.onServerMessage(ServerMessage.Online("Windows", setOf("pointer", "live1"), 900))
        try { m.onServerMessage(grant); throw AssertionError("Accepted desktop grant without desktop1") }
        catch (_: IllegalArgumentException) {}
    }
}
