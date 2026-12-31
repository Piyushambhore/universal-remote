package io.github.piyushambhore.universalremote

import kotlin.math.roundToInt

/**
 * Bounded O(1) movement-delta coalescer with ordering barriers.
 *
 * Accumulates every sub-frame touch delta so no finger travel is dropped,
 * paces outbound frames safely under the host's 50 msg/s rate budget,
 * caps pending travel to prevent delayed backlogs, and flushes pending
 * motion immediately before click, scroll, text, media, or launch. Disconnect discards pending input.
 */
class MoveCoalescer(
    private val minIntervalMs: Long = 22L,
    private val maxPending: Float = 200f,
    private val maxStep: Int = 100
) {
    private var pendingX = 0f
    private var pendingY = 0f
    private var lastFlushMs = -minIntervalMs

    @Synchronized
    fun accumulate(rawDx: Float, rawDy: Float, sensitivity: Float) {
        val scale = sensitivity.coerceIn(0.5f, 3.0f)
        pendingX = (pendingX + rawDx * scale).coerceIn(-maxPending, maxPending)
        pendingY = (pendingY + rawDy * scale).coerceIn(-maxPending, maxPending)
    }

    @Synchronized
    fun flushIfDue(nowMs: Long): Pair<Int, Int>? {
        if (nowMs - lastFlushMs < minIntervalMs) return null
        val dx = pendingX.roundToInt().coerceIn(-maxStep, maxStep)
        val dy = pendingY.roundToInt().coerceIn(-maxStep, maxStep)
        if (dx == 0 && dy == 0) return null
        pendingX -= dx
        pendingY -= dy
        lastFlushMs = nowMs
        return dx to dy
    }

    /**
     * Ordering barrier: drains bounded pending movement (at most 2 frames)
     * before click, scroll, text, media, launch, or pointer release.
     */
    @Synchronized
    fun flushBarrier(nowMs: Long): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>(2)
        repeat(2) {
            val dx = pendingX.roundToInt().coerceIn(-maxStep, maxStep)
            val dy = pendingY.roundToInt().coerceIn(-maxStep, maxStep)
            if (dx == 0 && dy == 0) {
                pendingX = 0f
                pendingY = 0f
                return out
            }
            pendingX -= dx
            pendingY -= dy
            out.add(dx to dy)
            lastFlushMs = nowMs
        }
        pendingX = 0f
        pendingY = 0f
        return out
    }

    @Synchronized
    fun reset() {
        pendingX = 0f
        pendingY = 0f
        lastFlushMs = -minIntervalMs
    }

    @Synchronized
    fun delayMs(nowMs: Long): Long = (minIntervalMs - (nowMs - lastFlushMs)).coerceIn(1L, minIntervalMs)

    @Synchronized
    fun hasPending(): Boolean =
        pendingX.roundToInt() != 0 || pendingY.roundToInt() != 0
}
