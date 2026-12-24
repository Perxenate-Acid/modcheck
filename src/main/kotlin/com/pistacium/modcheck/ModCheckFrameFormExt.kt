package com.pistacium.modcheck

import com.intellij.uiDesigner.core.GridConstraints
import com.intellij.uiDesigner.core.GridLayoutManager
import com.pistacium.modcheck.util.*
import java.awt.*
import java.io.File
import java.net.URI
import java.nio.file.*
import java.util.*
import javax.swing.*
import javax.swing.border.EmptyBorder
import javax.swing.plaf.FontUIResource
import javax.swing.plaf.basic.BasicComboBoxEditor
import kotlin.io.path.*

class ModCheckFrameFormExt : ModCheckFrameForm() {
    private val modCheckBoxes = HashMap<Meta.Mod, JCheckBox>()
    private var currentOS: String = ModCheckUtils.currentOS()
    private var selectDirs: Array<File>? = null
    private var warningPanel: JPanel? = null
    private var warningLabel: JLabel? = null
    private var deleteFabricApiButton: JButton? = null
    private var rankedPanel: JPanel? = null
    private var rankedUpdateButton: JButton? = null
    private var rankedProgressBar: JProgressBar? = null
    private var rankedRemainingLabel: JLabel? = null
    private var rankedUpdating = false
    private var rankedTransferStartedNanos = 0L
    private var rankedLastRemainingSeconds: Long? = null
    private var instanceReports: List<InstanceInspector.InstanceReport> = emptyList()
    private var minecraftVersionLabel: JLabel? = null
    private var runTypeLabel: JLabel? = null
    private var osLabel: JLabel? = null
    private var optionalLabel: JLabel? = null
    private var delayNoticeLabel: JLabel? = null
    private var modeNoticeKey: String? = null

    private data class UpdateTarget(
        val oldJar: Path,
        val newVersion: Meta.ModVersion,
        val modFolder: Path,
        val modName: String
    )

    private data class RankedUpdateResult(
        val updatedCount: Int = 0,
        val upToDate: Boolean = false,
        val errors: List<String> = emptyList()
    )

    init {
        contentPane = mainPanel
        title = Localization.format("window.title", "version" to ModCheck.applicationVersion)
        setSize(1100, 700)
        isVisible = true
        setLocationRelativeTo(null)
        defaultCloseOperation = EXIT_ON_CLOSE

        font = FontUIResource("SansSerif", Font.BOLD, 13)
        UIManager.getLookAndFeel().defaults.forEach {
            if (it.value is Font) {
                UIManager.put(it.key, font)
            }
        }

        val resource = javaClass.classLoader.getResource("end_crystal.png")
        if (resource != null) iconImage = ImageIcon(resource).image

        bindFormLabels()
        initMenuBar()
        installWarningArea()

        selectInstancePathsButton.addActionListener {
            val instanceDir = ModCheckUtils.readConfig()?.getDirectory()
            val pathSelector = JFileChooser(instanceDir?.toFile())
            pathSelector.isMultiSelectionEnabled = true
            pathSelector.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            pathSelector.dialogType = JFileChooser.CUSTOM_DIALOG
            pathSelector.dialogTitle = Localization.text("fileChooser.title")
            val jComboBox = SwingUtils.getDescendantsOfType(JComboBox::class.java, pathSelector).first()
            jComboBox.isEditable = true
            jComboBox.editor = object : BasicComboBoxEditor.UIResource() {
                override fun getItem(): Any {
                    return try {
                        File(super.getItem() as String)
                    } catch (_: Exception) {
                        super.getItem()
                    }
                }
            }

            val showDialog = pathSelector.showDialog(this, Localization.text("fileChooser.approve"))
            val instanceDirectories = pathSelector.selectedFiles
            if (instanceDirectories != null && showDialog == JFileChooser.APPROVE_OPTION) {
                selectDirs = instanceDirectories
                val reports = InstanceInspector.inspectAll(instanceDirectories.map { it.toPath() })
                instanceReports = reports
                modeNoticeKey = null
                applyDetectedGameVersion()
                if (reports.isNotEmpty()) {
                    val hasSetSpawn = reports.any { it.hasSetSpawn }
                    when {
                        hasSetSpawn && !setSeedRadioButton.isSelected -> {
                            setSeedRadioButton.isSelected = true
                            updateModList()
                            modeNoticeKey = "main.mode.switchToSSG"
                        }
                        !hasSetSpawn && !randomSeedRadioButton.isSelected -> {
                            randomSeedRadioButton.isSelected = true
                            updateModList()
                            modeNoticeKey = "main.mode.switchToRandom"
                        }
                    }
                }
                updateWarningArea(reports)
                updateSelectedInstanceLabel()
                if (modeNoticeKey != null) {
                    println("Set Spawn auto mode: " + Localization.text(modeNoticeKey!!))
                }
            }
            if (instanceDirectories.isNotEmpty()) {
                ModCheckUtils.writeConfig(instanceDirectories[0].parentFile.toPath())
            }
        }

        progressBar.string = Localization.text("main.status.idle")
        downloadButton.addActionListener {
            if (selectDirs == null || selectDirs!!.isEmpty()) {
                return@addActionListener
            }

            if (mcVersionCombo.selectedItem == null) {
                JOptionPane.showMessageDialog(this, Localization.text("dialog.error.selectedItemNull"))
                downloadButton.isEnabled = true
                return@addActionListener
            }

            // Keep loader / Fabric API warnings visible while the download proceeds.
            refreshWarningArea()

            downloadButton.isEnabled = false
            val modsFileStack = Stack<Path>()

            var overrideDownloadChecks = false

            for (instanceDir in selectDirs!!) {
                var instancePath = instanceDir.toPath()

                // if mods is selected, we don't have to do anything
                if (instancePath.fileName.toString() == "mods" && Files.isDirectory(instancePath) && instancePath.parent.fileName.toString() in listOf(".minecraft", "minecraft")) {
                    modsFileStack.push(instancePath)
                    continue
                }

                if (Files.isDirectory(instancePath.resolve(".minecraft"))) {
                    instancePath = instancePath.resolve(".minecraft")
                } else if (Files.isDirectory(instancePath.resolve("minecraft"))) {
                    instancePath = instancePath.resolve("minecraft")
                } else if (Files.exists(instancePath.resolve("mmc-pack.json")) || Files.exists(instancePath.resolve("instance.cfg"))) {
                    // when adding a new instance in multimc / prism,
                    // right away only mmc-pack.json & instance.cfg get created
                    instancePath = Files.createDirectory(instancePath.resolve(".minecraft"))
                    println("Created '.minecraft' folder for multimc: $instancePath")
                }

                if (instancePath.fileName.toString() !in listOf(".minecraft", "minecraft") && !overrideDownloadChecks) {
                    if (JOptionPane.showConfirmDialog(
                            this,
                            Localization.text("dialog.wrongInstance.message"),
                            Localization.text("dialog.wrongInstance.title"),
                            JOptionPane.OK_CANCEL_OPTION
                        ) == JOptionPane.CANCEL_OPTION
                    ) {
                        downloadButton.isEnabled = true
                        return@addActionListener
                    } else {
                        overrideDownloadChecks = true
                    }
                }

                val modsPath = instancePath.resolve("mods")
                if (!Files.exists(modsPath)) {
                    println("Created 'mods' folder: $modsPath")
                    Files.createDirectory(modsPath)
                }
                modsFileStack.push(modsPath)
            }

            val targetMods = ArrayList<Meta.Mod>()
            var maxCount = 0
            for ((key, value) in modCheckBoxes) {
                if (value.isSelected && value.isEnabled) {
                    println("Selected " + key.name)
                    targetMods.add(key)
                    maxCount++
                }
            }
            val minecraftVersion = mcVersionCombo.selectedItem as String

            for (instanceDir in modsFileStack) {
                val modFiles = Files.list(instanceDir) ?: return@addActionListener
                for (file in modFiles) {
                    if (file.name.endsWith(".jar")) {
                        if (deleteAllJarCheckbox.isSelected) {
                            Files.deleteIfExists(file)
                        } else {
                            val modName = file.name.split("-").first().split("+").first()
                            for (targetMod in targetMods) {
                                    val targetModFileName = targetMod.getModVersion(minecraftVersion)?.url?.let { SourceUrls.fileNameFromUrl(it) }
                                if (targetModFileName?.startsWith(modName) == true) {
                                    Files.deleteIfExists(file)
                                }
                            }
                        }
                    }
                    if (file.name.lowercase().contains("serversiderng")) {
                        askDeleteSSRNG(file)
                        continue
                    }
                    if (isChunkcacherIllegalVersion(minecraftVersion) &&
                        file.name.lowercase().contains("chunkcacher")
                    ) {
                        askDeleteChunkcacher(file)
                        continue
                    }
                }
            }

            progressBar.value = 0
            ModCheck.setStatus(ModCheckStatus.DOWNLOADING_MOD_FILE)

            val finalMaxCount = maxCount
            ModCheck.threadExecutor.submit {
                val failedMods = ArrayList<Meta.Mod>()
                for ([count, targetMod] in targetMods.withIndex()) {
                    progressBar.string = Localization.format(
                        "main.status.downloadingMod",
                        "modName" to targetMod.name
                    )
                    println("Downloading " + targetMod.name)
                    val downloadFiles = Stack<Path>()
                    downloadFiles.addAll(modsFileStack)
                    if (!downloadFile(minecraftVersion, targetMod, downloadFiles)) {
                        println("Failed to download " + targetMod.name)
                        failedMods.add(targetMod)
                    }
                    progressBar.value = (((count + 1) / (finalMaxCount * 1f)) * 100).toInt()
                }
                progressBar.value = 100
                ModCheck.setStatus(ModCheckStatus.IDLE)

                println("Downloading mods complete")

                if (failedMods.isNotEmpty()) {
                    val failedModString = StringBuilder()
                    for ((modid, name) in failedMods) {
                        failedModString.append(name).append(", ")
                    }
                    JOptionPane.showMessageDialog(
                        this,
                        Localization.format(
                            "dialog.downloadFailed.message",
                            "modNames" to failedModString.substring(0, failedModString.length - 2)
                        ),
                        Localization.text("dialog.downloadFailed.title"),
                        JOptionPane.ERROR_MESSAGE
                    )
                } else {
                    JOptionPane.showMessageDialog(
                        this,
                        Localization.text("dialog.downloadSuccess.message")
                    )
                }
                downloadButton.isEnabled = true
            }
        }
        downloadButton.isEnabled = false

        mcVersionCombo.addActionListener { updateModList() }

        selectAllRecommendsButton.addActionListener {
            for ((key, value) in modCheckBoxes) {
                if (!key.recommended || !key.getModVersion(mcVersionCombo.selectedItem as String)!!.recommended
                    || key.incompatibilities.stream().anyMatch { incompatible: String ->
                        modCheckBoxes.entries.stream().anyMatch { entry2: Map.Entry<Meta.Mod, JCheckBox> -> entry2.key.name == incompatible && entry2.value.isSelected }
                    }
                ) continue

                if (value.isEnabled) {
                    value.isSelected = true
                }
            }
            // JOptionPane.showMessageDialog(
            //     this,
            //     "<html><body>Some mods that have warnings (like noPeaceful)<br> or incompatible with other mods (like Starlight and Phosphor) aren't automatically selected.<br>You have to select them yourself.</body></html>",
            //     "WARNING!",
            //     JOptionPane.WARNING_MESSAGE
            // )
        }

        deselectAllButton.addActionListener {
            for (cb in modCheckBoxes.values) {
                cb.isSelected = false
                cb.isEnabled = true
            }
        }

        // TODO: enumification
        windowsRadioButton.addActionListener {
            currentOS = "windows"
            updateModList()
        }
        if (currentOS == "windows") windowsRadioButton.isSelected = true
        macRadioButton.addActionListener {
            currentOS = "osx"
            updateModList()
        }
        if (currentOS == "osx") macRadioButton.isSelected = true
        linuxRadioButton.addActionListener {
            currentOS = "linux"
            updateModList()
        }
        if (currentOS == "linux") linuxRadioButton.isSelected = true

        randomSeedRadioButton.addActionListener { updateModList() }
        setSeedRadioButton.addActionListener { updateModList() }
        accessibilityCheckBox.addActionListener {
            if (accessibilityCheckBox.isSelected) {
                val message = Localization.text("dialog.accessibility.message")
                val result = JOptionPane.showConfirmDialog(
                    this,
                    message,
                    Localization.text("dialog.accessibility.title"),
                    JOptionPane.OK_CANCEL_OPTION
                )
                if (result == 0) {
                    updateModList()
                } else {
                    accessibilityCheckBox.isSelected = false
                }
            } else {
                updateModList()
            }
        }
        obsoleteCheckBox.addActionListener { updateModList() }

        updateExistingModsButton.addActionListener {
            if (selectDirs == null || selectDirs!!.isEmpty()) {
                return@addActionListener
            }
            // Updating is still allowed on non-Fabric instances, but the warning stays visible.
            refreshWarningArea()
            val selectedVersion = mcVersionCombo.selectedItem as? String ?: return@addActionListener
            progressBar.value = 0
            ModCheck.setStatus(ModCheckStatus.GETTING_INSTALLED_MODS)
            val resolvedInstances = ArrayList<Pair<Path, String?>>()
            for (dir in selectDirs!!) {
                val selectedPath = dir.toPath()
                val detectedVersion = GameVersionDetector.detect(selectedPath)
                var modFolder = selectedPath
                // support for selecting either the outer mmc dir or .minecraft
                if (modFolder.isDirectory() && modFolder.fileName.toString() == "mods" && modFolder.parent.name in arrayOf("minecraft", ".minecraft")) {
                    resolvedInstances.add(modFolder to detectedVersion)
                    continue
                } else if (modFolder.resolve(".minecraft").isDirectory()) {
                    modFolder = modFolder.resolve(".minecraft")
                } else if (modFolder.resolve("minecraft").isDirectory()) {
                    modFolder = modFolder.resolve("minecraft")
                }
                modFolder = modFolder.resolve("mods")
                // no mod folder, no service
                if (modFolder.isDirectory()) {
                    resolvedInstances.add(modFolder to detectedVersion)
                }
            }

            // Build the update plan first. Only jars that are already installed
            // are replaced; a mod that is absent from the instance is never added.
            val updates = ArrayList<UpdateTarget>()
            for ((modFolder, detectedVersion) in resolvedInstances) {
                val instanceVersion = detectedVersion
                    ?.takeIf { it in ModCheck.availableVersions }
                    ?: selectedVersion
                if (detectedVersion != null && instanceVersion != detectedVersion) {
                    println("Detected Minecraft version $detectedVersion for $modFolder, but it is not in the mod list; using $selectedVersion")
                }
                for (modJar in modFolder.listDirectoryEntries()) {
                    // retain .disabled mods
                    if (modJar.extension != "jar") continue
                    val fmj = try {
                        ModCheckUtils.readFabricModJson(modJar)
                    } catch (_: Exception) {
                        null
                    } ?: continue

                    if (fmj.id == "serversiderng") {
                        askDeleteSSRNG(modJar)
                        continue
                    }
                    if (isChunkcacherIllegalVersion(instanceVersion) && fmj.id == "chunkcacher") {
                        askDeleteChunkcacher(modJar)
                        continue
                    }
                    // if mod id is in available mods, find the newest version for the selected version
                    val matchedMod = ModCheck.availableMods.find { it.modid == fmj.id || it.name == fmj.name } ?: continue
                    val modVersion = matchedMod.getModVersion(instanceVersion) ?: continue
                    if (modVersion.version != fmj.version) {
                        updates.add(UpdateTarget(modJar, modVersion, modFolder, matchedMod.name))
                    }
                }
            }

            if (updates.isEmpty()) {
                progressBar.value = 100
                ModCheck.setStatus(ModCheckStatus.IDLE)
                JOptionPane.showMessageDialog(this, Localization.text("dialog.updateSuccess.message"))
                return@addActionListener
            }

            ModCheck.setStatus(ModCheckStatus.DOWNLOADING_MOD_FILE)
            updateExistingModsButton.isEnabled = false
            val total = updates.size
            ModCheck.threadExecutor.submit {
                var completed = 0
                val failedUpdates = ArrayList<Pair<String, String>>()
                try {
                    for (update in updates) {
                        // requires that the new mod and old mod have different filenames
                        val error = downloadFile(update.newVersion, update.modFolder)
                        if (error == null) {
                            try {
                                Files.deleteIfExists(update.oldJar)
                            } catch (e: Exception) {
                                failedUpdates.add(
                                    update.modName to Localization.format(
                                        "dialog.updateFailed.removeOldFile",
                                        "error" to (e.message ?: e.javaClass.simpleName)
                                    )
                                )
                            }
                        } else {
                            failedUpdates.add(update.modName to error)
                        }
                        completed++
                        val progress = completed * 100 / total
                        SwingUtilities.invokeLater { progressBar.value = progress }
                    }
                } catch (e: Exception) {
                    SwingUtilities.invokeLater {
                        JOptionPane.showMessageDialog(
                            this,
                            Localization.format(
                                "dialog.updateFailed.message",
                                "error" to (e.message ?: e.javaClass.simpleName)
                            )
                        )
                    }
                } finally {
                    SwingUtilities.invokeLater {
                        progressBar.value = 100
                        ModCheck.setStatus(ModCheckStatus.IDLE)
                        updateExistingModsButton.isEnabled = true
                        if (failedUpdates.isNotEmpty()) {
                            val groupedFailures = failedUpdates.groupBy({ it.second }, { it.first })
                            val message = buildString {
                                append(
                                    Localization.format(
                                        "dialog.updateFailed.summary",
                                        "count" to failedUpdates.size.toString()
                                    )
                                )
                                for ((reason, names) in groupedFailures) {
                                    names.forEach { append("- ").append(it).append("\n") }
                                    append(
                                        Localization.format(
                                            "dialog.updateFailed.reason",
                                            "reason" to reason
                                        )
                                    )
                                }
                            }.trim()
                            showScrollableError(Localization.text("dialog.updateFailed.title"), message)
                        } else {
                            JOptionPane.showMessageDialog(
                                this,
                                Localization.text("dialog.updateSuccess.message")
                            )
                        }
                    }
                }
            }
        }
        applyLanguage()
    }

    private fun installWarningArea() {
        val warningFont = Font("SansSerif", Font.BOLD, 14)
        warningLabel = JLabel().apply {
            font = warningFont
            foreground = Color(0xF0, 0xB4, 0x29)
            verticalAlignment = SwingConstants.TOP
            alignmentX = Component.LEFT_ALIGNMENT
        }
        deleteFabricApiButton = JButton(Localization.text("warning.fabricApi.deleteButton")).apply {
            font = Font("SansSerif", Font.PLAIN, 14)
            alignmentX = Component.LEFT_ALIGNMENT
            isVisible = false
            addActionListener { deleteFabricApi() }
        }
        warningPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = EmptyBorder(8, 4, 2, 4)
            alignmentX = Component.LEFT_ALIGNMENT
            isVisible = false
            add(warningLabel)
            add(deleteFabricApiButton)
        }
        delayNoticeLabel = JLabel(Localization.text("notice.mirrorDelay")).apply {
            font = Font("SansSerif", Font.PLAIN, 13)
            foreground = Color(0xF0, 0xB4, 0x29)
            horizontalAlignment = SwingConstants.CENTER
            border = EmptyBorder(0, 0, 10, 0)
        }

        val topPanel = selectedDirLabel.parent as JPanel
        val oldLayout = topPanel.layout as GridLayoutManager
        val oldChildren = topPanel.components.map { child ->
            val constraints = oldLayout.getConstraintsForComponent(child)
            child to (constraints.clone() as GridConstraints)
        }

        rankedUpdateButton = JButton(Localization.text("main.ranked.updateButton")).apply {
            font = Font("SansSerif", Font.PLAIN, 14)
            alignmentX = Component.CENTER_ALIGNMENT
            isVisible = false
            addActionListener { updateRankedMods() }
        }
        rankedProgressBar = JProgressBar(0, 100).apply {
            font = Font("SansSerif", Font.PLAIN, 13)
            isStringPainted = true
            isVisible = false
            alignmentX = Component.CENTER_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, 26)
        }
        rankedRemainingLabel = JLabel().apply {
            font = Font("SansSerif", Font.PLAIN, 13)
            alignmentX = Component.CENTER_ALIGNMENT
            isVisible = false
        }
        rankedPanel = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = EmptyBorder(4, 4, 2, 4)
            alignmentX = Component.LEFT_ALIGNMENT
            isVisible = false
            add(rankedUpdateButton)
            add(Box.createVerticalStrut(4))
            add(rankedProgressBar)
            add(rankedRemainingLabel)
        }

        val expandedLayout = GridLayoutManager(6, 1, oldLayout.margin, oldLayout.hGap, oldLayout.vGap)
        topPanel.removeAll()
        topPanel.layout = expandedLayout
        for ((child, constraints) in oldChildren) {
            constraints.row += 1
            topPanel.add(child, constraints)
        }
        topPanel.add(
            delayNoticeLabel,
            GridConstraints(
                0, 0, 1, 1,
                GridConstraints.ANCHOR_CENTER,
                GridConstraints.FILL_HORIZONTAL,
                GridConstraints.SIZEPOLICY_CAN_SHRINK or GridConstraints.SIZEPOLICY_CAN_GROW,
                GridConstraints.SIZEPOLICY_FIXED,
                null, null, null, 0, false
            )
        )
        topPanel.add(
            warningPanel,
            GridConstraints(
                4, 0, 1, 1,
                GridConstraints.ANCHOR_CENTER,
                GridConstraints.FILL_HORIZONTAL,
                GridConstraints.SIZEPOLICY_CAN_SHRINK or GridConstraints.SIZEPOLICY_CAN_GROW,
                GridConstraints.SIZEPOLICY_FIXED,
                null, null, null, 0, false
            )
        )
        topPanel.add(
            rankedPanel,
            GridConstraints(
                5, 0, 1, 1,
                GridConstraints.ANCHOR_CENTER,
                GridConstraints.FILL_HORIZONTAL,
                GridConstraints.SIZEPOLICY_CAN_SHRINK or GridConstraints.SIZEPOLICY_CAN_GROW,
                GridConstraints.SIZEPOLICY_FIXED,
                null, null, null, 0, false
            )
        )
        topPanel.revalidate()
        topPanel.repaint()
    }

    private fun refreshWarningArea() {
        val dirs = selectDirs
        if (dirs == null || dirs.isEmpty()) {
            instanceReports = emptyList()
            updateWarningArea(emptyList())
            return
        }
        val reports = InstanceInspector.inspectAll(dirs.map { it.toPath() })
        instanceReports = reports
        updateWarningArea(reports)
    }

    private fun updateWarningArea(reports: List<InstanceInspector.InstanceReport>) {
        val lines = ArrayList<String>()
        val loaderWarnings = reports.mapNotNull(::loaderWarningLine)
        val optifineWarnings = optifineWarningLines()

        if (optifineWarnings.isNotEmpty()) {
            lines.add("<b>${Localization.text("warning.optifine.heading")}</b>")
            lines.addAll(optifineWarnings)
        }

        if (loaderWarnings.isNotEmpty()) {
            if (lines.isNotEmpty()) lines.add("")
            lines.add("<b>${Localization.text("warning.loader.heading")}</b>")
            lines.addAll(loaderWarnings)
        }

        val fabricApiReports = reports.filter { it.fabricApiJars.isNotEmpty() }
        if (fabricApiReports.isNotEmpty()) {
            if (lines.isNotEmpty()) lines.add("")
            lines.add("<b>${Localization.text("warning.fabricApi.heading")}</b>")
            for (report in fabricApiReports) {
                lines.add(
                    Localization.format(
                        "warning.fabricApi.detected",
                        "instance" to escapeHtml(report.displayName)
                    )
                )
            }
            lines.add(Localization.text("warning.fabricApi.instruction"))
        }

        val hasWarnings = lines.isNotEmpty()
        warningLabel?.text = if (hasWarnings) "<html>" + lines.joinToString("<br>") + "</html>" else ""

        val fabricJars = fabricApiReports.flatMap { it.fabricApiJars }
        warningPanel?.isVisible = hasWarnings
        deleteFabricApiButton?.let { button ->
            button.isVisible = fabricJars.isNotEmpty()
            button.text = if (fabricJars.isNotEmpty()) {
                Localization.format("warning.fabricApi.deleteButtonWithCount", "count" to fabricJars.size.toString())
            } else {
                Localization.text("warning.fabricApi.deleteButton")
            }
        }
        updateRankedControls(reports)

        warningPanel?.revalidate()
        warningPanel?.repaint()
        mainPanel.revalidate()
        mainPanel.repaint()
        revalidate()
        repaint()
    }

    private fun rankedFolders(reports: List<InstanceInspector.InstanceReport>): List<Path> =
        reports.flatMap { it.rankedJars }.map { it.parent }.distinct()

    private fun updateRankedControls(reports: List<InstanceInspector.InstanceReport>) {
        val hasRanked = rankedFolders(reports).isNotEmpty()
        rankedPanel?.isVisible = hasRanked || rankedUpdating
        rankedUpdateButton?.let { button ->
            button.isVisible = hasRanked
            button.isEnabled = hasRanked && !rankedUpdating
        }
        if (!hasRanked && !rankedUpdating) {
            rankedProgressBar?.let { bar ->
                bar.isVisible = false
                bar.value = 0
                bar.string = ""
            }
            rankedRemainingLabel?.let { label ->
                label.isVisible = false
                label.text = ""
            }
            rankedLastRemainingSeconds = null
        }
        rankedPanel?.revalidate()
        rankedPanel?.repaint()
    }

    private fun updateRankedMods() {
        if (rankedUpdating) return
        refreshWarningArea()
        val folders = rankedFolders(instanceReports).toList()
        if (folders.isEmpty()) return

        rankedUpdating = true
        rankedUpdateButton?.isEnabled = false
        rankedLastRemainingSeconds = null
        rankedTransferStartedNanos = System.nanoTime()
        rankedProgressBar?.let { bar ->
            bar.isVisible = true
            bar.value = 0
            bar.string = Localization.format("main.ranked.progress", "percent" to "0")
            bar.toolTipText = null
        }
        rankedRemainingLabel?.let { label ->
            label.isVisible = true
            label.text = Localization.text("main.ranked.remainingCalculating")
        }
        rankedPanel?.revalidate()
        rankedPanel?.repaint()

        ModCheck.threadExecutor.submit {
            val result = try {
                performRankedUpdate(folders)
            } catch (e: Throwable) {
                RankedUpdateResult(errors = listOf(e.message ?: e.javaClass.simpleName))
            }
            SwingUtilities.invokeLater { finishRankedUpdate(result) }
        }
    }

    private fun performRankedUpdate(folders: List<Path>): RankedUpdateResult {
        val release = RankedUpdater.fetchRelease()
        val installedFolders = folders.mapNotNull { folder ->
            RankedUpdater.findInstalled(folder)?.let { folder to it }
        }
        val outdated = installedFolders.filter { it.second.mod.version != release.version }
        if (outdated.isEmpty()) return RankedUpdateResult(upToDate = true)

        val bytes = RankedUpdater.download(release) { downloaded, total ->
            SwingUtilities.invokeLater { updateRankedProgress(downloaded, total) }
        }
        var updatedCount = 0
        val errors = ArrayList<String>()
        for ((folder, installed) in outdated) {
            try {
                val target = RankedUpdater.write(folder, release, bytes)
                if (installed.jar != target) Files.deleteIfExists(installed.jar)
                updatedCount++
            } catch (e: Exception) {
                errors.add("${folder.fileName}: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return RankedUpdateResult(updatedCount = updatedCount, errors = errors)
    }

    private fun finishRankedUpdate(result: RankedUpdateResult) {
        rankedUpdating = false
        if (result.errors.isNotEmpty()) {
            rankedProgressBar?.isVisible = false
            rankedRemainingLabel?.isVisible = false
            showScrollableError(
                Localization.text("main.ranked.updateFailedTitle"),
                result.errors.joinToString("\n")
            )
        } else if (result.updatedCount > 0) {
            rankedProgressBar?.let { bar ->
                bar.isVisible = true
                bar.value = 100
                bar.string = Localization.format("main.ranked.progress", "percent" to "100")
            }
            rankedLastRemainingSeconds = 0L
            rankedRemainingLabel?.isVisible = true
            updateRankedRemainingLabel()
            JOptionPane.showMessageDialog(
                this,
                Localization.text("main.ranked.updateComplete"),
                Localization.text("main.ranked.updateButton"),
                JOptionPane.INFORMATION_MESSAGE
            )
        } else {
            rankedProgressBar?.isVisible = false
            rankedRemainingLabel?.isVisible = false
            if (result.upToDate) {
                JOptionPane.showMessageDialog(
                    this,
                    Localization.text("main.ranked.upToDate"),
                    Localization.text("main.ranked.updateButton"),
                    JOptionPane.INFORMATION_MESSAGE
                )
            }
        }
        refreshWarningArea()
    }

    private fun updateRankedProgress(downloadedBytes: Long, totalBytes: Long) {
        if (totalBytes <= 0L) return
        val percent = ((downloadedBytes.coerceAtLeast(0L) * 100L) / totalBytes).toInt().coerceIn(0, 100)
        rankedProgressBar?.let { bar ->
            bar.isVisible = true
            bar.value = percent
            bar.string = Localization.format("main.ranked.progress", "percent" to percent.toString())
        }
        val remainingSeconds = if (downloadedBytes <= 0L) {
            null
        } else {
            val elapsedNanos = System.nanoTime() - rankedTransferStartedNanos
            if (elapsedNanos <= 0L) {
                null
            } else {
                val remainingNanos =
                    ((totalBytes - downloadedBytes).coerceAtLeast(0L) * elapsedNanos) / downloadedBytes
                (remainingNanos + 500_000_000L) / 1_000_000_000L
            }
        }
        rankedLastRemainingSeconds = remainingSeconds
        rankedRemainingLabel?.isVisible = true
        updateRankedRemainingLabel()
        rankedPanel?.revalidate()
        rankedPanel?.repaint()
    }

    private fun updateRankedRemainingLabel() {
        val remainingSeconds = rankedLastRemainingSeconds
        rankedRemainingLabel?.text = if (remainingSeconds == null) {
            Localization.text("main.ranked.remainingCalculating")
        } else {
            Localization.format(
                "main.ranked.remaining",
                "time" to formatDuration(remainingSeconds)
            )
        }
    }

    private fun formatDuration(seconds: Long): String {
        val value = seconds.coerceAtLeast(0L)
        val hours = value / 3600
        val minutes = (value % 3600) / 60
        val remainder = value % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, remainder)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, remainder)
        }
    }

    private fun optifineWarningLines(): List<String> {
        val version = mcVersionCombo.selectedItem as? String ?: return emptyList()
        if (!isPre113Version(version)) return emptyList()

        val optifineSelected = modCheckBoxes.entries.any { (mod, checkBox) ->
            checkBox.isSelected && (
                mod.modid.equals("optifine", ignoreCase = true) ||
                    mod.name.equals("OptiFine", ignoreCase = true)
                )
        }
        if (!optifineSelected) return emptyList()

        return listOf(
            Localization.text("warning.optifine.followRules"),
            Localization.text("warning.optifine.ruleDetail")
        )
    }

    private fun isPre113Version(version: String): Boolean {
        val match = Regex("^1\\.(\\d+)").find(version.trim().lowercase(Locale.ROOT)) ?: return false
        val minor = match.groupValues[1].toIntOrNull() ?: return false
        return minor < 13
    }

    private fun loaderWarningLine(report: InstanceInspector.InstanceReport): String? {
        val name = escapeHtml(report.displayName)
        val version = escapeHtml(report.gameVersion ?: Localization.text("main.selected.versionUnknown"))
        return when (InstanceInspector.loaderGuidance(report)) {
            InstanceInspector.LoaderGuidance.CHANGE_TO_FABRIC -> {
                val loader = escapeHtml(
                    report.loader.name ?: Localization.text("warning.loader.anotherLoader")
                )
                Localization.format(
                    "warning.loader.switchToFabric",
                    "instance" to name,
                    "version" to version,
                    "loader" to loader
                )
            }
            InstanceInspector.LoaderGuidance.INSTALL_FABRIC ->
                Localization.format(
                    "warning.loader.installFabric",
                    "instance" to name,
                    "version" to version
                )
            InstanceInspector.LoaderGuidance.USE_LEGACY_FABRIC -> {
                when (report.loader.kind) {
                    InstanceInspector.LoaderKind.OTHER -> Localization.format(
                        "warning.loader.legacyFabric.withLoader",
                        "instance" to name,
                        "version" to version,
                        "loader" to escapeHtml(
                            report.loader.name ?: Localization.text("warning.loader.anotherModLoader")
                        )
                    )
                    InstanceInspector.LoaderKind.NONE -> Localization.format(
                        "warning.loader.legacyFabric.noLoader",
                        "instance" to name,
                        "version" to version
                    )
                    else -> Localization.format(
                        "warning.loader.legacyFabric.noLoader",
                        "instance" to name,
                        "version" to version
                    )
                }
            }
            InstanceInspector.LoaderGuidance.OK,
            InstanceInspector.LoaderGuidance.UNKNOWN -> null
        }
    }

    private fun deleteFabricApi() {
        val dirs = selectDirs ?: return
        if (dirs.isEmpty()) return

        val reports = InstanceInspector.inspectAll(dirs.map { it.toPath() })
        instanceReports = reports
        updateWarningArea(reports)
        val entries = reports.flatMap { report ->
            report.fabricApiJars.map { report.displayName to it }
        }
        if (entries.isEmpty()) return

        val listText = entries.joinToString("\n") { (instance, jar) -> "- $instance: ${jar.fileName}" }
        val choice = JOptionPane.showConfirmDialog(
            this,
            Localization.format("warning.fabricApi.deleteConfirm", "list" to listText),
            Localization.text("warning.fabricApi.deleteButton"),
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        )
        if (choice != JOptionPane.YES_OPTION) return

        val failures = ArrayList<String>()
        for ((_, jar) in entries) {
            try {
                Files.deleteIfExists(jar)
            } catch (e: Exception) {
                failures.add("${jar.fileName}: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        refreshWarningArea()
        if (failures.isNotEmpty()) {
            showScrollableError(
                Localization.text("warning.fabricApi.deleteFailedTitle"),
                failures.joinToString("\n")
            )
        }
    }

    private fun escapeHtml(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }

    private fun showScrollableError(title: String, message: String) {
        val textArea = JTextArea(message)
        textArea.isEditable = false
        textArea.lineWrap = true
        textArea.wrapStyleWord = true
        val scrollPane = JScrollPane(textArea)
        scrollPane.preferredSize = Dimension(650, 320)
        JOptionPane.showMessageDialog(this, scrollPane, title, JOptionPane.ERROR_MESSAGE)
    }

    private fun downloadFile(minecraftVersion: String, targetMod: Meta.Mod, instances: Stack<Path>): Boolean {
        val url = targetMod.getModVersion(minecraftVersion)?.url ?: return false
        val filename = SourceUrls.fileNameFromUrl(url)
        val bytes = try {
            Downloader.fetchBytes(SourceUrls.downloadUrlCandidates(url))
        } catch (e: Exception) {
            println("Failed to download ${targetMod.name}: ${e.message}")
            return false
        }

        return try {
            instances.forEach {
                it.resolve(filename).writeBytes(bytes)
            }
            true
        } catch (e: Exception) {
            println("Failed to write ${targetMod.name}: ${e.message}")
            false
        }
    }

    /** Returns null on success, otherwise a short error description. */
    private fun downloadFile(modVersion: Meta.ModVersion, instance: Path): String? {
        val url = modVersion.url
        val filename = SourceUrls.fileNameFromUrl(url)
        val bytes = try {
            Downloader.fetchBytes(SourceUrls.downloadUrlCandidates(url))
        } catch (e: Exception) {
            println("Failed to download $filename: ${e.message}")
            return e.cause?.message ?: e.message ?: e.javaClass.simpleName
        }

        return try {
            instance.resolve(filename).writeBytes(bytes)
            null
        } catch (e: Exception) {
            println("Failed to write $filename: ${e.message}")
            Localization.format(
                "dialog.updateFailed.writeFailed",
                "error" to (e.message ?: e.javaClass.simpleName)
            )
        }
    }


    private fun bindFormLabels() {
        for (label in SwingUtils.getDescendantsOfType(JLabel::class.java, mainPanel)) {
            when (label.text) {
                "Minecraft Version:" -> minecraftVersionLabel = label
                "Run Type" -> runTypeLabel = label
                "OS" -> osLabel = label
                "Optional" -> optionalLabel = label
            }
        }
    }

    private fun applyLanguage() {
        Localization.applyRuntimeLanguageSettings()
        title = Localization.format("window.title", "version" to ModCheck.applicationVersion)
        selectInstancePathsButton.text = Localization.text("main.selectInstancePaths")
        selectInstancePathsButton.toolTipText = Localization.text("main.selectInstancePaths.tooltip")
        minecraftVersionLabel?.text = Localization.text("main.minecraftVersion")
        runTypeLabel?.text = Localization.text("main.runType")
        osLabel?.text = Localization.text("main.os")
        optionalLabel?.text = Localization.text("main.optional")
        randomSeedRadioButton.text = Localization.text("main.randomSeed")
        setSeedRadioButton.text = Localization.text("main.setSeed")
        windowsRadioButton.text = Localization.text("main.os.windows")
        macRadioButton.text = Localization.text("main.os.mac")
        linuxRadioButton.text = Localization.text("main.os.linux")
        accessibilityCheckBox.text = Localization.text("main.accessibility")
        obsoleteCheckBox.text = Localization.text("main.obsolete")
        selectAllRecommendsButton.text = Localization.text("main.selectAllRecommends")
        deselectAllButton.text = Localization.text("main.deselectAll")
        deleteAllJarCheckbox.text = Localization.text("main.deleteAllJar")
        downloadButton.text = Localization.text("common.download")
        updateExistingModsButton.text = Localization.text("main.updateExistingMods")
        delayNoticeLabel?.text = Localization.text("notice.mirrorDelay")
        rankedUpdateButton?.text = Localization.text("main.ranked.updateButton")
        rankedProgressBar?.let { bar ->
            if (bar.isVisible) {
                bar.string = Localization.format(
                    "main.ranked.progress",
                    "percent" to bar.value.toString()
                )
            }
        }
        if (rankedRemainingLabel?.isVisible == true) {
            updateRankedRemainingLabel()
        }

        initMenuBar()
        updateSelectedInstanceLabel()
        if (mcVersionCombo.itemCount > 0) {
            updateModList(preserveSelection = true)
        }
        updateWarningArea(instanceReports)
        revalidate()
        repaint()
    }

    private fun updateSelectedInstanceLabel() {
        val dirs = selectDirs
        if (dirs == null || dirs.isEmpty()) {
            selectedDirLabel.text = Localization.text("main.selected.none")
            selectedDirLabel.toolTipText = null
            return
        }

        val detectedVersions = dirs.map { dir ->
            dir to GameVersionDetector.detect(dir.toPath())
        }
        selectedDirLabel.toolTipText = "<html>" + detectedVersions.joinToString("<br>") { (dir, version) ->
            Localization.format(
                "main.selected.tooltipFormat",
                "instanceName" to escapeHtml(dir.name),
                "version" to escapeHtml(
                    version ?: Localization.text("main.selected.versionUnknown")
                )
            )
        } + "</html>"

        var parentDir = ""
        val stringBuilder = StringBuilder()
        for (selectDir in dirs.slice(IntRange(0, dirs.size.coerceAtMost(4) - 1))) {
            stringBuilder.append(
                if (parentDir.isEmpty()) selectDir.path else selectDir.path.replace(parentDir, "")
            ).append(", ")
            parentDir = selectDir.parent
        }
        if (dirs.size > 4) {
            stringBuilder.append(
                Localization.format(
                    "main.selected.more",
                    "count" to (dirs.size - 4).toString()
                )
            )
        }
        val selectedPathsText = escapeHtml(stringBuilder.removeSuffix(", ").toString())
        val versionText = detectedVersions.mapNotNull { it.second }.distinct()
        val versionPart = if (versionText.isEmpty()) {
            ""
        } else {
            Localization.format(
                "main.selected.versionPart",
                "versions" to versionText.joinToString(", ")
            )
        }
        val noticeHtml = modeNoticeKey?.let {
            "<br><b><font color=\"#F0B429\">${escapeHtml(Localization.text(it))}</font></b>"
        } ?: ""
        selectedDirLabel.text = "<html>" + Localization.format(
            "main.selected.format",
            "versionPart" to versionPart,
            "paths" to selectedPathsText,
            "modeNotice" to noticeHtml
        ) + "</html>"
    }

    private fun initMenuBar() {
        val menuBar = JMenuBar()

        val source = JMenu(Localization.text("menu.info"))

        val githubSource = JMenuItem(Localization.text("menu.github"))
        githubSource.addActionListener {
            try {
                Desktop.getDesktop().browse(URI("https://github.com/${ModCheck.ORIGINAL_GITHUB_REPO}"))
            } catch (_: Exception) {
            }
        }
        source.add(githubSource)

        val donateSource = JMenuItem(Localization.text("menu.support"))
        donateSource.addActionListener {
            try {
                Desktop.getDesktop().browse(URI("https://ko-fi.com/redlimerl"))
            } catch (_: Exception) {
            }
        }
        source.add(donateSource)

        if (FeatureFlags.UPDATE_FEATURES_ENABLED) {
            val checkChangeLogSource = JMenuItem(Localization.text("menu.changelog"))
            checkChangeLogSource.addActionListener {
                try {
                    Desktop.getDesktop().browse(
                        URI(currentUpdateChannel().releaseUrl(ModCheck.applicationVersion))
                    )
                } catch (_: Exception) {
                }
            }
            source.add(checkChangeLogSource)

            val updateCheckSource = JMenuItem(Localization.text("menu.checkForUpdates"))
            updateCheckSource.addActionListener(ModCheckUtils::checkForUpdates)
            source.add(updateCheckSource)
        }

        menuBar.add(source)

        val languageMenu = JMenu(Localization.text("menu.language"))
        val englishItem = JRadioButtonMenuItem(Localization.text("menu.language.english"))
        englishItem.isSelected = Localization.language == Localization.Language.ENGLISH
        englishItem.addActionListener { switchLanguage(Localization.Language.ENGLISH) }
        val chineseItem = JRadioButtonMenuItem(Localization.text("menu.language.chinese"))
        chineseItem.isSelected = Localization.language == Localization.Language.CHINESE
        chineseItem.addActionListener { switchLanguage(Localization.Language.CHINESE) }
        val languageGroup = ButtonGroup()
        languageGroup.add(englishItem)
        languageGroup.add(chineseItem)
        languageMenu.add(englishItem)
        languageMenu.add(chineseItem)
        menuBar.add(languageMenu)

        this.jMenuBar = menuBar
    }

    private fun switchLanguage(language: Localization.Language) {
        if (language == Localization.language) return
        Localization.setLanguage(language)
        applyLanguage()
        try {
            ModCheckUtils.writeLanguagePreference(language.code)
        } catch (e: Exception) {
            println("Failed to save language preference: ${e.message}")
        }
    }

    fun updateVersionList() {
        mcVersionCombo.removeAllItems()
        for (availableVersion in ModCheck.availableVersions) {
            mcVersionCombo.addItem(availableVersion)
        }
        mcVersionCombo.selectedItem = ModCheck.availableVersions.first()
        applyDetectedGameVersion()
        updateModList()
    }

    private fun applyDetectedGameVersion() {
        val dirs = selectDirs ?: return
        if (mcVersionCombo.itemCount == 0) return

        val detectedVersion = dirs.asSequence()
            .mapNotNull { GameVersionDetector.detect(it.toPath()) }
            .firstOrNull()
            ?: return
        val available = (0 until mcVersionCombo.itemCount).map { mcVersionCombo.getItemAt(it) }
        if (detectedVersion in available) {
            if (mcVersionCombo.selectedItem != detectedVersion) {
                mcVersionCombo.selectedItem = detectedVersion
            }
        } else {
            println("Detected Minecraft version $detectedVersion is not in the mod list.")
        }
    }


    private fun updateModList(preserveSelection: Boolean = false) {
        val selectedModIds = if (preserveSelection) {
            modCheckBoxes.entries
                .filter { it.value.isSelected }
                .map { it.key.modid }
                .toSet()
        } else {
            emptySet()
        }
        modListPanel.removeAll()
        modListPanel.layout = BoxLayout(modListPanel, BoxLayout.Y_AXIS)
        modCheckBoxes.clear()

        if (mcVersionCombo.selectedItem == null) {
            updateWarningArea(instanceReports)
            return
        }

        val mcVersion: String = mcVersionCombo.selectedItem as String

        outer@ for (mod in ModCheck.availableMods) {
            val modVersion = mod.getModVersion(mcVersion)
            if (modVersion != null) {
                // prioritize sodium-mac
                if (mod.modid == "sodium" && currentOS == "osx" && ModCheck.availableMods.find { it.modid == "sodiummac" }?.versions?.find { it.target_version.contains(mcVersion) } != null) continue@outer
                if ((mod.obsolete || modVersion.obsolete) && !obsoleteCheckBox.isSelected) continue@outer
                for (condition in mod.traits) {
                    if (condition == "ssg-only" && !setSeedRadioButton.isSelected) continue@outer
                    if (condition == "rsg-only" && !randomSeedRadioButton.isSelected) continue@outer
                    if (condition == "accessibility" && !accessibilityCheckBox.isSelected) continue@outer
                    if (condition == "mac-only" && currentOS != "osx") continue@outer
                }

                val modPanel = JPanel()
                modPanel.layout = BoxLayout(modPanel, BoxLayout.Y_AXIS)

                val versionName: String = modVersion.version
                val checkBox = JCheckBox(
                    Localization.format(
                        "main.modEntryFormat",
                        "modName" to mod.name,
                        "modVersion" to versionName
                    )
                )
                checkBox.addChangeListener {
                    modCheckBoxes.entries.stream()
                        .filter {
                            it.key.incompatibilities.contains(mod.modid) || mod.incompatibilities.contains(it.key.modid)
                        }
                        .forEach { entry ->
                            entry.value.setEnabled(
                                modCheckBoxes.entries.stream()
                                    .noneMatch {
                                        it.key.incompatibilities
                                            .contains(it.key.modid) || it.key.incompatibilities.contains(entry.key.modid) && it.value.isSelected
                                    }
                            )
                        }
                    updateWarningArea(instanceReports)
                }

                val displayedDescription = Localization.modDescription(mod.modid, mod.description)
                val line: Int = displayedDescription.split("\n").size
                val description =
                    JLabel("<html><body>" + displayedDescription.replace("\n", "<br>").replace("<a ", "<b ").replace("</a>", "</b>") + "</body></html>")
                description.maximumSize = Dimension(800, 70 * line)
                description.border = EmptyBorder(0, 15, 0, 0)
                val f = description.font
                description.font = f.deriveFont(f.style and Font.BOLD.inv())

                modPanel.add(checkBox)
                modPanel.add(description)
                modPanel.maximumSize = Dimension(950, 60 * line)
                modPanel.border = EmptyBorder(0, 10, 10, 0)

                modListPanel.add(modPanel)
                modCheckBoxes[mod] = checkBox
            }
        }
        if (preserveSelection && selectedModIds.isNotEmpty()) {
            for ((mod, checkBox) in modCheckBoxes) {
                if (mod.modid in selectedModIds) {
                    checkBox.isSelected = true
                }
            }
        }
        modListPanel.updateUI()
        modListScroll.updateUI()
        downloadButton.isEnabled = true
        updateWarningArea(instanceReports)
    }

    private fun isChunkcacherIllegalVersion(version: String): Boolean {
        return version == "1.16.1" || version == "1.15.2"
    }

    private fun askDeleteSSRNG(file: Path) {
        askDeleteIllegalMod(file, Localization.text("dialog.ssrng.confirm"))
    }

    private fun askDeleteChunkcacher(file: Path) {
        askDeleteIllegalMod(file, Localization.text("dialog.chunkcacher.confirm"))
    }

    private fun askDeleteIllegalMod(file: Path, message: String) {
        val shouldDelete = JOptionPane.showConfirmDialog(
            null,
            message,
            UIManager.getString("OptionPane.titleText"),
            JOptionPane.YES_NO_OPTION
        ) == JOptionPane.YES_OPTION
        if (shouldDelete) {
            Files.deleteIfExists(file)
        }
    }
}
