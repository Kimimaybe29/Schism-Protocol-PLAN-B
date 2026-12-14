# Schism Protocol - PLAN B

**一个窗口、一个 JVM，两个有独立 ClassLoader 的玩家。** 这是 Minecraft Java 26.3 的 Fabric 实验模组，不是整合包，也不是两个完整渲染客户端。

最有意思的测试：在一个新建的测试世界中，让 A、B 同时从两格高的位置落下。即使控制权在 B 手上，服务器也应该看到 A 落地。接着只让 A 向东，再只让 B 向西；两个玩家断开后，宿主仍能留在世界里。

## 先跑实验

需要 64 位 JDK 25 和支持 Minecraft 26.3 的图形环境。项目锁定 Fabric Loader 0.20.1、Fabric API 0.166.2+26.3（宿主测试）、Fabric Loom 1.17.21 和 Gradle 9.7.1。首次构建需要下载依赖。以下为 PowerShell 命令，其他平台使用 `./gradlew`。

```powershell
.\gradlew.bat build
.\gradlew.bat runVerify
```

- `build` 包含 `checkRealms`：载入打包的模组，创建两套 Fabric/Knot 运行环境，检查类身份、Mixin 注入及输入切换。再让两个独立连接通过本机 TCP 与测试对端完成握手、登录、配置和 Play 阶段的报文交换。**这个对端不是游戏世界。**
- `runVerify` 才是真实游戏验收。它会短暂开一个窗口，在 `build/gametest` 的临时世界里运行开发测试，不要使用已有存档。测试专用的离线监听只绑定 `127.0.0.1` 的临时端口，不向局域网广播。世界关闭时监听也会关闭。不要在不受信任的共享电脑上运行。
- 查看 `build/gametest/logs/latest.log`，确认同时出现 `PLAN_B_LANDED`、`PLAN_B_MOVED` 和 `PLAN_B_INTEGRATED_PASS`。只看到窗口启动不代表测试通过。
- 只检查前端加载可用 `.\gradlew.bat runClient -Psmoke`。成功时输出 `PLAN_B_HOST_SMOKE_PASS` 并退出。依赖已缓存时可以加 `--offline`。

## 手动操作

从这个项目运行 `.\gradlew.bat runClient`，宿主目录是 `run/`。默认不连接服务器。如果你有**自己管理、仅限本机、允许测试的离线服务器**，可以用 `.\gradlew.bat runClient -PlocalPort=25565` 指定端口。两个测试身份固定为 `PlanB_A`、`PlanB_B`。宿主可按正常方式进入同一测试世界旁观。不会读取或传递启动器账号，不能登录要求在线认证的服务器。

| 操作 | 效果 |
| --- | --- |
| F8 | 切换控制 A / B，默认 A |
| I / K | 沿世界 Z 正向 / 负向移动 |
| J / L | 沿世界 X 负向 / 正向移动 |
| U | 跳跃 |
| 退出宿主 | 断开两个工作连接 |

窗口失焦或 GUI 打开时，两个工作玩家收到空按键。宿主仍是独立的第三个玩家，F8 不会切换第一人称画面。调试状态在日志中。不要把这些按键当成相对摄像机方向。

## 为什么不是 Tandem 换壳

- `Realm.java` 在平台类加载器下面创建自己的 URLClassLoader，再分别执行两个 `Knot.init`。没有在线程间来回替换同一个 Minecraft 单例。调用后恢复宿主线程的上下文加载器。
- `Worker.java` 在各自的 Knot 中创建真实的 User、ClientInput 和 Connection，分别初始化本模组的 Fabric 入口。两个 User 都由各自的 Mixin 变换。桥只传递操作名、数字和结果文本。
- `LocalLink.java` 和 `Terrain.java` 处理各自的注册表、握手、区块、位移、碰撞、保活和断开。仅测试时 `Verify.java` 可以布置平台并从服务端检查结果；工作玩家不通过读取服务器世界来计算自己的运动。
- `Pair.java` 只给选中的玩家传入按键，另一个仍继续处理网络和物理。宿主拥有唯一的窗口和渲染上下文。工作玩家有隔离的 Minecraft **类**，并没有各自启动完整的 Minecraft **渲染实例**。

## 验收与边界

2026-12-14 Windows 本机 Fabric GameTest：一个宿主和两个服务端玩家，三个独立身份；B 获得控制时，A、B 都从 Y=242 落到 240。先后切换输入，服务端实测 A 的 X 改变 +2.40 格，B 改变 -1.44 格。两个工作连接关闭后宿主仍在线。测试没有涉及真实账号、跨维度画面、Baritone、Xaero 或 XPlus。

目前面向开发环境，优先使用上面的 Gradle 入口。构建物位于 `build/libs/schism-plan-b-0.1.0+26.3.jar`。不要直接覆盖正式游戏目录。本版没有完整原版物理、背包、战斗、自动化、重连或世界渲染镜像；只在干燥平地和简单方块平台验证了基础运动。Fabric API 的宿主适配器不在子加载器里重跑。JVM 系统属性、原生库、崩溃和进程资源仍共享，类加载器隔离不是安全沙箱或完整的故障隔离。
