# 坚果投影 S621（MediaTek mt5873，Android 13）

用户在 #986 实测整理（2026-10-30，Aerial 1.69 / 1.72 standard，未 root，SELinux Permissive，固件 `S621-userdebug 13 TP1A.220624.021.A1 1.1.31.19 dev-keys`）。维护者手上没有这台。

## 守护

坚果固件不让第三方写 `enabled_accessibility_services`（`SettingsProvider: mutateSecureSetting disable modify enabled_accessibility_services`）。#793 里找到的 `com.jmgo.hippo` 广播能让固件启用守护，原有 JMGO 无障碍服务保留。

遥控器「关机」其实只灭屏（`/proc/uptime` 一直累加），关机时 `com.jmgo.hippo` 结束所有第三方应用（`am_kill … stop app.orchard.tv due to from pid <hippo>`）。再开机后守护还在启用列表里，但不再绑定；Aerial 自己的修复写设置被拒。通过 hippo 广播先关后开一次才会重新绑定。

## 默认桌面改不了

`cmd role add-role-holder` 和 `set-home-activity` 都返回成功，但一按主页键就被改回。`services.jar` 里的 `com.android.server.wm.JmgoWmHook` 从 `/vendor/etc/launcher.cfg`（只读）读桌面名单，每次 `startHomeHook` 都 `clearPackagePreferredActivities` 后把坚果桌面设回首选，并把 HOME intent 的组件强制改成它。

## 按组件启动的 Aerial 不可见

和 #864、#839 的创维 titanite 同一类：守护或开机广播按组件启动 Aerial，进的是 standard 任务，SurfaceFlinger 里任务图层一直隐藏（`flags=0x00000001`），InputDispatcher 回 `NOT_VISIBLE`，约 30 秒一轮 ANR、被杀、再拉起。以 HOME 方式启动（`am start -a MAIN -c HOME -p app.orchard.tv`）进的是 `type=home` 任务，显示和焦点正常，之后守护的拉起会复用这个任务。

wzpan 的 `skyworth-home-task` 分支在「Aerial 是系统默认桌面」时改用 HOME 方式拉起；坚果上 Aerial 不是系统默认桌面（被 JmgoWmHook 改回），所以那个条件覆盖不到这台。

## 坚果 N1 Air 四代旗舰版 K637CN（安卓 13，固件 1.1.31.15，#1924，报告人实测）

同一个现象：`am start -n app.orchard.tv/.MainActivity`（LAUNCHER）进 `type=standard`，窗口画完、有 1920×1080 缓冲，SurfaceFlinger 里 VisibleRegion 为 0、没有输出层；`am start -a MAIN -c HOME -p app.orchard.tv -f 0x10200000` 进 `type=home`，画面正常。完整重启后守护绑定、Aerial 在前台但不可见。

main（2026-12-08，未发版）：`MainActivity.jmgoHidesStandardTasks` —— 安卓 13 及以上、装有 `com.jmgo.launcher` 时，`bringBackIntent` 一律用 HOME intent（只设包名），不要求 Aerial 是系统桌面（JmgoWmHook 每次把坚果桌面设回首选）。开机、守护拉回、复活都走它；从坚果桌面点 Aerial 图标建出 standard 任务时，`reopenAsHome` 以 HOME 方式重开并关掉那个任务。报告人的补丁按型号和固件号写死，没合。没在坚果真机上验证。

唤醒（#1924，2026-12-13 关）：重启 3/3 回到 Aerial；唤醒后 `com.jmgo.hippo`（报告人日志 pid 1528）把 Aerial 强制停止，固件没有白名单入口，按固件限制处理，唤醒后按主页键回来。

## 坚果 MStar m7642（#1967，报告人报告，没真机）

USB 口是 OTG，开机时按 `/vendor/etc/adb_enable_on.ini`（adb 配置）决定 host / device 模式；安装脚本的 keep_adb 写 `adb_enabled` 后，下次开机 USB 可能进 device 模式，接在内部 USB 上的 Wi-Fi 模块消失。main（966753d，未发版）：`GuardSetup.usbOtgFollowsAdb`（有这个 ini 文件）时 keep_adb 什么都不写。

## 用户的变通办法（不在 Aerial 里）

报告人自己写了一个辅助应用：开机、通知监听被重新绑定（关机再开机后唯一可靠的入口）、亮屏时，检查守护有没有绑定（没绑就用 hippo 广播关开一次），前台是坚果桌面或 Aerial 时以 HOME 方式启动 Aerial。实测 adb 重启、遥控器关机再开机、断电上电都直接进 Aerial。依赖坚果未公开的广播，固件升级后可能变。

## 冷启动顺序

用户解锁前坚果桌面不支持直接启动，钩子找不到它，系统按正常规则以 HOME 方式启动 Aerial，Aerial 再按 `handOverToFirmwareFallbackHome()` 让给坚果的 FallbackHome；解锁后钩子把坚果桌面设回首选并启动。

## 坚果 H931（mt5889，Android 11，#1481，报告人 Agent 实测 1.94）

- 守护接管，主页键（从坚果应用商店 0.2 秒）正常；HOME 候选里有 `com.jmgo.arwen`、`com.jmgo.launcher`（解析到它）、`com.jmgo.tv/.MainActivity` 和 Aerial。
- 信号源是 MediaTek 的 `com.mediatek.tvinput/.hdmi.HDMIInputService/HW5..`，HDMI 2 接 Apple TV 时 CEC 子输入是 `HDMI200004`。框架的 passthrough VIEW 没有 Activity 接，磁贴报「不支持」。
- 固件自己的入口：`com.jmgo.tv/.MainActivity` 带 `inputSrc=HDMI2`，再由不导出的 `TvActivity` 绑定 CEC 子输入出图；`TvActivity` 已经在跑时，广播 `com.jmgo.select.source`（`com.jmgo.select.sourcename=HDMI2`）也能切。
- 2026-11-12 main：MediaTek 的 HDMI 口在 passthrough 打不开时走 `com.jmgo.tv/.MainActivity` + `inputSrc`（端口号取固件标签里的数字，没有就按 HW5 = HDMI 1）；这个 Activity 也是 HOME 候选，从磁贴 / 控制中心打开时记为「有意打开原桌面」，守护不拉回。没在 H931 上验证。
- 看 HDMI 时被拉回 Aerial（#2130，N1 Ultra / H931，2.36，报告人日志）：`com.jmgo.hippo` 每 60–78 秒强停一次 Aerial，守护重新起来时前台是 `com.jmgo.tv/.TvActivity`，而 `com.jmgo.tv` 声明了 HOME，被当成原桌面拉回。现在 `.TvActivity` 和 S60 的 `.AmlogicTvActivity` 一样算信号源播放页；装有 `com.jmgo.launcher`、HOME 又没解析到 `com.jmgo.tv` 时，`com.jmgo.tv` 整个不算原桌面（用遥控器切信号源会先经过它的 `MainActivity`）。没在 H931 上验证。

## Aerial 自己发 hippo 广播（main，2026-12-04，未发版）

坚果 m7642（`m7642_JmGO_H800`，安卓 9，#1888）和 S621 一样：Aerial 写 `enabled_accessibility_services` 被固件丢掉（日志 `mutateSecureSetting disable modify enabled_accessibility_services: app.orchard.tv`，App 这边没有异常），待机唤醒后守护还在列表里但不绑定；只发 `enabled true` 没用，先 `false` 再 `true` 才重新绑定（报告人 adb 实测）。

`GuardSetup` 现在在装有 `com.jmgo.hippo` 时：
- `rebindIfStalled`（守护在列表里、没在跑）：先发 `enabled false`，1.5 秒后发 `enabled true`，不再写设置。
- `ensureEnabled`（守护不在列表里，且有 `WRITE_SECURE_SETTINGS`）：写完读回，还是没有就发 `enabled true`。微果 VIMGO C1 Pro（#1887）上以前因为写不进去，每 30–60 秒打一次「turned it back on」，这样也会停下。

广播：`action.jmgo.request.accessibility.service`，`setPackage("com.jmgo.hippo")`，`compontentNameStr`（坚果接口原样的拼写）= `app.orchard.tv/app.orchard.tv.guard.HomeGuardService`，`enabled` 布尔。触发点沿用原来的：通知监听重绑（RevivalListener）、同步框架（RevivalSync，任何设置写入后约 30 秒）、Aerial 首页 onStart 后 5 秒。所以唤醒后要等其中一个来，不是亮屏立刻。**手上没有坚果，没真机验证**；我们的两台电视没有 hippo，这条路不走。

## 微果 VIMGO C1 Pro（mt5862 / MT9269，安卓 9，DLP，#1887，报告人 Agent 实测）

- `screen_brightness` 写得进去，画面不变：唯一的背光节点 `/sys/class/backlight/backlight` 是开关（`max_brightness=1`）。真正的亮度是坚果中间件的光机亮度（`jmgomiddle-01` 服务、`com.jmgo.middleware.projector.JmGODlpManager`）。`devices.json` 给 `VIMGO` 加了 `ignoresScreenBrightness`，亮度行改为打开电视设置（这台没有单独的图像设置页，落在设置首页）。
- 光机亮度的 binder 接口（#1067 S621 上是 `set(512, 值)`）事务号随固件可能不同，没核实前不调。
- 守护同上（hippo）。
