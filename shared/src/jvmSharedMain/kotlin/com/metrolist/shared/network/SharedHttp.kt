package com.metrolist.shared.network

import com.metrolist.shared.youtube.playback.ExtractionHttpCooldown
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

actual val sharedHttpTransportHandlesFailures = true

actual fun Throwable.isHttpTransportException(): Boolean = this is IOException

private const val DNS_CACHE_TTL_MS = 60_000L
private const val DNS_CACHE_MAX_ENTRIES = 128
internal const val FAST_HTTP_CONNECT_TIMEOUT_MS = 3_500L

internal class CachingDns(
    private val delegate: Dns = Dns.SYSTEM,
    private val ttlMs: Long = DNS_CACHE_TTL_MS,
    private val maxEntries: Int = DNS_CACHE_MAX_ENTRIES,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : Dns {
    private data class Entry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, Entry>()

    override fun lookup(hostname: String): List<InetAddress> {
        val key = hostname.lowercase()
        val now = nowMs()
        cache[key]?.let { entry ->
            if (now < entry.expiresAtMs && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
            cache.remove(key, entry)
        }
        val resolved =
            try {
                delegate.lookup(hostname)
            } catch (error: Exception) {
                cache.remove(key)
                throw error
            }
        if (resolved.isNotEmpty()) {
            if (cache.size >= maxEntries) {
                prune(now)
            }
            cache[key] = Entry(resolved, now + ttlMs)
        }
        return resolved
    }

    fun clear() {
        cache.clear()
    }

    internal fun cachedCount(): Int = cache.size

    private fun prune(now: Long) {
        val iterator = cache.entries.iterator()
        while (iterator.hasNext()) {
            if (now >= iterator.next().value.expiresAtMs) iterator.remove()
        }
        if (cache.size >= maxEntries) {
            val oldestKey = cache.entries.minByOrNull { it.value.expiresAtMs }?.key
            if (oldestKey != null) cache.remove(oldestKey)
        }
    }
}

internal val sharedDnsCache = CachingDns()

val sharedOkHttpClient: OkHttpClient by lazy {
    OkHttpClient
        .Builder()
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .dns(sharedDnsCache)
        .connectTimeout(FAST_HTTP_CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(true)
        .apply {
            platformTrustManager()?.let { trustManager ->
                val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
                sslSocketFactory(context.socketFactory, trustManager)
            }
        }.proxyAuthenticator(systemProxyAuthenticator())
        .eventListenerFactory {
            object : EventListener() {
                override fun callFailed(
                    call: Call,
                    ioe: IOException,
                ) {
                    if (!shouldLogHttpCallFailure(call.isCanceled(), ioe)) return
                    PlaybackEventLog.error(
                        PlaybackEventKind.NETWORK,
                        "HttpClient",
                        "HTTP call failed for ${call.request().url.host}",
                        ioe,
                    )
                }
            }
        }.build()
}

internal fun shouldLogHttpCallFailure(
    callWasCanceled: Boolean,
    error: IOException,
): Boolean =
    !callWasCanceled ||
        error is SocketTimeoutException ||
        (error is InterruptedIOException && error.message == "timeout")

internal expect fun apiOkHttpClient(): OkHttpClient

/** Trust for HTTPS clients when the platform's certificate store adds roots the JDK lacks; null keeps the JDK default. */
internal expect fun platformTrustManager(): X509TrustManager?

/** Answers 407 challenges from the system proxy with the signed-in OS user, where the platform supports it. */
internal expect fun systemProxyAuthenticator(): Authenticator

/** Share the Ktor engine; closing a client-owned engine would shut down the shared OkHttp dispatcher. */
val sharedHttpEngine: HttpClientEngine by lazy {
    OkHttp.create { preconfigured = apiOkHttpClient() }
}

actual fun createHttpClient(): HttpClient =
    HttpClient(sharedHttpEngine) {
        install(HttpFailureLog) { transportHandledByEngine = true }
        install(ExtractionHttpCooldown)
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    explicitNulls = false
                },
            )
        }
        install(WebSockets)
        install(ContentEncoding) {
            gzip(0.9F)
            deflate(0.8F)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = FAST_HTTP_CONNECT_TIMEOUT_MS
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }
