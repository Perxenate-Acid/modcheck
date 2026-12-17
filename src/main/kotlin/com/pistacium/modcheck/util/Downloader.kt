package com.pistacium.modcheck.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Proxy
import java.util.Base64
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit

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
    private val clients: List<OkHttpClient> = buildClientList(::downloadClientBuilder)
    private val updateClients: List<OkHttpClient> = buildClientList(::updateClientBuilder)

    private fun buildClientList(builderFactory: () -> OkHttpClient.Builder): List<OkHttpClient> {
        val result = ArrayList<OkHttpClient>()
        SystemProxy.info?.let {
            result.add(builderFactory().proxy(it.toProxy()).build())
        }
        result.add(builderFactory().proxy(Proxy.NO_PROXY).build())
        return result
    }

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
