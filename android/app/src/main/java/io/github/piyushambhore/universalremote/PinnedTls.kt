package io.github.piyushambhore.universalremote

import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.net.InetAddress
import java.net.Proxy
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Builds an app-scoped, single-session OkHttpClient that strictly pins TLS
 * to the exact host certificate DER SHA-256, SPKI SHA-256, validity window,
 * key strength, and Subject Alternative Name carried out-of-band in the QR.
 *
 * Never installs certificates into OS trust stores and never mutates global SSL defaults.
 */
object PinnedTls {
    private const val SAN_DNS = 2
    private const val SAN_IP = 7

    fun createClient(
        payload: PairPayload,
        clockMillis: () -> Long = { System.currentTimeMillis() }
    ): OkHttpClient {
        val trustManager = createTrustManager(payload, clockMillis)
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf(trustManager), SecureRandom())
        val verifier = createHostnameVerifier(payload)

        return OkHttpClient.Builder()
            .sslSocketFactory(TcpNoDelaySslSocketFactory(sslContext.socketFactory), trustManager)
            .hostnameVerifier(verifier)
            .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS, ConnectionSpec.MODERN_TLS))
            .protocols(listOf(Protocol.HTTP_1_1))
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    internal fun createTrustManager(
        payload: PairPayload,
        clockMillis: () -> Long = { System.currentTimeMillis() }
    ): X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Client certificates are not accepted.")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) {
                throw CertificateException("Server presented no certificate.")
            }
            val leaf = chain[0]
            verifyLeaf(leaf, payload, Date(clockMillis()))
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    internal fun createHostnameVerifier(payload: PairPayload): HostnameVerifier =
        HostnameVerifier { hostname, session ->
            if (!hostname.equals(payload.host, ignoreCase = false)) return@HostnameVerifier false
            val leaf = try {
                session.peerCertificates.firstOrNull() as? X509Certificate
            } catch (_: Exception) {
                null
            } ?: return@HostnameVerifier false
            hasExactSan(leaf, payload.host) && matchesPins(leaf, payload)
        }

    internal fun verifyLeaf(leaf: X509Certificate, payload: PairPayload, now: Date) {
        // 1. Validity window check (rejects expired or not-yet-valid certificates).
        leaf.checkValidity(now)

        // 2. Reject weak public keys.
        when (val key = leaf.publicKey) {
            is RSAPublicKey -> if (key.modulus.bitLength() < 2048) {
                throw CertificateException("Host RSA key is weaker than 2048 bits.")
            }
            is ECPublicKey -> if (key.params.order.bitLength() < 256) {
                throw CertificateException("Host EC key is weaker than 256 bits.")
            }
            else -> throw CertificateException("Unsupported host public key algorithm.")
        }

        // 3. Require exact IP/DNS Subject Alternative Name (no wildcards, no CN fallback).
        if (!hasExactSan(leaf, payload.host)) {
            throw CertificateException("Host certificate SAN does not match ${payload.host}.")
        }

        // 4. Constant-time pin verification of BOTH leaf certificate DER and SPKI SHA-256.
        if (!matchesPins(leaf, payload)) {
            throw CertificateException("Host certificate identity does not match the scanned QR pin.")
        }
    }

    internal fun matchesPins(leaf: X509Certificate, payload: PairPayload): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val certHash = digest.digest(leaf.encoded)
        val spkiHash = digest.digest(leaf.publicKey.encoded)
        return MessageDigest.isEqual(certHash, payload.certPinBytes) &&
            MessageDigest.isEqual(spkiHash, payload.spkiPinBytes)
    }

    internal fun hasExactSan(leaf: X509Certificate, expectedHost: String): Boolean {
        val entries = try {
            leaf.subjectAlternativeNames
        } catch (_: Exception) {
            return false
        } ?: return false
        val isIp = PairPayload.parseStrictIpv4(expectedHost) != null
        for (entry in entries) {
            if (entry.size < 2) continue
            val type = (entry[0] as? Int) ?: continue
            val value = (entry[1] as? String) ?: continue
            if (isIp && type == SAN_IP && value == expectedHost) return true
            if (!isIp && type == SAN_DNS && !value.contains('*') && value.equals(expectedHost, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private class TcpNoDelaySslSocketFactory(
        private val delegate: SSLSocketFactory
    ) : SSLSocketFactory() {
        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
        private fun tune(s: Socket): Socket {
            if (s is SSLSocket) s.tcpNoDelay = true
            return s
        }
        override fun createSocket(): Socket = tune(delegate.createSocket())
        override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
            tune(delegate.createSocket(s, host, port, autoClose))
        override fun createSocket(host: String, port: Int): Socket = tune(delegate.createSocket(host, port))
        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            tune(delegate.createSocket(host, port, localHost, localPort))
        override fun createSocket(host: InetAddress, port: Int): Socket = tune(delegate.createSocket(host, port))
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            tune(delegate.createSocket(address, port, localAddress, localPort))
    }
}
