package com.pistacium.modcheck.util

enum class ModCheckStatus(val key: String) {
    IDLE(""),
    LOADING_AVAILABLE_VERSIONS("status.loadingAvailableVersions"),
    LOADING_MOD_LIST("status.loadingModList"),
    LOADING_MOD_RESOURCE("status.loadingModResource"),
    GETTING_INSTALLED_MODS("status.gettingInstalledMods"),
    DOWNLOADING_MOD_FILE("status.downloadingFile")
}
