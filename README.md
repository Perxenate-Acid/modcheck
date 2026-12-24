# ModCheck (modded fork)
![ModCheck](https://cdn.7tv.app/emote/60eefb20119bd109472f7f4b/4x)

Minecraft SpeedRun mod installer and updater. This fork is based on [tildejustin/modcheck](https://github.com/tildejustin/modcheck) and is maintained by [Perxenate-Acid](https://github.com/Perxenate-Acid). The original project was created by RedLime.

English | [简体中文](README.zh-CN.md)

Current release: [3.2.0-modded](https://github.com/Perxenate-Acid/modcheck/releases/tag/3.2.0-modded).

## Run

```bash
java -jar modcheck-3.2.0-modded.jar
```

Java 8 or newer is required. The jar attached to the release is ready to run. This fork is GUI-only: arguments are ignored and the original CLI, including `update` and `--ranked`, has been removed.

## Changes in this fork

### Downloads and networking

- The mod list is loaded from the Gitee mirror `Perxenate_Acid/mcsr-meta`, with `meta.mc.sr` and the Gitee contents API as fallbacks.
- GitHub downloads from `legal-mods` and `mc_af-legal-mods` go through their Gitee mirrors. Modrinth downloads try the global CDN, `mod.mcimirror.top`, and the regular CDN in that order.
- If a Gitee raw download fails, ModCheck tries the contents API for the same file. Anonymous API access is rate-limited; set `GITEE_TOKEN` or `GITEE_ACCESS_TOKEN` to use a personal token.
- Downloads have timeouts and retries. ModCheck uses a configured system proxy first and then tries a direct connection. It resolves `raw.giteeusercontent.com` through AliDNS over HTTPS; other hosts fall back to that resolver when system DNS fails.
- When a system proxy is detected, mod downloads try the original GitHub or Modrinth URL first and use the mirrors only as fallbacks. Without a proxy, the mirrors stay first.
- A notice at the top of the window says that mirrors can lag the official sources by about one day.

### Instances and mod checks

- Selecting instance folders detects Minecraft versions from Prism/MultiMC metadata, or from vanilla launcher profiles as a fallback, and selects the matching version. `Update existing mods` uses each instance's own version and lists failed mods with the reason. `Download` still uses the version selected in the box.
- When a selected instance contains Set Spawn (`setspawnmod`), ModCheck switches to Set Seed mode. It switches back to Random Seed when no selected instance contains it. The result is shown under the instance selector.
- If a selected instance is not set up for Fabric, the instance area shows a non-blocking warning. For Minecraft 1.14 and newer it says whether another loader is present or no loader was found and points to the launcher's instance settings. For 1.3 through 1.13 it links to the Legacy Fabric instructions for Prism/MultiMC. ModCheck never installs or changes a loader, and the warning does not stop Download or Update.
- When Fabric API is found in an instance's mods folder, an inline warning appears with a `Delete Fabric API` button. Nothing is deleted until the button is clicked and the confirmation is accepted.
- Selecting OptiFine for Minecraft versions before 1.13 shows an inline warning about the speedrun.com rules, including the restriction for 1.12 Oneshot SSG. It does not block the download.
- On Minecraft 1.16.1 and 1.15.2, both Download and Update existing mods check for Chunkcacher and offer to delete it. The confirmation works like the existing ServerSideRNG prompt.

### Language and interface

- The `Language` menu switches between English and Simplified Chinese. The choice is saved in `modcheck.json`; on first launch it follows the system language.
- The selected language applies to labels, menus, buttons, status text, dialogs, warnings, common Swing text, and the known mod descriptions. Mod names stay as they appear in the metadata; mods without a bundled translation keep their original description.
- The Run Type and operating system radio buttons are centered in the sidebar. The two Optional checkboxes keep their left alignment.

### Updates and changelog

- The version is now `3.2.0-modded`. Update checks use the Gitee release on direct connections and the GitHub release when a system proxy is detected. The Changelog link opens the matching release on the same source.
- The `Changelog` and `Check for updates` menu items and the automatic update check at startup are temporarily disabled. Set `FeatureFlags.UPDATE_FEATURES_ENABLED` to `true` to bring them back. No update code was removed.
- The full change list for this release is in [CHANGELOG.md](CHANGELOG.md).

## Credits and AI use

ModCheck was created by RedLime and later maintained by tildejustin. This fork is maintained by Perxenate-Acid. The window title credits RedLime and tildejustin as the original authors.

The code changes, localization port, README and changelog in this fork were prepared with assistance from DeepSeek Harness (an AI coding assistant). The fork maintainer edited the translation table and makes the final decisions about what is released.
