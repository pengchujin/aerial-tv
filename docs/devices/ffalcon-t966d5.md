# 雷鸟 75S78A Plus（FFALCON T966D5，Android 14）

来自 #817 报告人的实测（2026-10-28），我们手上没有这台。

- `ro.product.model` = `Smart TV Pro`，`ro.product.device` = `T966D5`，`ro.product.name` = `T966D5_4K_CN`；品牌 TCL、厂商 FFALCON。
- Amlogic `t6x`，Android 14（SDK 34），固件 `AU01`；界面 1920×1080 / 320dpi，面板 4K（`ro.feature.graphics_4kui = false`）。
- 原桌面 `com.tcl.cyberui/.MainActivity`；`com.tcl.settings` 没有无障碍入口（`ACCESSIBILITY_SETTINGS` 只解析到 framework stub）。
- 安装：`adb install` 被拒（`INSTALL_FAILED_VERIFICATION_FAILURE`），只能多屏互动推 guard 版。ADB 明文 5555，重启后能自动重连。

## 守护开不了

- 固件大约每 52 秒把 `enabled_accessibility_services` 清成 `null`、`accessibility_enabled` 改回 0，Aerial 写回去（日志 `Home Guard had been switched off; turned it back on`）马上又被清。shell 写也一样。所以主页键回 TCL 桌面，没有放行办法。
- TCL 自启动管理（`TclAppBoot`）拒绝 `BootReceiver`、`RevivalSyncService`、`RevivalListener`，理由 `callee_does't_have_OP_AUTO_START_permission`。这台的 AppOps 叫 **`AUTO_START` / `ASSOC_START`**（MT5879 上叫 `APP_AUTO_START` / `APP_ASSOC_START`）。电视「权限管理 → 应用自动启动」或 `appops set` 能打开，但**每次开机前被固件改回 `ignore`**。`install.sh` 1.67 起两套名字都设，只管到下次重启。

## 开机进 Aerial：`boot_app_componentname`

TCL 自己的「开机进入」设置在这台上有效（MT5879 上试过无效，见 [tcl-mt5879-cn.md](tcl-mt5879-cn.md)）：

```bash
adb shell settings get system boot_app_componentname          # 原值 com.tcl.cyberui/.MainActivity，先记下
adb shell settings put system boot_app_componentname app.orchard.tv/.MainActivity
# 还原
adb shell settings put system boot_app_componentname com.tcl.cyberui/.MainActivity
```

报告人连续重启 3 次，开机 26 秒内前台都是 Aerial，之后没被打回。主页键仍然回 TCL 桌面（守护被清）。

## 雷鸟鹤 6 Ultra 2027 款 85 英寸（同为 T966D5 / AU01，#885）

报告人 2026-10-29 用 1.69 standard 跑完 `selftest.sh STANDBY=1 REBOOT=1 INPUTS=1`，全部通过：

- Aerial 是默认 HOME（`role holder: app.orchard.tv`，`resolve-activity` 解析到 Aerial），守护绑着，**没有**出现上面每 52 秒被清的情况。主页键从 App 回来 0.9 秒，待机唤醒 0.7 秒，重启后 2 秒采样就是 Aerial。
- 信号源 7 个（HDMI 1–4 = HW15–18、TV = HW2、AV = HW3、USB）都走 `com.tcl.tv/.TVActivity`（USB 走媒体中心），报告人确认画面对应正确，不用设备配置。
- 安装：普通 `adb install` 同样被拒；报告人临时改了 TCL 的桌面安装校验，用多屏互动推送装上后又改回了原样（细节在 #885，我们没有验证，也不建议照做）。
- 和 #817 那台差在哪里没查清：同一个 device 和固件号，一台能当默认 HOME、一台守护被清。单台结果，长期是否稳定没有验证。

## 雷鸟鹤 6 2027 款 55 英寸（T966D5 / AU01，guard 版，#1185）

2026-11-02 报告人实测（1.78-guard，多屏互动推送安装）：原厂开机组件是 `com.tcl.workmode/.portal.main.MultiModeActivity`。不改时重启后停在 Workmode，Aerial 进程不在、守护没绑定（无障碍列表里还有），`AUTO_START` / `ASSOC_START` 被改回 ignore。只把 `system boot_app_componentname` 改成 `app.orchard.tv/.MainActivity` 后 `adb reboot`，33 秒时前台是 Aerial、82 秒时守护绑定。只试了一次重启，没试断电冷启动和长期稳定；这台没出现 75S78A Plus 那样每分钟清无障碍。还原：写回备份的原值。

## 信号源编号：用系统登记的硬件编号（#792）

TCL Q9L Pro（安卓 14）和这台一样，系统登记 HDMI 1–4 = HW15–18、TV = HW2、AV = HW3，但没有 Activity 接标准的 passthrough 意图。Aerial 原来给 `com.tcl.tv/.TVActivity` 带 MT5879 的编号（HDMI 1–4 = 8–11），Q9L Pro 上 TCL 底层报 `thal_tvinput_get_info: devicde_id:0 is invalid`、无信号；报告人用 adb 试出 `--ei targetSourceId 15–18` 能切到 HDMI 1–4。TV、AV 的 2、3 和 MT5879 一致，所以 `targetSourceId` 就是硬件编号。2026-11-01 起系统登记了的输入一律用硬件编号，没登记的（MT5879）照旧。TCL 75Q10L（MT9655，安卓 14，#1107）同样是 HW15–18，报告人用 16–18 切到了 HDMI 2–4；那台装了 Solid Explorer，它能「解析」passthrough 的 `content://` 意图（按 provider 的 cursor 类型），磁贴就打开了文件管理器。所以 `com.tcl.tvinput` 的输入先走 TCL 播放器，再轮到通用意图。**本页 #885 那台报过 8–11 能切，这次改成 15–18 后没有复测**，发版后要请 T966D5 的用户确认。

## 雷鸟鹏 7 Plus 26 款 55 英寸（T966D5_4K_CN，安卓 14，#1232）

`wm size` 物理 3840x2160、覆盖 1920x1080；`ro.surface_flinger.max_graphics_width/height` = 1920×1080，`ro.feature.graphics_4kui` = false，SurfaceFlinger 显示名 `Linux FHD`：界面层是 1080p，和 #645 记的平台一致，不开 4K 画布。无障碍页打不开时用 ADB 装（报告人用 Agent 装好了）。

## TCL 65V8M Pro

2026-11-21 在一台国行 65V8M Pro 上实测。固件 `V8-0018T11-LF1V066`，设备代号 `T966D5`，产品名 `T966D5_4K_CN`，Android 14（API 34，AU01）。测试包是基于 v2.15 的本地 `2.15-local.3-guard`。

- 在电视上确认调试授权后，Mac 可以通过网络 ADB 连接。ADB 安装返回 `INSTALL_FAILED_VERIFICATION_FAILURE`。电视自带的「多屏互动」弹出安装确认，用户选「同意」后成功安装。
- 原来的 `boot_app_mode` 是 `boot_launcher`，`boot_app_componentname` 是 `com.tcl.cyberui/.MainActivity`。把后者改为 `app.orchard.tv/.MainActivity` 后重启一次。开机计时第 24 和 29 秒，两次均读到 Aerial 在前台，采样前没有发送主页键或启动应用。系统 HOME 仍解析到 TCL 桌面。从 TCL 设置页按主页键，8 秒后焦点在 Aerial。
- 重启后首次验收时，启用的无障碍服务中只有 TCL 语音服务，Aerial 绑定数为 0。随后两项服务均在，约 94 秒内的 24 次采样绑定数均为 1。从 TCL 设置页再次跑完整验收，8 秒后焦点回到 Aerial。也曾在电视卫士前台时短暂读到绑定数为 0。TCL 的 `AUTO_START` 和 `ASSOC_START` 从安装时的 `allow` 回到 `ignore`。
- 启用 `keep_adb` 后，这次重启可以通过网络 ADB 重新连接。原厂屏保可以正常启动。本次采样能确认屏保退出，完整待机唤醒和断电冷启动仍待复测。

### 别的 App 里按主页键会先闪 TCL 桌面，`filterHomeAlways` 可以消除

2026-11-22 傍晚在同一台 65V8M Pro 上实测：

- Aerial 在前台时短按主页键不闪：守护在 `onKeyEvent` 里吃掉按键并重新拉起 Aerial，系统根本没收到 Home，日志里 `AerialGuard: Home key taken before the system saw it`，没有 `com.tcl.cyberui` 进前台。
- 电视版哔哩哔哩（com.xiaodianshi.tv.yst）在前台时短按主页键会闪原桌面：固件在 WindowManager 层直接执行 `start home ... reason is startDockOrHome`、启动 `com.tcl.cyberui/.MainActivity`（与 HOME 解析、开机应用设置都无关），守护要等窗口变化事件到了才拉回 Aerial，两轮分别约 1.3 s 和 1.6 s。原桌面进程当时没被杀，这 1–2 秒是 Activity 反复重建（`from:DESTROYED to:RESUMED`）的开销。
- 保存设备自身 profile `{"filterHomeAlways":true}`（来源 `ThisTv`）后，先切换一次前台应用让守护重算过滤，哔哩哔哩前台两次短按都是 `Home key taken before the system saw it`，没有 `startDockOrHome` 行，原桌面不再出现。
- 代价与上游记录一致：所有按键都经守护转发。本机每次按音量仍走一格（没有 #684 在红米上的「按住只走一格」），但只测了很短几次，没有长时间按住验证。
- 限制：只测了哔哩哔哩和短按；其他 App（如 `com.tcl.vod`、`com.kookong.tvplus`）、长按主页（任务中心）、双击主页（最近任务）都还没测。开关按用户配置保存，没有按型号内置；撤回用 `adb shell am broadcast -a app.orchard.tv.CONFIG -n app.orchard.tv/.guard.ConfigReceiver --es device_profile default`。

## 雷鸟 Ultra 27 款（T966D5_4K_CN / `Smart_TV_Pro`，安卓 14，2 GB，guard 版）

户主自己的电视，2026-12-04 实测。原桌面 `com.tcl.cyberui/.MainActivity`，`AUTO_START` 测试前就是 ignore（固件改的），无障碍列表里有 walleve 的 `AiAccessibilityService` 和 Aerial 守护，守护能绑定、没有被清。

### 接鼠标或手柄时守护开着按键过滤，system_server 会崩

- 和 TC8000 的 #1109 是同一个固件 bug：`InputManagerService$InputFilterHost.sendInputEvent` 把经过过滤器的每个事件都强转成 KeyEvent，`ClassCastException: android.view.MotionEvent cannot be cast to android.view.KeyEvent`，system_server 重启（整机软重启，十几秒后回到 TCL 桌面）。
- 用 `hid` 命令造的虚拟设备复现了四次，Aerial 都在前台、守护开着过滤：USB 鼠标移动约 3 秒一次；蓝牙手柄按十字键三次（后两次是清掉记忆后故意复现，用来验证修改；hat 也是 MotionEvent；只插上不按不崩）。键盘没事。没有拿真鼠标、真手柄试。
- 1.75 起的 `mouseDownedSystem` 只管鼠标，而且只认「接上后 3 分钟内换了新进程」，所以手柄不受保护。2.23 之后改成：鼠标和手柄都算；安卓 11+ 用 `getHistoricalProcessExitReasons` 查记下的那个 pid，被系统崩溃带走的进程没有退出记录（这台实测两次都没有），强停、升级、崩溃有记录、不算。改后实测（测试包 177、178）：清掉记忆后手柄让它崩一次，故意等 3 分 20 秒才打开 Aerial，守护重新绑定时仍记下 `process … left no exit record`，`mouseDowned=true`；再插手柄、鼠标，过滤自动关掉，system_server 没再重启。
- 记错了可以清：`adb shell am broadcast -a app.orchard.tv.CONFIG -n app.orchard.tv/.guard.ConfigReceiver --ez forget_input_crash true`。

### 软重启或多屏互动升级后 Aerial 不会自己回来

- 两次软重启后都停在 TCL 桌面，Aerial 进程不在、守护没绑定（无障碍列表里还有）：`TclAppBoot` 按 `AUTO_START = ignore` 拦了绑定。多屏互动推送升级后也一样。
- 恢复：`am start -n app.orchard.tv/.MainActivity`，再把 `enabled_accessibility_services` 先写成只有 walleve 那一项、再写回原值（两项都在），守护就重新绑定。只在 adb 下做过，电视上用户能怎么恢复没试。
- 正常重启也一样（2026-12-04，测试包 178，`adb reboot` 两次，开机设置没改，`boot_app_componentname` 是 `com.tcl.cyberui/.MainActivity`）：开机动画 22.2 / 26.1 秒结束，TCL 桌面 21.0 / 24.9 秒到前台，75 秒内 Aerial 都没回来、守护没绑定，`TclAppBoot` 每次开机打出 8 / 7 行 `forbid`。之后把 `boot_app_componentname` 改成 `app.orchard.tv/.MainActivity`（和 install.sh 一样先把原值备份到 `global aerial_boot_app_componentname`），`adb reboot` 三次：系统（uid 1000）18.0–18.2 秒启动 Aerial，18.6–18.8 秒到前台，早于开机动画结束（19.0–19.2 秒），TCL 桌面没出现；`TclAppBoot` 没再拦 Aerial，守护 29.3–31.8 秒绑定；重启不会把这一项改回。Aerial 的「开机时打开」设了别的 App 时，约 7 秒后会照常打开它，从那里按 HOME 回 Aerial 正常。没试拔电源。（logcat 的 monotonic 时间在这台上偏 2–3 秒，上面都按 `boot_progress_*` 自带的毫秒数校正过。）
- **切换 TCL 桌面模式会把「开机进入」改回 TCL 桌面**：在 TCL 桌面里从「长辈模式」切到默认模式（`ModeChangeActivity`，`MODE_SWITCH_HOME`）后，`boot_app_componentname` 变回 `com.tcl.cyberui/.MainActivity`，`dumpsys settings` 里最后写入者是 `com.tcl.ttvs`（多模式管理）。切换前刚确认过还是 Aerial。切过模式要重新设一次；Aerial 自己没有检测这件事。
- 恢复后按 HOME 有时先打开 Aerial 设置里「开机时打开」的那个 App，守护日志 `stock home … came to the front over what the TV starts on; opening that again`，再按一次 HOME 才回 Aerial。

### 和原桌面比流畅度

同样的虚拟遥控器按键（左右各 6 格、按住左右各 1.5 秒、上下翻 3 行，各 3 轮），先在 Aerial 首页（静态渐变壁纸），再在 TCL 桌面（从 Aerial 的「原桌面」磁贴打开，焦点从第一张内容卡片开始），SurfaceFlinger TimeStats 只算各自的窗口。顺滑（上屏间隔不超过 30 ms）：Aerial 95.7 / 96.1 / 98.5%；TCL 桌面默认模式 72.8 / 84.2 / 67.6%，长辈模式 67.0 / 86.3 / 61.3%（两次 Aerial 都重跑了，数字一样）。帧率 Aerial 54–59 fps，TCL 桌面 43–53 fps。HWUI 每帧 p90：Aerial 13–20 ms，TCL 默认模式 25–32 ms，长辈模式 14–18 ms；长辈模式画得不慢也一样卡，TCL 桌面动画中途常常隔几帧才出一帧。
