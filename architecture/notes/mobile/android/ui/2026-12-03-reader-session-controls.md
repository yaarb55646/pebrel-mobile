# 阅读页复用原生终端与 Git 预览

## Status

Implemented in next54 local preview; automated delivery validation passed, device acceptance pending.

## Context

用户需要在手机阅读模式回答问题、工作中追加输入、使用高级控制、搜索消息并查看改动，
同时保留官方 Pebrel 桌面版。用户已明确选择：结构化接口尚未开放的操作在阅读页内打开
对应会话的终端面板。没有授权改电脑扩展或更换现有 Agent 托管方式。

## Evidence

- `mobile/protocol/bridge-policy.json` 已允许 pane.send_key/pane.prompt 与 git.status/git.diff。
- 当前 conversation.read 投影不含 Codex 异步问题的完整 questions；Pi HTTP 仅暴露基础 send/stop/answer。
- 已有 DesktopGit/GitScreen 支持真实工作区差异；阅读页此前没有对应入口。
- 旧 desktopInput 仅检查连接与输入授权，不能单靠它保证面板仍属于原 Agent session。
- 搜索 UI 的初始用例在旧实现因缺入口失败；原始记录位于本次 planning 目录。

## Decision

原生 Pi 问卷和桌面提示卡保留。缺失的控制能力通过当前会话的可见终端面板操作，
不解析终端文字来伪造结构化审批，也不自动发送快捷键/命令。用户主动输入遵循该 Agent 原生语义。

ReaderTerminalTarget 绑定电脑、连接代次、进程、窗格、Agent kind/session。
面板显示与输入队列逐次核验目标；失效后要求关闭刷新。常规终端输入调用不改变语义。
该目标必须匹配阅读页身份。每次面板观察使用独立标识，取得新画面后才允许输入；
退出观察立即撤销标识，实际 transport writer 持锁后再次检查身份与观察资格。
终端原始按键通道没有服务器按问题 ID 原子提交保证，因此此面板不被描述为完整原生问卷协议。

面板打开时暂停后台阅读正文轮询，终端仅在前台观察；关闭销毁观察/输入句柄并刷新阅读。
重连不重放写操作，阅读草稿与面板终端草稿隔离。搜索只处理现有有界消息集，按原消息 ID
展开必要分组并定位；复制/分享仅包含用户选中的已加载片段。
搜索状态跟随 Agent 身份，提交定位前再次比较，防止 SSH 原地换会话复用消息偏移。

Git 预览复用已有 controller 与目标身份，隐藏全部写操作。文案明确当前工作区差异包括
手动或其他会话修改；不声称这是当前 Agent 本轮的专属 diff。原独立 Git 页面保留原功能。

## Rejected alternatives

- 维护桌面私有补丁：不符合用户边界。
- 新建 App Server/SDK/Pi RPC 进程接管现有会话：接口存在不能证明可接管当前进程。
- 从正文猜审批和模型状态，或将 raw key 的成功当问题作答成功：缺身份及权威回执。
- 每个会话后台高频扫描文本：没有解决语义来源问题，还会增加耗电。
- 把 Git 工作区所有改动标记成本轮 Agent 的成果：缺少基线和修改归属证据。

## Consequences

高级控制的原生终端菜单随 Agent 版本变化；手机没有新增独立模型/用量仪表盘。
未知会话身份不开放面板；连接/会话变化需要用户重新打开。
搜索范围限已加载历史；错误过滤仅使用来源明确报告的错误，不根据自然语言猜测。

## Validation

相关回归：ConversationSearchTest、ReaderTerminalTargetTest、GitScreenTest 的预览用例，
DesktopRecoveryTest.readerTerminalInputRejectsSamePaneAfterAgentSessionReplacement。
保留原有问卷、布局、输入队列与 Git 回归。最终测试/构建证据见对应交付说明；源码测试
不代替实体手机键盘、后台、锁屏和终端菜单操作验收。

next54：74 套件 387 项中 384 通过、3 项既有环境跳过；lint、构建、声明源输入一致性、
APK 签名/原生内容/对齐检查通过。

## Supersedes

None. 补充此前能力盘点中遗漏的已有 Git 入口，不改变历史后台恢复决策。

## Revisit when

官方 Runtime 开放带会话/回合/问题身份的原生结构化控制，或用户明确改变电脑侧接入边界时，
按能力逐项替代终端操作面板，不维护两套会产生歧义的写入状态机。
