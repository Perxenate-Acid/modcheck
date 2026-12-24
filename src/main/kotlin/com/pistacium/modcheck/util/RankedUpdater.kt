package com.pistacium.modcheck.util

import com.pistacium.modcheck.FabricModJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import kotlin.io.path.extension

/** Shared MCSR Ranked lookup and download logic for the CLI and the GUI. */
object RankedUpdater {
    private const val API_URL = "https://api.modrinth.com/v2/project/mcsr-ranked/version"
    private const val MOD_ID = "mcsrranked"

    data class Release(
        val version: String,
        val url: String,
        val filename: String
    )

    data class Installed(
        val jar: Path,
        val mod: FabricModJson
    )

    fun fetchRelease(): Release {
        val body = Downloader.fetchText(listOf(API_URL))
        val first = ModCheckUtils.json.parseToJsonElement(body)
            .jsonArray.firstOrNull()?.jsonObject
            ?: throw IllegalStateException(Localization.text("cli.error.rankedResponse"))
        val version = first["version_number"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException(Localization.text("cli.error.rankedResponse"))
        val file = first["files"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: throw IllegalStateException(Localization.text("cli.error.rankedResponse"))
        val url = file["url"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException(Localization.text("cli.error.rankedResponse"))
        val filename = file["filename"]?.jsonPrimitive?.contentOrNull
            ?: throw IllegalStateException(Localization.text("cli.error.rankedResponse"))
        return Release(version, url, filename)
    }

    fun findInstalled(modsDir: Path): Installed? {
        if (!Files.isDirectory(modsDir)) return null
        Files.newDirectoryStream(modsDir).use { entries ->
            for (jar in entries.sortedBy { it.fileName.toString() }) {
                if (!Files.isRegularFile(jar) || jar.extension != "jar") continue
                val mod = try {
                    ModCheckUtils.readFabricModJson(jar)
                } catch (_: Exception) {
                    null
                } ?: continue
                if (mod.id.trim().equals(MOD_ID, ignoreCase = true)) {
                    return Installed(jar, mod)
                }
            }
        }
        return null
    }

    /** Downloads the release through the regular Modrinth route, using Range chunks for large files. */
    fun download(release: Release, onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }): ByteArray {
        val preferredUrl = SourceUrls.preferredDownloadUrl(release.url)
        return Downloader.fetchBytesRanged(
            SourceUrls.downloadUrlCandidates(preferredUrl),
            onProgress
        )
    }

    /**
     * Writes the completed download to a temporary file in the same folder and
     * moves it into place. A failed write therefore leaves any existing jar
     * untouched. Deleting a differently named old jar is the caller's job.
     */
    fun write(modsDir: Path, release: Release, bytes: ByteArray): Path {
        val targetName = try {
            Paths.get(release.filename).fileName?.toString()
        } catch (_: Exception) {
            null
        }?.takeIf { it.isNotBlank() } ?: SourceUrls.fileNameFromUrl(release.url)
        val target = modsDir.resolve(targetName)
        val temp = Files.createTempFile(modsDir, ".modcheck-ranked-", ".part")
        try {
            Files.write(temp, bytes)
            try {
                Files.move(
                    temp,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        return target
    }
}
