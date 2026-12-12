# DangoMusic Community Edition · Forge 1.20.1

面向 Minecraft **1.20.1**，使用 **Forge 47.4.16 和 Java 17** 构建与验证。支持范围为 Forge 47.2.0 起的 47.x 版本。最低版本 47.2.0 也通过了独立构建、渲染测试和模组加载检查。

## 安装与试用

1. 退出游戏，将 `build/libs/dangomusicce-<version>-1.20.1-forge.jar` 放入实例的 `mods/`。仅保留一份 DangoMusic CE。名称以 `-dev.jar` 或 `-dev-shadow.jar` 结尾的文件仅供开发。
2. 在主菜单或游戏中按 **M** 打开播放器。若整合包已占用该键，可在游戏控制设置里搜索 **DangoMusic** 并更改绑定。
3. 搜索歌曲并播放，检查拖动进度、切歌和歌词。按住 **左 Alt** 可操作 HUD。使用整合包的光影时，建议再检查玻璃背景、世界歌词和 Tab 列表避让。

普通播放只需安装客户端。使用附近共享、听歌房时，服务端也需安装对应版本。`/dangomusic status` 可检查服务端状态。音频中转默认关闭。客户端配置位于 `config/dangomusicce/`，服务端策略位于 `config/dangomusicce-server.toml`，听歌房数据保存在当前存档的 `data/dangomusicce/groups.json`。

## 独立构建

使用 JDK 17 和 .NET 8 SDK。在仓库根目录执行以下命令。

```powershell
.\Build.ps1 1.20.1
.\Build.ps1 1.20.1 -Tasks build,renderTest,runData
python tools/ci/verify_artifact.py 1.20.1
```

也可以在本目录使用 Gradle 8.8 Wrapper 执行 `./gradlew build`。`runClient`、`runServer` 和 `runData` 使用已经重定位依赖的开发包，工作目录位于 `run/` 下。

本目标复用 `forge/` 的加载器接入和 `modern/` 的图形及游戏接口。具体分工和回归检查见[多版本开发指南](../docs/MULTIVERSION.md)。
