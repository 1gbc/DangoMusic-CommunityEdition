# DangoMusic Community Edition · Forge 1.18.2

Minecraft **1.18.2 / Forge 40.3.11 / Java 17** 的独立构建器，使用本目录的 Gradle 8.8 Wrapper。与 GTNH、Forge 1.20.1 和 NeoForge 共用功能代码和版本号。

## 安装

将本目录 `build/libs/` 中当前版本的 `dangomusicce-<version>-1.18.2-forge.jar` 放入目标实例的 `mods/`。
不要安装 `-dev.jar`，也不要与 GTNH 版或其他版本的 DangoMusic 同时安装。

播放器、搜索、歌词、灵动岛和点歌台只需客户端安装。附近共享、听歌房需要服务端及参与玩家安装兼容的此版本。
未安装模组的服务端可正常连接，客户端不会向不存在的 DangoMusic 通道发送自定义数据包。

- 按 **M** 打开播放器，在原版控制设置中调整快捷键。
- 设置及缓存位于实例的 `config/dangomusicce/`，账号资料沿用 CE 核心的本机用户目录管理。
- 服务端策略在 `config/dangomusicce-server.toml`，听歌房保存在各存档的 `data/dangomusicce/groups.json`。
- Apple Music 与 B 站助手的 Windows x64 组件随 JAR 打包。运行要求沿用上游的 .NET 8 / WebView2 条件，第三方平台订阅、授权与地区限制不变。

## 构建

需要 JDK 17 和 .NET 8 SDK。Kotlin、JOML、音频解码器与二维码依赖内置于成品 JAR，使用者无需另装 Kotlin 模组。

```sh
cd forge-1.18.2
./gradlew build
```

Windows 下推荐从仓库根目录运行 `.\Build.ps1 1.18.2`。本目录的兼容入口也可显式指定 JDK。

```powershell
./Build.ps1 -JavaHome 'C:/path/to/jdk-17' -DotnetExecutable 'C:/path/to/dotnet.exe'
```

Windows 中文路径下，`Build.ps1` 为构建进程选择与 JDK 17 参数文件兼容的编码；Java/Kotlin 源码、资源、JSON 与配置写入仍使用 UTF-8。
脚本不修改系统编码、代理、环境变量或网络设置。`-Offline` 仅适用于依赖已缓存的情况。

```sh
./gradlew test
# 隐藏 GLFW 窗口，验证 GLSL 链接和实际绘制像素；Linux CI 使用 xvfb-run。
./gradlew renderTest
# 无窗口运行 Forge 数据生成入口，检查模组构造及事件注册。
./gradlew runData
# 开发环境运行
./gradlew runClient
./gradlew runServer
```

## 适配范围

- 复用公共音乐核心、曲库/队列、设置页、中文翻译和多模式歌词，包括重力雨、立体厚度与落地涟漪。
- 将 LWJGL 2 输入与固定管线绘制替换为 GLFW / OpenGL 3.2；增加 Mojang/JOML 矩阵转换。
- 适配屏幕事件、中文输入焦点、动态纹理、Tab 避让、F1 显示策略、HUD 拖动和调试自由视角。
- 贴墙歌词使用加载中的区块几何、世界深度测试和带深度的发光遮罩。
- 将附近共享和听歌房移植到可选 Forge SimpleChannel，保留消息大小限制、主线程处理与服务端策略。
- 切换房间存储文件时清空内存状态，避免集成服务器在不同存档间继承旧房间。
- 预览视角保留自己的界面，退出时恢复光标；音频中转在取消、退出或切换存档后丢弃旧下载结果，并校验分片偏移与总长度。

跨版本代码和输入输出约定见[多版本开发指南](../docs/MULTIVERSION.md)。本目录保留 1.18.2 特有的客户端事件、按键注册、图形 API、Tab 名单、矩阵转换及服务端消息适配。Forge 入口、网络与服务端事件在 `forge/` 中与 Forge 1.20.1 共用。

现代渲染适配源自同仓库 `port/neoforge-1.21.x` 的提交 `413888bc8b2172b05247ac962b1106d4f45b1d24`，再针对 Forge 和 GTNH 行为调整。原作者、许可证与第三方声明保留，JOML 的 MIT 许可证包含于成品 `META-INF/LICENSE`。

以前的实测记录见 [VALIDATION.md](VALIDATION.md)。当前构建的复测步骤见[验证清单](../docs/MULTIVERSION.md#验证)。
