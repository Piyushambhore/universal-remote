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
    data object Slow : ServerMessage
}

object WireProtocol {
    const val VERSION = 1
    const val MAX_FRAME_BYTES = 1024
    const val MAX_OUTBOUND_QUEUE_BYTES = 4096L
    val KNOWN_CAPABILITIES = setOf("pointer", "text", "media", "calculator", "live1")
    val ALLOWED_MEDIA = setOf("toggle", "up", "down", "mute")

    private val DIGITS_6 = Regex("^[0-9]{6}$")
    private val NONCE_HEX = Regex("^[0-9A-Fa-f]{32}$")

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

    fun encodeClick(sequence: Int): String {
        require(sequence >= 1) { "Invalid sequence." }
        return checkSize(JSONArray().put(VERSION).put(sequence).put("click").toString())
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

    private val keys = setOf("arm", "backspace", "enter", "tab", "left", "right", "up", "down",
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
    fun expired(now: Long) = pending.peekFirst()?.let { now - it.sent >= 3000L } ?: false
    fun reset() = pending.clear()
}
