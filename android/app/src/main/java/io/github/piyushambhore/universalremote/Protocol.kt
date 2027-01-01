package io.github.piyushambhore.universalremote

import org.json.JSONArray
import java.nio.charset.StandardCharsets

sealed interface SessionState {
    data class Offline(val notice: String = "") : SessionState
    data class Pairing(val origin: String, val shortFingerprint: String) : SessionState
    data class Verify(val origin: String, val shortFingerprint: String, val digits: String) : SessionState
    data class Connected(
        val platform: String,
        val capabilities: Set<String>,
        val secondsLeft: Int,
        val shortFingerprint: String,
        val notice: String = "",
        val epoch: Long = 0,
        val keyboard: String = "Tap to type"
    ) : SessionState
}

sealed interface ServerMessage {
    data class Verify(val digits: String) : ServerMessage
    data class Approved(val nonce: String) : ServerMessage
    data class Online(val platform: String, val capabilities: Set<String>, val seconds: Int) : ServerMessage
    data class Status(val seconds: Int) : ServerMessage
    data class Receipt(val sequence: Int, val accepted: Boolean) : ServerMessage
    data class Blocked(val sequence: Int) : ServerMessage
    data class Editable(val editable: Boolean) : ServerMessage
    data class Desktop(val token: String, val width: Int, val height: Int, val monitorIndex: Int) : ServerMessage
    data object Slow : ServerMessage
}

object WireProtocol {
    const val VERSION = 1
    const val MAX_FRAME_BYTES = 1024
    const val MAX_OUTBOUND_QUEUE_BYTES = 4096L
    const val NORM_MAX = 10000
    val KNOWN_CAPABILITIES = setOf("pointer", "text", "media", "calculator", "live1", "desktop1")
    val ALLOWED_MEDIA = setOf("toggle", "up", "down", "mute")

    private val DIGITS_6 = Regex("^[0-9]{6}$")
    private val NONCE_HEX = Regex("^[0-9A-Fa-f]{32}$")
    private val TOKEN_22 = Regex("^[A-Za-z0-9_-]{22}$")

    fun encodePair(ticket: String, label: String): String {
        val arr = JSONArray().put(VERSION).put("pair").put(ticket).put(label)
        return checkSize(arr.toString())
    }

    fun encodeReady(nonce: String): String {
        require(NONCE_HEX.matches(nonce)) { "Invalid approval nonce." }
        val arr = JSONArray().put(VERSION).put("ready").put(nonce)
        return checkSize(arr.toString())
    }

    fun encodeMove(sequence: Int, dx: Int, dy: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        val cx = dx.coerceIn(-100, 100)
        val cy = dy.coerceIn(-100, 100)
        return checkSize(JSONArray().put(VERSION).put(sequence).put("move").put(cx).put(cy).toString())
    }

    fun encodeAbs(sequence: Int, nx: Int, ny: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        val cx = nx.coerceIn(0, NORM_MAX)
        val cy = ny.coerceIn(0, NORM_MAX)
        return checkSize(JSONArray().put(VERSION).put(sequence).put("abs").put(cx).put(cy).toString())
    }

    fun encodeDesktop(sequence: Int, action: String): String {
        require(sequence >= 1) { "Invalid sequence." }
        require(action == "start" || action == "stop") { "Invalid desktop action." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("desktop").put(action).toString())
    }

    fun encodePause(sequence: Int, action: String): String {
        require(sequence >= 1) { "Invalid sequence." }
        require(action == "background" || action == "resume") { "Invalid pause action." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("pause").put(action).toString())
    }

    fun encodeClick(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("click").toString())
    }

    fun encodeRightClick(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("rclick").toString())
    }

    fun encodeScroll(sequence: Int, delta: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        val clamped = delta.coerceIn(-5, 5)
        return checkSize(JSONArray().put(VERSION).put(sequence).put("scroll").put(clamped).toString())
    }

    fun encodeText(sequence: Int, text: String): String {
        require(sequence >= 1) { "Invalid sequence." }
        val valid = PairPayload.validateTextInput(text)
        return checkSize(JSONArray().put(VERSION).put(sequence).put("text").put(valid).toString())
    }

    fun encodeLive(sequence: Int, op: String, value: String): String {
        require(sequence > 0)
        if (op == "text") return encodeText(sequence, value)
        require((op == "key" && value in keys) || (op == "drag" && value in setOf("down", "up")))
        return checkSize(JSONArray().put(VERSION).put(sequence).put(op).put(value).toString())
    }

    private val keys = setOf("arm", "esc", "backspace", "enter", "tab", "left", "right", "up", "down",
        "shiftLeft", "shiftRight", "shiftUp", "shiftDown", "shiftTab", "copy", "paste", "undo", "next", "previous")

    fun encodeMedia(sequence: Int, action: String): String {
        require(sequence >= 1) { "Invalid sequence." }
        require(action in ALLOWED_MEDIA) { "Unsupported media action." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("media").put(action).toString())
    }

    fun encodeLaunchCalculator(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("launch").put("calculator").toString())
    }

    fun encodeStatus(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("status").toString())
    }

    fun encodeBye(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("bye").toString())
    }

    fun parseServerMessage(raw: String): ServerMessage {
        val bytes = raw.toByteArray(StandardCharsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= MAX_FRAME_BYTES) {
            "Server message exceeded size limit."
        }
        val arr = JSONArray(raw)
        require(arr.length() >= 2) { "Malformed server message." }
        val v = arr.get(0)
        require(v is Int && v == VERSION) { "Protocol version mismatch." }
        val kind = arr.get(1)
        require(kind is String) { "Invalid message kind." }

        return when (kind) {
            "verify" -> {
                require(arr.length() == 3) { "Invalid verify frame." }
                val digits = arr.get(2)
                require(digits is String && DIGITS_6.matches(digits)) { "Invalid verify code." }
                ServerMessage.Verify(digits)
            }
            "approved" -> {
                require(arr.length() == 3) { "Invalid approved frame." }
                val nonce = arr.get(2)
                require(nonce is String && NONCE_HEX.matches(nonce)) { "Invalid approval nonce." }
                ServerMessage.Approved(nonce)
            }
            "online" -> {
                require(arr.length() == 5) { "Invalid online frame." }
                val platform = arr.get(2)
                val capsArr = arr.get(3)
                val seconds = arr.get(4)
                require(platform is String && platform.isNotEmpty() && platform.length <= 32) {
                    "Invalid platform name."
                }
                require(capsArr is JSONArray && capsArr.length() <= KNOWN_CAPABILITIES.size) {
                    "Invalid capabilities list."
                }
                val caps = LinkedHashSet<String>()
                for (i in 0 until capsArr.length()) {
                    val c = capsArr.get(i)
                    require(c is String && c in KNOWN_CAPABILITIES) { "Unsupported capability." }
                    require(caps.add(c))
                }
                require(seconds is Int && (seconds == 900 || ("live1" in caps && seconds in setOf(1800, 3600, 0)))) { "Invalid session duration." }
                ServerMessage.Online(platform, caps, seconds)
            }
            "status" -> {
                require(arr.length() == 3) { "Invalid status frame." }
                val seconds = arr.get(2)
                require(seconds is Int && seconds in 0..3600) { "Invalid status seconds." }
                ServerMessage.Status(seconds)
            }
            "ack", "focus" -> {
                val seq = arr.get(2)
                require(arr.length() == 3 && seq is Int && seq > 0)
                ServerMessage.Receipt(seq, kind == "ack")
            }
            "blocked" -> {
                val seq = arr.get(2)
                require(arr.length() == 3 && seq is Int && seq > 0)
                ServerMessage.Blocked(seq)
            }
            "editable" -> {
                val flag = arr.get(2)
                require(arr.length() == 3 && flag is Int && (flag == 0 || flag == 1))
                ServerMessage.Editable(flag == 1)
            }
            "desktop" -> {
                require(arr.length() == 6) { "Invalid desktop grant frame." }
                val token = arr.get(2)
                val w = arr.get(3)
                val h = arr.get(4)
                val monIdx = arr.get(5)
                require(token is String && TOKEN_22.matches(token)) { "Invalid video token." }
                require(w is Int && w in 1..16384 && h is Int && h in 1..16384) { "Invalid monitor dimensions." }
                require(monIdx is Int && monIdx in 0..15) { "Invalid monitor index." }
                ServerMessage.Desktop(token, w, h, monIdx)
            }
            "slow" -> {
                require(arr.length() == 2) { "Invalid slow frame." }
                ServerMessage.Slow
            }
            else -> throw IllegalArgumentException("Unknown server message.")
        }
    }

    private fun checkSize(json: String): String {
        val len = json.toByteArray(StandardCharsets.UTF_8).size
        require(len <= MAX_FRAME_BYTES) { "Message exceeds 1,024-byte protocol limit." }
        return json
    }
}

/**
 * Pure state guard so unit tests can verify transition, sequence, approval,
 * and replay rules without opening sockets.
 */
class ProtocolStateMachine {
    enum class Phase { OFFLINE, PAIRING, VERIFY, READY_SENT, CONNECTED }

    var phase: Phase = Phase.OFFLINE
        private set
    var sequence: Int = 0
        private set
    var capabilities: Set<String> = emptySet()
        private set
    var platform: String = ""
        private set
    var secondsLeft: Int = 0
        private set

    fun beginPairing() {
        phase = Phase.PAIRING
        sequence = 0
        capabilities = emptySet()
        platform = ""
        secondsLeft = 0
    }

    fun onServerMessage(msg: ServerMessage): String? = when (msg) {
        is ServerMessage.Verify -> {
            require(phase == Phase.PAIRING) { "Unexpected verify message." }
            phase = Phase.VERIFY
            null
        }
        is ServerMessage.Approved -> {
            require(phase == Phase.VERIFY) { "Unexpected approved message." }
            phase = Phase.READY_SENT
            WireProtocol.encodeReady(msg.nonce)
        }
        is ServerMessage.Online -> {
            require(phase == Phase.READY_SENT) { "Unexpected online message." }
            phase = Phase.CONNECTED
            platform = msg.platform
            capabilities = msg.capabilities
            secondsLeft = msg.seconds
            sequence = 0
            null
        }
        is ServerMessage.Status -> {
            require(phase == Phase.CONNECTED) { "Unexpected status message." }
            require(if (secondsLeft == 0) msg.seconds == 0 else msg.seconds in 1..secondsLeft)
            secondsLeft = msg.seconds
            null
        }
        is ServerMessage.Receipt -> {
            require(phase == Phase.CONNECTED && "live1" in capabilities && msg.sequence <= sequence)
            null
        }
        is ServerMessage.Blocked -> {
            require(phase == Phase.CONNECTED && "live1" in capabilities && msg.sequence <= sequence)
            null
        }
        is ServerMessage.Editable -> {
            require(phase == Phase.CONNECTED && "live1" in capabilities)
            null
        }
        is ServerMessage.Desktop -> {
            require(phase == Phase.CONNECTED && "desktop1" in capabilities)
            null
        }
        is ServerMessage.Slow -> {
            require(phase == Phase.CONNECTED) { "Unexpected slow message." }
            null
        }
    }

    fun nextCommand(builder: (Int) -> String): String {
        require(phase == Phase.CONNECTED) { "Session is not approved and online." }
        val frame = builder(sequence + 1)
        sequence += 1
        return frame
    }

    fun reset() {
        phase = Phase.OFFLINE
        sequence = 0
        capabilities = emptySet()
        platform = ""
        secondsLeft = 0
    }
}

// Keep only sequence numbers and action classes. Never retain user text for retries.
internal class Receipts {
    data class Pending(val sequence: Int, val type: String, val sent: Long)
    private val pending = java.util.ArrayDeque<Pending>()
    fun record(sequence: Int, type: String, now: Long) {
        require(pending.size < 24)
        pending.addLast(Pending(sequence, type, now))
    }
    fun take(sequence: Int): String {
        require(pending.peekFirst()?.sequence == sequence)
        return pending.removeFirst().type
    }
    fun takeIfMatches(sequence: Int): String? =
        if (pending.peekFirst()?.sequence == sequence) pending.removeFirst().type else null
    fun expired(now: Long) = pending.peekFirst()?.let { now - it.sent >= 3000L } ?: false
    fun reset() = pending.clear()
}

data class RawVideoFrame(val seq: Long, val width: Int, val height: Int, val jpeg: ByteArray)

object VideoProtocol {
    const val HEADER_BYTES = 8
    const val MAX_FRAME_BYTES = 512 * 1024

    fun parseFrame(bytes: ByteArray): RawVideoFrame {
        require(bytes.size > HEADER_BYTES && bytes.size <= HEADER_BYTES + MAX_FRAME_BYTES) {
            "Video frame out of bounds."
        }
        val seq = ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)
        val width = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
        val height = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
        require(seq > 0L && width in 2..4096 && height in 2..4096) { "Invalid video header." }
        // Require JPEG SOI marker (FF D8).
        require((bytes[HEADER_BYTES].toInt() and 0xFF) == 0xFF && (bytes[HEADER_BYTES + 1].toInt() and 0xFF) == 0xD8) {
            "Unexpected video payload."
        }
        val jpeg = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        return RawVideoFrame(seq, width, height, jpeg)
    }

    fun encodeVideoHello(token: String): String =
        JSONArray().put(WireProtocol.VERSION).put("video").put(token).toString()

    fun encodeVideoAck(seq: Long): String =
        JSONArray().put(WireProtocol.VERSION).put(seq).toString()
}

object CoordinateMapper {
    /**
     * Computes maximum pan offsets (half the overflow beyond the viewport) for Fit or Fill
     * scaling with zoom, so panning reaches every pixel without exposing empty borders.
     */
    fun maxPan(
        viewW: Float,
        viewH: Float,
        frameW: Int,
        frameH: Int,
        zoom: Float = 1f,
        fillMode: Boolean = false
    ): Pair<Float, Float> {
        if (viewW <= 0f || viewH <= 0f || frameW <= 0 || frameH <= 0 || zoom <= 0f) return 0f to 0f
        val baseScale = if (fillMode) {
            maxOf(viewW / frameW.toFloat(), viewH / frameH.toFloat())
        } else {
            minOf(viewW / frameW.toFloat(), viewH / frameH.toFloat())
        }
        val renderedW = frameW * baseScale * zoom
        val renderedH = frameH * baseScale * zoom
        val maxX = ((renderedW - viewW) / 2f).coerceAtLeast(0f)
        val maxY = ((renderedH - viewH) / 2f).coerceAtLeast(0f)
        return maxX to maxY
    }

    /**
     * Maps a touch point in the view coordinate system onto normalized [0..10000]
     * coordinates on the streamed desktop image, accounting for Fit/Fill mode,
     * zoom, and pan. Returns null if the touch lands in a letterbox margin.
     */
    fun mapTouchToNormalized(
        touchX: Float,
        touchY: Float,
        viewW: Float,
        viewH: Float,
        frameW: Int,
        frameH: Int,
        zoom: Float = 1f,
        panX: Float = 0f,
        panY: Float = 0f,
        fillMode: Boolean = false
    ): Pair<Int, Int>? {
        if (viewW <= 0f || viewH <= 0f || frameW <= 0 || frameH <= 0 || zoom <= 0f) return null
        val cx = viewW / 2f
        val cy = viewH / 2f
        val unscaledX = ((touchX - cx - panX) / zoom) + cx
        val unscaledY = ((touchY - cy - panY) / zoom) + cy

        val scale = if (fillMode) {
            maxOf(viewW / frameW.toFloat(), viewH / frameH.toFloat())
        } else {
            minOf(viewW / frameW.toFloat(), viewH / frameH.toFloat())
        }
        val drawW = frameW * scale
        val drawH = frameH * scale
        val left = (viewW - drawW) / 2f
        val top = (viewH - drawH) / 2f

        val u = (unscaledX - left) / drawW
        val v = (unscaledY - top) / drawH
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        val nx = (u * WireProtocol.NORM_MAX).toInt().coerceIn(0, WireProtocol.NORM_MAX)
        val ny = (v * WireProtocol.NORM_MAX).toInt().coerceIn(0, WireProtocol.NORM_MAX)
        return nx to ny
    }
}

data class OverlayControlsState(val visible: Boolean = true) {
    fun hide() = copy(visible = false)
    fun show() = copy(visible = true)
    fun toggle() = copy(visible = !visible)
}

/**
 * Pure gesture arbitrator for Live Desktop. Separates one-finger tap/drag/pan
 * from two-finger natural vertical scrolling and two-finger pinch zoom.
 * Once two fingers lock to scroll or zoom, lifting one finger does not trigger
 * accidental clicks or drags until all fingers leave the screen.
 */
class GestureArbitrator(
    private val scrollTriggerPx: Float = 18f,
    private val zoomTriggerPx: Float = 24f,
    private val pixelsPerNotch: Float = 28f
) {
    enum class Mode { IDLE, ONE_FINGER, TWO_FINGER_UNDECIDED, TWO_FINGER_SCROLL, TWO_FINGER_ZOOM }

    var mode: Mode = Mode.IDLE
        private set
    private var startCentroidY = 0f
    private var startSpread = 0f
    private var lastCentroidY = 0f

    /**
     * Updates the gesture state and returns a natural vertical wheel delta
     * (negative when fingers swipe up -> Windows wheel down; positive when fingers
     * swipe down -> Windows wheel up) while in [Mode.TWO_FINGER_SCROLL].
     */
    fun onPointerUpdate(fingerCount: Int, centroidY: Float, spread: Float): Float {
        if (fingerCount <= 0) {
            reset()
            return 0f
        }
        if (fingerCount == 1) {
            if (mode == Mode.IDLE) mode = Mode.ONE_FINGER
            return 0f
        }
        if (mode == Mode.IDLE || mode == Mode.ONE_FINGER) {
            mode = Mode.TWO_FINGER_UNDECIDED
            startCentroidY = centroidY
            lastCentroidY = centroidY
            startSpread = spread
            return 0f
        }
        if (mode == Mode.TWO_FINGER_UNDECIDED) {
            val dyFromStart = centroidY - startCentroidY
            val dSpreadFromStart = spread - startSpread
            val absDy = kotlin.math.abs(dyFromStart)
            val absSpread = kotlin.math.abs(dSpreadFromStart)
            if (absDy >= scrollTriggerPx && absDy > absSpread * 1.4f) {
                mode = Mode.TWO_FINGER_SCROLL
                val delta = (centroidY - lastCentroidY) / pixelsPerNotch
                lastCentroidY = centroidY
                return delta
            }
            if (absSpread >= zoomTriggerPx && absSpread > absDy * 1.2f) {
                mode = Mode.TWO_FINGER_ZOOM
                lastCentroidY = centroidY
                return 0f
            }
            return 0f
        }
        if (mode == Mode.TWO_FINGER_SCROLL) {
            val dy = centroidY - lastCentroidY
            lastCentroidY = centroidY
            return dy / pixelsPerNotch
        }
        lastCentroidY = centroidY
        return 0f
    }

    fun reset() {
        mode = Mode.IDLE
        startCentroidY = 0f
        startSpread = 0f
        lastCentroidY = 0f
    }
}

/**
 * Bounded in-memory grace period for brief Android app switches while the screen
 * stays interactive. Never persists state, never extends session expiry, and
 * fails closed when the screen turns off or the grace deadline elapses.
 */
class AppLifecycleGrace(private val graceMs: Long = GRACE_MS) {
    companion object {
        const val GRACE_MS = 60_000L
    }

    private var paused = false
    private var pausedAtMs = 0L
    private var deadlineMs = 0L

    val isPaused: Boolean get() = paused

    fun pause(nowMs: Long, interactive: Boolean, sessionRemainingSeconds: Int): Boolean {
        if (!interactive) {
            reset()
            return false
        }
        val maxGrace = if (sessionRemainingSeconds <= 0) graceMs
        else minOf(graceMs, sessionRemainingSeconds * 1000L)
        if (maxGrace <= 0L) {
            reset()
            return false
        }
        paused = true
        pausedAtMs = nowMs
        deadlineMs = nowMs + maxGrace
        return true
    }

    fun canResume(nowMs: Long): Boolean =
        paused && nowMs >= pausedAtMs && nowMs < deadlineMs

    fun isExpired(nowMs: Long): Boolean =
        paused && (nowMs < pausedAtMs || nowMs >= deadlineMs)

    fun remainingMs(nowMs: Long): Long =
        if (!paused || nowMs < pausedAtMs) 0L else (deadlineMs - nowMs).coerceAtLeast(0L)

    fun reset() {
        paused = false
        pausedAtMs = 0L
        deadlineMs = 0L
    }
}
