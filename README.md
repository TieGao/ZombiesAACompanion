# ZombiesAACompanion

ZombiesAA 的服务端 AI 陪玩拓展插件。主体代码全部在这里；`ZombiesAA` 只提供扩展 API 和开局参与者钩子。

> 主插件仓库：[TieGao/ZombiesAA](https://github.com/TieGao/ZombiesAA)。本插件通过其中的 `io.github.zombiesaa.api` 扩展点接入。

## 构建

本仓库可独立克隆构建；下面的例子假设主仓库克隆在相邻的 `plugin` 目录（与开发工作区一致）：

```bash
git clone https://github.com/TieGao/ZombiesAA.git plugin
git clone https://github.com/TieGao/ZombiesAACompanion.git ZombiesAACompanion
(cd plugin && mvn -DskipTests package)
(cd ZombiesAACompanion && mvn -DskipTests package)   # -> target/ZombiesAACompanion-1.0.0.jar
```

`pom.xml` 通过 `../plugin/target/ZombiesAA-1.0.0.jar` 引用主插件，因此必须先构建主插件。离线环境可用 `mvn -o -q -DskipTests compile` 后再 `jar --create --file target/ZombiesAACompanion-1.0.0.jar -C target/classes .` 打包；在工作区中也可直接运行 `..\scripts\build-plugin.ps1`（会先主插件后本插件，并把 jar 复制到 `dist/`）。

## 安装

1. 服务器必须安装并启用 `ZombiesAA` 与 `BetterStresstestbots`（Apache-2.0，本插件不打包它）。`plugin.yml` 已把两者写成 `depend` 硬依赖：缺少任意一个时本插件不会加载（启动日志会明确提示缺失依赖），避免进游戏后陪玩菜单只读或没有陪玩。
2. 将 `ZombiesAACompanion-1.0.0.jar` 放进 `plugins/`。
3. 启动后编辑 `plugins/ZombiesAACompanion/config.yml`；当前默认仅启用 1 号槽（EXTREME 宗师档），2/3 号槽默认关闭。

## 命令

```text
/zcompanion status
/zcompanion enable|disable <1-3>
/zcompanion tier <1-3> <low|mid|high|extreme>
/zcompanion ability <1-3> <abilityId> <auto|on|off>
/zcompanion reset <1-3>
/zcompanion summon|dismiss <1-3>       (zombies.companion.admin)
/zcompanion shop <1-3> <armor|rifle|shotgun|refill>
/zcompanion reload                     (zombies.companion.admin)
```

`/zombies companion ...` 也会转发到同一处理器（该命令本身受 ZombiesAA 的 `zombies.admin` 限制）。

## 设置入口

准备阶段打开 ZombiesAA 的游戏设置菜单，33 号槽是“AI 陪玩”；详细页可逐槽调整档位与 17 项能力的 `AUTO/ON/OFF`。RUNNING 后只读。

## 容器

`BetterStressBotsContainer` 通过反射使用 Better StressBots 2.0.2 的
`me.micahcode.betterstresstestbots.nms.FakePlayerFactory.create(String, Location, Logger)`。
因为 `BetterStresstestbots` 已是硬依赖，正常情况下容器一定存在；缺少它时 Paper 会因依赖缺失拒绝加载本插件（启动日志可见 “UnknownDependencyException” 或缺失依赖提示），不会出现“进去了但没有陪玩”的状态。

## 走位与躲避（2026-12-27 调参）

- `CompanionNavigator` 每个服务器 tick 只推进一次（此前管理器 tick 与决策 tick 会同 tick 双推，EXTREME 达 0.36 格/tick）。步速按档分：LOW 0.18 / MID 0.20 / HIGH 0.23 / EXTREME 0.26 格/tick，带 0.022 加速、0.060 减速上限（接近原版步行 0.216、冲刺 0.281，不再超过原版冲刺）。
- A* 节点先做同层直线串接（string pulling，采样脚/头空间并要求正下方有支撑，避免切角掉边）；航点提前切换；朝向以最多 28°/tick 平滑转动，不再瞬时甩头。
- 一格台阶用 3 tick 小跳弧线（每 tick +0.34 格）代替直接 +1.0 传送；下落按 0.36 格/tick 小步贴地；支撑判定允许身体跨越台阶边缘的瞬间，走动带 1.2 秒无进展才触发的短程脱困，不再每 1.5 秒假卡死。
- `DODGE` 从“直线后退 3 格”改为 16 方向评分：墙体/落差净空、所有 12 格内威胁的预测距离、按 1.15 秒换向的切向绕圈、保持 6.5 格间距和方向平滑。冷却取档位 `dodgeReactionMillis`（LOW 700 / MID 500 / HIGH 300 / EXTREME 150 ms）；没有净空方向时回退旧后退 + 射击。
- 残怪收尾不再每 3 秒直接把陪玩传送到最后僵尸身边；Power-Up 拾取限定 10 格、同高度 ±2 格、剩怪 ≤8，追 6 秒不可达则放弃并在 8 秒后再试。
- 房主/队友在不同世界时按世界过滤，不再抛 `Cannot measure distance between ...`；房主不在本世界时临时跟随本世界其他真人参与者。
