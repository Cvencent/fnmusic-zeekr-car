# fnmusic-zeekr-car

**飞牛音乐 · 极氪车机原生桥接客户端（开源、干净room实现）**

面向极氪 007 GT / 8295 车机（ZEEKR OS / Zeekr AI OS）的第三方飞牛音乐客户端。目标不是复刻官方闭源 APK，而是**按 `applemusic-r29-listfix` 已验证的「极氪媒体中心声明式接入协议」从零实现一个开放源码的客户端**：让车机媒体中心把它识别为原生音乐源，从而获得仪表盘/HUD 显示、方向盘按键、Eva 语音搜索、封面与悬浮歌词能力，且不依赖 ADB、不依赖 root。

## 为什么这个方案成立

对 `ZeePlay-8295-0.2.42.apk` 与 `applemusic-r29-listfix-1616.apk` 的二进制解析表明，二者均由**同一签名证书** (`5be66ee16a99edb87f68b9bcce39461d`) 重打包，并注入了同一个握手标记：

```xml
<meta-data android:name="ZeekrMediaClientSupport" android:resource="@xml/..." />
```

该 XML 资源遵循统一 `<media-config>` 结构，声明播放服务、悬浮音源能力与语音语义能力。**极氪媒体中心通过遍历该标记发现第三方音乐客户端**，这是「Apple Music 完美整体桥接进车机」的核心机制，而非某种私有破解。完整证据见 [docs/ZEEKR_MEDIA_CENTER_PROTOCOL.md](docs/ZEEKR_MEDIA_CENTER_PROTOCOL.md)。

## 三层架构

```
┌───────────────────────────────────────────────────────────┐
│  极氪车机系统  com.zeekr.mediacenter / 仪表盘 / HUD / Eva  │
└───────────────▲──────────────────────────┬────────────────┘
                │ ZeekrMediaClientSupport  │ MediaButton / MEDIA_PLAY_FROM_SEARCH
                │ + <media-config>         │ + OemArtworkProvider
┌───────────────┴──────────────────────────▼────────────────┐
│  本应用：ZeekrBridge 层                                    │
│  · MediaBrowserServiceCompat / Media3 MediaSessionService  │
│  · VrSemanticsCapability 语义解析（语音搜歌/点播）          │
│  · OemArtworkProvider 封面 Provider                        │
│  · 悬浮歌词（InFloatingSource 或应用内悬浮层）              │
└──────────────────────────▲────────────────────────────────┘
                           │ /music/api/v1/*
┌──────────────────────────┴────────────────────────────────┐
│  飞牛 NAS：fnOS 音乐服务（内网 / FN Connect / 中继）        │
│  · password-login（SHA-256）或 NAS 网页 OAuth 授权          │
│  · music-token Cookie 鉴权；/track/stream、/static/cover    │
│  · /lyric/list（LRC + 逐字）                               │
└───────────────────────────────────────────────────────────┘
```

## 功能目标与验证状态

| 能力 | 实现路径 | 状态 |
|---|---|---|
| 接入飞牛曲库 / 歌单 / 收藏 / 搜索 | `/music/api/v1/*`，`music-token` Cookie；SHA-256 登录 + 8 秒退避 | **已实现**（本机 NAS 实测通过） |
| 仪表盘 / HUD 显示歌名、歌手、封面 | `ZeekrMediaClientSupport` + 标准 `MediaSession` 元数据 + `OemArtworkProvider` | **已实现**，待实车验证 |
| 方向盘物理按键切歌 / 播放暂停 | `MEDIA_BUTTON` + `MediaSession` 回调 + 音频焦点处理 | **已实现**，待实车验证 |
| Eva 语音搜歌 / 点播 / 控制 | `<VrSemanticsCapability>` 25 项 + `onPlayFromSearch` / `onCustomAction` | **已实现**，待实车验证 |
| 歌词与悬浮歌词 | `InFloatingSource=true` + LRC 时间轴 + 应用内歌词显示 | **已实现**，待实车验证 |
| 实车握手探针 | `onGetRoot` / `onLoadChildren` / `onMediaButtonEvent` / `OemArtworkProvider` 全量事件日志，含调用方包名 | **已实现** |
| 安装到车机 | ZEELoad 侧载（无需 ADB），见 [docs/INSTALL_ZEEKR.md](docs/INSTALL_ZEEKR.md) | **方案已就绪** |

> 完整 APK 见 [Releases](../../releases)；安装与实车验收清单见 [docs/INSTALL_ZEEKR.md](docs/INSTALL_ZEEKR.md)。

> **诚实边界**：声明式协议本身已从两个真实样本 APK 中提取并确认；但「极氪媒体中心是否对任意声明该标记的应用开放」以及 007 GT 上 Zeekr AI OS 7 的具体行为，**必须在实车上装一个最小验证 APK 才能确认**，本项目不能提前承诺仪表盘一定显示。

## 目录结构

```
fnmusic-zeekr-car/
├── README.md
├── LICENSE                       # MIT
├── docs/
│   ├── INSTALL_ZEEKR.md                 # ZEELoad 侧载安装 + 实车验收清单
│   ├── ZEEKR_MEDIA_CENTER_PROTOCOL.md   # 从样本 APK 提取的握手协议（含证据）
│   ├── FNOS_MUSIC_API.md                # 飞牛音乐 API 与鉴权事实清单（含本机实测）
│   ├── RELEASE_NOTES_v1.0.1.md          # 首个可安装版本说明
│   └── ROADMAP.md                       # 分阶段实施计划
├── release/
│   └── FnmusicZeekrCar-v1.0.1-release.apk
└── android/
    ├── gradlew / gradlew.bat
    └── app/src/main/
        ├── AndroidManifest.xml
        ├── java/com/cvencent/fnmusic/zeekr/car/
        │   ├── config/ConnectionConfig.java
        │   ├── fnos/{FnApi,Track,LrcParser}.java
        │   ├── media/{ArtworkCache,OemArtworkProvider}.java
        │   ├── playback/ZeekrPlaybackService.java
        │   └── ui/{MainActivity,EventLog}.java
        └── res/xml/
            ├── zeekr_media_config.xml   # <media-config> 握手配置
            └── zeekr_artwork_paths.xml  # 封面缓存 FileProvider 路径
```

## 参考项目（仅作接口与架构参考，不直接复制代码）

- [you2me2/FeiniuCarMusic](https://github.com/you2me2/FeiniuCarMusic) — Android 4.0+ 横屏车机飞牛客户端，`MediaSession` + `RemoteControlClient` 双通道、NAS 网页 OAuth 登录、导航音频焦点、NAS 转码
- [kuilei0926/FeiNiuMusic](https://github.com/kuilei0926/FeiNiuMusic) — Flutter 飞牛客户端，FN Connect 多链路探测、AVRCP 车载蓝牙歌词
- [9313135/feiniu-car-music](https://github.com/9313135/feiniu-car-music) — uni-app 车机客户端，`utils/fn-api.js` 清晰列出 `/music/api/v1` 端点与 authx 签名机制
- [iheeleme/ZeePlay](https://github.com/iheeleme/ZeePlay) — DiPlay fork，CarPlay 车机适配参考
- [halftan/AMBridge](https://github.com/halftan/AMBridge) — AM++ 极氪侧相关研究

上述仓库**均未附带开源许可证**，因此本项目采取干净室实现（clean-room）：只使用公开的接口事实与设计思路，不复制其源码。

## 合规与风险

- 本项目为个人自有车辆与自有 NAS 场景下的互操作研究，不是飞牛或极氪官方产品。
- ZEELoad 作者标注为 Research Preview、仅限私下研究，请勿公开分发其工具；OTA 更新信任库后侧载可能失效。
- 侧载第三方车机应用存在质保争议；音乐内容版权归各自权利人，仅供个人使用，请勿对外分发。
- 切勿将 NAS 管理面或车机调试接口暴露到公网；凭据仅存储在本机加密存储中。

## 下一步

见 [docs/ROADMAP.md](docs/ROADMAP.md)：Phase 0 最小握手验证 APK → Phase 1 曲库与播放 → Phase 2 语音语义与悬浮歌词 → Phase 3 打包与侧载。
