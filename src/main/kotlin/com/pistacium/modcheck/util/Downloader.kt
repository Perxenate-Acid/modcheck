package com.pistacium.modcheck.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.IOException
import java.net.Proxy
import java.util.Base64
import java.util.LinkedHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Small HTTP layer used by the GUI. It uses explicit timeouts so unreachable
 * sources cannot hang the application, and tries each candidate URL twice.
 */
object Downloader {
    private const val USER_AGENT = "ModCheck/3.2.0-modded (Gitee mirror build)"
    private val json = Json { ignoreUnknownKeys = true }
    // Optional personal token for no-proxy users; it raises Gitee's API quota.
    private val giteeToken: String? =
        System.getenv("GITEE_TOKEN")?.takeIf { it.isNotBlank() }
            ?: System.getenv("GITEE_ACCESS_TOKEN")?.takeIf { it.isNotBlank() }
    private const val MAX_CACHE_BYTES = 64L * 1024 * 1024
    private const val RANGE_MIN_BYTES = 4L * 1024 * 1024
    private const val RANGE_CHUNK_BYTES = 512 * 1024
    private const val RANGE_CONCURRENCY = 24
    private const val RANGE_CHUNK_TIMEOUT_SECONDS = 120L
    private const val RANGE_PROBE_TIMEOUT_SECONDS = 30L
    private val contentRangePattern = Regex("^bytes (\\d+)-(\\d+)/(\\d+)$")
    private val bytesCache = LinkedHashMap<String, ByteArray>(16, 0.75f, true)
    private var bytesCacheSize = 0L

    private fun downloadClientBuilder(): OkHttpClient.Builder =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .dns(ReliableDns)

    private fun updateClientBuilder(): OkHttpClient.Builder =
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .dns(ReliableDns)

    // If the system proxy is configured, prefer it (many users in restricted
    // networks rely on one), then fall back to a direct connection.
    private val clientProxies: List<Proxy> = ArrayList<Proxy>().apply {
        SystemProxy.info?.let { add(it.toProxy()) }
        add(Proxy.NO_PROXY)
    }
    private val clients: List<OkHttpClient> = clientProxies.map {
        downloadClientBuilder().proxy(it).build()
    }
    private val updateClients: List<OkHttpClient> = clientProxies.map {
        updateClientBuilder().proxy(it).build()
    }

    private data class RangeSource(
        val url: String,
        val proxy: Proxy,
        val totalBytes: Long,
        val etag: String?
    )

    fun fetchText(urls: List<String>): String =
        fetch(urls, clients).toString(Charsets.UTF_8)

    fun fetchBytes(urls: List<String>): ByteArray {
        // Avoid spending extra Gitee API quota when the same file is needed
        // for several selected instances.
        val cacheable = urls.any { isGiteeContentsApiUrl(it) }
        val cacheKey = urls.firstOrNull()
        if (cacheable && cacheKey != null) {
            synchronized(this) {
                bytesCache[cacheKey]?.let { return it }
            }
        }

        val bytes = fetch(urls, clients)
        if (cacheable && cacheKey != null && bytes.size <= MAX_CACHE_BYTES) {
            synchronized(this) {
                bytesCache.put(cacheKey, bytes)?.let { bytesCacheSize -= it.size }
                bytesCacheSize += bytes.size
                val iterator = bytesCache.entries.iterator()
                while (bytesCacheSize > MAX_CACHE_BYTES && iterator.hasNext()) {
                    val eldest = iterator.next()
                    bytesCacheSize -= eldest.value.size
                    iterator.remove()
                }
            }
        }
        return bytes
    }

    /**
     * Downloads a large file in concurrent HTTP Range chunks. The first
     * candidate that supports ranges is used; smaller files and servers
     * without Range support keep using the ordinary download path.
     *
     * Progress callbacks run on download-worker threads after each completed
     * chunk, so callers that update Swing must marshal them with
     * SwingUtilities.invokeLater.
     */
    fun fetchBytesRanged(
        urls: List<String>,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): ByteArray {
        val source = try {
            findRangeSource(urls)
        } catch (_: Exception) {
            null
        }
        if (source == null || source.totalBytes < RANGE_MIN_BYTES) {
            val bytes = fetchBytes(urls)
            onProgress(bytes.size.toLong(), bytes.size.toLong())
            return bytes
        }
        return try {
            fetchRanged(source, onProgress)
        } catch (_: Exception) {
            // Preserve the normal source fallback if a range download fails.
            val bytes = fetchBytes(urls)
            onProgress(bytes.size.toLong(), bytes.size.toLong())
            bytes
        }
    }

    private fun findRangeSource(urls: List<String>): RangeSource? {
        val probeClients = clientProxies.map { proxy ->
            downloadClientBuilder()
                .proxy(proxy)
                .protocols(listOf(Protocol.HTTP_1_1))
                .callTimeout(RANGE_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .build()
        }
        for (url in urls) {
            for ((index, proxy) in clientProxies.withIndex()) {
                try {
                    val request = Request.Builder()
                        .url(url)
                        .header("User-Agent", USER_AGENT)
                        .header("Range", "bytes=0-0")
                        .build()
                    val found = probeClients[index].newCall(request).execute().use { response ->
                        if (response.code != 206) return@use null
                        val match = contentRangePattern.matchEntire(
                            response.header("Content-Range")?.trim().orEmpty()
                        ) ?: return@use null
                        if (match.groupValues[1] != "0" || match.groupValues[2] != "0") return@use null
                        val total = match.groupValues[3].toLongOrNull() ?: return@use null
                        if (total < RANGE_MIN_BYTES || total > Int.MAX_VALUE) return@use null
                        val etag = response.header("ETag")
                        response.body?.bytes()
                        RangeSource(url, proxy, total, etag)
                    }
                    if (found != null) return found
                } catch (_: Exception) {
                    // Try the next proxy/source.
                }
            }
        }
        return null
    }

    private fun fetchRanged(
        source: RangeSource,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): ByteArray {
        val total = source.totalBytes
        if (total > Int.MAX_VALUE) throw IOException("File is too large to buffer")
        val totalInt = total.toInt()
        val chunkCount = ((total + RANGE_CHUNK_BYTES - 1) / RANGE_CHUNK_BYTES).toInt()
        val workerCount = minOf(RANGE_CONCURRENCY, chunkCount).coerceAtLeast(1)
        val workers = ArrayList<OkHttpClient>(workerCount)
        for (index in 0 until workerCount) {
            workers.add(
                downloadClientBuilder()
                    .proxy(source.proxy)
                    .protocols(listOf(Protocol.HTTP_1_1))
                    .callTimeout(RANGE_CHUNK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .build()
            )
        }

        val result = ByteArray(totalInt)
        val nextChunk = AtomicInteger(0)
        val completedBytes = AtomicLong(0)
        val failure = AtomicReference<Throwable?>(null)
        val progressLock = Any()
        val executor = Executors.newFixedThreadPool(workerCount)
        try {
            onProgress(0L, total)
            for (workerIndex in 0 until workerCount) {
                val worker = workers[workerIndex]
                executor.submit {
                    try {
                        while (failure.get() == null && !Thread.currentThread().isInterrupted) {
                            val chunkIndex = nextChunk.getAndIncrement()
                            if (chunkIndex >= chunkCount) return@submit
                            val offset = chunkIndex.toLong() * RANGE_CHUNK_BYTES
                            val end = minOf(offset + RANGE_CHUNK_BYTES, total) - 1
                            val expectedLength = (end - offset + 1).toInt()
                            val chunk = fetchRangeChunk(worker, source, offset, end, expectedLength)
                            System.arraycopy(chunk, 0, result, offset.toInt(), expectedLength)
                            synchronized(progressLock) {
                                val done = completedBytes.addAndGet(expectedLength.toLong())
                                onProgress(done, total)
                            }
                        }
                    } catch (e: Throwable) {
                        failure.compareAndSet(null, e)
                    }
                }
            }
            executor.shutdown()
            while (!executor.awaitTermination(1, TimeUnit.SECONDS)) {
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("Download interrupted")
                }
            }
            val failed = failure.get()
            if (failed != null) {
                if (failed is Exception) throw failed
                throw IOException(failed.message ?: failed.javaClass.simpleName, failed)
            }
            if (completedBytes.get() != total) {
                throw IOException("Incomplete range download: ${completedBytes.get()}/$total")
            }
            return result
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Download interrupted", e)
        } finally {
            executor.shutdownNow()
            for (client in workers) {
                client.dispatcher.executorService.shutdown()
                client.connectionPool.evictAll()
            }
        }
    }

    private fun fetchRangeChunk(
        client: OkHttpClient,
        source: RangeSource,
        offset: Long,
        end: Long,
        expectedLength: Int
    ): ByteArray {
        var lastError: Exception? = null
        for (attempt in 1..2) {
            try {
                val requestBuilder = Request.Builder()
                    .url(source.url)
                    .header("User-Agent", USER_AGENT)
                    .header("Range", "bytes=$offset-$end")
                source.etag?.let { requestBuilder.header("If-Match", it) }
                client.newCall(requestBuilder.build()).execute().use { response ->
                    if (response.code != 206) {
                        throw IOException(
                            Localization.format("error.http", "code" to response.code.toString())
                        )
                    }
                    val contentRange = response.header("Content-Range")?.trim()
                    val match = contentRangePattern.matchEntire(contentRange.orEmpty())
                    if (match == null ||
                        match.groupValues[1].toLongOrNull() != offset ||
                        match.groupValues[2].toLongOrNull() != end ||
                        match.groupValues[3].toLongOrNull() != source.totalBytes
                    ) {
                        throw IOException("Unexpected Content-Range: $contentRange")
                    }
                    val responseEtag = response.header("ETag")
                    if (source.etag != null && responseEtag != null && responseEtag != source.etag) {
                        throw IOException("MCSR Ranked changed while downloading")
                    }
                    val body = response.body?.bytes()
                        ?: throw IOException(
                            Localization.format("error.emptyResponse", "url" to source.url)
                        )
                    if (body.size != expectedLength) {
                        throw IOException(
                            "Expected $expectedLength bytes for range $offset-$end, got ${body.size}"
                        )
                    }
                    return body
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Chunk download failed")
    }

    /** Used by the self-update check, which must never block startup for long. */
    fun fetchTextQuick(url: String): String? {
        return try {
            fetch(listOf(url), updateClients).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetch(
        urls: List<String>,
        httpClients: List<OkHttpClient>
    ): ByteArray {
        var lastError: Exception? = null

        for (url in urls) {
            for (httpClient in httpClients) {
                for (attempt in 1..2) {
                    try {
                        val requestBuilder = Request.Builder()
                            .url(url)
                            .header("User-Agent", USER_AGENT)
                        if (giteeToken != null && isGiteeContentsApiUrl(url)) {
                            requestBuilder.header("Authorization", "Bearer $giteeToken")
                        }
                        val request = requestBuilder.build()

                        httpClient.newCall(request).execute().use { response ->
                            if (!response.isSuccessful) {
                                val reason = if (isGiteeContentsApiUrl(url) &&
                                    (response.code == 403 || response.code == 429)
                                ) {
                                    Localization.format(
                                        "error.giteeRateLimit",
                                        "code" to response.code.toString()
                                    )
                                } else {
                                    Localization.format("error.http", "code" to response.code.toString())
                                }
                                throw IOException(reason)
                            }
                            val body = response.body ?: throw IOException(
                                Localization.format("error.emptyResponse", "url" to url)
                            )
                            return decodeGiteeContents(url, body.bytes())
                        }
                    } catch (e: Exception) {
                        lastError = e
                    }
                }
            }
        }

        val detail = lastError?.message?.takeIf { it.isNotBlank() }
        val message = if (detail == null) {
            Localization.text("error.download.unavailable")
        } else {
            Localization.format("error.download.unavailableDetail", "detail" to detail)
        }
        throw IOException(message, lastError)
    }

    private fun isGiteeContentsApiUrl(url: String): Boolean =
        url.startsWith("https://gitee.com/api/v5/repos/") && url.contains("/contents/")

    /**
     * Gitee's contents API returns the file as base64 JSON. This fallback is
     * served from gitee.com (not the separately blocked raw CDN host).
     */
    private fun decodeGiteeContents(url: String, bytes: ByteArray): ByteArray {
        if (!isGiteeContentsApiUrl(url)) return bytes

        val response = try {
            json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        } catch (e: Exception) {
            throw IOException(Localization.text("error.gitee.invalidResponse"), e)
        }

        val encoding = response["encoding"]?.jsonPrimitive?.contentOrNull
        if (encoding != null && encoding != "base64") {
            throw IOException(
                Localization.format("error.gitee.unexpectedEncoding", "encoding" to encoding)
            )
        }
        val content = response["content"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException(Localization.text("error.gitee.missingContent"))
        if (content.isEmpty()) {
            throw IOException(Localization.text("error.gitee.emptyContent"))
        }

        val decoded = try {
            Base64.getMimeDecoder().decode(content)
        } catch (e: IllegalArgumentException) {
            throw IOException(Localization.text("error.gitee.invalidBase64"), e)
        }
        val expectedSize = response["size"]?.jsonPrimitive?.longOrNull
        if (expectedSize != null && decoded.size.toLong() != expectedSize) {
            throw IOException(
                Localization.format(
                    "error.gitee.sizeMismatch",
                    "expected" to expectedSize.toString(),
                    "actual" to decoded.size.toString()
                )
            )
        }
        return decoded
    }
}
