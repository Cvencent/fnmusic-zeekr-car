# 飞牛音乐 · 极氪车机适配

以**官方飞牛音乐 APK 为底座**的极氪 007 GT 车机适配工程。保留官方完整界面、FnID 登录、FN Connect 与官方播放内核，仅注入车机媒体中心桥接层，接入方式参照 Apple Music 改版 APK 的原生适配思路。

**[v2.0.0 官方底座版说明](docs/RELEASE_NOTES_v2.0.0.md)** · [ZEELoad 安装与驻车验收](docs/INSTALL_ZEEKR.md) · [车机接入技术分析](docs/ZEEKR_MEDIA_CENTER_PROTOCOL.md)

## 两个版本

| 版本 | 底座 | 界面与登录 | 安装前提 |
| --- | --- | --- | --- |
| **v2.0.0（推荐）** | 官方 `com.trim.music` 1.1.3 | 官方 Flutter 完整界面 + 官方 FnID 登录 | 签名与官方不同，需先卸载官方飞牛音乐 |
| v1.0.2（备选） | 独立 Java 客户端 `com.cvencent.fnmusic.zeekr.car` | 简化界面 + 自建 NAS 会话登录 | 独立包名，可与官方版共存 |

v2.0.0 的成品 APK 由本地官方安装包构建，不随公开仓库分发；适配源码与重建脚本见 `oem-bridge/`。请勿安装 v1.0.1（已知启动闪退）。

## 适配层做了什么

- 在 `com.trim.music.App.onCreate` 与 `com.ryanheise.audioservice.AudioService.onCreate` 注入入口，不改 Flutter 代码、不动官方 `libapp.so` 和 `assets/flutter_assets`。
- 通过反射取得官方 `MediaSessionCompat`，把官方播放元数据、播放状态和传输控制桥接到极氪媒体中心（`CarMediaLink`）。
- 声明 `ZeekrMediaClientSupport` 与语音语义能力，转发车机语音点播到官方 `onPlayFromSearch`；封面经私有 FileProvider 授权给车机读取。
- 车机媒体服务不可用时自动降级为标准安卓播放，官方应用本身不受影响。

## 已验证到哪一步

- Android 15 模拟器：官方底座版安装、启动、隐私协议与 FnID 登录页正常，桥接层成功绑定官方 `MediaSession`，无崩溃。
- v1.0.2 独立客户端：真实 NAS 登录、曲库、封面、定时歌词、语音点播、模拟车机注册与回执通过（详见 `docs/RELEASE_NOTES_v1.0.2.md`）。
- 007 GT 实车：ZEELoad 安装、原生音源注册、仪表/HUD/悬浮歌词、方向盘、EVA 分发均待验证。

## 重建 v2.0.0

需要使用用户本地合法持有的官方 `com.trim.music` 1.1.3 APK，以及 Android SDK 35、JDK 17、apktool 2.9.3，`android/local.properties` 中配置签名密钥：

```bash
export ANDROID_HOME=/path/to/AndroidSdk
export APKTOOL_JAR=/path/to/apktool.jar
python oem-bridge/build.py --apk /path/to/official.apk --out /path/to/output.apk
```

脚本只编译 `oem-bridge/src` 下的适配层为 `classes3.dex`，并修改原包的 Application、AudioService 与 Manifest，不动 Flutter 资源与原生库。

## 开发 v1.0.2 独立客户端

在 `android` 目录执行 `./gradlew :app:assembleDebug :app:lintDebug`，Windows 使用 `gradlew.bat`；发行版测试可通过 `-PcheckRelease` 构建独立 AndroidTest 包。发行签名只在本机配置，私钥和测试凭据不提交。

- [飞牛音乐接口与会话](docs/FNOS_MUSIC_API.md)
- [实车待验项与未支持功能](docs/ROADMAP.md)
- [项目许可](LICENSE)
