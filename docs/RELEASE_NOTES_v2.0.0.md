# v2.0.0 · 官方飞牛音乐底座车机适配版

这是按「以官方播放器为底座」重做的版本，替代 v1.0.2 的独立简易客户端。

## 与原版的关系

基于用户提供的官方 `com.trim.music` 1.1.3（83,182,459 字节）进行最小侵入式适配：

- 原样保留：Flutter 界面、官方 FnID 登录、FN Connect、官方 ijkplayer 播放内核、专辑封面、同步歌词、歌单、收藏、搜索等全部官方功能。
- 逐字节核对一致：`lib/arm64-v8a/libapp.so`、`lib/arm64-v8a/libflutter.so`、`assets/flutter_assets/AssetManifest.bin`。
- 仅改动：
  - `com.trim.music.App.onCreate` 增加一行适配入口调用；
  - `com.ryanheise.audioservice.AudioService.onCreate` 在官方 `MediaSessionCompat` 创建后增加一行桥接调用；
  - `AndroidManifest.xml` 增加 `ZeekrMediaClientSupport` 声明与私有封面 FileProvider；
  - 新增 `classes3.dex`（车机适配层）、`res/xml/zeekr_media_config.xml`、`res/xml/oem_artwork_paths.xml`。

## 安装文件

| 项目 | 内容 |
| --- | --- |
| 文件 | `FnmusicZeekrCar-v2.0.0-official-oem.apk` |
| 大小 | 83,914,776 字节（约 80.0 MiB） |
| 文件 SHA-256 | `d56e1af033e9489b843bef1f9c4b2bf85d79be66872a32cbcdeedc06b6964121` |
| 包名与版本 | `com.trim.music` · 1.1.3 (113016) · Android 7.0 及以上 |
| 签名证书 SHA-256 | `f0bcfff76ea3d105119398de634d1dadbb82aa920931038d77fb1d1c1e608773` |

**与官方签名不同，不能直接覆盖官方版。** 安装前必须先卸载设备上的官方飞牛音乐；卸载只清除本机登录态和缓存，不影响 NAS 上的曲库与账号，重新安装后可用 FnID 登录。

本包不随公开仓库分发，仅由本地官方 APK 构建后单独交付。适配源码和重建脚本位于 `oem-bridge/`。

## 已验证

- Android 15 模拟器安装、冷启动约 1.9 秒，无崩溃；官方隐私协议页与「请输入 IP 地址、域名或 FN ID」登录页完整显示。
- `FnZeekrOem` 日志确认 `attach pkg=com.trim.music`、`bound official MediaSession`，模拟器无极氪媒体服务时正确降级为「标准安卓播放」。
- Manifest 含 `ZeekrMediaClientSupport` 与私有封面授权 FileProvider；v2 签名校验通过。
- 官方核心 Flutter 与原生库文件与用户提供的官方 APK 逐字节一致。

## 实车待验

- ZEELoad 注入大包（约 80 MiB）与无 ADB 安装；
- 车机音源注册、仪表/HUD/悬浮卡片、方向盘控制、封面授权读取；
- EVA 点播是否由官方 `onPlayFromSearch` 处理；
- 车机原生悬浮歌词（官方应用内歌词完整，车机原生歌词接口目前返回空，需后续对接官方会话凭证）；
- 车辆网络访问 NAS 与 FN Connect 中继。

## 兼容与回退

若官方 App 发布新版，可用 `oem-bridge/build.py --apk <新版官方APK> --out <输出>` 重新生成适配版。若车机不接受本包，仍可回退到 v1.0.2 独立客户端（`release/FnmusicZeekrCar-v1.0.2-release.apk`），它使用独立包名，可与官方飞牛音乐共存，但界面为简化实现。
