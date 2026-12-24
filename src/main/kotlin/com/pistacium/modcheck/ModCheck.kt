package com.pistacium.modcheck

import com.formdev.flatlaf.FlatDarkLaf
import com.pistacium.modcheck.util.*
import io.github.z4kn4fein.semver.toVersionOrNull
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.swing.JOptionPane
import kotlin.system.exitProcess

object ModCheck {
    fun setStatus(status: ModCheckStatus) {
        frameInstance.progressBar?.string = if (status.key.isEmpty()) "" else Localization.text(status.key)
    }

    val threadExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    lateinit var frameInstance: ModCheckFrameFormExt

    lateinit var availableVersions: List<String>

    val availableMods: ArrayList<Meta.Mod> = ArrayList()

    val applicationVersion: String = ModCheck.javaClass.`package`.implementationVersion ?: "unknown"

    const val GITHUB_REPO = "Perxenate-Acid/modcheck"
    const val GITEE_REPO = "Perxenate_Acid/modcheck-modded"
    const val ORIGINAL_GITHUB_REPO = "tildejustin/modcheck"

    /**
     * Load the mod list from the Gitee mirror (with the original meta host as
     * a fallback) and apply the download route for the current proxy state.
     */
    fun loadMods(): List<Meta.Mod> =
        ModCheckUtils.json.decodeFromString<Meta>(
            Downloader.fetchText(SourceUrls.metadataUrls)
        ).mods.map { mod ->
            mod.copy(
                versions = mod.versions.map { version ->
                    version.copy(url = SourceUrls.preferredDownloadUrl(version.url))
                }
            )
        }

    private fun initializeLocalization() {
        val savedLanguage = try {
            ModCheckUtils.readConfig()?.language
        } catch (_: Exception) {
            null
        }
        Localization.setLanguage(
            Localization.Language.fromCode(savedLanguage) ?: Localization.defaultLanguage()
        )
    }

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.isNotEmpty()) {
            initializeLocalization()
            val exitCode = ModCheckCli.run(args)
            if (exitCode != 0) exitProcess(exitCode)
            return
        }

        System.setProperty("awt.useSystemAAFontSettings", "on")
        System.setProperty("swing.aatext", "true")

        FlatDarkLaf.setup()
        initializeLocalization()
        threadExecutor.submit {
            try {
                frameInstance = ModCheckFrameFormExt()

                setStatus(ModCheckStatus.LOADING_MOD_LIST)
                val mods = loadMods()

                setStatus(ModCheckStatus.LOADING_AVAILABLE_VERSIONS)
                val topVersions = mutableListOf("1.16.1", "1.15.2", "1.11.2", "1.8.9", "1.7.10", "1.16.5", "1.12.2", "1.8", "1.12", "20w14infinite")

                // Get available versions
                availableVersions = mods.flatMap { mod -> mod.versions.flatMap { it.target_version } }.distinct().sortedWith { first, second ->
                    val firstVersion = first.toVersionOrNull(false)
                    val secondVersion = second.toVersionOrNull(false)
                    if (firstVersion != null && secondVersion != null) secondVersion.compareTo(firstVersion)
                    else if (firstVersion == null && secondVersion != null) 1
                    else if (firstVersion != null && secondVersion == null) -1
                    else second.compareTo(first)
                }.filter { it !in topVersions }
                availableVersions = topVersions + availableVersions

                frameInstance.progressBar?.value = 60

                setStatus(ModCheckStatus.LOADING_MOD_RESOURCE)
                val maxCount = mods.count()
                for ([count, mod] in mods.withIndex()) {
                    frameInstance.progressBar?.string = Localization.format(
                        "main.status.loadingModInfo",
                        "modName" to mod.name
                    )
                    availableMods.add(mod)
                    frameInstance.progressBar?.value = (60 + ((((count + 1) * 1) / maxCount) * 40))
                }
                frameInstance.progressBar?.value = 100
                setStatus(ModCheckStatus.IDLE)
                frameInstance.updateVersionList()
                if (FeatureFlags.UPDATE_FEATURES_ENABLED) {
                    ModCheckUtils.checkForUpdates(false)
                }
            } catch (e: Throwable) {
                val sw = StringWriter()
                val pw = PrintWriter(sw)
                e.printStackTrace(pw)
                e.printStackTrace()
                val result = JOptionPane.showOptionDialog(
                    null,
                    sw.toString(),
                    Localization.text("dialog.startupError.title"),
                    JOptionPane.YES_NO_CANCEL_OPTION,
                    JOptionPane.PLAIN_MESSAGE,
                    null,
                    arrayOf(
                        Localization.text("dialog.startupError.copyLogs"),
                        Localization.text("common.cancel")
                    ),
                    Localization.text("dialog.startupError.copyLogs")
                )
                if (result == 0) {
                    val selection = StringSelection(sw.toString())
                    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                    clipboard.setContents(selection, selection)
                }

                exitProcess(1)
            }
        }
    }
}
