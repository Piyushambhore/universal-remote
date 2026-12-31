package io.github.piyushambhore.universalremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64

class PairPayloadTest {
    private val now = 1_800_000_000L
    private val spki = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
    private val cert = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { (it + 32).toByte() })
    private val ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16) { (it + 1).toByte() })

    private fun qr(
        endpoint: String = "https://192.168.1.42:8443",
        s: String = spki,
        c: String = cert,
        t: String = ticket,
        e: String = (now + 120).toString(),
        v: String = "2",
        extra: String = ""
    ): String {
        val enc = URLEncoder.encode(endpoint, StandardCharsets.UTF_8.name())
        return "ur://pair?v=$v&u=$enc&s=$s&c=$c&t=$t&e=$e$extra"
    }

    @Test
    fun parsesValidPrivateLanQr() {
        val p = PairPayload.parseQr(qr(), nowEpochSeconds = now)
        assertEquals("192.168.1.42", p.host)
        assertEquals(8443, p.port)
        assertEquals("https://192.168.1.42:8443", p.origin)
        assertEquals("wss://192.168.1.42:8443/v1", p.wsUrl)
        assertEquals(ticket, p.ticket)
        assertEquals(32, p.spkiPinBytes.size)
        assertEquals(32, p.certPinBytes.size)
    }

    @Test
    fun acceptsAllPrivateIpv4Ranges() {
        for (ip in listOf("10.0.0.5", "172.16.0.1", "172.31.255.254", "192.168.0.10")) {
            val p = PairPayload.parseQr(qr(endpoint = "https://$ip:8443"), nowEpochSeconds = now)
            assertEquals(ip, p.host)
        }
    }

    @Test
    fun rejectsMalformedAndInsecureQrs() {
        val badInputs = listOf(
            "",
            "http://192.168.1.42:8443/#$ticket",
            "https://192.168.1.42:8443/#$ticket",
            qr(v = "1"),
            qr(endpoint = "http://192.168.1.42:8443"),
            qr(endpoint = "ws://192.168.1.42:8443"),
            qr(endpoint = "https://203.0.113.5:8443"),
            qr(endpoint = "https://172.32.0.1:8443"),
            qr(endpoint = "https://127.0.0.1:8443"),
            qr(endpoint = "https://user:pass@192.168.1.42:8443"),
            qr(endpoint = "https://192.168.1.42:8443/extra"),
            qr(endpoint = "https://192.168.1.42:8443?x=1"),
            qr(endpoint = "https://192.168.1.42"),
            qr(endpoint = "https://192.168.01.42:8443"),
            qr(s = "short"),
            qr(c = "short"),
            qr(t = "short"),
            qr(e = (now - 1).toString()),
            qr(e = now.toString()),
            qr(e = (now + 700).toString()),
            qr(e = "notanumber"),
            qr(extra = "&foo=bar"),
            qr(extra = "&v=2"),
            qr() + "#frag",
            "ur://pair?v=2&u=x\n",
            "ur://other?v=2"
        )
        for (bad in badInputs) {
            assertThrows("Expected rejection for: $bad", IllegalArgumentException::class.java) {
                PairPayload.parseQr(bad, nowEpochSeconds = now, allowLoopback = false)
            }
        }
    }

    @Test
    fun rejectsBadManualInputsAndControlText() {
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.fromManual("http://192.168.1.2:8443", spki, cert, ticket, now)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateDeviceLabel("bad\nname")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateDeviceLabel("-startsWithDash")
        }
        assertEquals("Pixel 9", PairPayload.validateDeviceLabel("Pixel 9"))
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateTextInput("")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateTextInput("x".repeat(81))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateTextInput("hi\nthere")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairPayload.validateTextInput("hi\u2028there")
        }
    }

    @Test
    fun acceptsManualEntryWithPrefixes() {
        val p = PairPayload.fromManual("https://192.168.1.15:8443", "SPKI: $spki", "Cert: $cert", ticket, now)
        assertEquals("192.168.1.15", p.host)
        assertEquals(spki, p.spkiPinBase64Url)
        assertEquals(cert, p.certPinBase64Url)
    }
}
