# 飞牛音乐服务 API 事实清单

来源：`9313135/feiniu-car-music/utils/fn-api.js`（注释中声明参照 `kuilei0926/FeiNiuMusic` 的 `api_client.dart`）、`you2me2/FeiniuCarMusic` README，以及本机 fnOS 1.2.0800 / 飞牛音乐 1.1.19 实测。均为**非官方接口**，fnOS 大版本升级后可能变动。

## 连接与鉴权

- API 前缀：`/music/api/v1`；默认 HTTP 端口 `5666`，HTTPS `5667`。
- 网关签名 `authx`（部分端点需要）：`nonce=6位数字&timestamp=毫秒时间戳&sign=MD5(salt + '_' + path + '_' + nonce + '_' + timestamp + '_' + MD5(body) + '_' + apiKey)`。
  - 本机实测：`salt=NDzZTVxnRKP8Z0jXg1VAMonaG8akvh`、`apiKey=6D5602D4-A342-4799-A0F0-BB795E7167D0`（仅适用于本机这套 fnOS，其他版本需重新提取）。
- 登录：`POST /music/api/v1/user/password-login`，body `{"username":"...","password":sha256Hex(明文),"deviceId":"..."}`，返回 `data.userToken`。
  - 服务端存储为 `bcrypt(sha256(密码))`，已用本机数据库离线核验。
  - 注意：频繁重复登录尝试可能触发官方服务进程内部前置拒绝（耗时 <20ms 返回 `120001`，不校验密码）；重启 `trim.music` 可恢复。客户端应做登录退避，不要高频重试。
  - `created_by=oauth` 的账号亦支持 NAS 网页授权登录（FeiniuCarMusic 0.3.21 已实现），建议作为首选登录方式。
- 业务鉴权：Cookie `music-token=<userToken>`；FN Connect 中继模式追加 `mode=relay`。
- FN Connect 线路探测：`POST /api/v1/fn/con`（带 authx），body `{"fnId":"..."}`，返回 `ipv4` / `publicIpv4` / `publicIpv6` / `port` / `relays`。优先内网直连，其次公网，最后中继。

## 核心端点（2026-12-27 本机 fnOS 1.1.19 / 飞牛音乐 1.1.19 实测）

| 端点 | 用途 |
|---|---|
| `GET /track/list?page=1&size=100&sort=createdAt,desc` | **全部歌曲**。`sort` 参数必填，省略时返回空列表（实测踩坑） |
| `GET /favorite-track/list?page=1&size=100&sort=createdAt,desc` | 我的收藏 |
| `GET /play-history/list?page=1&size=100` | 最近播放 |
| `GET /playlist/list?page=1&size=100` | 歌单列表；`GET /playlist/detail?guid=<guid>` 详情 |
| `GET /album/list?page=1&size=100` | 专辑列表；`GET /album/detail?guid=<guid>` 详情 |
| `GET /search/track?q=<关键词>&page=1&size=100` | 搜索歌曲/歌手/专辑；`q` 不能为空串 |
| `GET /track/stream?guid=<guid>` | 音频流，需 Cookie；实测返回 `200 OK`、`accept-ranges: bytes`、如 `audio/mp4` 或 `audio/flac` |
| `GET /static/cover?coverId=<id>&size=320` | 封面图，需 Cookie，实测 `image/jpeg`（带认证 Cookie 的 URL 无法直接交给车机原生播放器，需本地缓存后提供 ContentProvider URI） |
| `GET /lyric/list?trackGUID=<guid>` | LRC 歌词，返回 `{list:[{guid,content,isLRC,offset}], preferred}`；参数名严格区分大小写 `trackGUID` |
| `GET /shared-library/list` | 共享曲库列表（含 `guid`，如本机 `/vol5/1000/music` 对应 `a35fa1a510b14e11a750cb06671d6fe5`） |
| `POST /shared-library/scan` | 触发官方曲库扫描，body `{"guid":"..."}` 或 `{}`，需要有效登录态 |
| `GET /sys/config` | 系统配置（含 `allowPasswordLogin`） |
| `GET /search/sources`、`POST /search/lyrics` | 由 `FnMusicEnhance`（端口 38200）提供的增强搜索/逐字歌词 |

### 曲目 JSON 字段（实测样例）

`/search/track` 与 `/track/list` 返回结构略有差异，客户端解析需兼容：
`guid`、`title` / `name`、`artist`、`artists[].name`、`album.name`、`albumName`、`coverId`、`coverUrl`、`duration`（毫秒）、`audioSpec.format`、`size`、`isFavorite`、`hasLyric`。

前端完整路径清单由官方 Web 包 `5e884898da28047151d0e56f8dc62927-BwvE3acT.js` 提取并交叉验证。

## 车机适配要点（来自开源车机客户端实测经验）

1. **封面必须本地化**：带 Cookie 的封面 URL 车机系统媒体中心无法直接加载；下载并缓存到应用私有目录，通过 `OemArtworkProvider` 或 `MediaMetadata.MEDIA_KEY_ALBUM_ART` 的本地 URI 提供给媒体中心。
2. **音频格式兼容**：`FeiniuCarMusic` 实现了 NAS 端 MP3 / FLAC 转码与渐进式播放（Android 6+ `MediaDataSource`）；007 GT 的 8295 解码能力较强，但仍建议保留「原始音质 / NAS 转码 MP3」两档以兜底。
3. **导航音频焦点**：车机导航播报时会触发音频焦点变化，须处理短暂独占（暂停后恢复）与允许混音（降低音量）两种模式。
4. **缓存与断流**：`Range` 续传、按歌曲隔离缓存、切歌时清理旧连接，避免车机弱网下卡死。
5. **歌词**：`/lyric/list` 的 LRC 需解析为时间轴；若配合 `FnMusicEnhance` 可获取 QQ/酷狗/汽水逐字歌词。
