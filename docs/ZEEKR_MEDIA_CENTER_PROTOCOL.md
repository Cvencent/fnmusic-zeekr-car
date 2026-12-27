# 极氪媒体接入记录

## 实际运行路径

对提供的 Apple Music r29、版本号 1616 安装包做静态检查。样本 SHA-256 为 `1e7c94d0f2d25d740c46b619801e30818ee9fc49b9fabed930a090037613ffb4`。未安装该样本，未把其代码、密钥或资源打入飞牛客户端。没有同版本未修改原包，无法给出完整修改清单。

| 样本中的调用点 | 可确认的功能 | 飞牛 v1.0.2 对应路径 |
|---|---|---|
| `MediaPlaybackService.onCreate / onDestroy` 调用 `OemMediaAdapter.attach / detach` | 播放服务生命周期接入适配器 | `ZeekrPlaybackService` 启停 `CarMediaLink` |
| `OemMediaAdapter.bind / register / publishState` | 主动连接媒体服务，提交音源注册并上报信息和进度 | 只向系统内置且允许连接的媒体服务提交本包身份。未收到凭据、服务回调及音源登记结果前不报成功 |
| `OemMediaAdapter$PlaybackInfo.call` 访问 `NativeLyricsBridge.getLyricContent / getTranslatedLyrics` | 车机查询播放信息时可读取歌词 | 提供曲目、进度、限时授权封面和原始 LRC。未做译文和逐字歌词 |
| `MainActivity` 调用 `handleSearchIntent` | 安卓标准语音点播入口 | `MEDIA_PLAY_FROM_SEARCH` 和 `onPlayFromSearch` |
| `registerVrChannel`、`VrCallback`、`NativeOemSearch`、`NativeVrResult` | 声明语义，处理车机指令、候选和回执 | 申请基础控制和歌曲搜索。主屏直接点播以播放器开始为确认点。多轮选歌没有实现 |
| `NativeOemQueue`、`NativeNetworkResume`、`OemRecoveryReceiver` | 队列、网络和服务恢复逻辑 | 安卓播放队列以及正常重连。未实现车厂完整队列界面和跨重启恢复 |
| `CarUiScale`、`CarLyricsMotionArtwork`、`PlayerGlass` 等 | 布局、动效和触控相关适配 | 自研横屏界面，未搬用原应用界面 |

样本的 `icu.itdog.amcompat` 包在第 5、6、7 个 DEX 中分别有 1、1、266 条类定义，包含内部类与编译器生成类。数量不代表功能数。第 2 个 DEX 的播放服务和界面存在实际调用点。注册与语音声明参数中出现其他音乐应用的标识，原因和车机是否依赖该标识都未证实。本项目只使用自身包名，拒绝后保留标准安卓播放。

## 语音如何走到歌曲

1. EVA 需要先识别请求，选择目标音源，并把指令发到本应用。决定权在车机。安卓标准点播与厂商语音回调是两个入口，任一入口有请求都可工作。
2. 显式传入的歌名、歌手、专辑优先使用。只有整句时，客户端识别常见中文点播句式。客户端不直接录音。若系统提供可用的预装语音识别入口，搜索框旁会显示「语音点歌」。用户点击后由系统识别，应用只接收识别结果。这个入口可单独测试，不证明 EVA 已选择飞牛。
3. 先匹配首批本地曲目，再查询飞牛搜索。显式歌手不匹配时跳过。直接点播返回匹配队列，未匹配时保留当前选择。无多轮候选选歌界面。
4. 车机查询播放信息时可取封面和歌词。车机是否显示歌词、能否在仪表或 HUD 上显示，取决于固件。本应用没有悬浮窗权限。

## 实车证据如何判读

- `APP` 是自身连接。`BROWSER` 只说明其他客户端尝试浏览目录。两者均不能证明原生音源已注册。
- `OEM` 分别记录服务发现、音源申请、注册结果与信息接收。注册成功仍需在音源列表中亲自核对。拒绝或无响应可能是服务版本、权限、系统策略或时序差异。
- `VR` 声明返回成功只说明请求被受理。实际接到语音、匹配曲目、播放器启动和车机播报结果应分别核对。
- `ART` 记录外部封面读取。`OEM` 的歌词查询表示有读取请求，屏幕显示要另行确认。

## 可核对的公开资料

[ZeePlay 媒体源接入说明](https://github.com/iheeleme/ZeePlay/blob/b2e06d4e7ee28daaced2598218292de3c148f296/docs/ZEEKR-MEDIA-SOURCE.md) 描述了公开可观察的互操作行为及实车限制。该项目为 GPL-3.0，本项目采用独立的 Java 实现，不打包该项目或 Apple Music 的程序。极氪官方开发者入口见 <https://developer.zeekrlife.com/>。未获得针对具体车型与固件的官方适配认证。
