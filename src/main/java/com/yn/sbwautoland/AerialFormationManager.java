package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * Minecraft server-side bridge between {@link AerialFormationEngine} and {@link AutoLandController}.
 * Manages post-takeoff RENDEZVOUS (offset Orbit Vector Field) and INGRESS (leader-follower formation flight)
 * without touching ground taxiing/runway scheduling.
 */
final class AerialFormationManager {
    private static final AerialFormationEngine ENGINE = new AerialFormationEngine();
    private static final Map<UUID, Long> LAST_EVAL_TICK = new HashMap<>();
    private static final Map<UUID, Map<UUID, AerialFormationEngine.GuidanceCommand>> CACHED_CMDS = new HashMap<>();
    private static final Set<UUID> ANNOUNCED_INGRESS = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_RELEASE = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_DECOY = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_EVADE = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_REJOIN = new HashSet<>();

    private AerialFormationManager() {}

    static void clearAll() {
        ENGINE.clear();
        LAST_EVAL_TICK.clear();
        CACHED_CMDS.clear();
        ANNOUNCED_INGRESS.clear();
        ANNOUNCED_RELEASE.clear();
        ANNOUNCED_DECOY.clear();
        ANNOUNCED_EVADE.clear();
        ANNOUNCED_REJOIN.clear();
    }

    /**
     * Pre-registers a multi-aircraft formation upon wave dispatch so the first aircraft to finish climbing
     * immediately knows how many teammates to wait for in RENDEZVOUS.
     */
    static void registerFormation(UUID formationId, int expectedMembers, AirportConfig.Airport airport,
                                  AirportConfig.Airport.Runway runway, Vec3 target, boolean standby) {
        if (formationId == null || expectedMembers < 2 || airport == null || target == null) return;
        AirportConfig.Airport.Runway rw = runway != null ? runway : airport.runways().get(0);
        ENGINE.registerFormation(
                formationId,
                expectedMembers,
                airport.touchdownX, airport.touchdownZ,
                rw.fwdX(), rw.fwdZ(),
                rw.holdAltitude,
                target.x, target.y, target.z,
                standby
        );
        ANNOUNCED_INGRESS.remove(formationId);
        ANNOUNCED_RELEASE.remove(formationId);
        ANNOUNCED_DECOY.remove(formationId);
        ANNOUNCED_EVADE.remove(formationId);
        ANNOUNCED_REJOIN.remove(formationId);
    }

    static void notifyNukeReleased(ServerLevel level, UUID formationId) {
        if (level == null || formationId == null) return;
        ENGINE.notifyNukeReleased(formationId, level.getGameTime());
    }

    static boolean enterPostNukeRejoin(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task == null || task.formationId == null) return false;
        AerialFormationEngine.Formation f = ENGINE.get(task.formationId);
        if (f == null || f.shape != AerialFormationEngine.Shape.NUCLEAR_STRIKE_ESCORT || !f.nukeReleased) {
            return false;
        }
        if (f.stage == AerialFormationEngine.Stage.RTB_READY) return false;
        task.phase = AutoLandController.PHASE_FORMATION_INGRESS;
        task.stageTicks = 0;
        return true;
    }

    static void retarget(UUID formationId, Vec3 target, boolean standby) {
        if (formationId == null || target == null) return;
        ENGINE.retarget(formationId, target.x, target.y, target.z, standby);
        ANNOUNCED_RELEASE.remove(formationId);
    }

    static boolean setLeader(UUID formationId, UUID newLeaderId) {
        return ENGINE.setLeader(formationId, newLeaderId);
    }

    /**
     * Called when an aircraft completes PHASE_CLIMB. Returns true if the aircraft was accepted into
     * aerial formation RENDEZVOUS / INGRESS; false if solo (caller falls through to normal enroute).
     */
    static boolean onClimbComplete(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task == null || task.formationId == null || task.strikeTarget == null
                || task.returnToBase || task.recallRequested) {
            return false;
        }
        if (task.mode != AutoLandController.MODE_CAS_STRIKE && task.mode != AutoLandController.MODE_AIRDROP_SORTIE) {
            return false;
        }

        List<AutoLandController.Task> peers = AutoLandController.formationTasks(task.missionLevel, task.formationId);
        AerialFormationEngine.Formation formation = ENGINE.get(task.formationId);

        if (formation == null) {
            if (peers.size() < 2) {
                return false; // Solo flight: skip rendezvous completely
            }
            AirportConfig.Airport.Runway rw = task.activeRunway != null
                    ? task.activeRunway : task.airport.runways().get(0);
            formation = ENGINE.registerFormation(
                    task.formationId,
                    peers.size(),
                    task.airport.touchdownX, task.airport.touchdownZ,
                    rw.fwdX(), rw.fwdZ(),
                    rw.holdAltitude,
                    task.strikeTarget.x, task.strikeTarget.y, task.strikeTarget.z,
                    task.standby
            );
        }

        if (formation.stage == AerialFormationEngine.Stage.RELEASED) {
            return false;
        }
        if (peers.size() < 2 && formation.expectedMembers < 2) {
            return false;
        }

        task.phase = (formation.stage == AerialFormationEngine.Stage.INGRESS)
                ? AutoLandController.PHASE_FORMATION_INGRESS
                : AutoLandController.PHASE_FORMATION_RENDEZVOUS;
        task.stageTicks = 0;

        ServerPlayer cmd = commanderOf(vehicle, task);
        if (cmd != null) {
            String name = task.mode == AutoLandController.MODE_AIRDROP_SORTIE
                    ? "C-130" : (task.aircraft != null ? task.aircraft.name() : "战机");
            if (task.phase == AutoLandController.PHASE_FORMATION_RENDEZVOUS) {
                cmd.displayClientMessage(Component.literal(String.format(
                        "§b[空中编队] ✈ %s 爬升完毕，切入外围集合圈 (%.0f, %.0f) 等待编队集结！",
                        name, formation.rendezvous.centerX(), formation.rendezvous.centerZ())), false);
            } else {
                cmd.displayClientMessage(Component.literal("§b[空中编队] ✈ " + name + " 爬升完毕，正在加速归队！"), false);
            }
        }
        return true;
    }

    /**
     * Per-tick flight controller for PHASE_FORMATION_RENDEZVOUS and PHASE_FORMATION_INGRESS.
     */
    static void tick(VehicleEntity vehicle, AutoLandController.Task task) {
        vehicle.setGearUp(true);
        if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            vehicle.setInvulnerable(true);
            vehicle.resetFallDistance();
        }
        task.stageTicks++;

        if (task.formationId == null || task.strikeTarget == null || task.returnToBase || task.recallRequested) {
            releaseToMission(vehicle, task);
            return;
        }

        long now = task.missionLevel.getGameTime();
        Map<UUID, AerialFormationEngine.GuidanceCommand> cmds = evaluateIfNeeded(task.missionLevel, task.formationId, now);
        AerialFormationEngine.GuidanceCommand cmd = cmds.get(task.aircraftId);

        if (cmd == null || cmd.shouldRelease()) {
            AerialFormationEngine.Formation f = ENGINE.get(task.formationId);
            if (f != null && f.stage == AerialFormationEngine.Stage.RTB_READY) {
                vehicle.setSprintInputDown(false);
                vehicle.setForwardInputDown(false);
                if (ANNOUNCED_RELEASE.add(task.formationId)) {
                    ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                    if (cmdPlayer != null) {
                        cmdPlayer.displayClientMessage(Component.literal(
                                "§a[核突防编队] ✅ 高空安全区重组完毕，全队返航归建！"), false);
                    }
                }
                AutoLandController.beginReturn(task);
                return;
            }
            boolean earlyEscortBreak = f != null && f.stage == AerialFormationEngine.Stage.INGRESS;
            if (earlyEscortBreak) {
                ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                if (cmdPlayer != null && task.aircraft != null) {
                    cmdPlayer.displayClientMessage(Component.literal(
                            "§d[空中编队] ✈ 前导护航机 " + task.aircraft.name() + " 提前脱离编队前出压制防空！"), false);
                }
            } else if (ANNOUNCED_RELEASE.add(task.formationId)) {
                ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                if (cmdPlayer != null) {
                    cmdPlayer.displayClientMessage(Component.literal(
                            "§6[空中编队] ✈ 编队已抵近目标外围，解除队形并展开各自战术执行！"), false);
                }
            }
            releaseToMission(vehicle, task);
            return;
        }

        // Nuclear escort tactical feedback, decoy flares & SEAD anti-air suppression
        if (cmd.tactic() == AerialFormationEngine.EscortTactic.SEAD_DECOY_DIVE) {
            vehicle.setSprintInputDown(true);
            if (ANNOUNCED_DECOY.add(task.formationId)) {
                ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                if (cmdPlayer != null) {
                    cmdPlayer.displayClientMessage(Component.literal(
                            "§d[核突防护航] ✈ 前导护航机全加力下高佯攻，密集抛洒热诱弹并压制地面防空！"), false);
                }
            }
            if (task.stageTicks % 12 == 0) {
                performSeadSuppression(vehicle, task);
            }
        } else if (cmd.tactic() == AerialFormationEngine.EscortTactic.BLAST_EVADE) {
            vehicle.setSprintInputDown(true);
            if (ANNOUNCED_EVADE.add(task.formationId)) {
                ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                if (cmdPlayer != null) {
                    cmdPlayer.displayClientMessage(Component.literal(
                            "§e[核突防护航] ⚠ 强-5 进入甩投窗口，护航机急转拉起避开爆心！"), false);
                }
            }
        } else if (cmd.tactic() == AerialFormationEngine.EscortTactic.REJOIN_CLIMB) {
            vehicle.setSprintInputDown(false);
            if (ANNOUNCED_REJOIN.add(task.formationId)) {
                ServerPlayer cmdPlayer = commanderOf(vehicle, task);
                if (cmdPlayer != null) {
                    cmdPlayer.displayClientMessage(Component.literal(
                            "§b[核突防护航] ✈ 核弹已投下，全队同步拉起至高空安全区重新编队！"), false);
                }
            }
        }

        if (cmd.decoyFlares() && task.stageTicks % 5 == 0) {
            AutoLandController.spawnDecoyFlares(vehicle, 2);
        }

        int desiredPhase = (cmd.stage() == AerialFormationEngine.Stage.RENDEZVOUS)
                ? AutoLandController.PHASE_FORMATION_RENDEZVOUS
                : AutoLandController.PHASE_FORMATION_INGRESS;

        if (desiredPhase == AutoLandController.PHASE_FORMATION_INGRESS
                && ANNOUNCED_INGRESS.add(task.formationId)) {
            AerialFormationEngine.Formation f = ENGINE.get(task.formationId);
            String shapeLabel = f == null ? "编队" : shapeLabel(f.shape);
            ServerPlayer cmdPlayer = commanderOf(vehicle, task);
            if (cmdPlayer != null) {
                cmdPlayer.displayClientMessage(Component.literal(
                        "§a[空中编队] ✅ 集结完毕！全队按「" + shapeLabel + "」切线出击，奔袭目标！"), false);
            }
        }

        task.phase = desiredPhase;
        CasFlightDirector.fly(
                vehicle,
                task,
                new Vec3(cmd.aimX(), cmd.aimY(), cmd.aimZ()),
                cmd.speed(),
                cmd.pitchLimitDeg()
        );
    }

    private static Map<UUID, AerialFormationEngine.GuidanceCommand> evaluateIfNeeded(
            ServerLevel level, UUID formationId, long now) {
        Long last = LAST_EVAL_TICK.get(formationId);
        if (last != null && last == now) {
            return CACHED_CMDS.getOrDefault(formationId, Map.of());
        }

        List<AutoLandController.Task> peers = AutoLandController.formationTasks(level, formationId);
        if (peers.isEmpty()) {
            ENGINE.remove(formationId);
            LAST_EVAL_TICK.remove(formationId);
            CACHED_CMDS.remove(formationId);
            return Map.of();
        }

        List<AerialFormationEngine.MemberState> members = new ArrayList<>(peers.size());
        for (AutoLandController.Task pt : peers) {
            if (pt.returnToBase || pt.recallRequested) continue;
            if (!(level.getEntity(pt.aircraftId) instanceof VehicleEntity pv) || !pv.isAlive() || pv.isWreck()) {
                continue;
            }
            boolean airborne = pt.phase == AutoLandController.PHASE_FORMATION_RENDEZVOUS
                    || pt.phase == AutoLandController.PHASE_FORMATION_INGRESS
                    || pt.phase == AutoLandController.PHASE_STRIKE_ENROUTE
                    || pt.phase == AutoLandController.PHASE_STRIKE_ATTACK
                    || pt.phase == AutoLandController.PHASE_STRIKE_EGRESS;
            AerialFormationEngine.Role role = classifyRole(pt);
            double cruise = preferredCruiseSpeed(pt, role);
            double maxSpd = maxFormationSpeed(pt, role);
            double releaseDist = releaseDistanceFor(pt, role);
            Vec3 vel = pv.getDeltaMovement();
            members.add(new AerialFormationEngine.MemberState(
                    pt.aircraftId,
                    pt.formationSlot,
                    role,
                    airborne,
                    pv.getX(), pv.getY(), pv.getZ(),
                    vel.x, vel.z,
                    pv.getYRot(),
                    cruise,
                    maxSpd,
                    releaseDist
            ));
        }

        Map<UUID, AerialFormationEngine.GuidanceCommand> result = ENGINE.step(formationId, now, members);
        LAST_EVAL_TICK.put(formationId, now);
        CACHED_CMDS.put(formationId, result);
        return result;
    }

    private static void releaseToMission(VehicleEntity vehicle, AutoLandController.Task task) {
        task.stageTicks = 0;
        task.attackDirection = null;
        task.approachAligned = false;
        if (task.recallRequested || task.returnToBase) {
            task.phase = AutoLandController.PHASE_RTB_HOLD;
            return;
        }
        if (TacticalAttackManager.enterIfConfigured(vehicle, task)) {
            return;
        }
        if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            task.phase = AutoLandController.PHASE_AIRDROP_ENROUTE;
        } else {
            task.phase = AutoLandController.PHASE_STRIKE_ENROUTE;
        }
    }

    private static void performSeadSuppression(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task.strikeTarget == null || task.quota.rounds <= 0) return;
        Vec3 tgt = task.strikeTarget;
        if (Math.hypot(vehicle.getX() - tgt.x, vehicle.getZ() - tgt.z) > 680.0) return;
        var box = new net.minecraft.world.phys.AABB(
                tgt.x - 160, tgt.y - 30, tgt.z - 160,
                tgt.x + 160, tgt.y + 80, tgt.z + 160);
        net.minecraft.world.entity.Entity best = null;
        int bestPriority = -1;
        for (var e : task.missionLevel.getEntities(vehicle, box)) {
            if (!EngagementPolicy.target(vehicle, e)) continue;
            int pri = 1;
            if (e instanceof VehicleEntity) {
                String id = String.valueOf(net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getKey(e.getType())).toLowerCase(Locale.ROOT);
                // Highest priority: anti-air / SAM / radar / flak vehicles, then other enemy vehicles
                if (id.contains("aa") || id.contains("sam") || id.contains("flak") || id.contains("radar")
                        || id.contains("tunguska") || id.contains("pantsir") || id.contains("625") || id.contains("ciws")) {
                    pri = 10;
                } else {
                    pri = 5;
                }
            }
            if (pri > bestPriority) {
                bestPriority = pri;
                best = e;
            }
        }
        Vec3 aim = best != null ? best.position() : tgt;
        if (task.quota.fire()) {
            EngagementPolicy.spawnStrikeVisual(task.missionLevel, vehicle.position().add(0, -1.2, 0), aim, 8.0);
            EngagementPolicy.impact(task.missionLevel, aim, 8.0, 95.0f, vehicle);
        }
    }

    private static AerialFormationEngine.Role classifyRole(AutoLandController.Task t) {
        if (t.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            return AerialFormationEngine.Role.TRANSPORT;
        }
        if (t.loadout != null && t.loadout.mode() == AircraftCatalog.Q5_NUKE) {
            return AerialFormationEngine.Role.NUKE_STRIKER;
        }
        if (t.aircraft == null) return AerialFormationEngine.Role.FIGHTER;
        if (t.aircraft.drone()) return AerialFormationEngine.Role.DRONE;
        return switch (t.aircraft.aircraftClass()) {
            case AircraftCatalog.CLASS_FIGHTER -> AerialFormationEngine.Role.FIGHTER;
            case AircraftCatalog.CLASS_STRIKE -> AerialFormationEngine.Role.STRIKE;
            case AircraftCatalog.CLASS_CAS -> AerialFormationEngine.Role.CAS;
            case AircraftCatalog.CLASS_BOMBER -> AerialFormationEngine.Role.BOMBER;
            case AircraftCatalog.CLASS_GUNSHIP_ORBIT -> AerialFormationEngine.Role.GUNSHIP;
            default -> AerialFormationEngine.Role.FIGHTER;
        };
    }

    private static double preferredCruiseSpeed(AutoLandController.Task t, AerialFormationEngine.Role role) {
        if (role == AerialFormationEngine.Role.TRANSPORT) return 1.55;
        if (role == AerialFormationEngine.Role.BOMBER) return 1.66;
        if (role == AerialFormationEngine.Role.GUNSHIP) return 1.50;
        if (role == AerialFormationEngine.Role.DRONE) return 1.45;
        if (t.loadout != null && t.loadout.mode() == AircraftCatalog.Q5_NUKE) return 2.15;
        return 1.80;
    }

    private static double maxFormationSpeed(AutoLandController.Task t, AerialFormationEngine.Role role) {
        if (role == AerialFormationEngine.Role.TRANSPORT) return 1.85;
        if (role == AerialFormationEngine.Role.BOMBER) return 2.00;
        if (role == AerialFormationEngine.Role.GUNSHIP || role == AerialFormationEngine.Role.DRONE) return 1.85;
        return 2.45;
    }

    private static double releaseDistanceFor(AutoLandController.Task t, AerialFormationEngine.Role role) {
        if (t.loadout != null && t.loadout.mode() == AircraftCatalog.SCALP) return 650.0;
        if (role == AerialFormationEngine.Role.TRANSPORT) return 420.0;
        if (role == AerialFormationEngine.Role.FIGHTER) return 560.0;
        return 520.0;
    }

    private static String shapeLabel(AerialFormationEngine.Shape shape) {
        return switch (shape) {
            case PAIR -> "双机伴飞阵";
            case VEE_THREE -> "三机 V 型编队";
            case FINGER_FOUR -> "四机手指编队";
            case BOMBER_ECHELON -> "战略重轰阶梯阵";
            case TRANSPORT_ESCORT -> "C-130 护航编队";
            case MULTI_TRANSPORT_ESCORT -> "重装集群双层护航编队";
            case STRIKE_PACKAGE_ESCORT -> "打击包前导护航编队";
            case GUNSHIP_DRONE_ESCORT -> "炮艇机+无人机错层编队";
            case NUCLEAR_STRIKE_ESCORT -> "狂飙核突防 SEAD 护航编队";
        };
    }

    private static ServerPlayer commanderOf(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            return AirdropSortieManager.getCommander(vehicle.getId());
        }
        return CasMissionManager.getCommander(vehicle.getId());
    }
}
