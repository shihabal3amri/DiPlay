# 先锋方向盘切歌输入

适用于已识别并开启先锋适配的凯美瑞车机。方向盘前后曲只使用 DiPlay 注册的 PAL 监听。音量、语音键和蓝牙遥控器不参与切歌识别。

## 事件与手势

```text
方向盘 → PAL cabin → PalSteeringWheelInputAdapter → VehicleMediaRuntime
       → 当前 CarPlay 会话 → iPhone
```

注册监听时从 SDK 的 `CabinKeyEvent` 读取常量。当前版本的方向盘来源为 1，上一曲为 8，下一曲为 9。普通按键和长按回调统一处理。每个方向键独立记录最近一次按下的 `downTime`，同一次按压最多发出一个命令。

| PAL 动作 | 处理 |
| --- | --- |
| DOWN (1) | 记录按下，重复按下不重置时间，不切歌。 |
| UP (2) | 仅处理与当前按下配对的松开，短按切一首。 |
| LONG_PRESS (3) | 结束本次按压，不切歌，后续松开和点击也不切歌。 |
| CLICK (4) | 接受 SDK 独立报告的短按，同一次按压已结束时忽略。 |

PAL 兼容路径会把部分长按和点击转成 UP。使用事件自带的 `eventTime - downTime`（毫秒）与车机系统 `ViewConfiguration.getLongPressTimeout()` 比较，达到阈值即视为长按。忽略时间倒置、迟到、重复和非方向盘事件。长按不映射到快进、快退或切歌。

## 会话与中转

启动时预热 SDK，只有活动 CarPlay 会话接收命令。断开、更换会话或 PAL 断线时取消未完成的按压。旧监听的回调不能进入新监听，派发时再检查会话版本。

凯美瑞适配会话期间，由 PAL 独占前后曲硬件键。前台窗口与 Android 媒体会话消费 `MEDIA_NEXT`、`MEDIA_PREVIOUS` 的按键副本，避免在按下时提前切歌。仅发送这两个 Android 键码的外接设备也不会触发切歌。媒体控制器显式的上一曲、下一曲命令仍可使用。控制器日志区分 `vehicle_pal` 与 `vehicle_companion`。

改版爱趣听的 Binder code 2 只在按下时发来中转，缺少松开和长按信息。DiPlay 确认收到但不派发，即使直连注册失败也不使用它触发切歌。code 1 的界面命令仍正常处理。PAL 不可用时，方向盘切歌不可用。

## 诊断与验收

使用 `pioneer-adapter/tools/diplay_debug.py --adb status` 查看 `steeringWheel`。核对 `registered`、`accepting`、`lastKey`、`lastAction`、`lastDurationMs`、`lastDecision`、`directEvents` 和 `relayedWheelEventsIgnored`。日志中的 `queued=true` 仅表示命令进入发送队列。

停车连接后，分别短按上一曲、下一曲各三次，核对 iPhone 每次只换一首。快速连按两次应切两首。长按至超过系统阈值再松开，按下和松开均不得切歌。按住时断开并重连，松开不得切歌。安装改版爱趣听时重复验证，确认中转不触发额外命令。

## 凯美瑞语音长按

在车辆的方向盘按键设置中打开“方向盘 Siri 按键”和“仅长按打开 Siri”，关闭“双击触发 Siri”。该模式只在凯美瑞适配开启、CarPlay 已连接且没有通话时生效。双击模式优先。保留 DiPlay 的包名和原车微信。

* PAL 监听方向盘来源的 ASSISTANT（7）和 MESSAGING（6）。明确的 LONG_PRESS 或达到系统长按阈值时请求 Siri。普通点击、短按和退出事件不触发。消息键编号本身不能证明长按。
* Android 方向盘按键服务和前台窗口处理系统语音键或用户学到的 Siri 键。不认识的键可在方向盘按键服务中学习。按下和短按放行，确认长按且 Siri 请求入队后消费后续重复和松开。按键服务需要用户开启无障碍权限，PAL 路径无需该权限。
* 同次按压的 PAL 与 Android 通知合并。会话更换、取消、通话期间不向新会话转发旧按压。仅在活动会话内发出请求，无需把应用切到前台。

停车验收时记录短按和长按各一次的 PAL 来源、键值、动作、时长、Android 是否消费以及 Siri 请求结果。检查前台和后台是否只唤醒一次，微信是否弹出，Siri 是否收音。再验证未连接、通话和中途断开。PAL 监听没有消费返回值，若固件自行启动微信，或在 Android 可拦截事件前启动微信，此路径不能阻止它。不得通过检测微信前台、禁用微信或终止其进程推断按键。
