# `sbw-autoland` 修复与版本差异日志（CHANGELOG）

> 本文件用于精确记录 **当前本地工作区 / 游戏 `mods/` 版本** 与 **已上传至 GitHub / Modrinth 网站版本** 之间的全部差异，方便本人与后续会话快速核对，避免版本混淆。

---

## 版本对照总览

| 版本阶段 | 对应位置 / 标识 | 产物与校验 | 状态 |
| :--- | :--- | :--- | :--- |
| **网站已上传基线 (`v0.9.0-beta.1`)** | GitHub `YNyao1/sbw-autoland@main` (`43706d0`) / Modrinth 首发包 | 2026-12-24 19:50 上传版（约 `848 KB`） | 已上传至模组网站与 GitHub |
| **v0.9.0-beta.2（当前发布版）** | `d:\Gemini\sbw-autoland` `main` 分支 / Tag `v0.9.0-beta.2` | `sbw-autoland-0.9.0-beta.2.jar`（`870,984` 字节）<br>SHA256: `FBB02E47E9FC41C5AE0A8F6DE8862A5281B0C0E39D450ECDC4F8E388BC3D48E3` | 已通过 `test` 与 `build`（含 365 项 C2 校验与 7 项 Tier-1 回归测试），推送至 GitHub Release 与 CurseForge |

---

## 相对「网站已上传版 (`43706d0`)」的全部新增修复与改版

### 第四批稳定性与回归修复（2026-12-28 ~ 12-30）

1. **任务假人飞行员不再阻挡玩家睡觉**
   - 新增 `MissionSleepMixin`（已注册至 `sbw_autoland.mixins.json`）：在原版 `SleepStatus` 统计睡眠人数时过滤 `MissionPilotFakePlayer`，避免空中出击编队存在时玩家无法跳过夜晚。
2. **机场拓扑与滑行道防对撞 / 防误吸附修复**
   - `AirportTopology.java`：单向车道索引忽略机位支线（`standId`），让整排停机坪保持连续的对向防撞保护。
   - `TaxiwayGraph.java`：改进相邻跑道脱离判定，防止已位于滑行道/联络道的飞机被误吸附回活跃跑道；脱离路径为空时自动回退至常规路由。
   - `AirportConfig.java`：补全构造函数中起飞起点与滑行道坐标初始化。
3. **战术引擎与空投/打击链路鲁棒性增强**
   - `TacticalAttackEngine.java`：区域净空计时要求至少有一架编队飞机进入阵位，避免未到场即误判清场；修复 `A→B` 轰炸起终点重合时的零向量归一化与无轰炸机时的护航降级重复分配。
   - `AirdropManager.java`：允许 `PHASE_TACTICAL_EXEC` 阶段的受控空投序列正常执行。
   - `CasFlightDirector.java`：武器发射并扣减弹药后正确返回 `true`。
   - 新增 `Tier1BlindTestRegressionTest.java` 回归测试覆盖上述边界条件。

### 第三批改版：极简现代战术平板风前端重做 + 红/蓝圈拉半径画圈（2026-12-28）

1. **打通蓝圈空优 / 红圈清剿 / 侦察天眼「实时拉圈」与服务器半径同步**
   - `C2Server.java`：修复 `snapshot()` 漏传 `PHASE_TACTICAL_EXEC` 战术半径的问题，实时同步 `t.tacticalRadius`（`80m ~ 450m`），并在 `state` 中附加任务类型标签（`蓝圈空优` / `红圈清剿` / `侦察天眼` / `拉线轰炸` 等），让手持战术地图与世界内 01 战略巨幕均能准确显示对应颜色的战术圈。
   - `TacticalStrikeMapScreen.java`：轮盘选择「蓝圈空优 / 红圈清剿 / 侦察天眼」后进入实时拉圈模式，以落点为圆心拖动鼠标预览半透明蓝/红/紫战区圈与动态半径米数（`80~450m`，原地左键默认 `220m`/`200m`），左键确认下达，右键或 `ESC` 取消；同步优化 `A→B 轰炸` 拉线距离提示。
2. **共用地图核心重做（极简现代战术平板风）**
   - `C2Plot.java`：在 JourneyMap 底图上叠加深炭黑压暗层、低对比度坐标网格与交叉刻度；按任务类型分色绘制去重后的透明战术圈与虚线边界；将统一 7×9 十字架替换为带航向的战斗机三角翼、运输机平直翼、王牌空心菱形、地面盾形图标；将实心黑洞选中框改为四角准星括号，并为所有单位标签加上半透明胶囊底板。
3. **联合战术调度台与 Blaze3D 战术环形轮盘**
   - `TacticalStrikeMapScreen.java`：重做悬浮磨砂炭黑顶/底栏（含动态世界比例尺）、左上角信息卡（状态徽章 + 内嵌任务条）、右下角编队胶囊与居中提示条；用原生 Blaze3D `TRIANGLE_STRIP`/`TRIANGLE_FAN` 实现方案 B **战术环形轮盘**，自动按当前可用指令数均分扇区，带外圈色弧、悬停微扩高亮与圆心坐标摘要，彻底消除指令重叠。
4. **世界内 5×3 C2 巨幕全面翻新**
   - `C2DisplayRenderer.java`：`Layer` 新增原生 Alpha 混合与独立压暗层；`01 STRATEGIC` 巨幕补齐现代顶栏、左下角兵力实时摘要卡与右下角图例；`02 READINESS` 巨幕重构为「顶部 4 枚进度条 KPI 卡 + 左侧 3×6 停机坪卡片（超出自动 `+N 更多机位` 永不溢出）+ 右侧活动编队 / 协同单位 Bento 卡片」。

### 第二批热修（2026-12-25）

1. **补齐降落 / 滑跑 / 拉起 / 滑行全阶段姿态同步（消除客户端机头滞后与歪斜）**
   - `AutoLandController.java`：在下滑道进近补齐 `setServerYaw` 与 `setServerPitch`，在着陆滑跑、地形低空拉起、停机坪入位、起飞对准、巡航移交手动、地面滑行等阶段全部补齐 `setServerPitch`。
2. **修复创造模式玩家被死锁/触发空域告警 & 索敌阶段误锁原版同队成员**
   - `EngagementPolicy.java`：
     - `target(Entity e)` 排除创造模式玩家（`!p.isSpectator() && !p.isCreative()`），与 `KuangbiaoNukeManager` 保护策略保持一致，避免创造模式测试机场时被己方战机死锁白炸或触发 C2 空域敌情告警；
     - 新增 `target(Entity source, Entity e)` 重载，在索敌阶段即过滤自身与原版计分板同队成员（`IffIdentifierItem.sameTeam(source, e)`），避免战机先锁队友俯冲放烟炸一遍再判 0 伤。
   - `TacticalAttackManager.java` / `AerialFormationManager.java` / `C2Server.java`：索敌与空域净空检测全部接入 `EngagementPolicy.target(source, e)`。
3. **SEAD 压制补齐可见弹道特效**
   - `AerialFormationManager.java`：`performSeadSuppression` 开火时同步调用 `EngagementPolicy.spawnStrikeVisual(...)`，与战术攻击一致呈现弹道烟迹与落点爆炸粒子/音效。

### 第一批热修（2026-12-24 晚）

1. **消除固定翼“水滴式”诡异机动与起飞机头歪斜**
   - `CasFlightDirector.java`：盘旋/转弯改为基于当前连续 `yRot` 渐进偏航，同步 `setServerYaw` / `setServerPitch` 并增强协调滚转（`±38°`）。
   - `AutoLandController.java`：起飞滑跑低速阶段按当前速度动态限幅横向纠偏（防止低速猛扭机头），巡航转向同步 `setServerYaw` / `setServerPitch`。
   - `MissionPilotFakePlayer.java`：`tick()` 内实时同步假人飞行员的 `yRot / yHeadRot / xRot` 与所驾驶战机一致。
2. **补充战术打击可见弹道与落点爆炸特效**
   - `EngagementPolicy.java` / `TacticalAttackManager.java`：新增 `spawnStrikeVisual()`，发射时绘制烟迹/火焰弹道并在落点播放爆炸粒子与音效。
3. **目标识别简化为「纯白名单 IFF」并支持女仆/假人贴标**
   - `IffIdentifierItem.java` / `SbwAutoLandMod.java`：
     - 注册 `PlayerInteractEvent.EntityInteract` 监听，手持 IFF 识别器右键任意载具/女仆/假人/生物可直接切换友军标记；
     - `hasIdentifier()` 支持通过 Forge `IItemHandler` capability 读取女仆/NPC/载具背包中的 IFF；
     - `sameTeam()` 收紧为仅当双方显式同属一个原版计分板队伍时免伤。
   - `EngagementPolicy.java`：无 IFF、非友军白名单、非己方任务机、不在已登记机场范围内的载具、敌对生物与非创造/旁观玩家一律视为可打击目标。

---

## 涉及改动的文件清单（相对 `43706d0`）

- `src/main/java/com/yn/sbwautoland/AerialFormationManager.java`
- `src/main/java/com/yn/sbwautoland/AutoLandController.java`
- `src/main/java/com/yn/sbwautoland/C2DisplayRenderer.java`
- `src/main/java/com/yn/sbwautoland/C2Plot.java`
- `src/main/java/com/yn/sbwautoland/C2Server.java`
- `src/main/java/com/yn/sbwautoland/CasFlightDirector.java`
- `src/main/java/com/yn/sbwautoland/EngagementPolicy.java`
- `src/main/java/com/yn/sbwautoland/IffIdentifierItem.java`
- `src/main/java/com/yn/sbwautoland/MissionPilotFakePlayer.java`
- `src/main/java/com/yn/sbwautoland/SbwAutoLandMod.java`
- `src/main/java/com/yn/sbwautoland/TacticalAttackManager.java`
- `src/main/java/com/yn/sbwautoland/TacticalStrikeMapScreen.java`

---

## 后续准备更新模组网站（发布 `v0.9.0-beta.2`）时的操作提醒

1. 进游戏实测一轮 J-10 出击 → 攻击 → 返航降落 → 滑行入库，确认无异常；
2. 将 `gradle.properties` 中的 `mod_version` 升级为 `0.9.0-beta.2`；
3. 运行 `.\gradlew.bat test build --no-daemon` 重新打出 `sbw-autoland-0.9.0-beta.2.jar`；
4. 在 `d:\Gemini\sbw-autoland` 执行 `git add -A && git commit` 并 `git push origin main`；
5. 将新的 `build\libs\sbw-autoland-0.9.0-beta.2.jar` 上传至 Modrinth / CurseForge，并直接复制本文件中的修复条目作为新版本更新日志。
