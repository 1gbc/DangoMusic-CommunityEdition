# 多版本开发与构建

功能以 GTNH 1.7.10 为基线。四个构建器从同一工作目录读取源码，分别使用自己的 Gradle Wrapper、JDK 和映射。开发功能时只改它所属的模块，构建目标时无需切分支、复制目录或合并其他版本的提交。

## 选一个版本构建

| 目标 | 构建目录 | 运行 Gradle / 编译目标 | 可安装文件，位于对应目录的 `build/libs/` |
|---|---|---|---|
| GTNH 1.7.10 · Forge 10.13.4.1614 | 仓库根目录 | JDK 25 / 8 | `dangomusicce-<version>.jar` |
| [Forge 1.18.2](../forge-1.18.2/README.md) · 40.3.11 | `forge-1.18.2/` | JDK 17 / 17 | `dangomusicce-<version>-1.18.2-forge.jar` |
| [Forge 1.20.1](../forge-1.20.1/README.md) · 47.4.16 | `forge-1.20.1/` | JDK 17 / 17 | `dangomusicce-<version>-1.20.1-forge.jar` |
| [NeoForge 1.21.1](../neoforge-1.21.1/README.md) · 21.1.172 | `neoforge-1.21.1/` | JDK 21 / 21 | `dangomusicce-<version>+1.21.1-neoforge.jar` |

所有版本需要 .NET 8 SDK 来打包 Windows 助手。各构建器共用根目录 `build.gradle.kts` 的 `version`。每次选一个命令即可。`-dev`、`-dev-shadow`、`-sources` 等包不能当作成品安装。

```powershell
# 在仓库根目录运行
.\Build.ps1 1.7.10
.\Build.ps1 1.18.2
.\Build.ps1 1.20.1
.\Build.ps1 1.21.1
```

PowerShell 入口根据版本选用对应的 Wrapper。可以传 `-JavaHome`、`-Jdk8Home`、`-DotnetExecutable`，或在本机 `out/build-local.psd1` 中填写实际路径。命令参数优先，其次是本地配置，最后使用 `JAVA_HOME` 与 PATH 中的 `dotnet`。这些设置只用于本次构建。

```powershell
@{
    Jdk8Home = 'C:\JDKs\jdk8'
    Jdk17Home = 'C:\JDKs\jdk17'
    Jdk21Home = 'C:\JDKs\jdk21'
    Jdk25Home = 'C:\JDKs\jdk25'
    DotnetExecutable = 'C:\Program Files\dotnet\dotnet.exe'
}
```

首次构建需下载依赖。`-ProxyPort <端口>` 仅给本次 Gradle 进程设置本机 HTTP/HTTPS 代理。`-Offline` 让 Gradle 使用已有依赖缓存，并在两个 Forge 构建器中跳过启动时的远程仓库连通性检查。首次使用的 Wrapper 分发包和 .NET 依赖仍须提前准备。`runData`、`runClient` 可能需要额外的游戏资源，NeoForge 可先执行 `downloadAssets`。

也可以直接在表中对应目录运行 `./gradlew build` 或 `.\gradlew.bat build`。在运行前选好该目标的 JDK。根目录的 Wrapper 只负责 GTNH。若 .NET SDK 不在 PATH 中，可通过 `-PdotnetExecutable=<路径>` 指定。

## 新功能放在哪里

| 改动 | 源码位置 | 约束 |
|---|---|---|
| 音源、曲库、播放器、音频、配置、按键定义、协议数据结构 | `core/src/main/` | 不依赖 Minecraft、加载器或图形库 |
| 播放器页面、字体缓存、歌词算法、HUD、手势、房间规则、附近共享和中转 | `common/src/main/` | 只使用 `core` 和抽象接口，保持 Java 8 可运行 |
| 着色器、连续圆角、参数绑定和程序注册 | `opengl/src/main/` | 共用 LWJGL 2 和 3 都提供的 GL 接口，差异封装在各后端的 `ShaderApi` |
| 三个现代版本共用的 GLFW、OpenGL、屏幕、世界查询、Brigadier 命令和封包 | `modern/src/main/` | 使用共通的游戏 API，加载器差异留给目标适配器 |
| 1.20.1 和 1.21.1 共用的 GuiGraphics、JOML、字体批次、服务端消息 | `modern/src/mc120/` | 构建器按 API 兼容性显式引入，不依赖加载器 |
| 1.18.2 和 1.20.1 的 Forge 入口、通道注册、服务端事件、组合键与 Tab 测量 | `forge/src/main/` | 由 `gradle/forge.gradle` 加入两个 Forge 构建器 |
| GTNH 游戏事件、旧版 GL、输入、配置和消息 | `src/main/` | 仅 1.7.10 编译 |
| 各目标特有的事件、按键注册、图形 API、Tab 名单及网络差异 | 各目标目录的 `src/main/` | 只在对应构建器中编译 |

`:common` 依赖 `:core`，两个模块有各自的编译类路径。`opengl/` 由四个构建器直接编译，`modern/src/main/` 由三个现代构建器直接编译。Forge 1.18.2 额外打包并重定位 JOML，Forge 1.20.1 和 NeoForge 1.21.1 使用游戏提供的 JOML。各目标把模块、Kotlin 运行库和音频依赖装进成品。`gradle/shading.gradle` 管理库重定位，`gradle/helpers.gradle` 管理两份 Windows 助手，`gradle/modern.gradle` 管理高版本共用源码和验证任务。构建输出按目标隔离。

### 例子

- 给歌词增加一个布局选项时，在 `common` 的 `LyricsModule`、对应设置页和布局测试中修改。文本翻译共用 `core/src/main/resources/assets/dangomusicce/lang/zh_cn.tsv`。需要圆角时沿用连续圆角绘制，与音源专属布局分开。
- 调整玻璃或封面效果时，只改 `opengl/src/main/shaders/` 中对应的程序。`gradle/opengl.gradle` 组装共用圆角函数和 GLSL 120 或 150 的输入输出声明。需要新参数时修改 `opengl/src/main/kotlin/` 源码中的绑定。
  GTNH 的 Angelica 会在显卡展开宏之前把 GLSL 120 转为核心模式。构建器会提前展开 120 头文件中的 `DM_*`，让转换器直接识别 `gl_Vertex`、`gl_MultiTexCoord0` 和 `gl_FragColor` 等内置变量。修改着色器后需检查成品，并在开启 Angelica 核心模式时确认日志出现 `GTNH glass renderer initialized`。
- 新增播放器快捷键时，先改 `core` 的 `PlayerAction` 及两个 `.lang` 文件。现代构建器从同一份文本生成原版需要的 JSON。原版键码、修饰键转换由输入适配器完成。
- 新增听歌房操作时，在 `core` 的 `NearbyProtocol` 定义数据，在 `common` 的 `NearbyClient`、`NearbyServer` 处理状态和权限。服务端通过 `NearbyServerBridge` 获得玩家快照并发出消息。配置选项共用 `ServerSettings.kt`。新增业务消息沿用已有封包时无需改加载器的注册代码。改变不兼容的线协议前须处理版本协商。
- 若需要新的游戏能力，先扩展 `Platform`、`Gfx` 或 `WorldView` 的窄接口。在适配器中把实体、摄像机或渲染矩阵转换成公共值。公共逻辑不能通过反射绕过接口读取 Minecraft 类。

### 联机边界

四个版本共用消息含义、UTF-8 大小限制、房间状态和中转策略。1.7.10 保持固定宽度消息头，1.18.2 与 1.20.1 使用可选的 Forge SimpleChannel，1.21.1 使用可选的 NeoForge 自定义数据包。联机双方仍需满足游戏及加载器自身的版本要求。

| 游戏环境 | 服务端配置 | 房间文件 |
|---|---|---|
| GTNH 专用服 | `config/dangomusicce/server.cfg` | `config/dangomusicce/groups.json` |
| 现代版本 | `config/dangomusicce-server.toml` | 当前存档的 `data/dangomusicce/groups.json` |

共享策略和配置读取分离，保留已有文件位置和键名。音频中转默认关闭。重登、退出、换存档及请求取消都要清理临时状态，房间成员关系继续持久化。

## 验证

默认 `build` 会执行本目标及公共模块的普通测试。`renderTest` 需要可用的图形环境，会编译和链接界面与歌词着色器，用显卡像素对照 CPU 的封面遮罩，再检查字形缓存。现代版本的 `runData` 可检查模组发现、构造和事件注册。安装包和源码边界检查使用 Python 3.11 及以上的标准库。

```powershell
python tools/ci/check_shared_sources.py
.\Build.ps1 1.7.10 -Tasks build,regressionTest,renderTest
.\Build.ps1 1.18.2 -Tasks build,renderTest,runData
.\Build.ps1 1.20.1 -Tasks build,renderTest,runData
.\Build.ps1 1.21.1 -Tasks build,renderTest,runData
python tools/ci/verify_artifact.py
```

只构建一版时，可传 `python tools/ci/verify_artifact.py 1.21.1` 等目标参数。测试报告在各目标 `build/reports/tests/` 和 `build/common/reports/tests/`。GTNH 额外的 Java 检查直接输出到 Gradle 日志。

- 自动回归覆盖歌词矩阵、音频与缓存、快捷键、渲染、房间持久化、同维度距离、服务端策略、封包边界、中转取消和换存档。高版本另测服务端类在隔离客户端类后的加载。
- 实机验收应在独立实例检查 M 键、中文输入、设置、搜索、切歌与拖进度条，观察多种 GUI 缩放、F1、Tab 避让、贴墙遮挡、重力雨、HUD 拖动和调试视角退出。
- 使用有权限的账号验证音乐网站、WebView2 和真实直播间。在同版双客户端与服务端上验证无模组端兼容、加入与离开房间、换维度、断线重连和歌词同步。自动化用例没有覆盖这些真实服务和服务器环境。

## 接入下一个游戏版本

1. 新建目标目录，确定对应的 JDK、Wrapper、游戏依赖、映射和加载器元数据。用该目录的 settings 引入现有 `../core`、`../common`，按目标声明 `targetJvm` 及宿主库版本。
2. 若沿用现代渲染后端，应用 `../gradle/modern.gradle`，配置 `lwjglVersion`、`glslVersion=150` 和 `jsonKeyNames=true`。复用助手和重定位脚本，按宿主决定是否额外内置 JOML。保持游戏、加载器类和原生库由宿主提供。
3. 按目标选择可复用的接入代码。例如 Forge 1.20.1 通过 `gradle/forge.gradle` 引入 Forge 事件和网络，同时引入 `modern/src/mc120/kotlin`，只需为输入与渲染事件、屏幕回调和 Tab 名单补充版本差异。参考临近版本的 `ClientApi`、`TabListApi`、`NetworkBootstrap` 和 `ServerBootstrap`。只把确有共性的差异上移，避免在业务逻辑中判断游戏版本。
4. 在 `Build.ps1`、`tools/ci/check_shared_sources.py`、`tools/ci/verify_artifact.py` 和对应的 CI 矩阵中登记目标。对照 1.7.10 行为运行回归和实机验收。
