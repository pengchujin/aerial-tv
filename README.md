<div align="center">

<img src="docs/brand/icon.png" width="96" alt="Aerial 图标">

# Aerial

**给国产电视的一块干净桌面。**

参照 Apple TV 做的 Android TV 桌面：没有广告，没有推荐流，只有你的 App、壁纸和航拍屏保。<br>
适合小米、TCL、创维、索尼等国产电视，也能装在盒子和投影仪上。开机自动进入，待机也不会被清理。

**中文** · [English](README.en.md)

<a href="https://aerial.qust.me"><img alt="官网" src="https://img.shields.io/badge/%E5%AE%98%E7%BD%91-1f6feb?style=for-the-badge&logo=safari&logoColor=white"></a>
<a href="https://github.com/pengchujin/aerial-tv/releases/latest"><img alt="下载 APK" src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD%20APK-34a853?style=for-the-badge&logo=android&logoColor=white"></a>
<a href="#安装"><img alt="安装" src="https://img.shields.io/badge/%E5%AE%89%E8%A3%85-d97757?style=for-the-badge&logo=gnubash&logoColor=white"></a>

<a href="https://github.com/pengchujin/aerial-tv/releases/latest"><img alt="版本" src="https://img.shields.io/github/v/release/pengchujin/aerial-tv?style=flat-square&label=%E7%89%88%E6%9C%AC&color=2997ff"></a>
<a href="LICENSE"><img alt="许可证 MIT" src="https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-MIT-555555?style=flat-square"></a>
<img alt="Android TV 5.0+" src="https://img.shields.io/badge/Android%20TV-5.0%2B-3ddc84?style=flat-square&logo=android&logoColor=white">
<a href="#lite"><img alt="Lite 4.0–4.4 测试版" src="https://img.shields.io/badge/Lite-4.0%E2%80%934.4%20%E6%B5%8B%E8%AF%95%E7%89%88-f5a623?style=flat-square&logo=android&logoColor=white"></a>

![Aerial 首页](site/img/home.jpg)

| 电视自带的桌面 | 换上 Aerial 之后 |
|:---:|:---:|
| <img src="site/img/stock-xiaomi.jpg" alt="电视自带的桌面：满屏剧集推荐、会员和限免角标"> | <img src="site/img/home.jpg" alt="Aerial 首页"> |

</div>

## 功能

<p align="center">
  <img src="site/img/focus.jpg" width="49%" alt="第一排的玻璃底板">
  <img src="site/img/grid.jpg" width="49%" alt="往下滚动后的应用网格，中间有一个文件夹">
</p>

- **首页**：常用的一排 App 放在屏幕下方的玻璃底板上，往下是全部 App。小米「应用中心」「米家」这类藏起来的系统 App 也在。
- **整理**：长按 OK 键（或按菜单键）可以移动、放进文件夹、隐藏、卸载，或者设成「开机时打开」（开机、待机醒来直接进这个 App 或信号源）。固定到主屏幕的 HDMI 可以选接的是 Apple TV、PlayStation、Switch、Xbox、电脑等，换成对应的图标，也能在手机上起名字。
- **用手机整理**：扫电视上的二维码，手机上就是和电视一样的图标网格：按住拖动排序，点一下改名、换图标、放进文件夹或隐藏，也能把 HDMI 等信号源加到主屏幕。
- **图标库**：常用 App 直接用做好的 16:9 磁贴图，一个 App 可以有好几张，在手机上点开 App 挑，每张都写着来源。图来自 [le5inioo](https://github.com/le5inioo) 画的一套（[#706](https://github.com/pengchujin/aerial-tv/issues/706)）、App 自己的 tvOS 版图标、Aerial 自己画的系统 App 图标和当贝桌面。
- **控制中心**：在第一排按上键到右上角打开，有信号源、网络、设置、音量、亮度和个性化。
- **屏保**：Apple TV 的 114 段航拍影片，电视支持时播 4K 或 4K 杜比视界，也可以换成照片、时钟或从手机添加的本地视频（[说明](docs/SCREENSAVER_VIDEOS.md)）。
- **壁纸**：必应每日精选、14 张内置壁纸、用手机扫码传的照片和视频，或者航拍：停在主屏幕 10 秒后在磁贴后面播放，按任意键停在当前画面。
- **个性化**：每排 4、5 或 6 个 App，单排或双排、时钟大小和位置、App 名称、焦点样式、按键声音，都能改。

<p align="center">
  <img src="site/img/folder.jpg" width="49%" alt="打开的文件夹">
  <img src="site/img/control-center.jpg" width="49%" alt="控制中心">
</p>

<p align="center">
  <img src="site/img/screensaver-aerial.jpg" width="49%" alt="航拍屏保">
  <img src="site/img/columns.jpg" width="49%" alt="个性化：每排 App 选 4、5 或 6 个">
</p>

## 安装

不用 root，不动系统应用，随时能还原。电脑和电视连同一个网络。

### 1. 打开电视的 ADB 调试

| 电视 | 怎么打开 |
|---|---|
| **小米 / Redmi** | 设置 → 关于 → 连续按「产品型号/产品类型」进入开发者模式，再到 设置 → 账号与安全，打开「ADB 调试」和「安装未知来源的应用」 |
| **TCL / 雷鸟** | 设置 → 关于 → 本机信息，快速按遥控器「上下左右」，在底部的「更多」里打开 ADB |
| **海尔 / 模卡** | 按电视机身上的信号源键，再用遥控器按「左左上右」，在工厂菜单里打开「ADB 调试开关」，别动其他选项 |
| **海信 / Vidda** | 设置 → 声音，关闭杜比全景声；在 专业音响设置 → 声音平衡 里快速交替按「确认」「菜单」，左上角出现 M 后按「菜单」进工厂菜单，把「选项」里的 To Fac 从 U 改成 M 后重启，别动其他选项；再到 设置 → 全部设置，连按「菜单」打开原生设置，连按版本号后在开发者选项里打开「USB 调试」和「无线调试」。工厂菜单按错有风险，反复改 To Fac 可能让 USB 失灵、要重置电视，只改一次（[详细](docs/devices/adb-by-brand.md)） |
| **OPPO（含 S1）** | 设置 → 系统 → 关于本机 → 设备型号，按「上上右右」再按确认；再到 设置 → 系统 → 开发者选项，打开「USB 调试」。IP 在 设置 → 网络 → 已连接的网络 最下面 |
| **其他 Android TV** | 设置 → 设备偏好设置 → 关于 → 连按「内部版本号」7 次，再在开发者选项里打开「USB 调试」 |

电视的 IP 在「设置 → 网络 → 已连接的网络」里。第一次连接时，有 USB 调试开关的电视会问是否允许调试，选「始终允许」；只有无线调试的电视不弹这个窗，见下一段。

**只有无线调试、没有 USB 调试 / 网络调试（ADB 调试）开关的 Android 11+ 电视，第一次要先配对**（例如索尼 BRAVIA 的 Android 14，#747）：这类电视不提供旧的明文端口，不能直接 `adb connect <IP>:5555`。在电视上打开 设置 → 系统 → 开发者选项 → **无线调试** → **使用配对码配对设备**，把配对码屏幕上的 IP:端口和 6 位配对码输入电脑：

```bash
adb pair 192.168.1.20:37115   # 电视配对码屏幕上的端口（示例，以电视显示为准）
# 提示 Enter pairing code 时输入电视上的 6 位配对码
adb connect 192.168.1.20:39201   # 无线调试主页面上的另一组 IP:端口（示例）
```

连上后照常安装。想让以后直接用 `<电视IP>:5555`，连上时再运行一次 `adb tcpip 5555`；配过对的电脑不用再配对。`install.sh` 和[安装说明](site/agent.md)里的 Agent 会引导这一步。部分 TCL 固件（Q10M、Q10L、鹤 6 Ultra 等）没有配对码入口，只能先按下面的分品牌说明用数据线连电脑授权。

更细的分品牌说明（包括打不开 ADB 的机型）见 [docs/devices/adb-by-brand.md](docs/devices/adb-by-brand.md)。

### 2. 安装

**让 Agent 装（推荐）**：把下面这段发给能在电脑上运行命令的 Agent（WorkBuddy、豆包电脑版、千问电脑版、Trae、Claude Code、Codex 等）：

```text
请帮我把开源电视桌面 Aerial 装到我的电视上，并设为开机进入的桌面。
电视 IP：<电视IP>
保持 ADB 常开：要

安装说明在这里：https://aerial.qust.me/agent.md
（打不开时用 https://raw.githubusercontent.com/pengchujin/aerial-tv/main/site/agent.md ）

请先完整读完安装说明再动手，然后在我的电脑上亲自运行命令，不要只把步骤告诉我。需要我在电视上操作时提醒我。
最后按说明里的「验收」，把这几条命令的原始输出原样贴给我：
- adb shell "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME"
- adb shell settings get secure enabled_accessibility_services
- 按主页键后的 adb shell "dumpsys window | grep mCurrentFocus"
```

手机上的豆包、网页版聊天只会把步骤告诉你，不会执行；要用能跑命令的电脑版 / 工作版（豆包电脑版或豆包工作版、WorkBuddy、千问电脑版、Trae、Claude Code、Codex 等）。Agent 说装好了，看它贴出的 `mCurrentFocus` 输出里有没有 `app.orchard.tv`。

**没有电脑**：有用户用手机上的甲壳虫 ADB 助手、超级小爱装成功过，本仓库没有逐一实测。步骤和上面的 Windows 步骤一样，装好后建议再用电脑跑一遍验收。

**一行命令（macOS / Linux）**：

```bash
curl -fsSL https://aerial.qust.me/install.sh | KEEP_ADB=1 TV=192.168.1.20 bash
```

只有无线调试的电视（见第 1 步）先 `export ADB_PAIR=<配对屏 IP:端口> ADB_CODE=<6 位配对码> ADB_CONNECT=<无线调试主页 IP:端口>`，再跑上面的命令；没有配对码入口的（TCL Q10M、Q10L、鹤 6 Ultra 等）先按[分品牌说明](docs/devices/adb-by-brand.md)用数据线连一次、运行 `adb tcpip 5555`，之后照常跑上面的命令。

**手动**：下载 [aerial-standard.apk](https://aerial.qust.me/download/aerial-standard.apk)。只有无线调试的电视（见第 1 步）按下面两种情况之一先处理好，再运行命令：

- **有配对码入口**（索尼 BRAVIA 的 Android 14 等）：按第 1 步配对，连上后运行一次 `adb tcpip 5555`，命令的第一行才用 5555；不运行的话，第一行换成无线调试主页面的 IP:端口，其余不变。
- **没有配对码入口**（TCL Q10M、Q10L、鹤 6 Ultra 等）：按[分品牌说明](docs/devices/adb-by-brand.md)用数据线把电视连到电脑，授权后运行一次 `adb tcpip 5555`；没走这一步时，命令第一行的 `adb connect <电视IP>:5555` 不适用。

```bash
adb connect 192.168.1.20:5555
adb install -r aerial-standard.apk
adb shell pm grant app.orchard.tv android.permission.WRITE_SECURE_SETTINGS
adb shell cmd notification allow_listener app.orchard.tv/app.orchard.tv.guard.RevivalListener
adb shell appops set app.orchard.tv SYSTEM_ALERT_WINDOW allow
adb shell am start -n app.orchard.tv/.MainActivity
adb shell cmd package compile -m speed -f app.orchard.tv
```

最后一条让 Aerial 在电视上更流畅：等 Aerial 显示出来、过 5 秒再运行，要几十秒。不运行的话，Aerial 要等到下次从控制中心升级时才会编译。

Windows 用 Agent 装，或照[安装说明](site/agent.md)里的 Windows 步骤。

**U 盘（不用电脑）**：下载 APK 拷进 U 盘，用电视的文件管理器打开安装。

| 下载 | 用在 |
|---|---|
| [aerial-standard.apk](https://aerial.qust.me/download/aerial-standard.apk) | Android 5.0 及以上，先装这个 |
| [aerial-guard.apk](https://aerial.qust.me/download/aerial-guard.apk) | standard 装不上、提示不允许安装桌面类 App 时 |
| [aerial-lite.apk](https://aerial.qust.me/download/aerial-lite.apk) | Android 4.0–4.4（见下面的 [Aerial Lite](#lite)） |

装好后按主页键：系统问「使用哪个应用」时选 Aerial、再选「始终」就设好了（原生 Android TV 一般是这样）。直接回到原桌面、不问（国产电视大多这样）时，从「我的应用」打开 Aerial，它会弹出「设为主屏幕」，按里面的入口去电视设置里打开桌面守护（无障碍）和通知使用权；电视设置里没有这些入口时，Aerial 只能当普通 App 用，要接管主页键还得用上面的命令或 Agent 设置一次（覆盖安装，不丢设置）。

**升级**：1.32 起，有新版本时控制中心会出现「有新版本」，点进去选「下载并安装」，在电视自己的安装界面确认（小米、TCL 上验证过），装完回到 Aerial，设置都保留。电视不让 App 安装应用时，升级就是再运行一次安装命令：升级页上有二维码，手机扫码能直接复制这台电视的命令，或者交给 Agent。1.31 及以前没有这个按钮，这一次还是要再运行一次安装命令。

<a id="lite"></a>

### Android 4.0–4.4 老电视：Aerial Lite（测试版）

Android 4.0–4.4 的老电视、老盒子装不了完整版（界面框架最低要 Android 5.0），所以有一个单独的 **Aerial Lite**：包名 `app.orchard.tv.lite`，外观和完整版一样。

> **Lite 现在是第一版（1.0），属于测试版。** 只在 Android 4.0.4 / 4.4.4 虚拟机，以及小米、TCL 的新电视上测过，还没在真实的 4.x 电视上用过，可能有不少小问题。**只适配 Android 4.0–4.4**；Android 5.0 及以上请用上面的完整版。遇到问题请用[机型适配模板](https://github.com/pengchujin/aerial-tv/issues/new?template=device.yml)反馈，标题写上 Lite。

**一行命令（macOS / Linux）**：和完整版是同一条命令，脚本发现电视是 Android 4.x 会自动装 Lite；也可以明确指定：

```bash
curl -fsSL https://aerial.qust.me/install.sh | TV=192.168.1.20 bash -s lite
```

**手动**：下载 [aerial-lite.apk](https://aerial.qust.me/download/aerial-lite.apk)，然后：

```bash
adb connect 192.168.1.20:5555
adb install -r aerial-lite.apk
adb shell pm grant app.orchard.tv.lite android.permission.WRITE_SECURE_SETTINGS   # 调亮度用；Android 4.0 会报错，可以忽略
adb shell am start -n app.orchard.tv.lite/.HomeActivity
```

**U 盘**：把 `aerial-lite.apk` 拷进 U 盘，用电视的文件管理器打开安装。

**装好以后**：按遥控器的**主页键**，系统问「使用哪个应用」时选 **Aerial Lite**，再选「**始终**」。不弹出选择、直接回到原桌面，说明固件把主页键锁在了自家桌面，这时只能从应用列表打开 Lite。

**和完整版的区别**：没有桌面守护（无障碍接管），开机和主页键全靠系统的默认桌面；没有航拍壁纸、「我的视频」壁纸、信号源磁贴（4.x 没有电视输入框架，信号源按钮打开电视自己的信号源面板）、应用内升级（升级就是再装一次，设置保留）。航拍屏保、照片和每日一图、时钟、文件夹、长按菜单、控制中心、个性化、手机配置页都有。详细说明见 [docs/LITE.md](docs/LITE.md)。

**还原**：电视上 设置 → 应用 → Aerial Lite → 清除默认设置，再按主页键选原来的桌面；或者直接卸载：`adb uninstall app.orchard.tv.lite`（一行命令的 `bash -s restore --uninstall` 也会卸载它）。

### 还原

```bash
curl -fsSL https://aerial.qust.me/install.sh | TV=192.168.1.20 bash -s restore
```

最后加 `--uninstall`（`bash -s restore --uninstall`）会顺便卸载 Aerial。不能运行 bash（Windows）时，逐条的 adb 命令见[安装说明的「还原」](site/agent.md#还原)。

想交给 AI 还原，把这段直接发过去（要能在电脑上运行命令）：

```text
请按 https://aerial.qust.me/agent.md 里「还原」一节的步骤，把我电视（IP：<电视IP>）的桌面还原成原来的，Aerial 先不卸载。
请在我的电脑上亲自运行命令，最后把 settings get secure enabled_accessibility_services 和按主页键后的 dumpsys window | grep mCurrentFocus 原始输出贴给我。
```

### 常见问题

- **我的电视能用吗**：见下面的[支持的机型](#支持的机型)。

- **只用 U 盘装了 APK**：1.32 起「我的应用」里有 Aerial 的图标，打开后会提示怎么设为主屏幕。只装 APK 时按主页键、开机和待机后还是原桌面，要用上面的命令或 Agent 再设置一次（会覆盖安装，不丢设置）。
- **TCL 弹出「多屏互动」**：按遥控器「右」再按确认，选「同意」。
- **创维 `adb install` 报 `INSTALL_FAILED_USER_RESTRICTED`**：先运行 `adb shell settings put global verifier_verify_adb_installs 0` 再装（用户反馈，详见[安装说明](site/agent.md#常见情况)）。
- **提示不允许安装桌面类 App**：命令最后加 `-s guard`，或下载 [aerial-guard.apk](https://aerial.qust.me/download/aerial-guard.apk)。
- **`KEEP_ADB=1` 是什么**：小米待机后会关掉 ADB，加上它 Aerial 会重新打开，方便以后升级。
- **电视开了 ADB，电脑却连不上**：电脑上的代理或 VPN 开着 TUN 模式时，局域网连接可能被它接管，先关掉 TUN 再连（[#1923](https://github.com/pengchujin/aerial-tv/issues/1923)）。
- **原来的桌面、会员、小爱、账号和有线电视还在吗**：都在。Aerial 只换桌面，原来的桌面在 App 列表里（小米影视、PatchWall 从「桌面」磁贴进），小爱同学、小米账号、有线电视照常。开机广告是固件播的，去不掉。

## 它怎么接管桌面

国产电视大多只认自家桌面，待机时还会清理第三方 App。所以 Aerial 用一个无障碍服务，原桌面一出现就切回来（只看哪个窗口在前台，不读屏幕内容）；被清理后再靠通知监听让系统把它拉起来（不读通知）。老小米（Android 6）的桌面不报告窗口变化，守护改看系统的用量统计；有些酷开、创维固件不按标准方式启动桌面，守护也认得它们自己的桌面。原生 Android TV 上不需要这些，直接设成默认桌面就行。

## 支持的机型

✅ 能用　⚠️ 能用，有限制　❌ 暂时接管不了。大多来自用户反馈，带「笔记」的有详细记录。

| 品牌 | 机型 | 系统 | 情况 |
|---|---|---|---|
| 小米 / Redmi | MiTV-MFTR0（Redmi X65 2026）、MFFU0、MTSU0（S65 Mini LED 2026 至尊版） | Android 14 | ✅ 日常使用（[MFTR0](docs/devices/xiaomi-mitv-mftr0.md)、[MFFU0](docs/devices/xiaomi-mitv-mffu0.md)、[MTSU0](docs/devices/xiaomi-mitv-mtsu0.md)） |
| 小米 / Redmi | MiTV-ASTR0（红米 A Pro 75，HyperOS 2） | Android 11 | ✅ 主页键、重启、待机唤醒、音量亮度正常（[#1042](https://github.com/pengchujin/aerial-tv/issues/1042)）；机身只有 2 个 HDMI，固件登记了 4 个，下个版本只列 2 个；实体遥控器按主页键会先闪一下小米桌面（[#1517](https://github.com/pengchujin/aerial-tv/issues/1517)） |
| 小米 / Redmi | MiTV-ASTR0（HyperOS，安卓 14 固件） | Android 14 | ✅ 主页键、断电重启、待机唤醒、信号源、音量亮度、航拍屏保、手机页都正常；开机先出几秒小米桌面再切到 Aerial（[#1942](https://github.com/pengchujin/aerial-tv/issues/1942)） |
| 小米 | MiTV-ASTP0、ASTP1、NSOP0、MFTP0 | Android 9 | ✅ MFTP0 被系统清理后约 30–60 秒才回来（[笔记](docs/devices/xiaomi-mitv-mftp0.md)） |
| 小米 | 小米电视 4 / 4A / 4X / 3S、小米盒子 4 | Android 6 | ✅ 1.43 起；按主页键后几秒才回到 Aerial（[笔记](docs/devices/xiaomi-android6.md)）；4X55 在 2.35 上不用另外适配（[#2112](https://github.com/pengchujin/aerial-tv/issues/2112)） |
| 小米 | 小米电视 2S（MIUITV 1.3.33） | Android 5.1 | ✅ U 盘装全量版，在控制中心打开桌面守护后主页键、断电重启、待机唤醒都回到 Aerial（[#1237](https://github.com/pengchujin/aerial-tv/issues/1237)） |
| 小米 | 小米电视 2（MiTV2-49） | Android 4.3 | ❌ Aerial Lite 能装能跑，但主页键由系统直接打开小米桌面，当不了桌面（[#770](https://github.com/pengchujin/aerial-tv/issues/770)） |
| 小米 | 小米电视 3S 48 英寸（MiTV3S-48，L48M3-AF） | Android 4.4.4 | ❌ Aerial Lite 能装能开，但主页键由系统直接打开小米桌面，不弹选择框，只能当普通 App 用（[#2196](https://github.com/pengchujin/aerial-tv/issues/2196)） |
| 华为 | M330 盒子 | Android 4.4 | ❌ Aerial Lite 能装，但固件每次开机把默认桌面改回华为桌面（[#850](https://github.com/pengchujin/aerial-tv/issues/850)） |
| 华为 | Vision 智慧屏 86（KEPL-280D，HarmonyOS 4.3） | Android 10 | ⚠️ 默认桌面、守护、屏保、开机进入、主页键都正常；控制中心的设置 / 网络 / 声音打不开（华为签名权限），亮度条调不动背光，没有信号源列表（[#1830](https://github.com/pengchujin/aerial-tv/issues/1830)） |
| 华为 | 智慧屏 THAL-570 | Android 10 | ⚠️ 重启后守护被清空、停在华为桌面，手动打开一次 Aerial 才恢复；电视设置被华为签名权限锁住，只能从华为桌面进（[#2202](https://github.com/pengchujin/aerial-tv/issues/2202)） |
| 小米（峰米） | Ultraman 系列投影仪 | Android 9 | ✅（[笔记](docs/devices/xiaomi-ultraman-projector.md)） |
| TCL | MT5879 国行、98T8H | Android 11 | ✅ 日常使用（[笔记](docs/devices/tcl-mt5879-cn.md)；98T8H 见 [#803](https://github.com/pengchujin/aerial-tv/issues/803)） |
| TCL | Q9L Pro | Android 14 | ⚠️ 只能 USB 线连 adb；要在电视管家里允许 Aerial 自启；信号源 1.77 起能切（[#792](https://github.com/pengchujin/aerial-tv/issues/792)） |
| TCL | 85T7L Pro（MT9655_4K_CN） | Android 14 | ⚠️ 只能 USB 线连 adb（无线 adb 只在 IPv6 上监听，连不上）；standard 装不上，guard 版把 `boot_app_componentname` 设成 Aerial 后重启进 Aerial，守护保持（[#1398](https://github.com/pengchujin/aerial-tv/issues/1398)） |
| TCL | 85Q9L Pro（MT9655_4K_CN） | Android 14 | ✅ standard 版完整接管（先多屏互动装 guard，再应用内升级成 standard）；无线 adb 只有 TLS、配对不了，用 USB A 对 A 线授权；断电和长时间待机还没试（[#1726](https://github.com/pengchujin/aerial-tv/issues/1726)） |
| TCL | 65T7L（MT9655_4K_CN） | Android 14 | ✅ guard 版，USB A 对 A 线授权后 `adb install` 被拒，走多屏互动推送装上；主页键、待机唤醒正常，重启还没试（[#1547](https://github.com/pengchujin/aerial-tv/issues/1547)） |
| TCL | 65V8E（tc8000 ay30a2） | Android 11 | ✅ 断电开机先显示原桌面 6–8 秒（[#1137](https://github.com/pengchujin/aerial-tv/issues/1137)） |
| TCL | 65V8M Pro（T966D5，V066） | Android 14 | ⚠️ guard 版重启后自行进入 Aerial，从设置按主页键能返回。重启后桌面守护曾短暂未绑定。[实机记录](docs/devices/ffalcon-t966d5.md#tcl-65v8m-pro) |
| 雷鸟 | 75S78A Plus（FFALCON T966D5） | Android 14 | ❌ 固件约每分钟清掉无障碍，主页键接管不了；`boot_app_componentname` 能让开机进 Aerial（[笔记](docs/devices/ffalcon-t966d5.md)） |
| 雷鸟 | 鹤 6 2027 款 55 英寸（T966D5 / AU01） | Android 14 | ⚠️ guard 版，把 `boot_app_componentname` 设成 Aerial 后重启进 Aerial，守护在；只试过一次重启（[#1185](https://github.com/pengchujin/aerial-tv/issues/1185)） |
| TCL | 75V2（m7221） | Android 8 | ✅ 免 root，开机直达（[笔记](docs/devices/tcl-m7221-cn.md)） |
| TCL | 55Q9（X5，m7221） | Android 8 | ✅ guard 版，主页键、重启、待机、音量亮度、屏保、手机页都正常；设置里 ADB 开关是隐藏的，要用遥控器打开（[#1371](https://github.com/pengchujin/aerial-tv/issues/1371)） |
| TCL / 雷鸟 | 60A730U、55V2 Pro（x32a0）、65Q10E 与鹤 6（m7642）、75S365C、75Q10L | Android 5.1–14 | ✅ 60A730U 只能装 guard 版；55V2 Pro 先 `setprop persist.tcl.debug.installapk 1` 才能 adb 安装（[#620](https://github.com/pengchujin/aerial-tv/issues/620；55V2 Pro 固件 20210121 拒装 standard（非 TCL 签名的桌面），装 guard，主页键约 5 秒回到 Aerial（[#1827](https://github.com/pengchujin/aerial-tv/issues/1827)） |
| 雷鸟 | FF55S515D-E674（tcl_m7642） | Android 9 | ✅ 多屏互动安装 guard，主页键可接管；重启亮屏后先出原桌面再切入 Aerial，待机唤醒偶尔同样短暂切换（[实测与限制](docs/devices/ffalcon-55s515d.md)） |
| 雷鸟 | 鹤 7 Pro 65R675C（tcl_mt5879_cn） | Android 11 | ✅ standard 被拒（`INSTALL_FAILED_VERIFICATION_FAILURE`），guard 走多屏互动；装好后开机组件指向 Aerial，重启直接进 Aerial，主页键回 Aerial（[#1432](https://github.com/pengchujin/aerial-tv/issues/1432)） |
| TCL | Smart TV Pro（BeyondTV4，R51MT02） | Android 11 | ✅ 2.23 起信号源磁贴切到对应的口（固件读 `targetSource`），主页键回 Aerial（[#1878](https://github.com/pengchujin/aerial-tv/issues/1878)） |
| TCL | Smart TV Pro（T966D5） | Android 14 | ✅ guard 版（多屏互动安装）：重启后开机第 1 秒起就是 Aerial，主页键回 Aerial，HDMI 1–4 磁贴对应正确，待机唤醒回 Aerial（[#2050](https://github.com/pengchujin/aerial-tv/issues/2050)） |
| TCL | 65P8L（Google TV） | Android 14 | ✅ standard 版，开机直达、主页键、待机、信号源、屏保都正常；报告人停用了原桌面，我们不建议这样做（[#2066](https://github.com/pengchujin/aerial-tv/issues/2066)） |
| TCL | 65V6EA（ak30a5，Amlogic T5） | Android 9 | ✅ guard 版；安全管家里的自启动重启后失效，用 `appops set app.orchard.tv APP_AUTO_START allow`、`APP_ASSOC_START allow` 再 `cmd appops write-settings` 后，开机 2–3 秒切回 Aerial（[#2070](https://github.com/pengchujin/aerial-tv/issues/2070)） |
| 雷鸟 | 55S595C Ultra、鹤 6 2025 Ultra | Android 11+ | ❌ 无线调试连不上时能装、接管不了主页键（[笔记](docs/devices/tcl-mt9655-cn.md)） |
| 雷鸟 | 855S595C Ultra（MT9655，固件 V8-0015T11） | Android 14 | ✅ 用 USB A 对 A 线授权 ADB（C 对 A 线不行），多屏互动装 guard 版，主页键和开机都进 Aerial；重启后要重新接线 `adb tcpip 5555`（[#1473](https://github.com/pengchujin/aerial-tv/issues/1473)） |
| 索尼 | A80J 国行、BRAVIA VH1 | Android 10 / 12 | ✅ |
| 索尼 | BRAVIA BF1 国行（BRAVIA 3，当贝系统） | Android 12 | ✅ 控制中心的亮度项打开电视的图像设置（[#1355](https://github.com/pengchujin/aerial-tv/issues/1355)） |
| 索尼 | BRAVIA 4K VH2（65X90J 等） | Android 12 | ✅ 2.35 实测主页键、断电重启、待机、信号源、屏保都正常；云视听极光自启会抢到前台，关掉它的自启就好（[#1193](https://github.com/pengchujin/aerial-tv/issues/1193) [#2122](https://github.com/pengchujin/aerial-tv/issues/2122)） |
| 索尼 | KD-55X8000E 国行（BRAVIA 4K GB） | Android 9 | ✅ 固件锁死主页键，Agent 在这台电视上写 `filterHomeAlways` 后主页键回 Aerial；开机先露原桌面（[#1351](https://github.com/pengchujin/aerial-tv/issues/1351)） |
| 索尼 | 49X7500E 国行（BRAVIA 4K GB） | Android 9 | ✅ 选了信号源闪回原桌面，是电视里程序数据损坏，清掉数据后正常（[#1493](https://github.com/pengchujin/aerial-tv/issues/1493)） |
| 索尼 | KD55X7000D 国行 | Android 8 | ✅ 亮度要在电视设置里调（[#757](https://github.com/pengchujin/aerial-tv/issues/757)） |
| 索尼 | BRAVIA 4K 2015（SVP-DTV15，mt5890） | Android 7.0 | ✅ 主页键、待机唤醒、重启都回 Aerial，6 个信号源对得上；亮度项打开电视的图像设置（[#1736](https://github.com/pengchujin/aerial-tv/issues/1736)） |
| 创维 / 酷开 | K3 Pro、75A7D | Android 11 | ✅ 75A7D 的信号源 1.45 起能用；开机先出酷开桌面 3–6 秒，报告人改固件属性后开机直达（[#894](https://github.com/pengchujin/aerial-tv/issues/894)） |
| 创维 / 酷开 | 65G60、8R134 / 8R145、aigc 系（C10 投影、P60、7T863） | Android 8–11 | ⚠️ 开机先进酷开桌面，或被系统清理后要等 20–30 秒（[笔记](docs/devices/skyworth-coocaa.md)） |
| 创维 / 酷开 | 55K5C（8R39_K5C） | Android 8 | ✅ 1.95 起主页键不再先闪酷开桌面，需要 Agent 写 `filterHomeAlways`（[#1462](https://github.com/pengchujin/aerial-tv/issues/1462)） |
| 创维 / 酷开 | 8H42_V20（Hi3751V553，983 MB） | Android 5.1 | ✅ 主页键能用；内存小，开机后要 5–10 秒才跟手（[#1807](https://github.com/pengchujin/aerial-tv/issues/1807)） |
| 创维 / 酷开 | 5S21（50K2、7626K2） | Android 5.1 | ⚠️ 开机和待机后是 Aerial；主页键不稳定（用户在 2.38 的代码上测过一次 12 秒没回来、一次 1.4 秒回来）；2.39 起能列出和切换信号源（[#2171](https://github.com/pengchujin/aerial-tv/pull/2171)） |
| 创维 / 酷开 | 5S05（60U2）、8H66 H7 | Android 5.x | ⚠️ 开机和待机后是 Aerial，主页键回不到 Aerial；信号源列不出来 |
| 创维 / 酷开 | 8S26 14U（sky918_14U，MStar） | Android 4.3 | ❌ Aerial Lite 能装能开，但主页键由固件的 `com.tianci.uiservice` 直接打开酷开桌面，不弹选择框，只能当普通 App 用（[#1529](https://github.com/pengchujin/aerial-tv/issues/1529)） |
| 创维 / 酷开 | 8H83 M6（Hi3751V500） | Android 4.4 | ❌ Aerial Lite 能装能开，但主页键和开机都由固件按组件直接打开酷开桌面，选择框里没有第三方桌面（[#903](https://github.com/pengchujin/aerial-tv/issues/903)） |
| 创维 / 酷开 | 8H57_H5 | Android 5.1 | ⚠️ 开机先转圈十几秒才进 Aerial（[#785](https://github.com/pengchujin/aerial-tv/issues/785)） |
| 飞利浦（酷开系统） | 4H823_Z7HF1（Hi3751V660） | Android 12 | ⚠️ 默认桌面和主页键可用，信号源列得出来；冷开机先停在酷开桌面，守护被固件清掉，打开一次 Aerial 后恢复（[#2193](https://github.com/pengchujin/aerial-tv/issues/2193)） |
| 创维 | 55E6200（8S70_E6200，MStar） | Android 5.0.1 | ✅ 主页键、断电重启、待机、信号源、音量亮度、屏保、手机页都正常；主页键狂按时偶尔闪酷开桌面（[#1905](https://github.com/pengchujin/aerial-tv/issues/1905)） |
| 创维 / 酷开 | 7S60_A5（m7221，1.9 GB） | Android 8.0 | ⚠️ 要 Agent 写 `filterHomeAlways`，之后主页键、开机都是 Aerial（按住音量只走一格）；无障碍只能由 Aerial 自己打开（[#1915](https://github.com/pengchujin/aerial-tv/issues/1915)） |
| 创维 | 65M9（8H26_M9，Hi3751V553，1 GB） | Android 5.1.1 | ✅ 主页键、断电重启后回 Aerial；开机先出酷开桌面 15–25 秒；待机、信号源、屏保没测（[#1613](https://github.com/pengchujin/aerial-tv/issues/1613)） |
| 创维 | 1AA46_D4（T963） | Android 9 | ✅（[#796](https://github.com/pengchujin/aerial-tv/issues/796)） |
| 创维 / 酷开 | 1AA46_V58FP（T963） | Android 9 | ⚠️ 主页键接管正常；开机被固件拦下（`Boot Denial`，第三方 App 开机不准启动、`accessibility_enabled` 被清零），停在酷开首页，开机后打开一次 Aerial 就好（[#1891](https://github.com/pengchujin/aerial-tv/issues/1891)） |
| 创维 / 酷开 | 1AA49_V58FP（T963） | Android 9 | ⚠️ 同上，开机和待机唤醒后停在酷开桌面（`Boot Denial`）（[#2169](https://github.com/pengchujin/aerial-tv/issues/2169)） |
| 创维 | 43H30（1MC02，MT5862） | Android 9 | ✅ 冷开机先出原厂桌面 1–2 秒；背光只能在电视自己的图像设置里调（[#1192](https://github.com/pengchujin/aerial-tv/issues/1192)） |
| 创维 | 55A5F Pro（8R702_A5FP） | Android 13 | ✅ 要用 standard 版、按主页键的方式打开（guard 版在这台黑屏）（[#1349](https://github.com/pengchujin/aerial-tv/issues/1349)） |
| 创维 / 酷开 | K3（7T634_P3H） | Android 13 | ⚠️ 1.87 standard 显示、实体 Home 和音量减短按正常；需放行自启动和后台保留；HDMI 接入时仅 Aerial 的重启测试仍停在输入画面，待机未测（[笔记](docs/devices/skyworth-coocaa.md)、[#864](https://github.com/pengchujin/aerial-tv/issues/864)） |
| 创维 / 酷开 | K6 Ultra（8R710_P8F） | Android 13 | ⚠️ 要 Agent 写 `filterHomeAlways`，之后主页键不闪酷开桌面，冷重启后也是 Aerial；待机时酷开会强停 Aerial，唤醒后停在酷开桌面（[笔记](docs/devices/skyworth-coocaa.md)、[#2085](https://github.com/pengchujin/aerial-tv/issues/2085)） |
| 创维 | 7T641、75A6E、8R721_A6FP | Android 13 | ❌ 黑屏，或拿不到焦点被系统结束（[#839](https://github.com/pengchujin/aerial-tv/issues/839)） |
| 创维 | 小湃 P3（Q5001 / cupid-p2）盒子 | Android 10 | ⚠️ 要改包名才能接管 HOME；开机广播全被拦（[笔记](docs/devices/skyworth-p3-box.md)） |
| 松下 | TH-55HX560C（创维代工） | Android 8 | ⚠️ 信号源列不出来；遥控器信号源键出系统自己的信号源页（1.95 起），双击主页键闪原桌面要让 Agent 写 `filterHomeAlways`（[#1468](https://github.com/pengchujin/aerial-tv/issues/1468)） |
| 康佳 | KKTV U86V9、2861 | Android 9 | ✅ U86V9 亮度调不了（[笔记](docs/devices/konka-kktv-u86v9.md)） |
| 海尔 | L55F5（LRM9633，AliOS） | Android 13 | ✅ guard 版主页键、待机唤醒（[#1131](https://github.com/pengchujin/aerial-tv/issues/1131)） |
| 康佳 | Android TV 551（Hi3751V551） | Android 5.1.1 | ✅ 在康佳「设置 → 通用 → 快捷 → 开机直达」里选 Aerial 后开机直达，主页键由守护接管；固件没有 `cmd` 命令（[#1089](https://github.com/pengchujin/aerial-tv/issues/1089)）；Hi3751V551E 1.95 守护版可用，开机后壁纸要十几秒才出来（[#1504](https://github.com/pengchujin/aerial-tv/issues/1504)） |
| 康佳 | LED55SN2（内部型号 Konka Android TV 2861，RTD289x） | Android 5.1.1 | ✅ 主页键、断电重启后是 Aerial；其他项目没测（[#1926](https://github.com/pengchujin/aerial-tv/issues/1926)） |
| 康佳 | KONKA Android TV V563 | Android 9 | ✅ 主页键回 Aerial；报告人用自己电视的 root 转成了系统应用，没有开守护；开守护时云视听小电视里遥控器没反应，原因待查（[#2180](https://github.com/pengchujin/aerial-tv/issues/2180)） |
| 乐视 | 超4 X55（f608） | Android 6 | ✅ 安装、开机自启、主页键接管；切到别的应用约 4 秒后被强停、返回先回原桌面约 4 秒；开机有固件原生广告（[笔记](docs/devices/letv-x4-55.md)、[#510](https://github.com/pengchujin/aerial-tv/issues/510)） |
| 乐视 | 超3 X65（X65-168CQ） | Android 5.0.1 | ⚠️ 能装能显示；按主页键时系统会强杀第三方桌面，接管不稳定（[笔记](docs/devices/letv-x3-65.md)） |
| 乐视 | C1S 机顶盒（刷 c1s v3.0.35s 精简固件） | Android 4.x | ✅ Aerial Lite 装得上；原厂固件打不开 ADB，要刷开了 ADB 的固件（[#1554](https://github.com/pengchujin/aerial-tv/issues/1554)） |
| 乐视 | S50 Air（mstarnapoli） | Android 4.3 | ✅ Aerial Lite 1.53：主页键、断电重启、待机唤醒、信号源、屏保都正常；直接装时设不成默认桌面，报告人改了固件才行；控制中心的音量和亮度无效（[#2141](https://github.com/pengchujin/aerial-tv/issues/2141)） |
| 海信 / Vidda | VIDAA 各型号 | Android 5–14 | ⚠️ 主页键能接管，开机多数先进聚好看；VIDAA C1 投影接管不了（[笔记](docs/devices/hisense-vidaa.md)） |
| 海信 | 27GX 显示器（MT9655） | Android 14 | ✅ 开 ADB 要先在工厂菜单里把 To Fac 设成 M；界面按 1080p 绘制（[#1466](https://github.com/pengchujin/aerial-tv/issues/1466) [#1461](https://github.com/pengchujin/aerial-tv/issues/1461)） |
| 海信 | 65E52D | Android 8 | ✅ 开机直接进 Aerial（[#672](https://github.com/pengchujin/aerial-tv/issues/672)） |
| 海信 | 75E3F（VIDAA_TV，n62016） | Android 9 | ✅ 开机直接进 Aerial（[#847](https://github.com/pengchujin/aerial-tv/issues/847)） |
| 海信 | 85U7Q（VIDAA_TV，MT9655） | Android 14 | ✅ 设两个海信属性（`persist.vt.use_home_pkg`、`persist.sys.boot.source_pkg`）后开机直达 Aerial，安装脚本 2.17 起两个都设；ADB 只有无线调试，要先配对；信号源列不出（[#1727](https://github.com/pengchujin/aerial-tv/issues/1727)） |
| 海信 | E5Q Pro | Android 11 | ✅（[#790](https://github.com/pengchujin/aerial-tv/issues/790)） |
| 海信 / Vidda | M2 Pro 高亮版（VIDAA_TV，VL5R-PRO，MT9653） | Android 11 | ✅ 开机直接进 Aerial；激光光源的亮度走 0–10 档，控制中心这一行能真调（[笔记](docs/devices/hisense-vidaa.md)） |
| 海信 | 85U7G-PRO（MT9652） | Android 9 | ✅ APK 装完第一次按主页键选 Aerial、「始终」，开机直接进 Aerial，不用 ADB（[#886](https://github.com/pengchujin/aerial-tv/issues/886)） |
| 海信 | VIDAA_TV（MSD6A348） | Android 4.4 | ✅ Aerial Lite，U 盘安装，主页键选「始终」即可；亮度调不了（[#769](https://github.com/pengchujin/aerial-tv/issues/769)） |
| 海信 | LED47K600X3D（VIDAA_TV，MT5880） | Android 4.0.4 | ⚠️ Aerial Lite 能装能用，开机直接进；遥控器的主页、APP、VOD 键被固件走私有通道拉起自家界面，Aerial 接不到（[#913](https://github.com/pengchujin/aerial-tv/issues/913)） |
| 海信 | VIDAA_TV（MT9603 / mt5873） | Android 11 | ✅ 开机、主页键、HDMI、待机唤醒都是 Aerial（[#1266](https://github.com/pengchujin/aerial-tv/issues/1266)） |
| 海信 | VIDAA_TV（MT9655，VX5SPRO） | Android 14 | ✅ 开机直达 Aerial 要按[笔记](docs/devices/hisense-vidaa.md)设好 `persist.sys.boot.source_pkg`（[#1495](https://github.com/pengchujin/aerial-tv/issues/1495)） |
| 海信 | VIDAA_TV（HZ55E3D-J，Hi3751V551） | Android 7 | ✅ U 盘装 standard 版可用（[#1298](https://github.com/pengchujin/aerial-tv/issues/1298)） |
| 海信 | HZ55A65 | Android 7 | ✅ U 盘装 standard 版，主页键、开机、待机、信号源、屏保、手机页正常，音量亮度没确认（[#1545](https://github.com/pengchujin/aerial-tv/issues/1545)） |
| 海信 | 85E7H（VIDAA_TV，MTK9652 / m7642） | Android 9 | ✅ Agent 安装后 Aerial 是默认桌面（[#1794](https://github.com/pengchujin/aerial-tv/issues/1794)） |
| 海信 | VIDAA_TV（Hi3751V551） | Android 5.1.1 | ✅ Agent 写好 `persist.vt.use_home_pkg` 后开机直接进 Aerial；主页键会先闪一下聚好看再回 Aerial（[#1847](https://github.com/pengchujin/aerial-tv/issues/1847)） |
| 海信 | VIDAA_TV（MT9653，E5Q_PRO，02.02.70.01） | Android 11 | ✅ 写好 `persist.vt.use_home_pkg` 后主页键不再闪原桌面，主页键、待机、重启都回 Aerial（[#1850](https://github.com/pengchujin/aerial-tv/issues/1850)） |
| Vidda | X75 Ultra（75V7N-Ultra，VIDAA_TV，MT9653） | Android 11 | ✅ 设两个海信属性后开机直达 Aerial，待机唤醒约 1 秒切回；安装脚本下个版本起在安卓 11 上也设 `persist.sys.boot.source_pkg`（[#1788](https://github.com/pengchujin/aerial-tv/issues/1788)） |
| Vidda | 65V1R-Pro | Android 14 | ✅ 主页键、开机、待机、信号源、亮度、屏保都正常（[#1295](https://github.com/pengchujin/aerial-tv/issues/1295)） |
| Vidda | VL7R-PRO 4K 激光投影仪（MT9655，mt5877） | Android 14 | ✅ 主页键由守护稳定接管，开机先出聚好看约 2 秒后进 Aerial；勿动对焦马达 com.hisense.screen（[笔记](docs/devices/hisense-vidaa.md#vidda-vl7r-pro-激光投影仪mt9655mt5877安卓-141605报告人-agent-实测-199)、[#1605](https://github.com/pengchujin/aerial-tv/issues/1605)） |
| 小米 | MiTV4C（小米电视 4C，MIUI TV 8.8.20） | Android 6.0.1 | ✅ 守护接管主页键，HDMI 1、2 能切换，亮度能调（[#2059](https://github.com/pengchujin/aerial-tv/issues/2059)） |
| 小米 | MiTV-MTTP0（低内存） | Android 9 | ✅ 主页键、开机、待机、信号源通过；内存紧时回 Aerial 要几秒（[#1285](https://github.com/pengchujin/aerial-tv/issues/1285)） |
| 夏普 | LCD-50SU671A | Android 6 | ✅ 要用 QuickShortcutMaker 打开 ADB |
| 长虹 | CHiQ 43Q5T（ZLS70Hi5） | — | ❌ ADB 连上但不弹授权框，设置里没有无障碍入口，接管不了主页键；U 盘装上可以当普通 App 用（[#1262](https://github.com/pengchujin/aerial-tv/issues/1262)） |
| 长虹 | Android TV（mst838） | Android 6 | ❌ 没有 `tv_input`，列不出信号源；电视设置是盖在当前 App 上的浮层；固件不认 ADB 模拟的主页键，实体遥控器没测；户主最后卸载了（[#1531](https://github.com/pengchujin/aerial-tv/issues/1531)） |
| 长虹 | 65D7H Ultra（MT9655） | Android 14 | ⚠️ ADB 不弹授权框；报告人用长虹自己的系统接口把 Aerial 设成默认桌面，主页键、待机唤醒正常；要在电视管家里允许 Aerial 后台运行，否则按返回会停在长虹桌面（[#1409](https://github.com/pengchujin/aerial-tv/issues/1409)） |
| 长虹 | 65D6SMini（ZH120，hisi660） | Android 12 | ✅ 报告人用长虹自己的系统接口 `ChSystemService` 把 `persist.sys.default_launcher` 设成 Aerial，冷启动和主页键直接是 Aerial，守护正常；这台出厂时 `device_provisioned=0`，开发者选项打不开，见[长虹笔记](docs/devices/changhong-hisi660.md)；待机唤醒、音量亮度没测（[#1751](https://github.com/pengchujin/aerial-tv/issues/1751)） |
| 长虹 | 75T50H（ZH120） | Android 12 | ⚠️ 报告人把 `persist.sys.default_launcher` 设成 Aerial（和 65D6SMini 同一个长虹属性），主页键、待机唤醒、音量亮度、航拍屏保正常；断电重启后不是 Aerial，信号源切换不正常（[#1991](https://github.com/pengchujin/aerial-tv/issues/1991)） |
| 荣耀 | 荣耀盒子 Pro（HiTV-M1，bigfish） | Android 5.1.1 | ⚠️ 固件在待机和按主页键时强停 Aerial、解绑守护；报告人把 `boot_app_mode` 设成 `boot_launcher`、`boot_app_componentname` 设成 Aerial，并开 `guard_off_in_standby` 后，开机直接进 Aerial、主页键回 Aerial，唤醒先放约 4 秒广告，约 8 秒后回 Aerial（[#2039](https://github.com/pengchujin/aerial-tv/issues/2039)） |
| 创维数字 | Q5044（cupid-p2） | Android 10 | ✅ 守护接管，主页键（含从系统设置）回 Aerial，断电复电、重启后回 Aerial；待机唤醒没测完，没有信号源（[#2019](https://github.com/pengchujin/aerial-tv/issues/2019)） |
| 创维 | E900V22F 盒子（中国移动版，S905L3S-B） | Android 9 | ⚠️ 2.41 及以前按主页键停在移动桌面（`com.pukka.ydepg`）；2.42 起守护会拉回，等报告人确认（[#2206](https://github.com/pengchujin/aerial-tv/issues/2206)） |
| OPPO | S1（`OPPOCNM950`，MT9950） | Android 9 | ✅ 直接装 guard 版，主页键、屏保正常；固件不让装 standard 版。不要照 K9 的办法改包名（[#664](https://github.com/pengchujin/aerial-tv/issues/664)） |
| OPPO | K9 | Android 9 | ⚠️ 要改包名才能装（[笔记](docs/devices/oppo-coloros-tv.md)） |
| 极米 | RS20 Pro Max（XGIMI TV DOHKO，horse_popular） | Android 14 | ✅ guard 守护接管，主页键、待机唤醒、重启都回 Aerial，1.98 起 HDMI 1 / 2 一次点击直达；重启后固件收回悬浮窗授权，不影响开机进 Aerial；信号源当壁纸拿不到画面（固件只给自家播放器推流）（[#1483](https://github.com/pengchujin/aerial-tv/issues/1483)） |
| 极米 | Z9X 4K 高亮版（goat_elegant） | Android 13 | ⚠️ 1.76 有限实测：初次显示、UID app-op 与重启前台恢复；启动画面和待机仍待验（[笔记](docs/devices/xgimi-z9x-4k.md)） |
| 极米 | Z7X、m7642 | Android 9 | ✅ Z7X 要用第三方工具打开 ADB（[笔记](docs/devices/xgimi-z7x.md)） |
| 极米 | 神灯 L1（m7642，pig_chivalrous） | Android 9 | ✅ 默认桌面开机后会丢，报告人的双规则办法见[笔记](docs/devices/xgimi-z7x.md)（[#767](https://github.com/pengchujin/aerial-tv/issues/767)） |
| 极米 | H3S、AG111（Product_ym01，m7642，pig_chivalrous） | Android 9 | ✅ H3S：全新装 Aerial 即可，1.97 起已适配，不用再设双规则；已经设过的，把 HOME 首选记录清空（宽窄都不写，步骤见 [docs/devices/xgimi-h3.md](docs/devices/xgimi-h3.md)）后重启最稳。原因：双 HOME 记录会被固件作废，作废后按主页键落到极米的选择框，没有 [#1523](https://github.com/pengchujin/aerial-tv/pull/1523) 就要卡安卓的 5 秒切换保护、中途闪一下原桌面。现在开机靠守护兜底（[#1449](https://github.com/pengchujin/aerial-tv/pull/1449)）、主页键靠 #1523，Aerial 前台 0.19–0.35 秒（[#1474](https://github.com/pengchujin/aerial-tv/issues/1474) 复测）。AG111 未复测 |
| 极米 | H6 高亮定焦版（pig_chivalrous，m7642） | Android 9 | ✅ 冷开机先黑约 2 秒、再出极米的桌面选择框约 2 秒，之后进 Aerial（[#1868](https://github.com/pengchujin/aerial-tv/issues/1868)） |
| 极米 | Halo 海外版（Android TV，Amlogic tl1） | Android 9 | ✅ 2.23 起可用（2.22 及以前每次打开 1 秒就崩，极米亮度接口在这台固件上 native 崩溃，报告人已确认修好）（[#1867](https://github.com/pengchujin/aerial-tv/issues/1867)） |
| 极米 | RS30 Pro 国行（XGIMI TV DOHKO，horse_popular） | Android 14 | ✅ 主页键、断电重启、待机唤醒都回 Aerial；只靠守护时主页键先闪极米桌面，`set-home-activity` 设成默认桌面后不闪；信号源、音量亮度、屏保没测（[#1907](https://github.com/pengchujin/aerial-tv/issues/1907)） |
| 极米 | H5（AG122，m7642，pig_chivalrous，固件 xgimi02292304） | Android 9 | ⚠️ 用安装命令装完后重启会黑屏（默认桌面记录被固件丢掉、开机卡住），ADB 打开一次极米桌面能恢复；报告人只留不带 DEFAULT 的规则加守护能开机进 Aerial（[笔记](docs/devices/xgimi-z7x.md)、[#1357](https://github.com/pengchujin/aerial-tv/issues/1357)） |
| 极米 | Z6X 第四代（XK03U / ironman / m7221） | Android 8 | ⚠️ HDMI1 列表与切换已实测，未测视频输出；2GB 机型后台约 15–45 秒被杀、开机默认桌面被改回极米（[笔记](docs/devices/xgimi-xk03u-android8.md)） |
| 极米 | H3、m7221 | Android 8 | ✅ 要用第三方工具打开 ADB；开机和屏保与 Z7X 一致（[笔记](docs/devices/xgimi-h3.md)） |
| 大眼橙 | X7、X7D 投影仪 | Android 9 / 5.1 | ✅ HDMI 里按主页键可以回到 Apple TV 主屏幕（[笔记](docs/devices/obe-x7.md)） |
| 大眼橙 | OBE_R3Ultra 高亮版（投影仪，MT5879） | Android 11 | ✅ 开发者选项里只有「USB 调试」，打开后 adbd 直接监听 5555；按主页键先落固件的优酷桌面，约 13 秒后由守护切回（[笔记](docs/devices/obe-r3-ultra.md)） |
| 大眼橙 | C2 Ultra（投影仪） | Android 9 | ✅ 用户实测主页键、开机、待机唤醒、信号源、音量亮度、屏保都正常；ADB 要先装好 Aerial，从控制中心「设置」进安卓原生设置里打开（#1642） |
| 大眼橙 | X30 Ultra（投影仪） | Android 12 | ✅ 2.35 实测主页键、断电重启、待机、音量亮度、屏保、手机页都正常；冷启动先停在系统的过渡页约 5–6 秒；系统不列信号源，没有信号源磁贴（[#2111](https://github.com/pengchujin/aerial-tv/issues/2111)） |
| 腾讯极光盒子 | 6 / 6SE / 7S | Android 10 / 14 | ✅ 6 正常；⚠️ 7S 开机停在原桌面（[笔记](docs/devices/tencent-aurora-box.md)） |
| 当贝 | 盒子 Max1、H5，哈趣 K2（当贝 OS） | Android 9 | ✅ |
| 当贝 | H3S 盒子（RK3566） | Android 11 | ⚠️ 固件按主页键时强停第三方 App，Aerial 要 7–12 秒才回来（[#849](https://github.com/pengchujin/aerial-tv/issues/849)） |
| 当贝 | 盒子 Max1（DBBOX5C） | Android 11 | ⚠️ 和 H3S 一样，固件按主页键时强停第三方 App，Aerial 约 10 秒才回来（[#1245](https://github.com/pengchujin/aerial-tv/issues/1245)） |
| 当贝 | 超级盒子 B3 Pro（DBB3 Pro，固件 3.1.2.3） | Android 9 | ✅ 能设成默认桌面；固件按主页键时强停 Aerial、黑屏后重新加载，报告人把 Aerial 写进当贝的进程保护名单后不再黑屏，重启后仍有效（[笔记](docs/devices/dangbei-box.md)，[#2198](https://github.com/pengchujin/aerial-tv/issues/2198)） |
| 当贝 | DBX5S Pro 投影（MT5879） | Android 11 | ⚠️ 待机后整机断网；冷启动先停在电视信号源界面，按主页键回 Aerial（[#1453](https://github.com/pengchujin/aerial-tv/issues/1453) [#1454](https://github.com/pengchujin/aerial-tv/issues/1454)） |
| 当贝 | F3 投影仪 | Android 6 | ⚠️ 固件 V2.1.5.2 上全部正常（[#1145](https://github.com/pengchujin/aerial-tv/issues/1145)）；之后的固件不让第三方当桌面，也没有无障碍服务（[#789](https://github.com/pengchujin/aerial-tv/issues/789)） |
| 中国移动 | CM101s 盒子（Hi3798MV100） | Android 4.4.2 | ✅ Aerial Lite，一行命令安装（[#1052](https://github.com/pengchujin/aerial-tv/issues/1052)） |
| 坚果 | S621 | Android 13 | ❌ 固件不让写无障碍设置，主页键接管不了（[#793](https://github.com/pengchujin/aerial-tv/issues/793)） |
| 爱普生 | DTP9733 投影仪 | Android 11 | ✅ |
| 影科 | T8 投影仪（KKTV-Android-TV-350，RK3128） | Android 7.1（固件标 9.0） | ✅ 打不开 ADB，U 盘装 standard，按主页键时选 Aerial、再选「始终」（[#1706](https://github.com/pengchujin/aerial-tv/issues/1706)） |
| 东芝 | 55U3800C（tsbU6800C，MStar m7221） | Android 8 | ✅ guard 版，全部正常；USB 调试授权框不弹时整机重启一次再开 ADB（[#1687](https://github.com/pengchujin/aerial-tv/issues/1687)） |
| 志影 / 喜瑞 | HS350 投影仪（海思，YunOS） | Android 9 | ⚠️ 固件强停退到后台的第三方 App，从别的 App 按主页键要 10–30 秒才回 Aerial；不是用安装脚本装的要补两条授权（[#853](https://github.com/pengchujin/aerial-tv/issues/853)） |
| 其他盒子 | CM311-1（改版 ATV）、PPTV K55U27、HK1 Box（S905X3） | Android 9 | ✅ HK1 Box 设成默认桌面即可（[#838](https://github.com/pengchujin/aerial-tv/issues/838)） |
| 其他盒子 | TX9S（Amlogic）、S905L3A（移动魔百盒刷机） | Android 9 / 11 | ✅ 设成默认桌面即可；用安装命令装才有守护的复活授权（[#1861](https://github.com/pengchujin/aerial-tv/issues/1861)、[#1863](https://github.com/pengchujin/aerial-tv/issues/1863)） |
| 斐讯 | T1 盒子（S912） | Android 7.1.2 | ✅ 第一排往下进全部 App 时有点卡，可在 个性化 → 效果 选「流畅」（[#876](https://github.com/pengchujin/aerial-tv/issues/876)） |

- **Android 4.0–4.4**：用 [Aerial Lite](#lite)（第一版，测试版）。
- **不支持**：LG webOS、三星 Tizen、不带安卓兼容的华为鸿蒙智慧屏（HarmonyOS 4 带安卓 10 的 Vision 86 能用，见上表），以及 Android 4.0 以前的系统。
- **打不开 ADB**：老乐视、荣耀智慧屏、老康佳（看不到版本号）。
- **老电视或内存小的电视会卡**：1.48 起自动改用「流畅」效果（面板用纯色、去掉高光），也可以在 个性化 → 效果 里手动选。

<a id="adapt"></a>

### 装好了，但有地方不对？帮 Aerial 适配你的电视

按主页键回到原桌面、待机或开机后停在原桌面、信号源打开的口不对、亮度条没反应，选一种方式：

**1. 交给 Agent（最省事）**：发给能在电脑上运行命令的 Agent。它会自检，能改的当场改好（比如信号源编号），最后整理成一份报告，你看过再提交。

```text
请按 https://aerial.qust.me/adapt.md 给我的电视做 Aerial 适配。
电视 IP：<电视IP>
哪里不对：<比如：按主页键回到原桌面 / HDMI 2 打开的是 HDMI 1 / 待机后停在原桌面>

请先完整读完说明再动手，在我的电脑上亲自运行命令，不要只把步骤告诉我。
待机测试、重启电视之前先问我；不要卸载或停用任何系统应用。
最后把整理好的报告给我看，我同意后再提交到 GitHub。
```

**2. 用手机提交**：控制中心 → 个性化，扫二维码，手机页最下面「反馈问题 → 显示诊断信息 → 去 GitHub 反馈」。型号和版本会自动填进[机型适配模板](https://github.com/pengchujin/aerial-tv/issues/new?template=device.yml)，诊断信息自动复制，粘贴进去就行。

电脑上也可以自己跑：`curl -fsSL https://aerial.qust.me/tools/report.sh | TV=<电视IP> bash`（只读）和 `curl -fsSL https://aerial.qust.me/tools/selftest.sh | TV=<电视IP> bash`（按主页键、打开设置，看 Aerial 能不能回来），把两份输出贴进模板。诊断信息不含账号、IP、Wi-Fi 名称和 App 列表。你的电视能正常用，也欢迎用[实测可用模板](https://github.com/pengchujin/aerial-tv/issues/new?template=works.yml)告诉大家。

## 开发

需要 JDK 17、Android SDK 36。

```bash
./gradlew assembleStandardRelease assembleGuardRelease
BUILD=1 KEEP_ADB=1 TV=<电视IP> tools/install.sh
```

代码结构见 [ARCHITECTURE.md](docs/ARCHITECTURE.md)，现状和规则见 [HANDOFF.md](docs/HANDOFF.md)，各机型笔记在 [docs/devices/](docs/devices/)。

## 许可

[MIT](LICENSE)。Inter 字体使用 [SIL Open Font License](FONT-LICENSE-OFL.txt)。系统 App 的图标用的是 [Material Symbols](https://github.com/google/material-design-icons)（Apache 2.0）。图标库里的磁贴图归各自的作者：[le5inioo](https://github.com/le5inioo) 画的那套来自 [#706](https://github.com/pengchujin/aerial-tv/issues/706)（原图和名字见他的 [aerial-mitv-mftr0](https://github.com/le5inioo/aerial-mitv-mftr0/tree/main/docs/tile-icons)，MIT），tvOS 版图标和当贝桌面的图归各 App 和当贝，手机页上每张图都注明了来源。天气用的国内城市表来自 [GeoNames](https://www.geonames.org)（CC BY 4.0），天气数据来自 [Open-Meteo](https://open-meteo.com)。

Aerial 是独立的开源项目，与 Apple、小米、TCL 等公司无关。航拍影片版权归 Apple，由 Apple 的服务器直接播放；每日精选图片来自必应。
