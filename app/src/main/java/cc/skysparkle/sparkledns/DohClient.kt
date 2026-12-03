package cc.skysparkle.sparkledns

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.NetworkException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

private const val DNS_MESSAGE = "application/dns-message"
private const val MAX_DNS_SIZE = 65535
private const val TAG = "SkysparkleDNS"

// RFC 8484 client. HTTP/3 goes through the platform HttpEngine (Android 14+, no extra libraries),
// everything else and older devices use OkHttp with HTTP/2.
class DohClient(context: Context, provider: DohProvider) {

    private val appContext = context.applicationContext

    // Built on the first query, i.e. on a worker thread: setting up HttpEngine takes long enough
    // to stall the main thread, where the VPN service creates this client
    private val transport = lazy { createTransport(appContext, provider) }
    private val closed = AtomicBoolean(false)
    private val released = AtomicBoolean(false)

    val lastProtocol: String? get() = if (transport.isInitialized()) transport.value.lastProtocol else null

    fun query(message: ByteArray): ByteArray {
        if (closed.get()) throw IOException("Client closed")
        val active = transport.value
        // shutdown() may have run while the transport was being built
        if (closed.get()) {
            release()
            throw IOException("Client closed")
        }
        val body = active.query(message)
        if (!DnsMessage.isResponse(body)) throw IOException("Invalid DNS response")
        return body
    }

    fun shutdown() {
        closed.set(true)
        if (transport.isInitialized()) release()
    }

    private fun release() {
        if (released.compareAndSet(false, true)) transport.value.shutdown()
    }

    private fun createTransport(context: Context, provider: DohProvider): Transport {
        if (provider.http3 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                val http3 = Http3Transport(context, provider)
                // HttpEngine resolves the host with system DNS and cannot use fixed addresses
                return if (provider.bootstrap.isEmpty()) http3
                else BootstrapFallbackTransport(http3) { OkHttpTransport(context, provider) }
            } catch (e: Throwable) {
                Log.w(TAG, "HttpEngine unavailable, falling back to HTTP/2", e)
            }
        }
        return OkHttpTransport(context, provider)
    }
}

private interface Transport {
    val lastProtocol: String?
    fun query(message: ByteArray): ByteArray
    fun shutdown()
}

private class UnresolvedHostException(cause: Throwable) : IOException("Host not resolved", cause)

// HTTP/3 first; once the network fails to resolve the server's name, the rest of the session
// goes over OkHttp, which connects to the bootstrap addresses instead
private class BootstrapFallbackTransport(
    private val http3: Transport,
    createFallback: () -> Transport,
) : Transport {
    private val fallback = lazy(createFallback)
    @Volatile private var useFallback = false

    override val lastProtocol: String?
        get() = if (useFallback) fallback.value.lastProtocol else http3.lastProtocol

    override fun query(message: ByteArray): ByteArray {
        if (!useFallback) {
            try {
                return http3.query(message)
            } catch (e: UnresolvedHostException) {
                Log.w(TAG, "Server name not resolved over HTTP/3, using bootstrap addresses")
                useFallback = true
            }
        }
        return fallback.value.query(message)
    }

    override fun shutdown() {
        http3.shutdown()
        if (fallback.isInitialized()) fallback.value.shutdown()
    }
}

private class OkHttpTransport(context: Context, private val provider: DohProvider) : Transport {

    private val url by lazy { provider.url.toHttpUrl() }

    // Its own connection pool, so stopping a session drops only DoH connections
    private val pool = ConnectionPool()

    private val client = Http.client.newBuilder()
        .connectionPool(pool)
        .dns(BootstrapDns(provider.bootstrap))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    // Pooled connections still belong to the previous network after a switch between Wi-Fi and
    // mobile data, and lookups over them can hang until the timeout. Drop them whenever the default
    // network changes. (HttpEngine for HTTP/3 follows network changes on its own.)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        private var current: Network? = null

        override fun onAvailable(network: Network) {
            if (current != null && current != network) pool.evictAll()
            current = network
        }

        override fun onLost(network: Network) {
            if (network != current) return
            current = null
            pool.evictAll()
        }
    }
    private val watchingNetwork =
        connectivity != null && runCatching { connectivity.registerDefaultNetworkCallback(networkCallback) }.isSuccess

    @Volatile
    override var lastProtocol: String? = null

    override fun query(message: ByteArray): ByteArray {
        val request = Request.Builder()
            .url(url)
            .header("Accept", DNS_MESSAGE)
            .post(message.toRequestBody(MEDIA_TYPE))
            .build()

        client.newCall(request).execute().use { response ->
            lastProtocol = response.protocol.toString()
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("Empty response")
            if (body.contentLength() > MAX_DNS_SIZE) throw IOException("Response too large")
            // Without Content-Length the size is only known while reading: stop one byte past the limit
            val source = body.source()
            source.request(MAX_DNS_SIZE + 1L)
            if (source.buffer.size > MAX_DNS_SIZE) throw IOException("Response too large")
            return source.buffer.readByteArray()
        }
    }

    override fun shutdown() {
        if (watchingNetwork) runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        pool.evictAll()
    }

    private companion object {
        val MEDIA_TYPE = DNS_MESSAGE.toMediaType()
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class Http3Transport(context: Context, private val provider: DohProvider) : Transport {

    private val engine: HttpEngine = HttpEngine.Builder(context)
        .setEnableQuic(true)
        .setEnableHttp2(true)
        .apply {
            // QUIC hint lets the very first request go straight over HTTP/3 instead of waiting for Alt-Svc
            val uri = runCatching { URI(provider.url) }.getOrNull()
            val host = uri?.host
            if (host != null) {
                val port = if (uri.port > 0) uri.port else 443
                addQuicHint(host, port, port)
            }
        }
        .build()

    @Volatile
    override var lastProtocol: String? = null

    override fun query(message: ByteArray): ByteArray {
        val result = CompletableFuture<ByteArray>()
        val body = ByteArrayOutputStream()

        val callback = object : UrlRequest.Callback {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                request.followRedirect()
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                lastProtocol = info.negotiatedProtocol
                if (info.httpStatusCode != 200) {
                    result.completeExceptionally(IOException("HTTP ${info.httpStatusCode}"))
                    request.cancel()
                    return
                }
                readNext(request, ByteBuffer.allocateDirect(4096))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
                buffer.flip()
                val chunk = ByteArray(buffer.remaining())
                buffer.get(chunk)
                body.write(chunk, 0, chunk.size)
                if (body.size() > MAX_DNS_SIZE) {
                    result.completeExceptionally(IOException("Response too large"))
                    request.cancel()
                    return
                }
                buffer.clear()
                readNext(request, buffer)
            }

            private fun readNext(request: UrlRequest, buffer: ByteBuffer) {
                try {
                    request.read(buffer)
                } catch (e: Exception) {
                    result.completeExceptionally(IOException(e))
                }
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                result.complete(body.toByteArray())
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                val unresolved = error is NetworkException &&
                    error.errorCode == NetworkException.ERROR_HOSTNAME_NOT_RESOLVED
                result.completeExceptionally(
                    if (unresolved) UnresolvedHostException(error) else IOException(error.message, error)
                )
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                result.completeExceptionally(IOException("Canceled"))
            }
        }

        val request = engine.newUrlRequestBuilder(provider.url, executor, callback)
            .setHttpMethod("POST")
            .addHeader("Content-Type", DNS_MESSAGE)
            .addHeader("Accept", DNS_MESSAGE)
            .setUploadDataProvider(BytesUploadProvider(message), executor)
            .build()
        try {
            request.start()
        } catch (e: Exception) {
            throw IOException(e)
        }

        return try {
            result.get(8, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            request.cancel()
            throw IOException("Timeout")
        } catch (e: ExecutionException) {
            throw e.cause as? IOException ?: IOException(e.cause)
        }
    }

    // HttpEngine refuses to shut down while requests are in flight, so retry for a few seconds
    override fun shutdown() {
        executor.execute {
            repeat(20) {
                if (runCatching { engine.shutdown() }.isSuccess) return@execute
                Thread.sleep(500)
            }
        }
    }

    private companion object {
        // Shared and never shut down: a late callback must not hit a rejected executor
        val executor: Executor = Executors.newCachedThreadPool { r ->
            Thread(r, "doh-h3").apply { isDaemon = true }
        }
    }
}

// The platform API has no UploadDataProviders helper (that one exists only in Cronet)
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class BytesUploadProvider(private val data: ByteArray) : UploadDataProvider() {
    private var position = 0

    override fun getLength(): Long = data.size.toLong()

    override fun read(sink: UploadDataSink, buffer: ByteBuffer) {
        val count = minOf(buffer.remaining(), data.size - position)
        buffer.put(data, position, count)
        position += count
        sink.onReadSucceeded(false)
    }

    override fun rewind(sink: UploadDataSink) {
        position = 0
        sink.onRewindSucceeded()
    }
}

// Uses fixed IPs for the DoH host when given, so the server is reachable even if system DNS blocks it
private class BootstrapDns(ips: List<String>) : Dns {
    private val addresses by lazy {
        ips.mapNotNull { runCatching { InetAddress.getByName(it) }.getOrNull() }
    }

    override fun lookup(hostname: String): List<InetAddress> =
        addresses.ifEmpty { Dns.SYSTEM.lookup(hostname) }
}
