# 任务：升级 Forge 1.20.1 附属 Mod `sbw-autoland`（`d:\Gemini\sbw-autoland`）—— 4 大现代机种自动识别 + 分国家武器标注 + 全套差异化战术 + 第 4 类三机编队（AC-130H + 2×MQ-9）实时转火与手动召回

## 一、工作目录与编译安装命令
- 源码目录：`d:\Gemini\sbw-autoland`
- 一键编译命令：`python d:\Gemini\sbw-autoland\build_mod.py`（使用 JDK21 `--release 17` 针对本地 Forge 1.20.1 SRG 映射编译，无需 Gradle）
- 安装目标路径：`F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\sbw-autoland-1.0.0.jar`
- **绝对禁止修改**已经完美跑通的：
  - 五边等待航线、长下滑道、4 秒匀减速刹停、`aircraftEngine` TAIL 钩子；
  - 北半岛机场「西降东起」配置与 10 座 HAS 机堡黄线精确对中倒车入库；
  - JourneyMap 1:1 高清卫星瓦片加载器 `JourneyMapTileLoader.java`。

---

## 二、核心需求：4 大现代固定翼机种自动识别 + 分国家武器标注（排除二战 & 未来战机）

新建 `com.yn.sbwautoland.AircraftCatalog` 类，通过 `ForgeRegistries.ENTITY_TYPES.getKey(vehicle.m_6095_())`（或路径名小写匹配）自动识别每架飞机的 **显示名称、国家阵营、机种分类（1~4）、默认与可选武器挂载清单**：

### 1. 第 1 类 · 隐身制空 / 导弹战机（`CLASS_FIGHTER = 1`）
- **机型与分国家真实武器标注**：
  - 中系：`j20` (J-20)、`j20vtol` (J-20C VTOL)、`j35` (J-35)、`j11` (J-11B)、`j10c` (J-10C)、`j8` (J-8B)、`jf17` (JF-17) → 挂载标注：**`[中] KD-88 / YJ-91 防区外空地导弹`**（底层投射物 `superbwarfare:agm_65` 或 `superbwarfare:ru_3m14_missile`）
  - 美系：`f14` (F-14)、`fa18e` (F/A-18E 超级大黄蜂) → 挂载标注：**`[美] AGM-65 小牛 / AGM-84 防区外导弹`**
  - 欧系：`jas39e` (JAS 39E 鹰狮)、`refaleaa` (Rafale 制空型) → 挂载标注：**`[欧] 流星 / MICA / 空地导弹`**
  - 舰载/其他：`aircraft` (飞鹰型舰载机) → **`[舰载] 防区外空地导弹`**
- **专属三段式电影演出（核心要求！）**：
  1. **防区外齐射**：飞抵距目标 **340~400 格**时对准标点，发射 **2~3 发防区外导弹**（`superbwarfare:agm_65` / `ru_3m14_missile`），聊天栏播报国家+机型+武器名；
  2. **超低空穿烟通场（Show of Force）**：射完不掉头，继续顺着航向**压低到目标点上方 ~28~35 格超低空**，卡在导弹炸响后的瞬间从目标正上方呼啸掠过，边掠过边大仰角拉起疯狂抛洒一长串热诱弹（`FlareDecoyEntity`）；
  3. **顺路压头彩蛋**：如果召唤者（commander）此时距目标 `< 500 格`，飞机在进入攻击航向时优先从「目标背面 → 目标点 → 朝向召唤者」方向切入，实现“穿烟通场后顺势呼啸掠过玩家头顶甩热诱弹”的顶级演出，随后自动返航北半岛机场西降入库！

### 2. 第 2 类 · 多用途打击战机 / 战斗轰炸机（`CLASS_STRIKE = 2`）
- **机型与分国家真实武器标注**（**去掉精确制导**，常规仅保留 **地毯轰炸** 和 **重磅钻地弹轰炸** 两项；**法系阵风 `rafale_c` 保留专属第 3 项特色 `SCALP-EG 风暴阴影巡航导弹`**）：
  - 法系 `rafale_c` / `refale` (阵风 Rafale C F3)：
    - 地毯轰炸：**`[法] 6×MK-82 连投地毯轰炸`** (`superbwarfare:mk_82`)
    - 重磅钻地：**`[法] MK-84 (2000磅) 重磅钻地弹`** (`superbwarfare:mk_84`)
    - **专属特色**：**`[法] SCALP-EG 风暴阴影隐身巡航导弹`**（动态查找 `ultimaratio:scalp_eg`，若不存在回退 `superbwarfare:ru_3m14_missile`）——在距目标 **450~550 格超远距离**发射，发射瞬间向召唤者聊天栏发送醒目战报：`§d[CAS 战报] ✈ 阵风战机已在防区外 500m 发射 SCALP-EG「风暴阴影」隐身巡航导弹！`，射完直接甩热诱弹拉起返航！
  - 美系 `f15e` (F-15E 攻击鹰)、`f16c` (F-16C 战隼)：
    - 地毯轰炸：**`[美] 6×MK-82 自由落体航弹`** (`superbwarfare:mk_82`)
    - 重磅钻地：**`[美] GBU-24 宝石路 III 重磅钻地弹`**（动态查找 `dragonrise_reforge:gbu_24`，回退 `superbwarfare:mk_84`）
  - 中系 `j16` / `j_16` (J-16)、`j15t` (J-15T)、`j10` (J-10)：
    - 地毯轰炸：**`[中] 6×250kg 航空炸弹连投`** (`superbwarfare:mk_82`)
    - 重磅钻地：**`[中] 500kg/1000kg 重磅钻地航弹`** (`superbwarfare:mk_84`)
  - 俄系 `su24m` (Su-24M 击剑手)：
    - 地毯轰炸：**`[俄] 6×FAB-250 航弹连投`** (`superbwarfare:mk_82`)
    - 重磅钻地：**`[俄] KAB-1500 重磅钻地航弹`** (`superbwarfare:mk_84`)

### 3. 第 3 类 · 专职近距对地攻击机（`CLASS_CAS = 3`）
- **机型与分国家武器标注**：
  - 美系 `a_10a` (A-10A 雷电II)：**`[美] 30mm GAU-8 机炮 + 火蛇70mm火箭弹 -> MK-82 投弹`**（可选附加 `AGM-65 小牛`）
  - 美系 `av8b` (AV-8B 鹞式)：**`[美] 25mm GAU-12 机炮 + Hydra-70 火箭弹 -> 500kg 投弹`**
  - 中系 `q5` (Q-5 强五)：**`[中] 30mm 机炮 + 70mm 火箭弹齐射 -> 500kg 投弹`**
- **专属两轮紧凑舔地演出（核心要求！）**：
  - **第一轮（低空俯冲混合舔地）**：飞抵目标外 ~260 格时压低机头做 **16°~20° 俯冲**，对准目标同时密集倾泻 **`SmallCannonShellEntity`（高射速 30mm 机炮曳光弹雨）+ `SmallRocketEntity`（10~14 发 70mm 火箭弹尾烟齐射）**；飞抵目标前 ~55 格 / 离地 ~28 格时拉起并甩热诱弹，绕一个约 220 格半径的回环；
  - **第二轮（水平低空投弹收尾）**：绕回对准目标后以 **水平低空（目标上方 ~45 格）** 掠过，投放 **2×MK-82 / 500kg 航弹** 清场，再次拉起甩热诱弹，自动返航北半岛机场西降入库！

### 4. 第 4 类 · 空中炮艇 & 察打无人机三机混合编队（`CLASS_GUNSHIP_ORBIT = 4`）
- **机型**：`ac_130h` / `ac130` (AC-130H 空中炮艇) + `mq9_reaper` (MQ-9 死神察打无人机)
- **三机编队核心要求（重点实验！）**：
  1. **支持单机出击，更支持一键发起「三机编队压制（1× AC-130H 长机 + 2× MQ-9 死神僚机）」**：
     - 扫描北半岛机场机库/跑道上空闲的 `AC-130H`（最多 1 架作长机）和 `MQ-9 Reaper`（最多 2 架作僚机，如果机库只有 1 架 MQ-9 或只有 AC-130 也能优雅兼容出击！）；
     - **跑道依次错峰出库起飞（绝不追尾撞机！）**：长机 `AC-130H` 立即出库上跑道东头起飞（`launchDelayTicks = 0`）；僚机 `MQ-9 #1` 延迟 `130 ticks`（6.5 秒）紧随其后滑上跑道起飞；僚机 `MQ-9 #2` 延迟 `260 ticks`（13 秒）紧随其后起飞；
  2. **三机错层盘旋压制（直到手动召回才返航！）**：
     - 三架飞机全部飞赴标点 `(tx, tz)` 上空并保持**高度错层防撞**：长机 AC-130H 在 `Y = max(155, ty + 82)`、半径 `175` 格绕圈；MQ-9 #1 在 `Y = max(178, ty + 105)`、半径 `205` 格（相位滞后 120°）；MQ-9 #2 在 `Y = max(194, ty + 120)`、半径 `205` 格（相位滞后 240°）；
     - 盘旋期间持续倾泻各自真实特色火力：
       - **AC-130H**：循环交替倾泻 **`105mm 榴弹炮` (`superbwarfare:cannon_shell`) + `40mm 博福斯连射` + `25mm 加特林弹幕` (`superbwarfare:small_cannon_shell`)**；
       - **MQ-9 死神**：周期精准点射 **`AGM-114 地狱火` (`superbwarfare:agm_65`)** 与 **`GBU-12 激光制导炸弹` (`superbwarfare:mk_82`)**；
     - **无限持续盘旋**（不自动结束），直到玩家手动下达召回命令！
  3. **盘旋中途随时临时改攻击目标（动态转火 Retargeting！）**：
     - 当第 4 类盘旋机/三机编队正在目标区盘旋时：
       - 在战术地图上点击新坐标并点 **「🎯 转移盘旋目标」** 按钮（或手持激光笔 Shift+左键 / 新增指令 `/autoland retarget <x> <z>`，以及激光笔在有盘旋编队时提供便捷转火方式），立刻向服务端发送 `RetargetOrbitPacket`；
       - 编队内所有正在盘旋的飞机立刻把盘旋圆心和火力落点平滑切换至新坐标，聊天栏播报：`§b[编队战报] 收到新目标 (X, Z)！AC-130H + MQ-9 编队正在转移阵位并重新锁定火力！`；
  4. **手动召回返航 + 齐抛热诱弹 + 错峰排队降落入库**：
     - 在战术地图点击 **「✈ 召回盘旋编队返航」**（或输入 `/autoland rtb`）：
       - 正在盘旋的 AC-130H 和 MQ-9 **立刻齐抛一长串热诱弹（`FlareDecoyEntity`）**，聊天栏播报返航；
       - 为防止三架飞机同时挤进西海面跑道撞机，僚机 #1、#2 分别在五边外侧多盘旋延迟 `160 ticks` / `320 ticks` 后再依次切入下滑道，三架飞机井然有序地依次着陆、刹停、各自滑回原机库精准居中倒车入库、假人全部下线！

---

## 三、UI 与遥测升级要求
1. **`MapTelemetryPacket` 升级**：
   - 每个机堡不仅同步 `hangarStates[i]`（0空/1待命/2任务中），还同步 `hangarAircraftNames[i]`（例如 `"J-35 [第1类]"`、`"Rafale C [第2类]"`、`"A-10A [第3类]"`、`"AC-130H [第4类]"`）和 `hangarAircraftClasses[i]`（0~4），以及当前是否有活跃的盘旋编队 `hasActiveOrbitFormation`！
2. **`TacticalStrikeMapScreen` 升级**：
   - 选中具体机库时，自动根据该机库的机型分类动态显示对应国家的真实武器挂载选项（例如选了阵风显示 `SCALP-EG 风暴阴影` / `地毯轰炸` / `MK-84`；选了 J-35 显示 `[中] 防区外导弹+穿烟通场`；选了 A-10A 显示 `[美] 两轮混合舔地`）；
   - 新增两个醒目编队控制按钮：
     - **「✈ 派第4类三机编队 (AC-130+2×MQ-9)」**：一键唤醒机库里的 AC-130H + 2×MQ-9 依次起飞奔袭盘旋；
     - 当有盘旋编队在空中时，显示 **「🎯 转移盘旋目标」**（将盘旋编队转火到你刚点的新坐标）和 **「✈ 召回编队返航(抛热诱)」**！
3. **指令补全 (`AutoLandCommand`)**：
   - 保留 `/autoland kit`、`/autoland abort`、`/autoland list`、`/autoland reload`、`/autoland stop`、`/autoland add <name>`；
   - 新增 `/autoland rtb`（召回所有盘旋编队，抛热诱返航入库）和 `/autoland formation <x> <z>`（直接用指令呼叫 AC-130 + 2×MQ-9 编队）。
4. **排除二战与未来战机**：
   - 在 `AircraftCatalog` 中显式忽略 `ju_87`、`f4u`、`camel`、`tom_6`、`kv_16`、`tjgc`、`spacebag`、`ik_locust`、`ik_fightcat`，不参与自动选机。

---

## 四、验收标准
1. 运行 `python d:\Gemini\sbw-autoland\build_mod.py` 必须 **0 error 编译通过**；
2. 将编译产物 `d:\Gemini\sbw-autoland\build\sbw-autoland-1.0.0.jar` 复制安装到 `F:\MC\.minecraft\versions\1.20.1-Forge_47.4.20\mods\sbw-autoland-1.0.0.jar`；
3. 检查 jar 内所有 `.class`、资源文件、`MANIFEST.MF`、`sbw_autoland.mixins.json` 完整无缺，并输出简明的改动清单与测试指南。
