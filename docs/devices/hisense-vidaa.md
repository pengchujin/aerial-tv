# 海信 VIDAA（`VIDAA_TV`）

来自用户反馈（#40、#7、#84、#119、#120 和微博评论），维护者手上没有海信，以下都是报告人的实测。

## 已报告的机型

| 机型 | 系统 / 平台 | 结果 | 来源 |
|---|---|---|---|
| VIDAA_TV | Android 11，MT9653，1080p | 装得上；改 `persist.vt.use_home_pkg` 后主页键进 Aerial；开机仍先进聚好看 | #40 |
| VIDAA_TV | Android 10，RTD2851D | 1.21 及以前音量键无效（守护过滤按键）；1.22 起不过滤，#40 的报告人在 1.22 上确认 `A11yInputFilter` 为空、音量正常；微博也有 1 人说新版音量好了 | #7 |
| VIDAA_TV | Android 14，MT9655 | 控制中心「信号源」为空：固件没把 HDMI 注册进 `TvInputManager`，有私有服务能弹出海信自己的信号源面板 | #84 |
| Vidda VL7R-PRO | Android 14，MT9655（mt5877），1080p 激光投影仪 | 主页键由守护稳定接管；开机先出聚好看约 2 秒后切回 Aerial；对焦马达（com.hisense.screen）勿动 | #1605 |
| Vidda 85V7N-Ultra | 未说 | 装得上，信号源扫不到（同 #84）；开 ADB：声音平衡里连按菜单、确定进工厂模式，To Fac 从 U 改 M 后重启 | #120 |
| 较老的海信（`com.jamdeo.launcher`，`BaseTileActivity`） | 日志里有 `TaskRecord`，系统应在 Android 7 以前 | 开机先显示海信桌面（智汇中心），过很久才到 Aerial；海信的 `AppManagerHelper` 把 `app.orchard.tv` 列为 `Black package` | #119（只有日志，型号待补） |
| VIDAA_TV（老款） | Android 5.1.1（SDK 22），MStar MSD6A828 | 装得上；没有 `cmd`；每次开机固件把 `accessibility_enabled` 清成 0，直接写 1 会被静默丢弃，先 `pm unhide` 任一个包触发包变更后再写才生效；GlobalPanel 吃掉主页键，只有守护能接管；设置里没有无障碍入口，每次开机都要用电脑恢复 | #285 |
| VIDAA_TV（老款，2016） | Android 5.1.1（SDK 22），Hi3751v620 | 1.87 起智汇键（F12）可以当主页键用：固件照样先弹 GlobalPanel，守护用一次返回键收掉再回 Aerial，在 Aerial、别的 App、HDMI 里都回到 Aerial，面板闪 0.4–0.7 秒；代价是聚好看面板不能再停留。报告人 1.88 实测 | #808 |
| VIDAA_TV（MSD6A648） | Android 6.0（SDK 23） | 固件在 WindowManager 里把主页键映射成 `KEYCODE_F12`（`jamdeoBeforeDispatching`；`input keyevent KEYCODE_HOME` 也打印 `map KEYCODE_HOME to KEYCODE_F12`），弹 `com.jamdeo.launcher` 的 GlobalPanel（ty=2014 全屏浮层）；VIDAA 不开按键过滤（`keysPassThrough`），`filterHomeAlways` 无效；每次按主页先停约 5 秒浮层，从设置里按主页回不来。main 上（1.95 之后）安卓 6 也按 #808 的办法收掉浮层，没在真机验证 | #1505 |
| VIDAA_TV（Hi3751V551） | Android 5.1.1（SDK 22） | 从磁贴开原桌面，守护刚放行就把随之出现的 GlobalPanel 当成主页键浮层收掉、拉回 Aerial（main 上改成放行期间不收，没在真机验证）；开机广告后黑屏停在 `com.jamdeo.tv.resources/.StickySiloStubActivity`，`list_sources` 为空，待报告人补 `persist.sys.last_source` 和 `silo_config.xml` | #1502 |
| VIDAA_TV | Android 11，MT9603（mt5873，VX1S_4MIC），1080p | `persist.vt.use_home_pkg` 原来是空的，主页键照样由系统（uid 1000）按显式组件打开聚好看；`InputFilterEnabled: false`，守护的按键过滤（`filterHomeAlways`）不生效，只能事后拉回，闪 0.65–1 秒，聚好看的直播还会 2–6 秒后抢前台。写 `persist.vt.use_home_pkg=app.orchard.tv` 后主页键直达、重启开机第 1 秒就是 Aerial、待机唤醒正常（报告人 Agent 实测）。2.14 起安装脚本在属性为空但装有聚好看时也写（记 `-`，还原成空） | #1679 |
| VIDAA_TV（老款） | Android 4.4.2，Hi3751（bigfish） | 只能装 Lite。选「始终」后当次开机有效，重启后固件清掉默认桌面、回到聚好看并重新弹选择框；`setprop persist.vt.use_home_pkg` 写不进去（读回为空）；Lite 没有守护，暂时没办法开机进 Lite | #1678 |
| VIDAA C1 投影 | Android 9，MT9669 | 没有 role 服务，也没有 `persist.vt.use_home_pkg`；聚好看 HOME priority=50，守护拉起 Aerial 后 2–5 秒系统（uid 1000）又切回聚好看；`SYSTEM_ALERT_WINDOW` 被改回 ignore；暂时接管不了 | #323 |
| 海信会议室触屏电视、海信投影 | 未说 | 投影打不开 ADB；会议室机只问了能否保留触屏（能，1.20 起支持触屏） | 微博 |
| VIDAA_TV | Android 9，MTK9652（`m7642`），1080p，armeabi-v7a | 1.83 我的视频壁纸：打开控制中心或在里面按上下键后背景变黑，几秒后恢复；PixelCopy 太慢被停用（`copy=false copy_slow=true`），每次暂停都用 MediaMetadataRetriever 读帧，视频随后恢复时 `DECODING_FAILED`。下个版本起控制中心里不读帧、在 App 里软件解码关键帧、出错重试同一部（见下面「我的视频壁纸黑屏」） | #1251 |
| VIDAA_TV | Android 9，Amlogic T963（`t5fl`），1080p | 1.72 起应用内升级不弹安装界面：安装会话提交后没有回复也没有确认页（1.71 及以前用 `ACTION_VIEW` 正常）；下个版本起会话 8 秒没回复就退回系统安装器（见 ARCHITECTURE「升级」），已在 1.72–1.74 的要手动升一次 | #1004 |
| VIDAA_TV | Android 11，Amlogic T963D4（`t5m`），1080p | 航拍 / 我的视频壁纸 +「完整」效果首页 100% 卡住（按键有声音、画面不动，按主页键后黑屏），「流畅」不卡；同 ASTR0 #1485。2.18 之后 Amlogic 上只在 App 内取帧（见 ARCHITECTURE），没有真机验证 | #1759 |
| VIDAA_TV（70V1F-S，`NOVA72691`） | Android 9，Novatek NT72691（n62020），armeabi-v7a，固件 `04.02.60.03` | 装得上；`set-home-activity` 无效，按主页键进聚好看；禁用聚好看的桌面组件会卡在开机动画（见下面「海信 70V1F-S」）。官方版 Aerial 的用量统计接管没有在这台上测过 | PR #872 |

Vidda C1S 激光投影（VIDAA_TV，MT9669，Android 9，PR #545）：聚好看（`com.jamdeo.tv.vod`）不向第三方无障碍服务发窗口事件，别的 App 的事件照常；`set-home-activity` 写了 preferred 也不生效；用量统计里有聚好看的 `MOVE_TO_FOREGROUND`。1.49 起原桌面里有聚好看就每秒查一次用量统计（要 `GET_USAGE_STATS`，安装命令会给），报告人实测从 B 站按主页键 1–2 秒回到 Aerial。

微博上海信 / Vidda 用户最多的反馈是**开机不进 Aerial**（2026-10-22 一天约 6 人），其次是信号源、音量（已修）。

- Android 11（SDK 30），`RP1A.200720.011`，MediaTek MT9653，arm64-v8a，1920×1080。
- 原桌面：`com.jamdeo.tv.vod/com.ju.main.launcher.LauncherActivity`（聚好看）。
- 安装的 flavor：`standard`。`adb install` 直接成功；`pm grant`、`appops`、通知监听、屏保接管都正常，`APP_AUTO_START` / `APP_ASSOC_START` 报 `Unknown operation string`（TCL 才有，忽略）。

## 开机反复选择桌面（H55E9A）

2026-10-24，H55E9A（Android 8.0.0，固件 `03.02.60.02`），已安装 Aerial 1.43 / versionCode 46。实机日志显示：系统先按默认 HOME 启动 Aerial，随后桌面守护在用户解锁前读取凭据存储里的 SharedPreferences，抛出 `IllegalStateException: SharedPreferences in credential encrypted storage are not available until after user is unlocked`。紧接着系统记录 `Clearing package preferred activities from app.orchard.tv` 并打开 `ResolverActivity`。因此「始终」确实保存过，是开机崩溃后被系统清除了。

- 本地代码中，`onServiceConnected` 在解锁检查前调用 `watchCecInput`，其中 `CecHome.inputSettingKey` 无条件读取偏好；即使 CEC Home 没开启也会触发。
- 这条调用和设置读取由 `617e317a`（2026-10-23，Apple TV HDMI Home 按键控制）引入。
- 修复：`CecHome.enabled` 和 `inputSettingKey` 在未解锁时分别返回 false / null；收到 `ACTION_USER_UNLOCKED` 后重新注册 CEC 输入监听并刷新按键过滤。偏好仍留在原存储，不迁移用户数据。
- 自动化验证：8 项守护相关测试通过，覆盖未解锁时不读设置、解锁后读取保留的配置、服务绑定到解锁后的监听注册和销毁清理，以及 Android 6 的兼容性；standard / guard 的 release Kotlin 编译通过。测试不替代真机重启验证。
- **修复尚未在真机重启验证**：本机缺少原安装的签名密钥，未覆盖安装、重启或更改电视设置。需要同签名修复版覆盖安装后验证开机不再崩溃、默认 HOME 保留以及解锁后的正常使用。

## HOME 锁定

- `cmd role add-role-holder` 成功，`dumpsys role` 里 HOME 的 holder 也是 Aerial，但按 HOME 时系统用**显式 component** 直接拉起聚好看：`START ... cat=[HOME] cmp=com.jamdeo.tv.vod/... from uid 1000`。
- 桌面守护已绑定，但按 HOME 后收不到聚好看的 `TYPE_WINDOW_STATE_CHANGED`，没有任何 `AerialGuard` 日志。守护「拉回前台」本身是好的（用 `ConfigReceiver` 触发重绑时能把 Aerial 拉回来），问题在事件派发。
- **解决办法**：海信用私有属性 `persist.vt.use_home_pkg` 指定主屏幕包。`adb shell setprop persist.vt.use_home_pkg app.orchard.tv` 之后，`resolve-activity` 返回 Aerial，按 HOME 直接进 Aerial，重启后属性仍在。不需要 root。
- `tools/install.sh`（standard 版）只在这个属性存在时改它，原值存在电视的 `settings global aerial_vt_home_pkg` 里；`tools/restore.sh` 用它还原。
- 原桌面被打开一次后属性可能被改回（E8Q，MT9655，Android 14，固件 07.02.70.202606212243，#2126，报告人 2026-12-30 复核）：`com.keylab.speech.view.vidaa/com.ju.secondscreen.HomeActivity` 被拉起后约 0.2 秒，固件把 `persist.vt.use_home_pkg` 改成 `com.keylab.speech.view.vidaa`，之后按主页键先闪一下原桌面。从 Aerial 里点开原桌面就会这样；和更新 Aerial 无关（最初以为是更新引起的，后来没更新也复现了）。Aerial 不写这个属性，普通 App 也写不了。重新 `setprop persist.vt.use_home_pkg app.orchard.tv` 就好，或者再运行一次安装命令。诊断里会打印这个属性。

## 开机自启（做不到）

- 开机时海信在 `boot_completed` 之前拦截第三方进程：`[VtInterceptApp] intercept 3rd app.processName: app.orchard.tv(service) before boot_completed`。
- 聚好看自己靠海信私有广播 `android.intent.action.HISENSE_BOOT_COMPLETED` 启动；Aerial 的 `BootReceiver` 收不到 `BOOT_COMPLETED`，通知监听开机时也不会被绑定。
- 试过无效：`settings put system settings_startup_source_custom_pkg_key app.orchard.tv`、`cmd notification` 重绑、在默认应用里选 Aerial。
- 结果：开机先到聚好看，按一次 HOME 进 Aerial（改了上面的属性之后）。

## 信号源（较新固件）

- 固件不走 Android 的 TvInput 框架：`dumpsys tv_input` 的 `inputMap`、`mHardwareList` 都是空的，`com.hisense.tv.inputs` 和 `com.jamdeo.tv.livetv` 都没有 `TvInputService`（#84）。
- `am start-foreground-service -a com.hisense.tv.start_inputs -n com.hisense.tv.inputs/com.hisense.tv.InputsUIService` 能弹出海信原生的信号源面板（`AllInputsSheet`）。必须用前台服务：普通 `startService` 会被后台启动限制挡住。
- 计划：`TvInputManager` 取不到输入、且这个服务存在时，控制中心的「信号源」改为打开这个面板。拿不到单个 HDMI，所以不能把 HDMI 加到主屏幕，也不能开机切信号源。

## H55E9A 的 HDMI（Android 8 / bigfish）

2026-10-24，海信 H55E9A（系统型号 `VIDAA_TV`，设备 `Hi3751v811`，Android 8.0.0 / SDK 26，固件 `03.02.60.02`，Aerial 1.41 standard）：

- HDMI 3 已接设备，但标准 `tv_input` 的输入和硬件列表都是空的，也没有 `hdmi_control` 服务。新版海信的 `com.hisense.tv.inputs` 没装，旧的 `com.jamdeo.action.START_INPUT_SOURCE` 也解析不到 Activity。
- 原生接口是 `com.jamdeo.tv.TvManager.getInstance().getSourceManager(context)`，通过异步绑定 `com.jamdeo.tv.service/.SourceService` 提供数据。`getInputSources()` 实测返回 `[257, 513, 1281, 1025, 2561, 1282, 2562, 1283]`；`getInputSourceName(1283)` 为 `HDMI3`，`getConectedSourcesArray()` 为 `[1283]`。
- `HisenseSources` 只在原生服务存在且可访问时启用，从设备报告的列表和名字中提取 HDMI，过滤 LiveTV、OnDemand 等虚拟源，不按型号写死端口数量。端口列表首次可能尚未就绪，只在工作线程短时等待；不在主线程阻塞。
- 切换使用发给 `com.hisense.tv.tiletransition` 的 `com.jamdeo.tv.policy.SILO_SWITCH_EVENT` 广播，整数 extra 为 `silo_input_src_id`。普通权限的临时诊断包发送 `1283` 后，前台变为 `com.jamdeo.tv.livetv/.LiveTvActivity`，原生当前源从 `2562` 变为 `1283`，户主确认看到 HDMI 3 的设备画面。单独启动 LiveTvActivity 不能代替选择端口。
- 验证范围：临时诊断包内包含实际编译出的 `HisenseSources`，新进程首次读取耗时 118 ms，列出 HDMI 1–3，只有 HDMI 3 为已连接；同一份代码发送切换广播成功。原生接口首次切换时户主确认设备画面正常。临时包和设备上的临时文件已删除。完整 Aerial 的信号源页、固定磁贴和开机输入尚未上机验证，当前机器没有与已装版本匹配的签名密钥。没有覆盖 Aerial 或清除其数据。

## VPN 下的网络类型（H55E9A）

2026-10-27，H55E9A（Android 8.0.0 / SDK 26，固件 `03.02.60.02`）验证 #435 的检测修复：

- 使用独立包名、没有 HOME 和守护服务的临时 release 诊断包，直接编译当前 `SystemProbe.network()` 和 `GlyphIcon`，执行 `cmd package compile -m speed -f` 后测试；不是重写一份检测逻辑。
- Wi-Fi 连接、VPN 关闭时返回 `Wifi`；开启现有 VPN 客户端后，应用的默认网络只报告 `TRANSPORT_VPN`，另一个物理网络报告 Wi-Fi 且 `isConnected=true`，检测仍返回 `Wifi`，名称可读、信号强度正常，截图显示 Wi-Fi 图标。
- VPN 已开启时结束诊断进程再冷启动，首次读取及默认网络回调同样返回 `Wifi`；关闭 VPN 后恢复为 Wi-Fi 默认网络，结果不变。未使用网络的 `VALIDATED` 能力判断连接类型。
- 79 个单元测试通过，其中 16 个网络测试覆盖断开的候选网卡、双连接顺序、VPN 继承的 transport、未知 SSID 和原有兜底行为。有线及双物理连接没有真机条件，仅做自动化验证。
- **验证边界**：电视原有 Aerial 1.50 与本机签名不同，没有覆盖安装或卸载原桌面，所以完整首页、控制中心和 Activity 生命周期仍需使用匹配签名的完整包回归。此次只确认实际检测代码及原有图标在诊断包中的行为。临时包和电视上的测试文件已清理，VPN 恢复关闭，未修改订阅、节点、路由配置或户主数据。
- standard / guard release 构建通过；全量 `lintStandardRelease` 仍有 22 个非本次网络文件的错误（包括 `UhdCanvas` 的 API 兼容性、Media3 opt-in 等），未在此次修复中顺带修改。

## 控制中心网络入口（H55E9A，#760）

2026-10-28，在 H55E9A（Android 8.0.0 / SDK 26）确认：`com.android.tv.settings`
同时包含 Android TV 的 `connectivity.NetworkActivity` 和海信自己的
`com.hisense.systemsettings.MainActivity`。原来的候选顺序先打开前者；#760 的用户报告
它的连接页或高级选项崩溃，海信自己的设置页能用。

- 海信入口：`android.settings.WIFI_SETTINGS`，显式组件
  `com.android.tv.settings/com.hisense.systemsettings.MainActivity`。从 Aerial 上方启动时，
  截图确认直接弹出海信自己的 Wi-Fi 列表，不需要先在总设置中选择网络。
- `SystemProbe` 和 Lite 的 `SystemIntents` 仅在该组件存在、启用且导出时优先使用它，
  不按品牌名或 `VIDAA_TV` 型号判断。其他电视的候选顺序不变；完整版保留原有启动失败和闪退回退机制。
- 自动化：88 项单元测试通过，新增 7 项覆盖海信优先级、未安装/未导出/禁用时的回退、
  小米有线/无线优先级、TCL 标准 Wi-Fi action，以及实际启动 action 和通用设置入口不变。
  standard、guard、Lite release 构建及 Lite lint 通过。
- 普通应用权限验证：独立包名的 release 诊断包直接编译当前 `SystemProbe`，执行 speed 编译后，
  系统日志确认由诊断包的普通应用 UID 发起上述显式 Wi-Fi action，海信设置页收到真实遥控器
  返回键后回到诊断页。测试包及电视上的临时文件已清理，没有改变默认 HOME 或网络配置。
- 验证边界：本机没有与电视上 Aerial 1.61 匹配的签名密钥，未覆盖安装或卸载原桌面。
  完整控制中心点击流程、连接/更换 Wi-Fi 和高级选项未验证；#760 的另一台
  85E5N Pro+（MT9653）以及 Android 4.x 的 Lite 尚未上机验证。

## Android 14 应用内更新无响应（MT9655，#1162）

2026-11-02，报告人提供 VIDAA_TV / MT9655（board `VX5SPRO`，平台属性 `mt5877`），
Android 14 / SDK 34，固件 `07.02.70.202606170419`：从 1.71 应用内升级到 1.78 时，
APK 已下载、会话已提交，但数分钟内没有确认页或安装结果，连点会积累多个会话。
报告人核对了安装权限和签名，`adb install -r` 已成功覆盖到 1.78。
`ACTION_VIEW` + APK MIME 能解析到系统 `InstallStart`，旧版应用内升级也曾成功。

- 代码缺口：原来只有 SDK < 31 才等待提交后的响应；Android 12+ 可能免确认安装，
  因此被排除，但该固件不回应时就永远到不了 `ACTION_VIEW` 兜底。
- 补丁（PR #1167 合入 main，未发版）：Android 12+ 等待 120 秒，9–11 保留 8 秒；确认页仍等 4 秒。
  合入时又加了一条：安卓 12+ 只有 Aerial 自己是安装来源时才可能免确认安装，adb 装的（报告人这台
  `installerPackageName = null`）或系统安装器装的，系统一定会问，所以也只等 8 秒（`Updates.mayInstallSilently`）。
  等待期间防止重复提交，离开桌面不清会话，后台超时延后到回桌面再打开安装器。
  在后台收到的确认请求也等回桌面才打开，避免把「主页已暂停」误判成确认页未出现。
  面板区分「等待系统安装」与「已打开安装程序」。没有增加机型硬编码，也不清理历史会话。
- **尚未在报告人的电视验证**。120 秒不保证涵盖所有正常安装耗时；需回归较慢的免确认安装，
  以及 `ACTION_VIEW` 覆盖升级后的桌面守护权限。已装 1.78 的用户要先手动装含补丁的版本，
  才能验证下一次应用内升级；新 APK 中的代码不能修复旧进程当前正在执行的更新流程。
- 自动化验证：17 个会话回归用例通过（SDK 28/30/31/34），更新模块共 60 项、完整 guardDebug
  单测 192 项通过；standard / guard release 构建及 lintVital 通过，不代替上述真机验证。

## 还原

- `tools/restore.sh` 用 `settings global aerial_vt_home_pkg` 里记下的原值还原 `persist.vt.use_home_pkg`。1.15 及以前是手动改的属性，没有记原值：这时如果属性是 `app.orchard.tv` 且装有 `com.jamdeo.tv.vod`，就还原成聚好看（#40 的报告人发现的，2026-10-22 起）。

## 待机唤醒后时钟暂时显示旧时间（Android 8.0 / bigfish）

2026-10-24 通过 ADB 只读检查了一台海信 `H55E9A`（`ro.product.hisense.model`；系统型号 `VIDAA_TV`，Android 8.0.0，设备 `Hi3751v811` / 平台 `bigfish`，Aerial 1.41 / versionCode 44）：

- 用户报告开机先显示关机前的时间，稍后才恢复。日志中 Aerial 的同一个进程在 02:08:08 `onStop`，09:48:00 `onStart` / `onResume`，这次是保留进程的待机唤醒。
- `auto_time=1`、`auto_time_zone=1`，时区 `Asia/Shanghai`。`dumpsys alarm` 的最后一次系统时间变更为 09:47:59.928，早于 Aerial 恢复界面；09:48:08 的系统网络校时日志也已是正确时间。
- `HomeChrome.rememberNow` 原来保留 Compose 状态，仅靠协程等到下一分钟刷新，没有响应界面恢复、亮屏或系统校时。`MainActivity.dayReceiver` 虽监听校时，却只更新壁纸。因此系统时间已经正确时，界面仍可能暂时保留待机前的值。
- 源码补丁改为前台监听 `TIME_TICK`、`TIME_SET`、`TIMEZONE_CHANGED`、`SCREEN_ON`，并在 `ON_START` / `ON_RESUME` 立即读取时间；首页和 Dream 共用这条逻辑。
- **验证边界**：以上为原版的真机日志与源码分析；`:app:compileStandardReleaseKotlin` 通过。修复版尚未安装，也未验证真实待机唤醒。当前机器缺少与已装 APK 匹配的签名密钥。未改电视设置、未卸载应用。

## 系统屏保起不来（VIDAA X Pro MT9655 Android 14，85V1KD-S T963D4 Android 11）

- 屏保设成 Aerial 的 Dream 后，Aerial 用 Somnambulator 请系统起屏保，系统没有起：Aerial 30 毫秒后又回到前台（#525 的日志）。用了航拍壁纸时，壁纸的播放器已经为屏保让出解码器，于是停住（#533）。
- 1.48 起：请求后 1.5 秒内 Aerial 仍在前台且有焦点，就改放 Aerial 自己的屏保，这个进程里不再请系统起。没在海信真机上验证。
- E7K 75（VIDAA_TV，MT9653，Android 11，#2184）：屏保选「系统内置」，在首页按返回没有反应。这一项只请系统起屏保（Somnambulator），起不来时没有退路，看来和上面是同一个原因（还没有诊断）。VIDAA 自己的屏保是 `com.vt.ambiencelife`（见下面「开机直达」一节），入口还不知道，已请报告人在它显示时抓前台 activity；知道入口后可以像小米那样直接打开（`SystemScreensaver.startFirmware`）。
- 2026-12-31 报告人回复：停 5 分钟海信自己的屏保也不出来；`screensaver_enabled=1`，组件和默认组件都是 `com.google.android.deskclock/com.android.deskclock.Screensaver`。2.41 起请求后 1.5 秒 Aerial 仍在前台、或者组件所属的 App 根本没装，就放 Aerial 的时钟屏保（安卓 9 模拟器上同样的组件、没装这个 App，验证过；海信上没验证）。

## 系统屏保开始约 2 秒被一个返回键结束（75E3F，NOVA72691，安卓 9，#1599）

- 报告人用 `PREVIEW_SCREENSAVER` 起屏保、全程不碰遥控器：`screensaver starts as the system dream` → 0.3 秒后 Aerial 的 `onResume`（闪一下桌面）→ 约 1.8 秒 `dream woken by KEYCODE_BACK`，之后屏保又起来并稳定。
- main 上（未发版）：屏保开始 3 秒内来自「无设备」（`deviceId` ≤ 0）的返回键不结束屏保，记 `dream: Back from no device`；唤醒日志加设备号。这是猜固件注入的键不带设备号，没有海信真机验证；TCL MT5879 上 `input keyevent BACK`（设备 -1）在头 3 秒被忽略、之后能唤醒。开始时的黑屏和闪桌面没改。

## 4K 界面和 USB 口（Vidda G7，#896 #875）

- Vidda G7（VIDAA_TV，MT9655，板 VX5SPRO，Android 14，报告人贴的输出，2026-10-29）：`ro.vt.4KUI_ability=2.1`、`ro.vtf.4kui.mtk=1`、`ro.vt.4k_whitelist_support=1`、`2K_4K.Supported=true`、`ro.surface_flinger.max_graphics_width/height=3840/2160`，`wm size` 1920×1080，显示只有 1920×1080@60 一个模式。聚好看前台时 SurfaceFlinger 里它那一层缓冲 1920×1080、`is4kGraphicLayer=false`、DEVICE 合成：自家桌面也不是 4K 送显，4K 界面看来要进 `4k_whitelist` 才开。
- 同一位报告人的海信（MT9952，Android 14，#875）：`init.mt9952.usb.rc` 在 `sys.usb.config=adb` 时执行 `usb_otg_agent device`，OTG 控制器 `1c7a3e00.usb` 切到设备模式，接在上面的 USB 口不再认设备（2.4G 飞鼠接收器）。开机 `adb_enabled=1`，系统据此把 USB 功能设成 `adb`；`setprop persist.sys.usb.config mtp` 后重启恢复，网络 ADB 靠 `persist.adb.tcp.port=5555` + `persist.service.adb.enable=1` 维持。Aerial 不写 USB 配置，`keep_adb` 只在 `adb_enabled` 变 0 时写回 1。小米 MFTR0 是同样的规则（见 xiaomi-mitv-mftr0.md）。

## 75E8H 的音量条和亮度条（#1025，MT9652 m7642，安卓 9，VIDAA 6.6）

报告人（Agent）实测：没有 `picture_backlight`；`screen_brightness` 写得进去但面板不变；`media volume --stream 3 --set 2` 让 AudioService 的当前值变了，电视实际音量和 `volume_music` 不变，遥控器音量键正常、Aerial 面板的数字会跟着遥控器变。亮度可以在 device profile 里加 `"ignoresScreenBrightness": true`（adapt.md 已补）；音量还要看 `dumpsys audio` 里是不是 fixed volume、走 HDMI/CEC，已问。

1.78 起 VIDAA 的亮度行打开电视设置，但走的是 `ACTION_DISPLAY_SETTINGS`，这台打开的是「互动屏保和校准」。报告人（2026-11-02，抓了按键、界面和日志）确认：
- 背光值在 `com.android.tv.settings` 的 `PictureManager.getCustomBacklight()`，`screen_brightness` 恒为 127，和面板无关；
- 真正一步到位的是遥控器设置键（Linux keycode 141）弹出的「常用功能」里的「屏幕亮度」浮层，只认内核层按键，App 和 `input keyevent` 都弹不出；
- `am start -a android.settings.IMAGE_SETTINGS` 打开图像页，里面有「屏幕亮度设置」；`android.settings.LIGHT_SENSOR` 是智慧光感开关；
- 音量走海信中间件（`com.jamdeo.tv.service` 的 `JamdeoVolumePanel` → root 进程 `hstvos`），不经过 AudioService。

main 上（未发版）亮度行先试 `android.settings.IMAGE_SETTINGS`（非标准 action，只在固件声明时用），再退回显示设置。没有海信真机验证。

## 待机唤醒后配置接收器又被停用（Vidda 75E5K，MT9653，安卓 11，#1181）

报告人实测：海信「启动管理」在唤醒后约 2 秒把 `ConfigReceiver`、`BootReceiver` 写进 `disabledComponents`，晚于 SCREEN_ON 和 onStart 时的检查，只有通知监听重绑那一次能清掉，而且不是每次唤醒都有。main 上（未发版，995c0e3）每次恢复后 5 秒、15 秒各再查一次。没有海信真机；小米上 shell 停用不了组件，模拟不出来。

## 网络按钮：海信页和原生页（#1095 #826 #760）

1.71 起「网络」先开海信自己的网络页（#760 H55E9A 安卓 8 上原生 `NetworkActivity` 的子页会崩，#826 也要海信的新界面）。海信页里没有代理；#1095 的 VIDAA_TV（MT9603 / mt5873，安卓 11）上原生页 `com.android.tv.settings/.connectivity.NetworkActivity` 能打开、能设代理、不崩。按机型选哪一页属于偏好，留到功能轮次；变通办法是 `adb shell am start -n com.android.tv.settings/.connectivity.NetworkActivity`。

## 开机直达：`persist.sys.boot.source_pkg`（#1274 #1227 #1495 #1727）

VIDAA_TV（MT9655，Android 14，固件 07.02.70.202605110330）上，报告人反编译 `TileTransition` 发现 `AppSwitchManager.switchToAppForSTR` 读 `persist.sys.boot.source_pkg`，按包名启动固定应用。只设它：待机唤醒进 Aerial，冷启动仍回聚好看；和 `persist.vt.use_home_pkg` 一起设（两项原值都是空）：完整重启后 `sys.boot_completed=1` 时前台已是 Aerial，60 秒无操作后是 VIDAA 自带氛围屏保 `com.vt.ambiencelife`，按键回 Aerial。两项都只能由 ADB（shell）写，Aerial 自己写不了，固件改回后 App 补不回来（#1227 在 E7Q 上见过 `use_home_pkg` 被改回）。目前只有这一台的实测，要不要进安装脚本、限定在哪些固件上，等更多 VIDAA / MT9655 机器确认。

## 我的视频壁纸黑屏（MTK9652，#1251）

2026-11-04，VIDAA_TV（`MTK9652` / `m7642` / `hisense_m7642_cn`，Android 9，armeabi-v7a，2.4 GB），Aerial 1.83 standard，壁纸 `videos:mine`、一直动，画质 `dolby_vision`。

- 现象：控制中心盖上来后背景变黑，按上下键时也黑，等几秒或退出后恢复。报告人说航拍也一样，但诊断里只有视频壁纸的记录。
- 诊断：`film glass copy=false copy_slow=true`，这台 PixelCopy 读得到但太慢，停用后每次暂停都走 `MediaMetadataRetriever`；日志里 4 次都是 `stops` 后 0.6–1 秒 `starts`，50–100 ms 内 `video wallpaper failed (ERROR_CODE_DECODING_FAILED)`。推测是读帧还占着硬件解码器时暂停的播放器恢复，解码失败；当时出错就删掉这部片子、换下一部，下一部出画面前一直黑。
- 改法（`VideoWallpaper`）：不模糊首页的面板下只暂停不取帧；取帧优先在 App 里软件解码关键帧，MediaMetadataRetriever 只在播放器放开后用；出错先重试同一部、遮罩收起露出图片。
- **没在海信上验证**：维护者手上没有这台。小米 MFTR0 上回归过：控制中心里暂停、恢复从原位置接着放；从控制中心进设置再回来，App 内解关键帧 0.5–0.7 秒，视频从那一帧的时间接着放；屏保来回不黑。

另一台 VIDAA_TV（MT9655，VX5SPRO，固件 07.02.70.202606170419，#1495，报告人 Agent 实测）：只设 `persist.vt.use_home_pkg` 时冷开机 2–6 分钟内聚好看反复抢前台、守护拉回 3.6 秒又被顶掉，Aerial 的 `BootReceiver` / `ConfigReceiver` 被置成 disabled（`revival: cleared disabled ... override (was 2)`）；补设 `persist.sys.boot.source_pkg=app.orchard.tv` 后 `adb reboot` 全程没有 onPause，8 分钟稳定。

第三台：海信 85U7Q（VIDAA_TV，MT9655 / mt5877，安卓 14，固件 07.02.70.202606040023，#1727，报告人 Agent 实测）：只设 `use_home_pkg` 时 `adb reboot` 后属性被改回 `com.jamdeo.tv.vod`、`SYSTEM_ALERT_WINDOW` 被改回 ignore、开机期间 Aerial 进程被移除 3 次、守护一直 `Binding services`；补设 `boot.source_pkg`（原值空）后重启，3 分钟每 10 秒采样前台都是 Aerial，两个属性都保留。没测拔电冷启动和待机唤醒。这台 ADB 只有无线调试（TLS，`adb pair`，端口每次重启变）。`dumpsys tv_input` 为空，但 shell 发 `com.jamdeo.tv.policy.SILO_SWITCH_EVENT`（`-p com.hisense.tv.tiletransition --ei silo_input_src_id 1283`）能切到 HDMI 3，`settings get global touch_angle_*` 里有 HDMI 1/2/3 = 1281/1282/1283（没进 Aerial）。

安卓 11 上也有效：Vidda X75 Ultra（75V7N-Ultra，VIDAA_TV，MT9653 / board mt5879，安卓 11，固件 02.02.70.01，#1788，报告人实测）：`install.sh` 只设了 `use_home_pkg`（当时只在安卓 14 设 `boot.source_pkg`），手动补设 `boot.source_pkg`（原值空）后 `adb reboot`，28 秒采样前台是 Aerial、没有聚好看首屏，两个属性都保留；待机唤醒聚好看先出来，0.5–1 秒后自己切到 Aerial。开机时 Aerial 崩过一次（`MainActivity.onWindowFocusChanged` 在用户解锁前读设置，见上面「开机反复选择桌面」），2026-11-27 起不再在解锁前读（main，下个版本）。

2026-11-23 起 `install.sh` / agent.md：安卓 14 及以上、装有聚好看、`persist.sys.boot.source_pkg` 为空时设成 Aerial，`aerial_boot_source_pkg` 记 `-`，`restore.sh` 清空；2026-11-27 起放宽到安卓 11 及以上（#1788）。我们没有海信真机，脚本这一步只跑了离线测试。

## 海信 E8H（m7642，安卓 9，#1227）

只读信息：`wm size` 1920x1080，唯一显示模式 1920x1080@60，面板和输出时序是 3840x2160（显示引擎在 SurfaceFlinger 之后放大 2 倍），`ro.his.tv.osd_video_separated=0`；4K 只走视频平面（侧带）。App 层改不了，不开 4K 画布。

## U8E（HISIV810，安卓 8）冷启动紫屏（#1305，报告人实测，没有修）

2019 款 ULED U8E：standard 版设成默认桌面、接着机顶盒 HDMI 时，冷启动后整屏紫色，显示驱动卡住；只有拔掉机顶盒 HDMI 并卸载 Aerial 才恢复（缺一不可），恢复出厂后再接管、冷启动又出现。共同因素是「第三方桌面参与开机时的显示初始化」+ HDMI 信号，具体原因不明，维护者没有这台。报告人之后只把 Aerial 当普通 App 用（不开无障碍、不给通知使用权、主页键不选 Aerial）。这台不要设默认桌面；guard 版有没有同样的问题没人试过。

## 激光机型的亮度（Vidda M2 Pro 高亮版，MT9653，Android 11）

2026-11-01，在 Vidda M2 Pro 高亮版（型号代码 `VL5R-PRO`；`ro.product.model` 报 `VIDAA_TV`，
MT9653，Android 11，Aerial 1.76）上实测。这台是激光超短焦投影，
此前控制中心的亮度行对它不起作用：`screen_brightness` 写得进去，画面完全不变（216 → 30 与前一张截图
逐像素无差别），和 #1025 在 75E8H 上报的现象一致。

- **真实控光在固件的 `PictureManager` 里**，不在 Android 的设置里。`com.jamdeo.tv.*` 位于
  `/system/framework/com.jamdeo.flow.jar`（boot class path），任何 App 都能直接反射调用，
  不需要权限、root 或系统签名：`TvManager.getInstance().getPictureManager(context)` 之后，
  `setCustomBacklight(0..10)` / `getCustomBacklight()` 就是原生设置「图像 → 亮度」的那 0–10 档。
  验证方式：让户主在原生设置里反复拖亮度，同时由探针每 400 ms 采样全部画质字段，只有
  `getCustomBacklight` 跟随变化、其余全程不动；写入侧同一字段同一量程，闭环成立。
- **判定激光机型用 `getLaserOverLapOrCL0Mode`**（CL0 是激光光源），普通海信没有这个方法。
  没有按 `VIDAA_TV` 判断（所有海信都报这个名字），也没有写进 `devices.json`。
- **亮度模式共 7 个，与 `getBacklightMode` 的对照**（逐个提交后回读）：

  | 模式 | `getBacklightMode` | `getCustomBacklight` | `getLaserOverLapOrCL0Mode` |
  |---|---|---|---|
  | 明亮 | 16384 | 10 | 0 |
  | 标准 | 8192 | 8 | 0 |
  | 柔和 | 2 | 4 | 0 |
  | 动态 | 4096 | 不固定（随画面，实测 7 / 3 / 5） | 0 |
  | 超新 | 131072 | 10 | 2 |
  | 超频 | 65536 | 10 | 1 |
  | 自定义 | 0 | 用户上次档位 | 0 |

- **只有「自定义」的档位归用户管**：明亮 / 标准 / 柔和 / 超新 / 超频 都写死自己的档位（动态不写死，
  它自己会动，见下一节），并且**丢弃**对 `setCustomBacklight` 的写入（回读纹丝不动，但值会记进
  自定义槽位）。所以 Aerial 写入前先 `setBacklightMode(0)`，这正是原生设置在户主拖动亮度滑杆时
  自己做的事——效果就是「一拖亮度，模式变成自定义」。切回「自定义」时系统自动恢复上次档位，
  Aerial 不需要自己记。
- 切模式只要一条 `setBacklightMode(...)`，预设档位和 `getLaserOverLapOrCL0Mode` 由系统联动写入，
  不用再单独调 `setLaserOverLapOrCL0Mode`。
- 「超新 / 超频」偏黄来自激光叠加（CL0Mode 2/1）改变合成白点，不是亮度也不是色温
  （`getColorTemperature` 七个模式恒为 4）。
- 无用的通道（勿再试）：`screen_brightness`（激光机不控光源）、`setBrightness`（只改画质黑位，
  肉眼无感）、`setLightModeStatus`（第三方关不掉，恒为 true）、`setLightModeValue` /
  `setMinBackLight` / `setLaserCL0Index`（空操作）、`setBacklightMode(8192 | v)`（被归一化，
  BacklightMode 是离散枚举而不是标志位）。

Aerial 的处理：`system/HisenseLaserPanel.kt`；`Brightness.level` / `adjust` 最前面分派，
控制中心 `steps = 10`（11 档，其余电视仍是 20 步 5%），行里显示档位而不是百分比
（`4`，不是 `40`；原生设置那一栏也是 0–10），亮度行在屏幕上时每 700 ms 轮询一次
（系统改亮度不发广播，和极米同一个理由）。面板关着时一次都不读：控制中心为首次打开
做的那个 1% 透明预热副本会把这一页也组合一遍，它的轮询被 `poll` 参数挡掉。
验证范围见 HANDOFF 里 2026-11-01 那一条。

## 海信 GX27 显示器（MT9655，mt5877，安卓 14，#1461，报告人 Agent 只读实测）

`vendor.display-size = 3840x2160`、`ro.vtf.4kui.mtk = 1`、`ro.vt.4k_whitelist_support = 0`、`ro.surface_flinger.max_graphics_width/height = 3840/2160`，`dumpsys display` 只有 1920x1080@60。SurfaceFlinger / MStar 记录 Timing、Panel 3840x2160，Display Region 1920x1080，Aerial 那一层 1920x1080 缓冲放大送显。`/vendor/etc/uhd_keeping_packages.xml` 是空名单；`vt-extensions` 有 `set4KUIEnabled`（要 `SET_SCREEN_COMPATIBILITY`）。`wm size 3840x2160` 不生效。

报告人后来用 root 试了（1.94）：`--ez uhd_canvas true`，再临时把 `ro.odm.tcl.panel_resolution` 设成 3840x2160，Aerial 拿到 3840×2160 的缓冲，MStar HWC 显示 4K=Y。2026-11-12 main 上 `UhdCanvas` 也读 `vendor.display-size` 算面板尺寸，不用再伪装 TCL 的属性（只在强制打开时起作用；App 能不能读到这个 vendor 属性没在真机验证，诊断的 uhd 一行会写出面板尺寸）。看起来是否更清楚、卡不卡，待报告人说。

报告人 1.95 复测（2026-11-12）：只发 `--ez uhd_canvas true`，诊断 `uhd 2.0 (forced: 3840 for a 1920 UI)`，SurfaceView 缓冲 3840×2160，MStar HWC 4K=Y；肉眼更清楚，上下移动有小掉帧。自动打开仍不做（帧数要先看）；报告人另提圆角从直边过渡处不顺、功能图标是位图在 4K 下发虚，记为界面改进。

## 海信 VIDAA_TV MTK9632（m7332，安卓 9，#1447）

1.92 的壁纸取帧（PixelCopy 读视频平面）在厂商 `libstagefrighthw_yuv.so` 的 detile 里 SIGSEGV（RenderThread），每 30 秒崩一次，系统把守护的重启推迟 4 小时，主页键回聚好看。之前有一次取帧返回绿色。1.94 起取帧前在磁盘记一笔，下个进程发现就不再在这个固件上用 PixelCopy。1.76 没有这条取帧，连跑 9 天正常。

## 100U7S-PRO：USB 调试开着重启，USB 口全部断电（#1478，报告人实测）

MT9655（mt5877），安卓 14。USB 调试（ADB）开着时断电重启，所有 USB 口（包括指向遥控器的接收器）都不供电，遥控器和 U 盘都用不了，也就没法再到设置里关 ADB。重启前把 USB 调试关掉就正常。这是固件行为，和 Aerial 无关：装完以后不需要 ADB，Aerial 照常工作；`keep_adb` 开着时 Aerial 会在开机后把 ADB 打开，这台要先关掉它：
```
adb shell am broadcast -a app.orchard.tv.CONFIG -n app.orchard.tv/.guard.ConfigReceiver --ez keep_adb false
adb shell settings put global adb_enabled 0
```

## 98E7Q（MT9655，安卓 14，#1470）：遥控器的语音键和鼠标键不管用

装 1.94 后报的。诊断里守护把语音助手 `com.keylab.speech.view.vidaa/com.ju.secondscreen.HomeActivity` 当原桌面拉回过一次（#261 时 MT9653 的固件在主页键和唤醒时会拉起它，所以守护认它）。是不是按语音键时拉起的、鼠标键走哪里，等报告人的日志。


## MT9653（V3N_X，安卓 11，#1526，报告人 Agent 实测 1.96）

- 固件会把 `persist.vt.use_home_pkg` 和 HOME 角色改回聚好看（`com.jamdeo.tv.vod`，priority=50），没重启也会改回；主页键靠守护，开机先出聚好看。`cmd role get-role-holders` 不支持。
- `TvInputManager` 列不出输入；按固件名字的 4 个 HDMI（`hisense:1281`–`1284`）能切到对应的口，固件叫 `HDMI 3 / eARC`。
- 亮度：`picture_backlight` 不存在，`screen_brightness` 能写但面板不变，`ignoresScreenBrightness` 后不再显示亮度条。
- 杜比视界影片在这块芯片上解得慢（`decoded: false in 5390 ms`，掉帧），航拍画质选 1080p 或 4K。

## Vidda VL7R-PRO 激光投影仪（MT9655，mt5877，安卓 14，#1605，报告人 Agent 实测 1.99）

- **芯片与架构**：MT9655（mt5877，mt9952，板型 `LASER_MICRO_3DTOF`），Android 14（API 34），构建号 `UQ1A.240105.004.A1`（07.02.70.202512281739），3.7 GB RAM，1080p UI（320 dpi）。
- **光学与对焦驱动**：投影仪特有，`com.hisense.screen`（`/system_ext/app/Screen/Screen.apk`）管对焦与梯形校正，别动它。
- **桌面接管与 Home 键**：
  - `persist.vt.use_home_pkg = app.orchard.tv`
  - 原生聚好看桌面 `com.jamdeo.tv.vod` 声明优先级为 50，Aerial 声明为 0。
  - 在不停用原桌面的前提下，开机先显示聚好看约 2 秒后由守护平稳切入 Aerial；日常按遥控器主页键由守护稳定接管回到 Aerial。
- **工厂模式 M 与用户模式 U**：
  - M 模式（设计模式）可打开原生 AOSP 设置且 ADB 常开，但**完全屏蔽 OTA 固件升级**。
  - U 模式（用户模式）OTA 正常，原生设置被系统冻结（`enabled=2`）。Aerial 及其守护服务在 U 模式下自启与保活均完全稳定，建议日常保持 U 模式。
- **信号源与画质**：
  - 信号源切换依赖 `com.hisense.tv.tiletransition`（`TileAnimationService`），不可停用。
  - 激光亮度与色温：固件通过私有面板控制激光器输出，`screen_brightness` 与 `picture_backlight` 无法直接调控激光器功率。
- **系统屏保开始时闪一下首页**（75E3F / NOVA72691，Android 9，#1599）：屏保开始后约 0.4 秒 `mCurrentFocus=null`，随后 `Sys2023:dream` 才拿到焦点，中间露出首页一次；是固件把 dream 窗口拆下再装回，Aerial 拿不到重新装上的时机，暂时改不了（报告人的窗口采样和慢动作视频，没有真机）。

## VIDAA_TV（MSD6A828，Android 5.1.1，固件 01.02.40.01，#1703，报告人 Agent 实测）

- 实体遥控器按主页键：固件先按组件拉起聚好看（`com.jamdeo.tv.vod/com.ju.main.launcher.LauncherActivity`）约 0.5–1 秒，再把 MAIN 交给 Aerial（`persist.vt.use_home_pkg=app.orchard.tv`，日志里没有守护拉回）。ADB 注入的 HOME 不经过这段，测不出来。
- 装有 VIDAA 包时守护不开按键过滤（`keysPassThrough`）。报告人试 `filterHomeAlways`：重启前不闪，重启后主页键被吞、停在聚好看，已撤回。这一下闪是固件行为，目前没办法。

## HZ32E35A（MSD6A348，安卓 4.4.4，Aerial Lite）：拔电冷启动后整机没声音（#1880，Lite 1.55 没修好，之后又改过，待报告人验证）

报告人：Lite 当默认桌面时，拔电再开机先在聚好看启动画面停约一分钟，进 Lite 后整机没声音（原桌面里也没有），切一次信号源就恢复；卸载 Lite 后正常。没声音时安卓这边全正常（未静音、15/15、ALSA 在消费数据）。日志里海信 `com.jamdeo.systemui.internal.FactoryModeManager` 一直在等默认桌面：`checkDefaultHomeActivityLaunched() for component=com.jamdeo.tv.vod/com.ju.main.launcher.LauncherActivity`、`DefaultHomeActivity has not been launched, wait until it gets up!`，循环不停。推测海信开机的收尾（含功放通路）要等聚好看的主页起来一次。已请报告人没声音时用 ADB 打开一次聚好看主页看声音会不会回来；回来的话，Lite 可以在这类海信上开机后先让聚好看起来一次。没有这台，没验证。

2026-12-23：报告人确认冷启动没声音时，用 `SourceService`（普通 App 能绑定）切到一个信号源再切回 2562，声音就回来；只打开 LiveTv 或聚好看不行。Lite 已照此做（`HisenseBootSound`，`devices.json` 的 `bootSourceVia: 1281`，按 `VIDAA_TV` + `MSD6A348`）：开机 5 分钟内 Lite 启动时做一次，每次开机只做一次；当前不在 2562 时不动。手上没有这台，等报告人确认。没恢复时看 `logcat | grep "boot sound"`。

2026-12-25：Lite 1.55 在报告人的电视上没有切源，也没有声音。没声音时 `getCurrentInputSource` 读到的是 2304（CUSTOM），不是 2562，所以 1.55 判断后什么都没做。报告人用自己的测试 App 找到了真正的原因：
- 海信 SystemUI 的 `FactoryModeManager` 开机时等聚好看的主页起来一次，没起来就一直停在开机画面，也不执行收尾的「全局解静音」，策略静音位一直锁着。切源能重建通路，但解不开这个静音位。
- 绑定 `com.jamdeo.tv.service/.AudioService`（普通 App 可以），调 `setAudioMuteType(0..9, false)`（事务 9），声音立即恢复，不用切源。`getMuteFlag`（事务 1）在没声音时也返回 false，不能用来判断。
- BOOT_COMPLETED 后 3 秒拉起聚好看主页，再过 3 秒回桌面，等待循环就结束了，开机画面也很快放行；聚好看被开机画面盖着，看不到。报告人连续两次冷启动都成功。

Lite 改成照这个做（`bootUnmute`），不再切源。儿童模式下不拉起聚好看，只解静音。手上没有这台，没在真机上验证；安卓 5 模拟器上用两个替身 App（同包名的服务和桌面）走过整个流程：开机后 3 秒原厂桌面起来、再 3 秒回 Lite、按键在 Lite，解静音每 15 秒一轮，每次开机只做一次，`getMuteFlag` 为 true 时跳过。

## H43E3A（VIDAA_TV，MSD6A648，安卓 6，Aerial 2.25）：从 HDMI 回来闪画面、别的 App 硬解失败；面板背光 0..30（2026-12-08，报告人逆向 + 实测，私下发来的报告）

- **HDMI 不释放**：海信 `AppSwitchManager`（`com.hisense.tv.tiletransition`）只在自家 Tile 切换离开信号源时把源切回 Android（`STEP-3A SET INPUT SOURCE:2562`）。从 `com.jamdeo.tv.livetv` 按返回、或守护直接拉起 Aerial，都跳过这一步，中间件停在 HDMI（`1281` / `1282`）：窗口切换时透出约 250 ms 的 HDMI 实时画面；`TVMW` 一直占着 `RMAllocator` type 12（`TV un-release !!!`），BV、HGhubX 的 `OMX.MS.AVC/HEVC.Decoder` 从 CMA 拿不到约 108 MiB（`cma pool get memory fail` / `Vdec Init Failed`），要进一次海信媒体中心再出来才好。
- **释放办法**：`com.jamdeo.tv.service/.SourceService` 导出、不要权限，`ISourceRemoteService` 的 `getCurrentInputSource`（tx 2）/ `setCurrentInputSource`（tx 1）。当前源高字节是 `0x09`（2305 存储）或 `0x0A`（2562 自定义）就是 Android 自己，否则切到 2562（不行再 2305）。报告人用自己的 App 从 HDMI2 拉起 Aerial 后切 1282 → 2562：不再闪，BV / HGhubX 马上出画，再切回 HDMI 声音画面正常。
- main 上（2.26 之后）：`HisenseSources.releaseToAndroid`，Aerial 回到前台 150 ms 和 850 ms 各查一次（第二次兜住原桌面一闪后 `AppSwitchManager` 又写回 HDMI）；先用 `SourceManager` 反射，没有方法再用原始事务；3 秒内刚开过信号源、或主页壁纸是信号源时不做；只在有 tiletransition 服务的电视上排队。**没真机验证**。
- **面板背光**：`com.jamdeo.tv.service/.ConfigurationService`（`IConfigurationRemoteService`，导出、不要权限）。`OPTION_BACKLIGHT_MODE = 0x03000016`、`OPTION_CUSTOM_BACKLIGHT = 0x03000017`；`getConfig`（tx 2）写 `source, option, 1`，回 `非 0, type, int`；`setConfig`（tx 1）写 `source, option, 1, 1(INT), value`，回 `非 0`。`libhs_dtv_middleware.so` 的 `HsEnergy::SetBacklightUserValue` 只收 0..30、且背光模式必须是 0（用户），所以写之前先把模式切 0；0 也有最低 PWM，不会黑屏。实测 25 → pwm 138、30 → 255，22–91 ms 生效。
- main 上（2.26 之后）：`VidaaBacklight`，只在有 `/system/lib/hsmwlibs/libhs_dtv_middleware.so` 和 ConfigurationService 时接管（别的 VIDAA 的选项量程可能不同）；控制中心亮度行显示电视自己的 0–30 档、一下一档，开着时 700 ms 轮询（同激光机）。Lite 同步。**没真机验证**，单测用假服务核对了报文顺序。

## HDMI ARC 音量显示（75E3F，Android 9）

HDMI 2 ARC 连接小米电视音响 2.1 时，实体遥控器按一次音量减，音响从 32 降到 30，但 Android `STREAM_MUSIC` 和海信 `com.jamdeo.tv.AudioManager.getVolume()` 均保持 11；`Settings.System.volume_music` 为 5。固件 `getAudioOutputDevice()` 返回 2，对应 `EnumConstants.AudioOutputDevice.TIL_AUDIO_HDMI_ARC`。普通诊断 App 无需特权即可读取这些接口。现场 `getHdmiARCStatus()` 为 true，`getHdmiArcEnable()` 却为 false，所以不能仅凭这两个开关判断当前输出。

`HisenseArcVolume` 在工作线程读取当前输出，动态获取固件的 ARC 和电视扬声器枚举。ARC 时控制中心保留扬声器图标、隐藏音量条，显示「外置音响 · ARC」；切回电视扬声器恢复数字。文字固定单行，超长时用省略号，不持续滚动。其他电视共用的 `cc_volume_external` 文案保持原样。输出未知或接口异常时回退已有检测，音量加减和静音逻辑不变。此固件没有标准 `hdmi_control` 服务，也没有直接暴露的 CEC 设备节点，尚未找到音响真实音量读数。

验证：346 项 standard 单测通过，release 构建及 lintVital 通过。在 75E3F 上使用独立 guard release 测试包，连同 APK 自带的 28.dm 安装，确认 dexopt 为 speed-profile。本轮精简文案后复测：ARC 显示「外置音响 · ARC」，切到电视扬声器恢复数字 17 和音量条，切回 ARC 恢复短提示。另用仅限诊断包的临时资源覆盖制造英文长文案，确认单行省略号。短文案及超长文案的状态行在间隔 8 秒的截图中均逐像素一致，没有滚动。测试资源覆盖与独立测试包已移除，官方桌面保留。其他海信固件未真机验证。

## 视频 App 起不了播，要重启才好（Vidda MT9669，安卓 9，#2056，报告人日志）

- 解码器是 MStar 的 `OMX.MS.AVC.Decoder`，只有一路 `Stream_0`。冷启动后，壁纸影片还没出第一帧就打开视频 App（BV2），Aerial 释放播放器时这一路没有还回去（`media.resource_manager` 里一直挂着），之后所有视频 App 都拿不到解码器，只能重启。等壁纸出过画面再进 App 就没事。
- main 上（未发版）：解码器名字以 `OMX.MS.` 开头、还没出第一帧时，先暂停，等第一帧再释放，最多 5 秒（`LiveWallpaper.settleDecoder`）。代价是开机后马上进视频 App 时，App 起播可能要等一下。没有真机验证。

## VIDAA C3 Pro（#2034，报告人 Agent 实测）

- 4K：`ro.vt.4KUI_ability=2.1`、`ro.vtf.4kui.mtk=1`，给 App 的显示模式只有 1920×1080。还缺聚好看在前台时的 `dumpsys SurfaceFlinger`，看不出能不能做 4K 界面。
- 亮度：画质接口在共享库 `com.hsp.rod`（JNI `libhsprod_jni.vt.hsp.so`），系统设置把它声明成可选库。哪个类、哪个方法管背光，还在等报告人列出 jar 里的类。
- 有一次开机停在聚好看：当时诊断里守护是 `enabled=false`，无障碍列表里没有 Aerial，Aerial 是手动打开的。还不知道是海信清了列表还是禁用了组件，已请报告人下次先读设置再打开 Aerial。

## 海信 70V1F-S（`NOVA72691`，NT72691，安卓 9，固件 04.02.60.03，PR #872，2026-10-28/29 报告人实测）

报告人用自己的桌面 App 试的，不是 Aerial。原桌面是 `com.jamdeo.tv.vod/com.ju.main.launcher.LauncherActivity`（聚好看），HOME priority 50，第三方桌面的 priority 被压成 0。

- **不要禁用聚好看的桌面组件**（`pm disable … LauncherActivity`）：开机不再发出 HOME 的 `START`，没有窗口可画，开机动画不退出，`sys.boot_completed` 一直为空（两次开机各看了 4 分钟）。换成系统设置里的 `.FallbackHome` 也一样，它反复 finish 再被拉起。
- `cmd package set-home-activity` 返回 `Success`，但只写成 `always="false"`，主页键仍进聚好看。
- `settings put system settings_startup_source_custom_pkg_key <包名>` 改了两次、重启两次，开机仍进聚好看（和上面「开机自启」一节一致）。
- 第三方无障碍服务能绑定，收不到聚好看的窗口事件，和 Vidda C1S（#545）一样。
- `adb shell input keyevent 3` 被固件吞掉，日志里没有任何 `START`。这台上测主页键只能用实体遥控器。
- 第三方 App 在 `boot_completed` 之后 8–10 秒才能启动，之前 `am start` 报 `Activity class … does not exist`。
- `am kill` 对聚好看无效；`am force-stop com.jamdeo.tv.vod` 能释放约 180 MB，下次开机系统照样拉起。
- **没测过的**：1.49 起的用量统计接管（C1S 上 1–2 秒回到 Aerial）、`persist.vt.use_home_pkg`、`persist.sys.boot.source_pkg`。报告里「不 root 接管不了」的结论不包括这三条。

## 杜比视界屏保变灰：取静帧的软解让电视退出杜比视界（H55E3A，MT9653 / hisense_m7642_cn，安卓 11，#2200，2.40）

- 报告人的日志：屏保的 `OMX.MS.DOLBY_VISION.DVHE.STN.Decoder` 起来后电视进入杜比视界（`u32TmpHdrType` 0x0 → 0x2），Aerial 接着用 `OMX.google.h264.decoder` 解一张静帧（`FilmKeyFrame`，给首页当壁纸图），电视马上回到 SDR（0x2 → 0x0），影片之后一直发灰。软解只解到内存，没有画面，固件的 HDR 状态照样跟着最后打开的解码器走。「我的视频」做屏保、桌面是航拍时也一样；桌面换成静态照片就不会。
- 2.41：海信而且有 MStar 杜比视界解码器时，可能放 HDR 的屏保（航拍选了杜比视界，或「我的视频」）期间不取静帧（`HdrStills`）。代价：退出屏保时首页从之前那张图接着放。没有海信真机验证。
- 报告人在 2.41 上确认不发灰了（`til_dolby_vision_status_cb : status = 1`、`HdrType is dolby` 一直在），但每次再进屏保都跳回本进程第一次的那张图（`82175C1F at 129847 ms` 连续五次）：拿不到新图被当成「图来晚了」，影片退回旧图的位置，还清掉了刚记下的位置。2.42 改成保留当前的片和位置。安卓 9 模拟器上强制走这条路径，系统屏保和 Aerial 自己的屏保都和旧代码对比过；没有海信真机验证。
- 对照（2027-01-01）：小米 MFTR0（同样是 MStar 杜比视界解码器，静帧走 `c2.android.avc.decoder`）和 TCL MT5879（静帧也是 `OMX.google.h264.decoder`）放杜比视界屏保、每 5 秒取一张静帧，HDR 状态都没有变，所以这两台不受影响、也不改。
- 杜比视界视频当桌面壁纸时取不到静帧（`video is video/dolby-vision`），是已知的：只解 H.264 / HEVC / AV1。

## 第一排是当前影片，往下翻到 App 页背景是另一部影片（VIDAA_TV MSD6A838，安卓 6，#2192，2.40）

- 每次停下都是 `wallpaper film: no frame copied; back to the last picture`。安卓 6 上不能拷屏、系统取帧也关着，只剩 App 自己软解；日志里没有解码失败的一行，多半是这台没有能用的 H.264 软解（连续三次没有就停十分钟，那行日志已经滚掉了）。2.41 起诊断的 Aerials 一段写明 `key frame decoders avc=…`，等报告人贴。
