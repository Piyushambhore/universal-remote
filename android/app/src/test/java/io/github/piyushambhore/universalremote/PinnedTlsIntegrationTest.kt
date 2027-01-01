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
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

class PinnedTlsIntegrationTest {

    private data class CertFixture(
        val cert: X509Certificate,
        val sslContext: SSLContext,
        val spkiPin: String,
        val certPin: String
    )

    private fun makeCert(
        sanIp: String = "127.0.0.1",
        notBeforeOffsetMs: Long = -60_000L,
        notAfterOffsetMs: Long = 3_600_000L,
        keyBits: Int = 2048
    ): CertFixture {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(keyBits)
        val kp = kpg.generateKeyPair()
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(
            X500Name("CN=Universal Remote Fixture"),
            BigInteger.valueOf(now + (Math.random() * 10000).toLong()),
            Date(now + notBeforeOffsetMs),
            Date(now + notAfterOffsetMs),
            X500Name("CN=Universal Remote Fixture"),
            kp.public
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        val san = GeneralNames(GeneralName(GeneralName.iPAddress, sanIp))
        builder.addExtension(Extension.subjectAlternativeName, false, san)
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(kp.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        ks.setKeyEntry("host", kp.private, charArrayOf(), arrayOf(cert))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, charArrayOf())
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, null)

        val sha = MessageDigest.getInstance("SHA-256")
        val spkiPin = Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest(cert.publicKey.encoded))
        val certPin = Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest(cert.encoded))
        return CertFixture(cert, ctx, spkiPin, certPin)
    }

    private fun makeTicket(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16) { (it + 7).toByte() })

    private class MockWsServer(
        fixture: CertFixture,
        private val approve: Boolean = true,
        private val dropAfterOnline: Boolean = false
    ) : AutoCloseable {
        val serverSocket: SSLServerSocket =
            (fixture.sslContext.serverSocketFactory.createServerSocket(0, 4, InetAddress.getLoopbackAddress()) as SSLServerSocket)
        val port: Int get() = serverSocket.localPort
        val received = CopyOnWriteArrayList<String>()
        val handshakeCompleted = AtomicBoolean(false)
        private val running = AtomicBoolean(true)
        private val thread = Thread { serve() }.apply { isDaemon = true; start() }

        private fun serve() {
            while (running.get()) {
                val sock = try {
                    serverSocket.accept() as SSLSocket
                } catch (_: Exception) {
                    return
                }
                Thread { handleClient(sock) }.apply { isDaemon = true; start() }
            }
        }

        private fun handleClient(sock: SSLSocket) {
            sock.use { s ->
                try {
                    s.startHandshake()
                    handshakeCompleted.set(true)
                    val input = s.getInputStream()
                    val output = s.getOutputStream()
                    val reader = BufferedReader(InputStreamReader(input, StandardCharsets.US_ASCII))
                    val headers = mutableMapOf<String, String>()
                    var line = reader.readLine()
                    while (!line.isNullOrEmpty()) {
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                        line = reader.readLine()
                    }
                    val wsKey = headers["sec-websocket-key"] ?: return
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
                    )
                    val response = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
                    output.write(response.toByteArray(StandardCharsets.US_ASCII))
                    output.flush()

                    // 1. Read pair
                    val pairMsg = readWsText(input) ?: return
                    received.add(pairMsg)
                    sendWsText(output, "[1,\"verify\",\"654321\"]")
                    if (!approve) return
                    // 2. Send approved
                    val nonce = "0123456789ABCDEF0123456789ABCDEF"
                    sendWsText(output, "[1,\"approved\",\"$nonce\"]")
                    // 3. Read ready
                    val readyMsg = readWsText(input) ?: return
                    received.add(readyMsg)
                    sendWsText(output, "[1,\"online\",\"Windows\",[\"pointer\",\"text\",\"media\",\"calculator\",\"live1\"],1800]")
                    if (dropAfterOnline) return
                    while (running.get()) {
                        val msg = readWsText(input) ?: break
                        received.add(msg)
                        val arr = JSONArray(msg)
                        if (arr.getString(2) in listOf("click","key","text","drag")) {
                            sendWsText(output, JSONArray().put(1).put("ack").put(arr.getInt(1)).toString())
                        }
                        if (arr.length() == 3 && arr.getString(2) == "status") {
                            sendWsText(output, "[1,\"status\",895]")
                        }
                        if (arr.length() == 3 && arr.getString(2) == "bye") break
                    }
                } catch (_: Exception) {
                }
            }
        }

        private fun readWsText(input: InputStream): String? {
            val b0 = input.read(); if (b0 < 0) return null
            val b1 = input.read(); if (b1 < 0) return null
            val opcode = b0 and 0x0F
            if (opcode == 8) return null
            val masked = (b1 and 0x80) != 0
            var len = b1 and 0x7F
            if (len == 126) {
                len = ((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)
            }
            val mask = if (masked) ByteArray(4) { input.read().toByte() } else ByteArray(0)
            val payload = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(payload, off, len - off)
                if (n < 0) return null
                off += n
            }
            if (masked) {
                for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
            }
            return String(payload, StandardCharsets.UTF_8)
        }

        private fun sendWsText(output: OutputStream, text: String) {
            val data = text.toByteArray(StandardCharsets.UTF_8)
            val out = ByteArrayOutputStream()
            out.write(0x81)
            if (data.size < 126) {
                out.write(data.size)
            } else {
                out.write(126)
                out.write((data.size shr 8) and 0xFF)
                out.write(data.size and 0xFF)
            }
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

    private fun waitForState(client: RemoteClient, predicate: (SessionState) -> Boolean): SessionState {
        val deadline = System.currentTimeMillis() + 5000L
        while (System.currentTimeMillis() < deadline) {
            val s = client.state.value
            if (predicate(s)) return s
            Thread.sleep(20)
        }
        return client.state.value
    }

    @Test
    fun validPinnedTlsCompletesAllSixActionsAndDisconnects() {
        val hostCert = makeCert()
        val nowSec = System.currentTimeMillis() / 1000L
        val ticket = makeTicket()
        MockWsServer(hostCert).use { server ->
            val qr = "ur://pair?v=2&u=https%3A%2F%2F127.0.0.1%3A${server.port}&s=${hostCert.spkiPin}&c=${hostCert.certPin}&t=$ticket&e=${nowSec + 120}"
            val payload = PairPayload.parseQr(qr, nowEpochSeconds = nowSec, allowLoopback = true)
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val connected = waitForState(client) { it is SessionState.Connected }
                assertTrue("Expected Connected, got $connected", connected is SessionState.Connected)
                client.onMoveSample(10f, -8f, sensitivity = 1.5f)
                // Small sub-interval sample buffered, must flush BEFORE click ordering barrier.
                client.onMoveSample(4f, 6f, sensitivity = 1.5f)
                assertTrue(client.sendClick())
                assertTrue(client.sendScroll(1))
                val session = connected as SessionState.Connected
                assertTrue(session.secondsLeft == 1800)
                assertFalse(client.live(session.epoch - 1, "key", "backspace"))
                assertTrue(client.live(session.epoch, "key", "arm"))
                assertTrue(client.live(session.epoch, "text", "synthetic"))
                assertTrue(client.live(session.epoch, "key", "backspace"))
                assertTrue(waitForState(client) {
                    it is SessionState.Connected && it.keyboard == "Input confirmed"
                } is SessionState.Connected)
                assertTrue((client.state.value as SessionState.Connected).keyboard == "Input confirmed")
                assertTrue(client.sendMedia("toggle"))
                assertTrue(client.launchCalculator())
                // A motion tail must arrive without another event or a gesture-end callback.
                client.onMoveSample(4f, 5f, 1f)
                fun awaitFrame(op: String) {
                    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                    while (System.nanoTime() < end && server.received.none { it.contains(op) }) Thread.sleep(10)
                    assertTrue(server.received.any { it.contains(op) })
                }
                awaitFrame("\"move\",4,5")
                client.disconnect("Done")
                awaitFrame("\"bye\"")
                assertTrue(client.state.value is SessionState.Offline)
                assertFalse(client.sendClick())
                val joined = server.received.joinToString("\n")
                assertTrue(joined.contains("\"pair\""))
                assertTrue(joined.contains("\"ready\""))
                assertTrue(joined.contains("\"move\",15,-12"))
                assertTrue(joined.contains("\"move\",6,9"))
                val moveBarrierIdx = joined.indexOf("\"move\",6,9")
                val clickIdx = joined.indexOf("\"click\"")
                assertTrue("Pending move must flush before click barrier", moveBarrierIdx in 0 until clickIdx)
                assertTrue(joined.contains("\"scroll\",1"))
                assertTrue(joined.contains("\"text\",\"synthetic\""))
                assertTrue(joined.contains("\"media\",\"toggle\""))
                assertTrue(joined.contains("\"launch\",\"calculator\""))
                assertTrue(joined.contains("\"bye\""))
            } finally {
                client.shutdown()
            }
        }
    }

    @Test
    fun rejectsWrongCertPinAndMitmServer() {
        val mitmCert = makeCert()
        val expectedCert = makeCert()
        val nowSec = System.currentTimeMillis() / 1000L
        MockWsServer(mitmCert).use { server ->
            val payload = PairPayload.fromManual(
                endpoint = "https://127.0.0.1:${server.port}",
                spkiPin = expectedCert.spkiPin,
                certPin = expectedCert.certPin,
                ticket = makeTicket(),
                nowEpochSeconds = nowSec,
                allowLoopback = true
            )
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val offline = waitForState(client) {
                    it is SessionState.Offline && it.notice.isNotEmpty()
                } as SessionState.Offline
                assertTrue("Unexpected notice: ${offline.notice}", offline.notice.contains("TLS", ignoreCase = true))
                assertTrue("MITM server must receive zero application frames", server.received.isEmpty())
            } finally {
                client.shutdown()
            }
        }
    }

    @Test
    fun rejectsWrongSpkiPinEvenWhenCertPinMatchesWrongly() {
        val hostCert = makeCert()
        val otherCert = makeCert()
        val nowSec = System.currentTimeMillis() / 1000L
        MockWsServer(hostCert).use { server ->
            val payload = PairPayload.fromManual(
                endpoint = "https://127.0.0.1:${server.port}",
                spkiPin = otherCert.spkiPin,
                certPin = hostCert.certPin,
                ticket = makeTicket(),
                nowEpochSeconds = nowSec,
                allowLoopback = true
            )
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val offline = waitForState(client) {
                    it is SessionState.Offline && it.notice.isNotEmpty()
                } as SessionState.Offline
                assertTrue(offline.notice.contains("TLS", ignoreCase = true))
                assertTrue(server.received.isEmpty())
            } finally {
                client.shutdown()
            }
        }
    }

    @Test
    fun rejectsExpiredCertificateAndWrongSan() {
        val nowSec = System.currentTimeMillis() / 1000L
        val expired = makeCert(notBeforeOffsetMs = -7_200_000L, notAfterOffsetMs = -3_600_000L)
        MockWsServer(expired).use { server ->
            val payload = PairPayload.fromManual(
                "https://127.0.0.1:${server.port}", expired.spkiPin, expired.certPin, makeTicket(), nowSec, allowLoopback = true
            )
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val s = waitForState(client) { it is SessionState.Offline && it.notice.isNotEmpty() } as SessionState.Offline
                assertTrue(s.notice.contains("TLS", ignoreCase = true))
                assertTrue(server.received.isEmpty())
            } finally {
                client.shutdown()
            }
        }

        val wrongSan = makeCert(sanIp = "192.168.1.99")
        MockWsServer(wrongSan).use { server ->
            val payload = PairPayload.fromManual(
                "https://127.0.0.1:${server.port}", wrongSan.spkiPin, wrongSan.certPin, makeTicket(), nowSec, allowLoopback = true
            )
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val s = waitForState(client) { it is SessionState.Offline && it.notice.isNotEmpty() } as SessionState.Offline
                assertTrue(s.notice.contains("TLS", ignoreCase = true))
                assertTrue(server.received.isEmpty())
            } finally {
                client.shutdown()
            }
        }
    }

    @Test
    fun sessionDropReturnsOfflineAndBlocksCommands() {
        val hostCert = makeCert()
        val nowSec = System.currentTimeMillis() / 1000L
        MockWsServer(hostCert, dropAfterOnline = true).use { server ->
            val payload = PairPayload.fromManual(
                "https://127.0.0.1:${server.port}", hostCert.spkiPin, hostCert.certPin, makeTicket(), nowSec, allowLoopback = true
            )
            val client = RemoteClient()
            try {
                client.connect(payload, "Test Android")
                val s = waitForState(client) { it is SessionState.Offline && it.notice.contains("ended", ignoreCase = true) }
                assertTrue("Expected offline after drop, got $s", s is SessionState.Offline)
                assertFalse(client.sendClick())
            } finally {
                client.shutdown()
            }
        }
    }
}
