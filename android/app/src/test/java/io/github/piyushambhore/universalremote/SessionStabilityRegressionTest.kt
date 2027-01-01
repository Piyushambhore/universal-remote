package io.github.piyushambhore.universalremote

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

class SessionStabilityRegressionTest {

    private data class CertFixture(
        val cert: X509Certificate,
        val sslContext: SSLContext,
        val spkiPin: String,
        val certPin: String
    )

    private fun makeCert(): CertFixture {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048)
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            X500Name("CN=Universal Remote Regression"),
            BigInteger.valueOf(now + (Math.random() * 10000).toLong()),
            Date(now - 60_000L),
            Date(now + 3_600_000L),
            X500Name("CN=Universal Remote Regression"),
            kp.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.iPAddress, "127.0.0.1")))
        val cert = JcaX509CertificateConverter().getCertificate(
            builder.build(JcaContentSignerBuilder("SHA256withRSA").build(kp.private))
        )
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("host", kp.private, charArrayOf(), arrayOf(cert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, charArrayOf()) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val sha = MessageDigest.getInstance("SHA-256")
        return CertFixture(
            cert,
            ctx,
            Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest(cert.publicKey.encoded)),
            Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest(cert.encoded))
        )
    }

    private fun makeTicket(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16) { (it + 3).toByte() })

    private class StrictDragHost(fixture: CertFixture, val duration: Int = 900) : AutoCloseable {
        val serverSocket = fixture.sslContext.serverSocketFactory.createServerSocket(0, 4, InetAddress.getLoopbackAddress()) as SSLServerSocket
        val port: Int get() = serverSocket.localPort
        val errors = CopyOnWriteArrayList<String>()
        val ops = CopyOnWriteArrayList<String>()
        @Volatile var dragging = false
        private val running = AtomicBoolean(true)
        private val thread = Thread {
            while (running.get()) {
                val sock = try { serverSocket.accept() as SSLSocket } catch (_: Exception) { return@Thread }
                Thread { handle(sock) }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }

        private fun handle(sock: SSLSocket) {
            var localDrag = false
            sock.use { s ->
                try {
                    s.startHandshake()
                    val input = s.getInputStream()
                    val output = s.getOutputStream()
                    val reader = BufferedReader(InputStreamReader(input, StandardCharsets.US_ASCII))
                    val headers = mutableMapOf<String, String>()
                    var line = reader.readLine()
                    while (!line.isNullOrEmpty()) {
                        val idx = line.indexOf(':')
                        if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        line = reader.readLine()
                    }
                    val wsKey = headers["sec-websocket-key"] ?: return
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
                    )
                    output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                    output.flush()
                    readText(input) ?: return
                    sendText(output, "[1,\"verify\",\"123456\"]")
                    sendText(output, "[1,\"approved\",\"0123456789ABCDEF0123456789ABCDEF\"]")
                    readText(input) ?: return
                    val startMs = System.currentTimeMillis()
                    sendText(output, "[1,\"online\",\"Windows\",[\"pointer\",\"text\",\"media\",\"calculator\",\"live1\"],$duration]")
                    var expectedSeq = 1
                    while (running.get()) {
                        s.soTimeout = if (localDrag) 3000 else 20000
                        val msg = try {
                            readText(input) ?: break
                        } catch (_: SocketTimeoutException) {
                            errors.add(if (localDrag) "drag-timeout" else "idle-timeout")
                            break
                        }
                        val arr = JSONArray(msg)
                        val seq = arr.getInt(1)
                        val op = arr.getString(2)
                        if (seq != expectedSeq++) {
                            errors.add("bad-seq:$seq")
                            break
                        }
                        if (op == "bye") break
                        if (op == "status") {
                            val left = if (duration == 0) 0 else (duration - ((System.currentTimeMillis() - startMs) / 1000L).toInt()).coerceAtLeast(1)
                            sendText(output, "[1,\"status\",$left]")
                            continue
                        }
                        if (localDrag && op !in setOf("move", "drag")) {
                            errors.add("op-during-drag:$op")
                            break
                        }
                        if (op == "drag") {
                            val value = arr.getString(3)
                            if (localDrag == (value == "down")) {
                                errors.add("duplicate-drag:$value")
                                break
                            }
                            localDrag = value == "down"
                            dragging = localDrag
                            ops.add("drag:$value")
                        } else {
                            ops.add(op)
                        }
                        if (op in setOf("click", "key", "text", "drag")) {
                            sendText(output, "[1,\"ack\",$seq]")
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    if (localDrag) {
                        ops.add("drag:up-released")
                        dragging = false
                    }
                }
            }
        }

        private fun readText(input: InputStream): String? {
            val b0 = input.read(); if (b0 < 0) return null
            val b1 = input.read(); if (b1 < 0) return null
            if ((b0 and 0x0F) == 8) return null
            val masked = (b1 and 0x80) != 0
            var len = b1 and 0x7F
            if (len == 126) len = ((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)
            val mask = if (masked) ByteArray(4) { input.read().toByte() } else ByteArray(0)
            val data = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(data, off, len - off)
                if (n < 0) return null
                off += n
            }
            if (masked) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            return String(data, StandardCharsets.UTF_8)
        }

        private fun sendText(output: OutputStream, text: String) {
            val data = text.toByteArray(StandardCharsets.UTF_8)
            val out = ByteArrayOutputStream()
            out.write(0x81)
            out.write(data.size)
            out.write(data)
            output.write(out.toByteArray())
            output.flush()
        }

        override fun close() {
            running.set(false)
            try { serverSocket.close() } catch (_: Exception) {}
            thread.join(500)
        }
    }

    private fun awaitConnected(client: RemoteClient): SessionState.Connected {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < end) {
            val st = client.state.value
            if (st is SessionState.Connected) return st
            Thread.sleep(20)
        }
        throw AssertionError("Never connected: ${client.state.value}")
    }

    @Test
    fun encryptedSessionSurvives62SecondsIdleAndActiveWithDragSafetyAndReconnect() {
        val cert = makeCert()
        val nowSec = System.currentTimeMillis() / 1000L
        StrictDragHost(cert).use { host ->
            val client = RemoteClient()
            try {
                // Phase 1: 62 seconds covering idle intervals, active motion, paused drag (>3s),
                // button press during drag (must auto-release drag first), and stale drag-up suppression.
                val payload1 = PairPayload.fromManual(
                    "https://127.0.0.1:${host.port}", cert.spkiPin, cert.certPin, makeTicket(), nowSec, allowLoopback = true
                )
                client.connect(payload1, "StabilityAndroid")
                val conn1 = awaitConnected(client)
                for (sec in 1..62) {
                    Thread.sleep(1000)
                    val st = client.state.value
                    assertTrue("Dropped early at ${sec}s: $st (hostErrors=${host.errors})", st is SessionState.Connected)
                    when (sec) {
                        // Start drag and stay paused for 5 seconds (previously killed host at 3s!).
                        12 -> assertTrue(client.live(conn1.epoch, "drag", "down"))
                        17 -> assertTrue(client.sendMedia("toggle")) // Must release drag before media!
                        18 -> assertTrue(client.live(conn1.epoch, "drag", "up")) // Stale UI finally drag-up must be harmless!
                        25, 45 -> {
                            client.onMoveSample(8f, -4f, 1.5f)
                            client.flushPendingMoves()
                            assertTrue(client.sendClick())
                        }
                        35 -> assertTrue(client.sendScroll(1))
                    }
                }
                assertFalse("Drag must not remain stuck down", host.dragging)
                assertTrue("Host recorded errors: ${host.errors}", host.errors.isEmpty())
                client.disconnect("Clean stop")
                Thread.sleep(300)
                assertTrue(client.state.value is SessionState.Offline)

                // Phase 2: Reconnect cleanly on fresh session.
                val payload2 = PairPayload.fromManual(
                    "https://127.0.0.1:${host.port}", cert.spkiPin, cert.certPin, makeTicket(), nowSec, allowLoopback = true
                )
                client.connect(payload2, "StabilityAndroid")
                val conn2 = awaitConnected(client)
                assertEquals("Windows", conn2.platform)
                assertTrue(client.sendClick())
                Thread.sleep(300)
                client.disconnect("Done")
                assertTrue(host.errors.isEmpty())
            } finally {
                client.shutdown()
            }
        }
    }
}
