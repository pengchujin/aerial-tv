# 峰米 FMProjA2 投影仪（`ironman`，跑小米 PatchWall）

- 型号：`ro.product.model` = `FMProjA2`，`ro.product.device` = `ironman`，`ro.product.board` = `ironman`。
- 固件 build：`PQ3B.190705.003`（2019 年基线）。
- **Android 9（SDK 28）**。

## 是峰米的机器，但固件是小米 PatchWall

**原桌面：`com.mitv.tvhome.pub/com.mitv.tvhome.MainActivityUserMode`**，系统包在
`/system/priv-app/miapptvhome/miapptvhome.apk`。

虽然是峰米（Fengmi）的投影，这台固件里**没有任何峰米系统包**：

```
$ adb shell pm path cn.formovie.fengos.settings
（空）
$ adb shell pm path com.tvfengmi.launcher
（空）
```

所以它和 [xiaomi-ultraman-projector.md](xiaomi-ultraman-projector.md)（峰米桌面 `com.tvfengmi.launcher`，
系统包 `GitvVideo.apk`）**不是一回事**，应收在小米 PatchWall 这一类里。

## 桌面同样锁死：两条设默认桌面的路都不通

```
$ adb shell cmd role add-role-holder --user 0 android.app.role.HOME app.orchard.tv
cmd: Can't find service: role

$ adb shell cmd package set-home-activity --user 0 app.orchard.tv/.MainActivity
java.lang.IllegalArgumentException: Component ComponentInfo{app.orchard.tv/app.orchard.tv.MainActivity} cannot be home on user 0
```

结论和小米一致：**靠 Aerial 桌面守护接管，不要停用原桌面**。
`settings put secure enabled_accessibility_services` 这台接受，写进去 `dumpsys accessibility` 立即可见。

## ⚠️ `agent.md` 第 7 步的「小米」判据在这台上会漏判

`agent.md` 用 `adb shell pm path com.mitv.tvhome` 有没有输出判断是不是小米。这台是
**`com.mitv.tvhome.pub`**，不是 `com.mitv.tvhome`：

```
$ adb shell pm path com.mitv.tvhome
（空）                                  # 按 agent.md 会被判成「不是小米」
$ adb shell pm path com.mitv.tvhome.pub
package:/system/priv-app/miapptvhome/miapptvhome.apk
```

后果：agent 会以为不是小米，先去试 `cmd role` 和 `set-home-activity`，两条都失败才落到守护。
最终结果正确，只是白走两步。**建议判据改成同时查 `com.mitv.tvhome.pub`**。
（这条同时影响小米系的其它 `*.pub` 固件，是否都存在同类变体未统计。）

## 安装与接管（2026-12-12 实测，Aerial 2.28-guard / versionCode 见下）

- 装的 flavor：**`guard`**。`adb install -r aerial-guard.apk` 直接 `Success`，
  没有 TCL 那种多屏互动推送，也没有创维的 `INSTALL_FAILED_USER_RESTRICTED`。
- `appops set ACCESS_RESTRICTED_SETTINGS` 报 `Error: Unknown operation string`——Android 9 不认，正常。
- 屏保、亮度**没有改**，见下面两条。

## 验收（全部通过）

```
$ adb shell dumpsys package app.orchard.tv | grep versionName
    versionName=2.28-guard

$ adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.HOME -c android.intent.category.DEFAULT
com.mitv.tvhome.pub/com.mitv.tvhome.MainActivityUserMode     # 系统默认桌面仍是原桌面，预期内

$ adb shell settings get secure enabled_accessibility_services
app.orchard.tv/app.orchard.tv.guard.HomeGuardService

$ adb shell dumpsys accessibility | grep -c -E 'label=(Aerial|app.orchard.tv)'
1
```

**主页键**：从 `com.dangbeimarket`（当贝市场）按主页键，前台约 2 秒后变成
`app.orchard.tv/app.orchard.tv.MainActivity`。这 2 秒里 PatchWall 会露一下。
（用 `input keyevent KEYCODE_HOME` 测的，模拟键不经过守护的按键过滤；实体遥控器是否零闪烁**未验证**。）
比 Ultraman 投影那台的 4–6 秒快。

**断电重启**：`adb reboot` 后 `sys.boot_completed=1` 时前台已经是
`app.orchard.tv/app.orchard.tv.MainActivity`，守护在跑。开机过程中 PatchWall 先起：

```
12-12 19:23:33.903 ActivityManager: START u0 {act=MAIN cat=[HOME] ... cmp=com.mitv.tvhome.pub/com.mitv.tvhome.MainActivityUserMode} from uid 0
12-12 19:23:36.883 ActivityManager: START u0 {act=MAIN flg=0x10200000 cmp=app.orchard.tv/.MainActivity (has extras)} from uid 10080
```

即开机约 3 秒的小米桌面，然后 Aerial 顶上。`pm list packages -d` 为空：没有停用或卸载任何系统应用。

`KEEP_ADB=1`（`ConfigReceiver --ez keep_adb true`）生效，重启后 `settings get global adb_enabled`
仍是 `1`，`service.adb.tcp.port` 仍是 `5555`。

## 通知监听绑不上（与 MFTP0 / Ultraman 一致）

```
$ adb shell settings put secure enabled_notification_listeners \
    app.orchard.tv/app.orchard.tv.guard.RevivalListener
$ adb shell dumpsys notification | grep -i revival
（空）
```

写入没报错，但没真的绑上。后果是 Aerial 被强停后没有通知监听这一路能把它拉回来。
1.21 起的同步适配器兜底在本机**未验证**。

## ⚠️ 亮度：这台的峰米面板保护没生效，#1668 的坑是敞开的

[#1668](https://github.com/pengchujin/aerial-tv/issues/1668) / Ultraman 笔记里那条：峰米投影只认
`screen_brightness=102`，写成别的值后下次待机唤醒**光机不亮**，卸载 Aerial 也不恢复，
要 `adb shell settings put system screen_brightness 102` 再拔电源开机才好。

Aerial 靠「有 `cn.formovie.fengos.settings` 或有 `com.tvfengmi.launcher`」判断是不是峰米面板，
**这台两个都没有**（见开头），所以：

- 控制中心的亮度行会照常显示、照常读写 `screen_brightness`；
- 当前值仍是出厂默认 `102`，装完没被动过；
- **一旦在 Aerial 里拖亮度条，就可能落进 #1668。**

这台**没有测过**调亮度，也没测过调完之后待机唤醒。在那之前别在这台上用 Aerial 的亮度条。
判断逻辑要不要加一条「峰米 MStar/Amlogic 投影」的识别，需要维护者定。

## 未验证

待机 / 唤醒（待机后 Aerial 是否被清、能否回来）、把 Aerial 强停后能否复活、
航拍屏保、Aerial 的屏保通道（`screensaver_enabled=1`，当前组件是
`com.android.deskclock/com.android.deskclock.Screensaver`，没改成 `AerialDream`）、
音量、信号源、HDMI CEC、手机整理页。
