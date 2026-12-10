# Philips 50PUF7093/T3（Android 7.0，Hi3751V620 / bigfish）

## 结论

- **能装、能用**：Aerial `standard` 版（minSdk 21）在这台电视上安装、启动、主页键接管都正常。
- **自带「信号源」列不出来**：这台电视没有标准 TV 输入（`dumpsys tv_input` 的 `inputMap` 为空），
  信号源走的是飞利浦/腾讯「极光桌面」(`com.ktcp.launcher`) 的私有源管理，Aerial 的标准枚举取不到。
  由 `HisiliconTpvSources`（本 PR 新增）补齐。

## 信号源切换方式（实测）

`com.ktcp.launcher/.receiver.SignalSourceReceiver` 是静态广播接收器，监听：

```
action : com.tencent.changeSignal
extra  : signal  = HDMI1 / HDMI2 / HDMI3
```

发送后 HiMW 的 `getCurSourceId` 立即变化（adb 实测）：

| signal | HiMW SourceId |
| --- | --- |
| HDMI1 | 9 |
| HDMI2 | 10 |
| HDMI3 | 11 |
| （智能系统）| 13 |

```
adb shell am broadcast -a com.tencent.changeSignal --es signal HDMI2
```

返回桌面：按遥控器主页键即可（SourceId 回到 13）。

## 已验证 / 未验证

- 已验证：上述广播在真机上切源成功（用独立的 `com.tv.inputswitch` 小应用在 Aerial 作默认桌面时实测，
  源 13→10→按主页回 13）。
- 未验证：本仓库改动编译出的 Aerial 包在真机上的完整回归（当前环境无 JDK17，未完成构建）。

## 备注

- `cmd notification allow_listener` 在 Android 7 无实现，通知使用权要用
  `settings put secure enabled_notification_listeners`。
- 切源后飞利浦原桌面（极光桌面）偶尔会崩一次并弹「已停止运行」，关闭即可，不影响切换。

## 端口映射与连接状态

TV 的 HDMI 编号和 HDMA RX 控制器/端口对应关系（切到各源看 `CurPort` 实测）：

| TV 标签 | 控制器 | 端口 |
| --- | --- | --- |
| HDMI 1 | Ctrl 1.4 | port0 |
| HDMI 2 | Ctrl 1.4 | port1 |
| HDMI 3 | Ctrl 2.0 | port0 |

连接状态来自 `/proc/hisi/msp/hdmirx`（`-r--r--r-- root root`，普通 App 可读）：
每个控制器一节，`OffLineDetStatus: portN:On/Off` 表示该口是否插入；
活动口的 `Width/Height/FrameRate` 给出分辨率（例如 `3840×2160@30`）。
`HisiliconTpvSources` 用它设置 `TvSource.connected` 与 `deviceName`：
已插入显示「已连接」，有稳定信号时显示分辨率（实测 HDMI 3 显示「已连接」）。
