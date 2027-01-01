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
import java.util.concurrent.ScheduledThreadPoolExecutor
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
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused.asStateFlow()
    private val _autoKeyboardEnabled = MutableStateFlow(true)
    val autoKeyboardEnabled: StateFlow<Boolean> = _autoKeyboardEnabled.asStateFlow()
    private val _editablePromptEpoch = MutableStateFlow(0L)
    val editablePromptEpoch: StateFlow<Long> = _editablePromptEpoch.asStateFlow()
    private val _keyboardDisarmEpoch = MutableStateFlow(0L)
    val keyboardDisarmEpoch: StateFlow<Long> = _keyboardDisarmEpoch.asStateFlow()
    private val videoClient = VideoClient(clockMillis)
    val videoState: StateFlow<VideoUiState> = videoClient.state
    private var activePayload: PairPayload? = null
    @Volatile var lastDisconnectReason: String = ""
        private set

    private val lock = Any()
    private val lifecycleGrace = AppLifecycleGrace()
    private var pauseExpireTask: ScheduledFuture<*>? = null
    private var resumeDesktopAfterPause = false
    private var lastTapAtMs: Long = 0L
    private var epoch = 0L
    private val receipts = Receipts()
    private var watchdog: ScheduledFuture<*>? = null
    private val machine = ProtocolStateMachine()
    private val moveCoalescer = MoveCoalescer()
    private val scheduler = ScheduledThreadPoolExecutor(1) { r: Runnable ->
        Thread(r, "ur-heartbeat").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val lastStatusAt = AtomicLong(0L)

    private var activeClient: OkHttpClient? = null
    private var activeSocket: WebSocket? = null
    private var heartbeatTask: ScheduledFuture<*>? = null
    private var dragKeepaliveTask: ScheduledFuture<*>? = null
    private var dragging: Boolean = false
    private var pairDeadlineTask: ScheduledFuture<*>? = null

    private val scroll = MoveCoalescer(maxPending = 5f, maxStep = 5)
    private var tail: ScheduledFuture<*>? = null
    private var motionEpoch = 0L

    fun connect(payload: PairPayload, rawLabel: String): Unit = synchronized(lock) {
        disconnectInternal("Starting a new session.")
        val label = PairPayload.validateDeviceLabel(rawLabel)
        val nowSeconds = clockMillis() / 1000L
        if (payload.expiresUnixSeconds <= nowSeconds) {
            _state.value = SessionState.Offline("This QR code has expired. Start pairing again on your desktop.")
            return
        }

        val client = PinnedTls.createClient(payload, clockMillis)
        val request = Request.Builder()
            .url(payload.wsUrl)
            .header("Host", payload.authority)
            .header("Origin", payload.origin)
            .header("X-UR-Input", "live1")
            .header("X-UR-Proto", "2")
            .build()

        machine.beginPairing()
        activeClient = client
        activePayload = payload
        _state.value = SessionState.Pairing(payload.origin, payload.shortFingerprint)
        val ws = client.newWebSocket(request, Listener(payload, label))
        activeSocket = ws
        pairDeadlineTask = scheduler.schedule({
            synchronized(lock) {
                if (activeSocket === ws && machine.phase != ProtocolStateMachine.Phase.CONNECTED) {
                    disconnectInternal("Pairing timed out. Start again on your desktop.")
                }
            }
        }, 55, TimeUnit.SECONDS)
    }

    private fun now() = System.nanoTime() / 1_000_000L

    fun onMoveSample(rawDx: Float, rawDy: Float, sensitivity: Float) =
        sample(moveCoalescer, rawDx, rawDy, sensitivity)

    fun onScrollSample(delta: Float) = sample(scroll, delta, 0f, 1f)

    private fun sample(target: MoveCoalescer, dx: Float, dy: Float, scale: Float) {
        synchronized(lock) {
            val ws = activeSocket ?: return
            if (machine.phase != ProtocolStateMachine.Phase.CONNECTED || "pointer" !in machine.capabilities) return
            val other = if (target === scroll) moveCoalescer else scroll
            if (other.hasPending() && !flushPendingMoves()) return
            target.accumulate(dx, dy, scale)
            drain(ws, target)
        }
    }

    // One timer drains trailing samples even if the finger stops moving.
    private fun drain(ws: WebSocket, target: MoveCoalescer) {
        target.flushIfDue(now())?.let { (dx, dy) ->
            if (!dispatch(target, dx, dy)) return
        }
        if (!target.hasPending() && tail != null) stopTimer()
        if (target.hasPending() && tail == null) {
            val epoch = motionEpoch
            tail = scheduler.schedule({
                synchronized(lock) {
                    if (ws === activeSocket && epoch == motionEpoch) {
                        tail = null
                        drain(ws, target)
                    }
                }
            }, target.delayMs(now()), TimeUnit.MILLISECONDS)
        }
    }

    private fun dispatch(target: MoveCoalescer, dx: Int, dy: Int) =
        if (target === scroll) sendCommandIfCapable("pointer", false) { WireProtocol.encodeScroll(it, dx) }
        else sendMove(dx, dy)

    private fun stopTimer() {
        motionEpoch++
        tail?.cancel(false)
        tail = null
    }

    fun cancelMotion() = synchronized(lock) {
        stopTimer()
        moveCoalescer.reset()
        scroll.reset()
    }

    fun flushPendingMoves(): Boolean = synchronized(lock) {
        stopTimer()
        for (target in listOf(moveCoalescer, scroll)) {
            for ((dx, dy) in target.flushBarrier(now())) {
                if (!dispatch(target, dx, dy)) return false
            }
        }
        true
    }

    fun setAutoKeyboardEnabled(enabled: Boolean) {
        _autoKeyboardEnabled.value = enabled
        if (!enabled) _keyboardDisarmEpoch.value += 1
    }

    fun onAppBackgrounded(screenInteractive: Boolean, isLocked: Boolean = false, viewingDesktop: Boolean = false) {
        synchronized(lock) {
            val ws = activeSocket ?: return
            if (machine.phase != ProtocolStateMachine.Phase.CONNECTED) {
                disconnectInternal("App backgrounded. Pair again for a fresh session.")
                return
            }
            if (_paused.value) return
            if (!screenInteractive || isLocked) {
                val graceful = ws.queueSize() == 0L && ws.send(machine.nextCommand { WireProtocol.encodeBye(it) })
                val msg = if (isLocked) "Device locked. Pair again for a fresh session."
                else "Screen turned off. Pair again for a fresh session."
                disconnectInternal(msg, graceful)
                return
            }
            val current = _state.value as? SessionState.Connected ?: return
            if (!lifecycleGrace.pause(clockMillis(), true, current.secondsLeft)) {
                disconnectInternal("Session ended. Pair again for a fresh session.")
                return
            }
            resumeDesktopAfterPause = viewingDesktop || videoState.value.streaming || videoState.value.connecting
            videoClient.stop("Paused while app is in background.")
            cancelMotion()
            if (dragging && !releaseDragBeforeOtherCommand()) return
            _keyboardDisarmEpoch.value += 1
            heartbeatTask?.cancel(false)
            heartbeatTask = null
            watchdog?.cancel(false)
            watchdog = null
            if (!sendPauseCommand(ws, "background")) return
            _paused.value = true
            setConnectedNotice("Paused in background. Return within 60s to resume.")
            val remain = lifecycleGrace.remainingMs(clockMillis()).coerceAtLeast(1L)
            pauseExpireTask?.cancel(false)
            pauseExpireTask = scheduler.schedule({
                synchronized(lock) {
                    if (activeSocket === ws && _paused.value) {
                        disconnectInternal("App remained in background past 60s grace limit. Pair again.")
                    }
                }
            }, remain, TimeUnit.MILLISECONDS)
        }
    }

    fun onAppForegrounded() {
        synchronized(lock) {
            if (!_paused.value) return
            val ws = activeSocket
            if (ws == null || machine.phase != ProtocolStateMachine.Phase.CONNECTED) {
                disconnectInternal("Session ended while in background. Pair again.")
                return
            }
            if (!lifecycleGrace.canResume(clockMillis())) {
                disconnectInternal("Background grace expired (60s). Pair again.")
                return
            }
            pauseExpireTask?.cancel(false)
            pauseExpireTask = null
            lifecycleGrace.reset()
            _paused.value = false
            lastStatusAt.set(clockMillis())
            if (!sendPauseCommand(ws, "resume")) return
            watchdog = scheduler.scheduleWithFixedDelay({
                synchronized(lock) {
                    if (ws === activeSocket && !_paused.value && receipts.expired(now()))
                        disconnectInternal("Input unconfirmed. Check your computer. Nothing will be retried.")
                }
            }, 1, 1, TimeUnit.SECONDS)
            heartbeatTask = scheduler.scheduleAtFixedRate(
                { sendStatusHeartbeat(ws) },
                5, 5, TimeUnit.SECONDS
            )
            setConnectedNotice(
                if (resumeDesktopAfterPause) "Resuming Live Desktop…"
                else "Session resumed."
            )
        }
    }

    private fun sendPauseCommand(ws: WebSocket, action: String): Boolean {
        if ("live1" !in machine.capabilities) {
            disconnectInternal("App backgrounded. Pair again for a fresh session.")
            return false
        }
        val json = machine.nextCommand { WireProtocol.encodePause(it, action) }
        val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
        if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES) {
            disconnectInternal("The connection is too slow. Pair again.")
            return false
        }
        try {
            receipts.record(machine.sequence, if (action == "resume") "pause_resume" else "pause_bg", now())
        } catch (_: IllegalArgumentException) {
            disconnectInternal("Too many unconfirmed actions. Pair again.")
            return false
        }
        if (!ws.send(json)) {
            disconnectInternal("Connection interrupted. Pair again.")
            return false
        }
        return true
    }

    fun sendMove(dx: Int, dy: Int): Boolean =
        sendCommandIfCapable("pointer", flushMoves = false, allowDuringDrag = true) { seq -> WireProtocol.encodeMove(seq, dx, dy) }

    fun sendAbs(nx: Int, ny: Int): Boolean =
        sendCommandIfCapable("desktop1", flushMoves = false, allowDuringDrag = true) { seq -> WireProtocol.encodeAbs(seq, nx, ny) }

    fun tapAt(nx: Int, ny: Int): Boolean = synchronized(lock) {
        if (_paused.value) return false
        lastTapAtMs = clockMillis()
        sendAbs(nx, ny) && sendClick()
    }

    fun dragStartAt(expected: Long, nx: Int, ny: Int): Boolean = synchronized(lock) {
        sendAbs(nx, ny) && live(expected, "drag", "down")
    }

    fun startDesktopView(): Boolean =
        sendCommandIfCapable("desktop1", flushMoves = true) { seq -> WireProtocol.encodeDesktop(seq, "start") }

    fun stopDesktopView(): Boolean {
        videoClient.stop("Screen viewing stopped.")
        return sendCommandIfCapable("desktop1", flushMoves = true) { seq -> WireProtocol.encodeDesktop(seq, "stop") }
    }

    fun sendClick(): Boolean =
        sendCommandIfCapable("pointer", flushMoves = true, receipt = "click") { seq -> WireProtocol.encodeClick(seq) }

    fun sendRightClick(): Boolean =
        sendCommandIfCapable("pointer", flushMoves = true, receipt = "rclick") { seq -> WireProtocol.encodeRightClick(seq) }

    fun sendScroll(delta: Int): Boolean =
        sendCommandIfCapable("pointer", flushMoves = true) { seq -> WireProtocol.encodeScroll(seq, delta) }

    fun live(expected: Long, op: String, value: String): Boolean = synchronized(lock) {
        if (expected != epoch || "live1" !in machine.capabilities) return false
        if (op == "drag" && value == "up" && !dragging) return true
        val kind = if (op == "key" && value == "arm") "arm" else op
        try {
            val ok = sendCommandIfCapable("live1", true, kind) { WireProtocol.encodeLive(it, op, value) }
            if (ok && op == "drag") {
                setDragging(value == "down")
            }
            ok
        } catch (_: IllegalArgumentException) {
            setConnectedNotice("Edit not sent. Use short, plain text.")
            false
        }
    }

    private fun setDragging(active: Boolean) {
        if (dragging == active) return
        dragging = active
        dragKeepaliveTask?.cancel(false)
        dragKeepaliveTask = null
        val ws = activeSocket ?: return
        if (active && machine.phase == ProtocolStateMachine.Phase.CONNECTED) {
            // Host enforces a 3-second dead-man watchdog while a drag button is held.
            // Send lightweight status frames every 1s during active drag so pausing never aborts the session.
            dragKeepaliveTask = scheduler.scheduleAtFixedRate(
                { sendStatusHeartbeat(ws) },
                1, 1, TimeUnit.SECONDS
            )
        }
    }

    private fun releaseDragBeforeOtherCommand(): Boolean {
        if (!dragging) return true
        val ws = activeSocket ?: return false
        val json = machine.nextCommand { WireProtocol.encodeLive(it, "drag", "up") }
        val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
        if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES) {
            disconnectInternal("The connection is too slow. Pair again.")
            return false
        }
        try {
            receipts.record(machine.sequence, "drag", now())
        } catch (_: IllegalArgumentException) {
            disconnectInternal("Too many unconfirmed actions. Check your computer before you pair again.")
            return false
        }
        if (!ws.send(json)) {
            disconnectInternal("Connection interrupted. Pair again.")
            return false
        }
        setDragging(false)
        return true
    }

    fun sendMedia(action: String): Boolean =
        sendCommandIfCapable("media", flushMoves = true) { seq -> WireProtocol.encodeMedia(seq, action) }

    fun launchCalculator(): Boolean =
        sendCommandIfCapable("calculator", flushMoves = true) { seq -> WireProtocol.encodeLaunchCalculator(seq) }

    fun disconnect(message: String = "Disconnected. Pair again for a new session.") {
        synchronized(lock) {
            val ws = activeSocket
            // Only send a courtesy bye on an empty transport. Never drain a backlog on stop.
            val graceful = ws != null && machine.phase == ProtocolStateMachine.Phase.CONNECTED &&
                ws.queueSize() == 0L && ws.send(machine.nextCommand { WireProtocol.encodeBye(it) })
            disconnectInternal(message, graceful)
        }
    }

    fun shutdown() {
        disconnect("Closed.")
        scheduler.shutdownNow()
    }

    private fun sendCommandIfCapable(
        cap: String,
        flushMoves: Boolean,
        receipt: String? = null,
        allowDuringDrag: Boolean = false,
        builder: (Int) -> String
    ): Boolean {
        synchronized(lock) {
            val ws = activeSocket ?: return false
            if (_paused.value || machine.phase != ProtocolStateMachine.Phase.CONNECTED || cap !in machine.capabilities) {
                return false
            }
            if (flushMoves && !flushPendingMoves()) return false
            if (dragging && !allowDuringDrag && receipt != "drag") {
                if (!releaseDragBeforeOtherCommand()) return false
            }
            val json = machine.nextCommand(builder)
            val frameBytes = json.toByteArray(StandardCharsets.UTF_8).size
            if (ws.queueSize() + frameBytes > WireProtocol.MAX_OUTBOUND_QUEUE_BYTES) {
                disconnectInternal("The connection is too slow. Pair again.")
                return false
            }
            if (receipt != null && "live1" in machine.capabilities) {
                try {
                    receipts.record(machine.sequence, receipt, now())
                } catch (_: IllegalArgumentException) {
                    disconnectInternal("Too many unconfirmed actions. Check your computer before you pair again.")
                    return false
                }
                if (receipt in setOf("text", "arm", "key")) keyboard("Waiting for computer…")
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

    private fun sendStatusHeartbeat(expected: WebSocket) {
        synchronized(lock) {
            val ws = activeSocket ?: return
            if (ws !== expected || machine.phase != ProtocolStateMachine.Phase.CONNECTED) return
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

    private fun keyboard(message: String) {
        val current = _state.value as? SessionState.Connected ?: return
        _state.value = current.copy(keyboard = message)
    }

    private fun setConnectedNotice(notice: String) {
        val current = _state.value
        if (current is SessionState.Connected) {
            _state.value = current.copy(notice = notice)
        }
    }

    private fun disconnectInternal(message: String, graceful: Boolean = false) {
        videoClient.stop("")
        activePayload = null
        lifecycleGrace.reset()
        pauseExpireTask?.cancel(false)
        pauseExpireTask = null
        resumeDesktopAfterPause = false
        _paused.value = false
        _keyboardDisarmEpoch.value += 1
        lastTapAtMs = 0L
        receipts.reset()
        watchdog?.cancel(false)
        watchdog = null
        dragKeepaliveTask?.cancel(false)
        dragKeepaliveTask = null
        dragging = false
        heartbeatTask?.cancel(false)
        heartbeatTask = null
        pairDeadlineTask?.cancel(false)
        pairDeadlineTask = null

        val ws = activeSocket
        val client = activeClient
        activeSocket = null
        activeClient = null
        cancelMotion()
        machine.reset()

        try {
            if (!graceful || ws?.close(1000, "closed") != true) ws?.cancel()
        } catch (_: Exception) {
        }
        try {
            client?.dispatcher?.executorService?.shutdown()
            client?.connectionPool?.evictAll()
        } catch (_: Exception) {
        }
        _state.value = SessionState.Offline(message)
        if (message.isNotEmpty() && message != "Starting a new session." && message != "Closed.") {
            lastDisconnectReason = message
        }
    }

    private fun describeHostCloseReason(raw: String): String = when (raw) {
        "client-bye" -> "Session ended cleanly."
        "client-aborted" -> "Connection dropped while app was backgrounded or network reset (client-aborted). Pair again."
        "send-timeout" -> "Network stalled sending data to phone (send-timeout). Pair again."
        "session-expired" -> "Session duration ended on your computer. Pair again for a new session."
        "window-closed" -> "Computer stopped access (window closed or Cancel pressed). Pair again."
        "secure-desktop" -> "Computer switched to a UAC or secure desktop (secure-desktop). Pair again."
        "session-locked" -> "Computer was locked or switched user (session-locked). Unlock and pair again."
        "power-change" -> "Computer went to sleep or changed power state (power-change). Pair again."
        "network-changed" -> "Computer Wi-Fi address changed or dropped (network-changed). Pair again."
        "safety-unknown" -> "Computer desktop safety state could not be verified (safety-unknown). Pair again."
        "owner-revoked" -> "Computer stopped access (window closed, locked, or Wi-Fi changed). Pair again."
        "drag-timeout" -> "Host released a paused drag after 3 seconds without signal (drag-timeout)."
        "idle-timeout" -> "No signal reached your computer for 20 seconds (idle-timeout)."
        "pause-expired" -> "App stayed in background past the 60-second pause limit (pause-expired)."
        "rate-limit" -> "Input limit reached on your computer (rate-limit). Pair again."
        "invalid-frame" -> "Computer rejected an unexpected message (invalid-frame)."
        "input-error" -> "Windows blocked desktop input (elevated window or lock screen)."
        "socket-closed" -> "Connection closed by your computer or Wi-Fi network (socket-closed)."
        else -> "Session ended. Pair again with a fresh QR code."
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
                            epoch++
                            watchdog = scheduler.scheduleWithFixedDelay({
                                synchronized(lock) {
                                    if (webSocket === activeSocket && receipts.expired(now()))
                                        disconnectInternal("Input unconfirmed. Check your computer. Nothing will be retried.")
                                }
                            }, 1, 1, TimeUnit.SECONDS)
                            _state.value = SessionState.Connected(
                                epoch = epoch,
                                platform = msg.platform,
                                capabilities = msg.capabilities,
                                secondsLeft = msg.seconds,
                                shortFingerprint = payload.shortFingerprint
                            )
                            heartbeatTask = scheduler.scheduleAtFixedRate(
                                { sendStatusHeartbeat(webSocket) },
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
                        is ServerMessage.Receipt -> {
                            val type = receipts.take(msg.sequence)
                            if (!msg.accepted) {
                                // Focus changed or no editable field selected: disarm typing ONLY.
                                // Never kill the entire remote session on a harmless focus check.
                                if (type == "pause_resume") {
                                    disconnectInternal("Could not resume paused session. Pair again.")
                                    return
                                }
                                _keyboardDisarmEpoch.value += 1
                                keyboard("Select a text field on your computer, then tap here.")
                                setConnectedNotice("Typing paused: click a text field on your computer first.")
                            } else if (type == "pause_resume") {
                                if (resumeDesktopAfterPause && "desktop1" in machine.capabilities && !_paused.value) {
                                    resumeDesktopAfterPause = false
                                    startDesktopView()
                                }
                            } else if (type in setOf("text", "arm", "key")) {
                                keyboard(if (type == "arm") "Ready to type" else "Input confirmed")
                            }
                        }
                        is ServerMessage.Blocked -> {
                            receipts.takeIfMatches(msg.sequence)
                            setDragging(false)
                            _keyboardDisarmEpoch.value += 1
                            keyboard("Input blocked by this Windows window.")
                            setConnectedNotice("Input blocked by this Windows window. Tap another window to continue.")
                        }
                        is ServerMessage.Editable -> {
                            if (msg.editable && _autoKeyboardEnabled.value && !_paused.value &&
                                (clockMillis() - lastTapAtMs) in 0L..3000L) {
                                _editablePromptEpoch.value += 1
                            } else if (!msg.editable) {
                                _keyboardDisarmEpoch.value += 1
                            }
                        }
                        is ServerMessage.Desktop -> {
                            val p = activePayload
                            if (p != null) {
                                videoClient.start(p, msg.token, msg.width, msg.height, msg.monitorIndex)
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
                    disconnectInternal(describeHostCloseReason(reason))
                }
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lock) {
                if (activeSocket === webSocket) {
                    disconnectInternal(describeHostCloseReason(reason))
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lock) {
                if (activeSocket === webSocket) {
                    val reason = when {
                        t.message?.contains("pin", ignoreCase = true) == true ->
                            "The computer identity changed. TLS blocked the connection."
                        t is javax.net.ssl.SSLException ->
                            "Cannot verify this computer (TLS). Scan a new code. Never ignore a security warning."
                        else ->
                            "Connection ended (${t.javaClass.simpleName}). Check same private Wi-Fi and start pairing again on your desktop."
                    }
                    disconnectInternal(reason)
                }
            }
        }
    }
}
