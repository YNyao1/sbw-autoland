package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.*;

/**
 * Minecraft server-side bridge between {@link TacticalAttackEngine} and {@link AutoLandController}.
 * Drives PHASE_TACTICAL_EXEC (23) for CAP Blue Zone, Search & Destroy Red Zone, B-2 A->B Bombing Run,
 * C-130 Airdrop Escort + Post-Drop Split, A-10A Armor-Priority CAS, AC-130U Pylon Turn, and MQ-9 ISR Recon.
 */
final class TacticalAttackManager {
    private static final TacticalAttackEngine ENGINE = new TacticalAttackEngine();
    private static final Map<UUID, Long> LAST_EVAL_TICK = new HashMap<>();
    private static final Map<UUID, Map<UUID, TacticalAttackEngine.ActionCommand>> CACHED_ACTIONS = new HashMap<>();
    private static final Set<UUID> ANNOUNCED_AIR_SUP = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_AREA_CLEAR = new HashSet<>();
    private static final Set<UUID> ANNOUNCED_SPLIT = new HashSet<>();

    private TacticalAttackManager() {}

    static void clearAll() {
        ENGINE.clear();
        LAST_EVAL_TICK.clear();
        CACHED_ACTIONS.clear();
        ANNOUNCED_AIR_SUP.clear();
        ANNOUNCED_AREA_CLEAR.clear();
        ANNOUNCED_SPLIT.clear();
    }

    static void registerMission(UUID formationId, TacticalAttackEngine.TacticMode mode,
                                AirportConfig.Airport airport, Vec3 center, double radius,
                                Vec3 endTarget, int bombsPerBomber) {
        if (formationId == null || mode == null || mode == TacticalAttackEngine.TacticMode.NONE
                || airport == null || center == null) return;
        double ex = endTarget != null ? endTarget.x : center.x + 200.0;
        double ez = endTarget != null ? endTarget.z : center.z;
        ENGINE.register(
                formationId, mode,
                airport.touchdownX, airport.touchdownZ,
                center.x, center.y, center.z,
                radius > 0 ? radius : 180.0,
                ex, ez, bombsPerBomber > 0 ? bombsPerBomber : 10
        );
        ANNOUNCED_AIR_SUP.remove(formationId);
        ANNOUNCED_AREA_CLEAR.remove(formationId);
        ANNOUNCED_SPLIT.remove(formationId);
    }

    static boolean hasMission(UUID formationId) {
        return formationId != null && ENGINE.get(formationId) != null;
    }

    static TacticalAttackEngine.Mission mission(UUID formationId) {
        return formationId == null ? null : ENGINE.get(formationId);
    }

    static void moveZone(UUID formationId, Vec3 newCenter) {
        if (formationId == null || newCenter == null) return;
        ENGINE.moveZone(formationId, newCenter.x, newCenter.y, newCenter.z);
        ANNOUNCED_AIR_SUP.remove(formationId);
        ANNOUNCED_AREA_CLEAR.remove(formationId);
    }

    static void orderPrecisionStrike(UUID formationId, UUID threatId) {
        ENGINE.orderPrecisionStrike(formationId, threatId);
    }

    static boolean enterIfConfigured(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task == null || task.formationId == null) return false;
        if (ENGINE.get(task.formationId) == null) {
            if (task.tacticalMode == null || task.tacticalMode == TacticalAttackEngine.TacticMode.NONE
                    || task.strikeTarget == null) {
                return false;
            }
            registerMission(task.formationId, task.tacticalMode, task.airport,
                    task.strikeTarget, task.tacticalRadius, task.tacticalEndTarget, 10);
        }
        task.phase = AutoLandController.PHASE_TACTICAL_EXEC;
        task.stageTicks = 0;
        return true;
    }

    static void tick(VehicleEntity vehicle, AutoLandController.Task task) {
        vehicle.setGearUp(true);
        if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            vehicle.setInvulnerable(true);
            vehicle.resetFallDistance();
        }
        task.stageTicks++;

        if (task.formationId == null || task.returnToBase || task.recallRequested) {
            AutoLandController.beginReturn(task);
            return;
        }

        TacticalAttackEngine.Mission mission = ENGINE.get(task.formationId);
        if (mission == null) {
            task.phase = task.mode == AutoLandController.MODE_AIRDROP_SORTIE
                    ? AutoLandController.PHASE_AIRDROP_ENROUTE
                    : AutoLandController.PHASE_STRIKE_ENROUTE;
            return;
        }

        long now = task.missionLevel.getGameTime();
        Map<UUID, TacticalAttackEngine.ActionCommand> actions = evaluateIfNeeded(task.missionLevel, mission, now);
        TacticalAttackEngine.ActionCommand act = actions.get(task.aircraftId);
        if (act == null) {
            AutoLandController.beginReturn(task);
            return;
        }

        // One-shot tactical status broadcasts
        ServerPlayer cmd = commanderOf(vehicle, task);
        if (mission.airSuperiorityConfirmed && ANNOUNCED_AIR_SUP.add(task.formationId) && cmd != null) {
            cmd.displayClientMessage(Component.literal("§b[蓝圈空优] ✅ 目标空域已清空，空优已确立！可安全派出二线对地机群。"), false);
        }
        if (mission.areaCleared && ANNOUNCED_AREA_CLEAR.add(task.formationId) && cmd != null) {
            cmd.displayClientMessage(Component.literal("§a[红圈清剿] ✅ 区域已肃清（AREA CLEAR），编队自动返航归建！"), false);
        }
        if (mission.airdropSplitTriggered && ANNOUNCED_SPLIT.add(task.formationId) && cmd != null) {
            cmd.displayClientMessage(Component.literal("§b[空投护航] ✈ 投送完毕，护航编队已自动分流（返航护送 + 战区留守保空优）！"), false);
        }

        if (act.decoyFlares() && task.stageTicks % 6 == 0) {
            AutoLandController.spawnDecoyFlares(vehicle, 2);
        }

        if (act.triggerDrop() && task.mode == AutoLandController.MODE_AIRDROP_SORTIE && !task.airdropDropTriggered) {
            AirdropManager.setC130Hatch(vehicle, true);
            task.airdropDropTriggered = AirdropManager.triggerAirdropForPlane(vehicle, task.commanderUuid);
            if (task.airdropDropTriggered && cmd != null) {
                cmd.displayClientMessage(Component.literal("§a[C-130集群空投] 🟢 错开落点绿灯亮起，正在投放重装步战车！"), false);
            }
        }

        if (act.fireWeapon() && task.quota.fire()) {
            double blastRadius = act.subRole() == TacticalAttackEngine.SubRole.BOMBER ? 12.0
                    : act.subRole() == TacticalAttackEngine.SubRole.RECON_DRONE ? 5.0 : 8.5;
            float damage = act.subRole() == TacticalAttackEngine.SubRole.BOMBER ? 160.0f
                    : act.subRole() == TacticalAttackEngine.SubRole.STRIKER ? 125.0f : 105.0f;
            Vec3 firePos = new Vec3(act.fireX(), act.fireY(), act.fireZ());
            EngagementPolicy.spawnStrikeVisual(task.missionLevel, vehicle.position().add(0, -1.2, 0), firePos, blastRadius);
            EngagementPolicy.impact(
                    task.missionLevel,
                    firePos,
                    blastRadius, damage, vehicle
            );
        }

        if (act.rtbNow()) {
            if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
                AirdropManager.setC130Hatch(vehicle, false);
            }
            AutoLandController.beginReturn(task);
            return;
        }

        CasFlightDirector.fly(
                vehicle, task,
                new Vec3(act.aimX(), act.aimY(), act.aimZ()),
                act.speed(),
                act.pitchLimitDeg()
        );
    }

    private static Map<UUID, TacticalAttackEngine.ActionCommand> evaluateIfNeeded(
            ServerLevel level, TacticalAttackEngine.Mission mission, long now) {
        Long last = LAST_EVAL_TICK.get(mission.formationId);
        if (last != null && last == now) {
            return CACHED_ACTIONS.getOrDefault(mission.formationId, Map.of());
        }

        List<AutoLandController.Task> peers = AutoLandController.formationTasks(level, mission.formationId);
        List<TacticalAttackEngine.AircraftState> states = new ArrayList<>(peers.size());
        Entity leadSource = null;
        for (AutoLandController.Task pt : peers) {
            if (pt.returnToBase || pt.recallRequested) continue;
            if (!(level.getEntity(pt.aircraftId) instanceof VehicleEntity pv) || !pv.isAlive() || pv.isWreck()) continue;
            if (leadSource == null) leadSource = pv;
            AerialFormationEngine.Role role = classifyRole(pt);
            Vec3 vel = pv.getDeltaMovement();
            double fuelFrac = pv.hasEnergyStorage() && pv.getMaxEnergy() > 0
                    ? Math.max(0.0, Math.min(1.0, (double) pv.getEnergy() / pv.getMaxEnergy())) : 1.0;
            boolean dropped = pt.mode == AutoLandController.MODE_AIRDROP_SORTIE && pt.airdropDropTriggered
                    && !AirdropManager.isDropSequenceActive(pv);
            states.add(new TacticalAttackEngine.AircraftState(
                    pt.aircraftId, pt.formationSlot, role,
                    pv.getX(), pv.getY(), pv.getZ(),
                    vel.x, vel.z, pv.getYRot(),
                    pt.quota.rounds, fuelFrac, dropped
            ));
        }

        List<TacticalAttackEngine.Threat> threats = scanThreats(level, mission, leadSource);
        Map<UUID, TacticalAttackEngine.ActionCommand> out = ENGINE.step(mission.formationId, now, states, threats);
        LAST_EVAL_TICK.put(mission.formationId, now);
        CACHED_ACTIONS.put(mission.formationId, out);
        return out;
    }

    private static List<TacticalAttackEngine.Threat> scanThreats(ServerLevel level, TacticalAttackEngine.Mission mission, Entity source) {
        if (mission.mode == TacticalAttackEngine.TacticMode.BOMBING_RUN_AB) {
            return List.of();
        }
        double scanR = mission.radius + 110.0;
        AABB box = new AABB(
                mission.centerX - scanR, mission.centerY - 40, mission.centerZ - scanR,
                mission.centerX + scanR, mission.centerY + 220, mission.centerZ + scanR);
        List<TacticalAttackEngine.Threat> threats = new ArrayList<>();
        for (Entity e : level.getEntities(null, box)) {
            if (e instanceof Projectile shot) {
                if (shot.getOwner() != null && EngagementPolicy.target(source, shot.getOwner())) {
                    threats.add(new TacticalAttackEngine.Threat(
                            e.getUUID(), TacticalAttackEngine.ThreatClass.AIRBORNE,
                            e.getX(), e.getY(), e.getZ(), e.isAlive()));
                }
                continue;
            }
            if (!EngagementPolicy.target(source, e)) continue;
            TacticalAttackEngine.ThreatClass cls = classifyThreat(e);
            threats.add(new TacticalAttackEngine.Threat(
                    e.getUUID(), cls, e.getX(), e.getY(), e.getZ(), e.isAlive()));
        }
        return threats;
    }

    private static TacticalAttackEngine.ThreatClass classifyThreat(Entity e) {
        if (!e.onGround() && e.getY() > 0) {
            String key = String.valueOf(ForgeRegistries.ENTITY_TYPES.getKey(e.getType())).toLowerCase(Locale.ROOT);
            if (e instanceof VehicleEntity || key.contains("phantom") || key.contains("ghast")
                    || key.contains("dragon") || key.contains("wither") || key.contains("drone") || key.contains("heli")) {
                return TacticalAttackEngine.ThreatClass.AIRBORNE;
            }
        }
        if (e instanceof VehicleEntity) {
            String key = String.valueOf(ForgeRegistries.ENTITY_TYPES.getKey(e.getType())).toLowerCase(Locale.ROOT);
            if (key.contains("aa") || key.contains("sam") || key.contains("flak") || key.contains("radar")
                    || key.contains("tunguska") || key.contains("pantsir") || key.contains("625") || key.contains("ciws")) {
                return TacticalAttackEngine.ThreatClass.ANTI_AIR;
            }
            if (key.contains("tank") || key.contains("bradley") || key.contains("bmp") || key.contains("zbd")
                    || key.contains("ztz") || key.contains("m1a") || key.contains("t90") || key.contains("apc")
                    || key.contains("ifv") || key.contains("armor") || key.contains("lav")) {
                return TacticalAttackEngine.ThreatClass.ARMORED_VEHICLE;
            }
            return TacticalAttackEngine.ThreatClass.LIGHT_VEHICLE;
        }
        return TacticalAttackEngine.ThreatClass.INFANTRY;
    }

    private static AerialFormationEngine.Role classifyRole(AutoLandController.Task t) {
        if (t.mode == AutoLandController.MODE_AIRDROP_SORTIE) return AerialFormationEngine.Role.TRANSPORT;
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

    private static ServerPlayer commanderOf(VehicleEntity vehicle, AutoLandController.Task task) {
        if (task.mode == AutoLandController.MODE_AIRDROP_SORTIE) {
            return AirdropSortieManager.getCommander(vehicle.getId());
        }
        return CasMissionManager.getCommander(vehicle.getId());
    }
}
