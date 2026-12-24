# `sbw-autoland` C-130 空投系统 3 个实测 Bug 根治任务书

## 工程与编译信息
- 源码目录：`d:\Gemini\sbw-autoland`
- 一键编译命令：`python d:\Gemini\sbw-autoland\build_mod.py`
- 安装目标路径：`F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\sbw-autoland-1.0.0.jar`
- 关键参考 Mod jar（位于 `F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\`）：
  - `superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar`
  - `ashvehicle-1.20.1-4.6-8.9.jar`
  - `[车万女仆] touhoulittlemaid-1.5.3-forge+mc1.20.1.jar`
- JDK `javap`：`D:\Android\jdk21\bin\javap.exe`

---

## 必须 100% 根治的 3 个实测 Bug

### Bug 1：降落伞图层太高（在车子下面仰看，降落伞会把车子挡住）
- **现行代码**：`d:\Gemini\sbw-autoland\src\main\java\com\yn\sbwautoland\ParachuteClientRenderer.java`
- **根因**：当前使用了 `RenderType.m_286086_()`（即 `RenderType.debugQuads()`），该 RenderType 关闭了深度测试（`NO_DEPTH_TEST`），导致降落伞透视盖在所有载具和方块前面。
- **修复要求**：
  1. 替换为开启正常深度测试（`LEQUAL_DEPTH_TEST`）的标准实体 `RenderType`（例如 `RenderType.m_110458_(new ResourceLocation("minecraft", "textures/misc/white.png"))` 即 `entityCutoutNoCull` 或 `entityTranslucent`，注意核对 1.20.1 是否有 `textures/misc/white.png` 或使用 `textures/block/white_concrete.png` / `textures/block/green_wool.png` 等必定存在的原版贴图，绝不能出现紫黑块！）；
  2. 按对应 `VertexFormat`（`NEW_ENTITY`）补全 `vertex -> color -> uv -> overlayCoords(OverlayTexture.f_118083_) -> uv2(LightTexture.f_109866_ 或世界实际亮度) -> normal -> endVertex`；
  3. 伞绳同样保证开启深度测试（`RenderType.m_110504_()` 是 `lines()`，确认其深度测试状态，确保伞绳也不会穿透车身）；
  4. 保证从车底往上仰看时，车体严严实实遮挡住上方降落伞，绝不穿层。

### Bug 2：空降车万女仆时，刚降落一点点女仆就直接瞬移到玩家身边
- **现行代码**：`d:\Gemini\sbw-autoland\src\main\java\com\yn\sbwautoland\AirdropManager.java`
- **根因**：仅调用 `setHomeModeEnable(true)` 不足以阻止车万女仆（`EntityMaid`）的 Brain 行为（如 `MaidFollowOwnerTask` / `teleportToOwner`）在离主人较远时瞬间传送回主人身边。
- **修复要求**：
  1. 用 `javap -c` 检查 `[车万女仆] touhoulittlemaid-1.5.3-forge+mc1.20.1.jar` 中 `EntityMaid.teleportToOwner`、`canTeleportTo` 以及 `MaidFollowOwnerTask` 的精确逻辑；
  2. 在 `sbw-autoland` 中新增一个针对 `EntityMaid`（或 `Entity.m_6021_` / `EntityMaid.teleportToOwner`）的可靠拦截机制：
     - **注意编译零耦合与可选 Mixin**：如果加针对 `EntityMaid` 的 Mixin，需在 `sbw_autoland.mixins.json` 保持 `"required": false` 且 `defaultRequire: 0`，或者检查 `build_mod.py` 是否需要把 `touhoulittlemaid` jar 加入编译 classpath（或使用 `@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid")` + `remap = false` 零硬依赖！）；
     - 只要女仆处于 `AirdropManager.isMaidTeleportLocked(UUID)`（在货舱、在系留步战车内、或在伞降过程中），`teleportToOwner`（以及任何 follow-owner 瞬移路径）直接 `cir.setReturnValue(false)` 拦截！
  3. 同时检查 `shouldLeaveMountOrSitForDanger()`，在空投/货舱锁定期间也返回 `false`，防止女仆在高空受惊自己跳出布拉德利或 C-130！
  4. 落地后（`unlockMaidAfterLanding`）立刻解除锁定，让后排下车的步兵女仆正常跟随/作战。

### Bug 3：输入 `/autoland loadcargo` 把步战车装进 C-130 后，飞机被一股莫名的力量往后拖飞不见了
- **现行代码**：`d:\Gemini\sbw-autoland\src\main\java\com\yn\sbwautoland\AirdropManager.java`
- **根因排查方向**：
  1. 用 `javap -c` 重点检查两处：
     - `ashvehicle-1.20.1-4.6-8.9.jar` 中的 `Aru.Aru.ashvehicle.mixin.EntityCollisionMixin`（它会劫持站在 SBW 载具 OBB 上的实体碰撞并施加移动/平台跟随！）；
     - `superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar` 中 `VehicleEntity` 的 OBB 碰撞、推挤（`m_7334_` / `push` / `collide` / `checkInsideBlocks` / `VehicleEntity.tick` 里的碰撞排斥力）。
  2. 原因很可能是：布拉德利（宽 3.50）与 C-130 货舱（净宽 3.38）的 OBB 重叠，每 tick 产生巨大的排斥力或动量传递作用在 C-130 上（或者 C-130 自身在 `EntityCollisionMixin` 里把布拉德利当成了平台/障碍物产生反馈推力！）。
  3. **修复要求**：
     - 彻底切断**系留中的步战车**与**母机 C-130**（以及世界上其他实体）之间的一切物理碰撞、推挤、OBB 排斥力！
     - 必要时：
       - 系留期间对步战车设置 `f_19794_ = true`（`noPhysics`），且在 `Entity.m_7334_(Entity)`（`push`）以及 SBW 的 OBB 碰撞检测/排斥处（通过 Mixin 检查 `AirdropManager.isCargoTethered(uuid)`）直接跳过系留载具，使其在货舱中变为纯粹的视觉+乘客载体，对母机产生 **0 牛顿**反作用力！
       - 注意客户端渲染同步与位置平滑（防止步战车在客户端乱闪或掉出货舱）；
       - 滑出尾门并正式脱离进入伞降后，立刻恢复 `f_19794_ = false`（恢复正常碰撞与重力）。

---

## 验收标准
1. 跑 `python d:\Gemini\sbw-autoland\build_mod.py` 0 错误通过；
2. 复制 `d:\Gemini\sbw-autoland\build\sbw-autoland-1.0.0.jar` 覆盖安装到 `F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\sbw-autoland-1.0.0.jar`；
3. 检查 `sbw_autoland.mixins.json` 中所有新增 Mixin 均已正确注册且签名与 SRG 完全匹配；
4. 完成后输出简明扼要的根因与修复总结。
