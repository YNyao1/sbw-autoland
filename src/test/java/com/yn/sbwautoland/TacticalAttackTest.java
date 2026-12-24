package com.yn.sbwautoland;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Deterministic 20Hz simulation test suite & 2D trace exporter for {@link TacticalAttackEngine}.
 * Verifies all 6 post-ingress tactical attack doctrines:
 * 1. CAP_ZONE (蓝圈保证空优)
 * 2. SEARCH_DESTROY_ZONE (红圈无差别清剿 + AREA CLEAR 自动返航)
 * 3. BOMBING_RUN_AB (B-2 双机并行 A→B 拉线轰炸)
 * 4. AIRDROP_ESCORT_SPLIT (2× C-130 错开投放 + 4× 护航投后自动分流)
 * 5. CAS_ARMOR_PRIORITY (A-10A 装甲最高优先级车轮俯冲)
 * 6. MQ9_ISR_RECON + GUNSHIP_PYLON (MQ-9 静默侦察点亮 + 精确斩首；AC-130U 持续侧舷压制)
 */
public final class TacticalAttackTest {

    private static final class SimPlane {
        final UUID id = UUID.randomUUID();
        final String label;
        final int slot;
        final AerialFormationEngine.Role role;
        double x, y, z, vx, vy, vz, headingDeg;
        int ammo;
        double fuel = 1.0;
        boolean dropCompleted;
        boolean rtb;
        boolean flares;
        String subRole = "";
        String status = "";

        SimPlane(String label, int slot, AerialFormationEngine.Role role,
                 double x, double y, double z, double headingDeg, int ammo) {
            this.label = label;
            this.slot = slot;
            this.role = role;
            this.x = x;
            this.y = y;
            this.z = z;
            this.headingDeg = headingDeg;
            this.ammo = ammo;
            double rad = Math.toRadians(headingDeg);
            this.vx = -Math.sin(rad) * 1.75;
            this.vz = Math.cos(rad) * 1.75;
        }

        void stepFly(double aimX, double aimY, double aimZ, double targetSpeed, double pitchLimitDeg) {
            double dx = aimX - x, dz = aimZ - z;
            double len = Math.hypot(dx, dz);
            double desiredHeading = len > 1e-3 ? Math.toDegrees(Math.atan2(-dx, dz)) : headingDeg;
            double curHeading = Math.hypot(vx, vz) < 0.1 ? headingDeg : Math.toDegrees(Math.atan2(-vx, vz));
            double err = AerialFormationEngine.wrapDegrees(desiredHeading - curHeading);
            double turn = Math.max(-3.0, Math.min(3.0, err));
            double newHeading = curHeading + turn;
            double rad = Math.toRadians(newHeading);
            double curH = Math.hypot(vx, vz);
            double newH = curH + (targetSpeed - curH) * 0.15;
            vx = -Math.sin(rad) * newH;
            vz = Math.cos(rad) * newH;
            double maxVert = targetSpeed * Math.tan(Math.toRadians(pitchLimitDeg));
            double vert = Math.max(-maxVert, Math.min(maxVert, (aimY - y) * 0.055));
            vy = vy + (vert - vy) * 0.22;
            headingDeg = newHeading;
            x += vx;
            y += vy;
            z += vz;
            fuel = Math.max(0.0, fuel - 0.00025);
        }

        TacticalAttackEngine.AircraftState toState() {
            return new TacticalAttackEngine.AircraftState(
                    id, slot, role, x, y, z, vx, vz, headingDeg, ammo, fuel, dropCompleted);
        }
    }

    private static final class SimThreat {
        final UUID id = UUID.randomUUID();
        final String label;
        final TacticalAttackEngine.ThreatClass cls;
        double x, y, z;
        double vx, vz;
        int hp;
        boolean alive = true;
        int killedTick = -1;

        SimThreat(String label, TacticalAttackEngine.ThreatClass cls, double x, double y, double z, int hp) {
            this.label = label;
            this.cls = cls;
            this.x = x;
            this.y = y;
            this.z = z;
            this.hp = hp;
        }

        TacticalAttackEngine.Threat toThreat() {
            return new TacticalAttackEngine.Threat(id, cls, x, y, z, alive);
        }
    }

    private record ImpactEvent(int tick, double x, double z, String kind) {}

    private record ScenarioResult(
            String key, String title, String subtitle,
            TacticalAttackEngine.TacticMode mode,
            double centerX, double centerZ, double radius,
            double endX, double endZ,
            List<SimPlane> planes,
            List<SimThreat> threats,
            List<ImpactEvent> impacts,
            List<String> framesJson,
            String summaryLine
    ) {}

    public static void main(String[] args) throws IOException {
        List<ScenarioResult> results = List.of(
                runCapBlueZone(),
                runSearchDestroyRedZone(),
                runBombingRunAB(),
                runAirdropEscortSplit(),
                runA10ArmorPriority(),
                runMq9ReconAndPrecision()
        );
        runGunshipPylonCheck();

        System.out.println("ALL 7 TACTICAL ATTACK TESTS PASSED!");
        for (ScenarioResult r : results) {
            System.out.println("  [" + r.key + "] " + r.summaryLine);
        }

        for (int i = 0; i < args.length - 1; i++) {
            if ("--export-json".equals(args[i])) {
                exportJson(Path.of(args[i + 1]), results);
                System.out.println("Exported " + results.size() + " tactical attack traces to " + args[i + 1]);
            }
        }
    }

    private static ScenarioResult runCapBlueZone() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.CAP_ZONE, -800, 0, 0, 70, 0, 220, 0, 0, 0);

        List<SimPlane> planes = List.of(
                new SimPlane("J-20 #1", 0, AerialFormationEngine.Role.FIGHTER, -340, 175, -50, -90, 12),
                new SimPlane("J-20 #2", 1, AerialFormationEngine.Role.FIGHTER, -370, 189, 50, -90, 12)
        );
        // 2 airborne threats + 1 ground tank (CAP MUST strictly ignore the ground tank!)
        SimThreat air1 = new SimThreat("敌机 #1", TacticalAttackEngine.ThreatClass.AIRBORNE, 110, 165, -80, 1);
        SimThreat air2 = new SimThreat("敌机 #2", TacticalAttackEngine.ThreatClass.AIRBORNE, -60, 175, 130, 1);
        SimThreat tank = new SimThreat("地面坦克(应忽略)", TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE, 20, 70, 20, 1);
        List<SimThreat> threats = List.of(air1, air2, tank);

        ScenarioResult r = simulate("cap_blue", "1. 蓝圈 · 保证空优 (CAP)",
                "2× J-20 蓝圈高空错位巡逻 → 100% 专注拦截 2 架敌机（彻底忽略地面坦克）→ 清空后点亮「空优已确立」",
                engine, fid, planes, threats, 560, null);

        check(!air1.alive && !air2.alive, "CAP must intercept all airborne threats");
        check(tank.alive, "CAP must strictly ignore ground targets!");
        check(engine.get(fid).airSuperiorityConfirmed, "Air superiority must be confirmed after clearing sky");
        return r;
    }

    private static ScenarioResult runSearchDestroyRedZone() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.SEARCH_DESTROY_ZONE, -800, 0, 0, 70, 0, 200, 0, 0, 0);

        List<SimPlane> planes = List.of(
                new SimPlane("J-16 #1", 0, AerialFormationEngine.Role.STRIKE, -350, 150, -60, -90, 20),
                new SimPlane("J-16 #2", 1, AerialFormationEngine.Role.STRIKE, -380, 162, 60, -90, 20),
                new SimPlane("AC-130U", 2, AerialFormationEngine.Role.GUNSHIP, -320, 175, 140, -90, 40)
        );
        List<SimThreat> threats = List.of(
                new SimThreat("防空车", TacticalAttackEngine.ThreatClass.ANTI_AIR, -40, 70, -50, 1),
                new SimThreat("装甲车", TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE, 60, 70, 40, 1),
                new SimThreat("敌步兵A", TacticalAttackEngine.ThreatClass.INFANTRY, -80, 70, 70, 1),
                new SimThreat("敌步兵B", TacticalAttackEngine.ThreatClass.INFANTRY, 90, 70, -60, 1)
        );

        ScenarioResult r = simulate("sd_red", "2. 红圈 · 无差别清剿 (S&D)",
                "J-16 车轮俯冲 + AC-130U 侧舷盘旋联合清剿红圈 → 复扫清零后播报 AREA CLEAR 自动返航",
                engine, fid, planes, threats, 900, null);

        for (SimThreat t : threats) check(!t.alive, "Red zone threat not cleared: " + t.label);
        check(engine.get(fid).areaCleared, "AREA CLEAR must trigger after clean rescan");
        check(planes.stream().allMatch(p -> p.rtb), "All planes must auto-RTB on AREA CLEAR");
        return r;
    }

    private static ScenarioResult runBombingRunAB() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        // Bombing corridor A=(-220, -40) -> B=(+260, +80)
        engine.register(fid, TacticalAttackEngine.TacticMode.BOMBING_RUN_AB, -900, 0, -220, 70, -40, 180, 260, 80, 8);

        List<SimPlane> planes = List.of(
                new SimPlane("B-2 幽灵 #1", 0, AerialFormationEngine.Role.BOMBER, -620, 195, -240, -70, 12),
                new SimPlane("B-2 幽灵 #2", 1, AerialFormationEngine.Role.BOMBER, -660, 207, -180, -70, 12),
                new SimPlane("J-20 隐身护航", 2, AerialFormationEngine.Role.FIGHTER, -590, 230, -140, -70, 12)
        );

        ScenarioResult r = simulate("bombing_ab", "3. B-2 双机 A→B 拉线轰炸",
                "双机 B-2 切入 A 点延长线 270m 对正 → 并排宽横队沿 A→B 等距倾泻 16 枚炸弹 → 过 B 点携护航返航",
                engine, fid, planes, List.of(), 760, null);

        check(r.impacts.size() >= 14, "Expected >=14 evenly spaced bombs from 2x B-2, got " + r.impacts.size());
        check(planes.get(0).rtb && planes.get(1).rtb && planes.get(2).rtb, "Bombers & escort must RTB after Point B");
        return r;
    }

    private static ScenarioResult runAirdropEscortSplit() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.AIRDROP_ESCORT_SPLIT, -900, 0, 0, 70, 0, 200, 0, 0, 0);

        List<SimPlane> planes = List.of(
                new SimPlane("C-130 #1", 0, AerialFormationEngine.Role.TRANSPORT, -360, 170, 0, -90, 0),
                new SimPlane("C-130 #2", 1, AerialFormationEngine.Role.TRANSPORT, -455, 180, 0, -90, 0),
                new SimPlane("J-35 护航-1 (返航组)", 2, AerialFormationEngine.Role.STRIKE, -330, 186, -65, -90, 14),
                new SimPlane("J-35 护航-2 (返航组)", 3, AerialFormationEngine.Role.STRIKE, -330, 186, 65, -90, 14),
                new SimPlane("J-20 留守CAP-3", 4, AerialFormationEngine.Role.FIGHTER, -380, 210, -90, -90, 14),
                new SimPlane("J-20 留守CAP-4", 5, AerialFormationEngine.Role.FIGHTER, -380, 210, 90, -90, 14)
        );
        SimThreat aa = new SimThreat("外围防空车", TacticalAttackEngine.ThreatClass.ANTI_AIR, 85, 70, -65, 1);
        SimThreat centerMob = new SimThreat("落点中心目标(25m保护)", TacticalAttackEngine.ThreatClass.INFANTRY, 5, 70, 5, 1);
        SimThreat airEnemy = new SimThreat("来袭敌机", TacticalAttackEngine.ThreatClass.AIRBORNE, 110, 165, 90, 1);
        List<SimThreat> threats = List.of(aa, centerMob, airEnemy);

        ScenarioResult r = simulate("airdrop_split", "4. C-130 集群护伞 + 投后分流",
                "2× C-130 错开 26m 投放 + 护航清外围防空/贴翼抛热诱 → 投后自动分流（2 架护送返航 + 2 架留守战区保空优）",
                engine, fid, planes, threats, 640, null);

        check(planes.get(0).dropCompleted && planes.get(1).dropCompleted, "Both C-130s must complete staggered drop");
        check(engine.get(fid).airdropSplitTriggered, "Post-drop split must trigger");
        check(planes.get(2).rtb && planes.get(3).rtb, "First 2 escorts must split to RTB_ESCORT");
        check(!planes.get(4).rtb && !planes.get(5).rtb, "Remaining 2 escorts must stay on BATTLEFIELD_CAP");
        check(!aa.alive, "Outer perimeter AA must be cleared");
        check(centerMob.alive, "25m no-crater drop center must not be bombed!");
        return r;
    }

    private static ScenarioResult runA10ArmorPriority() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.CAS_ARMOR_PRIORITY, -800, 0, 0, 70, 0, 190, 0, 0, 0);

        List<SimPlane> planes = List.of(
                new SimPlane("A-10A #1", 0, AerialFormationEngine.Role.CAS, -320, 140, -40, -90, 20),
                new SimPlane("A-10A #2", 1, AerialFormationEngine.Role.CAS, -350, 152, 40, -90, 20)
        );
        SimThreat inf1 = new SimThreat("普通步兵A", TacticalAttackEngine.ThreatClass.INFANTRY, -60, 70, 0, 1);
        SimThreat inf2 = new SimThreat("普通步兵B", TacticalAttackEngine.ThreatClass.INFANTRY, -40, 70, 30, 1);
        SimThreat tank1 = new SimThreat("重型主战坦克 #1", TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE, 50, 70, -40, 1);
        SimThreat tank2 = new SimThreat("重型步战车 #2", TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE, 70, 70, 50, 1);
        List<SimThreat> threats = List.of(inf1, inf2, tank1, tank2);

        ScenarioResult r = simulate("a10_armor", "5. A-10A 装甲最高优先级舔地",
                "双机 A-10A 车轮俯冲 → 严格优先开罐重型主战坦克与步战车，清空全部装甲后再转火普通步兵",
                engine, fid, planes, threats, 860, null);

        check(!tank1.alive && !tank2.alive, "Both armored vehicles must be destroyed");
        int lastArmorTick = Math.max(tank1.killedTick, tank2.killedTick);
        int firstInfTick = Math.min(
                inf1.killedTick < 0 ? 99999 : inf1.killedTick,
                inf2.killedTick < 0 ? 99999 : inf2.killedTick);
        check(lastArmorTick <= firstInfTick,
                "All armor must be targeted before infantry! lastArmor=" + lastArmorTick + " firstInf=" + firstInfTick);
        return r;
    }

    private static ScenarioResult runMq9ReconAndPrecision() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.MQ9_ISR_RECON, -900, 0, 0, 70, 0, 210, 0, 0, 0);

        List<SimPlane> planes = List.of(
                new SimPlane("MQ-9 死神侦察机", 0, AerialFormationEngine.Role.DRONE, -320, 185, -40, -90, 4)
        );
        SimThreat hvt = new SimThreat("高价值雷达指挥车", TacticalAttackEngine.ThreatClass.ANTI_AIR, 40, 70, -30, 1);
        SimThreat mob = new SimThreat("外围哨兵(保持静默)", TacticalAttackEngine.ThreatClass.INFANTRY, -50, 70, 60, 1);
        List<SimThreat> threats = List.of(hvt, mob);

        // Stay completely silent until tick 280, then commander clicks HVT for single precision kill!
        ScenarioResult r = simulate("mq9_isr", "6. MQ-9 高空静默侦察 + 精确斩首",
                "高空慢速盘旋点亮 200m 内敌方红点（默认全程静默不开火）→ t=280 收到指令精确点杀高价值目标",
                engine, fid, planes, threats, 460, (tick, eng, id) -> {
                    if (tick == 280) eng.orderPrecisionStrike(id, hvt.id);
                });

        check(hvt.killedTick >= 280, "MQ-9 must stay silent until precision order at t=280, killed at " + hvt.killedTick);
        check(mob.alive, "MQ-9 must remain silent against non-ordered targets!");
        check(!engine.get(fid).detectedThreats().isEmpty(), "MQ-9 must report detected threats");
        return r;
    }

    private static void runGunshipPylonCheck() {
        TacticalAttackEngine engine = new TacticalAttackEngine();
        UUID fid = UUID.randomUUID();
        engine.register(fid, TacticalAttackEngine.TacticMode.GUNSHIP_PYLON, -800, 0, 0, 70, 0, 180, 0, 0, 0);
        SimPlane ac = new SimPlane("AC-130U", 0, AerialFormationEngine.Role.GUNSHIP, -180, 165, 0, -90, 3);
        SimThreat t = new SimThreat("目标", TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE, 0, 70, 0, 99);
        boolean fired = false;
        for (int tick = 0; tick < 200; tick++) {
            var cmds = engine.step(fid, tick, List.of(ac.toState()), List.of(t.toThreat()));
            var c = cmds.get(ac.id);
            if (c.fireWeapon()) { ac.ammo--; fired = true; }
            if (c.rtbNow()) { ac.rtb = true; break; }
            ac.stepFly(c.aimX(), c.aimY(), c.aimZ(), c.speed(), c.pitchLimitDeg());
        }
        check(fired && ac.ammo == 0 && ac.rtb, "AC-130U must suppress until Winchester ammo=0 then RTB");
    }

    @FunctionalInterface
    private interface TickHook {
        void accept(int tick, TacticalAttackEngine engine, UUID fid);
    }

    private static ScenarioResult simulate(
            String key, String title, String subtitle,
            TacticalAttackEngine engine, UUID fid,
            List<SimPlane> planes, List<SimThreat> threats,
            int maxTicks, TickHook hook) {

        TacticalAttackEngine.Mission m = engine.get(fid);
        List<ImpactEvent> impacts = new ArrayList<>();
        List<String> frames = new ArrayList<>();

        for (int tick = 0; tick < maxTicks; tick++) {
            if (hook != null) hook.accept(tick, engine, fid);

            List<TacticalAttackEngine.AircraftState> aStates = new ArrayList<>();
            for (SimPlane p : planes) aStates.add(p.toState());
            List<TacticalAttackEngine.Threat> tStates = new ArrayList<>();
            for (SimThreat t : threats) tStates.add(t.toThreat());

            Map<UUID, TacticalAttackEngine.ActionCommand> cmds = engine.step(fid, tick, aStates, tStates);
            for (SimPlane p : planes) {
                TacticalAttackEngine.ActionCommand c = cmds.get(p.id);
                if (c == null) continue;
                p.subRole = c.subRole().name();
                p.status = c.statusLabel();
                p.flares = c.decoyFlares();
                if (c.triggerDrop() && !p.dropCompleted) {
                    p.dropCompleted = true;
                    impacts.add(new ImpactEvent(tick, p.x, p.z, "DROP"));
                }
                if (c.fireWeapon() && p.ammo > 0) {
                    p.ammo--;
                    impacts.add(new ImpactEvent(tick, c.fireX(), c.fireZ(),
                            c.subRole() == TacticalAttackEngine.SubRole.BOMBER ? "BOMB" : "FIRE"));
                    if (c.targetThreatId() != null) {
                        for (SimThreat t : threats) {
                            if (t.alive && t.id.equals(c.targetThreatId())) {
                                t.hp--;
                                if (t.hp <= 0) { t.alive = false; t.killedTick = tick; }
                            }
                        }
                    }
                }
                if (c.rtbNow()) p.rtb = true;
                p.stepFly(c.aimX(), c.aimY(), c.aimZ(), c.speed(), c.pitchLimitDeg());
            }

            if (tick % 4 == 0) {
                frames.add(buildFrameJson(tick, m, planes, threats, impacts));
            }
        }

        long aliveThreats = threats.stream().filter(t -> t.alive).count();
        String summary = String.format(Locale.ROOT, "impacts=%d, remainingThreats=%d/%d, airSup=%b, areaClear=%b, split=%b",
                impacts.size(), aliveThreats, threats.size(), m.airSuperiorityConfirmed, m.areaCleared, m.airdropSplitTriggered);
        return new ScenarioResult(key, title, subtitle, m.mode, m.centerX, m.centerZ, m.radius,
                m.endX, m.endZ, planes, threats, impacts, frames, summary);
    }

    private static String buildFrameJson(int tick, TacticalAttackEngine.Mission m,
                                         List<SimPlane> planes, List<SimThreat> threats,
                                         List<ImpactEvent> impacts) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"t\":").append(tick)
                .append(",\"airSup\":").append(m.airSuperiorityConfirmed)
                .append(",\"areaClr\":").append(m.areaCleared)
                .append(",\"split\":").append(m.airdropSplitTriggered)
                .append(",\"planes\":[");
        for (int i = 0; i < planes.size(); i++) {
            SimPlane p = planes.get(i);
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.ROOT,
                    "{\"x\":%.1f,\"y\":%.1f,\"z\":%.1f,\"hdg\":%.1f,\"ammo\":%d,\"rtb\":%b,\"flares\":%b,\"sub\":\"%s\",\"st\":\"%s\"}",
                    p.x, p.y, p.z, p.headingDeg, p.ammo, p.rtb, p.flares, p.subRole, escape(p.status)));
        }
        sb.append("],\"threats\":[");
        for (int i = 0; i < threats.size(); i++) {
            SimThreat t = threats.get(i);
            if (i > 0) sb.append(',');
            sb.append(String.format(Locale.ROOT,
                    "{\"x\":%.1f,\"z\":%.1f,\"alive\":%b,\"cls\":\"%s\",\"det\":%b}",
                    t.x, t.z, t.alive, t.cls.name(), m.detectedThreats().contains(t.id)));
        }
        sb.append("],\"impacts\":[");
        boolean first = true;
        for (ImpactEvent im : impacts) {
            if (tick - im.tick > 160 && !"DROP".equals(im.kind) && !"BOMB".equals(im.kind)) continue;
            if (!first) sb.append(',');
            first = false;
            sb.append(String.format(Locale.ROOT, "{\"t\":%d,\"x\":%.1f,\"z\":%.1f,\"k\":\"%s\"}",
                    im.tick, im.x, im.z, im.kind));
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
                    .append("\",\"mode\":\"").append(r.mode.name())
                    .append(String.format(Locale.ROOT,
                            "\",\"cx\":%.1f,\"cz\":%.1f,\"r\":%.1f,\"ex\":%.1f,\"ez\":%.1f,\"summary\":\"%s\",\"roster\":[",
                            r.centerX, r.centerZ, r.radius, r.endX, r.endZ, escape(r.summaryLine)));
            for (int i = 0; i < r.planes.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append("{\"label\":\"").append(escape(r.planes.get(i).label)).append("\"}");
            }
            sb.append("],\"threatNames\":[");
            for (int i = 0; i < r.threats.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append("\"").append(escape(r.threats.get(i).label)).append("\"");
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
    private static void check(boolean cond, String msg) { if (!cond) throw new AssertionError("FAILED: " + msg); }
}
