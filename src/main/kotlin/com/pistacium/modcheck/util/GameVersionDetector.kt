package com.pistacium.modcheck.util

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.io.path.*

/**
 * Best-effort game version detection for the instance paths supported by the
 * GUI. Prism/MultiMC metadata is authoritative; vanilla launcher detection
 * falls back to the most recently used profile (resolving inherited versions
 * such as Fabric/Forge profiles) and finally a single installed version.
 */
object GameVersionDetector {
    private val json = Json { ignoreUnknownKeys = true }
    private val gameDirNames = setOf(".minecraft", "minecraft")
    private val legacyVersionKeys = listOf("IntendedVersion", "MinecraftVersion", "IntendedJarVersion")

    fun detect(selectedPath: Path): String? {
        val context = resolveContext(selectedPath) ?: return null
        detectFromMmcPack(context)?.let { return it }
        detectFromInstanceCfg(context)?.let { return it }
        detectFromLauncherProfiles(context.gameDir)?.let { return it }
        detectFromVersionsFolder(context.gameDir)?.let { return it }
        return null
    }

    data class Context(val instanceRoot: Path?, val gameDir: Path)
    private data class LatestVersions(val release: String?, val snapshot: String?)

    fun resolveContext(selectedPath: Path): Context? {
        if (!Files.exists(selectedPath)) return null

        val lowerName = selectedPath.fileName?.toString()?.lowercase(Locale.ROOT)
        if (lowerName == "mods") {
            val gameDir = selectedPath.parent
            if (gameDir != null) {
                val parentName = gameDir.fileName?.toString()?.lowercase(Locale.ROOT)
                if (parentName in gameDirNames) {
                    return Context(gameDir.parent, gameDir)
                }
            }
        }

        if (!Files.isDirectory(selectedPath)) return null

        val dotMinecraft = selectedPath.resolve(".minecraft")
        if (Files.isDirectory(dotMinecraft)) {
            return Context(selectedPath, dotMinecraft)
        }

        val minecraft = selectedPath.resolve("minecraft")
        if (Files.isDirectory(minecraft)) {
            return Context(selectedPath, minecraft)
        }

        if (lowerName in gameDirNames) {
            return Context(selectedPath.parent, selectedPath)
        }

        if (Files.isRegularFile(selectedPath.resolve("mmc-pack.json")) ||
            Files.isRegularFile(selectedPath.resolve("instance.cfg"))
        ) {
            val gameDir = dotMinecraft.takeIf { Files.isDirectory(it) } ?: selectedPath
            return Context(selectedPath, gameDir)
        }

        return Context(selectedPath.parent, selectedPath)
    }

    private fun detectFromMmcPack(context: Context): String? {
        val files = listOfNotNull(
            context.instanceRoot?.resolve("mmc-pack.json"),
            context.gameDir.resolve("mmc-pack.json")
        ).distinct()

        for (file in files) {
            if (!Files.isRegularFile(file)) continue
            try {
                val components = json.parseToJsonElement(file.readText())
                    .jsonObject["components"]
                    ?.jsonArray
                    ?: continue
                for (component in components) {
                    val obj = component.jsonObject
                    if (obj["uid"]?.jsonPrimitive?.contentOrNull == "net.minecraft") {
                        val version = obj["version"]?.jsonPrimitive?.contentOrNull?.trim()
                        if (!version.isNullOrEmpty()) return version
                    }
                }
            } catch (_: Exception) {
                // Ignore malformed instance metadata and try the next source.
            }
        }
        return null
    }

    private fun detectFromInstanceCfg(context: Context): String? {
        val files = listOfNotNull(
            context.instanceRoot?.resolve("instance.cfg"),
            context.gameDir.resolve("instance.cfg")
        ).distinct()

        for (file in files) {
            if (!Files.isRegularFile(file)) continue
            try {
                val settings = HashMap<String, String>()
                for (line in file.readLines()) {
                    val trimmed = line.trim()
                    if (trimmed.startsWith("#") || trimmed.startsWith(";") || !trimmed.contains('=')) continue
                    val key = trimmed.substringBefore('=').trim()
                    val value = trimmed.substringAfter('=').trim().trim('"')
                    if (value.isNotEmpty()) settings[key] = value
                }
                for (key in legacyVersionKeys) {
                    settings[key]?.takeIf { it.isNotEmpty() }?.let { return it }
                }
            } catch (_: Exception) {
                // Ignore malformed legacy instance metadata.
            }
        }
        return null
    }

    private fun detectFromLauncherProfiles(gameDir: Path): String? {
        val profilesFile = gameDir.resolve("launcher_profiles.json")
        if (!Files.isRegularFile(profilesFile)) return null

        return try {
            val latest = readLatestVersions(gameDir)
            val profiles = json.parseToJsonElement(profilesFile.readText())
                .jsonObject["profiles"]
                ?.jsonObject
                ?: return null

            val candidates = ArrayList<Pair<String, String>>()
            for ((_, value) in profiles) {
                val profile = value.jsonObject
                val rawVersion = profile["lastVersionId"]?.jsonPrimitive?.contentOrNull ?: continue
                val versionId = when (rawVersion) {
                    "latest-release" -> latest.release
                    "latest-snapshot" -> latest.snapshot
                    else -> rawVersion
                } ?: continue
                val baseVersion = resolveBaseVersion(gameDir, versionId)?: continue
                val lastUsed = profile["lastUsed"]?.jsonPrimitive?.contentOrNull ?: ""
                candidates.add(baseVersion to lastUsed)
            }

            if (candidates.isEmpty()) return null
            val distinct = candidates.map { it.first }.distinct()
            if (distinct.size == 1) return distinct.single()
            candidates.filter { it.second.isNotBlank() }
                .maxByOrNull { it.second }
                ?.first
        } catch (_: Exception) {
            null
        }
    }

    private fun detectFromVersionsFolder(gameDir: Path): String? {
        val versionsDir = gameDir.resolve("versions")
        if (!Files.isDirectory(versionsDir)) return null

        return try {
            val baseVersions = versionsDir.listDirectoryEntries()
                .filter { dir ->
                    dir.isDirectory() && Files.isRegularFile(dir.resolve("${dir.fileName}.json"))
                }
                .mapNotNull { dir ->
                    resolveBaseVersion(gameDir, dir.fileName.toString())
                }
                .distinct()
            baseVersions.singleOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun readLatestVersions(gameDir: Path): LatestVersions {
        val manifestFile = gameDir.resolve("version_manifest.json")
        if (!Files.isRegularFile(manifestFile)) return LatestVersions(null, null)
        return try {
            val latest = json.parseToJsonElement(manifestFile.readText())
                .jsonObject["latest"]
                ?.jsonObject
            LatestVersions(
                latest?.get("release")?.jsonPrimitive?.contentOrNull,
                latest?.get("snapshot")?.jsonPrimitive?.contentOrNull
            )
        } catch (_: Exception) {
            LatestVersions(null, null)
        }
    }

    private fun resolveBaseVersion(gameDir: Path, versionId: String): String? {
        var current = versionId
        repeat(8) {
            val versionJson = gameDir
                .resolve("versions")
                .resolve(current)
                .resolve("$current.json")
            if (!Files.isRegularFile(versionJson)) return current
            val inherited = try {
                json.parseToJsonElement(versionJson.readText())
                    .jsonObject["inheritsFrom"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
            current = inherited ?: return current
        }
        return current
    }
}
