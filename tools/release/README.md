# 发行源码与 LGPL 解码库替换

发行页的 `dangomusicce-<版本号>-source-bundle.zip` 包含完整项目源码、构建和安装说明、六项内置依赖的源码、校验值与许可材料。它与四个 Mod JAR 在同一 Release 下免费提供。向公众分发 JAR 时，也必须给公众等效源码下载。

玩家只需选择与游戏和加载器匹配的[一个安装包](../../docs/MULTIVERSION.md#选一个版本构建)。Windows 的 Apple Music 和 B 站助手已内置在 JAR 里。

## 生成发行附件

1. 将正式版本号及更新记录随 PR 合入公共分支。等待该合并提交的 **Build** 和 **Modern Minecraft adapters** 两个推送工作流都通过，给同一提交打上正式版本标签。
2. 在 GitHub Actions 手动运行 **Stage release assets**，填写标签（例如 `0.6.9`）。它按标签提交、默认分支和推送事件查找成功的 CI 记录，下载四个已验证的安装包，再生成源码包和 `SHA256SUMS.txt`。如果产物已过期，重新运行对应提交的构建。
3. 工作流将六个附件放入草稿，说明取自 `CHANGELOG.md` 对应版本的小节。核对后由维护者发布。工作流不会改写已发布的版本。

也可以在对应标签的干净检出目录中[构建四个版本](../../docs/MULTIVERSION.md#选一个版本构建)，使用 Python 3.11 或更高版本在项目根目录打包。默认从各构建器的 `build/libs/` 取安装包，也可用 `--jars <目录>` 指定从同一提交的 CI 下载并集中存放的四个 JAR。输出目录应为空。

```text
python tools/release/download_sources.py staging/dependency-sources
python tools/release/package_release.py --revision <40 位提交> --version <版本号> --dependency-sources staging/dependency-sources --output staging/assets
python tools/release/verify_release.py staging/assets <版本号>
python tools/release/release_notes.py <版本号> staging/notes.md
```

`download_sources.py` 固定六项依赖的版本和源文件校验值。打包脚本会核对 `core/build.gradle.kts` 和 `gradle/forge.gradle` 中声明的依赖。Forge 1.18.2 另行打包 JOML，其他三个版本无需此项。升级构建插件后需要手动核对 Kotlin 标准库和 annotations 的版本。

## 修改和重新构建

项目构建：JDK 25 运行 Gradle 9.7.1，JDK 8 编译工具链；首次还需联网获取 Forge/MCP/构建工具。不要把整个 Gradle 缓存或 Minecraft 二进制包当作项目源码分发。

下面示例从解压后的源码根目录运行；将路径换成自己电脑上的绝对路径。Python 3.9+，不需要额外 Python 包。

```text
python tools/release/rebuild_codecs.py --sources dependency-sources --output codec-rebuild --jdk /path/to/jdk8
```

第一次解压 JOrbis/Jogg 0.0.17 和 JLayer 1.0.1 的准确源码，包括 JLayer 所需 `.ser` 表。编辑 `codec-rebuild/editable-sources/` 下对应 Java 文件，再执行同一命令即可重新编译。已有源码不会被覆盖，库原始版权、许可与源文件头必须保留。

随后构建使用修改后库的完整 Mod：

```text
./gradlew build -I tools/release/codec-rebuild.init.gradle -Ddango.codecRepo=/absolute/path/codec-rebuild/maven -Porg.gradle.java.installations.paths=/path/to/jdk8
```

Windows 使用 `gradlew.bat`。产物在 `build/libs/`；退出游戏，备份旧 JAR，使用普通安装 JAR 替换 `mods/` 中旧文件。不要同时保留两份 Mod。重定位规则仍由根 `build.gradle.kts` 提供，不需要手动改依赖包名。

`--probe` 可为两库各加一个 `DangoCodecRebuildProbe.value()`，用于证明修改后的类确实进入最终 `shadow.javazoom` / `shadow.jcraft` 包；它不是游戏功能，也不用于正式发行包。删除 probe 源文件后，应使用新的 output 目录重新构建，以免保留旧 class。

无需签名或厂商密钥才能安装替换 JAR。本项目不禁止为调试这些库的修改而进行必要逆向工程。

## Apple 组件

组件源码在 `tools/apple-native-player`，适配器 JS 在 `tools/apple-web-bridge/extension`。组件使用 framework-dependent 发布并内置在 JAR 的 `assets/dangomusicce/apple-player/windows-x64.zip` 中，不捆绑 .NET 或完整 WebView2 Runtime。用户另装 .NET 8 Desktop Runtime x64 与 WebView2 Evergreen Runtime；包内保留微软 SDK LICENSE/NOTICE 及项目 GPL。打包和校验脚本会检查这个内置包确实是 framework-dependent 且带着许可文件。

## 验证边界

源码重建、重定位检查和合成数据的解码器检查不代表在 GTNH 里完整听完歌曲。0.1.0 当时实际执行的结果见 `docs/RELEASE_0_1_0.md`，不把未进行的游戏内测试写成通过。
