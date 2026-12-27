# 飞牛音乐 · 极氪车机

面向极氪 007 GT 的独立 Android 横屏客户端。连接自己的飞牛音乐服务，使用 Android 系统播放器解码。项目未打包官方飞牛播放器、Apple Music 或第三方音源，未获得飞牛或极氪官方认证。

**[下载 v1.0.2 签名 APK](https://github.com/Cvencent/fnmusic-zeekr-car/releases/download/v1.0.2/FnmusicZeekrCar-v1.0.2-release.apk)** · [安装与驻车验收](docs/INSTALL_ZEEKR.md) · [版本记录](docs/RELEASE_NOTES_v1.0.2.md)

请勿安装 v1.0.1。旧版在 Android 15 上会启动闪退。v1.0.2 修复了封面组件和广播接收器的启动问题。

## 使用前确认

- 运行要求为 Android 8.0 及以上。应用本身无需 ADB 或 root。若车机只允许通过 ZEELoad 安装，可按[ZEELoad 免 ADB 安装教程](docs/INSTALL_ZEEKR.md)操作：车机侧无需开发者选项、USB 调试或装证书，但是否成功取决于当前固件是否仍满足 ZEELoad 的前提，尚未在 007 GT 实车验证。
- 离线试音无需登录。播放曲库需要车机能访问飞牛音乐服务。蜂窝网络和普通手机热点通常无法直接访问家庭内网。客户端不提供 FN Connect 自动中继。
- 仅在驻车时安装、登录和调试。不要将 NAS 管理面暴露到公网。请使用有相应权限的音乐账号以及自己有权播放的曲目。

## 已验证到哪一步

| 环节 | 证据和边界 |
| --- | --- |
| Android 播放 | Android 15 模拟器验证安装、启动、离线试音、播放进度、队列、上下曲、暂停与恢复。未验证车内扬声器。 |
| 飞牛音乐 | 真实家庭 NAS 验证登录、会话恢复、曲库、收藏、最近播放、歌单列表和本地曲目解码。接口兼容性与服务版本相关。 |
| 语音点播 | 通过标准 Android 请求传入歌名和歌手，或传入整句中文，核对实际曲目 ID 和播放进度。请求没有匹配时保留当前选择。 |
| 车机接口 | 本地模拟媒体服务验证音源注册、歌词查询、语音请求与结果回传。模拟环境不能验证极氪授权和 EVA 路由。 |
| 007 GT 实车 | 安装、原生音源选择、仪表、HUD、卡片、悬浮歌词、方向盘、导航打断与休眠唤醒均待验证。 |

## EVA 点播流程

车机识别语音并选择目标音源，客户端接收 Android 标准点播或车机媒体回调。客户端按歌名、歌手和专辑匹配，先检查曲库首页的最多 80 首，再查询飞牛搜索。车机专用请求在播放器启动后回传播放结果。客户端不录音，暂不支持多轮候选选择。

如果系统提供预装的语音识别入口，搜索框旁还会出现「语音点歌」。它需要手动点按，识别服务由系统提供，与 EVA 自动选择音源分开验证。

驻车时先手动播放一首歌，再点「诊断」。`OEM` 记录媒体连接和注册，`VR` 记录语音声明及指令，`SEARCH` 记录应用收到的点播和匹配情况，`PLAY` 记录播放启动。车机只返回语音声明成功时，仍需再试一次实际点播。

## 开发和测试

使用 JDK 17、Android SDK 35 和项目自带的 Gradle Wrapper。在 `android` 目录执行 `./gradlew :app:assembleDebug :app:lintDebug`，Windows 使用 `gradlew.bat`。调试包带 `.debug` 后缀，避免覆盖已安装的发行包。

发行签名只在本地配置，`android/local.properties`、私钥和测试账号不能提交。构建自有签名版本可在本地属性中设置 `release.storeFile`、`release.storePassword`、`release.keyAlias` 和 `release.keyPassword`。私钥路径以 `android` 为基准。自签版本无法覆盖本仓库的发行版。

在专用 Android 测试设备上，可通过 `-PcheckRelease :app:assembleRelease :app:assembleReleaseAndroidTest :app:lintRelease` 分别构建发行包、独立测试程序和检查报告。`PlaybackChecks` 默认执行离线检查。设置 `nas=true` 需要测试设备已有登录会话、曲库前两首为自有本地曲目。`requireLyrics=true` 要求至少一首歌具备可验证的时间轴。测试程序不随车机 APK 分发。

- [车机适配与样本分析](docs/ZEEKR_MEDIA_CENTER_PROTOCOL.md)
- [飞牛音乐接口与会话](docs/FNOS_MUSIC_API.md)
- [实车待验项与未支持功能](docs/ROADMAP.md)
- [项目许可](LICENSE)
