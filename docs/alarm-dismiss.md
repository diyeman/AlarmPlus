# AlarmPlus 如何跳过本次闹钟

目标是让指定闹钟在地点不匹配时安静地跳过本次，保留下一次重复提醒。目标手机的 APK 已提供更直接的路径，优先使用下文的原生「跳过一次」方法。尚未实测自动取消。

## 目标设备的静态分析

系统为 Android 17（API 37）、HyperOS OS4.0.8.0.XPBCNXM。实际提取的 `com.android.deskclock` 为 18.33.0（1306003300）。APK SHA-256 为 `5CCB8B368FFE9FF9F03F024B12BA55B177CF35148E091BAC74D093B39A48ABFB`。以下符号相对于此包名，已用 JADX 及 SDK dexdump 核对关键签名。原始 APK 和分析产物仅保存在本地 work 目录。

1. 闹钟列表关闭重复闹钟时，`alarm.AlarmClockFragment` 的单次关闭选项调用 `util.AlarmHelper.skipAlarmForOnce(Context, int)`，参数为闹钟 ID。即将响铃通知的 `AlarmReceiver` 处理 `action.alarm_cancel` 时也采用相同分支。单次闹钟走 `enableAlarm(context, id, false)`，班次和就寝另有流程。
2. `skipAlarmForOnce` 内部调用 `enableAlarmInternal(context, id, false, true)`，从数据库重读闹钟，写入 enabled=0 及 skiptime，清除贪睡后调用 `setNextAlert`。后者清理预告、重新选择下一条、注册系统闹钟。重复闹钟仍通过 skiptime 参与调度，过期后由时钟恢复。不要再手动调用一次重排。
3. **只能提前跳过。** `calculateAlarmTime` 在当前小时相同且目标分钟小于等于当前分钟时，会从下一天开始计算。到点后在 `handleAlarm(Alarm, boolean)` 中调用跳过可能误伤下一周期。原方法还负责前台通知、播放、贪睡清理与下次调度，因此仅观察它。
4. 真正执行前需重新读取目标 ID、类型、enabled、skipTime、是否正在贪睡和宿主计算的下次时间，并匹配计划时间与规则版本。先只支持当前用户的普通重复闹钟，排除负 ID、班次和就寝。状态不确定、位置过期、时间已过或系统没有及时唤醒时照常响。对同一实例去重，避免重排触发自身。不能依赖用户可能已关闭的提前通知。
5. `HandleSetAlarmActivity.handleDismissAlarm()` 只打开闹钟列表并返回成功。标准 Intent 在此版本无法完成目标。时钟清单没有定位权限，需由模块在用户明确授权后独立获取位置。
6. 编辑入口为 `alarm.SetAlarmController.initData(Alarm, Alarm, boolean, boolean)` 和 `saveAlarm(Alarm)`。后者返回 long 类型的时间值。新建时从 `AlarmHelper.addAlarm` 后的 alarm.id 或控制器 getAlarmId() 读取 ID，不能把返回时间当作 ID。编辑和删除可分别观察 `setAlarm` 与 `deleteAlarmInDb`。

## 18.33.0 真机验证（0.1.0-probe）

LSPosed 模块日志中的 28 条记录确认了编辑页初始化、新建、编辑、手动跳过、重新启用、进入响铃流程和关闭。未见 Hook 注册失败或回调异常。验证版只观察，未执行自动跳过。

- 同一条测试闹钟两次进入 `skipAlarmForOnce`。第一次距预定响铃约 44 秒，时钟改为登记另一条闹钟。约 10 秒后该测试闹钟被重新启用，重新登记时距触发约 34 秒。两次跳过后都有重新启用记录，尚不能据此验证保持跳过直至下次重复的行为。
- 编辑后的闹钟在预定分钟开始时进入 `AlarmKlaxon.start`，约 33 秒后收到 `dismissAlarm`。观察点都是后置回调，嵌套方法会先记录。未测量实际音频输出。
- `addAlarm` 和 `setAlarm` 的入参对象可带有未初始化的 time，导致探针显示很大的负数。保存时取对象的 id，计划时间应以 `enableAlert` 的第三个参数为准。不能用编辑对象的 time 安排位置判断。
- 同一 ID 和触发时间可多次登记。计划应按用户、闹钟 ID 和触发时间去重，编辑、关闭或重新启用后重新核对当前计划。

## 早期公开资料对照

| 时机 | 找到的入口 | 适用范围 |
| --- | --- | --- |
| 到点前 | Android 的 `AlarmClock.ACTION_DISMISS_ALARM` | 标准语义支持跳过一次。小米的实现存在差异，可能打开列表。 |
| 到点，准备开始提醒 | 小米 `AlarmService.handleAlarm(…)` | 有在此处重排再跳过当前调用的案例。需要逐版本确认时序与收尾。 |
| 已有正在响的闹钟 | 小米内部广播 `action.alarm_dismiss_additions`，或 `AlarmHelper.dismissAlarm(Context, Alarm)` | 适合关闭当前响铃，可能已出声、振动或弹出界面。 |

## 到点跳过的直接参考

[HyperAlarm 的适配说明][versions] 标明测试环境为 Android 16、HyperOS 3、小米时钟 18.28.0（1306002800）。其静默任务与地点判断不同，但都需要阻止本次提醒并保留下一次调度。

1. [在原方法执行前][hook]，它只处理 `com.android.deskclock.alarm.alert.AlarmService.handleAlarm` 返回 `void` 的重载，从参数里寻找宿主 `Alarm`。这比直接截断整个 `onStartCommand` 更便于区分具体闹钟。AlarmPlus 应先核对目标版本的具体签名。
2. [重排逻辑][reschedule] 通过 `alarm.daysOfWeek.isRepeatSet()` 识别重复闹钟，另外处理轮班。对重复闹钟，调用静态方法 `com.android.deskclock.util.AlarmHelper.setNextAlert(Context)` 后才跳过当前方法。[另一个时钟扩展][signature] 也按该签名查找方法。
3. **这个方法不接收闹钟 ID。** 它用于安排下一条提醒，当前跳过的对象由 `handleAlarm` 的参数确定。不能提前单独调用它来取消指定闹钟。参考实现把调用未抛异常当作成功，实际是否登记正确仍需跟踪。
4. 对一次性任务，该项目调用 `enableAlarm(context, id, false)`，随后尝试清理并直接删除记录。AlarmPlus 面向用户自己创建的闹钟，应遵循时钟原生的一次性闹钟保留策略，避免直接删除。未验证前仅观察。

## 关闭正在响的闹钟

[HyperWatchLink][broadcast] 和 [WearBridge][wear] 均读取 `AlarmService.getCurrentAlarm()`，取当前闹钟的整数 ID，通过时钟进程向 `com.android.deskclock` 定向发送内部广播。两份实现的[动作常量][actions]与[参数名][extras]一致。

| 字段 | 值 |
| --- | --- |
| 关闭 | `action.alarm_dismiss_additions` |
| 贪睡 | `action.alarm_snooze_additions` |
| 当前闹钟 ID | `intent.extra.console.alarm.id`（int） |

[接收端说明][receiver] 指出该版本使用未导出的动态接收器。应在时钟进程内核对当前用户、ID 和本次触发时间，排除计时器后再操作。广播发送成功只说明已发出，需要另外观察响铃停止与界面退出。不可假定它能提前取消尚未成为当前闹钟的任意 ID。

[WatchSync][direct] 还示范了直接调用 `AlarmHelper.dismissAlarm(context, alarm)`，并另外处理贪睡计数和 `notifyToFinishAlertUI(context)`。这为 [ClockWitness 观察到的关闭方法][witness] 提供了主动调用案例。多条闹钟相邻触发时，旧回调必须失效，避免关闭新闹钟。

## Android 标准接口的限制

- [官方文档][android] 从 API 23 起定义 Activity Intent `android.intent.action.DISMISS_ALARM`，要求 [`com.android.alarm.permission.SET_ALARM`][permission]。一次性闹钟停用，重复闹钟只跳过即将到来的那次。支持闹钟深链或[搜索条件][search]，没有跨厂商通用的整数 ID 参数。按时间或标签可能匹配多条并弹出选择页。
- [AOSP DeskClock][open] 会先启动时钟界面。[其实现][instance] 对已响或贪睡的实例执行结束处理，24 小时内尚未响铃的实例走预先关闭，再由[父闹钟处理逻辑][parent]决定停用或重排。24 小时限制是这份实现的行为。
- [LibreWrist PR #102][report] 的作者分析小米时钟 18.33.0 后报告，其 `DISMISS_ALARM` 回退路径只打开列表。该 PR 说明测试使用模拟器，没有在 HyperOS 真机上验证。不能据此推断所有版本都不支持。
- [`AlarmManager.cancel(PendingIntent)`][cancel] 取消匹配的系统调度，不负责维护时钟应用内的重复计划、通知和界面。不可单独用它实现本功能。

## 最小验证步骤

1. 先只记录 `ALARM_ALERT`、`handleAlarm`、`AlarmKlaxon.start`、`dismissAlarm`、`setNextAlert` 和 `setServiceAlarm` 的时序及闹钟 ID。比较正常响铃、手动关闭、原生提前关闭（若有）三条路径。
2. 在测试机上用一条普通重复闹钟模拟地点不匹配。确认跳过后无声、无振动、无全屏页、无残留服务和通知，开关仍开。核对下次登记时间，并实际等到下一周期正常响铃。仅检查系统显示的「下一个闹钟」容易受其他闹钟干扰。
3. 加入同分钟另一条应响的闹钟，交换先后顺序复测。再测贪睡、重启、一次性闹钟、计时器和班次。位置过期、对象不明、签名不符或重排失败时，保留原方法。

[versions]: https://github.com/Zoeicx/HyperAlarm/blob/f7a5e491d27eaf1e1b753c5c2c81486aeae868a7/README.md#L14-L21
[hook]: https://github.com/Zoeicx/HyperAlarm/blob/f7a5e491d27eaf1e1b753c5c2c81486aeae868a7/library/libhook/src/main/java/com/hyperalarm/alarm/hook/AlarmHooks.java#L133-L165
[reschedule]: https://github.com/Zoeicx/HyperAlarm/blob/f7a5e491d27eaf1e1b753c5c2c81486aeae868a7/library/libhook/src/main/java/com/hyperalarm/alarm/hook/AlarmHooks.java#L265-L331
[signature]: https://github.com/DaguDuiyuan/HyperAlarmPlus/blob/226ab7fe5dbac57023414aeb139b266680abbc53/app/src/main/java/com/dagu/hyperalarmplus/HookEnvironment.java#L78-L79
[broadcast]: https://github.com/w947913857/HyperWatchLink/blob/bb9306d8197bcb9bca1e26c6eb0a3143ac8126de/host-hyperos/src/main/java/io/github/hyperwatchlink/host/hyperos/hooks/DeskClockHook.kt#L443-L495
[actions]: https://github.com/w947913857/HyperWatchLink/blob/bb9306d8197bcb9bca1e26c6eb0a3143ac8126de/host-hyperos/src/main/java/io/github/hyperwatchlink/host/hyperos/hooks/DeskClockHook.kt#L528-L530
[receiver]: https://github.com/w947913857/HyperWatchLink/blob/bb9306d8197bcb9bca1e26c6eb0a3143ac8126de/host-hyperos/src/main/java/io/github/hyperwatchlink/host/hyperos/hooks/DeskClockHook.kt#L385-L394
[wear]: https://github.com/799953468/WearBrigde/blob/daf98202e20d7e5c2a7b7517f184dd3a99974732/app/src/main/java/com/alfred/wearbridge/hook/alarm/DeskClockAlarmHook.kt#L544-L566
[extras]: https://github.com/799953468/WearBrigde/blob/daf98202e20d7e5c2a7b7517f184dd3a99974732/app/src/main/java/com/alfred/wearbridge/hook/alarm/DeskClockAlarmHook.kt#L48-L50
[direct]: https://github.com/EricFL1998/WatchSync/blob/79b1cda293a5ba9f3637ddf05b0c39efd7a49901/app/src/main/java/io/github/watchsync/ClockBridge.java#L471-L491
[witness]: https://github.com/sora520/xiaomi-clock-witness/blob/1af0f9a8a55169a243dce7f9bbe650919303251d/module/app/src/main/java/com/clockwitness/hook/HookEntry.java#L185-L195
[android]: https://developer.android.com/reference/android/provider/AlarmClock#ACTION_DISMISS_ALARM
[permission]: https://developer.android.com/reference/android/Manifest.permission#SET_ALARM
[search]: https://developer.android.com/reference/android/provider/AlarmClock#EXTRA_ALARM_SEARCH_MODE
[open]: https://android.googlesource.com/platform/packages/apps/DeskClock/+/refs/heads/main/src/com/android/deskclock/HandleApiCalls.kt#86
[instance]: https://android.googlesource.com/platform/packages/apps/DeskClock/+/refs/heads/main/src/com/android/deskclock/HandleApiCalls.kt#510
[parent]: https://android.googlesource.com/platform/packages/apps/DeskClock/+/refs/heads/main/src/com/android/deskclock/alarms/AlarmStateManager.kt#305
[report]: https://github.com/LibreStatic/LibreWrist/pull/102
[cancel]: https://developer.android.com/reference/android/app/AlarmManager#cancel(android.app.PendingIntent)
