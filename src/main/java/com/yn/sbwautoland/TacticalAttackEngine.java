package com.yn.sbwautoland;

import java.util.*;

/**
 * Pure-Java post-ingress tactical execution engine (zero Minecraft/Forge dependencies).
 *
 * Implements all 5 remaining tactical attack doctrines from 交接11 once a formation arrives at the target area:
 * 1. CAP_ZONE (战术 4 · 蓝圈保证空优): Staggered high-altitude patrol, 100% air-to-air intercept, air-superiority status.
 * 2. SEARCH_DESTROY_ZONE (战术 5 · 红圈无差别清剿): Wheeling dive passes / gunship pylon turn, AREA CLEAR auto-RTB.
 * 3. BOMBING_RUN_AB (战术 3A · B-2/重轰 A→B 拉线轰炸): 270m pre-alignment, parallel wide-frontage even bomb spacing.
 * 4. AIRDROP_ESCORT_SPLIT (战术 2 · C-130 护伞 + 投后自动分流): 26m staggered drops, outer AA sweep + flare curtain,
 *    post-drop automatic split (2 escorts RTB with C-130s, remaining escorts hold battlefield CAP/support).
 * 5. CAS_ARMOR_PRIORITY / GUNSHIP_PYLON / MQ9_ISR_RECON (战术 6 & 7):
 *    - A-10A wheeling dive with strict Armor > Vehicle > Infantry target priority;
 *    - AC-130U continuous Pylon Turn broadside suppression until Winchester/Bingo;
 *    - MQ-9 high-altitude slow ISR orbit (200m scan radius, silent by default, explicit precision strike on order).
 */
public final class TacticalAttackEngine {

    public enum TacticMode {
        NONE,
        CAP_ZONE,
        SEARCH_DESTROY_ZONE,
        BOMBING_RUN_AB,
        AIRDROP_ESCORT_SPLIT,
        CAS_ARMOR_PRIORITY,
        GUNSHIP_PYLON,
        MQ9_ISR_RECON
    }

    public enum ThreatClass {
        AIRBORNE,       // Enemy aircraft, flying mobs/bosses, incoming missiles
        ANTI_AIR,       // SAM / flak / radar / CIWS
        ARMORED_VEHICLE,// Tanks, IFVs, APCs
        LIGHT_VEHICLE,  // Trucks, technicals
        INFANTRY        // Standard hostile ground mobs
    }

    public enum SubRole {
        INTERCEPTOR,
        STRIKER,
        BOMBER,
        TRANSPORT,
        GUNSHIP,
        RECON_DRONE,
        CLOSE_ESCORT,
        OUTER_SWEEP,
        RTB_ESCORT,
        BATTLEFIELD_CAP
    }

    public record Threat(
            UUID id,
            ThreatClass threatClass,
            double x,
            double y,
            double z,
            boolean alive
    ) {}

    public record AircraftState(
            UUID id,
            int slot,
            AerialFormationEngine.Role role,
            double x,
            double y,
            double z,
            double vx,
            double vz,
            double headingDeg,
            int ammoRemaining,
            double fuelFraction, // 0.0..1.0; <= 0.22 triggers Bingo Fuel RTB
            boolean dropCompleted // for C-130 transports
    ) {}

    public record ActionCommand(
            UUID aircraftId,
            SubRole subRole,
            double aimX,
            double aimY,
            double aimZ,
            double speed,
            double pitchLimitDeg,
            boolean fireWeapon,
            double fireX,
            double fireY,
            double fireZ,
            UUID targetThreatId,
            boolean decoyFlares,
            boolean triggerDrop,
            boolean rtbNow,
            String statusLabel
    ) {}

    public static final double BINGO_FUEL = 0.22;
    public static final double AB_ALIGN_LEAD_DIST = 270.0;
    public static final double AIRDROP_NO_CRATER_RADIUS = 25.0;
    public static final double AIRDROP_STAGGER_SPACING = 26.0;
    public static final long AREA_CLEAR_CONFIRM_TICKS = 100L; // 5 seconds clean rescan
    public static final long AIR_SUPERIORITY_CONFIRM_TICKS = 40L;

    public static final class Mission {
        public final UUID formationId;
        public final TacticMode mode;
        public final double homeX, homeZ;
        public double centerX, centerY, centerZ;
        public double radius;
        // For BOMBING_RUN_AB: A=(centerX, centerZ), B=(endX, endZ)
        public double endX, endZ;
        public final int bombsPerBomber;

        public boolean airSuperiorityConfirmed;
        public long airClearTicks;
        public boolean areaCleared;
        public long areaClearTicks;
        public boolean airdropSplitTriggered;
        public UUID precisionStrikeTargetId; // For MQ-9 silent recon explicit kill order

        final Map<UUID, Integer> fireCooldown = new HashMap<>();
        final Map<UUID, Integer> bombsDropped = new HashMap<>();
        final Map<UUID, Boolean> bomberAligned = new HashMap<>();
        final Map<UUID, Boolean> bomberDone = new HashMap<>();
        final Map<UUID, SubRole> splitAssignments = new HashMap<>();
        final Set<UUID> detectedThreats = new LinkedHashSet<>();

        public Mission(UUID formationId, TacticMode mode,
                       double homeX, double homeZ,
                       double centerX, double centerY, double centerZ,
                       double radius, double endX, double endZ, int bombsPerBomber) {
            this.formationId = formationId;
            this.mode = mode;
            this.homeX = homeX;
            this.homeZ = homeZ;
            this.centerX = centerX;
            this.centerY = centerY;
            this.centerZ = centerZ;
            this.radius = Math.max(80.0, radius);
            this.endX = endX;
            this.endZ = endZ;
            this.bombsPerBomber = Math.max(2, bombsPerBomber);
        }

        public Set<UUID> detectedThreats() {
            return Collections.unmodifiableSet(detectedThreats);
        }
    }

    private final Map<UUID, Mission> missions = new LinkedHashMap<>();

    public Mission register(UUID formationId, TacticMode mode,
                            double homeX, double homeZ,
                            double centerX, double centerY, double centerZ,
                            double radius, double endX, double endZ, int bombsPerBomber) {
        Mission m = new Mission(formationId, mode, homeX, homeZ, centerX, centerY, centerZ, radius, endX, endZ, bombsPerBomber);
        missions.put(formationId, m);
        return m;
    }

    public Mission get(UUID formationId) {
        return missions.get(formationId);
    }

    public void remove(UUID formationId) {
        missions.remove(formationId);
    }

    public void clear() {
        missions.clear();
    }

    public void orderPrecisionStrike(UUID formationId, UUID threatId) {
        Mission m = missions.get(formationId);
        if (m != null) m.precisionStrikeTargetId = threatId;
    }

    public void moveZone(UUID formationId, double newX, double newY, double newZ) {
        Mission m = missions.get(formationId);
        if (m == null) return;
        m.centerX = newX;
        m.centerY = newY;
        m.centerZ = newZ;
        m.airClearTicks = 0;
        m.areaClearTicks = 0;
        m.areaCleared = false;
    }

    public Map<UUID, ActionCommand> step(UUID formationId, long tick,
                                         List<AircraftState> aircraft,
                                         List<Threat> threats) {
        Mission m = missions.get(formationId);
        if (m == null || aircraft.isEmpty()) return Map.of();

        List<AircraftState> sorted = new ArrayList<>(aircraft);
        sorted.sort(Comparator.comparingInt(AircraftState::slot));

        return switch (m.mode) {
            case CAP_ZONE -> stepCapZone(m, tick, sorted, threats);
            case SEARCH_DESTROY_ZONE -> stepSearchDestroy(m, tick, sorted, threats);
            case BOMBING_RUN_AB -> stepBombingRunAB(m, tick, sorted);
            case AIRDROP_ESCORT_SPLIT -> stepAirdropEscortSplit(m, tick, sorted, threats);
            case CAS_ARMOR_PRIORITY -> stepCasArmorPriority(m, tick, sorted, threats);
            case GUNSHIP_PYLON -> stepGunshipPylon(m, tick, sorted, threats);
            case MQ9_ISR_RECON -> stepMq9IsrRecon(m, tick, sorted, threats);
            default -> Map.of();
        };
    }

    // -------------------------------------------------------------------------
    // 1. CAP_ZONE (战术 4 · 蓝圈保证空优)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepCapZone(Mission m, long tick,
                                                 List<AircraftState> planes,
                                                 List<Threat> threats) {
        List<Threat> airThreats = new ArrayList<>();
        for (Threat t : threats) {
            if (!t.alive || t.threatClass != ThreatClass.AIRBORNE) continue;
            if (Math.hypot(t.x - m.centerX, t.z - m.centerZ) <= m.radius + 90.0) {
                airThreats.add(t);
            }
        }

        boolean anyOnStation = false;
        for (AircraftState a : planes) {
            if (Math.hypot(a.x - m.centerX, a.z - m.centerZ) <= m.radius + 140.0) {
                anyOnStation = true;
                break;
            }
        }
        if (anyOnStation && airThreats.isEmpty()) {
            m.airClearTicks++;
            if (m.airClearTicks >= AIR_SUPERIORITY_CONFIRM_TICKS) {
                m.airSuperiorityConfirmed = true;
            }
        } else {
            m.airClearTicks = 0;
            if (!airThreats.isEmpty()) m.airSuperiorityConfirmed = false;
        }

        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        int n = planes.size();
        for (int i = 0; i < n; i++) {
            AircraftState a = planes.get(i);
            if (a.ammoRemaining <= 0 || a.fuelFraction <= BINGO_FUEL) {
                out.put(a.id, rtbCommand(a, SubRole.INTERCEPTOR, m, a.ammoRemaining <= 0 ? "弹药耗尽返航" : "低油返航"));
                continue;
            }

            // Pick nearest airborne threat (strictly ignore ground targets!)
            Threat target = airThreats.isEmpty() ? null : airThreats.get(i % airThreats.size());
            if (target != null) {
                double dist = Math.hypot(target.x - a.x, target.z - a.z);
                boolean fire = dist <= 185.0 && readyToFire(m, a.id, 14);
                out.put(a.id, new ActionCommand(
                        a.id, SubRole.INTERCEPTOR,
                        target.x, Math.max(m.centerY + 60.0, target.y + 8.0), target.z,
                        2.35, 22.0,
                        fire, target.x, target.y, target.z, target.id,
                        dist < 140.0, false, false,
                        "拦截空中目标"
                ));
            } else {
                // High-altitude staggered patrol orbit inside CAP zone
                double patrolR = Math.max(95.0, m.radius * 0.72);
                double alt = Math.max(165.0, m.centerY + 85.0) + i * 14.0;
                double phaseAngle = tick * 0.011 + (2.0 * Math.PI * i / n);
                double aimX = m.centerX + Math.cos(phaseAngle + 0.25) * patrolR;
                double aimZ = m.centerZ + Math.sin(phaseAngle + 0.25) * patrolR;
                out.put(a.id, new ActionCommand(
                        a.id, SubRole.INTERCEPTOR,
                        aimX, alt, aimZ,
                        1.85, 14.0,
                        false, 0, 0, 0, null,
                        false, false, false,
                        m.airSuperiorityConfirmed ? "空优已确立 · 巡逻" : "高空巡逻警戒"
                ));
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 2. SEARCH_DESTROY_ZONE (战术 5 · 红圈区域无差别清剿)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepSearchDestroy(Mission m, long tick,
                                                       List<AircraftState> planes,
                                                       List<Threat> threats) {
        List<Threat> inZone = new ArrayList<>();
        for (Threat t : threats) {
            if (!t.alive) continue;
            if (Math.hypot(t.x - m.centerX, t.z - m.centerZ) <= m.radius + 15.0) {
                inZone.add(t);
            }
        }

        boolean anyOnStation = false;
        for (AircraftState a : planes) {
            if (Math.hypot(a.x - m.centerX, a.z - m.centerZ) <= m.radius + 140.0) {
                anyOnStation = true;
                break;
            }
        }
        if (anyOnStation && inZone.isEmpty()) {
            m.areaClearTicks++;
            if (m.areaClearTicks >= AREA_CLEAR_CONFIRM_TICKS) {
                m.areaCleared = true;
            }
        } else {
            m.areaClearTicks = 0;
            if (!inZone.isEmpty()) m.areaCleared = false;
        }

        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        int n = planes.size();
        for (int i = 0; i < n; i++) {
            AircraftState a = planes.get(i);
            if (m.areaCleared) {
                out.put(a.id, rtbCommand(a, SubRole.STRIKER, m, "区域已肃清 · 自动返航"));
                continue;
            }
            if (a.ammoRemaining <= 0 || a.fuelFraction <= BINGO_FUEL) {
                out.put(a.id, rtbCommand(a, SubRole.STRIKER, m, a.ammoRemaining <= 0 ? "弹尽返航" : "低油返航"));
                continue;
            }

            if (a.role == AerialFormationEngine.Role.GUNSHIP) {
                out.put(a.id, computePylonTurnGunship(m, tick, a, i, inZone));
            } else {
                // Multi-wave wheeling dive passes over the red zone
                Threat tgt = inZone.isEmpty() ? null : pickPriorityTarget(inZone, false, i);
                double wheelR = Math.max(150.0, m.radius * 0.95);
                double angle = tick * 0.012 + (2.0 * Math.PI * i / Math.max(1, n));
                double passAlt = m.centerY + 55.0 + i * 12.0;

                if (tgt != null) {
                    double dist = Math.hypot(tgt.x - a.x, tgt.z - a.z);
                    // Dive through target if reasonably aligned, otherwise wheel around perimeter to set up next pass
                    double vx = a.vx, vz = a.vz;
                    double spd = Math.hypot(vx, vz);
                    double alignDot = spd > 0.1
                            ? ((tgt.x - a.x) * vx + (tgt.z - a.z) * vz) / (Math.max(1.0, dist) * spd)
                            : 1.0;
                    if (dist > 85.0 && (dist < 320.0 && alignDot > 0.45)) {
                        boolean fire = dist <= 170.0 && readyToFire(m, a.id, 10);
                        out.put(a.id, new ActionCommand(
                                a.id, SubRole.STRIKER,
                                tgt.x, tgt.y + 38.0 + i * 10.0, tgt.z,
                                1.95, 20.0,
                                fire, tgt.x, tgt.y, tgt.z, tgt.id,
                                dist <= 120.0, false, false,
                                "红圈俯冲清剿"
                        ));
                    } else {
                        // Wheel around outer ring to set up clean next pass (no tight stalling circles)
                        double aimX = m.centerX + Math.cos(angle + 0.45) * wheelR;
                        double aimZ = m.centerZ + Math.sin(angle + 0.45) * wheelR;
                        out.put(a.id, new ActionCommand(
                                a.id, SubRole.STRIKER,
                                aimX, passAlt + 30.0, aimZ,
                                1.90, 16.0,
                                false, 0, 0, 0, null,
                                false, false, false,
                                "车轮拉起占位"
                        ));
                    }
                } else {
                    // Rescan sweep orbit to confirm AREA CLEAR
                    double aimX = m.centerX + Math.cos(angle + 0.30) * (m.radius * 0.65);
                    double aimZ = m.centerZ + Math.sin(angle + 0.30) * (m.radius * 0.65);
                    out.put(a.id, new ActionCommand(
                            a.id, SubRole.STRIKER,
                            aimX, passAlt + 35.0, aimZ,
                            1.80, 14.0,
                            false, 0, 0, 0, null,
                            false, false, false,
                            "复扫确认清零"
                    ));
                }
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 3. BOMBING_RUN_AB (战术 3A · B-2 / 战略重轰 A → B 拉线轰炸)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepBombingRunAB(Mission m, long tick, List<AircraftState> planes) {
        double dx = m.endX - m.centerX;
        double dz = m.endZ - m.centerZ;
        double rawLen = Math.hypot(dx, dz);
        double runLen = Math.max(80.0, rawLen);
        double ux = rawLen > 1e-4 ? dx / rawLen : 0.0;
        double uz = rawLen > 1e-4 ? dz / rawLen : 1.0;
        double rx = -uz;
        double rz = ux;

        List<AircraftState> bombers = new ArrayList<>();
        List<AircraftState> escorts = new ArrayList<>();
        for (AircraftState a : planes) {
            if (a.role == AerialFormationEngine.Role.BOMBER) bombers.add(a);
            else escorts.add(a);
        }
        if (bombers.isEmpty()) {
            bombers.addAll(planes);
            escorts.clear();
        }

        double baseAlt = Math.max(195.0, m.centerY + 115.0);
        Map<UUID, ActionCommand> out = new LinkedHashMap<>();

        boolean allBombersDone = true;
        int bn = bombers.size();
        for (int i = 0; i < bn; i++) {
            AircraftState b = bombers.get(i);
            // Parallel wide abreast spacing so multiple B-2s carpet parallel strips cleanly!
            double sideOff = (i - (bn - 1) * 0.5) * 34.0;
            double bAlt = baseAlt + i * 12.0;

            if (Boolean.TRUE.equals(m.bomberDone.get(b.id)) || b.fuelFraction <= BINGO_FUEL) {
                out.put(b.id, rtbCommand(b, SubRole.BOMBER, m, "投弹完毕 · 合流返航"));
                continue;
            }
            allBombersDone = false;

            double relX = b.x - m.centerX;
            double relZ = b.z - m.centerZ;
            double along = relX * ux + relZ * uz;
            double cross = relX * rx + relZ * rz - sideOff;

            double alignX = m.centerX - ux * AB_ALIGN_LEAD_DIST + rx * sideOff;
            double alignZ = m.centerZ - uz * AB_ALIGN_LEAD_DIST + rz * sideOff;

            boolean aligned = Boolean.TRUE.equals(m.bomberAligned.get(b.id));
            if (!aligned) {
                double distAlign = Math.hypot(b.x - alignX, b.z - alignZ);
                double desiredHdg = AerialFormationEngine.headingFromVec(ux, uz);
                double curHdg = Math.hypot(b.vx, b.vz) > 0.1
                        ? AerialFormationEngine.headingFromVec(b.vx, b.vz) : b.headingDeg;
                double hdgErr = Math.abs(AerialFormationEngine.wrapDegrees(desiredHdg - curHdg));
                if (distAlign <= 65.0 || (along < -20.0 && Math.abs(cross) <= 22.0 && hdgErr <= 20.0)) {
                    aligned = true;
                    m.bomberAligned.put(b.id, true);
                }
            }

            if (!aligned) {
                // Fly to pre-alignment gate 270m behind Point A
                out.put(b.id, new ActionCommand(
                        b.id, SubRole.BOMBER,
                        alignX, bAlt, alignZ,
                        1.72, 12.0,
                        false, 0, 0, 0, null,
                        false, false, false,
                        "切入 A 点延长线对正"
                ));
            } else {
                // High-altitude level run straight from A -> B, spacing bombs evenly across [0, runLen]
                int dropped = m.bombsDropped.getOrDefault(b.id, 0);
                int total = Math.min(m.bombsPerBomber, Math.max(1, dropped + b.ammoRemaining));
                double nextDropAlong = (total <= 1) ? (runLen * 0.5) : (dropped * (runLen / Math.max(1, total - 1)));
                boolean fire = along >= 0.0 && along >= nextDropAlong && dropped < total && b.ammoRemaining > 0;
                if (fire) {
                    m.bombsDropped.put(b.id, dropped + 1);
                }

                boolean finishedRun = along >= runLen + 35.0 || (dropped >= total && along >= runLen * 0.6);
                if (finishedRun) {
                    m.bomberDone.put(b.id, true);
                    out.put(b.id, rtbCommand(b, SubRole.BOMBER, m, "B 点脱离 · 抛热诱返航"));
                } else {
                    double aimAlong = Math.min(runLen + 160.0, Math.max(along + 140.0, 80.0));
                    double aimX = m.centerX + ux * aimAlong + rx * sideOff;
                    double aimZ = m.centerZ + uz * aimAlong + rz * sideOff;
                    double dropX = m.centerX + ux * Math.min(runLen, Math.max(0.0, along)) + rx * sideOff;
                    double dropZ = m.centerZ + uz * Math.min(runLen, Math.max(0.0, along)) + rz * sideOff;
                    out.put(b.id, new ActionCommand(
                            b.id, SubRole.BOMBER,
                            aimX, bAlt, aimZ,
                            1.66, 8.0,
                            fire, dropX, m.centerY, dropZ, null,
                            false, false, false,
                            along < 0 ? "对正 A→B 轰炸走廊" : ("拉线投弹 " + (dropped + (fire ? 1 : 0)) + "/" + total)
                    ));
                }
            }
        }

        // Stealth escorts fly high cover above the lead bomber until all bombers finish
        AircraftState leadBomber = bombers.get(0);
        for (int i = 0; i < escorts.size(); i++) {
            AircraftState e = escorts.get(i);
            if (allBombersDone || e.fuelFraction <= BINGO_FUEL) {
                out.put(e.id, rtbCommand(e, SubRole.INTERCEPTOR, m, "轰炸完成 · 护送返航"));
                continue;
            }
            double side = (i % 2 == 0 ? 1.0 : -1.0) * (75.0 + (i / 2) * 30.0);
            out.put(e.id, new ActionCommand(
                    e.id, SubRole.INTERCEPTOR,
                    leadBomber.x + ux * 40.0 + rx * side,
                    baseAlt + 35.0 + i * 10.0,
                    leadBomber.z + uz * 40.0 + rz * side,
                    1.85, 16.0,
                    false, 0, 0, 0, null,
                    false, false, false,
                    "五代隐身高空护航"
            ));
        }

        return out;
    }

    // -------------------------------------------------------------------------
    // 4. AIRDROP_ESCORT_SPLIT (战术 2 · C-130 护伞 + 投后自动分流)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepAirdropEscortSplit(Mission m, long tick,
                                                            List<AircraftState> planes,
                                                            List<Threat> threats) {
        List<AircraftState> transports = new ArrayList<>();
        List<AircraftState> escorts = new ArrayList<>();
        for (AircraftState a : planes) {
            if (a.role == AerialFormationEngine.Role.TRANSPORT) transports.add(a);
            else escorts.add(a);
        }

        boolean allDropped = !transports.isEmpty() && transports.stream().allMatch(AircraftState::dropCompleted);
        if (allDropped && !m.airdropSplitTriggered) {
            m.airdropSplitTriggered = true;
            // Heavy package (>=3 escorts): 2 escorts RTB with C-130s, rest stay for Battlefield CAP + Support!
            // Light package (1-2 escorts): all escorts RTB with C-130.
            int rtbQuota = escorts.size() >= 3 ? 2 : escorts.size();
            for (int i = 0; i < escorts.size(); i++) {
                m.splitAssignments.put(escorts.get(i).id, i < rtbQuota ? SubRole.RTB_ESCORT : SubRole.BATTLEFIELD_CAP);
            }
        }

        double toDropX = m.centerX - m.homeX;
        double toDropZ = m.centerZ - m.homeZ;
        double dropAxisLen = Math.max(1.0, Math.hypot(toDropX, toDropZ));
        double ax = toDropX / dropAxisLen;
        double az = toDropZ / dropAxisLen;
        double rx = -az;
        double rz = ax;

        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        double dropAlt = Math.max(170.0, m.centerY + 95.0);

        for (int i = 0; i < transports.size(); i++) {
            AircraftState c130 = transports.get(i);
            if (c130.dropCompleted) {
                out.put(c130.id, rtbCommand(c130, SubRole.TRANSPORT, m, "空投完毕 · 返航"));
                continue;
            }
            // Stagger multi-C130 drop points by 26m along drop axis to prevent mid-air chute collision
            double offsetAlong = (i - (transports.size() - 1) * 0.5) * AIRDROP_STAGGER_SPACING;
            double myDropX = m.centerX + ax * offsetAlong;
            double myDropZ = m.centerZ + az * offsetAlong;
            double dist = Math.hypot(myDropX - c130.x, myDropZ - c130.z);
            boolean triggerDrop = dist <= 52.0;
            out.put(c130.id, new ActionCommand(
                    c130.id, SubRole.TRANSPORT,
                    myDropX + ax * 80.0, dropAlt + i * 10.0, myDropZ + az * 80.0,
                    dist <= 165.0 ? 1.45 : 1.55, 10.0,
                    false, 0, 0, 0, null,
                    dist <= 165.0, triggerDrop, false,
                    triggerDrop ? "绿灯投放步战车" : "对正错开空投点"
            ));
        }

        AircraftState leadTransport = transports.isEmpty() ? null : transports.get(0);
        for (int i = 0; i < escorts.size(); i++) {
            AircraftState e = escorts.get(i);
            if (e.fuelFraction <= BINGO_FUEL) {
                out.put(e.id, rtbCommand(e, SubRole.RTB_ESCORT, m, "低油返航"));
                continue;
            }

            if (m.airdropSplitTriggered) {
                SubRole postRole = m.splitAssignments.getOrDefault(e.id, SubRole.RTB_ESCORT);
                if (postRole == SubRole.RTB_ESCORT) {
                    if (leadTransport != null) {
                        double side = (i % 2 == 0 ? 1.0 : -1.0) * 58.0;
                        out.put(e.id, new ActionCommand(
                                e.id, SubRole.RTB_ESCORT,
                                leadTransport.x - ax * 30.0 + rx * side,
                                leadTransport.y + 18.0 + i * 8.0,
                                leadTransport.z - az * 30.0 + rz * side,
                                1.65, 14.0,
                                false, 0, 0, 0, null,
                                false, false, true,
                                "分流 · 护送 C-130 返航"
                        ));
                    } else {
                        out.put(e.id, rtbCommand(e, SubRole.RTB_ESCORT, m, "护送返航"));
                    }
                } else {
                    // BATTLEFIELD_CAP: Air superiority strictly highest priority, then ground support outside 25m
                    Threat airTgt = findNearest(threats, m.centerX, m.centerZ, m.radius + 90.0, true, 0.0);
                    Threat gndTgt = airTgt == null
                            ? findNearest(threats, m.centerX, m.centerZ, m.radius + 40.0, false, AIRDROP_NO_CRATER_RADIUS)
                            : null;
                    Threat chosen = airTgt != null ? airTgt : gndTgt;
                    if (chosen != null && e.ammoRemaining > 0) {
                        double dist = Math.hypot(chosen.x - e.x, chosen.z - e.z);
                        boolean fire = dist <= 180.0 && readyToFire(m, e.id, 12);
                        out.put(e.id, new ActionCommand(
                                e.id, SubRole.BATTLEFIELD_CAP,
                                chosen.x, Math.max(m.centerY + 60.0, chosen.y + 35.0), chosen.z,
                                airTgt != null ? 2.30 : 1.90, 20.0,
                                fire, chosen.x, chosen.y, chosen.z, chosen.id,
                                dist <= 130.0, false, false,
                                airTgt != null ? "留守 · 拦截空中威胁" : "留守 · 外围对地支援"
                        ));
                    } else {
                        double ang = tick * 0.012 + i * 1.8;
                        out.put(e.id, new ActionCommand(
                                e.id, SubRole.BATTLEFIELD_CAP,
                                m.centerX + Math.cos(ang) * 145.0,
                                Math.max(170.0, m.centerY + 90.0) + i * 12.0,
                                m.centerZ + Math.sin(ang) * 145.0,
                                1.85, 14.0,
                                false, 0, 0, 0, null,
                                false, false, false,
                                "留守 · 战区保空优"
                        ));
                    }
                }
            } else {
                // Pre-drop escort: odd indices sweep outer perimeter AA (25..130m), even indices run close flare curtain
                boolean outerSweep = (i % 2 == 0);
                if (outerSweep) {
                    Threat outerThreat = findNearest(threats, m.centerX, m.centerZ, 150.0, false, AIRDROP_NO_CRATER_RADIUS);
                    if (outerThreat != null && e.ammoRemaining > 0) {
                        double dist = Math.hypot(outerThreat.x - e.x, outerThreat.z - e.z);
                        boolean fire = dist <= 175.0 && readyToFire(m, e.id, 12);
                        out.put(e.id, new ActionCommand(
                                e.id, SubRole.OUTER_SWEEP,
                                outerThreat.x, Math.max(m.centerY + 55.0, outerThreat.y + 35.0), outerThreat.z,
                                2.05, 18.0,
                                fire, outerThreat.x, outerThreat.y, outerThreat.z, outerThreat.id,
                                dist <= 130.0, false, false,
                                "前出清理外围防空 (25m零弹坑)"
                        ));
                    } else {
                        double ang = tick * 0.014 + i * 1.5;
                        out.put(e.id, new ActionCommand(
                                e.id, SubRole.OUTER_SWEEP,
                                m.centerX + Math.cos(ang) * 125.0, dropAlt + 25.0 + i * 8.0, m.centerZ + Math.sin(ang) * 125.0,
                                1.95, 16.0,
                                false, 0, 0, 0, null,
                                true, false, false,
                                "外围清障警戒"
                        ));
                    }
                } else {
                    double side = (i % 4 == 1 ? 1.0 : -1.0) * 60.0;
                    double refX = leadTransport != null ? leadTransport.x : m.centerX;
                    double refZ = leadTransport != null ? leadTransport.z : m.centerZ;
                    out.put(e.id, new ActionCommand(
                            e.id, SubRole.CLOSE_ESCORT,
                            refX + ax * 35.0 + rx * side, dropAlt + 16.0 + i * 8.0, refZ + az * 35.0 + rz * side,
                            1.65, 14.0,
                            false, 0, 0, 0, null,
                            true, false, false,
                            "贴翼护伞 · 抛热诱铁幕"
                    ));
                }
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 5. CAS_ARMOR_PRIORITY (战术 6B · A-10A 装甲最高优先级车轮俯冲)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepCasArmorPriority(Mission m, long tick,
                                                          List<AircraftState> planes,
                                                          List<Threat> threats) {
        List<Threat> groundThreats = new ArrayList<>();
        for (Threat t : threats) {
            if (!t.alive || t.threatClass == ThreatClass.AIRBORNE) continue;
            if (Math.hypot(t.x - m.centerX, t.z - m.centerZ) <= m.radius + 40.0) {
                groundThreats.add(t);
            }
        }
        boolean anyOnStation = false;
        for (AircraftState a : planes) {
            if (Math.hypot(a.x - m.centerX, a.z - m.centerZ) <= m.radius + 140.0) {
                anyOnStation = true;
                break;
            }
        }
        if (anyOnStation && groundThreats.isEmpty()) {
            m.areaClearTicks++;
            if (m.areaClearTicks >= AREA_CLEAR_CONFIRM_TICKS) m.areaCleared = true;
        } else {
            m.areaClearTicks = 0;
            if (!groundThreats.isEmpty()) m.areaCleared = false;
        }

        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        int n = planes.size();
        for (int i = 0; i < n; i++) {
            AircraftState a = planes.get(i);
            if (m.areaCleared || a.ammoRemaining <= 0 || a.fuelFraction <= BINGO_FUEL) {
                out.put(a.id, rtbCommand(a, SubRole.STRIKER, m,
                        m.areaCleared ? "装甲肃清 · 返航" : (a.ammoRemaining <= 0 ? "弹尽返航" : "低油返航")));
                continue;
            }
            // Strict armor-first priority: ARMORED_VEHICLE > ANTI_AIR > LIGHT_VEHICLE > INFANTRY
            Threat tgt = pickPriorityTarget(groundThreats, true, i);
            double wheelR = Math.max(165.0, m.radius * 0.95);
            double angle = tick * 0.011 + (2.0 * Math.PI * i / Math.max(1, n));
            if (tgt != null) {
                double dist = Math.hypot(tgt.x - a.x, tgt.z - a.z);
                double spd = Math.hypot(a.vx, a.vz);
                double alignDot = spd > 0.1
                        ? ((tgt.x - a.x) * a.vx + (tgt.z - a.z) * a.vz) / (Math.max(1.0, dist) * spd) : 1.0;
                if (dist > 75.0 && dist < 310.0 && alignDot > 0.42) {
                    boolean fire = dist <= 165.0 && readyToFire(m, a.id, 8);
                    String tag = (tgt.threatClass == ThreatClass.ARMORED_VEHICLE || tgt.threatClass == ThreatClass.ANTI_AIR)
                            ? "优先开罐重甲" : "俯冲舔地清剿";
                    out.put(a.id, new ActionCommand(
                            a.id, SubRole.STRIKER,
                            tgt.x, tgt.y + 34.0 + i * 10.0, tgt.z,
                            1.70, 20.0,
                            fire, tgt.x, tgt.y, tgt.z, tgt.id,
                            dist <= 115.0, false, false, tag
                    ));
                } else {
                    out.put(a.id, new ActionCommand(
                            a.id, SubRole.STRIKER,
                            m.centerX + Math.cos(angle + 0.45) * wheelR,
                            m.centerY + 85.0 + i * 12.0,
                            m.centerZ + Math.sin(angle + 0.45) * wheelR,
                            1.75, 15.0,
                            false, 0, 0, 0, null,
                            false, false, false, "A-10 车轮拉起占位"
                    ));
                }
            } else {
                out.put(a.id, new ActionCommand(
                        a.id, SubRole.STRIKER,
                        m.centerX + Math.cos(angle + 0.30) * 140.0,
                        m.centerY + 85.0 + i * 12.0,
                        m.centerZ + Math.sin(angle + 0.30) * 140.0,
                        1.70, 14.0,
                        false, 0, 0, 0, null,
                        false, false, false, "复扫确认无装甲残余"
                ));
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // 6. GUNSHIP_PYLON (战术 6A · AC-130U 持续侧舷盘旋压制)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepGunshipPylon(Mission m, long tick,
                                                      List<AircraftState> planes,
                                                      List<Threat> threats) {
        List<Threat> inRange = new ArrayList<>();
        for (Threat t : threats) {
            if (!t.alive || t.threatClass == ThreatClass.AIRBORNE) continue;
            if (Math.hypot(t.x - m.centerX, t.z - m.centerZ) <= m.radius + 30.0) inRange.add(t);
        }
        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        for (int i = 0; i < planes.size(); i++) {
            AircraftState a = planes.get(i);
            if (a.ammoRemaining <= 0 || a.fuelFraction <= BINGO_FUEL) {
                out.put(a.id, rtbCommand(a, SubRole.GUNSHIP, m, a.ammoRemaining <= 0 ? "弹尽返航" : "低油返航"));
                continue;
            }
            out.put(a.id, computePylonTurnGunship(m, tick, a, i, inRange));
        }
        return out;
    }

    private ActionCommand computePylonTurnGunship(Mission m, long tick, AircraftState a, int idx, List<Threat> targets) {
        double orbitR = Math.max(155.0, Math.min(205.0, m.radius));
        double alt = Math.max(160.0, m.centerY + 88.0) + idx * 14.0;
        double[] ovf = AerialFormationEngine.orbitVectorFieldAim(a.x, a.z, m.centerX, m.centerZ, orbitR, -1, 80.0);
        boolean onPylon = Math.abs(Math.hypot(a.x - m.centerX, a.z - m.centerZ) - orbitR) <= 55.0;
        Threat tgt = targets.isEmpty() ? null : pickPriorityTarget(targets, true, idx);
        boolean fire = onPylon && tgt != null && readyToFire(m, a.id, 9);
        return new ActionCommand(
                a.id, SubRole.GUNSHIP,
                ovf[0], alt, ovf[1],
                1.48, 12.0,
                fire, tgt != null ? tgt.x : m.centerX, tgt != null ? tgt.y : m.centerY, tgt != null ? tgt.z : m.centerZ,
                tgt != null ? tgt.id : null,
                false, false, false,
                onPylon ? (tgt != null ? "侧舷盘旋持续压制" : "侧舷盘旋待目标") : "切入 Pylon Turn 压制圈"
        );
    }

    // -------------------------------------------------------------------------
    // 7. MQ9_ISR_RECON (战术 7 · 高空侦察天眼 & 静默精确斩首)
    // -------------------------------------------------------------------------
    private Map<UUID, ActionCommand> stepMq9IsrRecon(Mission m, long tick,
                                                     List<AircraftState> planes,
                                                     List<Threat> threats) {
        double scanRadius = Math.max(180.0, m.radius);
        // Contacts stay plotted on the C2 map once marked; only drop contacts that are no longer alive.
        m.detectedThreats.removeIf(id -> threats.stream().noneMatch(t -> t.id.equals(id) && t.alive));

        Map<UUID, ActionCommand> out = new LinkedHashMap<>();
        for (int i = 0; i < planes.size(); i++) {
            AircraftState a = planes.get(i);
            if (a.fuelFraction <= BINGO_FUEL) {
                out.put(a.id, rtbCommand(a, SubRole.RECON_DRONE, m, "低油返航"));
                continue;
            }
            // Scan all threats within 200m of the MQ-9's ground projection
            Threat precisionTarget = null;
            for (Threat t : threats) {
                if (!t.alive) continue;
                if (Math.hypot(t.x - a.x, t.z - a.z) <= scanRadius
                        || Math.hypot(t.x - m.centerX, t.z - m.centerZ) <= scanRadius) {
                    m.detectedThreats.add(t.id);
                    if (t.id.equals(m.precisionStrikeTargetId)) {
                        precisionTarget = t;
                    }
                }
            }

            double orbitR = 175.0;
            double alt = Math.max(185.0, m.centerY + 108.0) + i * 12.0;
            double[] ovf = AerialFormationEngine.orbitVectorFieldAim(a.x, a.z, m.centerX, m.centerZ, orbitR, 1, 80.0);

            // Silent by default! Only fires if commander explicitly ordered precision strike on a detected target.
            boolean fire = precisionTarget != null && a.ammoRemaining > 0 && readyToFire(m, a.id, 30);
            if (fire) {
                m.precisionStrikeTargetId = null; // Consume single-shot precision order
            }
            out.put(a.id, new ActionCommand(
                    a.id, SubRole.RECON_DRONE,
                    ovf[0], alt, ovf[1],
                    1.38, 10.0,
                    fire,
                    precisionTarget != null ? precisionTarget.x : 0,
                    precisionTarget != null ? precisionTarget.y : 0,
                    precisionTarget != null ? precisionTarget.z : 0,
                    precisionTarget != null ? precisionTarget.id : null,
                    false, false, false,
                    fire ? "静默精确斩首" : ("高空侦察 · 标绘 " + m.detectedThreats.size() + " 目标")
            ));
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------
    private ActionCommand rtbCommand(AircraftState a, SubRole role, Mission m, String label) {
        return new ActionCommand(
                a.id, role,
                m.homeX, Math.max(160.0, a.y), m.homeZ,
                1.80, 14.0,
                false, 0, 0, 0, null,
                true, false, true, label
        );
    }

    private boolean readyToFire(Mission m, UUID aircraftId, int cooldownTicks) {
        int cd = m.fireCooldown.getOrDefault(aircraftId, 0);
        if (cd > 0) {
            m.fireCooldown.put(aircraftId, cd - 1);
            return false;
        }
        m.fireCooldown.put(aircraftId, cooldownTicks);
        return true;
    }

    public static Threat pickPriorityTarget(List<Threat> threats, boolean armorFirst, int tieOffset) {
        if (threats.isEmpty()) return null;
        List<Threat> ranked = new ArrayList<>(threats);
        ranked.sort(Comparator.comparingInt(t -> threatPriority(t.threatClass, armorFirst)));
        int bestPri = threatPriority(ranked.get(0).threatClass, armorFirst);
        List<Threat> top = new ArrayList<>();
        for (Threat t : ranked) {
            if (threatPriority(t.threatClass, armorFirst) == bestPri) top.add(t);
        }
        return top.get(Math.abs(tieOffset) % top.size());
    }

    private static int threatPriority(ThreatClass c, boolean armorFirst) {
        if (armorFirst) {
            return switch (c) {
                case ARMORED_VEHICLE -> 0;
                case ANTI_AIR -> 1;
                case LIGHT_VEHICLE -> 2;
                case INFANTRY -> 3;
                case AIRBORNE -> 4;
            };
        }
        return switch (c) {
            case ANTI_AIR -> 0;
            case ARMORED_VEHICLE -> 1;
            case LIGHT_VEHICLE -> 2;
            case INFANTRY -> 3;
            case AIRBORNE -> 4;
        };
    }

    private static Threat findNearest(List<Threat> threats, double cx, double cz,
                                      double maxRadius, boolean airOnly, double minExcludeRadius) {
        Threat best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Threat t : threats) {
            if (!t.alive) continue;
            if (airOnly && t.threatClass != ThreatClass.AIRBORNE) continue;
            if (!airOnly && t.threatClass == ThreatClass.AIRBORNE) continue;
            double d = Math.hypot(t.x - cx, t.z - cz);
            if (d <= maxRadius && d >= minExcludeRadius && d < bestDist) {
                bestDist = d;
                best = t;
            }
        }
        return best;
    }
}
