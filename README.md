# SBW AutoLand (Minecraft 1.20.1 / Forge 47.4.20)

Generic multi-runway airport scheduling, prioritized SIPP taxiing, unmanned CAS strike & formation flight, dual-screen C2 tactical command displays, C-130 airdrop sorties, and Qiang-5 "Kuangbiao No.1" stand-off bomb for **Superb Warfare**.

## Build Requirements

- **Java 17** (auto-provisioned via Gradle Toolchains if not installed locally)
- Place the following local mod jars into `libs/` (excluded from Git):
  - `libs/superbwarfare-0.8.9.2-mc1.20.1-65d985a64-all.jar` (required compile/runtime dependency; nested `simplebedrockmodel` & `mae` Jar-in-Jar dependencies are automatically extracted during Gradle configuration)
  - `libs/kotlinforforge-4.12.0-all.jar` (optional, needed for `runClient` / `runServer` with Superb Warfare)

## Common Commands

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
