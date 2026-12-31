# DiPlay 凯美瑞 A 导航版

本分支以 DiPlay 0.2.23 为基础，适配八代凯美瑞先锋 A 导航车机。沿用凯美瑞版 0.6.7 的版本序列和应用 ID `com.gtmc.app.fengyunyx.b819`。这个包名也用于原车丰云悦享，安装前应确认车机当前包名、版本和签名。更新已有凯美瑞版需要相同签名和更高的 versionCode。

## 模块与边界

| 模块 | 责任 |
| --- | --- |
| `mobile` | Android 6 起的 ARM 应用、渠道、版本、签名和认证资产打包 |
| `common` | 设置与启动、投屏生命周期、诊断反馈、更新状态和用户确认安装 |
| `shared` | 通用 CarPlay、iAP2、USB、网络和媒体会话，按当前连接选择车机适配 |
| `pioneer-adapter` | 先锋车型判断、系统服务、原生传输和车机能力 |
| `pioneer-ceam-stubs` | 编译期车机 API 声明 |
| `update-service` | 独立的 Pages 站点、版本检查、KV 下载、反馈和管理接口 |

车型模式由 `CamryAdaptation` 管理。设置中可选择自动识别、强制开启或关闭。切换后重新连接以应用新的会话配置。车机模式下 USB 充电默认 1.5 A，画面宽度默认 250 mm。已保存的用户选择优先。原车应用管理由车主手动操作，启动不自动停用电子手册。

- [无线启动与热点](PIONEER_WIRELESS_STARTUP.md)
- [方向盘与 PAL](PIONEER_STEERING_WHEEL.md)、[播放保护](PIONEER_PLAYBACK_PROTECTION.md)、[麦克风](MICROPHONE_PACKET_BUDGET.md)
- [导航 HUD](PIONEER_NAVIGATION_HUD.md)、[车速](PIONEER_VEHICLE_SPEED.md)

## 构建与发布

见 [构建环境](BUILD.md) 和 [OTA 部署](CAMRY_SELF_HOSTING.md)。普通调试构建默认不打包 PAL 和认证资料。本地 Camry 分支包含方向盘所需的 `shared/libs/pal-client.jar`。下面的检查构建包含 PAL，仍不含私有认证资料。

```sh
./gradlew :mobile:assembleDebug -PdiplayVerifyPal=true
```

正式构建显式使用 `-PdiplaySourceOnly=false`，由发布环境提供授权的认证资料、签名和更新域名。请勿提交这些文件。未配置的更新域名为 `https://diplay.invalid`，不会访问原项目的更新服务。

车机通过 `POST /api/v2/apps/diplay/android/{channel}/check` 检查更新。通道为 stable、beta 或 alpha。客户端按 versionCode 比较版本，切换通道后清除原通道缓存。下载前再次查询发布状态，校验 SHA-256 后由用户启动安装。未部署检查接口时不会回退到无安全检查的旧清单。

本次迁移包含车机应用和 OTA 站点，未引入桌面安装助手、原车应用替换包或研发探针项目。

## 实车验收

在车辆停稳时验证冷启动和休眠恢复、有线断开重连、无线蓝牙配对及热点切换。再逐项验证方向盘短按和长按、通话回声与音源恢复、HUD 导航退出、日夜切换。用受控发布通道验证同签名升级、校验失败、取消安装和跨通道缓存清理。模拟器和主机测试无法证明原车固件行为。
