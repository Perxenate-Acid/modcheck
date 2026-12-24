package com.pistacium.modcheck.util

import com.pistacium.modcheck.*
import kotlinx.serialization.json.*
import java.awt.Desktop
import java.awt.event.ActionEvent
import java.net.URI
import java.nio.file.*
import java.util.*
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import kotlin.io.path.*

object ModCheckUtils {
    private val config: Path = localizedConfigPath()

    private fun localizedConfigPath(): Path {
        val os = currentOS()
        val home = System.getProperty("user.home").replace("\\", "/")
        val basePath: Path = when (os) {
            "linux" -> Paths.get(home, ".config")
            "osx" -> Paths.get(".")
            "windows" -> Paths.get(home, "AppData/Local")
            else -> Paths.get(".")
        }
        val old = Paths.get("modcheck.json")
        val new = basePath.resolve("modcheck.json")
        // TODO: what is proper macos file loc?
        if (os != "osx" && Files.exists(old) && !Files.exists(new)) {
            Files.write(new, Files.readAllBytes(old))
            Files.delete(old)
        }
        return new
    }

    fun readConfig(): Config? {
        if (!Files.exists(config)) {
            return null
        }
        return json.decodeFromString<Config>(config.readText())
    }

    fun writeConfig(dir: Path) {
        val config = Config(dir.toString(), readConfig()?.language ?: Localization.language.code)
        this.config.writeText(json.encodeToString(config))
    }

    fun writeLanguagePreference(language: String) {
        val config = Config(readConfig()?.filepath ?: "", language)
        this.config.writeText(json.encodeToString(config))
    }

    // TODO: enumify / use stdlib method for this info
    fun currentOS(): String {
        val osName = System.getProperty("os.name").lowercase(Locale.getDefault())
        if (osName.contains("win")) return "windows"
        if (osName.contains("mac")) return "osx"
        if (osName.contains("nix") || osName.contains("nux") || osName.contains("aix")) {
            return "linux"
        }
        return "unknown"
    }

    fun latestVersion(): String? = latestVersion(currentUpdateChannel())

    fun latestVersion(channel: UpdateChannel): String? {
        // Release information comes from the channel for the current network
        // route. Failures must be non-fatal: in restricted networks the GUI
        // should keep working without updates.
        val response = Downloader.fetchTextQuick(channel.latestApiUrl) ?: return null
        return try {
            val jsonObject = json.parseToJsonElement(response).jsonObject
            jsonObject["tag_name"]?.jsonPrimitive?.content
        } catch (_: Exception) {
            null
        }
    }

    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; prettyPrintIndent = "  " }

    fun readFabricModJson(mod: Path): FabricModJson? {
        FileSystems.newFileSystem(mod, null as ClassLoader?).use { fs ->
            val jsonFilePath = fs.getPath("fabric.mod.json")
            val jsonData: ByteArray
            try {
                jsonData = Files.readAllBytes(jsonFilePath)
            } catch (_: NoSuchFileException) {
                return null
            }
            return json.decodeFromString<FabricModJson>(String(jsonData))
        }
    }

    fun checkForUpdates(e: ActionEvent) {
        checkForUpdates(true)
    }

    fun checkForUpdates(verbose: Boolean) {
        // Never block the download executor or the Swing event thread on the
        // release feed (which may be unreachable in restricted networks).
        val worker = Thread {
            val channel = currentUpdateChannel()
            val latestVersion = latestVersion(channel)
            SwingUtilities.invokeLater {
                if (latestVersion == null) {
                    if (verbose) {
                        JOptionPane.showMessageDialog(
                            ModCheck.frameInstance,
                            Localization.text("updateChecker.unreachable.message")
                        )
                    }
                    return@invokeLater
                }

                if (latestVersion > ModCheck.applicationVersion) {
                    val message = Localization.format(
                        "updateChecker.found.message",
                        "currentVersion" to ModCheck.applicationVersion,
                        "latestVersion" to latestVersion
                    ).replace("\n", "<br>")
                    val result = JOptionPane.showOptionDialog(
                        null,
                        "<html><body>$message</body></html>",
                        Localization.text("updateChecker.found.title"),
                        JOptionPane.YES_NO_CANCEL_OPTION,
                        JOptionPane.PLAIN_MESSAGE,
                        null,
                        arrayOf(
                            Localization.text("common.download"),
                            Localization.text("common.cancel")
                        ),
                        Localization.text("common.download")
                    )
                    if (result == 0) {
                        Desktop.getDesktop().browse(URI.create(channel.latestReleaseUrl(latestVersion)))
                    }
                } else if (verbose) {
                    JOptionPane.showMessageDialog(
                        ModCheck.frameInstance,
                        Localization.text("updateChecker.latest.message")
                    )
                }
            }
        }
        worker.isDaemon = true
        worker.start()
    }
}
