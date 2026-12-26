# v1.0.1 — 首个可安装车机桥接版本

## 交付内容

- **FnmusicZeekrCar-v1.0.1-release.apk**：固定签名正式包，可直接安装到极氪 007 GT / 8295 车机（ZEELoad 侧载，无需 ADB）。
- **完整源码**：Android 原生 Java 实现，MIT 许可，干净室实现。

## 已实现

1. **极氪媒体中心声明式握手**：与 Apple Music 样本一致的 `ZeekrMediaClientSupport` + `<media-config>`（`<service>`、`<InFloatingSource>true</InFloatingSource>`、25 项 `<VrSemanticsCapability>`）。
2. **车机原生播放服务**：`MediaBrowserServiceCompat` + `MediaSessionCompat`，目录树（全部歌曲/我的收藏/最近播放/歌单/搜索）、`MEDIA_BUTTON`、`MEDIA_PLAY_FROM_SEARCH`、`onCustomAction`、音频焦点与导航播报恢复。
3. **飞牛音乐 API 客户端**：SHA-256 密码登录 + 8 秒退避、`music-token` Cookie、401 自动重登、曲库/收藏/播放历史/歌单/搜索/歌词/封面/音频流全部实测端点。
4. **封面本地化**：`OemArtworkProvider`（FileProvider，`exported=true`）向车机媒体中心提供本地缓存封面，解决带 Cookie URL 无法直连的问题。
5. **LRC 歌词时间轴**：应用内实时滚动显示，并广播给车机侧。
6. **实车握手事件日志**：记录 `onGetRoot` 调用方包名、`onLoadChildren`、媒体按键、Eva 语音查询、封面读取等全部事件，便于实车拍照验收。

## 安装与验收

见 [INSTALL_ZEEKR.md](INSTALL_ZEEKR.md)。核心步骤：Windows 热点 → ZEELoad 透明重定向 → 车机商店点任意应用更新 → 打开应用填写 NAS 地址与账号 → 按 5 项验收清单核对事件日志。

## 已知边界

- 协议结构已从两个真实 APK 样本提取确认，但极氪媒体中心是否对任意第三方包名开放（而非签名白名单）**必须在实车上用本 APK 验证**；日志中若出现 `onGetRoot client=com.zeekr.mediacenter` 即表示握手成功。
- 飞牛 `/music/api/v1/*` 为非官方接口，fnOS 大版本升级后可能变动，所有网络调用已收敛在 `FnApi.java`。
- ZEELoad 属社区研究工具，OTA 更新信任库后可能失效；本项目不分发 ZEELoad 工具包。
