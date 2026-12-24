package com.pistacium.modcheck.util

import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.Locale
import java.util.regex.Pattern

/**
 * Detect the proxy configured for the user's system. Java's built-in
 * `useSystemProxies` support on Windows mis-parses values such as
 * `http://127.0.0.1:10801`, so the Windows registry is read directly.
 */
object SystemProxy {
    data class Info(val type: Proxy.Type, val host: String, val port: Int) {
        fun toProxy(): Proxy = Proxy(type, InetSocketAddress(host, port))
    }

    val info: Info? by lazy { detect() }

    val hasProxy: Boolean get() = info != null
    val isDirectConnection: Boolean get() = info == null

    private fun detect(): Info? {
        for (name in listOf("HTTPS_PROXY", "https_proxy", "ALL_PROXY", "all_proxy", "HTTP_PROXY", "http_proxy")) {
            System.getenv(name)?.let { parseProxyValue(it) }?.let { return it }
        }

        parseJavaProperty("https")?.let { return it }
        parseJavaProperty("http")?.let { return it }

        if (System.getProperty("os.name", "").lowercase(Locale.ROOT).contains("win")) {
            if (readRegistryValue("ProxyEnable")?.let { parseDword(it) } == 1) {
                readRegistryValue("ProxyServer")
                    ?.substringAfter("REG_SZ", "")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { parseProxyValue(it) }
                    ?.let { return it }
            }
        }

        return null
    }

    private fun parseJavaProperty(scheme: String): Info? {
        val host = System.getProperty("$scheme.proxyHost")?.takeIf { it.isNotBlank() } ?: return null
        val port = System.getProperty("$scheme.proxyPort")?.toIntOrNull() ?: if (scheme == "https") 443 else 80
        return Info(Proxy.Type.HTTP, host, port)
    }

    private fun parseDword(value: String): Int? {
        val matcher = Pattern.compile("REG_DWORD\\s+0x([0-9a-fA-F]+)").matcher(value)
        return if (matcher.find()) matcher.group(1).toIntOrNull(16) else null
    }

    private fun parseProxyValue(value: String): Info? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null

        // Windows commonly uses "http=127.0.0.1:7890;https=127.0.0.1:7890".
        if (trimmed.contains('=')) {
            val entries = trimmed.split(';')
                .mapNotNull { entry ->
                    val index = entry.indexOf('=')
                    if (index <= 0) null else entry.substring(0, index).trim().lowercase(Locale.ROOT) to
                        entry.substring(index + 1).trim()
                }
                .toMap()
            val preferred = entries["https"] ?: entries["http"] ?: entries["socks"] ?: entries["socks5"]
            if (preferred != null) {
                val scheme = when {
                    entries.containsKey("https") -> "https"
                    entries.containsKey("http") -> "http"
                    entries.containsKey("socks5") -> "socks5"
                    else -> "socks"
                }
                return parseUri(preferred, scheme)
            }
        }

        return parseUri(trimmed, "http")
    }

    private fun parseUri(address: String, defaultScheme: String): Info? {
        val withScheme = if (address.contains("://")) address else "$defaultScheme://$address"
        return try {
            val uri = URI(withScheme)
            val host = uri.host ?: return null
            val type = if (uri.scheme?.lowercase(Locale.ROOT)?.startsWith("socks") == true) {
                Proxy.Type.SOCKS
            } else {
                Proxy.Type.HTTP
            }
            val defaultPort = if (type == Proxy.Type.SOCKS) 1080 else 80
            Info(type, host, if (uri.port > 0) uri.port else defaultPort)
        } catch (_: Exception) {
            null
        }
    }

    private fun readRegistryValue(name: String): String? {
        return try {
            val systemRoot = System.getenv("SystemRoot")
            val executable = if (systemRoot != null && File(systemRoot, "System32\\reg.exe").isFile) {
                File(systemRoot, "System32\\reg.exe").absolutePath
            } else {
                "reg"
            }
            val process = ProcessBuilder(
                executable,
                "query",
                "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Internet Settings",
                "/v",
                name
            ).redirectErrorStream(true).start()

            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.lineSequence().firstOrNull { it.contains(name) }
        } catch (_: Exception) {
            null
        }
    }
}
