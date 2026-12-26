# 极氪 007 GT 安装与实车验收方案

**适用对象**：极氪 007 GT / 8295 车机（ZEEKR OS / Zeekr AI OS）+ 自有飞牛 NAS（fnOS 音乐）
**目标**：不用 ADB、不用 root，把飞牛音乐作为原生音源接入车机，获得仪表盘/HUD 显示、方向盘按键、Eva 语音搜歌、封面与歌词。

---

## 0. 交付物概览

| 项目 | 值 |
|---|---|
| APK 文件 | `FnmusicZeekrCar-release.apk`（见本仓库 Releases 与本地 `android/app/build/outputs/apk/release/`） |
| 包名 | `com.cvencent.fnmusic.zeekr.car` |
| 版本 | `1.0.1` (versionCode 101) |
| 最低系统 | Android 8.0 (API 26) |
| 签名 | 固定自签名证书（与 debug 同签名，后续版本可直接覆盖升级） |
| 握手标记 | `ZeekrMediaClientSupport` → `@xml/zeekr_media_config` |
| 播放服务 | `com.cvencent.fnmusic.zeekr.car.playback.ZeekrPlaybackService` |
| 封面 Provider | `com.cvencent.fnmusic.zeekr.car.oem.artwork` |

APK 校验值（SHA-256）与证书指纹见本文件末尾「校验与升级」章节。

---

## 1. 前置条件

1. **车机与电脑处于同一局域网**：Windows 移动热点打开，车机连接该热点（ZEELoad 透明重定向要求同一网段）。
2. **车机能访问飞牛 NAS**：车机连热点后，确认 NAS 地址可达，例如 `http://192.168.0.217:5666`。
   - 若车机与 NAS 不在同一网段，需在车机侧使用 FN Connect 中继（应用内勾选「使用 FN Connect 中继」），或让电脑热点桥接到 NAS 所在网络。
3. **ZEELoad Windows 便携版**：你已有 `ZEELoad-Windows-x64.zip`，**整包解压到本地磁盘**（不要只拖出单个 bat）。
4. ** NAS 音乐服务正常**：飞牛音乐可登录，曲库已扫描（本机 1.1.19 实测可用）。

> 本项目**不分发** ZEELoad 工具包与任何第三方魔改 APK，仅提供自己编译的开源客户端 APK。ZEELoad 属社区研究工具（Research Preview，仅限自有车辆自用研究）。

---

## 2. 安装步骤（方案 A：ZEELoad 侧载，无需 ADB）

以下步骤严格依据你手上 `ZEELoad/README-Windows.txt` 的操作流程：

1. 将 `ZEELoad-Windows-x64.zip` **完整解压**到例如 `D:\ZEELoad\`。
2. Windows 设置 → 网络和 Internet → 移动热点 → 打开，让车机连上此热点。
3. 把 `FnmusicZeekrCar-release.apk` 放到一个便于选择的目录（例如 `D:\ZEELoad\apks\`）。
4. 双击 `ZEELoad.bat` 打开图形界面：
   - 选择 APK：`FnmusicZeekrCar-release.apk`
   - 模式选 **「透明重定向」**
   - 点「开始」，UAC 弹窗点「是」（需要管理员权限加载 WinDivert 驱动）
5. 车机打开**应用商店**，点开任意一个应用的详情页，等电脑窗口出现 `[inject-update] ... 已武装`，再点「更新 / 安装」。
6. 看到 `[replace-apk] ...` 即表示替换成功；安装完成后关闭 ZEELoad 窗口。
7. 在车机应用列表中找到 **「飞牛音乐 · 极氪车机」**，打开。

**若双击一闪而过**：先运行 `selftest.bat` 检查内置 Python / mitmproxy / WinDivert 是否完整；若车机商店无反应，点界面「诊断」与「抓包诊断」，日志在 `app\logs\`。
**若不想提权**：可改用界面中的「仅 HTTP 代理」模式，但需按提示配置车机代理。

---

## 3. 车机首次配置

1. 打开应用，左侧「NAS 连接」填写：
   - **地址**：`http://192.168.0.217:5666`（按你的实际 NAS IP 修改；不要填 `/music/api/v1` 后缀）
   - **用户名**：`vencent`（或你的飞牛音乐账号）
   - **密码**：飞牛音乐账号密码（注意与 SSH 密码点数不同，音乐密码为三个点）
   - **FN Connect 中继**：车机与 NAS 同网段时不勾选；外网场景勾选
2. 点「连接并登录」，看到「登录成功 · token 已就绪」。
3. 左侧曲库自动加载「全部歌曲」，可切换「我的收藏」「最近播放」，或在搜索框输入歌名/歌手回车搜索。
4. 点击任意歌曲播放，验证右栏歌曲信息、播放控制与歌词。

凭据仅保存在车机本地 SharedPreferences，不上传第三方。

---

## 4. 实车验收清单（最重要）

应用右栏有 **「实车握手事件日志」**，请逐项测试并拍照回传日志：

| # | 测试动作 | 期望日志 / 现象 | 判定 |
|---|---|---|---|
| 1 | 打开应用后，从车机媒体中心进入音源列表 | `[HANDSHAKE] onGetRoot client=com.zeekr.mediacenter ...` | 极氪媒体中心发现了本应用 |
| 2 | 仪表盘 / HUD 查看当前播放 | 显示歌名、歌手与封面；日志出现 `[OEM-ART] 媒体中心读取封面` | 原生元数据与封面通道成立 |
| 3 | 方向盘上下曲 / 播放暂停 | `[CTRL] onSkipToNext` / `onPause` / `[KEY] onMediaButtonEvent` | 物理按键桥接成立 |
| 4 | Eva 语音「播放晴天」 | `[EVA] onPlayFromSearch query=播放晴天 ...` 并开始播放 | 语音语义桥接成立 |
| 5 | 悬浮音源 / 歌词卡片 | 车机悬浮卡片出现或应用内歌词随时间滚动 | `InFloatingSource` 生效情况 |

**决策门**：
- 若 #1 成立 → 声明式握手成功，可继续按实测结果打磨 #2–#5。
- 若 #1 不成立（日志里始终没有 `com.zeekr.mediacenter` 调用）→ 说明极氪媒体中心存在包名/签名白名单，需要转向其他路径（如通过已白名单应用代理），而不是继续盲改播放器。

> 这是本项目**唯一不能提前承诺**的环节：协议结构已从两个真实 APK 样本中提取确认，但「媒体中心是否对任意第三方包名开放」必须在实车上用本 APK 验证。

---

## 5. 常见问题

| 现象 | 原因与处理 |
|---|---|
| 登录报 `120001` | 官方 `trim.music` 进程可能因高频登录进入前置拒绝。本客户端已内置 8 秒登录退避；如仍出现，在 NAS 上执行 `sudo appcenter-cli stop trim.music && sudo appcenter-cli start trim.music` 后重试 |
| 曲库列表为空 | 检查 NAS 地址与登录状态；确认 `/music/api/v1/track/list?page=1&size=100&sort=createdAt,desc` 返回数据（**`sort` 参数必填**） |
| 封面不显示 | 本应用通过 `OemArtworkProvider` 提供本地缓存封面；若媒体中心未读取，查看 `[OEM-ART]` 日志 |
| 播放无声 / 格式不支持 | 当前使用原生解码器，支持 MP3 / FLAC / M4A；若遇到特殊编码，可在 NAS 侧启用转码后再播放 |
| 导航播报时音乐中断 | 已处理音频焦点：`AUDIOFOCUS_LOSS_TRANSIENT` 暂停，播报结束后自动恢复 |
| OTA 后侧载失效 | 重新按第 2 节执行 ZEELoad 侧载；因签名固定，可直接覆盖安装，应用内 NAS 配置会保留 |

---

## 6. 校验与升级

### APK SHA-256

```
39f4f7cbe3d440f003887d101a371ed60c158054f689aa5cf78994c21f3ccd17
```

### 签名证书 SHA-256 指纹

```
f0bcfff76ea3d105119398de634d1dadbb82aa920931038d77fb1d1c1e608773
```

签名方案：APK Signature Scheme v2（`apksigner verify` 已通过），兼容 Android 7.0+ / 8295 车机。

### 从源码构建新版本

```bash
cd android
# Windows: gradlew.bat assembleRelease
./gradlew assembleRelease
```

签名配置文件 `android/local.properties` 与私钥 `.signing/fnmusic-zeekr.jks` **不会提交到公开仓库**，请自行备份 `.signing/` 目录；一旦私钥丢失，将无法以同签名覆盖升级。

---

## 7. 合规与风险

- 本项目为个人自有车辆与自有 NAS 的互操作研究，不是飞牛或极氪官方产品。
- 侧载第三方车机应用可能涉及质保争议；ZEELoad 因 OTA 更新信任库可能失效。
- 请勿将 NAS 管理面或车机调试接口暴露到公网；音乐版权归各自权利人，仅供个人使用。
