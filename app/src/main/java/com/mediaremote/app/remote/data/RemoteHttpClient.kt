package com.mediaremote.app.remote.data

import com.mediaremote.app.remote.domain.RemoteAuthRequest
import com.mediaremote.app.remote.domain.RemotePairingInfo
import com.mediaremote.app.remote.domain.RemoteProtocol
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume

data class PairingInfoResult(
    val info: RemotePairingInfo? = null,
    val observedFingerprint: String? = null,
    val tofuRequired: Boolean = false,
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    val ok: Boolean get() = info != null && !tofuRequired && errorCode == null
}

data class HttpAuthResult(
    val ok: Boolean,
    val body: String,
    val status: Int,
    val errorCode: String? = null,
    val errorMessage: String? = null
)

interface RemoteHttpApi {
    suspend fun fetchPairingInfo(baseUrl: String, expectedFingerprint: String? = null): PairingInfoResult
    suspend fun postAuth(baseUrl: String, auth: RemoteAuthRequest): HttpAuthResult
    suspend fun postLogout(baseUrl: String, token: String?)
    fun webSocketClient(): OkHttpClient
}

/**
 * HTTP API client for pairing metadata and optional HTTP auth flows.
 *
 * TLS trust is strictly TOFU: a certificate is accepted only when its SHA-256
 * DER fingerprint matches a fingerprint previously accepted by the user (or
 * provided by the scanned QR pairing-info). The inspection client is only ever
 * used to read the credential-free /api/pairing-info payload for the first-time
 * fingerprint prompt.
 */
class RemoteHttpClient(
    private val trustedFingerprints: Set<String> = emptySet()
) : RemoteHttpApi {
    private val strictClient: OkHttpClient = buildClient(trustedFingerprints, inspectionOnly = false)
    private val inspectionClient: OkHttpClient = buildClient(emptySet(), inspectionOnly = true)

    override suspend fun fetchPairingInfo(
        baseUrl: String,
        expectedFingerprint: String?
    ): PairingInfoResult {
        val normalized = normalizeBaseUrl(baseUrl) ?: return PairingInfoResult(
            errorCode = "BAD_REQUEST", errorMessage = "Invalid receiver address."
        )
        val isTls = normalized.startsWith("https://")
        // Only the credential-free /api/pairing-info payload may be inspected
        // before the user accepts a certificate fingerprint.
        val client = if (isTls) inspectionClient else strictClient
        val request = Request.Builder().url("$normalized/api/pairing-info").get().build()
        return try {
            val response = client.newCall(request).await()
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val error = RemoteJson.parseHttpError(body)
                return PairingInfoResult(
                    errorCode = error?.code ?: "BAD_REQUEST",
                    errorMessage = error?.message ?: "Receiver returned HTTP ${response.code}."
                )
            }
            val info = RemoteJson.parsePairingInfo(body)
            if (info == null) {
                return PairingInfoResult(
                    errorCode = "BAD_REQUEST",
                    errorMessage = "The receiver returned an unrecognized pairing payload."
                )
            }
            val observed = observedFingerprint(body, response)
            if (isTls) {
                if (observed == null ||
                    !RemoteTlsTrust.fingerprintsEqual(observed, info.certificateFingerprint)
                ) {
                    return PairingInfoResult(
                        info = info,
                        observedFingerprint = observed,
                        tofuRequired = true,
                        errorCode = RemoteProtocol.TOFU_REQUIRED,
                        errorMessage = "The receiver certificate fingerprint does not match its pairing info."
                    )
                }
                val qrFingerprint = expectedFingerprint?.let { RemoteTlsTrust.normalizeFingerprint(it) }
                if (qrFingerprint != null && !RemoteTlsTrust.fingerprintsEqual(qrFingerprint, observed)) {
                    return PairingInfoResult(
                        info = info,
                        observedFingerprint = observed,
                        tofuRequired = true,
                        errorCode = RemoteProtocol.TOFU_REQUIRED,
                        errorMessage = "The scanned QR fingerprint does not match the receiver certificate."
                    )
                }
                val alreadyTrusted = trustedFingerprints.any { RemoteTlsTrust.fingerprintsEqual(it, observed) }
                if (!alreadyTrusted) {
                    return PairingInfoResult(
                        info = info,
                        observedFingerprint = observed,
                        tofuRequired = true,
                        errorCode = RemoteProtocol.TOFU_REQUIRED
                    )
                }
            }
            PairingInfoResult(info = info, observedFingerprint = observed)
        } catch (e: Exception) {
            PairingInfoResult(
                errorCode = "NETWORK_ERROR",
                errorMessage = "Could not reach the receiver. Check that it is running on the same network."
            )
        }
    }

    override suspend fun postAuth(baseUrl: String, auth: RemoteAuthRequest): HttpAuthResult {
        val normalized = normalizeBaseUrl(baseUrl) ?: return HttpAuthResult(
            false, "", 0, "BAD_REQUEST", "Invalid receiver address."
        )
        val json = RemoteJson.auth(auth)
        val request = Request.Builder()
            .url("$normalized/api/auth")
            .post(json.toRequestBody(JSON))
            .build()
        return try {
            val response = strictClient.newCall(request).await()
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) HttpAuthResult(true, body, response.code)
            else {
                val error = RemoteJson.parseHttpError(body)
                HttpAuthResult(false, body, response.code, error?.code, error?.message)
            }
        } catch (e: Exception) {
            HttpAuthResult(false, "", 0, "NETWORK_ERROR", "Could not reach the receiver.")
        }
    }

    override suspend fun postLogout(baseUrl: String, token: String?) {
        val normalized = normalizeBaseUrl(baseUrl) ?: return
        val builder = Request.Builder().url("$normalized/api/logout")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")
        try {
            strictClient.newCall(builder.post("{}".toRequestBody(JSON)).build()).await()
        } catch (_: Exception) { /* best effort */ }
    }

    /** Strict TLS client for the WebSocket upgrade. */
    override fun webSocketClient(): OkHttpClient = strictClient

    /** Returns the observed leaf certificate fingerprint of a TLS endpoint. */
    suspend fun inspectFingerprint(baseUrl: String): String? {
        val normalized = normalizeBaseUrl(baseUrl) ?: return null
        if (!normalized.startsWith("https://")) return null
        return try {
            val response = inspectionClient.newCall(
                Request.Builder().url("$normalized/api/pairing-info").get().build()
            ).await()
            observedFingerprint("", response)
        } catch (_: Exception) {
            null
        }
    }

    private fun observedFingerprint(body: String, response: Response): String? {
        val peer = response.handshake?.peerCertificates?.firstOrNull() as? X509Certificate
        return peer?.let { RemoteTlsTrust.fingerprintOf(it) }
            ?: RemoteJson.parsePairingInfo(body)?.certificateFingerprint
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val TIMEOUT_SECONDS = 10L

        fun normalizeBaseUrl(raw: String): String? {
            var value = raw.trim().trimEnd('/')
            if (value.isEmpty()) return null
            if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) {
                value = "http://$value"
            }
            val scheme = if (value.startsWith("https://", true)) "https" else "http"
            val withoutScheme = value.substringAfter("://")
            // Reject userinfo, path, query, fragment and whitespace: only a bare
            // host[:port] (or [IPv6]:port) is a valid receiver address.
            if (withoutScheme.isBlank() || withoutScheme.any {
                    it.isWhitespace() || it in "\\@/?#"
                }) return null
            val authority = withoutScheme
            val host: String
            val portPart: String
            if (authority.startsWith("[")) {
                if (!authority.contains("]")) return null
                host = authority.substringBefore(']').removePrefix("[")
                val after = authority.substringAfter(']')
                portPart = if (after.startsWith(":")) after.removePrefix(":") else ""
                if (host.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' && it != ':' && it != '.' }) {
                    return null
                }
            } else {
                val idx = authority.lastIndexOf(':')
                host = if (idx > 0 && authority.substring(idx + 1).toIntOrNull() != null) authority.substring(0, idx)
                else authority
                portPart = if (idx > 0) authority.substring(idx + 1) else ""
                if (host.any { it !in 'a'..'z' && it !in 'A'..'Z' && it !in '0'..'9' && it != '.' && it != '-' && it != '_' }) {
                    return null
                }
            }
            if (host.isBlank()) return null
            val explicitPort = portPart.toIntOrNull()
            val port = if (explicitPort in 1..65535) explicitPort else RemoteProtocol.DEFAULT_PORT
            return "$scheme://${RemoteProtocol.formatHost(host)}:$port"
        }

        private fun buildClient(fingerprints: Set<String>, inspectionOnly: Boolean): OkHttpClient {
            val builder = OkHttpClient.Builder()
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                .addInterceptor { chain ->
                    val request = chain.request().newBuilder()
                        .header("Origin", RemoteProtocol.ORIGIN)
                        .header("Accept", "application/json")
                        .build()
                    chain.proceed(request)
                }
            if (inspectionOnly) {
                val trustAll = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val ssl = SSLContext.getInstance("TLS")
                ssl.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
                builder.sslSocketFactory(ssl.socketFactory, trustAll)
                builder.hostnameVerifier { _, _ -> true }
            } else if (fingerprints.isNotEmpty()) {
                val trustPinned = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                        throw IOException("Client certificates are not supported.")

                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                        val leaf = chain?.firstOrNull() ?: throw IOException("No server certificate presented.")
                        val observed = RemoteTlsTrust.fingerprintOf(leaf)
                        if (fingerprints.none { RemoteTlsTrust.fingerprintsEqual(it, observed) }) {
                            throw IOException("TLS certificate fingerprint does not match the trusted receiver.")
                        }
                    }

                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val ssl = SSLContext.getInstance("TLS")
                ssl.init(null, arrayOf<TrustManager>(trustPinned), SecureRandom())
                builder.sslSocketFactory(ssl.socketFactory, trustPinned)
                // The leaf certificate is pinned by its exact SHA-256 SPKI/DER
                // fingerprint; that is stronger than a hostname match and avoids
                // false failures when a self-signed receiver certificate SAN does
                // not cover a newly assigned LAN IP.
                builder.hostnameVerifier { _, _ -> true }
            } else {
                // No trusted fingerprints yet: reject TLS until TOFU completes.
                val rejectTls = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                        throw IOException("TLS certificate not verified.")
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                        throw IOException("TLS certificate not verified. Accept the fingerprint first.")
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val ssl = SSLContext.getInstance("TLS")
                ssl.init(null, arrayOf<TrustManager>(rejectTls), SecureRandom())
                builder.sslSocketFactory(ssl.socketFactory, rejectTls)
            }
            return builder.build()
        }
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response)
        }
    })
    continuation.invokeOnCancellation { runCatching { cancel() } }
}
