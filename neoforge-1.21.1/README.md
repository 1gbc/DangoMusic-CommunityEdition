# DangoMusic Community Edition · NeoForge 1.21.1

使用 Minecraft **1.21.1 / NeoForge 21.1.172 / Java 21** 进行开发验证。构建脚本和游戏入口基于本仓库 `port/neoforge-1.21.x` 的 `413888b`，功能逻辑与 GTNH、Forge 共用。

## 构建和安装

准备 JDK 21 和 .NET 8 SDK。在仓库根目录运行 `.\Build.ps1 1.21.1`，或使用本目录的 Gradle 9.2.1 Wrapper。

```sh
cd neoforge-1.21.1
./gradlew build
./gradlew runData renderTest
```

将 `build/libs/dangomusicce-<version>+1.21.1-neoforge.jar` 放入实例的 `mods/`，移除同一模组的旧包。`-dev`、`-dev-shadow` 和 `build/dev-mod/` 仅用于开发。

- 游戏运行时建议使用 Java 21。原 1.21 分支为 Java 25 及以上提供的 C2 编译器兼容处理仅保留在本版本客户端，在 Java 21 上不会应用。
- 客户端按 **M** 打开播放器。Apple Music 与 B 站助手内置 Windows x64 程序，运行环境见[第三方组件说明](../THIRD_PARTY_NOTICES.md)。
- 附近共享、听歌房需要本服也安装对应的模组。通过可选的 `dangomusicce:nearby` 通道协商，使用 NeoForge 的双向自定义数据包。普通音乐播放不依赖此通道。
- 客户端设置在 `config/dangomusicce/`，服务端策略在 `config/dangomusicce-server.toml`。听歌房写入当前存档的 `data/dangomusicce/groups.json`。音频中转默认关闭。
- 开发启动使用重定位过的依赖，避免模组的 Vorbis 读取器与游戏自带 JOrbis 发生模块包冲突。请使用本目录的 `runClient`、`runServer` 或 `runData` 启动任务。

公共代码位置、测试覆盖与实机检查清单见[多版本开发指南](../docs/MULTIVERSION.md)。
