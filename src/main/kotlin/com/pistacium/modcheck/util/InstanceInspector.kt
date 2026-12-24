package com.pistacium.modcheck.util

import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.zip.ZipError
import kotlin.io.use
import kotlin.io.path.readText

/**
 * Reads the selected instance's mod-loader configuration and scans its mods
 * folder for the Set Spawn mod and Fabric API.
 */
object InstanceInspector {
    enum class LoaderKind { FABRIC, OTHER, NONE, UNKNOWN }
    data class LoaderInfo(val kind: LoaderKind, val name: String? = null)

    enum class VersionRange { MODERN, LEGACY, UNKNOWN }
    enum class LoaderGuidance { OK, CHANGE_TO_FABRIC, INSTALL_FABRIC, USE_LEGACY_FABRIC, UNKNOWN }

    data class InstanceReport(
        val selectedPath: Path,
        val displayName: String,
        val gameVersion: String?,
        val versionRange: VersionRange,
        val loader: LoaderInfo,
        val hasSetSpawn: Boolean,
        val fabricApiJars: List<Path>,
        val rankedJars: List<Path> = emptyList()
    )

    private data class ModScan(
        val hasSetSpawn: Boolean,
        val fabricApiJars: List<Path>,
        val rankedJars: List<Path>
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val gameDirNames = setOf(".minecraft", "minecraft")
    private val releasePattern = Regex("^1\\.(\\d+)")
    private val snapshotPattern = Regex("^(\\d{2})w(\\d{2})")

    fun inspectAll(selectedPaths: List<Path>): List<InstanceReport> = selectedPaths.map(::inspect)

    fun inspect(selectedPath: Path): InstanceReport {
        val context = try {
            GameVersionDetector.resolveContext(selectedPath)
        } catch (_: Exception) {
            null
        }
        val gameVersion = try {
            GameVersionDetector.detect(selectedPath)
        } catch (_: Exception) {
            null
        }
        val loader = try {
            detectLoader(context)
        } catch (_: Exception) {
            LoaderInfo(LoaderKind.UNKNOWN)
        }

        var hasSetSpawn = false
        val fabricApiJars = ArrayList<Path>()
        val rankedJars = ArrayList<Path>()
        try {
            for (modsDir in modsDirs(selectedPath, context)) {
                val scan = scanMods(modsDir)
                hasSetSpawn = hasSetSpawn || scan.hasSetSpawn
                fabricApiJars.addAll(scan.fabricApiJars)
                rankedJars.addAll(scan.rankedJars)
            }
        } catch (_: Exception) {
            // Mod scanning is advisory and must not block the UI or downloads.
        }

        return InstanceReport(
            selectedPath = selectedPath,
            displayName = displayName(selectedPath),
            gameVersion = gameVersion,
            versionRange = classifyVersion(gameVersion),
            loader = loader,
            hasSetSpawn = hasSetSpawn,
            fabricApiJars = fabricApiJars.distinct().sortedBy { it.toString() },
            rankedJars = rankedJars.distinct().sortedBy { it.toString() }
        )
    }

    fun classifyVersion(version: String?): VersionRange {
        val text = version?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return VersionRange.UNKNOWN

        releasePattern.find(text)?.let { match ->
            val minor = match.groupValues[1].toIntOrNull() ?: return VersionRange.UNKNOWN
            return when {
                minor >= 14 -> VersionRange.MODERN
                minor in 3..13 -> VersionRange.LEGACY
                else -> VersionRange.UNKNOWN
            }
        }

        if (text.startsWith("2point0")) return VersionRange.LEGACY

        val snapshot = snapshotPattern.find(text) ?: return VersionRange.UNKNOWN
        val year = snapshot.groupValues[1].toIntOrNull() ?: return VersionRange.UNKNOWN
        val week = snapshot.groupValues[2].toIntOrNull() ?: return VersionRange.UNKNOWN
        return when {
            year > 18 || (year == 18 && week >= 43) -> VersionRange.MODERN
            year > 12 || (year == 12 && week >= 16) -> VersionRange.LEGACY
            else -> VersionRange.UNKNOWN
        }
    }

    fun loaderGuidance(report: InstanceReport): LoaderGuidance {
        return when (report.versionRange) {
            VersionRange.MODERN -> when (report.loader.kind) {
                LoaderKind.FABRIC -> LoaderGuidance.OK
                LoaderKind.OTHER -> LoaderGuidance.CHANGE_TO_FABRIC
                LoaderKind.NONE -> LoaderGuidance.INSTALL_FABRIC
                LoaderKind.UNKNOWN -> LoaderGuidance.UNKNOWN
            }
            VersionRange.LEGACY -> when (report.loader.kind) {
                LoaderKind.FABRIC -> LoaderGuidance.OK
                LoaderKind.OTHER, LoaderKind.NONE -> LoaderGuidance.USE_LEGACY_FABRIC
                LoaderKind.UNKNOWN -> LoaderGuidance.UNKNOWN
            }
            VersionRange.UNKNOWN -> LoaderGuidance.UNKNOWN
        }
    }

    private fun displayName(selectedPath: Path): String {
        val name = selectedPath.fileName?.toString()?.takeIf { it.isNotBlank() } ?: return selectedPath.toString()
        if (name.lowercase(Locale.ROOT) != "mods") return name

        val gameDir = selectedPath.parent ?: return name
        val instanceRoot = gameDir.parent?.takeIf {
            gameDir.fileName?.toString()?.lowercase(Locale.ROOT) in gameDirNames
        }
        return instanceRoot?.fileName?.toString() ?: gameDir.fileName?.toString() ?: name
    }

    private fun modsDirs(selectedPath: Path, context: GameVersionDetector.Context?): List<Path> {
        val dirs = linkedSetOf<Path>()
        context?.gameDir?.resolve("mods")?.takeIf { Files.isDirectory(it) }?.let(dirs::add)
        if (selectedPath.fileName?.toString()?.lowercase(Locale.ROOT) == "mods" && Files.isDirectory(selectedPath)) {
            dirs.add(selectedPath)
        }
        return dirs.toList()
    }

    private fun scanMods(modsDir: Path): ModScan {
        var hasSetSpawn = false
        val fabricApiJars = ArrayList<Path>()
        val rankedJars = ArrayList<Path>()

        try {
            Files.newDirectoryStream(modsDir).use { entries ->
                for (jar in entries) {
                    if (!Files.isRegularFile(jar)) continue
                    if (!jar.fileName.toString().lowercase(Locale.ROOT).endsWith(".jar")) continue

                    val mod = try {
                        ModCheckUtils.readFabricModJson(jar)
                    } catch (_: Exception) {
                        null
                    } catch (_: ZipError) {
                        null
                    } ?: continue

                    val id = mod.id.trim().lowercase(Locale.ROOT)
                    if (id == "setspawnmod" || id.startsWith("setspawnmod-")) {
                        hasSetSpawn = true
                    }
                    if (id == "fabric" || id == "fabric-api" ||
                        mod.name.trim().equals("Fabric API", ignoreCase = true)
                    ) {
                        fabricApiJars.add(jar)
                    }
                    if (id == "mcsrranked") {
                        rankedJars.add(jar)
                    }
                }
            }
        } catch (_: Exception) {
            // An unreadable mods folder should not break the rest of the UI.
        }

        return ModScan(hasSetSpawn, fabricApiJars, rankedJars)
    }

    private fun detectLoader(context: GameVersionDetector.Context?): LoaderInfo {
        if (context == null) return LoaderInfo(LoaderKind.UNKNOWN)
        detectFromMmcPack(context)?.let { return it }
        detectFromVanilla(context)?.let { return it }
        return LoaderInfo(LoaderKind.UNKNOWN)
    }

    private fun detectFromMmcPack(context: GameVersionDetector.Context): LoaderInfo? {
        val files = listOfNotNull(
            context.instanceRoot?.resolve("mmc-pack.json"),
            context.gameDir.resolve("mmc-pack.json")
        ).distinct().filter { Files.isRegularFile(it) }
        if (files.isEmpty()) return null

        var sawComponents = false
        var otherLoader: LoaderInfo? = null

        for (file in files) {
            val components = try {
                val root = json.parseToJsonElement(file.readText()).jsonObject
                root["components"]?.jsonArray ?: continue
            } catch (_: Exception) {
                continue
            }

            sawComponents = true
            for (component in components) {
                val uid = try {
                    component.jsonObject["uid"]?.jsonPrimitive?.contentOrNull
                } catch (_: Exception) {
                    null
                } ?: continue
                if (isFabricLoaderUid(uid)) {
                    return LoaderInfo(LoaderKind.FABRIC, "Fabric")
                }
                if (otherLoader == null && isOtherLoaderUid(uid)) {
                    otherLoader = otherLoaderInfo(uid)
                }
            }
        }

        return when {
            otherLoader != null -> otherLoader
            sawComponents -> LoaderInfo(LoaderKind.NONE)
            else -> LoaderInfo(LoaderKind.UNKNOWN)
        }
    }

    private fun isFabricLoaderUid(uid: String): Boolean {
        val normalized = uid.lowercase(Locale.ROOT)
        return normalized == "net.fabricmc.fabric-loader" ||
            (normalized.contains("fabric") && normalized.contains("loader"))
    }

    private fun isOtherLoaderUid(uid: String): Boolean {
        val normalized = uid.lowercase(Locale.ROOT)
        return normalized.contains("forge") ||
            normalized.contains("quilt") ||
            normalized.contains("liteloader")
    }

    private fun otherLoaderInfo(uid: String): LoaderInfo {
        val normalized = uid.lowercase(Locale.ROOT)
        return when {
            normalized.contains("neoforge") || normalized.contains("neoforged") ->
                LoaderInfo(LoaderKind.OTHER, "NeoForge")
            normalized.contains("forge") -> LoaderInfo(LoaderKind.OTHER, "Forge")
            normalized.contains("quilt") -> LoaderInfo(LoaderKind.OTHER, "Quilt")
            normalized.contains("liteloader") -> LoaderInfo(LoaderKind.OTHER, "LiteLoader")
            else -> LoaderInfo(LoaderKind.OTHER, "another mod loader")
        }
    }

    private fun detectFromVanilla(context: GameVersionDetector.Context): LoaderInfo? {
        val gameDir = context.gameDir
        val profilesFile = gameDir.resolve("launcher_profiles.json")

        if (Files.isRegularFile(profilesFile)) {
            val versionId = selectedProfileVersionId(gameDir, profilesFile)
            if (versionId != null) {
                detectLoaderFromVersionJson(gameDir, versionId)?.let { return it }
            }
        }

        val versionDir = singleInstalledVersionDir(gameDir) ?: return null
        val versionId = versionDir.fileName?.toString() ?: return null
        return detectLoaderFromVersionJson(gameDir, versionId)
    }

    private fun selectedProfileVersionId(gameDir: Path, profilesFile: Path): String? {
        return try {
            val profiles = json.parseToJsonElement(profilesFile.readText())
                .jsonObject["profiles"]?.jsonObject ?: return null

            var bestVersionId: String? = null
            var bestLastUsed: String? = null
            for ((_, value) in profiles) {
                val profile = value.jsonObject
                val rawVersionId = profile["lastVersionId"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: continue
                val lastUsed = profile["lastUsed"]?.jsonPrimitive?.contentOrNull ?: ""
                if (bestVersionId == null || lastUsed > (bestLastUsed ?: "")) {
                    bestVersionId = resolveLatestVersionId(gameDir, rawVersionId) ?: rawVersionId
                    bestLastUsed = lastUsed
                }
            }
            bestVersionId
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveLatestVersionId(gameDir: Path, rawVersionId: String): String? {
        if (rawVersionId != "latest-release" && rawVersionId != "latest-snapshot") {
            return rawVersionId
        }
        val manifest = gameDir.resolve("version_manifest.json")
        if (!Files.isRegularFile(manifest)) return null
        return try {
            val latest = json.parseToJsonElement(manifest.readText()).jsonObject["latest"]?.jsonObject
                ?: return null
            val key = if (rawVersionId == "latest-release") "release" else "snapshot"
            latest[key]?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) {
            null
        }
    }

    private fun detectLoaderFromVersionJson(gameDir: Path, versionId: String): LoaderInfo? {
        val versionFile = gameDir.resolve("versions").resolve(versionId).resolve("$versionId.json")
        if (!Files.isRegularFile(versionFile)) {
            return loaderHintFromVersionId(versionId)
        }

        val root = try {
            json.parseToJsonElement(versionFile.readText()).jsonObject
        } catch (_: Exception) {
            return loaderHintFromVersionId(versionId)
        }

        var hasFabric = false
        var otherLoader: LoaderInfo? = null

        val libraries = try {
            root["libraries"]?.jsonArray
        } catch (_: Exception) {
            null
        }
        if (libraries != null) {
            for (library in libraries) {
                val name = try {
                    library.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                } catch (_: Exception) {
                    null
                } ?: continue
                val parts = name.split(":")
                val group = parts.getOrNull(0)?.lowercase(Locale.ROOT) ?: ""
                val artifact = parts.getOrNull(1)?.lowercase(Locale.ROOT) ?: ""

                if (group == "net.fabricmc" && artifact == "fabric-loader" ||
                    artifact.contains("fabric-loader")
                ) {
                    hasFabric = true
                } else if (group == "org.quiltmc" || artifact.contains("quilt-loader")) {
                    if (otherLoader == null) otherLoader = LoaderInfo(LoaderKind.OTHER, "Quilt")
                } else if (group == "net.minecraftforge" || group == "net.neoforged" ||
                    artifact.contains("forge")
                ) {
                    if (otherLoader == null) {
                        otherLoader = LoaderInfo(
                            LoaderKind.OTHER,
                            if (group.contains("neoforged") || artifact.contains("neoforge")) "NeoForge" else "Forge"
                        )
                    }
                } else if (group == "com.mumfrey" || artifact.contains("liteloader")) {
                    if (otherLoader == null) otherLoader = LoaderInfo(LoaderKind.OTHER, "LiteLoader")
                }
            }
        }

        if (hasFabric) return LoaderInfo(LoaderKind.FABRIC, "Fabric")
        if (otherLoader != null) return otherLoader

        val idHint = loaderHintFromVersionId(versionId)
            ?: loaderHintFromVersionId(root["id"]?.jsonPrimitive?.contentOrNull)
        if (idHint != null) return idHint

        return LoaderInfo(LoaderKind.NONE)
    }

    private fun singleInstalledVersionDir(gameDir: Path): Path? {
        val versionsDir = gameDir.resolve("versions")
        if (!Files.isDirectory(versionsDir)) return null
        return try {
            Files.newDirectoryStream(versionsDir).use { entries ->
                entries.filter { dir ->
                    Files.isDirectory(dir) && Files.isRegularFile(dir.resolve("${dir.fileName}.json"))
                }.singleOrNull()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun loaderHintFromVersionId(versionId: String?): LoaderInfo? {
        val id = versionId?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        return when {
            id.contains("fabric") -> LoaderInfo(LoaderKind.FABRIC, "Fabric")
            id.contains("neoforge") -> LoaderInfo(LoaderKind.OTHER, "NeoForge")
            id.contains("forge") -> LoaderInfo(LoaderKind.OTHER, "Forge")
            id.contains("quilt") -> LoaderInfo(LoaderKind.OTHER, "Quilt")
            id.contains("liteloader") -> LoaderInfo(LoaderKind.OTHER, "LiteLoader")
            else -> null
        }
    }
}
