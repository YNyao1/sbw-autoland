package com.yn.sbwautoland;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Comprehensive deterministic test suite & 2D trace exporter for {@link AerialFormationEngine}.
 * Covers all 8 formation shapes, Hungarian min-cost leader switching, mid-flight retargeting,
 * forward SEAD pre-release, opposing ping-pong takeoffs, timeout failsafe, and solo bypass.
 */
public final class AerialFormationTest {

    private static final class SimPlane {
        final UUID id = UUID.randomUUID();
        final String label;
        final int slot;
        final AerialFormationEngine.Role role;
        final long takeoffTick;
        final double cruiseSpeed;
        final double maxSpeed;
        final double releaseDist;

        boolean airborne;
        boolean alive = true;
        boolean preReleased = false;
        boolean flares = false;
        String tactic = "NONE";
        double x, y, z;
        double vx, vy, vz;
        double headingDeg;

        SimPlane(String label, int slot, AerialFormationEngine.Role role, long takeoffTick,
                 double startX, double startY, double startZ, double headingDeg,
                 double cruiseSpeed, double maxSpeed, double releaseDist) {
            this.label = label;
            this.slot = slot;
            this.role = role;
            this.takeoffTick = takeoffTick;
            this.x = startX;
            this.y = startY;
            this.z = startZ;
            this.headingDeg = headingDeg;
            this.cruiseSpeed = cruiseSpeed;
            this.maxSpeed = maxSpeed;
            this.releaseDist = releaseDist;
        }

        void launch() {
            this.airborne = true;
            double rad = Math.toRadians(headingDeg);
            this.vx = -Math.sin(rad) * 1.65;
            this.vz = Math.cos(rad) * 1.65;
            this.vy = 0.0;
        }

        void stepFly(double aimX, double aimY, double aimZ, double targetSpeed, double pitchLimitDeg) {
            double dx = aimX - x;
            double dz = aimZ - z;
            double len = Math.hypot(dx, dz);
            double desiredHeading = len > 1e-3 ? Math.toDegrees(Math.atan2(-dx, dz)) : headingDeg;
            double curHeading = Math.hypot(vx, vz) < 0.1 ? headingDeg : Math.toDegrees(Math.atan2(-vx, vz));
            double err = AerialFormationEngine.wrapDegrees(desiredHeading - curHeading);
            double turnRate = targetSpeed > 3.0 ? 2.0 : 3.0;
            double turn = Math.max(-turnRate, Math.min(turnRate, err));
            double newHeading = curHeading + turn;
            double rad = Math.toRadians(newHeading);

            double curH = Math.hypot(vx, vz);
            double newH = lerp(0.15, Math.max(curH, targetSpeed * 0.75), targetSpeed);
            vx = -Math.sin(rad) * newH;
            vz = Math.cos(rad) * newH;

            double maxVert = targetSpeed * Math.tan(Math.toRadians(pitchLimitDeg));
            double vert = Math.max(-maxVert, Math.min(maxVert, (aimY - y) * 0.055));
            vy = vy + (vert - vy) * 0.22;

            headingDeg = newHeading;
            x += vx;
            y += vy;
            z += vz;
        }

        AerialFormationEngine.MemberState toState() {
            return new AerialFormationEngine.MemberState(
                    id, slot, role, airborne, x, y, z, vx, vz, headingDeg,
                    cruiseSpeed, maxSpeed, releaseDist);
        }

        private static double lerp(double t, double a, double b) { return a + (b - a) * t; }
    }

    @FunctionalInterface
    private interface EventHook {
        void onTick(int tick, int ingressTick, AerialFormationEngine engine, UUID fid, List<SimPlane> planes);
    }

    private record ScenarioResult(
            String key,
            String title,
            String subtitle,
            AerialFormationEngine.RendezvousZone rz,
            double airportX, double airportZ,
            double targetX, double targetY, double targetZ,
            double target2X, double target2Z, // optional retarget marker
            int ingressTick,
            int releaseTick,
            double min3dSeparation,
            double steadyMaxSlotError,
            List<SimPlane> planes,
            List<String> framesJson
    ) {}

    public static void main(String[] args) throws IOException {
        List<ScenarioResult> exported = new ArrayList<>();
        exported.add(runFingerFourScenario(true));
        exported.add(runTransportEscortScenario(true));
        exported.add(runMultiTransportHeavyPackage(true));
        exported.add(runStrikePackageSeadEscort(true));
        exported.add(runGunshipDroneScenario(true));
        exported.add(runRetargetAndHungarianLeaderSwap(true));
        exported.add(runOpposingPingPongSixShip(true));
        exported.add(runNuclearStrikeEscortPackage(true));
        runTimeoutFailsafeScenario();
        runSoloBypassScenario();
        runHungarianOptimalityCheck();

        System.out.println("ALL 11 AERIAL FORMATION TESTS PASSED!");
        for (ScenarioResult r : exported) {
            System.out.printf(Locale.ROOT, "  [%-14s] ingress@t=%-4d release@t=%-4d min3dSep=%5.1fm steadySlotErr=%4.1fm%n",
                    r.key, r.ingressTick, r.releaseTick, r.min3dSeparation, r.steadyMaxSlotError);
        }

        for (int i = 0; i < args.length - 1; i++) {
            if ("--export-json".equals(args[i])) {
                exportJson(Path.of(args[i + 1]), exported);
                System.out.println("Exported " + exported.size() + " simulation traces to " + args[i + 1]);
            }
        }
    }

    private static ScenarioResult runFingerFourScenario(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 4, 0, 0, 1, 0, 140, 1850, 70, 920, false);

        List<SimPlane> planes = List.of(
                new SimPlane("J-20 #1", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("J-20 #2", 1, AerialFormationEngine.Role.FIGHTER, 65, 140, 142, 35, -90, 1.80, 2.45, 560),
                new SimPlane("J-16 #3", 2, AerialFormationEngine.Role.FIGHTER, 140, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("J-16 #4", 3, AerialFormationEngine.Role.FIGHTER, 210, 140, 142, 35, -90, 1.80, 2.45, 560)
        );
        ScenarioResult res = simulate("finger4", "1. 四机手指编队",
                "RW-N/RW-S 错峰离地 → 外围 Orbit Vector Field 错层盘旋集结 → 切线出击 → 四机手指阵巡航",
                engine, fid, 0, 0, 1850, 70, 920, Double.NaN, Double.NaN, planes, null, record);
        check(res.ingressTick > 210 && res.releaseTick > res.ingressTick + 200, "Finger-4 lifecycle invalid");
        check(res.min3dSeparation >= 10.0, "Finger-4 min3dSep too small: " + res.min3dSeparation);
        check(res.steadyMaxSlotError <= 25.0, "Finger-4 slot error too large: " + res.steadyMaxSlotError);
        return res;
    }

    private static ScenarioResult runTransportEscortScenario(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 3, 0, 0, 1, 0, 140, 1700, 70, -980, false);

        List<SimPlane> planes = List.of(
                new SimPlane("J-16 护航A", 0, AerialFormationEngine.Role.STRIKE, 0, 140, 142, 35, -90, 1.80, 2.45, 520),
                new SimPlane("C-130 主机", 1, AerialFormationEngine.Role.TRANSPORT, 55, 140, 142, -35, -90, 1.55, 1.85, 420),
                new SimPlane("J-16 护航B", 2, AerialFormationEngine.Role.STRIKE, 130, 140, 142, 35, -90, 1.80, 2.45, 520)
        );
        ScenarioResult res = simulate("escort", "2. 轻型空投护航",
                "J-16 先起飞盘旋等 C-130 → C-130 离地自动接管长机 → 全队降速 1.55 构成两翼护航阵",
                engine, fid, 0, 0, 1700, 70, -980, Double.NaN, Double.NaN, planes, null, record);
        check(engine.get(fid).shape == AerialFormationEngine.Shape.TRANSPORT_ESCORT, "Expected TRANSPORT_ESCORT");
        check(planes.get(1).id.equals(engine.get(fid).leaderId), "C-130 must be leader");
        check(res.min3dSeparation >= 10.0, "Escort min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runMultiTransportHeavyPackage(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 6, 0, 0, 1, 0, 140, 2200, 70, 880, false);

        List<SimPlane> planes = List.of(
                new SimPlane("C-130 #1 (领航)", 0, AerialFormationEngine.Role.TRANSPORT, 0, 140, 142, -35, -90, 1.55, 1.85, 420),
                new SimPlane("J-35 近护右", 1, AerialFormationEngine.Role.STRIKE, 55, 140, 142, 35, -90, 1.80, 2.45, 520),
                new SimPlane("C-130 #2 (纵列)", 2, AerialFormationEngine.Role.TRANSPORT, 110, 140, 142, -35, -90, 1.55, 1.85, 420),
                new SimPlane("J-35 近护左", 3, AerialFormationEngine.Role.STRIKE, 155, 140, 142, 35, -90, 1.80, 2.45, 520),
                new SimPlane("J-20 高空CAP-1", 4, AerialFormationEngine.Role.FIGHTER, 210, 140, 142, 35, -90, 1.80, 2.45, 560),
                new SimPlane("J-20 高空CAP-2", 5, AerialFormationEngine.Role.FIGHTER, 265, 140, 142, 35, -90, 1.80, 2.45, 560)
        );
        ScenarioResult res = simulate("heavy_airlift", "3. 重装集群双层护航 (6机)",
                "2× C-130 纵列梯队 + 2× J-35 近翼护航 + 2× J-20 顶部 +50m 高空制空掩护",
                engine, fid, 0, 0, 2200, 70, 880, Double.NaN, Double.NaN, planes, null, record);
        check(engine.get(fid).shape == AerialFormationEngine.Shape.MULTI_TRANSPORT_ESCORT, "Expected MULTI_TRANSPORT_ESCORT");
        check(planes.get(0).id.equals(engine.get(fid).leaderId), "Lead C-130 must be leader");
        check(res.min3dSeparation >= 10.0, "Heavy airlift min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runStrikePackageSeadEscort(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 3, 0, 0, 1, 0, 140, 2100, 70, 700, false);

        List<SimPlane> planes = List.of(
                new SimPlane("J-20 前导SEAD-1", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, 35, -90, 1.85, 2.45, 540),
                new SimPlane("B-2 / 强击主攻", 1, AerialFormationEngine.Role.BOMBER, 60, 140, 142, -35, -90, 1.66, 2.00, 520),
                new SimPlane("J-20 前导SEAD-2", 2, AerialFormationEngine.Role.FIGHTER, 120, 140, 142, 35, -90, 1.85, 2.45, 540)
        );
        ScenarioResult res = simulate("sead_package", "4. 打击包前导 SEAD 护航",
                "主攻机自动任核心长机 → 2× J-20 排在前导两翼 (+42m) 开路 → 距目标 ~760m 提前脱离冲锋压制防空",
                engine, fid, 0, 0, 2100, 70, 700, Double.NaN, Double.NaN, planes, null, record);
        check(engine.get(fid).shape == AerialFormationEngine.Shape.STRIKE_PACKAGE_ESCORT, "Expected STRIKE_PACKAGE_ESCORT");
        check(planes.get(1).id.equals(engine.get(fid).leaderId), "Bomber/strike core must be leader");
        check(planes.get(0).preReleased && planes.get(2).preReleased, "Forward SEAD escorts must pre-release ahead of strike core");
        check(res.min3dSeparation >= 10.0, "SEAD package min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runGunshipDroneScenario(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 3, 0, 0, 1, 0, 140, 1750, 70, -760, false);

        List<SimPlane> planes = List.of(
                new SimPlane("AC-130 炮艇长机", 0, AerialFormationEngine.Role.GUNSHIP, 0, 140, 142, -35, -90, 1.50, 1.85, 520),
                new SimPlane("MQ-9 死神 #1", 1, AerialFormationEngine.Role.DRONE, 80, 140, 142, 35, -90, 1.45, 1.85, 520),
                new SimPlane("MQ-9 死神 #2", 2, AerialFormationEngine.Role.DRONE, 160, 140, 142, 35, -90, 1.45, 1.85, 520)
        );
        ScenarioResult res = simulate("gunship_drone", "5. 炮艇机 + 无人机混编",
                "AC-130 长机 + 2× MQ-9 无人机外围集结 → 低速 1.45 错层翼伴飞 → 抵近展开压制",
                engine, fid, 0, 0, 1750, 70, -760, Double.NaN, Double.NaN, planes, null, record);
        check(engine.get(fid).shape == AerialFormationEngine.Shape.GUNSHIP_DRONE_ESCORT, "Expected GUNSHIP_DRONE_ESCORT");
        check(planes.get(0).id.equals(engine.get(fid).leaderId), "AC-130 gunship must be leader");
        check(res.min3dSeparation >= 10.0, "Gunship/drone min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runRetargetAndHungarianLeaderSwap(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 4, 0, 0, 1, 0, 140, 2100, 70, 950, false);

        List<SimPlane> planes = List.of(
                new SimPlane("J-20 #1", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, -35, -90, 1.80, 2.45, 540),
                new SimPlane("J-20 #2", 1, AerialFormationEngine.Role.FIGHTER, 60, 140, 142, 35, -90, 1.80, 2.45, 540),
                new SimPlane("J-20 #3 (★接管)", 2, AerialFormationEngine.Role.FIGHTER, 120, 140, 142, -35, -90, 1.80, 2.45, 540),
                new SimPlane("J-20 #4", 3, AerialFormationEngine.Role.FIGHTER, 180, 140, 142, 35, -90, 1.80, 2.45, 540)
        );

        double newTgtX = 1150, newTgtZ = -950;
        EventHook hook = (tick, ingressTick, eng, id, ps) -> {
            if (ingressTick >= 0 && tick == ingressTick + 180) {
                // Commander clicks "设为长机 ★" on #3!
                eng.setLeader(id, ps.get(2).id);
            }
            if (ingressTick >= 0 && tick == ingressTick + 320) {
                // Commander retargets 120 deg north mid-flight!
                eng.retarget(id, newTgtX, 70, newTgtZ, false);
            }
        };

        ScenarioResult res = simulate("retarget_swap", "6. 动态换长机 + 120° 改目标回转",
                "航渡中途手动指定 #3 为长机（匈牙利最小成本+三次样条平滑重排），随后目标北移 120° 全队同步大回转",
                engine, fid, 0, 0, 2100, 70, 950, newTgtX, newTgtZ, planes, hook, record);
        check(planes.get(2).id.equals(engine.get(fid).leaderId), "Pinned leader #3 must remain leader");
        check(res.releaseTick > res.ingressTick + 450, "Formation must turn and reach new northern target");
        check(res.min3dSeparation >= 10.0, "Retarget+swap min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runOpposingPingPongSixShip(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 6, 0, 0, 1, 0, 140, 1950, 70, 820, false);

        // 3 jets take off East (-90 deg), 3 jets take off West (+90 deg) in alternating ping-pong waves!
        List<SimPlane> planes = List.of(
                new SimPlane("东起 #1", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("西起 #2", 1, AerialFormationEngine.Role.FIGHTER, 45, -140, 142, 35, 90, 1.80, 2.45, 560),
                new SimPlane("东起 #3", 2, AerialFormationEngine.Role.FIGHTER, 95, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("西起 #4", 3, AerialFormationEngine.Role.FIGHTER, 145, -140, 142, 35, 90, 1.80, 2.45, 560),
                new SimPlane("东起 #5", 4, AerialFormationEngine.Role.FIGHTER, 195, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("西起 #6", 5, AerialFormationEngine.Role.FIGHTER, 245, -140, 142, 35, 90, 1.80, 2.45, 560)
        );
        ScenarioResult res = simulate("pingpong6", "7. 对向乒乓起飞 6 机集结",
                "同一编队 3 架东起 + 3 架西起反向离地 → 外围集合圈错层防撞汇入 → 6 机大编队切线出击",
                engine, fid, 0, 0, 1950, 70, 820, Double.NaN, Double.NaN, planes, null, record);
        check(res.ingressTick > 245 && res.releaseTick > res.ingressTick + 200, "Ping-pong 6-ship lifecycle invalid");
        check(res.min3dSeparation >= 10.0, "Ping-pong 6-ship min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static ScenarioResult runNuclearStrikeEscortPackage(boolean record) {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        double targetX = 2250, targetY = 70, targetZ = 680;
        engine.registerFormation(fid, 3, 0, 0, 1, 0, 140, targetX, targetY, targetZ, false);

        List<SimPlane> planes = List.of(
                new SimPlane("Q-5 强-5 (狂飙一号)", 0, AerialFormationEngine.Role.NUKE_STRIKER, 0, 140, 142, -35, -90, 2.15, 2.45, 500),
                new SimPlane("J-20 护航SEAD-1", 1, AerialFormationEngine.Role.FIGHTER, 65, 140, 142, 35, -90, 2.15, 2.45, 500),
                new SimPlane("J-16 护航SEAD-2", 2, AerialFormationEngine.Role.FIGHTER, 130, 140, 142, 35, -90, 2.15, 2.45, 500)
        );

        final boolean[] sawDecoyDive = {false};
        final boolean[] sawBlastEvade = {false};
        final boolean[] nukeDropped = {false};
        final int[] dropTick = {-1};
        final double[] escortDistAtDrop = {Double.POSITIVE_INFINITY};

        EventHook hook = (tick, ingressTick, eng, id, ps) -> {
            SimPlane q5 = ps.get(0);
            SimPlane e1 = ps.get(1);
            SimPlane e2 = ps.get(2);
            if ("SEAD_DECOY_DIVE".equals(e1.tactic) || "SEAD_DECOY_DIVE".equals(e2.tactic)) {
                sawDecoyDive[0] = true;
            }
            if ("BLAST_EVADE".equals(e1.tactic) || "BLAST_EVADE".equals(e2.tactic)) {
                sawBlastEvade[0] = true;
            }
            // Simulate Q-5 Kuangbiao-1 toss release at 140m from target
            double q5Dist = Math.hypot(targetX - q5.x, targetZ - q5.z);
            if (!nukeDropped[0] && ingressTick >= 0 && q5Dist <= 145.0) {
                nukeDropped[0] = true;
                dropTick[0] = tick;
                escortDistAtDrop[0] = Math.min(
                        Math.hypot(targetX - e1.x, targetZ - e1.z),
                        Math.hypot(targetX - e2.x, targetZ - e2.z));
                eng.notifyNukeReleased(id, tick);
            }
        };

        ScenarioResult res = simulate("nuke_escort", "8. 狂飙核突防 SEAD 护航",
                "1×强-5 + 2×护航机集结 → 护航前导下高佯攻抛热诱 → 强-5 甩投前护航急转避爆心 → 投后高空安全区重组返航",
                engine, fid, 0, 0, targetX, targetY, targetZ, Double.NaN, Double.NaN, planes, hook, record);

        check(engine.get(fid).shape == AerialFormationEngine.Shape.NUCLEAR_STRIKE_ESCORT, "Expected NUCLEAR_STRIKE_ESCORT");
        check(sawDecoyDive[0], "Escorts must perform SEAD_DECOY_DIVE ahead of Q-5");
        check(sawBlastEvade[0], "Escorts must perform BLAST_EVADE before detonation");
        check(nukeDropped[0], "Q-5 must reach toss release window");
        check(escortDistAtDrop[0] >= 180.0, "Escorts must be clear of blast zone at drop, got " + escortDistAtDrop[0]);
        check(engine.get(fid).stage == AerialFormationEngine.Stage.RTB_READY,
                "Formation must complete high-altitude REJOIN and reach RTB_READY, got " + engine.get(fid).stage);
        check(res.min3dSeparation >= 10.0, "Nuclear package min3dSep too small: " + res.min3dSeparation);
        return res;
    }

    private static void runTimeoutFailsafeScenario() {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 3, 0, 0, 1, 0, 140, 1800, 70, 600, false);
        List<SimPlane> planes = List.of(
                new SimPlane("A1", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, -35, -90, 1.80, 2.45, 560),
                new SimPlane("A2", 1, AerialFormationEngine.Role.FIGHTER, 60, 140, 142, 35, -90, 1.80, 2.45, 560),
                new SimPlane("STUCK", 2, AerialFormationEngine.Role.FIGHTER, 999999, 0, 70, -80, -90, 1.80, 2.45, 560)
        );
        ScenarioResult res = simulate("timeout", "timeout", "", engine, fid, 0, 0, 1800, 70, 600, Double.NaN, Double.NaN, planes, null, false);
        check(res.ingressTick >= AerialFormationEngine.RENDEZVOUS_TIMEOUT_TICKS
                && res.ingressTick <= AerialFormationEngine.RENDEZVOUS_TIMEOUT_TICKS + 130, "Timeout failsafe invalid");
        check(res.releaseTick > res.ingressTick, "Airborne planes should reach release after timeout");
    }

    private static void runSoloBypassScenario() {
        AerialFormationEngine engine = new AerialFormationEngine();
        UUID fid = UUID.randomUUID();
        engine.registerFormation(fid, 1, 0, 0, 1, 0, 140, 1800, 70, 600, false);
        SimPlane p = new SimPlane("SOLO", 0, AerialFormationEngine.Role.FIGHTER, 0, 140, 142, 0, -90, 1.80, 2.45, 560);
        p.launch();
        Map<UUID, AerialFormationEngine.GuidanceCommand> cmds = engine.step(fid, 0, List.of(p.toState()));
        check(cmds.get(p.id).shouldRelease(), "Solo must release immediately");
    }

    private static void runHungarianOptimalityCheck() {
        double[][] cost = {
                {100, 5, 80},
                {4, 90, 70},
                {85, 60, 3}
        };
        int[] match = AerialFormationEngine.hungarian(cost);
        check(match[0] == 1 && match[1] == 0 && match[2] == 2,
                "Hungarian failed to find optimal permutation: " + Arrays.toString(match));
    }

    private static ScenarioResult simulate(
            String key, String title, String subtitle,
            AerialFormationEngine engine, UUID fid,
            double airportX, double airportZ,
            double targetX, double targetY, double targetZ,
            double target2X, double target2Z,
            List<SimPlane> planes,
            EventHook hook,
            boolean recordFrames) {

        int ingressTick = -1;
        int releaseTick = -1;
        double min3dSep = Double.POSITIVE_INFINITY;
        double steadyMaxSlotErr = 0.0;
        List<String> frames = new ArrayList<>();

        for (int tick = 0; tick < 3200; tick++) {
            for (SimPlane p : planes) {
                if (p.alive && !p.airborne && tick == p.takeoffTick) p.launch();
            }
            if (hook != null) hook.onTick(tick, ingressTick, engine, fid, planes);

            List<AerialFormationEngine.MemberState> states = new ArrayList<>();
            for (SimPlane p : planes) {
                if (p.alive) states.add(p.toState());
            }

            Map<UUID, AerialFormationEngine.GuidanceCommand> cmds = engine.step(fid, tick, states);
            AerialFormationEngine.Formation f = engine.get(fid);

            if (ingressTick < 0 && f.stage == AerialFormationEngine.Stage.INGRESS) ingressTick = tick;
            if (releaseTick < 0 && (f.stage == AerialFormationEngine.Stage.RELEASED || f.stage == AerialFormationEngine.Stage.RTB_READY)) {
                releaseTick = tick;
            }

            for (SimPlane p : planes) {
                if (!p.alive || !p.airborne) continue;
                AerialFormationEngine.GuidanceCommand c = cmds.get(p.id);
                if (c != null) {
                    p.flares = c.decoyFlares();
                    p.tactic = c.tactic().name();
                    if (c.shouldRelease() && f.stage == AerialFormationEngine.Stage.INGRESS) {
                        p.preReleased = true;
                    }
                    p.stepFly(c.aimX(), c.aimY(), c.aimZ(), c.speed(), c.pitchLimitDeg());
                }
            }

            for (int i = 0; i < planes.size(); i++) {
                SimPlane a = planes.get(i);
                if (!a.alive || !a.airborne) continue;
                for (int j = i + 1; j < planes.size(); j++) {
                    SimPlane b = planes.get(j);
                    if (!b.alive || !b.airborne) continue;
                    double d3 = Math.sqrt(sq(a.x - b.x) + sq(a.y - b.y) + sq(a.z - b.z));
                    min3dSep = Math.min(min3dSep, d3);
                }
            }

            if (ingressTick >= 0 && releaseTick < 0 && tick >= ingressTick + 240 && hook == null) {
                SimPlane leader = null;
                for (SimPlane p : planes) if (p.alive && p.id.equals(f.leaderId)) leader = p;
                if (leader != null) {
                    double lspd = Math.hypot(leader.vx, leader.vz);
                    double fx = leader.vx / lspd, fz = leader.vz / lspd;
                    double rx = -fz, rz = fx;
                    for (SimPlane p : planes) {
                        if (!p.alive || !p.airborne || p == leader || p.preReleased) continue;
                        AerialFormationEngine.SlotOffset off = f.assignedSlots.get(p.id);
                        if (off == null) continue;
                        double sx = leader.x + fx * off.along() + rx * off.side();
                        double sz = leader.z + fz * off.along() + rz * off.side();
                        steadyMaxSlotErr = Math.max(steadyMaxSlotErr, Math.hypot(p.x - sx, p.z - sz));
                    }
                }
            }

            if (recordFrames && (tick % 4 == 0 || tick == ingressTick || tick == releaseTick)) {
                frames.add(buildFrameJson(tick, f, planes));
            }
            boolean done = (f.shape == AerialFormationEngine.Shape.NUCLEAR_STRIKE_ESCORT)
                    ? (f.stage == AerialFormationEngine.Stage.RTB_READY && tick >= f.stageStartTick + 20)
                    : (releaseTick >= 0 && tick >= releaseTick + 40);
            if (done) break;
        }

        return new ScenarioResult(
                key, title, subtitle, engine.get(fid).rendezvous,
                airportX, airportZ, targetX, targetY, targetZ, target2X, target2Z,
                ingressTick, releaseTick, min3dSep, steadyMaxSlotErr, planes, frames);
    }

    private static String buildFrameJson(int tick, AerialFormationEngine.Formation f, List<SimPlane> planes) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"t\":").append(tick)
                .append(",\"stage\":\"").append(f.stage.name())
                .append("\",\"shape\":\"").append(f.shape.name())
                .append(String.format(Locale.ROOT, "\",\"tx\":%.1f,\"tz\":%.1f,\"planes\":[", f.targetX, f.targetZ));
        for (int i = 0; i < planes.size(); i++) {
            SimPlane p = planes.get(i);
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.ROOT,
                    "{\"id\":%d,\"alive\":%b,\"air\":%b,\"lead\":%b,\"pre\":%b,\"flares\":%b,\"tactic\":\"%s\",\"x\":%.1f,\"y\":%.1f,\"z\":%.1f,\"hdg\":%.1f,\"spd\":%.2f}",
                    i, p.alive, p.airborne, p.id.equals(f.leaderId), p.preReleased, p.flares, p.tactic,
                    p.x, p.y, p.z, p.headingDeg, Math.hypot(p.vx, p.vz)));
        }
        sb.append("]}");
        return sb.toString();
    }

    private static void exportJson(Path out, List<ScenarioResult> scenarios) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"scenarios\":[");
        for (int s = 0; s < scenarios.size(); s++) {
            ScenarioResult r = scenarios.get(s);
            if (s > 0) sb.append(',');
            sb.append("{\"key\":\"").append(r.key)
                    .append("\",\"title\":\"").append(escape(r.title))
                    .append("\",\"subtitle\":\"").append(escape(r.subtitle))
                    .append(String.format(Locale.ROOT,
                            "\",\"airport\":{\"x\":%.1f,\"z\":%.1f},\"target\":{\"x\":%.1f,\"y\":%.1f,\"z\":%.1f},"
                                    + "\"rz\":{\"cx\":%.1f,\"cz\":%.1f,\"r\":%.1f,\"alt\":%.1f,\"dir\":%d},"
                                    + "\"metrics\":{\"ingressTick\":%d,\"releaseTick\":%d,\"min3dSep\":%.1f,\"steadySlotErr\":%.1f},"
                                    + "\"roster\":[",
                            r.airportX, r.airportZ, r.targetX, r.targetY, r.targetZ,
                            r.rz.centerX(), r.rz.centerZ(), r.rz.radius(), r.rz.baseAltitude(), r.rz.orbitDir(),
                            r.ingressTick, r.releaseTick, r.min3dSeparation, r.steadyMaxSlotError));
            for (int i = 0; i < r.planes.size(); i++) {
                SimPlane p = r.planes.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"label\":\"").append(escape(p.label))
                        .append("\",\"role\":\"").append(p.role.name())
                        .append("\",\"takeoffTick\":").append(p.takeoffTick).append('}');
            }
            sb.append("],\"frames\":[");
            for (int i = 0; i < r.framesJson.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(r.framesJson.get(i));
            }
            sb.append("]}");
        }
        sb.append("]}");
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
    }

    private static String escape(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }
    private static double sq(double v) { return v * v; }
    private static void check(boolean cond, String msg) { if (!cond) throw new AssertionError("FAILED: " + msg); }
}
