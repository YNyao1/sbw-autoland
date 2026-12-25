# `sbw-autoland` 修复与版本差异日志（CHANGELOG）

> 本文件用于精确记录 **当前本地工作区 / 游戏 `mods/` 版本** 与 **已上传至 GitHub / Modrinth 网站版本** 之间的全部差异，方便本人与后续会话快速核对，避免版本混淆。

---

## 版本对照总览

| 版本阶段 | 对应位置 / 标识 | 产物与校验 | 状态 |
| :--- | :--- | :--- | :--- |
| **网站已上传基线 (`v0.9.0-beta.1`)** | GitHub `YNyao1/sbw-autoland@main` (`43706d0`) / Modrinth 首发包 | 2026-12-24 19:50 上传版（约 `848 KB`） | 已上传至模组网站与 GitHub |
| **当前本地最新版 (`v0.9.0-beta.1` 本地热修封存版，建议下次发 `v0.9.0-beta.2`)** | `d:\Gemini\sbw-autoland` 本地 `main` 分支（领先远程 1 个 commit）<br>已构建并部署至 `F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\sbw-autoland-0.9.0-beta.1.jar` | `851,460` 字节<br>SHA256: `3A008963AAE306F0C95A8792152F5DC2F5DE76F29A08E4AF72F8B1EEDDAF49B1` | 已通过 `test`、`build` 与 `verifyJar`（365 项 C2 校验 + 字节码/refmap 校验），**已本地 `git commit` 封存，尚未推送 GitHub / 尚未重新上传模组网站** |

---

## 相对「网站已上传版 (`43706d0`)」的全部新增修复（共 9 个文件，+167 / -58 行）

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
- `src/main/java/com/yn/sbwautoland/C2Server.java`
- `src/main/java/com/yn/sbwautoland/CasFlightDirector.java`
- `src/main/java/com/yn/sbwautoland/EngagementPolicy.java`
- `src/main/java/com/yn/sbwautoland/IffIdentifierItem.java`
- `src/main/java/com/yn/sbwautoland/MissionPilotFakePlayer.java`
- `src/main/java/com/yn/sbwautoland/SbwAutoLandMod.java`
- `src/main/java/com/yn/sbwautoland/TacticalAttackManager.java`

---

## 后续准备更新模组网站（发布 `v0.9.0-beta.2`）时的操作提醒

1. 进游戏实测一轮 J-10 出击 → 攻击 → 返航降落 → 滑行入库，确认无异常；
2. 将 `gradle.properties` 中的 `mod_version` 升级为 `0.9.0-beta.2`；
3. 运行 `.\gradlew.bat test build --no-daemon` 重新打出 `sbw-autoland-0.9.0-beta.2.jar`；
4. 在 `d:\Gemini\sbw-autoland` 执行 `git add -A && git commit` 并 `git push origin main`；
5. 将新的 `build\libs\sbw-autoland-0.9.0-beta.2.jar` 上传至 Modrinth / CurseForge，并直接复制本文件中的修复条目作为新版本更新日志。
