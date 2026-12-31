package io.github.piyushambhore.universalremote

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

data class PairPayload(
    val host: String,
    val port: Int,
    val spkiPinBytes: ByteArray,
    val certPinBytes: ByteArray,
    val spkiPinBase64Url: String,
    val certPinBase64Url: String,
    val ticket: String,
    val expiresUnixSeconds: Long
) {
    val authority: String get() = "$host:$port"
    val origin: String get() = "https://$authority"
    val wsUrl: String get() = "wss://$authority/v1"
    val shortFingerprint: String
        get() = certPinBytes.take(8).joinToString(" ") { "%02X".format(it) }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairPayload) return false
        return host == other.host &&
            port == other.port &&
            spkiPinBytes.contentEquals(other.spkiPinBytes) &&
            certPinBytes.contentEquals(other.certPinBytes) &&
            ticket == other.ticket &&
            expiresUnixSeconds == other.expiresUnixSeconds
    }

    override fun hashCode(): Int {
        var result = host.hashCode()
        result = 31 * result + port
        result = 31 * result + spkiPinBytes.contentHashCode()
        result = 31 * result + certPinBytes.contentHashCode()
        result = 31 * result + ticket.hashCode()
        result = 31 * result + expiresUnixSeconds.hashCode()
        return result
    }

    override fun toString(): String =
        "PairPayload(origin=$origin, fp=$shortFingerprint, exp=$expiresUnixSeconds)"

    companion object {
        const val MAX_QR_LENGTH = 512
        const val MAX_FUTURE_SKEW_SECONDS = 600L

        private val REQUIRED_KEYS = setOf("v", "u", "s", "c", "t", "e")
        private val LABEL_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9 _-]{0,23}$")
        private val BASE64URL_43 = Regex("^[A-Za-z0-9_-]{43}$")
        private val BASE64URL_22 = Regex("^[A-Za-z0-9_-]{22}$")
        private val DECIMAL_INT = Regex("^[0-9]{1,12}$")

        fun parseQr(
            raw: String,
            nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
            allowLoopback: Boolean = false
        ): PairPayload {
            require(raw.isNotEmpty() && raw.length <= MAX_QR_LENGTH) {
                "QR code is empty or too large."
            }
            require(raw.none { it.isISOControl() || it.isWhitespace() }) {
                "QR code contains invalid characters."
            }
            val uri = try {
                URI(raw)
            } catch (_: Exception) {
                throw IllegalArgumentException("Malformed QR code.")
            }
            require(
                uri.scheme == "ur" &&
                    uri.host == "pair" &&
                    uri.port == -1 &&
                    uri.rawUserInfo == null &&
                    (uri.rawPath.isNullOrEmpty()) &&
                    uri.rawFragment == null &&
                    !uri.rawQuery.isNullOrEmpty()
            ) {
                "Unsupported QR code format. Scan the Universal Remote v2 QR."
            }

            val params = LinkedHashMap<String, String>()
            for (part in uri.rawQuery.split('&')) {
                val eq = part.indexOf('=')
                require(eq > 0 && eq == part.lastIndexOf('=')) { "Malformed QR parameter." }
                val key = part.substring(0, eq)
                val value = URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8.name())
                require(key in REQUIRED_KEYS) { "Unexpected QR parameter." }
                require(!params.containsKey(key)) { "Duplicate QR parameter." }
                params[key] = value
            }
            require(params.keys == REQUIRED_KEYS) { "Incomplete QR code." }
            require(params["v"] == "2") { "Unsupported pairing QR version." }

            val expText = params["e"]!!
            require(DECIMAL_INT.matches(expText)) { "Invalid QR expiry." }
            val exp = expText.toLong()
            require(exp > nowEpochSeconds) { "This QR code has expired. Start pairing again on your desktop." }
            require(exp <= nowEpochSeconds + MAX_FUTURE_SKEW_SECONDS) {
                "QR expiry is outside the allowed window."
            }

            return build(
                endpoint = params["u"]!!,
                spkiPin = params["s"]!!,
                certPin = params["c"]!!,
                ticket = params["t"]!!,
                expiresUnixSeconds = exp,
                allowLoopback = allowLoopback
            )
        }

        fun fromManual(
            endpoint: String,
            spkiPin: String,
            certPin: String,
            ticket: String,
            nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
            allowLoopback: Boolean = false
        ): PairPayload {
            val cleanEndpoint = endpoint.trim().removeSuffix("/")
            val cleanSpki = spkiPin.trim().removePrefix("SPKI:").trim()
            val cleanCert = certPin.trim().removePrefix("Cert:").trim()
            val cleanTicket = ticket.trim()
            return build(
                endpoint = cleanEndpoint,
                spkiPin = cleanSpki,
                certPin = cleanCert,
                ticket = cleanTicket,
                expiresUnixSeconds = nowEpochSeconds + 120L,
                allowLoopback = allowLoopback
            )
        }

        private fun build(
            endpoint: String,
            spkiPin: String,
            certPin: String,
            ticket: String,
            expiresUnixSeconds: Long,
            allowLoopback: Boolean
        ): PairPayload {
            val (host, port) = parseEndpoint(endpoint, allowLoopback)
            val spkiBytes = decodePinBase64Url(spkiPin, "SPKI pin")
            val certBytes = decodePinBase64Url(certPin, "certificate pin")
            require(BASE64URL_22.matches(ticket)) { "Pairing key must be 22 base64url characters." }
            val decodedTicket = try {
                Base64.getUrlDecoder().decode(ticket)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid pairing key encoding.")
            }
            val canonicalTicket = Base64.getUrlEncoder().withoutPadding().encodeToString(decodedTicket)
            require(decodedTicket.size == 16 && canonicalTicket == ticket) {
                "Invalid pairing key."
            }
            return PairPayload(
                host = host,
                port = port,
                spkiPinBytes = spkiBytes,
                certPinBytes = certBytes,
                spkiPinBase64Url = spkiPin,
                certPinBase64Url = certPin,
                ticket = ticket,
                expiresUnixSeconds = expiresUnixSeconds
            )
        }

        fun parseEndpoint(endpoint: String, allowLoopback: Boolean): Pair<String, Int> {
            require(endpoint.startsWith("https://")) {
                "Endpoint must start with https:// (plaintext http/ws is not allowed)."
            }
            require(endpoint.none { it.isISOControl() || it.isWhitespace() }) {
                "Endpoint contains invalid characters."
            }
            val uri = try {
                URI(endpoint)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid endpoint URL.")
            }
            require(
                uri.scheme == "https" &&
                    uri.rawUserInfo == null &&
                    (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    uri.host != null &&
                    uri.port in 1..65535
            ) {
                "Endpoint must be https://<private-ipv4>:<port> with no path or query."
            }
            val host = uri.host
            val octets = parseStrictIpv4(host)
                ?: throw IllegalArgumentException("Direct pairing requires a private IPv4 address.")
            val isPrivate = octets[0] == 10 ||
                (octets[0] == 192 && octets[1] == 168) ||
                (octets[0] == 172 && octets[1] in 16..31)
            val isLoopback = octets[0] == 127 && octets[1] == 0 && octets[2] == 0 && octets[3] == 1
            require(isPrivate || (allowLoopback && isLoopback)) {
                "Only private Wi-Fi IPv4 addresses are allowed."
            }
            return host to uri.port
        }

        internal fun parseStrictIpv4(value: String): IntArray? {
            val parts = value.split('.')
            if (parts.size != 4) return null
            val out = IntArray(4)
            for (i in 0 until 4) {
                val p = parts[i]
                if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
                if (p.length > 1 && p[0] == '0') return null
                val n = p.toInt()
                if (n !in 0..255) return null
                out[i] = n
            }
            return out
        }

        fun decodePinBase64Url(value: String, label: String): ByteArray {
            require(BASE64URL_43.matches(value)) { "Invalid $label format (expected 43 base64url chars)." }
            val bytes = try {
                Base64.getUrlDecoder().decode(value)
            } catch (_: Exception) {
                throw IllegalArgumentException("Invalid $label encoding.")
            }
            val canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            require(bytes.size == 32 && canonical == value) { "Invalid $label digest." }
            return bytes
        }

        fun validateDeviceLabel(label: String): String {
            val trimmed = label.trim()
            require(LABEL_REGEX.matches(trimmed)) {
                "Use 1–24 ASCII letters, numbers, spaces, underscores or dashes. Start with a letter or number."
            }
            return trimmed
        }

        fun validateTextInput(text: String): String {
            require(text.isNotEmpty() && text.length <= 80) {
                "Enter 1 to 80 characters."
            }
            require(text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) {
                "Control characters and line separators are not allowed."
            }
            return text
        }
    }
}
