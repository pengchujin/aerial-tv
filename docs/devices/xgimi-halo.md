# 极米 Halo（海外 Android TV 版）

`ro.product.model=Halo`，device `xgimiapollo`，name `pontus`，Amlogic tl1，安卓 9，SELinux Enforcing。指纹 `XGIMI/pontus/xgimiapollo:9/PI/2.9.65`。桌面是 `com.google.android.tvlauncher`，没有国内 GMUI 的 `com.xgimi.home`、`com.android.newsettings`。以下来自 #1867 报告人的 logcat / tombstone，手上没有这台。

- 2.22 及以前：Aerial 打开约 1 秒后进程崩，落回 tvlauncher，守护再拉起，循环。原因：`Brightness.level` → `SystemProbe.xgimiBrightnessLevel()` → `com.xgimi.gmpf.api.DisplayManager.getInstance()`；这台的 boot classpath 里也有 `com.xgimi.api.jar`，但 `native_setup` 连 HIDL `xgimi.hardware.gmpf::IGmpf` 被 SELinux 拒（`untrusted_app`，`hal_gmpf_hwservice`），`DisplayManagerWrapper::HIDLconnect()` 不判空，`SIGSEGV fault addr 0x0`，Java 的 runCatching 接不住。
- main（2.22 之后）：只在装有 GMUI 包（`com.xgimi.home` 或 `com.android.newsettings`）的极米上碰这个类（`SystemProbe.xgimiGmui`），Halo 不再调用，亮度走普通的 `screen_brightness`。没真机验证。
- Aerial Lite 不碰这个类，报告人那台一直能用。
- 2.23（2026-12-02 发布）：报告人确认升级后不再崩。
