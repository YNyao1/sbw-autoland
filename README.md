# SBW AutoLand (Minecraft 1.20.1 / Forge 47.4.20)

[English](#english) | [中文说明](#中文说明)

---

<a id="english"></a>
## English

Generic multi-runway airport scheduling, prioritized SIPP taxiing, unmanned CAS strike & formation flight, dual-screen C2 tactical command displays, C-130 airdrop sorties, and Qiang-5 "Kuangbiao No.1" stand-off bomb for *Superb Warfare*.

### Build Requirements
- **Java 17** (auto-provisioned via Gradle Toolchains if not installed locally)
- Place the following local mod jars into `libs/` (excluded from Git):
  - `libs/superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar` (required compile/runtime dependency; nested `simplebedrockmodel` & `mae` Jar-in-Jar dependencies are automatically extracted during Gradle configuration)
  - `libs/kotlinforforge-4.12.0-all.jar` (optional, needed for `runClient` / `runServer` with Superb Warfare)

### Common Commands
```bash
# Clean build (produces reobfuscated jar in build/libs/)
./gradlew clean build

# Run all JUnit 5 automated tests
./gradlew test

# Run tests including optional DragonRise model contract test
./gradlew test -PdragonriseJar=/path/to/dragonrise_reforge-1.5.1-release.jar

# Verify the packaged reobf jar (refmap, MANIFEST.MF, SRG bytecode contracts)
./gradlew verifyJar

# Launch dedicated server smoke test
./gradlew runServer
```
### License
This project is licensed under the [MIT License](LICENSE) - Copyright (c) 2026 YNyao.

Please keep the original author credit (YNyao) and repository link when redistributing, modifying, or including this mod in a modpack.
---

<a id="中文说明"></a>
## 中文说明

专为 **Superb Warfare（卓越前线）** 打造的机场调度与无人作战扩展模组（已移除 Carpet 依赖）。支持通用多跑道机场调度、优先 SIPP 滑行寻路、无人 CAS 打击与编队飞行、双屏 C2 战术指挥显示、C-130 空投架次，以及强-5「狂飙一号」防区外炸弹。

### 环境与构建要求
- **Java 17**（如果本地未安装，Gradle Toolchains 会自动配置）
- 将以下前置模组 `.jar` 放入 `libs/` 目录（该目录默认不提交至 Git）：
  - `libs/superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar`（编译与运行必需依赖；内嵌的 `simplebedrockmodel` 与 `mae` 会在 Gradle 配置时自动提取）
  - `libs/kotlinforforge-4.12.0-all.jar`（可选，使用 `runClient` / `runServer` 启动带 Superb Warfare 的测试端时需要）

### 常用命令
```bash
# 清理并构建（混淆后的成品 jar 输出在 build/libs/）
./gradlew clean build

# 运行全部 JUnit 5 自动化测试
./gradlew test

# 运行测试（含可选的 DragonRise 模型契约测试）
./gradlew test -PdragonriseJar=/path/to/dragonrise_reforge-1.5.1-release.jar

# 校验打包后的 jar（refmap、MANIFEST.MF、SRG 字节码契约）
./gradlew verifyJar

# 启动专用服务端冒烟测试
./gradlew runServer
```
### 开源协议与署名
本项目基于 [MIT License](LICENSE) 开源 - Copyright (c) 2026 YNyao。

二次分发、修改或整合包收录请保留原作者署名（YNyao）及原仓库链接。
