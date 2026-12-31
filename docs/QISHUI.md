# 汽水音乐接入（实验性）

汽水音乐目前只在 GTNH 1.7.10 的构建中提供，入口是播放器侧栏左下角的音源菜单。

## 使用条件

- 已安装并登录 **官方 Windows 版汽水音乐客户端**。本 Mod 不提供游戏内扫码登录，直接读取官方客户端已保存的登录状态；在游戏内点「登录」会显示这段说明。
- 已安装 **Node.js 14 或更新版本**，并在默认安装目录或 `PATH` 中（也可以把 `QISHUI_NODE` 设成 `node.exe` 的绝对路径）。
- 已安装带 `libmp3lame` 的 **ffmpeg**，并在 `PATH` 中（也可以把 `QISHUI_FFMPEG` 设成绝对路径）。
- 首次启动或登录状态失效时，先在官方客户端完成登录，再回到游戏内点「登录 → 重新检测」。

完整歌曲是否可播、能播放多久由汽水账号和该歌曲的权限决定；没有权限时可能只返回试听片段，播放器会显示试听提示。

## 当前支持

- 搜索歌曲。
- 查看当前账号的歌单，打开歌单并把这些歌曲加入播放队列。
- 播放完整歌曲：在本地解密并转成 320 kbps MP3 后交给播放器；同一首歌解码后会缓存在游戏配置目录的 `qishui-helper/cache/` 下。
- 显示歌曲歌词（汽水返回逐字歌词时由辅助程序转成 LRC）。

暂不支持：推荐歌单/榜单、红心与评论、添加或编辑歌单、歌手页、大歌词页、附近共享和听歌房。

## 工作方式

`QishuiMusicSource` 只和本机 `127.0.0.1` 上的辅助程序通信。辅助程序 `tools/qishui-helper/qishui-helper.js` 会从 JAR 资源 `assets/dangomusicce/qishui-helper/qishui-helper.js` 释放到 `config/dangomusicce/qishui-helper/` 并启动。它负责：

1. 读取官方汽水音乐客户端的登录 Cookie（不会写入 Mod 配置，也不会发给除汽水接口以外的服务器）。
2. 载入官方客户端自带的 `bdms.node`，给每一条汽水接口请求生成 `X-Helios` / `X-Medusa` 签名。
3. 请求整曲地址、下载 CENC 加密音频、用 `spade_a` 解密，再调用 ffmpeg 转成 MP3。
4. 用随机 token 保护的本地 HTTP 服务把结果交给 Mod；服务器只监听 `127.0.0.1`，进程随游戏退出。

这是一套依赖官方客户端二进制和未公开接口的个人自用接入，不是汽水音乐官方能力，接口或签名方式变化后可能需要更新。

## 可选的调试环境变量

| 变量 | 用途 |
| --- | --- |
| `QISHUI_NODE` | 指定 `node.exe` 的绝对路径 |
| `QISHUI_FFMPEG` | 指定 `ffmpeg.exe` 的绝对路径 |
| `QISHUI_CLIENT_DIR` | 指定汽水音乐客户端目录（默认自动寻找常见安装位置） |
| `QISHUI_BDMS_PATH` | 指定官方客户端的 `bdms.node` |
| `QISHUI_PREFERRED_QUALITY` | 优先请求的音质，默认 `hi_res`，不可用时自动降级 |
| `QISHUI_HELPER_SCRIPT` | 开发时直接使用指定路径的辅助脚本，而不是 JAR 内资源 |

请勿把 Cookie、真实设备标识或抓包产物提交到仓库。
