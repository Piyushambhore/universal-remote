package io.github.piyushambhore.universalremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class VideoUiState(
    val streaming: Boolean = false,
    val connecting: Boolean = false,
    val bitmap: Bitmap? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val lastKb: Int = 0,
    val monitorIndex: Int = 0,
    val notice: String = ""
)

/**
 * Dedicated bounded pinned-TLS video WebSocket client (/v1/video).
 * Receives JPEG desktop frames, decodes only the latest frame, and acknowledges
 * each frame for bounded backpressure without piling up stale video.
 */
class VideoClient(
    private val clockMillis: () -> Long = { System.currentTimeMillis() }
) {
    private val _state = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = _state.asStateFlow()

    private val lock = Any()
    private var activeClient: OkHttpClient? = null
    private var activeSocket: WebSocket? = null
    private val windowStart = AtomicLong(0L)
    private val windowCount = AtomicInteger(0)
    private var lastFps = 0f

    fun start(payload: PairPayload, token: String, width: Int, height: Int, monitorIndex: Int) {
        synchronized(lock) {
            stopInternal("")
            val client = PinnedTls.createClient(payload, clockMillis)
            val videoUrl = payload.origin.replaceFirst("https://", "wss://") + "/v1/video"
            val request = Request.Builder()
                .url(videoUrl)
                .header("Host", payload.authority)
                .header("Origin", payload.origin)
                .build()
            activeClient = client
            windowStart.set(System.nanoTime())
            windowCount.set(0)
            lastFps = 0f
            _state.value = VideoUiState(
                connecting = true,
                width = width,
                height = height,
                monitorIndex = monitorIndex
            )
            activeSocket = client.newWebSocket(request, VideoListener(token, monitorIndex))
        }
    }

    fun stop(notice: String = "") {
        synchronized(lock) {
            stopInternal(notice)
        }
    }

    private fun stopInternal(notice: String) {
        val ws = activeSocket
        val client = activeClient
        activeSocket = null
        activeClient = null
        try { ws?.close(1000, "stopped") } catch (_: Exception) {}
        try { ws?.cancel() } catch (_: Exception) {}
        try {
            client?.dispatcher?.executorService?.shutdown()
            client?.connectionPool?.evictAll()
        } catch (_: Exception) {}
        _state.value = VideoUiState(notice = notice)
    }

    private inner class VideoListener(
        private val token: String,
        private val monitorIndex: Int
    ) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(lock) {
                if (activeSocket !== webSocket) { webSocket.cancel(); return }
                if (!webSocket.send(VideoProtocol.encodeVideoHello(token))) {
                    stopInternal("Could not start video stream.")
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val raw = try {
                VideoProtocol.parseFrame(bytes.toByteArray())
            } catch (_: Exception) {
                synchronized(lock) {
                    if (activeSocket === webSocket) stopInternal("Invalid video frame received.")
                }
                return
            }

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = try {
                BitmapFactory.decodeByteArray(raw.jpeg, 0, raw.jpeg.size, opts)
            } catch (_: Exception) {
                null
            } ?: return

            synchronized(lock) {
                if (activeSocket !== webSocket) return
                val count = windowCount.incrementAndGet()
                val nowNs = System.nanoTime()
                val elapsedSec = (nowNs - windowStart.get()) / 1_000_000_000.0
                if (elapsedSec >= 1.0) {
                    lastFps = (count / elapsedSec).toFloat()
                    windowCount.set(0)
                    windowStart.set(nowNs)
                }
                _state.value = VideoUiState(
                    streaming = true,
                    connecting = false,
                    bitmap = bmp,
                    width = raw.width,
                    height = raw.height,
                    fps = lastFps,
                    lastKb = (raw.jpeg.size / 1024).coerceAtLeast(1),
                    monitorIndex = monitorIndex
                )
                if (!webSocket.send(VideoProtocol.encodeVideoAck(raw.seq))) {
                    stopInternal("Video connection interrupted.")
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lock) {
                if (activeSocket === webSocket) stopInternal(describeVideoClose(reason))
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(lock) {
                if (activeSocket === webSocket) stopInternal(describeVideoClose(reason))
            }
        }

        private fun describeVideoClose(reason: String): String =
            if (reason == "capture-unavailable")
                "Screen capture unavailable (lid may be closed or display powered off). Controller remains active."
            else "Screen viewing stopped."

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(lock) {
                if (activeSocket === webSocket) stopInternal("Video stream ended (${t.javaClass.simpleName}).")
            }
        }
    }
}
