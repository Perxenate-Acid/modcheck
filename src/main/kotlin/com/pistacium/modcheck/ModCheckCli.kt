package com.pistacium.modcheck

import com.pistacium.modcheck.util.Downloader
import com.pistacium.modcheck.util.GameVersionDetector
import com.pistacium.modcheck.util.Localization
import com.pistacium.modcheck.util.ModCheckUtils
import com.pistacium.modcheck.util.SourceUrls
import kotlinx.serialization.json.*
import java.io.PrintStream
import java.nio.file.*
import kotlin.io.path.extension

object ModCheckCli {
    private const val RANKED_API = "https://api.modrinth.com/v2/project/mcsr-ranked/version"
    private val ssgInstanceName = Regex("(?i)(?<![a-z])(?:ssg|set.?seed)(?![a-z])")
    private val rankedInstanceName = Regex("(?i)(?<![a-z])ranked(?![a-z])")

    private data class RankedRelease(
        val version: String,
        val url: String,
        val filename: String
    )

    fun run(args: Array<String>): Int {
        return try {
            runInternal(args)
        } catch (e: Throwable) {
            System.err.println(
                Localization.format(
                    "cli.error.unexpected",
                    "detail" to detail(e)
                )
            )
            1
        }
    }

    private fun runInternal(args: Array<String>): Int {
        val os = ModCheckUtils.currentOS()
        val userHome = System.getProperty("user.home")
        var category: String? = null
        var accessibility = false
        var ranked: Boolean? = null
        var version: String? = null
        var path: String? = System.getenv("INST_DIR")
        var function: String? = null

        var i = 0
        while (i < args.size) {
            val rawArg = args[i]
            when (rawArg.lowercase()) {
                "help", "-h", "--help" -> {
                    printHelp(System.out)
                    return 0
                }
                "version", "-v" -> {
                    println(
                        Localization.format(
                            "cli.version",
                            "version" to ModCheck.applicationVersion
                        )
                    )
                    return 0
                }
                "--category" -> {
                    val value = args.getOrNull(i + 1)
                    if (value == null) {
                        System.err.println(
                            Localization.format(
                                "cli.error.missingOptionValue",
                                "option" to rawArg
                            )
                        )
                        return 1
                    }
                    i++
                    val normalized = value.lowercase()
                    if (normalized != "rsg" && normalized != "ssg") {
                        System.err.println(
                            Localization.format(
                                "cli.error.invalidCategory",
                                "category" to value
                            )
                        )
                        return 1
                    }
                    category = normalized
                }
                "--accessibility" -> accessibility = true
                "--ranked" -> ranked = true
                "--version" -> {
                    val value = args.getOrNull(i + 1)
                    if (value == null) {
                        System.err.println(
                            Localization.format(
                                "cli.error.missingOptionValue",
                                "option" to rawArg
                            )
                        )
                        return 1
                    }
                    version = value
                    i++
                }
                "--path" -> {
                    val value = args.getOrNull(i + 1)
                    if (value == null) {
                        System.err.println(
                            Localization.format(
                                "cli.error.missingOptionValue",
                                "option" to rawArg
                            )
                        )
                        return 1
                    }
                    path = value
                    i++
                }
                "--instance" -> {
                    val instanceName = args.getOrNull(i + 1)
                    if (instanceName == null) {
                        System.err.println(
                            Localization.format(
                                "cli.error.missingOptionValue",
                                "option" to rawArg
                            )
                        )
                        return 1
                    }
                    i++
                    path = when (os) {
                        "windows" -> {
                            System.err.println(Localization.text("cli.error.instanceWindows"))
                            return 1
                        }
                        "linux" -> "$userHome/.local/share/PrismLauncher/instances/$instanceName"
                        "osx" -> "$userHome/Library/Application Support/PrismLauncher/instances/$instanceName"
                        else -> {
                            System.err.println(
                                Localization.format(
                                    "cli.error.unknownOs",
                                    "os" to os
                                )
                            )
                            return 1
                        }
                    }
                }
                "download", "update", "debug" -> {
                    if (function != null) {
                        System.err.println(
                            Localization.format(
                                "cli.error.multipleActions",
                                "argument" to rawArg
                            )
                        )
                        return 1
                    }
                    function = rawArg.lowercase()
                }
                else -> {
                    System.err.println(
                        Localization.format(
                            "cli.error.invalidArgument",
                            "argument" to rawArg
                        )
                    )
                    return 1
                }
            }
            i++
        }

        val action = function
        if (action == null) {
            printHelp(System.err)
            return 1
        }
        if (path.isNullOrBlank()) {
            System.err.println(Localization.text("cli.error.missingPath"))
            printHelp(System.err)
            return 1
        }

        val basePath = Paths.get(path)
        val modsDir = resolveModsDir(basePath)
        if (modsDir == null) {
            System.err.println(
                Localization.format(
                    "cli.error.noModsDirectory",
                    "path" to path
                )
            )
            return 1
        }

        val selectedVersion = version ?: try {
            GameVersionDetector.detect(basePath)
        } catch (_: Exception) {
            null
        } ?: "1.16.1"

        val mods = try {
            ModCheck.loadMods()
        } catch (e: Exception) {
            System.err.println(
                Localization.format(
                    "cli.error.fetchMeta",
                    "detail" to detail(e)
                )
            )
            return 1
        }

        val selectedCategory = category ?: run {
            val instanceName = System.getenv("INST_NAME")
            if (instanceName != null && ssgInstanceName.containsMatchIn(instanceName)) {
                "ssg"
            } else {
                val ssgMod = findSsgMod(modsDir, mods)
                if (ssgMod != null) {
                    println(
                        Localization.format(
                            "cli.category.foundSsg",
                            "modName" to ssgMod.name
                        )
                    )
                    "ssg"
                } else {
                    println(Localization.text("cli.category.noSsg"))
                    "rsg"
                }
            }
        }

        val rankedEnabled = ranked ?: run {
            val instanceName = System.getenv("INST_NAME")
            if (instanceName != null && rankedInstanceName.containsMatchIn(instanceName)) {
                true
            } else {
                val rankedMod = findRankedMod(modsDir)
                if (rankedMod != null) {
                    println(Localization.text("cli.ranked.found"))
                    true
                } else {
                    println(Localization.text("cli.ranked.notFound"))
                    false
                }
            }
        }

        println(Localization.text("cli.options.header"))
        println(
            Localization.format(
                "cli.options.category",
                "category" to Localization.text(
                    if (selectedCategory == "ssg") "cli.category.ssg" else "cli.category.rsg"
                )
            )
        )
        println(
            Localization.format(
                "cli.options.os",
                "os" to displayOs(os)
            )
        )
        println(
            Localization.format(
                "cli.options.accessibility",
                "value" to yesNo(accessibility)
            )
        )
        println(
            Localization.format(
                "cli.options.ranked",
                "value" to yesNo(rankedEnabled)
            )
        )
        println(
            Localization.format(
                "cli.options.version",
                "version" to selectedVersion
            )
        )
        println(
            Localization.format(
                "cli.options.modFolder",
                "path" to modsDir.toString()
            )
        )

        if (action == "debug") return 0

        if (rankedEnabled && selectedVersion == "1.16.1") {
            syncRanked(modsDir, action)
        }

        return when (action) {
            "download" -> downloadMods(modsDir, selectedVersion, selectedCategory, accessibility, os, mods)
            "update" -> updateMods(modsDir, selectedVersion, mods)
            else -> 1
        }
    }

    private fun resolveModsDir(basePath: Path): Path? {
        val mcPath = basePath.resolve("minecraft")
        val dotMcPath = basePath.resolve(".minecraft")
        return when {
            Files.isDirectory(mcPath) && Files.isDirectory(mcPath.resolve("mods")) ->
                mcPath.resolve("mods")
            Files.isDirectory(dotMcPath) && Files.isDirectory(dotMcPath.resolve("mods")) ->
                dotMcPath.resolve("mods")
            Files.isDirectory(basePath.resolve("mods")) -> basePath.resolve("mods")
            Files.isDirectory(basePath) && basePath.endsWith("mods") -> basePath
            else -> null
        }
    }

    private fun downloadMods(
        modsDir: Path,
        minecraftVersion: String,
        category: String,
        accessibility: Boolean,
        os: String,
        mods: List<Meta.Mod>
    ): Int {
        val selectedMods = mods.filter { mod ->
            val modVersion = mod.getModVersion(minecraftVersion) ?: return@filter false
            if (
                mod.modid == "sodium" &&
                os == "osx" &&
                mods.any { it.modid == "sodiummac" && it.getModVersion(minecraftVersion) != null }
            ) return@filter false
            if (mod.obsolete || modVersion.obsolete) return@filter false
            if (!mod.recommended || !modVersion.recommended) return@filter false
            for (trait in mod.traits) {
                if (trait == "ssg-only" && category != "ssg") return@filter false
                if (trait == "rsg-only" && category != "rsg") return@filter false
                if (trait == "accessibility" && !accessibility) return@filter false
                if (trait == "mac-only" && os != "osx") return@filter false
            }
            true
        }

        if (selectedMods.isEmpty()) {
            println(Localization.text("cli.download.noMatch"))
            return 0
        }

        for (mod in selectedMods) {
            println(
                Localization.format(
                    "cli.download.selected",
                    "modName" to mod.name
                )
            )
        }

        val failedMods = ArrayList<String>()
        for (mod in selectedMods) {
            val modVersion = mod.getModVersion(minecraftVersion) ?: continue
            println(
                Localization.format(
                    "main.status.downloadingMod",
                    "modName" to mod.name
                )
            )
            try {
                downloadVersion(modVersion.url, modsDir, null)
            } catch (e: Exception) {
                println(
                    Localization.format(
                        "cli.error.downloadFailed",
                        "modName" to mod.name,
                        "detail" to detail(e)
                    )
                )
                failedMods.add(mod.name)
            }
        }

        if (failedMods.isEmpty()) {
            println(Localization.text("dialog.downloadSuccess.message"))
        } else {
            println(
                Localization.format(
                    "dialog.downloadFailed.message",
                    "modNames" to failedMods.joinToString(", ")
                )
            )
        }
        return 0
    }

    private fun updateMods(modsDir: Path, minecraftVersion: String, mods: List<Meta.Mod>): Int {
        val updates = ArrayList<Triple<Path, Meta.Mod, Meta.ModVersion>>()
        for (jar in listJarFiles(modsDir)) {
            val fmj = readFabricModJson(jar) ?: continue
            val mod = mods.find { it.modid == fmj.id || it.name == fmj.name } ?: continue
            val modVersion = mod.getModVersion(minecraftVersion) ?: continue
            if (modVersion.version != fmj.version) {
                updates.add(Triple(jar, mod, modVersion))
            }
        }

        if (updates.isEmpty()) {
            println(Localization.text("cli.update.upToDate"))
            return 0
        }

        var updatedCount = 0
        for ((oldJar, mod, modVersion) in updates) {
            println(
                Localization.format(
                    "cli.update.updating",
                    "modName" to mod.name
                )
            )
            try {
                downloadVersion(modVersion.url, modsDir, oldJar)
                updatedCount++
            } catch (e: Exception) {
                println(
                    Localization.format(
                        "cli.update.failed",
                        "modName" to mod.name,
                        "detail" to detail(e)
                    )
                )
            }
        }

        if (updatedCount > 0) {
            println(
                Localization.format(
                    "cli.update.done",
                    "count" to updatedCount.toString()
                )
            )
        }
        return 0
    }

    private fun downloadVersion(url: String, modsDir: Path, oldJar: Path?): Path {
        val bytes = Downloader.fetchBytes(SourceUrls.downloadUrlCandidates(url))
        val target = modsDir.resolve(SourceUrls.fileNameFromUrl(url))
        Files.write(target, bytes)
        if (oldJar != null && oldJar != target) {
            Files.deleteIfExists(oldJar)
        }
        return target
    }

    private fun findSsgMod(modsDir: Path, mods: List<Meta.Mod>): FabricModJson? {
        for (jar in listJarFiles(modsDir)) {
            val fmj = readFabricModJson(jar) ?: continue
            val mod = mods.find { it.modid == fmj.id || it.name == fmj.name } ?: continue
            if ("ssg-only" in mod.traits) return fmj
        }
        return null
    }

    private fun findRankedMod(modsDir: Path): Pair<Path, FabricModJson>? {
        for (jar in listJarFiles(modsDir)) {
            val fmj = readFabricModJson(jar) ?: continue
            if (fmj.id == "mcsrranked") return jar to fmj
        }
        return null
    }

    private fun listJarFiles(modsDir: Path): List<Path> =
        Files.newDirectoryStream(modsDir).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.extension == "jar" }
                .sortedBy { it.fileName.toString() }
        }

    private fun readFabricModJson(file: Path): FabricModJson? =
        try {
            ModCheckUtils.readFabricModJson(file)
        } catch (_: Exception) {
            null
        }

    private fun syncRanked(modsDir: Path, function: String) {
        val release = try {
            fetchRankedRelease()
        } catch (e: Exception) {
            println(
                Localization.format(
                    "cli.ranked.failed",
                    "detail" to detail(e)
                )
            )
            return
        }

        val installed = findRankedMod(modsDir)
        if (installed == null && function == "update") return

        if (installed != null && installed.second.version == release.version) {
            println(Localization.text("cli.ranked.upToDate"))
            return
        }

        val mirrorUrls = SourceUrls.mirrorDownloadCandidates(release.url)
        if (mirrorUrls.isEmpty()) {
            println(Localization.text("cli.ranked.noMirror"))
            return
        }

        println(
            Localization.format(
                "main.status.downloadingMod",
                "modName" to "MCSR Ranked"
            )
        )
        val bytes = try {
            Downloader.fetchBytes(mirrorUrls)
        } catch (e: Exception) {
            println(
                Localization.format(
                    "cli.ranked.failed",
                    "detail" to detail(e)
                )
            )
            return
        }

        val targetName = try {
            Paths.get(release.filename).fileName?.toString()
        } catch (_: Exception) {
            null
        }?.takeIf { it.isNotBlank() } ?: SourceUrls.fileNameFromUrl(release.url)
        val target = modsDir.resolve(targetName)
        try {
            Files.write(target, bytes)
        } catch (e: Exception) {
            println(
                Localization.format(
                    "cli.ranked.failed",
                    "detail" to detail(e)
                )
            )
            return
        }

        if (installed != null && installed.first != target) {
            println(Localization.text("cli.ranked.deleteOld"))
            try {
                Files.deleteIfExists(installed.first)
            } catch (e: Exception) {
                println(
                    Localization.format(
                        "cli.ranked.failed",
                        "detail" to detail(e)
                    )
                )
                return
            }
        }
        println(Localization.text("cli.ranked.complete"))
    }

    private fun fetchRankedRelease(): RankedRelease {
        val body = Downloader.fetchText(listOf(RANKED_API))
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
        return RankedRelease(version, url, filename)
    }

    private fun displayOs(os: String): String = when (os) {
        "windows" -> Localization.text("main.os.windows")
        "osx" -> Localization.text("main.os.mac")
        "linux" -> Localization.text("main.os.linux")
        else -> Localization.text("cli.os.unknown")
    }

    private fun yesNo(value: Boolean): String =
        Localization.text(if (value) "cli.value.yes" else "cli.value.no")

    private fun detail(e: Throwable): String =
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    private fun printHelp(stream: PrintStream) {
        stream.println(Localization.text("cli.help"))
    }
}
