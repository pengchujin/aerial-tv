# TCL Smart TV Pro（BeyondTV4 / BeyondTV6，安卓 11）

固件 `V8-R51MT02-LF1R006`（`ro.build.version.incremental=AR03`），指纹 `TCL/BeyondTV6/BeyondTV4:11/RP1A.200622.001/AR03`。以下来自 #1878 报告人的 Agent 实测，手上没有这台。

- 框架里有 TCL 的输入（`com.tcl.tvinput/.passthroughinput.TvPassThroughService/HW…`），硬件号是 32 位编码：TV `0x54440100`、AV `0x54440200`、HDMI 1 `0x54440600`、HDMI 2 `0x54440700`（低字节是源序号）。`persist.sys.curInput` 是当前输入，切换后马上更新，可以当判据。
- `com.tcl.tv/.TVActivity` 读的是 `targetSource`（String：`HDMI1`、`HDMI2`、`DTV`、`AV1`，`AV` 也行），不读 `targetSourceId`；只带 id 时播放器只是回到前台、停在上一次的输入。播放器在后台时发也立即生效。TCL 自己的面板切换时日志是 `Source2TvInput : targetSource HDMI1`。
- 2.22 及以前每个信号源磁贴都回到上一次的输入。main 上 `tclIntent` 同时带 `targetSource`（`SystemProbe.tclSourceName`）；我们的 TCL MT5879（读 id）回归 7 个信号源正常。BeyondTV4 本身没真机验证。
- 2.23（2026-12-02）：报告人用官网包覆盖安装后逐个口验证（`CONFIG --es open_source`），HDMI 1、HDMI 2、AV、TV 四个口 `persist.sys.curInput` 都跟着变，主页键回 Aerial。
