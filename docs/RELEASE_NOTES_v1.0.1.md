# v1.0.1 已停用

请勿安装。复测发现 `FileProvider` 被错误地导出，启动期间即出现 `SecurityException`。单独修正后，旧界面又因动态广播接收器没有声明导出范围而在 Android 15 上闪退。签名和打包检查未覆盖这些运行时故障。

请从 [发布页](https://github.com/Cvencent/fnmusic-zeekr-car/releases) 获取后续修复版，参考 [安装与验收](INSTALL_ZEEKR.md)。旧版关于整车兼容性和无需实测即可使用的结论已撤回。
