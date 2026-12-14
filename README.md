此为实验性的溜溜梅许愿项目，不建议用于生产环境

# Schism Protocol - PLAN B

一个可见窗口，一个 JVM，两个各自用 ClassLoader 加载的离线工作玩家。目标为 Minecraft Java 26.3、Fabric Loader 0.20.1、Fabric API 0.166.2+26.3、JDK 25。当前是为底层架构比较编写的开发版。

## 运行与测试

```powershell
.\gradlew.bat build
.\gradlew.bat runVerify
```

- `build` 自带两套 Knot/Fabric/Mixin 的运行和回环协议验证，包含输入切换。这一小测试没有游戏世界。
- `runVerify` 是游戏级验收，单个 Fabric 客户端开新建正常生成的 Overworld（seed `20261214`，不是超平坦）。一个旁观宿主保留渲染窗口和集成服务器；另有 A、B 两个真实离线连接。三者独立，人数不是两个。
- 游戏验收会检查真实键盘处理、可见实体的摄像机位置、已绘制 HUD、两名玩家各自的物品、栏位、只读背包、正常协议移动/跳跃，并由服务端核实自然方块的破坏者。两名工作玩家同时留在世界至少 120 个真实秒，期间定时交替，检查实体没有重连或替换。
- 在 `build/gametest/logs/latest.log` 查找 `PLAN_B_NATURAL_PASS` 及 `PLAN_B_INTEGRATED_PASS`。没有完整退出和这些标记，不算长测通过。
- 正式验收使用默认时间；`-PtestSeconds=30` 是缩短的调试选项，不代表两分钟通过。如果依赖已缓存可加 `--offline`。

Windows 实测：120.188 秒，12 次切换。A、B 都在行走；B 的跳跃、A 的天然方块破坏由服务端检查。摄像机、绘制的 HUD、栏位和各自的只读背包均已通过。见 [验收证据](VALIDATION.md)。

只使用专用的临时测试目录。短暂监听绑定 `127.0.0.1`，不向 LAN 广播，随临时世界结束而关闭。只能用于本人控制的私有环境；请勿用于不受信任的多用户电脑或实际多人服务器。模组不读取账号、不连接公网服务器、不处理真实在线登录。

## 现有本机服：五分钟验收入口

```powershell
.\gradlew.bat --offline --max-workers=2 --console=plain runLocalhostVerify
```

只连接已在运行的 `127.0.0.1:25565`。使用固定的离线测试玩家 `SchismB1`、`SchismB2`，以及单独的观测身份 `SchismBView`；必须由服务器所有者预先批准这三个身份。任务不更改白名单、游戏模式、权限或服务器设置，不使用已有游戏目录或账号；如果服务器拒绝身份就停止。只有两个工作玩家，观测身份是另外一个不参与操作的普通客户端，不保证拥有旁观模式。

有效日志包括 `PLAN_B_LOCAL_JOIN`、每人各一段约 14 秒的 `PLAN_B_LOCAL_HELD` W/S 记录、`PLAN_B_LOCAL_SWITCH` 和 `PLAN_B_LOCAL_OBSERVED`。两名玩家同时在线满 300 秒的验证，和四段移动、视角/HUD、跳跃、只读背包的验证分别计数。日志同时记录私有连接位移、另一个客户端看到的服务端复制位移及区块坐标，不用传送代替行走。无法确认离开出生点的方块足够安全、或附近有人时，跳过挖掘并记日志。

## 手动操作（Gradle 开发环境）

`.\gradlew.bat runClient` 默认不创建联网玩家。你可以用 `.\gradlew.bat runClient -PlocalPort=25565` 将两名工作玩家连到**自己管理**、**仅本机**且**允许该测试**的离线服。用宿主正常进入同一世界，建议设为旁观。渲染端需要能看见两个工作玩家，特别是不能远离宿主加载的区块。

| 快捷键 | 效果 |
| --- | --- |
| Z | A/B 间切换 |
| F6 | 打开或关闭玩家选择；可点 A 或 B |
| Ctrl+F6 | 打开连接管理 |
| F3+F6 | 显示选择器，松开 F3 时切换一位 |
| WASD、空格、Shift、Sprint | 使用原游戏绑定发送移动、跳跃、慢走、冲刺输入 |
| 鼠标、左键 | 转向、按住破坏对准的方块 |
| 热键 1–9 | 更改选中玩家槽位 |
| E | 当前玩家的只读背包 |

## 架构与限制

`Realm` 为每位玩家创建独立的 Fabric/Knot 和 Mixin；`Pair` 只把初等数据过桥；`Worker`、`LocalLink`、`Terrain` 分别持有各自 User、ClientInput、Connection、世界区块和运动／挖掘状态。宿主不会把其自己的 Minecraft 单例当作两名不同玩家，也不会由服务端直接移动工作玩家来表现正常输入。测试代码只设置初始位置、生命及工具，验证位置和事件。

宿主通过同一个已渲染的 ClientLevel 观察真实工作玩家实体，并从该工作玩家私有连接投影生命、饱食度、普通物品及数量。**没有两个完整渲染客户端**；背包只读，不镜像物品的数据组件，未实现菜单点击、战斗和完整原版物理（比如游泳、载具、所有交互）。网络和物理仍在同一个 JVM，与宿主共享系统属性、原生库、安全及崩溃边界。没有测试 Baritone、Xaero、XPlus 或正式账号。

## 实机日志摘录（2026-12-14）

Minecraft 26.3 / Fabric，Windows，默认 Overworld，种子 `20261214`。摘自 `build/gametest/logs/latest.log` 和 Gradle 输出；测试玩家 UUID 已替换为角色名。完整验收条件见 [VALIDATION.md](VALIDATION.md)。

```text
04:34:03 PLAN_B_GUI selectors F6 and Ctrl+F6; B inventory shown
04:34:04 PLAN_B_JUMP B natural world, routed movement + jump verified on server
04:34:13 PLAN_B_GUI F3+F6 released to A; A inventory shown
04:34:14 PLAN_B_BREAK pos=(-9,64,32) actor=A normal PlayerAction, fabric after-break event
04:36:03 PLAN_B_NATURAL_PASS wallSeconds=120.188 switches=12 camera/HUD+slots, read-only inventory A/B, movement+jump, actual natural block break
04:36:03 PLAN_B_INTEGRATED_PASS host survives both disconnects
BUILD SUCCESSFUL in 2m 37s
```

两名被测生存玩家分别使用独立的 ClassLoader；旁观宿主不计入这两名玩家。

## 现有本机服实测摘录

完整记录见 [LOCALHOST_VALIDATION.md](LOCALHOST_VALIDATION.md)。两名被测玩家连续同服 **300.050 秒**、切换 **11 次**；摄像机和 HUD 检查 **12/12**，两人的背包投影均只读。独立观测端确认了四段约 14 秒的连续 W/S，位移分别为 **25.110 / 17.338 格**（B1）和 **19.732 / 32.001 格**（B2）。B1 的主测跳跃未达阈值，单独补测验证约 **1.249 格**跳升并正常退出。未确认安全挖掘目标，因此本轮跳过挖掘。
