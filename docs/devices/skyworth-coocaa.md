# 创维 / 酷开（Skyworth / Coocaa）

来自用户反馈，维护者手上没有创维。以下都是报告人的实测。

| 机型 | 系统 / 平台 | 结果 | 来源 |
|---|---|---|---|
| 65G60 / 酷开 9S60 | Android 8.0，MStar MSD6A848 | 主页键能回 Aerial；开机一定进酷开桌面：`sky_launcher`（在 system_server 里）读 `/system/pcfg/9S60_G60/config/general_config.xml` 的 `DEFAULT_HOMEPAGE` 按组件启动，不走 HOME 解析；守护在开机时的 `startActivity` 被 `CooCaaCheckDialogPermission` 丢掉（调用方没有可见 Activity）；`skyRMService` 切前台时会 force-stop 上一个第三方 App；开机把第三方 App 置成 stopped。报告人用 root 改 `DEFAULT_HOMEPAGE` 为 `app.orchard.tv/app.orchard.tv.MainActivity` 才开机直达。开机广告是 `com.tianci.ad`，`pm uninstall --user 0` 就没了 | #316 |
| 7T641（mt9633） | Android 13 | 冷启动约 60 秒黑屏：Aerial 早已画完，但 SurfaceFlinger 里它的窗口 `crop=[0,0,0,0]`；遥控器「播放」键在这台上发的是 Home，看视频时按到会被守护拉回 Aerial，然后又是 60 秒黑屏 | #321、#326 |
| K3 / 7T634_P3H（mt9633 / mt9952） | Android 13 | **1.87 standard（120）复测显示正常**，记录到 HOME 方式重开、`window focus true`、输入焦点 `OK`；放行 Aerial 自启动和后台保留后，实体 Home 与音量减短按正常。HDMI 接入时，仅 Aerial 的系统重启测试仍停在 HDMI，见下方 K3 小节 | [#864](https://github.com/pengchujin/aerial-tv/issues/864)、[PR #1206](https://github.com/pengchujin/aerial-tv/pull/1206) |
| 8R721_A6FP（titanite，RTD2885P） | Android 13 | 1.67-guard 首页先显示出来，约 30 秒后两次「没有焦点窗口」ANR，回到 `com.skyworth.officehomepage`，和 8R710 / 8R734 一样 | [#839](https://github.com/pengchujin/aerial-tv/issues/839) |
| 8H651_F1P（Hi3751V660，Huanglong，酷开 CCOS） | Android 12 | 装上后屏幕上一直是酷开首页或黑屏：Aerial 窗口在 WMS 里「已绘制、可见」，自身日志有帧但 `focus false`；`SkyRMService_intercept` 在开机时拒掉 Aerial 的开机广播、守护和通知监听（`isSystemApp: false`）；酷开首页走私有的 `coocaa.intent.action.HOME` / `android.intent.category.HOME.CC`，role 改了也没用。报告人已卸载，没有 SurfaceFlinger 数据 | [#1684](https://github.com/pengchujin/aerial-tv/issues/1684) |
| 7T633_A3F（mt9633） | Android 13 | guard 版黑屏、standard 能开；补授权后主页键回 Aerial，`filterHomeAlways` 后主页键不闪（按住音量只走一格）。重启后回酷开：2.17 诊断里开机广播在 +38 s、Aerial 是用户手动打开的，守护开机没起来，10 分钟内复活 3 次以上，按返回后 Aerial 也被停掉。已请报告人试 K3 的 `skyresource` 放行（见下），待回复。和 7T641 同平台 | [#1693](https://github.com/pengchujin/aerial-tv/issues/1693) |
| 9S94_S9A（sky938，maserati） | Android 6 | 壁纸用航拍时首页黑屏，屏保也黑或卡住；换别的壁纸后航拍屏保正常。等日志 | [#1696](https://github.com/pengchujin/aerial-tv/issues/1696) |
| 75A6E（8R710_A6E，Realtek RTD2885P） | Android 13 | standard 版是唯一的 HOME 候选，按主页键整机卡死；创维电视应用 `com.skyworth.tv` 一直占着输入焦点，Aerial 的窗口 `NOT_VISIBLE`、`focus false`，guard 版也一样。目前没有办法 | #365 |
| 75A7D（8R134_A7D，Realtek RTD2885N） | Android 11，酷开 CCOS 9.0 | `TvInputManager` 一个信号源都没有；改为从 `com.skyworth.tv.sdk.provider` 读列表、用 `com.skyworth.tv` 的 `SkyTVMainActivity` 切换，报告人在真机上验证通过，接口见下（1.45 起用上） | #444 |
| 酷开 8R710_P8F（同一机芯 titanite） | Android 13 | 只有诊断报告，现象待补，估计同 #365 | #358 |
| 8R734_A7HP（titanite，RTD2885P） | Android 13，SELinux permissive | 画面在、没有焦点、反复 ANR：守护按组件拉起的 standard 任务在 SurfaceFlinger 里一直隐藏，见下「titanite 的 standard 任务」；以 HOME 方式拉起后正常。开机和主页键由固件按组件选，见下 | 户主实测，2026-10-30 |
| 松下 TH-55HX560C（创维代工，天赐系统，GX580C，m7221） | Android 8.0 | 主页键、返回都能回 Aerial；`TvInputManager` 一个信号源都没有，控制中心显示「没有可用的信号源」。还不知道天赐切信号源的接口 | #370 |
| 8R134 / 8R145、K3 Pro 等 | Android 11 | 见 #43、#155：开机先进自家桌面，切信号源时经过 `com.tianci.tv/.SkyLauncher` | #43、#155 |
| 1AA46_V58FP（酷开） | Android 9 | 默认开机 `Boot Denial: startProcessLocked()` 拦 Aerial 自启且重置 `accessibility_enabled=0`；报告人实测在电视「设置 → 应用 → 应用启动管理」中把 Aerial 设为「允许后台自启动 / 保持后台运行」（不要选「不处理」）后，开机 0 次拦截、`accessibility_enabled=1`，冷启动直达 Aerial | [#1891](https://github.com/pengchujin/aerial-tv/issues/1891) |
| 1AA49_V58FP（T963，t5fl，固件 20260116） | Android 9 | 和上一行同一个机芯（`skyT963_1AA46`）、同样的 `Boot Denial`：开机和待机唤醒后停在酷开桌面，无障碍被清空；守护活着时实体遥控器的主页键能回 Aerial。「应用启动管理」有没有用还在等报告人试 | [#2169](https://github.com/pengchujin/aerial-tv/issues/2169) |
| 飞利浦 4H823_Z7HF1（酷开系统，Hi3751V660 / huanglong） | Android 12 | HOME 角色能给 Aerial，主页键可用；冷开机第一屏是 `com.tianci.movieplatform`，之后 `com.tianci.appstore` 等来回切，105 秒时 `enabled_accessibility_services` 仍是 null；打开一次 Aerial 后守护自己恢复。开机那段的日志还没有，已请报告人试「应用启动管理」（同 #1891） | [#2193](https://github.com/pengchujin/aerial-tv/issues/2193) |

## 创维 / 酷开 K3 7T634_P3H（mt9633 / mt9952，Android 13）：1.87 复测（2026-11-08，#864）

同一台创维 / 酷开 K3，固件 `TP1A.220624.021.A1 / eng.www-da.20260902.162554`，官方 `aerial-standard.apk`，Aerial **1.87（120）**，包名 `app.orchard.tv`，设为 Android 默认 HOME。没有改包名、重签 APK 或修改应用源码。以下不扩展到其他创维机型；1.88 未在本机复测。

### 显示和焦点

1.57、1.69 的历史黑屏在本轮没有再现。电视实际出现完整壁纸、时间天气和应用图标，截图与现场观察一致。诊断记录：

```text
started as null in task <运行时编号>; reopening as Home
window focus true
Home loaded: 20 tiles, 4 inputs
InputDispatcher: FocusRequests ... result='OK'
```

SurfaceFlinger 当前输出存在 Aerial 的 Output Layer 和非空可见区域。日志确认走到了 #1206 引入的 HOME 方式重开路径，显示结果符合该修复的预期；没有回退旧版作单变量对照，不据此认定旧黑屏只有一个原因。历史正常桌面的 `crop=[0,0,0,0]` 也可能相同，不能单靠这个字段判断黑屏。

### 自启动和后台保留是独立条件

切到其他应用后，第一次实体 Home 回到酷开；当时 Aerial 的厂商策略为自启动 0、后台策略 0，守护未继续保持运行。记录原值后，仅对 Aerial 设置：

```sh
adb shell service call skyresource 4 s16 app.orchard.tv i32 0
adb shell service call skyresource 4 s16 app.orchard.tv i32 1
adb shell service call skyresource 5 s16 app.orchard.tv i32 0 i32 1
adb shell service call skyresource 5 s16 app.orchard.tv i32 1 i32 2
adb shell dumpsys skyresource app_strategy
```

该固件中 option 0 / value 1 为允许自启动，option 1 / value 2 为后台保留；读回为 `autoUser:true, autoallow:1, backuser:true, backstrate:2`，重启后仍保留。查询或设置若返回 `-1`（Parcel 第二个整数为 `ffffffff`），不表示放行成功；应在策略项可查询后再设置、读回核实，不能只看命令退出码。这组 transaction 编号和取值仅在上述固件核对过。

放行后守护保持绑定；从天气页面按实体 Home，现场确认回到 Aerial。轻按一次音量减并松手，只降一点就停止；没有测试长按。此时启用的无障碍服务只有 Aerial 自带的 `app.orchard.tv/app.orchard.tv.guard.HomeGuardService`，没有并行使用另一套 Home 接管服务。

### HDMI 接入时，系统重启仍可能停在输入画面

电脑保持 HDMI 接入，Aerial 已是 Android 默认 HOME、守护保持绑定时，系统重启仍停在 `com.skyworth.tv/.activity.SkyTVMainActivity`。将原生「开机启动」从「记忆」改为「主页」并确认重启后仍保存，另一次重启持续观察约 110 秒，期间未发送 Home，也仍停在 HDMI。手动按实体 Home 则正常回 Aerial。

这不是旧黑屏的复现：当时前台是输入播放器。1.87 的守护在开机接管检查中会保留已在前台的信号源；仅凭这一现象不能确认是 HDMI-CEC 导致。默认 HOME 解析正确、守护已绑定，与「重启后自动进入 Aerial」应分别验收；仅 Aerial 的这项重启测试尚未通过。

本轮保持原生酷开桌面启用，未改写 `persist.service.homepage.*` 或 `persist.service.model.*`，未卸载、停用系统应用。待机唤醒、断电冷启动、长按音量、HDMI 端口映射和长期稳定性未验证。

## sky848_9s60 机芯（MStar m7221 / MSD6A848，Android 8.0）：看固件版本号

报告人在 #713 对比了这块主板上的几台：`ro.build.version.incremental` 是 `021.008.x` 的能接管（70A9，#461），`022.008.x` 起开机和主页键都在酷开桌面，要 root 改 `DEFAULT_HOMEPAGE`（65G60 / 9S60 #316、7S718_H30 #686、7S712_G32 #548，7S87_A20 #630、7S77_H4 #549 症状相同）。机制见上表 65G60 一行：开机由 `sky_launcher` 按 `general_config.xml` 的组件直启，守护在后台的 `startActivity` 被 `CooCaaCheckDialogPermission` 丢掉，`persist.service.homepage.*` 会被写回。样本只有四五台，有反例再改。

root 后把 `/system/pcfg/<型号目录>/config/general_config.xml` 里的 `DEFAULT_HOMEPAGE` 改成 `app.orchard.tv/app.orchard.tv.MainActivity`（必须是「包名/完整类名」两段），#316 里连续 10 次冷启动都直达。

## 75A7D 的信号源键和亮度（#566，报告人实测，1.49 起）

- 遥控器信号源键：固件弹自己的 Quick Panel（`com.coocaa.os.ccosservice/com.coocaa.os.controlcenter.quicksettings.service.FeatureService`），同时把按键交给前台 App。有这个服务时 Aerial 不再响应信号源键，和 TCL 的 `tclInputPanel` 一样。
- 亮度：`screen_brightness` 一直是 2/255，写它不改背光（画质中间件管）；`ACTION_DISPLAY_SETTINGS` 也解析不到。图像侧栏是启动 `com.skyworth.setting/.service.HalfScreenService`、带 `Key = "android.settings.PICTURE_SETTINGS"`（导出、无权限）。有这个服务时控制中心不画亮度滑条，改成打开它。两个包都要写进 `<queries>`。

## 75A7D 开机先出酷开桌面：bootintent.xml 的 modelhome（#894，报告人实测，未合入）

8R134_A7D（固件 `RP1A.200720.011` / `eng.www-da.20231205.132148`，Android 11，SELinux **permissive**）开机先出酷开桌面 3–6 秒。报告人查到原因：`services.jar` 在解析 HOME 之前按 `/system/ccos/etc/bootintent.xml` 选开机首页，其中 `modelhome` 一项在 `persist.service.model.pkg` / `persist.service.model.cls` 都非空时直接启动它们指向的组件；`com.tianci.system` 每次开机约 24 秒时把这两个属性清空。

- 手动 `setprop` 这两个属性只管下一次开机。报告人的改法是 Aerial 每次开机后 30 秒用 `/system/bin/setprop` 写回（只在 bootintent.xml 有这一项时；enforcing 的固件写不进去），实测断电、重启都直接进 Aerial。
- 8R723_A6FU（titanite，rtk2886，Android 13，#2181，报告人用的是别的分支 HaloTV）也一样：`/system/etc/bootintent.xml` 有 `modelhome`，写属性后只有下一次开机直达。另外 `persist.service.starthomepage` 要是 `1`，写成包名会让开机弹出信号源界面。
- 没有合进 Aerial：要由 App 写固件的开机属性，卸载 Aerial 后下一次开机会指向不存在的组件，固件怎么处理没验证；`restore.sh` 也还不会清这两个属性。要不要做由户主决定。

## titanite 的 standard 任务：图层一直隐藏（8R734_A7HP，2026-10-30，户主实测）

Aerial 1.69 standard 版，固件 `TQ1A.230205.002 / eng.www-da.20260205.170347`。

- 现象：首页画出来了，AerialDiag 一直 `focus false, shown true, state RESUMED`；按键 5 秒后 `Input dispatching timed out (Application does not have a focused window)`，ANR、被杀、守护拉起，循环。第一次安装时整机卡死，要拔电。
- WindowManager 认为 Aerial 可见并有焦点（`findFocusedWindow: Found new focus`），SurfaceFlinger 里它的 Task 图层却是 `flags=0x00000001`、没有可见区域，InputDispatcher 回 `FocusRequests … result='NOT_VISIBLE'`。同一台上云视听极光（也是 standard 任务）的 Task 图层是 `flags=0x0`、焦点 OK。BufferStateLayer 的 `crop=[0,0,0,0]` 两者一样，不是原因；缩放也不是：`persist.cwctest.force4k=1`（下面「缩放」）后 Aerial 已是 3840×2160、无 `mGlobalScale`，仍然 `NOT_VISIBLE`。
- jadx 看 `services.jar` 的 `Task`：可被 organizer 接管的根任务创建时不 show（`showSurfaceOnCreation` 返回 `!canBeOrganized()`），`mLastSurfaceShowing` 初值为 true，`prepareSurfaces` 只在可见状态变化时 `setVisibility`；创维加的那半句 `2 == getActivityType() && isRootTask() && getChildCount() == 1` 只给 HOME 类型的根任务每帧补一次。`TaskOrganizerController` 里没有 organizer。第一帧就可见的任务因此一直不 show。被别的界面盖住再回来（户主发现：自然进入名画屏保再退出）会变化两次，图层就出来了。
- 守护的 `bringBackIntent` 和 `BootReceiver` 按组件启动，建出 standard 任务。`am start -a MAIN -c HOME` 启动同一个 activity 则落在 home 根任务下的 `type=home` 任务里，图层立刻显示、焦点 OK。现在 Aerial 是系统桌面时以 HOME intent（只设包名）拉回自己；被别人以非 HOME 方式新建成独立任务时（酷开桌面开机用 LAUNCHER 打开默认桌面，uid 1000），立即以 HOME 方式重开并移除那个任务。两次重启、强停后复活都没有 ANR。
- 同机芯的 8R734_Q7H（#421）、8R721_A6FP（#839）、8R710_A6E（#365）症状相同，可能是同一个原因，没在那几台上验证。

### 开机和主页键：固件按组件选（jadx `SkyBootIntent`）

- 开机第一次取桌面（`firstGetIntent`）用开机早期按 `bootintent.xml` 算出的 `initIntent`，其中 `modelhome` 读 `persist.service.model.pkg/.cls`，且先 `checkIntentExists`；之后系统自己的回桌面请求也在第 4 步优先用这两个属性（这里不检查组件是否存在）。都没有时用 `general_config.xml` 的 `DEFAULT_HOMEPAGE`（只读）。
- 遥控器主页键由 `com.tianci.system` 按 `persist.service.homepage.pkg/.cls` 按组件启动（uid 1000），不看 HOME 解析。
- 创维 65H5（8H57_H5，Hi3751V551，安卓 5.1.1，#1518 报告人 1.98 实测）：shell 能直接 `setprop` 这两个属性；只改 `pkg` 不改 `cls` 时固件去启动 `app.orchard.tv/com.coocaa.homepage.vast.HomePageActivity`（不存在），按主页键什么都不发生，所以两项要一起改；冷重启被改回。这台用 `filterHomeAlways` 不闪、按住音量照样连调（`the volume already moved ... dropped`），配置是用户自己写的；按型号内置要户主定（和 #1546 一起）。
- 每次开机：`model.*` 被清空；`SkyBootIntent.initGeneralConfig()` 在 `DEFAULT_HOMEPAGE` 不包含 `homepage.pkg` 时把 `homepage.*` 改回酷开桌面。
- 这台 SELinux permissive，应用身份（`run-as` 实测 rc=0）也能 `/system/bin/setprop`。PR #992 第 2 部分让 Aerial 是系统桌面时在回到前台及开机后 40 s、90 s 把四个属性写成自己，原值存进 `Settings.Global` 的 `aerial_coocaa_homepage` / `aerial_coocaa_model` 给 `restore.sh` 写回；作者实测连续两次重启开机直接进 Aerial、主页键直接进 Aerial，8R720-P7F 上主页键不再先闪酷开桌面。**这部分没有合入**（户主 2026-11-04 定）：卸载前不跑还原会黑屏到重启（下一条），用户在电视上卸载时不会跑还原。现在开机和主页键仍由守护拉回（PR #1206 的 HOME 方式），会先露一下酷开桌面。
- （PR #992 的属性写法下）卸载而不先跑 `restore.sh`：开机那次有 `checkIntentExists`，会跳过不存在的组件，随后固件自己清空 `model.*`、改回 `homepage.*`；开机之后、清空之前的回桌面请求会指向不存在的组件。**已实测（2026-11-03，PR #992）**：`pm uninstall --user 0` 卸载后属性仍指向 Aerial，此时按主页键**黑屏、`mCurrentFocus=null`**，再按无效，`am start -n` 拉酷开 AIGC 桌面也无效（系统不崩、无 ANR，就是没有桌面）；**固件不自愈**。`reboot` 一次后固件把 `homepage.*` 回落为 `DEFAULT_HOMEPAGE`、`model.*` 清空，开机进酷开屏保/桌面，无 ANR。所以 8R734 上卸载前必须先跑 restore；8R720-P7F（@penguin868 实测）固件会自愈，8R734 不会。
- 开机自启：`SkyResourceManagerService.isProcessLocked()` 拦非系统应用（`Boot denial: startProcessLocked() from package=app.orchard.tv`、`is't allow to start settings by user`），守护和 `BootReceiver` 开机都起不来。`adb shell service call skyresource 5 s16 app.orchard.tv i32 0 i32 1`（`setProcessInfo`，开机自启）后不再拦；`i32 1 i32 2` 是后台保留。重装后要重设，`install.sh` 还没有做。
- 开机「重置」`homepage.*` 时，`SkyBootIntent.initGeneralConfig()` 写进去的是字面字符串 `home[0]` / `home[1]`（数组元素被写成了带引号的常量），过一会儿才有别的组件写回真实值；开机后约 20 秒读到的就是这两个字符串。所以原桌面先读 `DEFAULT_HOMEPAGE`，属性只当后备，且要求 activity 存在。

### 原桌面磁贴打不开（Android 13 的 intent filter 匹配）

- 1.69 点原桌面：`START {act=MAIN cat=[LAUNCHER] cmp=com.skyworth.officehomepage/.view.HomepageActivity} from uid <Aerial>`，PackageManager 报 `Intent does not match component's intent filter` / `Access blocked`；随后的 `pressHomeForStock` 按 Home，主页键已指向 Aerial，于是回到 Aerial。Android 13 起，target 33+ 的应用按组件启动别的应用也要匹配对方的 intent filter，酷开的几个桌面只声明自家类别。
- 而且磁贴指向的是 `com.skyworth.officehomepage`（`SKYWORTH_PREFERRED_STOCK_HOMES` 里为 skyT963 排第一），不是这台显示的桌面。这台固件的桌面是 `/system/pcfg/8R734_A7HP/config/general_config.xml` 的 `DEFAULT_HOMEPAGE`：`com.tianci.movieplatform/com.coocaa.aigc.home.home.rootpage.HomeActivity`（`exported=true`，filter：`coocaa.intent.aigc.home` + DEFAULT；`MAIN` + `coocaa.intent.category.MYAPP_DISMISS`，没有任何 Home 类别）。文件对所有人可读。
- 现在（PR #992 的这一部分，2026-11-04 合入）：`system/CoocaaHome.kt` 读出固件桌面（`DEFAULT_HOMEPAGE`，其次 `persist.service.homepage.*`，都要求 activity 存在，只读不写）；守护把它排在所属包的第一位，原桌面磁贴优先用它所在的包；打开时先照旧带 LAUNCHER，被拦就改用只带 `MAIN` 的 intent（`startStockDirectly`，只在安卓 13 起装了 `com.tianci.system` 的酷开上）。

### 缩放（与焦点无关，备查）

`CompatModePackages.getCompatScale()`：`ro.surface_flinger.max_graphics_width` 为 3840 时，不在 `/vendor/ccos/etc/4k_packages.txt`（包名包含其中一行即算）里的应用按 1080p 渲染、`mGlobalScale=2.0`；`persist.cwctest.force4k=1`（重启生效）时全部不缩放。

## 75A7D 的信号源接口

2026-10-24，报告人在 75A7D（`8R134_A7D`，RTD2885N，酷开 CCOS 9.0 / Android 11）上实测：

- `TvInputManager` 里没有任何输入，`dumpsys tv_input` 的 `mHardwareList`、`mHdmiDeviceList`、`mInputMap` 都是空的。
- 源列表在 `com.skyworth.tv`（uid 1000，系统应用）的 `TVSDKContentProvider` 里：`content://com.skyworth.tv.sdk.provider/system/source_list`，当前源是 `.../system/current_source`。provider 导出、无权限；**查询必须带 projection**，不带时返回 null cursor。列有 `sourceName`、`sourceIndex`、`displayName`、`signalState`、`sourceId`。
- 这台机器的 6 个源：`AV` / -1 / 视频、`VOD` / -1 / 电视、`HDMI` 0–3 /「4K HDMI1 2.0」「4K HDMI2 2.1/ARC」「4K HDMI3 2.1」「4K HDMI4 2.0」。`signalState` 全是 1，没接线也是 1，不能当「已连接」用。
- 切换：`Intent().setComponent("com.skyworth.tv/.activity.SkyTVMainActivity").putExtra("source", Bundle().apply { putString("name", …); putString("displayname", …); putInt("index", …); putInt("signal", …) })`。`SkyTVMainActivity.p(Intent)` 把这个 Bundle 交给 `SkyTVManager.J2`，`onCreate` 和 `onNewIntent` 都会读。activity 在系统 APK 里没有写 `android:exported`（targetSdk 26，带 intent-filter 默认导出），`cmd package resolve-activity` 能解析。
- 清单里本来就有 `QUERY_ALL_PACKAGES`，包可见性已经覆盖；补丁另外加了 `<queries>` 把 `com.skyworth.tv` 和这个 provider authority 显式写出来，免得以后去掉全量可见性时静默失效。

## 共同点

- 开机时桌面是固件按组件或配置文件拉起的，不看 HOME 解析。多数机型开机先出现原桌面，靠守护接管；70A9（7S70_A9，Android 8）用 standard 版、不改 `persist.service.homepage.*`、不 root，`adb reboot` 两次都直接进了 Aerial（#461）。遥控器断电再开时固件会切到上次的信号源，按主页键回 Aerial。
- logcat 常常看不到第三方 App 的日志，看 `dumpsys activity app.orchard.tv/.MainActivity` 末尾的 DiagLog。
- `adb install -r` 之后系统会删掉本包的无障碍登记，重装后要先打开一次 Aerial（#316）。

## 补充（2026-10-24）

- 9S52_Q4A（Android 6）：开机时固件按组件拉起 `com.tianci.movieplatform/com.ccos.cooui.movieplatform.MainActivity`（intent 带私有类别 `android.intent.category.HOME.CC`），Aerial 约 1.8 秒后接管（#397）。1.43 的 standard 版声明了 `HOME.CC`，是否能让固件开机直接选 Aerial 还没验证。
- 8R734_Q7H（titanite，Android 13）：和 8R710 一样，Aerial 拿不到窗口焦点，5 秒后 ANR 被杀（#421）。目前没有办法。
- 70A9（7S70_A9，MStar m7221，Android 8，低内存）：`TvInputManager` 没有输入，信号源走 `com.skyworth.tv.sdk.provider`（查询必须带 projection，`displayName` 是实时的，HDMI 从 0 编号，AV、VOD 是 -1）；遥控器「信号源」键被固件截走，打开原桌面；待机唤醒先经过 `com.tianci.system/...WakeLockActivity` 10–12 秒再到 Aerial（#461）。
- 7AA46_H5D、8A002_H5D（T963，Android 9）：Aerial 在前台、守护过滤按键时，音量键的抬起到不了守护，1.41–1.46 按一下音量就一直加到 100 或减到 0（#448 #451），1.47 修了（后来又出现，见下面「音量键连冲」）。把 Aerial 设为默认桌面（`cmd package set-home-activity`）后守护不过滤按键，音量正常，开机和主页键也正常（#449）。
- 酷开 aigc 系（C10 投影仪 3H352_C10 Android 9 #487、P60 Android 11、7T863_N6E Android 10 #106）：主页键在 WindowManager 里变成创维热键广播，`com.tianci.system` 的 SLauncher 按组件拉起 `com.coocaa.aigc.home/.home.rootpage.HomeActivity`，不走 HOME 解析；这个桌面不声明任何 Home 类别。1.48 起守护把它算原桌面（未在真机验证）。7T863_N6E 上改 `persist.service.model.pkg/.cls`（加上 `homepage.*`）后主页键进 Aerial，但每次开机被固件写回。
- 8R710_A6E（titanite，rtd2885p，Android 13，2.20，#1787，报告人的诊断）：standard 版能正常显示、有焦点（和上面 #365 那台不同）。这台显示的 AI 桌面是 `com.tianci.movieplatform/com.coocaa.aigc.home.home.rootpage.HomeActivity`（类在 movieplatform 包里，不在 `com.coocaa.aigc.home`），`persist.service.homepage.*` 没指向它，守护的原桌面名单里只有 movieplatform 的 MainActivity / HomePageActivity / ElderMainActivity，认不出它。2026-11-27 起 movieplatform 包里有这个类时也算原桌面（main，下个版本，没在真机验证）。
- 8R710_A6E（titanite，Android 13，固件 `eng.www-da.20250611`，#2089，报告人在另一个项目的安装上实测，两次重启）：`persist.service.model.pkg/.cls` 出厂是空的，shell `setprop` 写成桌面组件后，开机时 `sky_launcher` 按 `modelhome` 直接启动它，整段 logcat 没有酷开桌面的 START；这两个属性重启后**没被清掉**（8R134_A7D、8H785_A5FMN 上会被清空）。`homepage.*` 照样被改回 `com.coocaa.aigc.home`。Aerial 不写这些属性（#992 第 2 部分没合）；用户自己改的话，卸载 Aerial 前要先改回原值（见上面「卸载而不先跑 restore.sh」）。
- 9R101_Q53L（86Q53L，rtk2885n，Android 11，#2078）：开机先出酷开桌面约 3 秒，守护再拉回 Aerial。`model.*`、`homepage.*` 写成 Aerial 只管下一次开机，之后被固件改回；`/data/ccos` 不可写，`customStart` 用不了；开机动画在桌面拉起之前就退出，延长它盖不住。报告人后来自己做了一个配套的无障碍服务 APK 定时写回属性，我们不推荐也不收（和 #992 第 2 部分同样的卸载风险）。
- 8R710_P8F（K6 Ultra，titanite，Android 13，#2085）：主页键由 `com.tianci.system` / `socketsys` 按 `homepage.*` 直接启动组件。`filterHomeAlways` 在 Aerial 前台时按主页键完全不闪；从第三方 App 按仍先露酷开桌面 100–400 ms 再被拉回。2.33 及以前改完 device profile 要重启守护才生效，main 上（d4011a5）收到配置就刷新按键过滤（没有真机验证）。`pm suspend` 原桌面会弹「应用无法使用」，更糟。
- 8R710_P8F 后续（#2085，2.34，报告人实测）：用 `sendevent` 走硬件按键后，在 Aerial 和第三方 App 里按主页键都不闪；上一条「第三方 App 仍先露桌面」是 `adb shell input keyevent 3` 的假象，它绕过了无障碍按键过滤。待机唤醒后 Aerial 没起来是另一件事：酷开进 STR 待机时 `com.tianci.system` 的 `SuspendHandler.killAllNormalProcess()` 强停 Aerial，守护也从无障碍列表里消失，`stopped=true` 的包收不到开机广播。保护名单会读 `persist.service.homepage.pkg`：开机后 `setprop` 成 `app.orchard.tv`，待机就不杀，唤醒后守护还在；但重启时固件按只读的 `/factory` 配置把它改回 `com.coocaa.aigc.home`，每次冷启动都要重设。App 自己写不了这个属性，也挡不住强停。冷重启本身正常。
- 8H57_H5（#981，报告人的 logcat 和 `ps`）：酷开屏保开始时（`sky.action.dream.startSkyDream`），`com.skyworth.android.skyRMService`（system 用户）强停 Aerial，守护跟着停，之后按主页键先到酷开桌面。App 这边拦不住；变通是关掉电视自己的屏保 / 名画，只用 Aerial 的屏保。
- 8R145_P3DM（Android 11）：`SkyProcManager` 会强停「不可见的非系统应用」，从 Aerial 打开别的 App 后 Aerial 就被杀，这时按主页键先到酷开桌面，等复活约 20–30 秒才回 Aerial（#106 的日志）。目前没有办法。
- 创维/酷开 Whaley 55D2UK（helios，MStar，Android 5.0.2，arm64）：standard 版能装能接管，原桌面 `com.helios.guide` priority 1，设不成默认桌面，靠守护（主页键约 4 秒、先闪原桌面）；信号源走微鲸的 `com.whaley.tv.tvplayer.ui/.RootActivity`；亮度 `screen_brightness` 可调（#457）。 微鲸的设置按 `Data` 打开对应页面：`am start -a heliossetting.action.applaunch -n com.helios.setting/com.helios.activity.StartActivity --es Data "page=network"`（#2159 报告人实测；还有 `page=network_wireless`、`page=bluetooth` 等）。2.38 起网络按钮带这个参数，Lite 同样；只在安卓 5 模拟器上用仿真的包确认参数送到了，没有微鲸真机验证。

- 5S09_A3（Tianci，MStar maserati，Android 6，#895，报告人在电视前核对）：`screen_brightness` 能写、`mActualBacklight` 跟着变，但面板亮度不变；背光在 `com.tianci.setting/.activity.PictureSoundSetting`（图像与声音）里，酷开自己调背光时 Settings 不变。没有 `com.skyworth.setting`。1.71 起 devices.json 标 `ignoresScreenBrightness`，亮度按钮打开这个页面。信号源：TvInputManager 为空，控制中心「信号源」打开 `coocaa.intent.action.SOURCE_DIALOG` 能切；切换由 `com.tianci.tv/.SkyLauncher` 带 extras 完成，报告人试的 `source`/`sourceIndex`/`inputSource`/`index` 都不行；HDMI 1 = 23，HDMI 2 = 24。
- 6S58_K6S（MStar，#2021，报告人 Agent 实测）：有 `com.mstar.android.jar`，但系统服务里没有 `mstar.TvManager`，`TvManager.getInstance()` 在后台线程等 16 秒才失败，控制中心的亮度行也跟着等。main 上（未发版）`VendorBacklight` 先查 `ServiceManager.listServices()`，没有 tvmanager 就跳过，亮度按钮仍跳到系统图像设置。另有 `android.ITVService`、`mstar.miPWM` 两个服务，没有接口定义，没往下做。没有真机验证。
- C10 投影（3H352_C10，Android 9，#915）：遥控器「对焦」（扫描码 742，KeyCode 1116 `QUICK_START6`）和「设置」（176）的按下被 `com.cvte.tv.hotkey` 消费，只把抬起给 App。1.71 起屏保收到没有按下的抬起也退出。

## 飞利浦 50PUF6192/T3（创维代工，海思 Hi3751V553，安卓 5.1，#1038）

遥控器关机走海思的 BlackScreen 待机，再开机时固件清空 `enabled_accessibility_services`，并连着强停 Aerial 两次（`is not system and isn't Visibility kill`，再由 `com.tianci.system` 深度清理），日志 `hisi is force killing, no way to start: app.orchard.tv`，这次开机内系统不再拉起它，回到酷开。`adb reboot` 开机正常。App 改不了。

## 音量键连冲（#937 8R134_A7D、#1091 8R145_P3DM，Realtek RTD2885N，安卓 11；#1058 8A002_A3，T963，安卓 9）

1.76 上按一下音量键，音量一路到 100 或 0，反方向键打断不了，按返回才停。三份诊断里 Aerial 自己的按键日志一样：`KEYCODE_VOLUME_UP down #0`，0.5 秒后 `#1`，之后每 50 ms 一次 `#2 #3 …`，一直没有 `up`，直到别的键按下。也就是守护开着按键过滤时，音量键的抬起没到 Aerial 窗口，系统一直补「还按着」，每次经 PhoneWindow 交给 MediaSessionService（`dispatchVolumeKeyEvent pkg=app.orchard.tv`），酷开的 `ccSystem` 每次调一格。关掉守护（#460 的对照、#937 评论里 7R301 的用户）或把 Aerial 设成默认桌面（#449，守护不再过滤）就正常。

2026-11-01 起（未发版时写）：守护在 `takeVolumeKey` 记下看到的抬起，`MainActivity` 丢掉抬起之后还在连发的音量键；按下 / 抬起都写进诊断。没有创维真机验证。如果诊断里守护也只有 `down` 没有 `up`，说明抬起在过滤之前就被固件吃掉了，这个办法不够，要再想。

1.78（`volumeLiftUnseen`）之后仍连冲（2026-11-02，#937 A7D 的诊断、#1113 C10 的报告）：
- A7D：守护记住了（三次按下都 `not passed on`），窗口却一直收到更早一次按下的 `VOLUME_UP #120…#152`，每 50 ms 一个。系统对等不到抬起的按下一直补发重复，直到有别的键进到分发器；守护留下的按下进不去，所以打断不了，每个重复都是一格。按返回能停，就是因为返回键进去了。
- C10：Aerial 是默认桌面，守护不过滤按键，诊断里没有一行 `guard:`。窗口里照样有抬起之后的 `VOLUME_UP #47`，`VOLUME_DOWN` 每三个重复夹一个抬起地一直来。报告人用 Agent 抓到每次按键 `ccSystem onRecvKey` 两次（+2），但这台有海思自己的无障碍服务 `HiRMService`，第二条通道不一定是守护传下去的。
- main 上（未发版）窗口这边丢掉：已结束的按下的重复（这里或守护见过它抬起、有更新的音量按下、或守护已经知道抬起到不了），以及到达窗口前音量已经变了的整次按下（`MainActivity.dropVolumeKey`）。小米 MFTR0 上音量键根本不进 Aerial 窗口，TCL MT5879 上走守护，两台行为不变（实测）。创维 / 酷开没有真机，发版后看诊断里的 `repeats a press that is over; dropped` / `the volume already moved`。

1.80 之后（2026-11-03，#1113 C10 报告人的 system_server 日志、#937 A7D 的诊断）：
- C10 的原因找到了：1.77 合入红米投影仪 Lite 的改动，装有 `com.cvte.factory.at`（CVTE 工厂测试）时，Aerial 是默认桌面也开按键过滤。C10 也是 CVTE 代工、同是 Hi3751V350，过滤开着时每次音量按下被固件分发两次（主线程 Local 一次、android.ui Broadcast 一次），抬起只回一次，另一条变成系统的自动重复，463 次重复每次一格。1.76 没有这个过滤，一按一格。main 上（未发版）有酷开的 `com.tianci.system` 时不再因 `com.cvte.factory.at` 过滤（e8f4155）。没有 C10 真机。
- A7D：1.80 后不连冲了，但按住也只走一格。守护拿走按下、固件不动时自己补一格，等 300 ms；按住时遥控器每 200 ms 发一次新的按下，每次都取消了上一次的补格，最后只补一格。main 上（未发版）新按下先把上一次没补的补上（1dc3357），按住应恢复连续调。没有 A7D 真机。

1.81 之后（2026-11-03 晚）：
- 8R145_P3DM（#1091，报告人的 system_server 日志，1.80）：短按一格了，按住 6.3 秒只走一格：固件在过滤之前动了音量，守护不把按下传下去，Android 只给分发出去的按下补重复，于是固件再也收不到重复。这台的抬起能到守护（日志末尾有 `down=false`）。main 上（未发版，8f9d65f）：守护见过一次「没传下去的按下的抬起」之后，按住时自己按系统的重复节奏调（和 TCL 一样，最多 8 秒、抬起即停）；进程内第一次按住仍是一格。TCL MT5879 上用 `hid` 造的遥控器回归：单按一格、按住 1.5 秒连调、松手停。没有 8R145 真机。
- A7D（#937，1.81 的诊断）：守护只记到按下、一条抬起都没有，按住期间也没有新的按下。守护分不清按住和短按，上面这条帮不了它；把按下传下去又会回到 1.76 的连冲。暂无办法；控制中心的音量条可以试（没在创维上验证）。

## 开机属性 `persist.service.model.*`（#1046 7AA49_D4 T963 安卓 9，#1096 65G650P / #1069 7S77_V40 sky848_9s60 安卓 8.0）

- 固件开机按 `persist.service.model.pkg / .cls` 直接启动组件；7S77_V40 上只改 `persist.service.homepage.*` 反而让 Aerial 被反复强停（#1069 实验 6）；65G650P 上清空 `model.*` 后固件写回 `com.tianci.movieplatform`。
- 7AA49_D4：第三方 App 能执行 `setprop` 写这几个属性；`adb install -r` 后酷开清掉本包的无障碍登记；`com.coocaa.*` 包名会被 SkyProcManager 放过。
- 65G650P：第三方收不到 `BOOT_COMPLETED`；`pm install` 报 `INSTALL_FAILED_USER_RESTRICTED`，要用 `cmd package install-create/write/commit` 会话装；`cmd notification allow_listener` 报 No shell command implementation，用 `settings put secure enabled_notification_listeners`。
- 报告人的办法是改包名或多装一个「壳」App 占住 `model.*`，都和原则冲突（只装 Aerial 自己、不冒充厂商包名），Aerial 不做。
- 9S67_G30（sky8S34 / m7221，Android 8.0，固件 022.008.220，#1600）：`bootintent.xml` 的 `modelhome` 和 #894 一样，属性指向 Aerial 后那次开机全程没出酷开桌面，约 24 秒后被固件清空，下次又回到「酷开桌面 → Aerial」。`filterHomeAlways` 实测主页键不闪、按住音量正常（同 #1462 8R39_K5C）。
- 8R720_P7F（85P7F，rtd2885p，安卓 13，#1589）：主页键由 `com.tianci.system` 按 `persist.service.homepage.pkg/.cls` 启动，指向 Aerial 就不闪、音量正常，冷启动后被固件改回；`home_component` 不读。
- 1AA46_V58FP（skyT963_1AA46，安卓 9，固件 20251229，#1891，2026-12-03 报告人 Agent 实测）：开机时 `ActivityManager: Boot Denial: startProcessLocked() from package=app.orchard.tv, isSystemApp=false is not allowed`（`SkyRMService_intercept` 同时拦下；酷开自家的 `com.skyworth.angel.voice` 也被拦），`accessibility_enabled` 每次开机被清成 0，通知监听也不绑定，Aerial 进程起不来，停在 `com.tianci.movieplatform` 的首页。`modelhome` 一次性（开机读完清空），`persist.service.homepage.*` 开机被改回，`customStart` 要的 `/data/ccos/customStart` 是 `drwx------ system`，shell 写不了；「应用启动管理」改成「不处理」不影响开机。主页键接管正常，开机后打开一次 Aerial 就好。App 这边过不了这一关。

## 9S89_S8A（MStar，安卓 6.0 / CCOS）：假待机唤醒后 Aerial 回不来（#1173，报告人实测）

- 遥控器电源键是「假待机」：待机时前台是 `com.tianci.system/.WakeLockActivity`，内核不重启，唤醒不发开机广播。
- 唤醒后固件把非 `com.coocaa.*` 的包置成停止态（`stopped=true`，报告人用两个空壳包对照），并把 Aerial 从 `enabled_accessibility_services` 里拿掉；被停止的包收不到广播、不会被绑定，Aerial 自己回不来。
- `system boot_app_mode` 取 0 / 1 / 2 加 `boot_app_componentname` 都没让固件在唤醒后打开 Aerial；`/data/ccos/customStart` 要 root。
- 报告人自编了改包名（`com.coocaa.aerial`）的版本：重启能进 Aerial，假待机唤醒后仍不会被打开。改包名进名单和项目原则冲突，不做。这台只能唤醒后手动打开一次 Aerial，或用 guard 版、别把 Aerial 设成默认桌面。

## 7S72_G25（m7221，安卓 8，预装当贝桌面，#1297）

Tianci 的 `HotKeyHandler` 按 `persist.service.homepage.*`（`com.cos.launcher/cos.launcher.Mac`）按组件开桌面，Mac 再开 `com.dangbei.tvlauncher.IndexActivity`，所以守护只认 Mac 时主页键回不来：现在 IndexActivity 也算原桌面（`HOME_SCREENS_BEHIND_TRAMPOLINES`）。报告人试过 ADB 写这组属性，当场好，但重启和待机后 root 进程 `coocaa_guard` 改回来，不是长久办法，也不进安装脚本。**没有真机验证**。

8S38_Q30 / 同款（#1235）：`SkyLowMem` 只在可用内存低（level ≤ 2）且 Aerial 不在前台时强停；复活时的 `startActivity` 被固件 `sky_dialog` 判后台启动拦下，放行看调用者 uid（shell 2000 放行，App 不放行，报告人 A/B 对照）。App 这边过不了这一关。

## m7221 安卓 8 的开机首页属性（#1235 #1297，报告人实测）

创维 7S77_A20、7S72_G25（m7221，安卓 8）：`persist.service.homepage.pkg` / `.cls`（原值 `com.tianci.movieplatform` / `com.coocaa.homepage.vast.HomePageActivity`，`persist.service.starthomepage=1`）shell 能写，写成 Aerial 后按主页键由 `ccSystem` 以 uid 1000 打开 Aerial（`< SLauncher >, startHomePage`），绕过 `sky_dialog` 对 App uid 的拦截；重启或待机后被改回原值。8S38_Q30 上有 root 进程 `/vendor/bin/coocaa_guard`，但二进制里没有这两个属性名，不能确定是它改回的。App 写不了 `persist.*`，安装脚本也不写；做实验要先记原值，卸载 Aerial 前改回去（#992 的 8R734 没改回就卸载，主页键黑屏到重启）。
1.86 起守护认 `com.cos.launcher/com.dangbei.tvlauncher.IndexActivity` 为原桌面（7S72_G25 开机 0.5 秒拉回）；低内存（`ro.config.low_ram=true`）时 Aerial 一到后台就被回收，从 App 按返回会落到固件开机时拉起的当贝任务，等复活后才回来。App 不能强停别的 App（要 `FORCE_STOP_PACKAGES`），这一步做不了。

## 无障碍被固件关掉的两台（#1361 #1462）

- 9S89_S8A：`settings put secure accessibility_enabled 1` 连续三次读回 0，`enabled_accessibility_services` 写得进去；唤醒后守护根本没复活（`services:{}`，那几分钟 AerialGuard 零输出），前台是 `com.skyworth.tv/.activity.SkyTVMainActivity`。主页键先出酷开桌面是固件在守护之前处理的。这台 `logcat -d` 不带 `-b main -b system` 返回 0 字节，缓冲只留 20–40 秒。
- 8R39_K5C（Realtek rtd285x，安卓 8）：主页键走私有类别 `android.intent.category.HOME.CC`、主页由 `persist.service.homepage.pkg` 派发，先闪酷开桌面约 0.34 秒再被守护拉回。1.93 写 `filterHomeAlways` 无效（按住音量照样连续加），1.94 改成 profile 要求时 Aerial 是默认桌面也开过滤，报告人复测发现主页键仍然闪：`onKeyEvent` 里「Aerial 是默认桌面就把 Home 交还系统」那一行没跟着改。2026-11-12 main 上补了（报告人用这一行自己编的 1.94 实测：不再闪；这台音量在守护看到按键前已被固件改过，日志 `volume already changed before the key filter`，按住音量照样连续加，没有「只走一格」的代价）。

## 1AA81_P3H（酷开 55P3H，T963，安卓 9，low_ram，#1484）

Aerial 是默认桌面、守护绑定，主页键正常；但重启后一分钟内前台一直是 `com.tianci.movieplatform`，待机唤醒也停在酷开桌面。和 7T634_P3H（安卓 13）不是同一套系统。等报告人贴开机后守护和无障碍的状态。

## 松下 TH-55HX560C（创维代工，天赐，m7221，安卓 8，#1468）

- 信号源键：天赐固件自己打开信号源页，键也放给 Aerial，两个面板同时出来。2026-11-12 起装有 `com.tianci.system` 时 Aerial 把这个键留给固件（和 TCL、酷开 Quick Panel 一样），没在这台上验证。
- Aerial 是默认桌面时双击主页键会先闪原桌面 1–2 秒再被拉回；默认桌面是 `ResolverActivity`（守护接管）时双击能稳定打开后台。和 8R39_K5C 同一类：天赐不管 Home 解析到谁都起自己的桌面，可以写 `filterHomeAlways`（下个版本起默认桌面时也生效）。

## 7S77_M2（MStar M7221，安卓 8，#1508）：主页键是无 action 的显式 intent

这台按主页键不走系统 HOME：框架按 `persist.service.homepage.pkg/cls` 发一个没有 action、没有 category 的显式 intent 给首页。Aerial 原来只认 HOME / MAIN，所以首页上按主页键焦点不回第一个磁贴。1.97 起「没有 action、目标是 Aerial 自己」也算主页键（Aerial 自己启动首页都带 MAIN）；报告人用同样的改法改 1.95 验证过，Lite 同步。守护在这台 `filter=true` 但收不到主页键。

## 8H57_H5（Hi3751V551，安卓 5.1.1，#1518）、8R720_P7F / 8R710_A6E（安卓 13，#1427）：Aerial 是默认桌面仍闪酷开桌面

酷开固件按主页键照样直接启动自家桌面，守护事后拉回，约 0.2–0.5 秒。1.95 起 `filterHomeAlways` 在 Aerial 是默认桌面时也开过滤（#1462），可以试；代价是有的机型按住音量只走一格。开机：解锁后先等 1.5 秒（防止 CEC 切源被打断）再接管，加上冷启动约 3 秒。

## 8R40_G20（RTD2852，安卓 8，#1626，2026-11-19）

- 老年模式下主页键打开 `com.tianci.movieplatform/com.ccos.cooui.movieplatform.ElderMainActivity`，`persist.service.model.cls` 写的就是它（`homepage.cls` 仍是 `HomePageActivity`）。守护把它当原桌面（内置表 + `CoocaaHome.modeScreen`），没真机。
- 报告人看到固件掉回自家桌面后把 Aerial 的守护从 `enabled_accessibility_services` 里清掉并强停 Aerial，复活没生效；等日志。
- `set-home-activity` 报 cannot be home，固件用私有类别 `android.intent.category.HOME.CC`。

## bigfish 平台的 `filterHomeAlways`（#1518）

两台创维（8H57_H5 / Hi3751V551、8H26_M9 / Hi3751V553，都是酷开、安卓 5.1.1）上报告人实测：device profile `{"filterHomeAlways":true}` 后实体主页键直接回 Aerial、不闪酷开桌面，按住音量连续变化，重启后配置和效果都保留。这台固件会吞掉 ADB 注入的 `KEYCODE_HOME`（`CheckTid`），要用实体遥控器测。P7F 上有按住音量只走一格的代价，看来和机型有关。按型号内置还等户主定。

## 6H70_M9S（50M9S，Hi3751V560 / bigfish，安卓 9，#1731，2026-11-22 报告人实测）

- `resolve-activity` HOME 是 `No activity found`，home 栈空：酷开桌面不声明 HOME，由 `com.tianci.system` 直接启动；`set-home-activity` 给它报 `Component cannot be home`。
- 开机首页属性 `persist.service.homepage.pkg/cls`（shell 能写），改成 Aerial 后 `com.tianci.system` 开机 30 秒内改回，4 次只成功 1 次。
- **`set-home-activity app.orchard.tv/.MainActivity` 返回 Success，1 秒后固件强停、清数据并卸载了 Aerial**（`Force stopping app.orchard.tv ... clear data ... deletePackageX`）。报告人用别的包名做同样操作没被卸载，推测固件按包名有名单。所以这台**不要对 Aerial 做 set-home-activity / role**。
- 报告人另装了第三方桌面当 HOME 再让 Aerial 守护接管，我们不推荐另装 App，这条路不进说明。
- 2026-11-29 报告人停用锚点桌面后重测（2.16 / 2.21）：Aerial 成了 HOME，守护绑定，主页键 `Home key left to the system, Aerial being the default Home`，酷开 SLauncher 照样起 `com.ccos.cooui.movieplatform.MainActivity`，守护 0.46–0.93 秒拉回。和 8R720_A5FP（RTD2885P，安卓 13，#1836，同一个类，闪 0.2 秒）一样，是「Aerial 是默认桌面仍闪酷开桌面」那一类，`filterHomeAlways` 能挡住，按型号内置等户主定。
- 2026-12-09 报告人后续（2.27）：守护条目消失不是固件写回首页属性引起的，而是 `com.skyworth.android.skyRMService` 回收进程、绑定掉了以后系统摘掉条目；这段时间里按主页键落在酷开。
- **系统安装器装任何未知来源 APK 都会崩**，症状是「点了什么都没发生」：这台从 Aerial 控制中心「下载并安装」永远装不上，只能用电脑 `adb install -r` 升级（报告人用 `adb install -r -d` 升到 2.27，守护、首页属性、默认桌面都正常）。
- 固件有按名单动态清理第三方包的机制（报告人看到一个无图标推广包被卸载后 34 秒又装回）；和 Aerial 无关，只说明 Aerial 也可能被一起清掉，守护和 `filterHomeAlways` 是仅有的自愈手段。
- 同为酷开的 8R134_G7E（RTD2885N，安卓 11，#1729）没有这个问题：Aerial 是默认桌面、守护在跑，报的是开机不进 Aerial，等开机后的诊断。


## 7T633_A3F（mt9633）：播放时被 SkyRMService 强停（#1693，2026-11-28 读报告人的 logcat）

- `system_server` 里的 `SkyRMService_play`：某个 App 开始播放（`start player and start freeze mPlayTotalSwitch = true`，随便听、OK 影视等）时，按一张名单处理后台的 App，`app.orchard.tv` 是 `isPlayPlicy =kill`（`Force stopping app.orchard.tv ... from pid 795`），酷开桌面是 `freeze`。和 skyresource 的自启 / 后台保留表（Aerial 已是 `autoallow:1 backstrate:2`）不是一张表。名单从哪来、能不能改，还在问报告人。
- 开机进 HDMI1：`settings global boot_start_tv_source=HDMI1`，电视设置里的「开机启动主页」没把它清掉。
- 2026-11-29 报告人逐项试了电视设置的「开机启动」：HDMI1 / HDMI2 / 电视直播 / 视频 / 记忆分别写成 `HDMI1` / `HDMI2` / `VOD` / `AV` / `REMEMBER`；选「主页」**不改**这个值，留着上一次的。电视设置和 `settings list` 里都没有「播放时清理」之类的开关，播放时强停按固件限制处理。

## 7S72_A4（MStar m7221，安卓 8，固件 022.008.220，2 GB 无 swap，#1845，2026-11-29 报告人实测）

- 酷开 `SkyLowMem` 按「是不是第三方」决定杀谁（`isThirdApp app.orchard.tv, ret = true`），Aerial 在前台不杀，退到后台 10–15 秒就被 `forceStopPackage`，被杀时 `MemAvailable` 还有约 790 MB（`third.get.enablekillapp=true`、`persist.sys.lowmem=50`），是策略不是内存不够。酷开和 system 的包 `ret = false`，永不杀。
- 守护跟着进程死；通知监听也同死，靠同步适配器约 30 秒一次复活，复活时用户在视频 App 里就留着（`re-enabled ... with com.ktcp.video in front; leaving it there`），回到酷开桌面后再拉回，所以主页键「失效」10–30 秒。`filterHomeAlways` 对这一类没用（按键时守护已经不在）；写 `persist.service.homepage.*` 这台的 `ccosservice` 不读。App 这边没有办法让固件不杀，按固件限制处理。
- `dumpsys window` 有两段焦点，第一段 `mCurrentFocus=null`、`mFocusedApp` 是常驻的酷开桌面；`selftest.sh` 原来取第一行，误报 FAIL；main 上改成取 `mCurrentFocus=Window`（官网上的脚本发版部署后才更新）。

## 7S77_M2（MStar M7221，安卓 8，固件 020.012.170，#1848，2026-11-29 报告人实测）：开机切到 HDMI 盒子

- 开机先到 HDMI1 上的 IPTV 盒子：盒子开机发 CEC Active Source（0x82），固件 NVRAM 里的开机通道是 HDMI1（`getBootSelectSource=9`，只有 getter，不在 settings、不在 pcfg），冷启动约 12 秒后固件自己切到有信号的 HDMI（`START_HDMISINGAL_CHECK_DELAY=12000`）。关掉 CEC 总开关就不切，但盒子的遥控透传和电源联动一起没了。
- Aerial 这边正常（默认桌面、守护、按主页键直接回）；守护开机故意不拉走 CEC 切过去的信号源（防止打断用户要看的输入）。「开机也强制回 Aerial」的开关诉求在 #1849，等户主定。


## 7T647_A4H（65A4H，mt5873，安卓 13，酷开 10.02.260702，#1874，2026-12-01 报告人实测）

- `adb install` 报 `INSTALL_FAILED_USER_RESTRICTED`：`settings get secure reject_install_apps` 是 `[{"apkName":"Aerial","apkPkg":"app.orchard.tv"}]`，酷开按名单拒装 Aerial（`CoocaaOsManager: op_source=blacklist`）。`global` 下的同名键是 `[]`，不起作用。报告人清掉 secure 那一项后装上。名单是谁、什么时候写进去的不知道。
- 冷开机 `BOOT_COMPLETED` 长时间卡在 `curBroadcast`，`LOCKED_BOOT_COMPLETED` 队列里有 Aerial 的 `BootReceiver` 但一直没投递，69 秒内 Aerial 进程没起来；从 Aerial 打开一个 App，约 10 秒后进程被清掉，守护（同一进程）跟着没了，按返回 / 主页都停在酷开桌面。`deviceidle whitelist`、`RUN_ANY_IN_BACKGROUND allow` 都挡不住。和 7S72_A4 的 SkyLowMem 一类，App 这边没有办法。
- 酷开自带屏保 `com.coocaa.screensaver` 会盖在 Aerial 上面，报告人 `pm disable-user` 后不再回酷开桌面（停用系统应用是户主自己的选择，我们不建议）。

## 飞利浦 8S89A_P7194（酷开 sky648_8s89A，安卓 6.0，846 MB，#1870，2026-12-01 报告人实测）

- 开机第一屏是 `com.tianci.tv/.SkyLauncher`（信号源播放页），180 秒内没变过；Aerial 进程在、守护绑定、首选 HOME 是 Aerial（关掉守护后系统弹选择框选「始终」，重启后还在）。开机不经过 HOME，Aerial 开机时也不拉走信号源（不打断要看输入的人），所以停在那里，按一次主页键进 Aerial。
- `setprop persist.service.homepage.pkg/cls` 被固件改回 `com.tianci.movieplatform`。待机时整机断网。

## 8A001_J3（t5fl，安卓 9，#1855，2026-11-30 报告人 logcat）

- 设了「开机时打开」（凤凰秀）后，从凤凰秀按返回，露出的是酷开桌面（Aerial 之前被 `Force stopping app.orchard.tv ... from pid 3627` 停过），守护把它当成「原桌面盖住了开机 App」又打开一次，一分钟里四次。main 上改成一次打开最多补开一次、开之后按过键就不补（`bootTargetCovered`），没在这台验证。

## 8S70_E6200（55E6200，MStar，安卓 5.0.1，#1905，2026-12-05 报告人实测）

- 2.24 standard 全项通过：主页键、断电重启、待机、信号源、音量亮度、屏保、手机页；狂按主页键偶尔闪酷开桌面。
- `persist.service.homepage.pkg/cls` shell 能写，开机后被固件改回 `com.tianci.movieplatform`；实测重启时属性读得比改回早，直接进了 Aerial，时序不保证，守护兜底。
- 安卓 5 上 `pm disable-user` 对系统包报 `Permission Denial`（shell uid 2000 改不了 uid 1000 的包）。停用系统应用本来也不是我们建议的事，这里只记现象。

## 7S60_A5（m7221，安卓 8.0，1.9 GB low-RAM，#1915，2026-12-04 报告人实测）

- 主页键被酷开首页抢走；device profile `{"filterHomeAlways":true}` 后主页键和开机都是 Aerial，代价是按住音量只走一格（报告人接受）。按型号内置等户主定（同 #1518 #1731 #1836 #1546）。
- **无障碍只能由 Aerial 自己打开**：shell 写 `enabled_accessibility_services` + `accessibility_enabled 1` 读得回，但 `dumpsys accessibility` 一直 `services:{}`；授予 `WRITE_SECURE_SETTINGS` 后 Aerial 自己开才 `guard bound`。没有标准无障碍设置入口。
- 不靠无障碍的兜底：创维设置 → 通用 → 快捷键，可把遥控器快捷键绑到 Aerial（固件自带功能）。
- `logcat -d` 读不了（`logcat read failure`）。

## 6H70_M9S（50M9S）后续（#1731，2026-12-05 报告人实测，2.21）

- 首页属性的改回发生在 logd 起来之前，日志里没有 `sky_prop` 行（手工 `setprop` 会留 `sky_prop uid[2000]`）。
- `persist.service.homepage.cls` 要写全限定类名 `app.orchard.tv.MainActivity`：固件按 `pkg + "/" + cls` 拼，写 `.MainActivity` 会让 SLauncher 抛 `ActivityNotFoundException`。
- 酷开首页当政时 `enabled_accessibility_services` 里的守护会消失，属性改回 Aerial 后 0.3 秒内回来，两者联动。
- 11 月下旬 `set-home-activity` 后 1 秒被卸载的现象 12 月初不再复现：同一操作成功并保持，主页键、开机都回 Aerial。报告人推测包名名单是动态下发的。

## 手机上的 ADB 工具在创维上授不了权（#1896，8H42）

报告人实测：手机 App 连电视 ADB 在创维上拿不到 user 0 的授权，开不了无障碍，还要用电脑 `adb`。创维装 Aerial 请用电脑跑安装命令。

## 85A6F Ultra / AC11H（安卓 12）：SkyRMService 名单和 NOT_VISIBLE（#1933 报告人实测 2026-12-12，#1992）

- 固件的「开机自启 / 后台保留」名单在 `skyresource` 服务（`android.skyworth.skymonitor.ISkyResourceManager`）。两条命令都返回 0 并生效（重装 Aerial 后要重设）：
  ```
  adb shell service call skyresource 5 s16 app.orchard.tv i32 0 i32 1   # 开机自启
  adb shell service call skyresource 5 s16 app.orchard.tv i32 1 i32 2   # 后台保留
  ```
  设完打开影视仓，Aerial 不再 6 秒内被 `am_kill`。没写进安装脚本，只在 issue 里给用户。
- 普通方式启动的 Aerial 窗口 `visible=false`，HOME intent（`-c HOME -p app.orchard.tv -f 0x10200000`）启动正常，和 titanite 安卓 13 一样。main（2026-12-13，未发版）：`MainActivity.hidesStandardTasks` 对 `com.tianci.system` 从安卓 13 扩到安卓 12（0aa6bad）。没在创维真机上验证。

## 酷开 3A202_K3（50K3JD01 京东联名款，Amlogic T950S，安卓 14，1 GB，#2032，报告人实测）

- 原桌面是京东的 `com.jd.tvos.launcher`，HOME 是 `ui.activity.TvEntryActivity`。重启后固件把 HOME 解析改回京东桌面，`set-home-activity` 能改回来，但每次重启都要再设。
- 按主页键：系统（uid 1000）20–42 ms 内按组件启动 TvEntryActivity，不经过 HOME 解析，只能靠守护拉回。拉回后京东自己的进程（uid 10021）有时在 16–307 ms 内再起 `.MainActivity`、`ui.activity.elder.ElderMainActivity`（长辈模式），守护把它们当成用户打开的 App，停在长辈模式桌面直到下次按键（5 次里 3 次）。main 上（未发版）把这两个界面加进 `HOME_SCREENS_BEHIND_TRAMPOLINES`，没有真机验证。
- `filterHomeAlways` 在这台更糟：按主页键落到长辈模式桌面、12 秒不回。不要开。

## SWTV-25CN-P（Android 14，#2158，2.36，2026-12-27 报告人 Agent 实测）

- 冷启动和主页键正常；待机后唤醒先闪 3–5 秒原桌面（`com.skyworth.launcher`）。报告人的日志里，待机后 Aerial 的进程已经没了、守护也被关掉，唤醒时进程重新起来约 0.5 秒后 Aerial 才被拉到前台；从亮屏到进程起来这一段没有日志。
- 默认桌面改不了：`cmd role add-role-holder`、`set-home-activity` 都报成功，解析结果仍是 `com.skyworth.launcher`。没有 `skyresource` 服务，应用详情页也没有自启动开关。
- `filterHomeAlways` 能让主页键不先闪原桌面（代价是按住音量只走一格），和唤醒时的闪无关；`guard_off_in_standby` 开着也没改善（唤醒仍闪约 3.7 秒）。
- 2026-12-31 报告人的唤醒日志：唤醒后 0.7 秒，system_server 里的 `RMS`（`Start service with STANDBY_RESUME`）打印 `Deny package app.orchard.tv bootup with preference setting`，随即强停 Aerial（同时被拒的还有云视听极光、START 云游戏）。之后通知监听约 0.4 秒复活进程，守护等 1.5 秒确认原桌面在前才拉回，`MainActivity` 约 1 秒，合计 4.8 秒。
- 「preference setting」说明有一份允许自启动的设置。报告人之前说应用详情页没有自启动开关，已请他在电视管家 / 应用启动管理里找；找到并放行后待机唤醒应该不再被强停（没有人验证）。Aerial 这边不缩短那 1.5 秒：它用来认出 HDMI 设备唤醒时的切换。
- 界面层只有 1920×1080 一个模式，`ro.vendor.sky.4k=1`，不是 4K 界面。

## 7AA49_P3DGT（T963，安卓 9，#2137 #2161）开机停在原桌面

报告人 2.37 上主页键已稳定，开机仍要按一次主页键。#2161 的日志是升级前那次开机（2026-12-27 20:22）：原桌面开机后 25.4 秒到前台，Aerial 自己约 0.4 秒后发起启动，28.4 秒到前台，没有 `Boot Denial`。升级后的开机还没有日志；「应用启动管理」有没有用也还不知道。

## 3A233_P3F（酷开 43P3F，安卓 14，#2163，2.36）

关机重启后回到原桌面。报告人的 Agent 查到固件开机时把 `persist.service.homepage.pkg/.cls` 写回 `com.tianci.movieplatform` / `com.coocaa.homepage.vast.HomePageActivity`；App 写不了这组属性，报告人用电脑上的脚本在开机后改回来。还没有开机后的诊断，不知道守护为什么没接管。

## 5S21（50K2、7626K2，`sky638_5s21`，MStar monet，安卓 5.1.1，1 GB，PR #2171）：信号源

- `TvInputManager` 没有输入，也没有 `com.skyworth.tv`、`com.mstar.tvsetting` 这类能打开某个口的页面。`com.mstar.android.tv.TvCommonManager` 不要权限就能读、能切（`setInputSource`）。
- `getSourceList()` 不可靠：从来不含 HDMI / HDMI2（插没插东西都一样），反而有这台没有的 VGA；`GetInputSourceStatus()` 全是 false。真实的口是按信号源键出来的原生面板核对的：HDMI1、HDMI2/MHL、视频、模拟电视、地面数字，写在 `devices.json` 的 `mstarPorts`。
- 切换以后 Aerial 自己的窗口还盖着画面；`moveTaskToBack` 没用（Aerial 是默认桌面，马上又被拉起来）。要打开 `com.tianci.tv/.SkyLauncher`，它在前台时显示当前信号源。
- 顺序要先切换再打开：反过来时 Aerial 退到后台可能先被回收，切换就丢了。
- 作者在电视上逐个打开验证的是 PR 里的写法；合入时改了入口位置和端口清单的来源（`system/MstarSources.kt`），改完还没有在这台上复测。
