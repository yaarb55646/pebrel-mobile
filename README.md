# Pebrel Mobile

**在 Android 手机上继续电脑里的 AI 编程会话。** 离开电脑后，你可以读完 Codex、Claude Code 或 Pi 的回复，查看当前工作区的改动，回到同一个终端继续操作。需要补充截图时，把图片传给电脑，核对草稿里的路径后再发送。

这是 [@yaarb55646](https://github.com/yaarb55646) 基于 [Kuddev/Pebrel v2.6.1](https://github.com/Kuddev/pebrel/tree/v2.6.1) 独立维护的非官方衍生版。

**Next60 源码预览** · Kotlin / Jetpack Compose · Node.js / TypeScript · Go

[本版贡献与测试](MOBILE-CHANGES.md) · [Pi 配对与文件收发](mobile/pi-reader/README.md) · [内置 Tailscale](mobile/tailnet/README.md) · [与上游基线的差异](https://github.com/yaarb55646/pebrel-mobile/compare/5eb7190dc099f0e5c3b8b679e39e54b885658e8e...main)

<p align="center">
  <img src="docs/screenshots/mobile-next60-sessions.png" alt="手机会话列表中的 Codex、Claude Code 和 Pi" width="31%" />
  <img src="docs/screenshots/mobile-next60-pi-tasks.png" alt="Pi 阅读页与展开的任务进度" width="31%" />
  <img src="docs/screenshots/mobile-next60-codex-tool.png" alt="Codex 回复中展开的工具调用和返回结果" width="31%" />
</p>

<p align="center"><sub>会话列表 · Pi 任务进度 · Codex 工具调用<br />使用 Next60 的 Compose 组件和模拟会话在 Robolectric 中渲染。</sub></p>

## 用手机接着做什么

| 场景 | 手机上可以做的事 |
| --- | --- |
| 电脑上同时跑着几个任务 | 从会话列表打开目标窗格。多个 Pi 进程共用一次配对，按窗格和会话分发请求。 |
| 想快速看完一段长回复 | 折叠工具调用，搜索已加载的消息和工具输出，回到上次阅读位置。在本机桌面会话里还可预览工作区 Git 差异。 |
| 任务需要你做选择 | 在受支持的 Pi 问卷中选择或填写答案。Codex 提问记录可以在阅读页查看，作答仍需进入同会话终端。 |
| 需要传一张截图或取回报告 | 在阅读页打开「收发文件」。大于 64 KiB 的文件分块上传，进度按电脑回执更新。中断后可以手动重试，单文件上限 10 MiB。 |

## 从哪里开始

- **查看实现**　从[贡献说明](MOBILE-CHANGES.md)按场景跳到源码、测试和设计记录。上游已提供桌面终端和 Android 客户端。本版主要改动集中在移动阅读、会话控制、网络连接和配套 Pi 扩展。
- **在电脑上试跑**　在 Windows 上先运行下面的测试，只需要 Node.js 24 和 PowerShell 7.4+。它使用本机回环地址和临时配对目录，验证传输和多会话路由，无需手机、模型 API Key 或真实对话。
- **连接真机**　需要配套的 Android 客户端和已配对的 Pebrel 电脑。使用 Pi 阅读或文件收发时，按[扩展说明](mobile/pi-reader/README.md)配置电脑上的 Pi。Codex 和 Claude Code 的文件收发也依赖运行中的 Pi 扩展。所有持有同一配对的客户端共用发件箱，请只放准备分享的文件。

在仓库根目录的 PowerShell 中执行以下命令。

```powershell
$testRoot = Join-Path $PWD ("tmp/reader-" + [guid]::NewGuid().ToString("N"))
pwsh -File mobile/pi-reader/setup.ps1 -ConfigureOnly -Address 127.0.0.1 -Port 47638 -AgentDirectory $testRoot
if ($LASTEXITCODE) { throw "Test configuration failed" }
$env:PI_READER_TEST_CONFIG = Join-Path $testRoot "mobile-reader"
node --test --test-concurrency=1 mobile/pi-reader/files.test.mjs mobile/pi-reader/router.test.mjs
```

## 版本与许可

2026-12-20 整理公开的 Next60 源码，包含 2026-12-15 的分块上传和阅读连接恢复改动。本仓库只提供源码。Next60 真机断网重连和上传体验仍待验证。请勿将仓库内公开的预览签名用于正式应用。

沿用上游 [GNU GPL v3](LICENSE)。保留原作者、贡献历史和[第三方声明](THIRD-PARTY-NOTICES)，另见 [Android 组件许可](mobile/android/third_party/THIRD-PARTY-NOTICES.md)及[图标来源](mobile/android/third_party/AGENT-ICONS.md)。

<details>
<summary>上游桌面项目与英文介绍</summary>

<h1 align="center">Pebrel</h1>

[Pebrel (formerly Nebula)](https://github.com/Kuddev/pebrel) provides the desktop terminal, SSH workspace and original Android client. [Upstream releases](https://github.com/Kuddev/pebrel/releases) are maintained by the original project.

This independent Android fork adds a mobile reader for live coding sessions, multi-process Pi routing, a terminal panel tied to the selected session, embedded Tailscale connectivity and paired file exchange. [Explore the changes](MOBILE-CHANGES.md) or [read the original project overview](https://github.com/Kuddev/pebrel/blob/v2.6.1/README.md).

</details>
