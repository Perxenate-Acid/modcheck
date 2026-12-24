package com.pistacium.modcheck.util

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * Source URL handling for this local build.
 *
 * GitHub-hosted mod downloads are redirected to the public Gitee mirrors, and
 * Modrinth's CDN is accessed through a stable global domain with fallbacks.
 * When a system proxy is detected, the original GitHub/Modrinth URL is tried
 * first and the mirrors are only fallbacks.
 */
object SourceUrls {
    const val GITEE_OWNER = "Perxenate_Acid"

    private const val GITEE_BASE = "https://gitee.com/$GITEE_OWNER"

    private const val GITEE_META_RAW = "$GITEE_BASE/mcsr-meta/raw/schema-7/mods.json"

    val metadataUrls: List<String> = listOfNotNull(
        GITEE_META_RAW,
        "https://meta.mc.sr/schema-7/mods.json",
        giteeContentsApiUrl(GITEE_META_RAW)
    )

    private const val MODRINTH_PRIMARY = "cdn-raw.modrinth.com"
    private const val MODRINTH_CDN = "cdn.modrinth.com"
    private const val MODRINTH_CN_FALLBACK = "cdn-alt.modrinth.com"
    private const val MODRINTH_MIRROR = "mod.mcimirror.top"

    private val GITHUB_REPOSITORY_MIRRORS = listOf(
        "https://github.com/Minecraft-Java-Edition-Speedrunning/legal-mods" to "$GITEE_BASE/legal-mods-mcsr",
        "https://github.com/tildejustin/mc_af-legal-mods" to "$GITEE_BASE/mc_af-legal-mods"
    )

    private val GITHUB_RAW_MIRRORS = listOf(
        "https://raw.githubusercontent.com/Minecraft-Java-Edition-Speedrunning/legal-mods/" to "$GITEE_BASE/legal-mods-mcsr/raw/",
        "https://raw.githubusercontent.com/tildejustin/mc_af-legal-mods/" to "$GITEE_BASE/mc_af-legal-mods/raw/"
    )

    fun rewriteDownloadUrl(url: String): String {
        var rewritten = url

        for ((github, gitee) in GITHUB_REPOSITORY_MIRRORS) {
            if (rewritten == github || rewritten.startsWith("$github/")) {
                rewritten = gitee + rewritten.removePrefix(github)
                break
            }
        }

        for ((githubRaw, giteeRaw) in GITHUB_RAW_MIRRORS) {
            if (rewritten.startsWith(githubRaw)) {
                rewritten = giteeRaw + rewritten.removePrefix(githubRaw)
                break
            }
        }

        for (host in listOf(MODRINTH_CDN, MODRINTH_CN_FALLBACK)) {
            val prefix = "https://$host/"
            if (rewritten.startsWith(prefix)) {
                rewritten = "https://$MODRINTH_PRIMARY/" + rewritten.removePrefix(prefix)
                break
            }
        }

        return encodeUrl(rewritten)
    }

    /** Initial URL stored in the mod list for a detected network route. */
    fun preferredDownloadUrl(
        url: String,
        preferOriginal: Boolean = SystemProxy.hasProxy
    ): String = if (preferOriginal) encodeUrl(url) else rewriteDownloadUrl(url)

    /** Candidate URLs for one download, ordered from preferred to fallback. */
    fun downloadUrlCandidates(
        url: String,
        preferOriginal: Boolean = SystemProxy.hasProxy
    ): List<String> {
        val candidates = LinkedHashSet<String>()

        if (preferOriginal) {
            val original = encodeUrl(url)
            candidates.add(original)

            val mirrored = rewriteDownloadUrl(url)
            candidates.add(mirrored)

            // With a proxy, official Modrinth hosts come before the mirror.
            val host = try {
                URI.create(original).host?.lowercase(Locale.ROOT)
            } catch (_: Exception) {
                null
            }
            val modrinthHosts = listOf(
                MODRINTH_CDN,
                MODRINTH_PRIMARY,
                MODRINTH_CN_FALLBACK,
                MODRINTH_MIRROR
            )
            if (host in modrinthHosts) {
                val suffix = original.removePrefix("https://$host/")
                for (fallbackHost in modrinthHosts) {
                    if (fallbackHost != host) {
                        candidates.add("https://$fallbackHost/$suffix")
                    }
                }
            }

            giteeContentsApiUrl(mirrored)?.let { candidates.add(it) }
            return candidates.toList()
        }

        val primary = rewriteDownloadUrl(url)
        candidates.add(primary)

        // Prefer the global CDN, then the China-friendly mirror, and finally
        // the ordinary CDN that may redirect Chinese users to cdn-alt.
        val modrinthHosts = listOf(MODRINTH_PRIMARY, MODRINTH_MIRROR, MODRINTH_CDN)
        for (host in modrinthHosts) {
            val prefix = "https://$host/"
            if (primary.startsWith(prefix)) {
                val suffix = primary.removePrefix(prefix)
                for (fallbackHost in modrinthHosts) {
                    if (fallbackHost != host) {
                        candidates.add("https://$fallbackHost/$suffix")
                    }
                }
                break
            }
        }

        // Without a proxy some networks reset raw.giteeusercontent.com.
        // Gitee's contents API is served from gitee.com itself, so it is a
        // no-proxy fallback (anonymous quota is limited, see Downloader).
        giteeContentsApiUrl(primary)?.let { candidates.add(it) }

        return candidates.toList()
    }

    /**
     * Mirror-only candidates for one file. Returns an empty list when the URL
     * has no known mirror route; callers must leave that file alone in that case.
     */
    fun mirrorDownloadCandidates(url: String): List<String> {
        val encoded = encodeUrl(url)
        val host = try {
            URI.create(encoded).host?.lowercase(Locale.ROOT)
        } catch (_: Exception) {
            null
        }
        val modrinthHosts = listOf(MODRINTH_CDN, MODRINTH_PRIMARY, MODRINTH_CN_FALLBACK)
        if (host in modrinthHosts) {
            val suffix = encoded.removePrefix("https://$host/")
            return listOf("https://$MODRINTH_MIRROR/$suffix")
        }
        val mirrored = rewriteDownloadUrl(encoded)
        if (mirrored == encoded) return emptyList()
        return listOfNotNull(mirrored, giteeContentsApiUrl(mirrored))
    }

    /**
     * Convert a Gitee raw URL into the same file via the Gitee contents API.
     *
     * Example:
     * https://gitee.com/owner/repo/raw/<ref>/<path>
     * -> https://gitee.com/api/v5/repos/owner/repo/contents/<path>?ref=<ref>
     */
    fun giteeContentsApiUrl(giteeRawUrl: String): String? {
        val uri = try {
            URI.create(encodeUrl(giteeRawUrl))
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host != "gitee.com" && host != "raw.giteeusercontent.com") return null

        val segments = uri.rawPath.split('/').filter { it.isNotEmpty() }
        if (segments.size < 5 || segments[2] != "raw") return null

        val owner = segments[0]
        val repo = segments[1]
        val ref = segments[3]
        val path = segments.drop(4).joinToString("/")
        return "https://gitee.com/api/v5/repos/$owner/$repo/contents/$path?ref=$ref"
    }

    /** The real file name, decoded from the URL path (or OptiFine's `f` query). */
    fun fileNameFromUrl(url: String): String {
        val uri = URI.create(encodeUrl(url))
        val host = uri.host?.lowercase(Locale.ROOT)

        if (host == "optifine.net" && uri.path == "/download") {
            val queryFile = uri.rawQuery
                ?.split('&')
                ?.firstOrNull { it.startsWith("f=") }
                ?.substringAfter('=')
            if (!queryFile.isNullOrEmpty()) {
                return percentDecode(queryFile)
            }
        }

        val lastSegment = uri.rawPath.substringAfterLast('/')
        return percentDecode(lastSegment)
    }

    private fun percentDecode(value: String): String =
        URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    private fun encodeUrl(url: String): String {
        val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~:/?#[]@!$&'()*+,;=%"
        val result = StringBuilder(url.length + 8)
        var index = 0

        while (index < url.length) {
            val codePoint = url.codePointAt(index)
            if (codePoint in 0x21..0x7E && allowed.indexOf(codePoint.toChar()) >= 0) {
                result.append(codePoint.toChar())
            } else {
                val bytes = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8)
                for (byte in bytes) {
                    val value = byte.toInt() and 0xFF
                    result.append('%')
                    result.append("0123456789ABCDEF"[value ushr 4])
                    result.append("0123456789ABCDEF"[value and 0x0F])
                }
            }
            index += Character.charCount(codePoint)
        }

        return result.toString()
    }
}
