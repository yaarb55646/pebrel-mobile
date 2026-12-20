# 手机终端本地历史与显式远端滚轮

## Status

2026-12-04，next57 已实现并完成聚焦回归；完整交付以版本说明为准。用户确认普通历史多页缓存、预加载和浏览/控制分离，并追加阅读页内终端的重复控件、配色及键盘布局修复。

## Context

左右平移已在手机本地完成；上下滑出收到的网格后，旧手势可能转成远端滚轮。普通主屏可通过既有只读历史接口独立浏览；备用屏由实际程序拥有内容，不能把当前屏幕快照拼成完整程序历史。

阅读页内终端此前复用完整终端页面：外层手机主题包着远端主题控件，额外快捷键与输入工具栏重复。全屏 Dialog 未明确关闭系统 fitting，同时布局申请安全区/IME，会把窗口与 Compose 的键盘布局责任混在一起。

## Evidence

- `TerminalSnapshotView.kt` 中的边缘滚轮与普通历史分支。参见[浏览与远端控制回归测试](../../../../../mobile/android/app/src/test/java/io/github/kuddev/pebrel/mobile/ui/TerminalSnapshotViewTest.kt)。
- [历史读取](../../../../../mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/session/SessionRepository.kt) 复用已协商的 screen_history；每次网络页仍受原协议限制。
- 用户两张截图分别显示重复的 Shift+←、浅色外框与深色控件混用，以及键盘上方大空白。截图本身不能证明唯一的 IME 根因。
- Android [DialogProperties](https://developer.android.com/reference/kotlin/androidx/compose/ui/window/DialogProperties) 明确说明 decorFitsSystemWindows=false 与 WindowInsets、不同 Android 版本的软键盘调整模式的关系。

## Decision

- 前台终端观察拥有 [DesktopHistoryReader](../../../../../mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/connection/DesktopHistoryReader.kt)，所有读取串行，取消后不发布晚结果。观察结束释放读取器，保留最后有界画面和物理行位置供同 owner 恢复；不建立所有会话后台预取。
- [DesktopTerminalHistory](../../../../../mobile/android/app/src/main/java/io/github/kuddev/pebrel/mobile/connection/DesktopTerminalHistory.kt) 按物理行号合并重叠页，保留换行、颜色与光标。仅展示包含视口的连续区间，缺口不能伪装为相邻内容。
- 缓存同时限制 800 行和约 4 MiB 行负载（数组、字符串与行记录估算）；这不是整个应用堆内存上限。优先保留当前可见范围，淘汰较远内容。重置、几何变化和备用屏转换失效旧行。
- View 报告桌面物理行坐标；手机重排后的视觉行不直接用于网络请求。需求页优先于预取，附近内容足够后停止扩展，手势在缓存内不逐帧唤醒网络。
- 预取记账有 16 项上限，按视口累计位移重新评估，不能因某次预取页随后被淘汰而永久卡边。失败提供重试并限制自动预取重试频率；部分实时页不冒充光标隐藏的完整证据。
- 读取归属 readOwner 与新观察验证 observation 分开：错误/只读画面可见不代表允许输入。归属包含电脑、桌面进程、连接代次、窗格及面板观察；新连接清旧画面/位置，旧回调被拒绝。同 owner 后台重建先读保存位置，新 View 在尺寸和内容就绪后恢复跟随意图。
- 默认本地浏览；只有显式远端滚轮模式可向同窗格发送 wheel。滚轮队列与键盘队列分开，返回浏览时取消尚未发送的滚轮。已发往电脑的操作不能撤回。
- 嵌入阅读面板时，控件使用手机主题、隐藏重复终端标题，快捷键并入既有工具栏。终端正文保留真实颜色。全屏 Dialog 由 Compose 的 safeDrawing 统一处理安全区和键盘。

## Rejected alternatives

- 无限保存屏幕快照或按文本去重拼接：全屏重绘、进度条与重复行会产生假历史。
- 所有滑动均转成远端滚轮：移动电脑画面，交互受往返和重绘延迟影响。
- 仅扩大单页协议或加快轮询：没有解决视口所有权，还增加传输和分配成本。
- 只取消所有远端滚轮：会失去全屏程序实际翻页能力。
- 对所有终端自动改成手机主题：会改变终端内容颜色语义，本次仅统一面板控件。

## Consequences

已缓存内容可以独立于请求完成而滚动；新历史页、全屏程序操作仍依赖网络。缓存不写磁盘，不跨新连接继承画面身份或发送权限；同观察恢复也需要重新取页验证。底层缺少独立全屏历史时明确提示，只保留当前网格与显式控制。

## Validation

缓存/取消/重试、手势、连接和真实 Compose 控件回归在本机执行；全套测试、lint、APK 签名/来源及设备边界以本次版本交付记录为准。模拟 IME 与原生 Canvas 不等于真机键盘、帧率或后台验收。

## Supersedes

None。扩展既有终端历史读取，不改变阅读消息的历史窗口。

## Revisit when

桌面提供每个观察者的流式历史增量、明确 buffer generation 或全屏应用独立视口时重新评估；若真机数据显示主线程重排仍是瓶颈，再按实际帧耗时优化投影缓存。
