package io.github.piyushambhore.universalremote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Single-session pinned TLS WebSocket client for Universal Remote.
 * Holds no persistent pairing data, no automatic reconnect, and fails closed
 * on any TLS, schema, state, or queue error.
 */
class RemoteClient(
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Offline())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val lock = Any()
    private val machine = ProtocolStateMachine()
    private val moveCoalescer = MoveCoalescer()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "ur-heartbeat").apply { isDaemon = true }
    }
    private val lastStatusAt = AtomicLong(0L)

    private var activeClient: OkHttpClient? = null
    private var activeSocket: WebSocket? = null
    private var activePayload: PairPayload? = null
    private var heartbeatTask: ScheduledFuture<*>? = null
    private var pairDeadlineTask: ScheduledFuture<*>? = null

    fun connect(payload: PairPayload, rawLabel: String) {
        val label = PairPayload.validateDeviceLabel(rawLabel)
        val nowSeconds = clockMillis() / 1000L
        if (payload.expiresUnixSeconds <= nowSeconds) {
            _state.value = SessionState.Offline("This QR code has expired. Start pairing again on your desktop.")
            return
        }

        disconnectInternal("Replaced by a new pairing attempt.")

        val client = PinnedTls.createClient(payload, clockMillis)
        val request = Request.Builder()
            .url(payload.wsUrl)
            .header("Host", payload.authority)
            .header("Origin", payload.origin)
            .build()

        synchronized(lock) {
            machine.beginPairing()
            activeClient = client
            activePayload = payload
            _state.value = SessionState.Pairing(payload.origin, payload.shortFingerprint)
            pairDeadlineTask = scheduler.schedule({
                synchronized(lock) {
                    if (activeSocket != null && machine.phase != ProtocolStateMachine.Phase.CONNECTED) {
                        disconnectInternal("Pairing timed out. Start again on your desktop.")
                    }
                }
            }, 55, TimeUnit.SECONDS)

            val ws = client.newWebSocket(request, Listener(payload, label))
            activeSocket = ws
        }
    }

    fun onMoveSample(rawDx: Float, rawDy: Float, sensitivity: Float, nowMs: Long = System.nanoTime() / 1_000_000L): Boolean {
        synchronized(lock) {
            if (activeSocket == null || machine.phase != ProtocolStateMachine.Phase.CONNECTED ||
                "pointer" !in machine.capabilities
            ) return false
            moveCoalescer.accumulate(rawDx, rawDy, sensitivity)
            val frame = moveCoalescer.flushIfDue(nowMs) ?: return false
            return dispatchMoveLocked(frame.first, frame.second)
        }
    }

    fun flushPendingMoves(nowMs: Long = System.nanoTime() / 1_000_000L): Boolean {
        synchronized(lock) {
            if (activeSocket == null || machine.phase != ProtocolStateMachine.Phase.CONNECTED ||
                "pointer" !in machine.capabilities
            ) return false
            val frames = moveCoalescer.flushBarrier(nowMs)
            var ok = true
            for ((dx, dy) in frames) {
                if (!dispatchMoveLocked(dx, dy)) { ok = false; break }
            }
            return ok
        }
    }

    fun sendMove(dx: Int, dy: Int): Boolean =
        sendCommandIfCapable("pointer", flushMoves = false) { seq -> WireProtocol.encodeMove(seq, dx, dy) }

    fun sendClick(): Boolean =
        sendCommandIfCapable("pointer", flushMoves = true) { seq -> WireProtocol.encodeClick(seq) }

    fun sendScroll(delta: Int): Boolean =
        sendCommandIfCapable("pointer", flushMoves = true) { seq -> WireProtocol.encodeScroll(seq, delta) }

    fun sendText(text: String): Boolean {
        return try {
            sendCommandIfCapable("text", flushMoves = true) { seq -> WireProtocol.encodeText(seq, text) }
        } catch (e: IllegalArgumentException) {
            setConnectedNotice(e.message ?: "Invalid text.")
            false
        }
    }

    fun sendMedia(action: String): Boolean =
        sendCommandIfCapable("media", flushMoves = true) { seq -> WireProtocol.encodeMedia(seq, action) }

    fun launchCalculator(): Boolean =
        sendCommandIfCapable("calculator", flushMoves = true) { seq -> WireProtocol.encodeLaunchCalculator(seq) }

    fun disconnect(message: String = "Disconnected. Pair again for a new session.") {
        synchronized(lock) {
            val ws = activeSocket
            if (ws != null && machine.phase == ProtocolStateMachine.Phase.CONNECTED) {
                try {
                    val bye = machine.nextCommand { WireProtocol.encodeBye(it) }
                    ws.send(bye)
                } catch (_: Exception) {
                    // Best-effort bye before immediate close.
                }
            }
            disconnectInternal(message)
        }
    }

    fun shutdown() {
        disconnect("Closed.")
        scheduler.shutdownNow()
    }

    private fun dispatchMoveLocked(dx: Int, dy: Int): Boolean {
        val ws = activeSocket ?: return false
        val json = machine.nextCommand { seq -> WireProtocol.encodeMove(seq, dx, dy) }
        val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
        if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES) {
            disconnectInternal("Connection queue overflow. Pair again.")
            return false
        }
        val sent = ws.send(json)
        if (!sent) {
            disconnectInternal("Connection interrupted. Pair again.")
            return false
        }
        return true
    }

    private fun sendCommandIfCapable(cap: String, flushMoves: Boolean, builder: (Int) -> String): Boolean {
        synchronized(lock) {
            val ws = activeSocket ?: return false
            if (machine.phase != ProtocolStateMachine.Phase.CONNECTED || cap !in machine.capabilities) {
                return false
            }
            if (flushMoves && "pointer" in machine.capabilities) {
                for ((dx, dy) in moveCoalescer.flushBarrier(System.nanoTime() / 1_000_000L)) {
                    if (!dispatchMoveLocked(dx, dy)) return false
                }
            }
            val json = machine.nextCommand(builder)
            val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
            if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES) {
                disconnectInternal("Connection queue overflow. Pair again.")
                return false
            }
            val sent = ws.send(json)
            if (!sent) {
                disconnectInternal("Connection interrupted. Pair again.")
                return false
            }
            setConnectedNotice("")
            return true
        }
    }

    private fun sendStatusHeartbeat() {
        synchronized(lock) {
            val ws = activeSocket ?: return
            if (machine.phase != ProtocolStateMachine.Phase.CONNECTED) return
            if (clockMillis() - lastStatusAt.get() > 15_000L) {
                disconnectInternal("Desktop did not respond. Pair again.")
                return
            }
            val json = machine.nextCommand { WireProtocol.encodeStatus(it) }
            val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
            if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES || !ws.send(json)) {
                disconnectInternal("Connection interrupted. Pair again.")
            }
        }
    }

    private fun setConnectedNotice(notice: String) {
        val current = _state.value
        if (current is SessionState.Connected) {
            _state.value = current.copy(notice = notice)
        }
    }

    private fun disconnectInternal(message: String) {
        heartbeatTask?.cancel(false)
        heartbeatTask = null
        pairDeadlineTask?.cancel(false)
        pairDeadlineTask = null

        val ws = activeSocket
        val client = activeClient
        activeSocket = null
        activeClient = null
        activePayload = null
        moveCoalescer.reset()
        machine.reset()

        try {
            ws?.close(1000, "closed")
        } catch (_: Exception) {
        }
        try {
            client?.dispatcher?.executorService?.shutdown()
            client?.connectionPool?.evictAll()
        } catch (_: Exception) {
        }
        _state.value = SessionState.Offline(message)
    }

    private inner class Listener(
        private val payload: PairPayload,
        private val label: String
    ) : WebSocketListener() {

        private fun isActive(ws: WebSocket): Boolean = synchronized(lock) { activeSocket === ws }

        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                if (activeSocket !== webSocket) {
                    webSocket.cancel()
                    return
                }
                val pairFrame = WireProtocol.encodePair(payload.ticket, label)
                if (!webSocket.send(pairFrame)) {
                    disconnectInternal("Could not send pairing request.")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            synchronized(lock) {
                if (activeSocket !== webSocket) return
                try {
                    val msg = WireProtocol.parseServerMessage(text)
                    val reply = machine.onServerMessage(msg)
                    when (msg) {
                        is ServerMessage.Verify -> {
                            _state.value = SessionState.Verify(
                                origin = payload.origin,
                                shortFingerprint = payload.shortFingerprint,
                                digits = msg.digits
                            )
                        }
                        is ServerMessage.Approved -> {
                            if (reply == null || !webSocket.send(reply)) {
                                disconnectInternal("Could not confirm desktop approval.")
                            }
                        }
                        is ServerMessage.Online -> {
                            pairDeadlineTask?.cancel(false)
                            pairDeadlineTask = null
                            lastStatusAt.set(clockMillis())
                            _state.value = SessionState.Connected(
                                platform = msg.platform,
                                capabilities = msg.capabilities,
                                secondsLeft = msg.seconds,
                                shortFingerprint = payload.shortFingerprint
                            )
                            heartbeatTask = scheduler.scheduleAtFixedRate(
                                { sendStatusHeartbeat() },
                                5, 5, TimeUnit.SECONDS
                            )
                        }
                        is ServerMessage.Status -> {
                            lastStatusAt.set(clockMillis())
                            val current = _state.value
                            if (current is SessionState.Connected) {
                                _state.value = current.copy(secondsLeft = msg.seconds)
                            }
                        }
                        is ServerMessage.Slow -> {
                            setConnectedNotice("Wait before repeating this control.")
                        }
                    }
                } catch (_: Exception) {
                    disconnectInternal("Session closed due to invalid server response.")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (isActive(webSocket)) {
                synchronized(lock) {
                    if (activeSocket === webSocket) {
                        disconnectInternal("Binary frames are rejected.")
                    }
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lock) {
                if (activeSocket === webSocket) {
                    disconnectInternal("Session ended. Pair again with a fresh QR code.")
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lock) {
                if (activeSocket === webSocket) {
                    disconnectInternal("Session ended. Pair again with a fresh QR code.")
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lock) {
                if (activeSocket === webSocket) {
                    val reason = when {
                        t.message?.contains("pin", ignoreCase = true) == true ->
                            "TLS pin mismatch. Connection blocked."
                        t is javax.net.ssl.SSLException ->
                            "TLS verification failed. Check the host QR identity and do not bypass warnings."
                        else ->
                            "Connection ended. Check same private Wi-Fi and start pairing again on your desktop."
                    }
                    disconnectInternal(reason)
                }
            }
        }
    }
}
