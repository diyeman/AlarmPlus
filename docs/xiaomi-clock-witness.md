# AlarmPlus 开发调研｜小米时钟的位置条件

**建议先做只读验证。** 在闹钟到点时识别它，记录位置规则会让它响铃还是跳过，保留时钟的原有行为。等确认单条闹钟的保存流程、跳过后的状态更新和下次调度，再启用实际控制。

调研基于 [sora520/xiaomi-clock-witness v1.1][release]，源码对应 [`1af0f9a8`][source]。上游只报告在 **HyperOS 4 Beta、小米时钟 18.17.0（versionCode 1306001700）** 上测试过。本次只核对了公开源码和发布记录，尚未检查目标手机的时钟 APK 或做真机测试。

暂按「到设定时间时，只有在指定地点才响」设计。进入地点时立即提醒属于另一种触发方式，需要另行设计。

后续调研见 [如何跳过本次闹钟](alarm-dismiss.md)。小米时钟 18.28.0 有在 `handleAlarm` 处理重复闹钟的公开案例，已响铃时另有按 ID 关闭的内部广播。

## 可用的 Hook 位置

下表的类名和 action 省略统一前缀 `com.android.deskclock.`。`Alarm` 指宿主的 `com.android.deskclock.Alarm`。前后时机均为上游实际注册方式，详见 [HookEntry 的类名和触发流程][trigger]、[结束流程][end] 及 [播放回调][audio]。

| 环节 | 上游方法与时机 | AlarmPlus 可用信息 |
| --- | --- | --- |
| 登记 | `util.AlarmUtils.setServiceAlarm(Context, long, Intent)` 后 | 第二个参数为计划触发时间。可用于对照下次调度，登记时的位置无法代表响铃时的位置。 |
| 到点 | `alarm.alert.AlarmService.onStartCommand(Intent, int, int)` 前 | 先检查 action，再解析闹钟。适合读取已准备好的规则和位置判断结果。 |
| 开始提醒 | `alarm.alert.AlarmKlaxon.start(Context, Alarm)` 后 | 对照实际进入提醒流程的闹钟 ID 和时间。单凭此回调无法确认声音播放成功。 |
| 播放 | `alarm.alert.*PlaybackDelegate.play(Context, Uri, Alarm)` 后 | 返回布尔值。上游分别监听默认、天气、小爱和独立的计时器播放实现。只控制声音可能留下振动、通知和全屏界面。 |
| 贪睡或关闭 | `util.AlarmHelper.snoozeAlarm(Context, Alarm, int)`、`dismissAlarm(Context, Alarm)` 前 | 跟踪贪睡重排和用户关闭。上游没有验证在响铃前主动调用关闭的效果。 |
| 超时和清理 | `alarm.alert.AlarmService.handleAlertTimeout(Alarm)`、`alarm.alert.AlarmKlaxon.stop(Context)`、`AlarmService.onDestroy()` 前 | 比较普通关闭与跳过后的服务状态。上游对 stop 还会检查 `mAudioStarted`。 |

### 怎样识别同一个闹钟

1. 只处理 `com.android.deskclock.ALARM_ALERT`。空 Intent、`TIMER_ALERT` 和其他 action 直接交还宿主。
2. 用宿主 ClassLoader 找到 `com.android.deskclock.util.AlarmHelper`，调用其静态方法 [`parseAlarmFromRawDataIntent(Intent)`][parse]。读取后只保留必要字段，避免跨线程持有宿主对象。
3. [AlarmInfo][fields] 读取 `id`、`time`（毫秒时间戳）、`hour`、`minutes`、`label`、`type`、`vibrate`、`silent`、`alert`。按上游注释，`id == -2` 为计时器，`type == 0` 为普通闹钟，`type == 2` 为班次闹钟。
4. **区分字段缺失与真实值。** 上游读不到 `type` 时也返回 0，读不到 `id` 时返回 `Integer.MIN_VALUE`（与其就寝常量共用）。AlarmPlus 应单独标记读取失败。首版只处理已确认的普通闹钟，未知类型和特殊 ID 均照常响铃。
5. 规则先按用户与宿主闹钟 ID 关联，时间和标签仅用于展示。一次触发另用 ID 加计划时间关联，实测贪睡时是否产生新时间。验证编辑、删除重建及 ID 复用，避免旧规则套到新闹钟。上游 [Recorder][session] 只维护一个当前会话和一个待响事件，两个同分钟闹钟需要单独验证。

## 设置入口与权限边界

- **全局入口可参考。** 上游在 [`settings.AlarmSettingsFragment.onCreatePreferences(Bundle, String)` 后][settings] 追加设置项。通过宿主 ClassLoader 优先创建 `miuix.preference.BasePreference`，回退到 `androidx.preference.Preference`，用独立 key 去重。点击后带标记启动 `settings.SettingsActivity`，在其 `onCreate` 后向 [`android.R.id.content`][page] 添加页面。适合「闹钟增强 → 地点管理」。
- **单条闹钟入口待定位。** 参考项目没有实现单条闹钟编辑。需从目标 APK 跟踪新建与编辑页如何加载、保存和删除 `Alarm`。新增时先保留草稿，拿到正式 ID 且保存成功后再绑定。取消编辑不改变规则，删除成功后清理关联。
- **定位权限按进程身份区分。** 注入代码使用时钟的应用身份，给模块授予定位权限不会自动授权时钟。建议由 AlarmPlus 在用户授权下准备位置判断，先验证后台更新、锁屏、重启和省电限制。只向已验证的时钟调用方提供必要的结果和有效期，避免共享原始坐标。
- **存储需重新设计。** 上游把记录写在时钟私有目录，并尝试向模块 [Provider 同步副本][storage]。其 [Manifest][manifest] 声明了导出的 Provider。位置规则建议保存在模块私有目录，限制跨应用接口的调用方，不向日志写入坐标、地点名称或闹钟标签。

## 位置判断与跳过策略（建议）

到点时直接读取已就绪的结果，避免在服务回调里等待 GPS、网络或跨进程请求。结果绑定闹钟、规则版本和有效期，重启、改规则或撤权后作废。没有可靠结果时，**让原闹钟照常响**。

| 情况 | 建议行为 |
| --- | --- |
| 未配置、权限不足、位置过期、精度不足、版本未知或解析异常 | 照常响铃 |
| 位置确定在指定范围内，或精度范围与边界相交 | 照常响铃 |
| 新鲜且精度合格的位置明确在范围外 | 观察阶段记为「预计跳过」。验证宿主收尾流程后才跳过本次 |

可用 `距离 − 水平精度半径 > 设定半径` 作为范围外的初筛条件。水平精度是估计值，需结合真机测试确定最大位置年龄、最大容许误差和边界余量。

**关键风险在于时钟如何结束本次提醒。** 上游只观察事件。直接让 `onStartCommand` 提前返回可能绕过状态更新或下一次调度。应沿目标版本的正常关闭路径核对一次性闹钟停用、重复闹钟重排、通知与服务清理，并确认不会关闭另一条正在响的闹钟。找不到可靠路径时保持只读。

## 首轮真机验证

先用 `adb shell dumpsys package com.android.deskclock` 核对 versionName、versionCode、进程与权限，再用 `adb shell pm path com.android.deskclock` 确认目标 APK 路径。以下均为待验证项。

| 测试 | 通过条件 |
| --- | --- |
| 只读跟踪登记、到点、开始、关闭、下次登记 | 能关联每次触发，未配置规则时与禁用模块的表现一致 |
| 新建、取消、改时间、删除重建、同分钟两条闹钟 | 规则不丢失、不串用，不误处理另一个闹钟 |
| 范围内外、边界、撤权、缓存过期、锁屏、重启未解锁 | 只有明确在范围外且规则有效时才判为预计跳过 |
| 一次性、重复、贪睡、计时器、班次、就寝 | 特殊类型不受影响。明确贪睡是否沿用首次判断后再开放支持 |
| 开启跳过后的回归 | 跳过时无声、无振动、无残留全屏页或响铃通知，服务正常结束，下一次重复闹钟实际响起 |

## 工程参考

上游使用传统 Xposed Java API，通过 [`assets/xposed_init`][entry] 加载 `IXposedHookLoadPackage`。Manifest 推荐作用域为 `com.android.deskclock`，声明 Xposed 最低版本 93、minSdk 26、targetSdk 36。[构建流程][build] 使用 JDK 17、Java 8 源码级别、SDK 36 和编译期 `api-82.jar`，通过 aapt2、javac、d8 等工具打包。编译用 API 包版本与运行时最低版本是两个设置。上游没有提供 Gradle 工程。

上游为 [MIT 许可][license]，版权为 © 2026 kaku.ki。后续如复制或改编其代码，需按许可保留版权与许可声明。本次仅整理调研笔记。

[release]: https://github.com/sora520/xiaomi-clock-witness/releases/tag/v1.1
[source]: https://github.com/sora520/xiaomi-clock-witness/tree/1af0f9a8a55169a243dce7f9bbe650919303251d
[trigger]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L18-L120
[end]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L122-L210
[audio]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L332-L357
[parse]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L364-L376
[fields]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/AlarmInfo.java#L9-L76
[session]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/Recorder.java#L46-L134
[settings]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L225-L330
[page]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HistoryUi.java#L53-L82
[storage]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/Recorder.java#L379-L398
[manifest]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/AndroidManifest.xml#L5-L28
[entry]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/assets/xposed_init
[build]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/.github/workflows/release.yml#L20-L105
[license]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/LICENSE
