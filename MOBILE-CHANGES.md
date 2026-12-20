# Pebrel Mobile 的改动与验证

[返回首页](README.md) · [上游基线](https://github.com/Kuddev/pebrel/commit/5eb7190dc099f0e5c3b8b679e39e54b885658e8e) · [完整差异](https://github.com/yaarb55646/pebrel-mobile/compare/5eb7190dc099f0e5c3b8b679e39e54b885658e8e...main)

Kuddev 和上游贡献者提供了 Pebrel 桌面终端、Android 客户端、配对、终端控制和 Git 查询等基础功能。@yaarb55646 从 v2.6.1 开始维护移动端定制。2026-12-20 将截至 Next60 的改动整理为公开源码快照，基线以前保留上游 Git 历史。

## 从一个问题看实现

### 电脑上开了三个 Pi，手机的消息会送到哪个窗口？

多个进程争用同一个端口时，第二个 Pi 曾经无法提供阅读服务。现在每个 Pi 进程在本机回环地址运行自己的服务，其中一个进程接收手机请求。它根据窗格和会话标识查找唯一匹配项。匹配不明确时拒绝操作，入口进程退出后其余进程尝试接替。

真正执行操作前还会核对当前会话和代次。相同请求号和内容可复用回执，同号不同内容会被拒绝。连接恢复后不会自动重发消息、回答或停止操作。

[分发逻辑](mobile/pi-reader/router.mjs) · [操作与去重](mobile/pi-reader/actions.mjs) · [多进程测试](mobile/pi-reader/router.test.mjs) · [设计取舍](architecture/notes/mobile/pi-reader/2026-11-30-shared-reader-routing.md)

### 上传截图一半时断网，恢复后还能继续吗？

Next59 曾在真机上传 512 KiB 文件时遇到连接中断。阅读连接重建会一起销毁传输面板。Next60 按原会话保留面板，暂停正文轮询，把大文件拆成 64 KiB 的块。电脑确认字节数后手机才更新进度。全部收到后校验长度和 SHA-256，原会话仍可输入时才把路径加入草稿。

保留面板后可手动重试。电脑最多保留两份未完成上传，空闲五分钟后释放。进程切换、关闭面板或过期后，可能需要重新选择文件。

[Android 上传](mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/connection/PiFiles.kt) · [电脑端处理](mobile/pi-reader/files.mjs) · [中断与冲突测试](mobile/pi-reader/files.test.mjs) · [重连设计](architecture/notes/mobile/pi-reader/2026-12-15-upload-reconnect.md)

## 其他移动端改动

| 功能 | 主要改动 | 源码与验证 |
| --- | --- | --- |
| 阅读与检索 | 按已加载的消息、工具输入和结果搜索，定位后展开。保留有限历史窗口和阅读位置。 | [检索](mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/ui/ConversationSearch.kt) · [测试](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/ui/ConversationSearchTest.kt) |
| 会话控制 | 在阅读页打开同会话终端，重新确认目标、授权与新画面，关闭时撤销观察。Git 预览复用上游只读查询。 | [目标绑定](mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/connection/ReaderTerminalTarget.kt) · [测试](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/connection/ReaderTerminalTargetTest.kt) |
| Pi 问卷 | 对接支持的问卷插件，处理多选、自定义答案、回执以及电脑先作答后的失效。 | [交互逻辑](mobile/pi-reader/interactions.mjs) · [测试](mobile/pi-reader/interactions.test.mjs) |
| 内置网络 | 用 Go tsnet 为应用建立独立节点，连接指定的 Tailscale IPv4 目标，保留原服务的 TLS 校验和配对。 | [Go 节点](mobile/tailnet/node.go) · [Android 路由测试](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/connection/TailnetSocketsTest.kt) |
| 后台恢复 | 区分连接恢复、读取恢复和用户写入，保留用户主动关闭连接的选择。 | [设计记录](architecture/notes/mobile/android/session/2026-12-02-tailnet-background-recovery.md) · [测试](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/session/SessionServiceRecoveryTest.kt) |

仓库保留了早期桌面 Pi 会话读取实验。上述 Pi 阅读流程使用[独立扩展](mobile/pi-reader/README.md)，可以配合官方 Windows 桌面版使用。各 Agent 的问卷、审批和排队能力取决于实际连接的接口。

## 验证与构建入口

- 用[首页示例](README.md)运行文件和多进程测试。要覆盖离线 Pi 加载与会话切换，按[扩展测试说明](mobile/pi-reader/README.md#限制与测试)准备隔离目录。
- Android 项目在 [mobile/android](mobile/android)。工具版本和原生依赖步骤见[上游 Android 工作流](.github/workflows/android-release.yml)。本版还需先按 [Tailnet 构建说明](mobile/tailnet/README.md#build)生成 AAR 和许可文件。生成的二进制文件未纳入版本控制。
- 准备好依赖后，在仓库根目录运行 `gradle -p mobile/android :app:testDebugUnitTest`。桌面桥接测试使用 `node --test scripts/tests/test_pi_bridge.mjs`，交付检查器测试使用 `python -m unittest scripts.tests.test_android_delivery`。
- [Android 预览签名配置](mobile/android/app/build.gradle.kts)沿用上游的公开测试身份。构建脚本中的默认版本来自上游，Next60 对应的 Gradle 参数为 `-PpebrelVersionCode=60 -PpebrelVersionName=2.6.1-notify-next60`。

## 2026-12-20 本地复核

| 检查 | 结果 | 覆盖范围 |
| --- | --- | --- |
| Android JVM | 86 个套件，458 项通过，3 项跳过，0 项失败 | 使用现有原生依赖，重新执行 Debug 单元测试。Windows 环境跳过 3 项依赖 tmux 或 shell 的测试。 |
| Pi 阅读扩展 | 17 项通过 | 包括回环 HTTPS、多进程接替、文件分块重试和 Pi 离线加载。未运行单独的原生问卷插件套件。 |
| 桌面 Pi 桥接 | 17 项通过 | 会话标识、事件处理和终止状态。 |
| Go 网络模块 | 通过 | 校验允许连接的目标地址和端口范围。 |
| 本地交付检查器 | 35 项通过 | 检查器自身的测试用例。 |

本次复核未重新构建 APK，未在真机上验证 Next60 上传中断后的重试、网络切换或后台耗电。以上结果仅对应本次源码快照和测试环境。

## 界面示例来源

首页三张图由 [Next60 源码](https://github.com/yaarb55646/pebrel-mobile/commit/a576f3af246209cc5dd386255dd23366fe67d469)在 Robolectric API 28 原生绘图模式下生成。示例复用[会话首页](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/ui/AgentHomeVisualTest.kt)、[Pi 任务](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/ui/PiReaderLayoutTest.kt)和 [Codex 阅读页](mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/ui/ReaderRedesignTest.kt)的模拟数据与交互，在临时测试中加上应用主题和背景 Surface，按 390 × 844 的画布捕获。图片仅展示布局，真机键盘、流畅度和网络行为需另行验证。
