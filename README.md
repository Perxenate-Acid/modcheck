# ModCheck (modded fork)
![ModCheck](https://cdn.7tv.app/emote/60eefb20119bd109472f7f4b/4x)

Minecraft SpeedRun mod installer and updater. This fork is based on [tildejustin/modcheck](https://github.com/tildejustin/modcheck) and is maintained by [Perxenate-Acid](https://github.com/Perxenate-Acid). The original project was created by RedLime.

English | [简体中文](README.zh-CN.md)

Current release: [3.2.0-modded on GitHub](https://github.com/Perxenate-Acid/modcheck/releases/tag/3.2.0-modded) or [on Gitee](https://gitee.com/Perxenate_Acid/modcheck-modded/releases/tag/3.2.0-modded).

## Run

```bash
java -jar modcheck-3.2.0-modded.jar
```

Java 8 or newer is required. The jar attached to the release is ready to run.

Testing so far has only been done on Windows 11. macOS and Linux may work, but have not been tested.

Run without arguments to open the GUI. Passing arguments starts the CLI instead; see [Using the CLI](#using-the-cli) below.

## Changes in this fork

### Downloads and networking

- The mod list is loaded from the Gitee mirror `Perxenate_Acid/mcsr-meta`, with `meta.mc.sr` and the Gitee contents API as fallbacks.
- Without a system proxy, GitHub downloads from `legal-mods` and `mc_af-legal-mods` go through their Gitee mirrors. Modrinth downloads try the global CDN, `mod.mcimirror.top`, and the regular CDN in that order; the proxied order is described below.
- If a Gitee raw download fails, ModCheck tries the contents API for the same file. This fallback uses Gitee's anonymous API, which has a small quota. A token is optional and normally not needed. Only if you repeatedly see HTTP 403/429 quota errors, set the environment variable `GITEE_TOKEN` (or `GITEE_ACCESS_TOKEN`) to a personal Gitee token before starting ModCheck. The token is used only for Gitee contents API requests.
- Downloads have timeouts and retries. ModCheck uses a configured system proxy first and then tries a direct connection. It resolves `raw.giteeusercontent.com` through AliDNS over HTTPS; other hosts fall back to that resolver when system DNS fails.
- When a system proxy is detected, mod downloads try the original GitHub or Modrinth URL first and use the mirrors only as fallbacks. Without a proxy, the mirrors stay first.
- A notice at the top of the window says that mirrors can lag the official sources by about one day.

### MCSR Ranked updates

- When a selected instance contains the MCSR Ranked jar, the main window shows an `Update Ranked` button. Clicking it checks Modrinth for the latest ranked release, downloads it once, and updates the selected instances that have the mod installed. The dedicated progress bar shows the percentage and estimated time remaining.
- Ranked uses the normal Modrinth source order. Ranked files of at least 4 MiB that support HTTP Range are downloaded in 512 KiB chunks with up to 24 parallel connections and a 120-second timeout per chunk. If range downloads are unavailable, ModCheck falls back to the regular downloader. The new jar is moved into place only after the complete file arrives; if the download fails, the existing jar is left unchanged.
- The CLI `--ranked` path uses the same parallel downloader.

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

## Using the CLI

The CLI is optional. To use it, open a terminal in the folder that contains `modcheck-3.2.0-modded.jar` (on Windows, Shift+right-click the folder and choose "Open PowerShell window here" or "Open in Terminal"), then run one of the commands below.

Show all commands and options:

```bash
java -jar modcheck-3.2.0-modded.jar --help
```

Check the ModCheck version:

```bash
java -jar modcheck-3.2.0-modded.jar version
```

`download` installs the recommended mods for the selected Minecraft version, RSG/SSG category and options. `update` scans the chosen `mods` folder, updates known installed mods, and deletes the old jar after a successful download.

Give ModCheck an instance or mods directory with `--path`:

```bash
java -jar modcheck-3.2.0-modded.jar --path "C:\path\to\instance-or-mods" --version 1.16.1 update
```

- `--path <directory>` accepts an instance directory, its `.minecraft` or `minecraft` directory, or the `mods` directory itself. Use this on Windows.
- `--instance <name>` resolves a PrismLauncher instance on Linux or macOS. Windows does not support this option.
- `--version <version>` sets the Minecraft version. If omitted, ModCheck reads it from the instance (Prism/MultiMC metadata or vanilla launcher files) and falls back to `1.16.1`.
- `--category <rsg|ssg>` sets the run type. If omitted, ModCheck detects it from `INST_NAME` or an installed SSG-only mod.
- `--accessibility` includes accessibility mods.
- `--ranked` syncs MCSR Ranked for Minecraft 1.16.1 using the same Modrinth download path as other Modrinth mods. If every source fails, the installed ranked jar is left unchanged.
- `debug` prints the resolved options and exits without changing files.

Prism Launcher and MultiMC set `INST_DIR` and `INST_NAME` for a pre-launch command. With those variables, the command can be simply:

```bash
java -jar "C:\path\to\modcheck-3.2.0-modded.jar" update
```

Without `--path`, `--instance`, or `INST_DIR`, the CLI cannot find the mods folder. The CLI uses the same download layer, mirrors, proxy rules and language setting as the GUI. The language comes from `modcheck.json` (or the system language on first launch); change it in the GUI's `Language` menu. Run `java -jar modcheck-3.2.0-modded.jar help` for the complete option list.

## Credits and AI use

ModCheck was created by RedLime and later maintained by tildejustin. This fork is maintained by Perxenate-Acid. The window title credits RedLime and tildejustin as the original authors.

The code changes, localization port, README and changelog in this fork were prepared with assistance from DeepSeek Harness (an AI coding assistant). The fork maintainer edited the translation table and makes the final decisions about what is released.
