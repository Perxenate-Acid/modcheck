# ModCheck（改版）
![ModCheck](https://cdn.7tv.app/emote/60eefb20119bd109472f7f4b/4x)

Minecraft 速通模组安装、更新工具。这个 fork 基于 [tildejustin/modcheck](https://github.com/tildejustin/modcheck)，由 [Perxenate-Acid](https://github.com/Perxenate-Acid) 维护；原项目作者是 RedLime。

[English](README.md) | 简体中文

当前发布版本：[3.2.0-modded](https://github.com/Perxenate-Acid/modcheck/releases/tag/3.2.0-modded)。

## 运行

```bash
java -jar modcheck-3.2.0-modded.jar
```

需要 Java 8 或更高版本，发布页的 jar 可以直接运行。这个改版只保留 GUI，传入的参数会被忽略；原版的命令行入口、`update` 命令和 `--ranked` 参数都已移除。

## 这个改版改了什么

### 下载与网络

- 模组列表优先读取 Gitee 镜像 `Perxenate_Acid/mcsr-meta`；失败时再试 `meta.mc.sr` 和 Gitee contents API。
- `legal-mods`、`mc_af-legal-mods` 的下载链接会改走对应的 Gitee 镜像；Modrinth 下载依次尝试全球 CDN、`mod.mcimirror.top` 和普通 CDN。
- Gitee raw 下载失败时，会通过 contents API 取同一个文件。匿名 API 有频率限制，设置 `GITEE_TOKEN` 或 `GITEE_ACCESS_TOKEN` 可使用个人令牌。
- 下载有超时和重试。系统配置了代理时先走代理，再尝试直连；`raw.giteeusercontent.com` 用 AliDNS 的 HTTPS DNS 解析，其他域名在系统 DNS 失败时才回退到它。
- 检测到系统代理时，下载模组会先试 GitHub 或 Modrinth 的原始地址，镜像只作为备用；没有代理时仍优先走镜像。
- 窗口顶部会显示一条提示：镜像和官方源可能有约一天的延迟。

### 实例与模组检查

- 选中实例目录后，会从 Prism/MultiMC 的实例信息或原版启动器的配置里识别 Minecraft 版本，并自动选中对应版本。`更新已安装模组` 按各实例自己的版本检查，失败时列出模组名和原因；`下载` 仍使用下拉框选中的版本。
- 选中实例里有 Set Spawn（`setspawnmod`）时，自动切换到固定种子模式；没有时切回随机种子。结果会显示在实例选择区域下方。
- 选中的实例没有配置好 Fabric 时，实例区域会给出不拦截操作的提示。Minecraft 1.14 及以上会说明是装了别的加载器还是没有加载器，并指向启动器的实例设置；1.3 到 1.13 会给出 Legacy Fabric 的 Prism/MultiMC 说明链接。ModCheck 不会安装或修改加载器，提示后仍然可以下载、更新。
- 实例的 mods 目录里发现 Fabric API 时，主界面会显示警告和 `删除 Fabric API` 按钮。只有点击按钮并在确认框中同意后才会删除。
- 为 1.13 以前的版本勾选 OptiFine 时，会显示 speedrun.com 规则提示，包括 1.12 Oneshot SSG 不能用 OptiFine。只是提示，不会阻止下载。
- Minecraft 1.16.1 和 1.15.2 下，`下载` 和 `更新已安装模组` 都会检查 Chunkcacher，并用与 ServerSideRNG 相同的确认流程询问是否删除。

### 语言与界面

- `语言` 菜单可在 English 和简体中文间切换，选择会写入 `modcheck.json`；首次启动按系统语言选择。
- 切换语言后，标签、菜单、按钮、状态文字、对话框、警告、Swing 的常用控件文字和已知模组说明都会更新。模组名称保持元数据原文；没有内置译文的模组显示原说明。
- 侧栏的速通类型和操作系统单选项已居中；`可选` 下的两个复选项仍保持左对齐。

### 更新与更新日志

- 版本号改为 `3.2.0-modded`。直连时，更新检查读取 Gitee 的发布；检测到系统代理时，改为读取 GitHub 的发布。`改版更新日志` 也打开同一来源上对应版本的发布页。
- `改版更新日志`、`检查改版更新` 菜单项和启动时的自动检查已暂时关闭。把 `FeatureFlags.UPDATE_FEATURES_ENABLED` 改成 `true` 就能恢复；更新相关代码仍在。
- 这个版本的全部改动见 [CHANGELOG.md](CHANGELOG.md)。

## 致谢与 AI 使用

ModCheck 原作者是 RedLime，之后由 tildejustin 维护。这个 fork 由 Perxenate-Acid 维护。窗口标题里也注明了这些作者。

这个 fork 的代码改动、翻译移植、README 和 changelog 在 DeepSeek Harness（AI 编程助手）的辅助下完成。翻译表由维护者修改，最终发布内容由维护者决定。
