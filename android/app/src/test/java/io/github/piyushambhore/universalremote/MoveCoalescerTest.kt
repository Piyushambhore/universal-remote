package io.github.piyushambhore.universalremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveCoalescerTest {
    @Test
    fun retainsFullTravelAt120HzWithoutDroppingEvents() {
        val c = MoveCoalescer(minIntervalMs = 22L)
        var totalX = 0
        var totalY = 0
        var sentCount = 0
        for (i in 1..120) {
            val nowMs = (i * (1000.0 / 120.0)).toLong()
            c.accumulate(3.0f, 2.0f, sensitivity = 1.5f)
            c.flushIfDue(nowMs)?.let { (dx, dy) ->
                totalX += dx
                totalY += dy
                sentCount++
            }
        }
        for ((dx, dy) in c.flushBarrier(1000L)) {
            totalX += dx
            totalY += dy
            sentCount++
        }
        assertEquals(540, totalX)
        assertEquals(360, totalY)
        assertTrue("Expected pacing safely below 50/s, got $sentCount", sentCount <= 46)
        assertFalse(c.hasPending())
    }

    @Test
    fun respectsMinimumIntervalAndSubPixelAccumulation() {
        val c = MoveCoalescer(minIntervalMs = 22L)
        c.accumulate(0.3f, 0.3f, 1.0f)
        assertNull(c.flushIfDue(0L)) // rounds to 0, keeps fractional delta
        c.accumulate(0.3f, 0.3f, 1.0f)
        assertEquals(1 to 1, c.flushIfDue(0L)) // 0.6 rounds to 1
        c.accumulate(5.0f, 5.0f, 1.0f)
        assertNull(c.flushIfDue(10L)) // inside 22ms pacing window
        assertEquals(5 to 5, c.flushIfDue(22L)) // exact aggregated delta flushed
    }

    @Test
    fun boundsPendingAccumulatorToPreventDelayedBacklog() {
        val c = MoveCoalescer(minIntervalMs = 22L, maxPending = 200f, maxStep = 100)
        c.accumulate(5000f, -5000f, 3.0f)
        val barrier = c.flushBarrier(100L)
        assertTrue("Expected at most 2 bounded chunks", barrier.size <= 2)
        assertEquals(200, barrier.sumOf { it.first })
        assertEquals(-200, barrier.sumOf { it.second })
        assertFalse(c.hasPending())
    }

    @Test
    fun resetClearsPendingMotionOnDisconnect() {
        val c = MoveCoalescer()
        c.accumulate(40f, -30f, 1.5f)
        assertTrue(c.hasPending())
        c.reset()
        assertFalse(c.hasPending())
        assertTrue(c.flushBarrier(500L).isEmpty())
    }

    @Test
    fun trailingFrameAndScrollStayBounded() {
        val wheel = MoveCoalescer(maxPending = 5f, maxStep = 5)
        wheel.accumulate(1f, 0f, 1f)
        assertEquals(1 to 0, wheel.flushIfDue(100))
        repeat(100000) { wheel.accumulate(-1f, 0f, 1f) }
        assertEquals(18L, wheel.delayMs(104))
        assertEquals(null, wheel.flushIfDue(121))
        assertEquals(-5 to 0, wheel.flushIfDue(122))
        wheel.accumulate(2f, 0f, 1f)
        wheel.reset()
        assertEquals(emptyList<Pair<Int, Int>>(), wheel.flushBarrier(150))
    }
}
