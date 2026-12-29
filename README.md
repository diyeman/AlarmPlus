# 闹钟增强 · AlarmPlus

`0.2.1-beta` 为小米时钟 18.33.0（1306003300）增加「位置限制」。默认不限制，只有用户逐条设置并保存的普通闹钟才会参与判断。本版尚需真机验证，请先用非重要闹钟试用。

## 使用

1. 在 LSPosed 启用「闹钟增强」，仅勾选时钟 `com.android.deskclock`。更新模块后重新启动时钟进程。模块没有桌面图标。
2. 新建或编辑一条普通闹钟，在「重复」下面点「位置限制」。选择「仅在范围内响铃」或「仅在范围外响铃」。
3. 点「在小米地图上选择」，搜索并确认地点。也可使用当前位置、Android 地址服务或手填 WGS-84 纬度和经度。半径默认 500 米，可选 50 至 50,000 米。
4. 由 AlarmPlus 请求精确定位，再到应用权限里把位置信息设为「始终允许」。系统地图可能单独请求定位。地图选择只确定地点，响铃前由 AlarmPlus 获取一次系统定位。
5. 「测试当前位置」会给出距离、水平精度与预计结果，不修改闹钟。点「完成」后回到时钟，保存闹钟才会应用条件。改成「不限制」并保存可移除规则。

## 调度与隐私

- 不持续跟踪进出地点。通常在响铃前约 60 秒检查。保存时如果只剩 6 至 60 秒，直接在后台执行检查，最多等待定位 5.5 秒，并随剩余时间缩短等待。剩余不足 6 秒不再发起新检查，最终核对不足 5 秒不执行跳过，以免误跳过下一周期。系统省电限制可能导致检查延迟。
- 定位超过两分钟、水平精度差于 100 米、精度范围与边界相交、无可靠判断、权限不足或闹钟状态变化时保留原响铃。尚未解锁的重启阶段、贪睡、计时器、班次和就寝不执行位置跳过。定位和地图服务的实际精度以设备为准。
- 条件不符时，普通重复闹钟使用原生 `skipAlarmForOnce`，一次性闹钟使用原生关闭开关。已经跳过的实例不会因为之后进入范围而自动撤回。
- 规则内容由 Android Keystore 加密，密文与可显示的模式、半径存入时钟私有存储。时钟只获取判断结果。模块日志不写经纬度和地点名称。地图选点使用小米的高德组件，地址搜索由系统地址服务提供，可能需要联网。卸载模块前建议先清除已保存的规则。
- 只在确认过的时钟版本显示入口和执行判断，其他版本默认放行。

## 开发与验证

JDK 17、Android SDK Platform 36、Build Tools 35.0.0、Gradle Wrapper。配置 local.properties 的 sdk.dir 或设置 ANDROID_HOME。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

调试 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。传统 Xposed API 82 仅用于编译。包名为 `dev.alarmplus`。

测试时可设置一条三分钟后的普通重复闹钟，选择当前位置、半径 500 米和「仅在范围外响铃」，先确认预览显示预计跳过。保存后检查 LSPosed 的 `[AlarmPlus]` 日志，依次核对 editor row attached、rule、check scheduled、location service ready 和 native request 或 keep。确认跳过后再检查下个周期和另一条不受限制的闹钟。另需回归取消编辑、删除重建、同分钟、重启和锁屏。

## 适配资料

- [小米时钟原生跳过接口和只读版验证记录](docs/alarm-dismiss.md)
- [ClockWitness 的观察点](docs/xiaomi-clock-witness.md)
- [HyperosAutoTaskPlus 的围栏实现](https://github.com/codecodegogogo/HyperosAutoTaskPlus/tree/274debeb4ed6c6d52d5bdfaca67be18f870778d0) 提供了定位原生组件的线索。实机安全服务 13.8.0 的 AddressSelectActivity 未导出，其实际调用的 `com.miui.securityadd/com.miui.auto_task.MapSelectActivity`（9.52.59）已导出。通过显式 Intent 直接选点，读取 latitude、longitude 和 addressName，并将高德 GCJ-02 转为 WGS-84 近似值，无需注入安全服务进程。
