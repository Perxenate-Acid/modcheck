# Changelog

## 3.2.0-modded (2026-12-17)

First release of the modded fork. Based on upstream 3.2.0.

### Changes

- Added Gitee mirrors and fallback sources for metadata and mod downloads. Downloads now use explicit timeouts and retries, detect the system proxy, fall back to a direct connection, and can use `GITEE_TOKEN` / `GITEE_ACCESS_TOKEN` for a higher Gitee API quota. `raw.giteeusercontent.com` is resolved through AliDNS over HTTPS; other hosts fall back to it when system DNS fails.
- When a system proxy is detected, mod downloads try the original GitHub/Modrinth URLs first and keep the mirrors only as fallbacks. Direct connections still prefer mirrors.
- Update checks now use the Gitee release on direct connections and the GitHub release when a system proxy is detected. The Changelog release link follows the same source.
- Instance selection now detects the Minecraft version from Prism/MultiMC metadata or vanilla launcher profiles and selects it automatically. `Update existing mods` uses each instance's own version and reports failed mods with their reasons.
- Added automatic Set Spawn detection: Set Seed mode is selected when a selected instance has `setspawnmod`, and Random Seed is restored when it does not.
- Added non-blocking Fabric loader warnings. 1.14+ instances get guidance for their launcher settings; 1.3–1.13 instances get a link to Legacy Fabric.
- Added a Fabric API warning with a `Delete Fabric API` button. Deletion only happens after confirmation.
- Added an OptiFine warning for versions before 1.13, mentioning the 1.12 Oneshot SSG rule.
- Added Chunkcacher detection for Minecraft 1.16.1 and 1.15.2 in both Download and Update existing mods. It uses the same delete confirmation flow as ServerSideRNG.
- Added an English / Simplified Chinese language menu. UI text, dialogs, warnings, common Swing controls and known mod descriptions use the reviewed translations. The language choice is saved in `modcheck.json`.
- Added the mirror-lag notice at the top of the window.
- Centered the Run Type and operating system radio options. The two Optional checkboxes stay left-aligned.
- Changed the version to `3.2.0-modded`. The window title now credits RedLime and tildejustin as original authors and Perxenate_Acid as the fork maintainer.
- Restored the upstream CLI and connected it to the current download layer. CLI output uses the same English/Simplified Chinese language setting as the GUI. `--ranked` only syncs MCSR Ranked for 1.16.1, and the ranked jar uses the same Modrinth download path as other Modrinth mods. If every source fails, the installed ranked jar is left unchanged.
- Added an `Update Ranked` button when a selected instance has MCSR Ranked installed. Ranked downloads now use up to 24 parallel HTTP Range connections in 512 KiB chunks with a per-chunk timeout and show progress and estimated time remaining in a dedicated progress bar. If Range downloads are unavailable or fail, ModCheck falls back to the regular downloader.
- The Changelog and Check for updates menu items and the startup update check are temporarily disabled with `FeatureFlags.UPDATE_FEATURES_ENABLED = false`. The menu's release links and update-check endpoints point to this fork's releases on Gitee or GitHub, depending on the connection route. The update code is still present.

### AI use

Code changes, localization port and documentation for this release were prepared with assistance from DeepSeek Harness (an AI coding assistant). The fork maintainer edited the translation table and makes the final release decisions.

---

## 3.2.0-modded（2026-12-17）

这个改版的第一个版本，基于上游 3.2.0。

### 改动

- 为模组元数据和模组下载增加了 Gitee 镜像和备用来源。下载现在有明确的超时和重试，会检测系统代理、在失败时改走直连，也支持用 `GITEE_TOKEN` / `GITEE_ACCESS_TOKEN` 提高 Gitee API 的额度。`raw.giteeusercontent.com` 通过 AliDNS 的 HTTPS DNS 解析，其他域名在系统 DNS 失败时回退到它。
- 检测到系统代理时，下载模组会先尝试 GitHub/Modrinth 的原始地址，镜像只作为备用；直连时仍然优先使用镜像。
- 直连时更新检查读取 Gitee 发布，检测到系统代理时读取 GitHub 发布。`改版更新日志` 链接也使用同一来源。
- 选中实例时，会从 Prism/MultiMC 元数据或原版启动器配置中识别 Minecraft 版本并自动选中。`更新已安装模组` 会按每个实例自己的版本检查，并列出失败的模组和原因。
- 增加了 Set Spawn 自动检测：选中的实例里有 `setspawnmod` 时切到固定种子模式，没有时恢复到随机种子。
- 增加了不拦截操作的 Fabric 加载器提示。1.14 及以上会给出启动器实例设置的指引，1.3 到 1.13 会链接到 Legacy Fabric 的说明。
- 增加了 Fabric API 提示和 `删除 Fabric API` 按钮。只有确认后才会删除。
- 为 1.13 以前的版本增加了 OptiFine 提示，包含 1.12 Oneshot SSG 的规则。
- 在 Minecraft 1.16.1 和 1.15.2 的 `下载`、`更新已安装模组` 中都增加了 Chunkcacher 检测，使用与 ServerSideRNG 相同的删除确认流程。
- 增加了 English / 简体中文语言菜单。界面文字、对话框、警告、Swing 常用控件和已知模组说明使用审校后的译文。语言选择保存在 `modcheck.json`。
- 在窗口顶部增加了镜像延迟提示。
- 将侧栏的速通类型和操作系统单选项居中；`可选` 下的两个复选项保持左对齐。
- 版本号改为 `3.2.0-modded`。窗口标题现在注明原作者 RedLime 和 tildejustin，以及改版作者 Perxenate_Acid。
- 恢复上游 CLI，并接入当前的下载逻辑。CLI 输出沿用 GUI 的英文/简体中文语言设置。`--ranked` 只在 1.16.1 下同步 MCSR Ranked；ranked 的 jar 使用和其他 Modrinth 模组相同的下载线路。所有来源都失败时，不会改动已安装的 ranked jar。
- 所选实例中安装了 MCSR Ranked 时，主界面会显示 `更新 Ranked` 按钮。ranked 下载现在最多使用 24 路并行 HTTP Range 连接，按 512 KiB 分块，并设置单块超时；独立的进度条会显示进度和预计剩余时间。Range 下载不可用或失败时，会回退到普通下载逻辑。
- 通过 `FeatureFlags.UPDATE_FEATURES_ENABLED = false` 暂时关闭了 `改版更新日志`、`检查改版更新` 菜单项和启动时的更新检查。菜单里的发布链接和更新检查地址会按连接方式指向这个 fork 在 Gitee 或 GitHub 上的发布，更新相关代码仍然保留。

### AI 使用

这个版本的代码改动、翻译移植和文档在 DeepSeek Harness（AI 编程助手）的辅助下完成。翻译表由维护者修改，最终发布内容由维护者决定。
