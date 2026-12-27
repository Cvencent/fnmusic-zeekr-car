# 飞牛音乐连接与播放

应用连接用户已部署的飞牛音乐服务，使用网页端同类接口。接口可能随服务版本变化。应用独立开发，不包含官方播放器二进制，也不提供音乐源。

## 服务地址和账号

输入根地址，可带 `/music` 或 `/music/api/v1`。外网需可达的可信 HTTPS 服务。只有受信的家庭局域网才适合用 HTTP。明文传输的登录摘要和会话仍然敏感。车机蜂窝网络通常无法访问家中内网地址，手机热点也不会自动建立回家路由。

客户端显式登录一次。以飞牛音乐账号、密码摘要与设备标识请求会话，避免自动重复登录。Android Keystore 保护加密会话，退出账号时清除本机保存的会话。令牌失效后需要手动重新登录。没有 FN Connect 自动寻址、代理配置、网页登录或第三方账户授权。

## 当前请求

统一前缀为 `/music/api/v1`。登录之外的请求通过 Cookie 携带会话，禁止在界面或诊断记录中输出令牌。

| 请求 | 用途 |
|---|---|
| `POST /user/password-login` | 显式登录，读取 `data.userToken` |
| `GET /track/list` | 曲库，带 `page`、`size`、`sort=createdAt,desc` |
| `GET /favorite-track/list` | 收藏，按 `favoriteAt` 排序 |
| `GET /play-history/list` | 最近播放 |
| `GET /playlist/list` | 歌单 |
| `GET /track/playlist-detail/list` | 用 `playlistGUID` 定位歌单，按 `trackAddedAt` 排序 |
| `GET /search/track` | 用 `q` 查歌曲 |
| `GET /track/stream` | 用 `guid` 播放，传递会话并限制跨域跳转 |
| `GET /static/cover` | 读取 `coverId` 对应图片，工作线程生成缩略图 |
| `GET /lyric/list` | `trackGUID` 区分大小写，优先使用带时间轴的歌词 |

## 验证范围

在自己的 NAS 上检查本地曲目。切勿把账号、密码、Cookie、内部主机地址或签名材料提交到仓库。应用诊断只显示会话状态和曲目数量，不记录原始语音文本和歌词。缺封面时会显示本地生成的占位图。服务器无时间轴时无法展示逐行歌词。
