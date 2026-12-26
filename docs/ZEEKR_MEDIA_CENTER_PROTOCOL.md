# 极氪媒体中心接入协议（从样本 APK 提取）

## 证据来源

解析对象（用户本地文件，2026-12-27）：

| 文件 | 包名 | 版本 | 签名证书 SHA-256 前 32 位 |
|---|---|---|---|
| `ZeePlay-8295-0.2.42.apk` | `com.shihab.diplay.hudtest` | `0.2.42-zeekr-test` (vcode 61) | `5be66ee16a99edb87f68b9bcce39461d` |
| `applemusic-r29-listfix-1616.apk` | `com.apple.android.music` | `7.0.0` (vcode 1616) | `5be66ee16a99edb87f68b9bcce39461d` |

**同一签名证书 + 同一个注入标记**，证实二者来自同一套重打包工具链。

---

## 1. 握手标记（已确认，事实）

两个 APK 的 `AndroidManifest.xml` 中均存在：

```xml
<meta-data
    android:name="ZeekrMediaClientSupport"
    android:resource="@xml/..." />
```

ZeePlay 指向 `res/xml/zeekr_media_config.xml`；Apple Music 指向 `res/xml/am_oem_media_support.xml`。

### ZeePlay：`res/xml/zeekr_media_config.xml`

```xml
<media-config>
  <service>com.shilapi.xcertplay.ZeekrMediaIntentService</service>
  <InFloatingSource>true</InFloatingSource>
</media-config>
```

### Apple Music：`res/xml/am_oem_media_support.xml`

```xml
<media-config>
  <service>com.apple.android.music.player.MediaPlaybackService</service>
  <InFloatingSource>true</InFloatingSource>
  <VrSemanticsCapability>CONTROL_PLAY,CONTROL_PAUSE,CONTROL_NEXT,CONTROL_PREVIOUS,CONTROL_APP_EXIT,CONTROL_COLLECT,CONTROL_CANCEL_COLLECT,CONTROL_MODE,QUERY_SONG,QUERY_ARTIST,MUSIC_REPLAY,MUSIC_FAST_FORWARD,MUSIC_FAST_REWIND,MUSIC_SET_PROGRESS,MUSIC_PLAY,MUSIC_SEARCH_SONG,MUSIC_SEARCH_ARTIST,MUSIC_SEARCH_ARTIST_SONG,MUSIC_SEARCH_ALBUM,MUSIC_SEARCH_ARTIST_ALBUM,MUSIC_PLAY_COLLECT,MUSIC_PLAY_DOWNLOAD,MUSIC_PLAY_HISTORY,MUSIC_SEARCH,MUSIC_PLAY_SEARCH</VrSemanticsCapability>
</media-config>
```

**字段解释（基于命名与配套组件推断，标注为推演）**：
- `<service>`：媒体中心要绑定的播放服务类名。Apple Music 对应的是一个 `exported=true` 的服务，声明 `android.media.browse.MediaBrowserService`、`androidx.media3.session.MediaSessionService`、`android.intent.action.MEDIA_BUTTON`；ZeePlay 对应的是 `android.intent.acton.send.mediacenter`（注意原样本拼写为 `acton`）的导出服务。
- `<InFloatingSource>true</InFloatingSource>`：声明该音源支持「悬浮音源」形态（推演：车机侧悬浮播放器/歌词卡片）。
- `<VrSemanticsCapability>`：向 Eva 语音声明支持的 25 项语义动作，涵盖播放控制、收藏、模式、查询、搜索与按历史/下载/收藏播放。

---

## 2. Manifest 组件与权限（已确认，事实）

### Apple Music 样本注入的组件

| 类型 | 名称 | 关键属性 |
|---|---|---|
| `<service>` | `com.apple.android.music.player.MediaPlaybackService` | `exported=true`, `foregroundServiceType=mediaPlayback`, intent-filter: `MediaBrowserService` / `Media3 MediaSessionService` / `MEDIA_BUTTON` |
| `<activity>` | `icu.itdog.amcompat.CarScaleActivity` | `exported=false`（车机横屏缩放适配） |
| `<receiver>` | `icu.itdog.amcompat.OemRecoveryReceiver` | action `icu.itdog.amcompat.action.OEM_RECOVER` |
| `<provider>` | `icu.itdog.amcompat.OemArtworkProvider` | `exported=true`, authority `com.apple.android.music.oem.artwork` |
| `<meta-data>` | `com.google.android.gms.car.application` | Android Auto 声明 |
| `<queries>` | `com.zeekr.mediacenter` | 可见性声明 |

Apple Music 样本共 28 项权限，**没有** `SYSTEM_ALERT_WINDOW`； dex 中出现 `icu.itdog.amcompat.CarLyricsMotionArtwork`、`Side-by-Side Lyrics in Split View`、`handleSearchIntent`、`SEARCH_HANDLED`、`android.media.action.MEDIA_PLAY_FROM_SEARCH`。

> **重要修正**：悬浮歌词在该方案中并非应用自己申请桌面悬浮窗权限实现，而是由车机媒体中心/AM++ 车机层按 `InFloatingSource=true` 与封面/歌词 Provider 渲染。因此**不需要 ADB 授予 `SYSTEM_ALERT_WINDOW`**。

### ZeePlay 样本注入的组件

| 类型 | 名称 | 关键属性 |
|---|---|---|
| `<service>` | `com.shilapi.xcertplay.media.ZeekrMediaCentreService` | `foregroundServiceType=mediaPlayback` |
| `<service>` | `com.shilapi.xcertplay.ZeekrMediaIntentService` | `exported=true`, action `android.intent.acton.send.mediacenter` |
| `<provider>` | `com.shilapi.xcertplay.ZeekrArtworkProvider` | authority `com.shihab.diplay.hudtest.zeekr-artwork`, `grantUriPermissions=true` |
| `<activity>` | `com.shilapi.xcertplay.AdbClusterActivity` | `allowEmbedded=true`, `taskAffinity=...cluster`（仪表盘嵌入） |
| `<queries>` | `com.zeekr.mediacenter`、`com.zeekr.sdk.mediacenter`、`com.zeekr.coreservice`、action `ecarx.xsf.ZEEKR_MEDIA_CENTER_SERVICE` | 可见性声明 |
| `<service>` | `androidx.car.app.CarAppMetadataHolderService` | `CAR_HARDWARE_MANAGER=ProjectedCarHardwareManager` |

ZeePlay 有 `SYSTEM_ALERT_WINDOW` 权限（用于 CarPlay/投屏悬浮层），39 项权限含 6 项 `android.car.permission.*`。

---

## 3. AIDL 接口清单（已确认存在，方法签名未取得）

两个样本 dex 中出现的极氪/亿咖通接口名：

```
com.zeekr.mediacenter.ITokenCallBack
com.zeekr.sdk.base.internal.IZeekrCoreService
com.zeekr.sdk.base.internal.IZeekrSupportService
com.zeekr.sdk.base.internal.IZeekrPlatformCallback
com.zeekr.sdk.mediacenter.IMediaCenterSvc
com.zeekr.sdk.mediacenter.IMediaCenterSvcCallBack
com.zeekr.sdk.mediacenter.IMediaCenterCallback
com.zeekr.sdk.mediacenter.IMediaPartClientSvcCallBack
com.zeekr.sdk.mediacenter.IMusicPlaybackInfo
com.zeekr.sdk.mediacenter.IRegisterCallBack
com.zeekr.sdk.mediacenter.IZeekrMusicClient
com.zeekr.sdk.mediacenter.mediapart.IMediaPartClientApiSvc
com.zeekr.sdk.mediacenter.staterecover.IStateRecoverApiSvc
com.ecarx.eas.xsf.mediacenter.IExCallback
```

**工程判断**：这些 AIDL 名称集中在 dex 字符串表中，但**无法从本轮样本直接推出方法签名与事务号**。好消息是声明式主路径（`<media-config>` + 标准 MediaSession + OemArtworkProvider + `VrSemanticsCapability`）并不要求我们自行实现这些 AIDL；AIDL 属于 Phase 2 的深度增强，届时可从极氪 SDK 或样本 dex 反编译获得准确接口定义，**禁止凭空编造方法签名**。

---

## 4. 待实车验证的关键假设

1. `com.zeekr.mediacenter` 是否对任意声明 `ZeekrMediaClientSupport` 的第三方包名开放，还是存在包名/签名白名单。
2. `<service>` 指向的播放服务是否必须继承特定基类，还是只需标准 `MediaBrowserServiceCompat` / `Media3 MediaSessionService`。
3. `<VrSemanticsCapability>` 触发的语音搜索最终以何种 Intent/Extra 下发（`MEDIA_PLAY_FROM_SEARCH` + `android.intent.extra.user_query` 已被样本 dex 引用，但仍需实车抓日志确认）。
4. 悬浮歌词由车机媒体中心渲染还是需要应用提供特定歌词 Provider 接口。

> Phase 0 的目标就是用最小 APK 逐条验证上述 4 点，而不是一次性把完整播放器写完再发现握手不成立。
