# 飞牛音乐 · 极氪车机适配

v2.1.0 为极氪 007 GT 设计了横屏双栏播放器。左侧运行原有的飞牛音乐界面，用于 FN ID、账号登录、曲库检索、歌单和设置。右侧为独立的 Android 播放面板，可切换播放、歌词和队列，点击「全屏」展开，再点「分屏」回到曲库。车机连接状态可在右上角查看。登录与浏览仍沿用手机端的交互。

## 版本与兼容性

本项目为非官方个人适配。使用厂商允许的方式安装。安装前请确认包名、签名和本地数据备份。原厂应用与改版同名且签名不同，不能直接互相覆盖。不要为试用删除原厂应用或清空下载。改版安装包仅在本地构建。

[历史版本说明](docs/RELEASE_NOTES_v2.0.0.md) · [车机接入技术分析](docs/ZEEKR_MEDIA_CENTER_PROTOCOL.md)

| 版本 | 底座 | 界面与登录 | 安装前提 |
| --- | --- | --- | --- |
| **v2.1.0（横屏测试版）** | 飞牛音乐 1.1.3，改版 versionCode 113017 | 官方登录和曲库，新增横屏播放、队列、歌词 | 与本项目 v2.0.0 签名一致，实车安装待验证 |
| v2.0.0 | 官方 `com.trim.music` 1.1.3 | 保留手机界面 | 与原厂签名不同 |
| v1.0.2（备选） | 独立 Java 客户端 `com.cvencent.fnmusic.zeekr.car` | 简化界面 + 自建 NAS 会话登录 | 独立包名，可与官方版共存 |

v2.0.0 的成品 APK 由本地官方安装包构建，不随公开仓库分发；适配源码与重建脚本见 `oem-bridge/`。请勿安装 v1.0.1（已知启动闪退）。

## 适配层做了什么

- 在 `com.trim.music.App.onCreate` 与 `com.ryanheise.audioservice.AudioService.onCreate` 注入入口，不改 Flutter 代码、不动官方 `libapp.so` 和 `assets/flutter_assets`。
- 通过反射取得官方 `MediaSessionCompat`，把官方播放元数据、播放状态和传输控制桥接到极氪媒体中心（`CarMediaLink`）。
- 语音先按歌曲名和歌手匹配当前媒体队列，未命中时交给飞牛播放器的 `playFromSearch`。仅在播放状态与歌曲符合请求时返回成功。应用内「语音」依赖设备提供语音识别服务。
- 按播放器实际提供的能力显示进度、切歌和模式选择。封面在后台编码，限定系统媒体中心读取。队列是否可选取决于播放器提供的项目和控制能力。
- 支持媒体会话中的 LRC，也可在歌词为空时为当前歌曲选择带时间标签的 UTF-8 文件。选择的歌词只在当前曲目会话中使用。未读取登录令牌，无法保证所有曲目的歌词自动出现。
- 横屏有效宽度不足 650 dp 或高度不足 272 dp 时保留飞牛单栏。手机横屏可收起键盘后在左栏滑动到登录按钮。

## 已验证到哪一步

- 在 Android 15 模拟器中已核对官方宿主启动、横屏窗口、FN ID 登录入口和官方媒体会话绑定。登录页面首次绘制可能晚于右侧面板。
- 在单独的测试会话中已验证封面和进度、暂停与继续、上下曲、歌词定位与点击跳转、切换全屏和分屏、队列选曲、切歌清除旧数据。测试会话提供模拟曲目和时间轴，未验证本版真实 FN ID 认证、远程播放或官方歌词自动同步。
- v1.0.2 独立客户端：真实 NAS 登录、曲库、封面、定时歌词、语音点播、模拟车机注册与回执通过（详见 `docs/RELEASE_NOTES_v1.0.2.md`）。
- 007 GT 实车：ZEELoad 安装、原生音源注册、仪表/HUD/悬浮歌词、方向盘、EVA 分发均待验证。

## 重建 v2.1.0

需要使用用户本地合法持有的官方 `com.trim.music` 1.1.3 APK，以及 Android SDK 35、JDK 17、apktool 2.9.3，`android/local.properties` 中配置签名密钥：

```bash
export ANDROID_HOME=/path/to/AndroidSdk
export APKTOOL_JAR=/path/to/apktool.jar
python oem-bridge/build.py --apk /path/to/official.apk --out /path/to/output.apk
```

构建程序仅适用于指定的原包摘要。使用 Windows SDK Build Tools 35.0.0，准备 AndroidX Media 1.7.0、Core 1.13.1 的本地 AAR，可分别通过 `MEDIA_AAR` 和 `CORE_AAR` 指定。通过 `--work` 选择临时目录。脚本复用独立应用的语音匹配、曲目模型和 LRC 解析器，编译为 `classes3.dex`，修改宿主窗口方向、首帧等待、媒体服务生命周期和清单。新增背景插画位于 `assets/zeekr-road.png`，保留原 Flutter 资源和原生库。

附加 `--checks` 会另行构建 `checks.apk`，仅供已完成首次引导且未登录的空白模拟器使用。测试通过独立媒体会话提供示例数据，截图留在测试设备上。请勿在个人设备上运行此测试。

## 开发 v1.0.2 独立客户端

在 `android` 目录执行 `./gradlew :app:assembleDebug :app:lintDebug`，Windows 使用 `gradlew.bat`；发行版测试可通过 `-PcheckRelease` 构建独立 AndroidTest 包。发行签名只在本机配置，私钥和测试凭据不提交。

- [飞牛音乐接口与会话](docs/FNOS_MUSIC_API.md)
- [实车待验项与未支持功能](docs/ROADMAP.md)
- [项目许可](LICENSE)
