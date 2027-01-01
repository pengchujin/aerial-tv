# 乐视超4 X55（f608，Android 6 eUI）

- 型号 X4-55（board `maserati`，MStar），Android 6.0 / SDK 23，EUI，build
  `V2401RCN02C080080B04121S`。
- 2026-11-07 实测，Aerial 1.86。同代的超3 X65 见 [letv-x3-65.md](letv-x3-65.md)。

## 安装与授权

- 这台**只测过改包名的版本**：`applicationId` 改成 `com.stv.tvhome`（Java namespace 仍是
  `app.orchard.tv`），官方包没有在这台上装过。改包名是为了进 EUI 的白名单，**不推荐**：
  它是另一个包、另一把钥匙签的，官方 Release 不能覆盖升级，换官方包得先
  `pm uninstall com.stv.tvhome`，会丢壁纸、照片和排序；这和项目「只装 Aerial 自己、官方包
  能直接覆盖升级」的原则也冲突。
- 本节的实测结果都来自这个改包名版。guard 版不声明 HOME，理论上不会遇到「不允许安装桌面类
  App」，但没有在官方包上验证过。网络 ADB 已开（`persist.adb.tcp.port=5555`）。这台
  **待机后整个网络会断**，连不上时先用遥控器唤醒并保持亮屏。
- 安装后需要这几项授权（`tools/install.sh` 也是做这些）：
  - `enabled_accessibility_services=app.orchard.tv/app.orchard.tv.guard.HomeGuardService`
  - `accessibility_enabled=1`
  - `enabled_notification_listeners=app.orchard.tv/app.orchard.tv.guard.RevivalListener`
  - `WRITE_SECURE_SETTINGS`、`GET_USAGE_STATS` 等 appops 也由脚本加上。
- 改包名版重启后约 30–45 秒（含开机广告）自动进 Aerial，无障碍仍绑定。

## 主页键与守护

- 主页键由守护接管：约 1 秒回 Aerial；先闪 `com.stv.appdaemon/.ui.DaemonActivity` 约 0.5 秒。

## 后台清理与返回键

- 切到别的应用约 3–4 秒后，EUI 的 `ActivityManager-Killer` 会强停 Aerial：
  `force stop third-part pkg when switched background: com.stv.tvhome`。通知监听随后把它复活，
  通常 0.3–1 秒；复活后守护约 5 秒绑定。
- 从 App 按返回（例如网易爆米花的退出确认）时，EUI 在退出时**再强停一次**，连任务一起删掉，
  所以返回先落在 `com.stv.deskplatform`，等通知监听复活后 Aerial 才回来；这次实测从退出到
  Aerial 显示 **4.2 秒**（强停 → 复活 3 秒 → `Displayed ... +1s478ms`）。
- 不要尝试「复活后在后台重建任务」：`moveTaskToBack` 本身就算一次「切到后台」，EUI 约 1.5 秒内
  再强停，形成重建→强停的死循环（实测连续 5 轮以上）。任务去留完全由固件决定，App 侧无解。
- 后台白名单在 system_server 的 `WhiteListUtil`（`mAvoidKillList` / `mKeep3rdAppList` 等），
  由内部 `ams_binder` 喂数据；电视管家（StvHelper）只有自启动、权限、清理，没有后台白名单入口。
  `/system` 只读，`pm disable-user` 对 uid 1000 的包也会被拒，ADB 改不了。
- 同步复活在这台上不可用：日志
  `could not set up the sync revival ... uid 10023 cannot explicitly add accounts of type:
  com.stv.tvhome`；复活只靠通知监听。

## 开机广告（两层）

- Android 层（数据下发的那部分）已被挡住：bootadmanager 等广告包处于 `hidden=true`，
  日志里桌面拉它是 `Unable to start service ... STARTED_BY_DESKTOP` /
  `GET_BOOTAD_PLAYINFO ... not found`。这是本机的额外配置，不是 Aerial 做的。
- 剩下的 15 秒乐视品牌视频是**固件原生**的：`/applications/bin/tvos` 里的
  `MSrv_Advert_Player`（日志 `tvos: boot-process:AdvertPlayerFinished no bootanimation`、
  `TvService: boot.video.finish`），播 `/tvconfig/video.ts`，开关是
  `/tvconfig/config/Flags` 的 `ADVERT_BOOTING_ENABLE=1`。冷启动和待机唤醒都会播（本机实测）。
- 无 root 移除不了，排查过的地方：
  - `/tvconfig` 是只读 ext4（`mmcblk0p17`），`video.ts` 和 Flags 都改不了。
  - bootadmanager 的跳过配置 `/fastplay/config_skip.conf`（`/fastplay -> /data/fastplay`，
    770 system:system）只有 `com.stv.commonservice` 的签名推送能写。
  - `/tvdatabase` 可写（文件 0666），但 `tbl_SystemSetting` 里只有 `adVideoOnly` 等字段，
    没有开机广告开关。
  - 设置里能找到的只有「开机视频音」「快速开机」这类选项，没有关闭开机视频/广告的开关。
  - `adb root` 不可用（user build，`ro.debuggable=0`，没有 su）。

## 调试时容易踩的坑

- 待机断网：`adb connect` 超时通常不是 ADB 关了，是电视待机了，先唤醒。
- 固件没有 `cmd` 命令（`cmd: not found`），`cmd package` / `cmd notification` 都用不了；
  用 `pm`、`settings`、`dumpsys`。
- `pm disable-user` 对 uid 1000 的系统包报
  `SecurityException: ... package uid=1000`，`pm hide` 也不拦系统侧的显式启动。
- 这台没有 root：`su` 不存在，`adb root` 报 `adbd cannot run as root in production builds`。

## X4-55M（DemeterUHD，安卓 6，#2187，2.40，2026-12-31 报告人 Agent 实测）

- 官方包能装能用，守护、通知监听都在。EUI 里把开机信号源设成了 HDMI 1；看 HDMI 一段时间后有时回到 Aerial，原因还没找到。
- 报告里 10:53 那一段是开机 2 分半时：EUI 在 8 秒里强停 Aerial 三次，守护复活后写了「leaving it」，2.3 秒后 Aerial 又被自己拉到前台，随后 2 秒内有四次右键。像是户主自己按了主页键，但当时的原因只写在 logcat 里，已经滚掉，不能确定。2.41 起守护每次拉回都在 Aerial 自己的日志里写盖住的是谁、离上次主页键多久（`guard: starting Aerial's Home over …`）。
- 自检 `home_on_aerial` 失败：在 Aerial 里按主页键，8 秒后前台是 `com.stv.signalsourcemanager`，可能是因为 EUI 的「桌面」被设成了信号源。

## 还原

本机装的是改包名版（`com.stv.tvhome`），卸载时按这个包名来；官方包对应 `app.orchard.tv`。

    adb shell pm uninstall com.stv.tvhome
    adb shell settings put secure enabled_accessibility_services ''
    adb shell settings put secure enabled_notification_listeners ''
    adb shell settings put secure accessibility_enabled 0

本机额外隐藏的广告包与 Aerial 无关，不在这份还原步骤里。

## 修改版固件 V2401RCN02C060057B06021S（#1444，报告人实测 1.89）

机主自刷、已 root 的固件：官方包直接装上、主页键 0.9 秒回 Aerial、`adb reboot` 后 3 秒进 Aerial（首选桌面是 root 写的）。没有 TIF（`Can't find service: tv_input`），信号源列不出来，只能走 MStar 的 `TvCommonManager.setInputSource`。重启后 `screensaver_components` 被改回 `com.stv.screenflyter`。日志 `no MP4 extractor found, TCL's extractor true` 是 Aerial 在安卓 6 上找错了地方（插件目录是安卓 9 才有的），1.94 改为查 libstagefright.so；系统 MediaExtractor 本身能用。

## Max4-55 当贝精简系统（DemeterSHC，MStar，安卓 6，#1528，报告人实测 1.96）

- 开机黑屏：乐视的 `Sandman` 一开机就以「用户请求」拉起屏保（当时是 Aerial 的照片屏保），壁纸约 70–100 秒后才画出来，看起来像黑屏。报告人把 `screensaver_enabled` 改成 0 后正常。
- 开机先闪一下 `ResolverActivity`：三个 HOME 候选、没有默认；安卓 6 没有 `cmd`，只能在选择框里用遥控器选 Aerial「始终」。
- 主页键闪原桌面：乐视固件按键时用 uid 1000 显式启动 `com.stv.launcher/.Launcher`，默认桌面挡不住；`filterHomeAlways` 有效（实体遥控器不闪，按住音量也正常）。
- 设置：`android.settings.SETTINGS` 落到 AOSP 的空页面，乐视自己的 `com.stv.globalsetting/.activity.SettingActivity` 没有桌面入口；1.97 起排在 AOSP 之前（Lite 同）。
- 没有 `tv_input`，信号源列不出来。

## 2026-11-19（#1623，X4-55 Curved，安卓 6，Aerial 2.0）

- 从 App 按返回退到桌面时先闪乐视桌面约 1 秒：逐帧采样里守护很快拉回，慢在 Aerial 冷启动（`Displayed +1.1–1.4 s`），进程多半已被回收，待确认。
- 首页包名写死在 `key.sys.prop.launcher`（`com.stv.deskplatform`）；`setprop` 改成 Aerial 时效果不稳定，已还原。`com.stv.appdaemon` 在桌面缺失时弹「系统抛锚」接管前台，不要卸载 / 停用 deskplatform。

## 2026-11-21（#1127 #1623 #1528，超4 X43 原厂 EUI，同固件 V2401RCN02C080080B04121S，Aerial 2.13，另一位报告人的 Agent 实测）

- #1623 确认：从设置按返回前后 Aerial 的进程号变了（3001 → 5458），是 EUI 回收了进程再由通知监听复活；这台 2.13 上逐帧采样没看到乐视桌面出帧（守护日志有一次 `stock launcher com.stv.deskplatform in front by usage stats; bringing Aerial back`）。
- 这台的 `pidof` 不按包名过滤（`pidof app.orchard.tv` 返回整张进程表，`-s` 返回 1），查进程号用 `adb shell ps | grep orchard`。
- 重启：开机约 55 秒后 60 秒内都是 Aerial，没有先出原桌面；`screensaver_components`、无障碍、通知监听都保持。
- 原厂 EUI 上不加 `filterHomeAlways`，实体遥控器主页键也停在 Aerial（`input keyevent` 在这台是假阴性）。和 #1528 的当贝精简系统不同，所以乐视全系自动打开 `filterHomeAlways` 仍不做。
- 没有 `tv_input`：控制中心「信号源」打开 `com.stv.signalsourcemanager/.MainActivity`（Aerial 自己起的独立任务），用户看到的「乐视桌面」就是它的全屏界面。
- `uiautomator dump` 返回 0 个节点，Agent 没法按文字找控件。
