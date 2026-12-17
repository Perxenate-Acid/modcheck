package com.pistacium.modcheck.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * In some networks the DNS entry for Gitee's raw-file CDN
 * (raw.giteeusercontent.com) is poisoned or intermittently fails. Resolve
 * those hosts with AliDNS over HTTPS instead. Other hosts keep using the
 * system resolver, with DoH as a fallback if system resolution throws.
 */
object ReliableDns : Dns {
    private val dohPreferredHosts = setOf("raw.giteeusercontent.com")
    private val cache = ConcurrentHashMap<String, List<InetAddress>>()
    private val json = Json { ignoreUnknownKeys = true }

    private val dohClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    override fun lookup(hostname: String): List<InetAddress> {
        cache[hostname]?.let { return it }
        val resolved = resolve(hostname)
        cache[hostname] = resolved
        return resolved
    }

    private fun resolve(hostname: String): List<InetAddress> {
        if (hostname in dohPreferredHosts) {
            val dohAddresses = resolveWithDoh(hostname)
            if (!dohAddresses.isNullOrEmpty()) {
                return dohAddresses
            }
        }

        return try {
            Dns.SYSTEM.lookup(hostname)
        } catch (e: Exception) {
            val dohAddresses = resolveWithDoh(hostname)
            if (!dohAddresses.isNullOrEmpty()) {
                dohAddresses
            } else {
                throw e
            }
        }
    }

    private fun resolveWithDoh(hostname: String): List<InetAddress>? {
        return try {
            val encodedHost = URLEncoder.encode(hostname, "UTF-8")
            val url = "https://dns.alidns.com/resolve?name=$encodedHost&type=A"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .build()

            dohClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val answers = json.parseToJsonElement(body)
                    .jsonObject["Answer"]
                    ?.jsonArray
                    ?: return emptyList()

                answers.mapNotNull { element ->
                    val answer = element.jsonObject
                    if (answer["type"]?.jsonPrimitive?.intOrNull != 1) {
                        return@mapNotNull null
                    }
                    val data = answer["data"]?.jsonPrimitive?.contentOrNull
                        ?: return@mapNotNull null
                    try {
                        InetAddress.getByName(data)
                    } catch (_: Exception) {
                        null
                    }
                }.distinct()
            }
        } catch (_: Exception) {
            null
        }
    }
}
