# PLAN B：自然世界验收

**结果：通过。** 2026-12-14 Windows，Minecraft 26.3，Fabric Loader 0.20.1，Zulu JDK 25（25.0.4.1）。

```powershell
.\gradlew.bat --offline --max-workers=2 --console=plain runVerify
```

实际运行期间只有一个游戏窗口，Minecraft 客户端只有一个 JVM。一名旁观宿主负责世界渲染和集成服务端；`PlanB_A`、`PlanB_B` 各由自己的 Fabric/Knot ClassLoader 持有协议连接和玩家状态。服务端显示两个不同的生存玩家（实体 ID 6、7），以及第三个只旁观的宿主，**不是三名工作玩家**。

| 验收项 | 实际结果 |
| --- | --- |
| 自然地形 | 正常噪声生成的 Overworld，seed 20261214；没有为了过测试放置平台或修改目标方块 |
| 在线和切换 | 同两名工作玩家保持连接 120.188 秒，12 次切换，不重新登录，不替换玩家实体 |
| 快捷键 | F6 打开选择器并选 B，Ctrl+F6 打开管理，F3+F6 松开 F3 切回 A，之后用 Z 交替 |
| 摄像机、HUD | 每次检查摄像机实际贴近目标玩家视点、HUD 绑定对应生命、绑定物品与栏位。按 2 切换 B 的栏位，服务端选中索引 1 |
| 背包 | A、B 各打开实际渲染的只读背包，A 为石铲，B 为木斧；不支持拖放或完整容器 |
| 行走和跳跃 | B 向前走并跳起；A 后退。服务端位置变化在测试中检查，没有用服务端传送代替方向键动作 |
| 挖掘 | A 持石铲，对准原生方块 (-9,64,32) 按住实际左键，正常 START/STOP 包使方块变为空气，Fabric AFTER 事件确认是 A |
| 清理 | A、B 断开，宿主仍在；临时世界和游戏正常退出，Gradle exit 0 |

节选 `build/gametest/logs/latest.log` 和 Gradle 命令输出：

```text
04:34:03 PLAN_B_NATURAL seed=20261214 scene=BlockPos{x=-9, y=65, z=31} target=BlockPos{x=-9, y=64, z=32}
04:34:03 PLAN_B_GUI selectors F6 and Ctrl+F6; B inventory shown
04:34:04 PLAN_B_JUMP B natural world, routed movement + jump verified on server
04:34:13 PLAN_B_GUI F3+F6 released to A; A inventory shown
04:34:14 PLAN_B_BREAK pos=BlockPos{x=-9, y=64, z=32} ... normal PlayerAction, fabric after-break event
04:35:53 PLAN_B_SWAP 12 elapsed=110s, camera/HUD bound to A
04:36:03 PLAN_B_NATURAL_PASS wallSeconds=120.188 switches=12
04:36:03 PLAN_B_INTEGRATED_PASS host survives both disconnects
BUILD SUCCESSFUL in 2m 37s
```

首次长测在 A/B 已登录后因附近没有符合旧规则的 5×7 大块平地而停止。把那项前置条件改为两条独立窄自然路径，并重新跑整套 120 秒验收，没有跳过测试关卡。未测试多人公网、真实账号、完整原版运动/容器或整合包。
