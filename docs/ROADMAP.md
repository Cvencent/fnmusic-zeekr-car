# 实施路线图

## 原则

**先证明握手，再写播放器。** 最大的不确定性是「极氪媒体中心是否接受任意声明 `ZeekrMediaClientSupport` 的第三方应用」。因此 Phase 0 只做一个几百行的最小 APK，装到车上验证握手与遥测，避免把完整播放器写完才发现系统白名单挡路。

## Phase 0：最小握手验证 APK（1–2 天）

目标产物：`zeekr-handshake-probe.apk`

- 声明 `ZeekrMediaClientSupport` + `res/xml/zeekr_media_config.xml`（`<service>` 指向内置 `ProbePlaybackService`、`<InFloatingSource>true</InFloatingSource>`、完整 `<VrSemanticsCapability>`）。
- 实现 `MediaBrowserServiceCompat` + `MediaSessionCompat`，内置 3 首本地测试音频（无需 NAS），设置完整 `MediaMetadata`（标题、歌手、专辑、本地封面 URI）。
- 实现 `OemArtworkProvider`（`exported=true`）返回本地封面。
- 在应用内显示实时事件日志：收到的 Intent / `MEDIA_BUTTON` / `MEDIA_PLAY_FROM_SEARCH` / `onPlaybackStateChange` / `onLoadChildren` / `onSearch` / `getSession` 调用方包名，便于实车拍照回传。
- 安装到 007 GT（ZEELoad 侧载或 ADB），逐条验证：
  1. 仪表盘/HUD 是否出现歌名与封面
  2. 方向盘上下曲/播放暂停是否生效
  3. Eva「播放晴天」是否触发 `MEDIA_PLAY_FROM_SEARCH` 或语义回调
  4. 悬浮音源卡片/歌词是否出现

**决策门**：若 1–4 全不成立 → 说明存在包名/签名白名单，需转向其他方案（如 CarPlay 或改由车机已有白名单应用代理）；若成立 → 进入 Phase 1。

## Phase 1：飞牛曲库与播放内核

- 登录模块：NAS 网页 OAuth 授权登录（首选）+ 密码登录（SHA-256 + 退避），FN Connect 线路探测与内网/公网/中继自动切换。
- `FnApiClient`：封装 `/music/api/v1/*`，`music-token` Cookie、authx 签名、401 自动重登。
- `MediaLibraryProvider`：`MediaBrowserServiceCompat.onLoadChildren` 暴露「最近播放 / 收藏 / 歌单 / 全部歌曲 / 搜索结果」树，供车机原生界面浏览。
- 播放引擎：ExoPlayer / Media3，支持 `Range`、NAS 转码兜底、音频焦点与导航播报处理、顺序预加载。
- 封面本地化与 `OemArtworkProvider` 缓存。

## Phase 2：语音语义与歌词

- 按 `<VrSemanticsCapability>` 的 25 项能力逐项实现 `onPlayFromSearch` / `onSearch` / `onPlayFromMediaId`，映射「播放周杰伦的晴天」「下一首」「收藏这首歌」「播放我收藏的歌」等语义。
- LRC 歌词解析（含翻译行）与 `FnMusicEnhance` 逐字歌词；车机悬浮歌词通道对接（依据 Phase 0 实测结果选择 `InFloatingSource` 渲染或应用内悬浮层）。
- 可选：AIDL 深度集成（仅当 Phase 0 显示声明式路径功能不足时，从样本 dex 或极氪 SDK 反编译准确接口定义后实施）。

## Phase 3：打包、侧载与发布

- 生成签名 APK、SHA-256 校验清单、版本化更新通道（可参照 FeiniuCarMusic 的 AList 更新模式）。
- 侧载流程文档：ZEELoad Windows 操作步骤、车机热点与网络要求、OTA 后失效重装方法。
- 仅以源码与构建说明公开，不分发 ZEELoad 工具包与第三方魔改 APK。

## 风险登记

| 风险 | 缓解 |
|---|---|
| 极氪媒体中心有白名单 | Phase 0 先验证，不投入无效开发 |
| Zeekr AI OS 7 接口与样本版本不同 | 实车日志驱动，逐项适配 |
| 非官方 fnOS API 变动 | 所有网络调用收敛在 `FnApiClient` 单文件 |
| ZEELoad 因 OTA 失效 | 保留 ADB / 其他侧载通道备选；应用签名固定以便覆盖升级 |
| 歌词/悬浮能力依赖车机私有 Provider | 依据 Phase 0 结果选择可行渲染路径 |
