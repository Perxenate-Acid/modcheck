package com.pistacium.modcheck.util

import com.pistacium.modcheck.ModCheck

/**
 * Release feed used by the update checker and the Changelog menu entry.
 * Direct connections use the Gitee release; a detected system proxy uses
 * GitHub, which is normally reachable through that proxy.
 */
enum class UpdateChannel(val latestApiUrl: String, private val repoWebUrl: String) {
    GITEE(
        "https://gitee.com/api/v5/repos/${ModCheck.GITEE_REPO}/releases/latest",
        "https://gitee.com/${ModCheck.GITEE_REPO}"
    ),
    GITHUB(
        "https://api.github.com/repos/${ModCheck.GITHUB_REPO}/releases/latest",
        "https://github.com/${ModCheck.GITHUB_REPO}"
    );

    fun releaseUrl(version: String): String = "$repoWebUrl/releases/tag/$version"

    fun latestReleaseUrl(latestVersion: String): String =
        if (this == GITHUB) "$repoWebUrl/releases/latest" else releaseUrl(latestVersion)
}

fun updateChannelFor(directConnection: Boolean): UpdateChannel =
    if (directConnection) UpdateChannel.GITEE else UpdateChannel.GITHUB

fun currentUpdateChannel(): UpdateChannel =
    updateChannelFor(SystemProxy.isDirectConnection)
