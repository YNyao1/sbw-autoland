package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.projectile.CannonShellEntity;
import com.atsuishio.superbwarfare.entity.projectile.FastThrowableProjectile;
import com.atsuishio.superbwarfare.entity.projectile.MissileProjectile;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import static com.yn.sbwautoland.AircraftCatalog.*;
import static com.yn.sbwautoland.AutoLandController.*;

/** Airborne CAS phases, using the existing controller's authoritative velocity after the SBW engine tick. */
final class CasFlightDirector {
    private static final double CRUISE_SPEED = 1.8;
    private static final double LOW_PASS_SPEED = 1.65;
    private static final double FIGHTER_PASS_SPEED = 4.8;
    private static final double BREAK_SPEED = 1.7;
    private static final double BREAK_RADIUS = 50;
    private static final double BREAK_PULL_UP = 12 * BREAK_SPEED;
    private static final double BREAK_HALF_TURN = Math.PI * BREAK_RADIUS;
    private static final double BREAK_RETURN_ALONG = -130;
    private static final double BREAK_CLEARANCE = 24;
    private static final double ORBIT_RATE = 0.0075;

    private CasFlightDirector() {}

    static void tick(VehicleEntity v, AutoLandController.Task t) {
        v.setGearUp(true);
        if(t.standby){
            Vec3 center=t.strikeTarget;
            double angle=t.missionLevel.m_46467_()*0.016+t.formationSlot*1.6;
            Vec3 point=circle(center,120,angle,Math.max(158,center.f_82480_+85)+t.formationSlot*8);
            fly(v,t,point,horizontalDistance(v,point)>160?2.6:1.92,15);
            return;
        }
        if (t.loadout != null && t.loadout.mode() == Q5_NUKE) {
            v.setSprintInputDown(true);
        }
        t.stageTicks++;
        if (t.phase == PHASE_STRIKE_EGRESS) {
            egress(v, t);
            return;
        }
        if (t.aircraft.aircraftClass() == CLASS_GUNSHIP_ORBIT) {
            orbit(v, t);
            return;
        }
        if (t.phase == PHASE_STRIKE_LOOP) {
            casLoop(v, t);
            return;
        }
        if (t.attackDirection == null) planAttack(v, t);
        if (t.phase == PHASE_STRIKE_ENROUTE) {
            approach(v, t);
            return;
        }
        switch (t.aircraft.aircraftClass()) {
            case CLASS_FIGHTER -> fighter(v, t);
            case CLASS_STRIKE -> strike(v, t);
            case CLASS_CAS -> cas(v, t);
            case CLASS_BOMBER -> bomber(v, t);
            default -> beginReturn(t);
        }
    }

    private static void planAttack(VehicleEntity v, AutoLandController.Task t) {
        Vec3 target = t.strikeTarget;
        ServerPlayer commander = CasMissionManager.getCommander(v.m_19879_());
        if (t.aircraft.aircraftClass() == CLASS_FIGHTER && commander != null
                && commander.m_9236_() == v.m_9236_()) {
            Vec3 toPlayer = deltaHorizontal(target, commander.m_20182_());
            double distance = horizontalLength(toPlayer);
            if (distance >= 5 && distance < 500) {
                t.attackDirection = normalizeHorizontal(toPlayer);
                t.flybyPlayer = commander.m_20182_();
            }
        }
        if (t.attackDirection == null) {
            Vec3 fromAircraft = deltaHorizontal(v.m_20182_(), target);
            t.attackDirection = horizontalLength(fromAircraft) > 1 ? normalizeHorizontal(fromAircraft) : new Vec3(1, 0, 0);
        }
    }

    private static void approach(VehicleEntity v, AutoLandController.Task t) {
        double offset = switch (t.aircraft.aircraftClass()) {
            case CLASS_FIGHTER -> 450;
            case CLASS_CAS -> (t.loadout.mode() == Q5_NUKE) ? 280 : 305;
            case CLASS_BOMBER -> 250;
            default -> t.loadout.mode() == SCALP ? 590 : 180;
        };
        double alt = switch (t.aircraft.aircraftClass()) {
            case CLASS_CAS -> (t.loadout.mode() == Q5_NUKE)
                    ? t.strikeTarget.f_82480_ + 26
                    : t.strikeTarget.f_82480_ + 105;
            case CLASS_STRIKE -> t.loadout.mode() == SCALP
                    ? Math.max(185, t.strikeTarget.f_82480_ + 125)
                    : Math.max(150, t.strikeTarget.f_82480_ + 72);
            case CLASS_BOMBER -> Math.max(195, t.strikeTarget.f_82480_ + 115) + t.formationSlot * 16.0;
            default -> Math.max(145, t.strikeTarget.f_82480_ + 90);
        };
        Vec3 entry = along(t, -offset, alt);
        boolean scalp = t.loadout.mode() == SCALP;
        if (scalp) {
            // Far from the target, plan against the prospective launch axis rather than the entire transit route.
            Vec3 launchFrom = horizontalDistance(v, t.strikeTarget) <= 700 ? v.m_20182_() : entry;
            alt = Math.max(alt, requiredScalpLaunchY(t.missionLevel, launchFrom, t.strikeTarget));
        }
        Vec3 lead = along(t, -offset - 120, alt);
        double entryDistance = horizontalDistance(v, entry);
        double headingError = Math.abs(Mth.m_14177_(heading(t.attackDirection) - flightHeading(v)));
        Vec3 offsetFromEntry = deltaHorizontal(entry, v.m_20182_());
        double cross = Math.abs(offsetFromEntry.f_82479_ * t.attackDirection.f_82481_
                - offsetFromEntry.f_82481_ * t.attackDirection.f_82479_);
        double alongFromEntry = progress(v, t) + offset;
        // The capture radius must exceed the cruise turn radius (~35 blocks at 3 degrees/tick).
        if (horizontalDistance(v, lead) < 48 || (alongFromEntry <= 0 && cross < 20 && headingError <= 22)) {
            t.approachAligned = true;
        }
        // Aim beyond entry so the aircraft flies through the gate instead of circling a point.
        if (t.approachAligned && alongFromEntry > 30) t.approachAligned = false;
        double flightAlt = scalp ? Math.max(alt, v.m_20186_()) : alt;
        Vec3 point = t.approachAligned ? along(t, -offset + 90, flightAlt) : along(t, -offset - 120, flightAlt);
        double cruiseSpd = (t.loadout.mode() == Q5_NUKE) ? 2.35 : CRUISE_SPEED;
        fly(v, t, point, cruiseSpd, 14, 0, scalp);
        double requiredEntryY = t.loadout.mode() == Q5_NUKE
                ? q5TerrainAhead(t.missionLevel, v.m_20182_(), 0, 0) + 20
                : alt - (scalp ? 6 : 18);
        if (entryDistance < 30 && headingError <= 22 && v.m_20186_() >= requiredEntryY) {
            t.phase = PHASE_STRIKE_ATTACK;
            t.stageTicks = 0;
            t.shots = 0;
            t.bombCooldown = 0;
        } else if ((entryDistance < 200 || t.approachTicks > 0) && ++t.approachTicks > (scalp ? 1800 : 900)) {
            report(v, "§e[CAS] 进近对准或高度未达标，取消本轮攻击并返航。");
            startEgress(v, t);
        }
    }

    private static double requiredScalpLaunchY(ServerLevel level, Vec3 from, Vec3 target) {
        return requiredScalpLaunchY(level, from, target, false);
    }

    private static double requiredScalpLaunchY(ServerLevel level, Vec3 from, Vec3 target, boolean loadMissing) {
        Vec3 direction = normalizeHorizontal(deltaHorizontal(from, target));
        double distance = horizontalLength(deltaHorizontal(from, target));
        double required = target.f_82480_ + 2.5;
        double sampleDistance = distance - 12.0;
        if (sampleDistance <= 0) return required;
        // The last 12 blocks belong to the target; collision ray tracing still checks them.
        int steps = (int) Math.ceil(sampleDistance / 8.0);
        for (int step = 0; step <= steps; step++) {
            double look = sampleDistance * step / steps;
            double fraction = look / distance;
            for (int side = -4; side <= 4; side += 4) {
                int x = (int) Math.floor(from.f_82479_ + direction.f_82479_ * look - direction.f_82481_ * side);
                int z = (int) Math.floor(from.f_82481_ + direction.f_82481_ * look + direction.f_82479_ * side);
                // During the actual launch window, obtain every sampled chunk before trusting its heightmap.
                if(!ChunkForceLoadManager.loaded(level,x,z))return loadMissing?Double.POSITIVE_INFINITY:Math.max(required,220);
                double ground = ChunkForceLoadManager.floor(level, x, z);
                double launchY = 2.5 + (ground + 15.0 - fraction * target.f_82480_) / (1 - fraction);
                required = Math.max(required, launchY);
            }
        }
        return required;
    }

    private static void fighter(VehicleEntity v, AutoLandController.Task t) {
        double progress = progress(v, t);
        double targetY = t.strikeTarget.f_82480_;
        if (t.attackStage == 0) {
            fly(v, t, along(t, 85, Math.max(145, targetY + 90)), CRUISE_SPEED, 14);
            if (progress >= -400 && progress <= -340 && horizontalDistance(v, t.strikeTarget) <= 400
                    && cooldown(t)) {
                if (fire(v, t.loadout.projectile(), t.loadout.fallback(), t.strikeTarget, 3.2)) t.shots++;
                t.bombCooldown = 6;
                if (t.shots == 1) report(v, "§c[CAS 战报] " + t.aircraft.name() + " " + t.loadout.label() + "，防区外齐射！");
            }
            if (t.shots >= 3 || progress > -340) {
                t.attackStage = 1;
                t.stageTicks = 0;
            }
            return;
        }
        if (t.attackStage == 1) {
            double lowAlt = targetY + 32;
            double playerAlong = t.flybyPlayer == null ? 0 : horizontalLength(deltaHorizontal(t.strikeTarget, t.flybyPlayer));
            double passEnd = Math.max(40, playerAlong + 30);
            double altitude = lowAlt;
            if (progress > 15 && t.flybyPlayer != null) altitude = Math.max(lowAlt, t.flybyPlayer.f_82480_ + 30);
            boolean pullUp = progress >= Math.max(10, playerAlong);
            if (pullUp) altitude += 65;
            // Close the standoff distance in ~80 ticks, shortly after SBW's missile has reached the target.
            fly(v, t, along(t, passEnd + 90, altitude), FIGHTER_PASS_SPEED, 20, pullUp ? -18 : 0);
            if (progress >= -12 && t.stageTicks % 5 == 0) spawnDecoyFlares(v, 2);
            if (progress >= 0 && t.bombCooldown != -1) {
                report(v, "§6[CAS] " + t.aircraft.name() + " 穿烟通场，连续释放热诱弹！");
                t.bombCooldown = -1;
            }
            if (progress >= passEnd) startEgress(v, t);
        }
    }

    private static void strike(VehicleEntity v, AutoLandController.Task t) {
        double progress = progress(v, t);
        if (t.loadout.mode() == SCALP) {
            double range = horizontalDistance(v, t.strikeTarget);
            boolean inWindow = range >= 300 && range <= 550;
            if(range<900 && t.approachLease==null){
                java.util.Set<Long> route=new java.util.LinkedHashSet<>();
                for(int i=0;i<=60;i++)route.add(ChunkForceLoadManager.key(
                    v.m_20185_()+(t.strikeTarget.f_82479_-v.m_20185_())*i/60,
                    v.m_20189_()+(t.strikeTarget.f_82481_-v.m_20189_())*i/60));
                t.approachLease=ChunkForceLoadManager.acquire(t.missionLevel,"approach",route);
            }
            ChunkForceLoadManager.renew(t.missionLevel,t.approachLease);
            double requiredLaunchY = Math.max(Math.max(185, t.strikeTarget.f_82480_ + 125),
                    requiredScalpLaunchY(t.missionLevel, v.m_20182_(), t.strikeTarget, inWindow));
            boolean heightReady = v.m_20186_() >= requiredLaunchY;
            Vec3 aim = t.strikeTarget.m_82520_(0, 1.5, 0);
            boolean clear = inWindow && heightReady && ChunkForceLoadManager.sightline(t.missionLevel,v.m_20182_(),aim) && t.missionLevel.m_45547_(new ClipContext(
                    v.m_20182_().m_82520_(0, -2.5, 0), aim, ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE, v)).m_6662_() == HitResult.Type.MISS;
            boolean ready = cooldown(t);
            double alt = Double.isFinite(requiredLaunchY)?Math.max(requiredLaunchY, v.m_20186_()):v.m_20186_();
            if (range <= 550 && (!heightReady || !clear)) alt = Math.max(alt, v.m_20186_() + 30);
            fly(v, t, along(t, 120, alt), CRUISE_SPEED, 18, 0, true);
            if (clear && ready) {
                if (fire(v, t.loadout.projectile(), t.loadout.fallback(), aim, 2.8)) {
                    report(v, "§d[CAS 战报] ✈ 阵风战机已在防区外 " + Math.round(range) + "m 发射 SCALP-EG「风暴阴影」隐身巡航导弹！");
                    startEgress(v, t);
                }
                t.bombCooldown = 6;
            }
            if (range < 280) {
                report(v, "§e[CAS] SCALP-EG 已超出安全发射窗口，取消发射并返航。");
                startEgress(v, t);
            }
            return;
        }
        double alt = Math.max(150, t.strikeTarget.f_82480_ + 72);
        fly(v, t, along(t, 120, alt), CRUISE_SPEED, 12);
        int total = t.loadout.mode() == HEAVY ? 1 : 6;
        if (progress >= -75 && t.shots < total && cooldown(t)) {
            double spread = (t.shots - (total - 1) / 2.0) * 6;
            Vec3 aim = along(t, spread, t.strikeTarget.f_82480_);
            if (fire(v, t.loadout.projectile(), t.loadout.fallback(), aim, 2.4)) t.shots++;
            t.bombCooldown = 4;
            if (t.shots == 1) report(v, "§c[CAS 战报] " + t.aircraft.name() + " 开始 " + t.loadout.label());
        }
        if (t.shots >= total || progress > 35) startEgress(v, t);
    }

    private static void bomber(VehicleEntity v, AutoLandController.Task t) {
        double progress = progress(v, t);
        double alt = Math.max(195, t.strikeTarget.f_82480_ + 115) + t.formationSlot * 16.0;
        fly(v, t, along(t, 160, alt), CRUISE_SPEED * 0.92, 10);

        int mode = t.loadout.mode();
        int total;
        double spacing;
        int interval;
        if (mode == BOMBER_CARPET) {
            total = "b52".equals(t.aircraft.key()) ? 16 : 12;
            spacing = 7.0;
            interval = 3;
        } else if (mode == BOMBER_STEALTH) {
            total = 2;
            spacing = 5.0;
            interval = 6;
        } else {
            total = 4;
            spacing = 8.0;
            interval = 5;
        }

        if (progress >= -115 && t.shots < total && cooldown(t)) {
            double spread = (t.shots - (total - 1) / 2.0) * spacing;
            Vec3 aim = along(t, spread, t.strikeTarget.f_82480_);
            if (fire(v, t.loadout.projectile(), t.loadout.fallback(), aim, 2.5)) t.shots++;
            t.bombCooldown = interval;
            if (t.shots == 1) {
                report(v, "§c[战略轰炸] ✈ " + t.aircraft.name() + " 已抵达高空投弹区，开始 " + t.loadout.label() + "！");
            }
        }
        if (t.shots >= total || progress > 85) {
            spawnDecoyFlares(v, 8);
            startEgress(v, t);
        }
    }

    private static void cas(VehicleEntity v, AutoLandController.Task t) {
        if (t.loadout.mode() == Q5_NUKE) {
            q5Nuke(v, t);
            return;
        }
        double progress = progress(v, t);
        double targetY = t.strikeTarget.f_82480_;
        if (t.attackStage == 0) {
            if (progress < -260) {
                fly(v, t, along(t, 80, targetY + 105), LOW_PASS_SPEED, 10);
                return;
            }
            // 18 degree dive from approximately 105m AGL, levelling before the target.
            double diveAlt = targetY + Math.max(28, 105 - (progress + 260) * Math.tan(Math.toRadians(18)));
            fly(v, t, along(t, 80, diveAlt - 18), LOW_PASS_SPEED, 20, 18);
            if (t.stageTicks % 2 == 0) {
                fire(v, SMALL_CANNON, SMALL_CANNON, spreadAim(t, t.stageTicks, 2.2), 24,
                        new GunProfile(35, 10, 3, 60));
            }
            if (t.shots < 12 && cooldown(t)) {
                if (fire(v, ROCKET, ROCKET, spreadAim(t, t.shots, 4), 11, new GunProfile(80, 40, 5, 60))) t.shots++;
                t.bombCooldown = 5;
            }
            if (t.loadout.mode() == CAS_AGM && t.shots == 1 && t.orbitShots == 0) {
                if (fire(v, AGM65, AGM65, t.strikeTarget, 3)) t.orbitShots++;
            }
            if (t.shots == 1 && t.bombCooldown == 5) report(v, "§c[CAS 战报] " + t.aircraft.name() + " " + t.loadout.label() + "，第一轮俯冲舔地！");
            if (progress >= -55 || v.m_20186_() <= targetY + 28) {
                spawnDecoyFlares(v, 10);
                t.loopStart = new Vec3(v.m_20185_(), 0, v.m_20189_());
                // Leave room for a reverse leg even if terrain forced an unusually early pull-up.
                t.loopReturnAlong = Math.min(BREAK_RETURN_ALONG, progress + BREAK_PULL_UP - 12 * BREAK_SPEED);
                t.phase = PHASE_STRIKE_LOOP;
                t.stageTicks = 0;
                casLoop(v, t); // Cancel the dive velocity on the same tick as the flare burst.
            }
        } else {
            fly(v, t, along(t, 120, targetY + 45), LOW_PASS_SPEED, 8);
            if (progress >= -55 && t.shots < 2 && cooldown(t)) {
                if (fire(v, MK82, MK82, along(t, t.shots == 0 ? -3 : 3, targetY), 2.4)) t.shots++;
                t.bombCooldown = 8;
            }
            if (t.shots >= 2 && progress >= 5 || progress >= 70) startEgress(v, t);
        }
    }

    /**
     * Q-5 "Kuangbiao-1" ultra-low-altitude full-afterburner nuclear toss-bombing:
     * 1) Full Alt-afterburner terrain-hugging dash at +26m AGL
     * 2) Pre-drop decoy flare salvo starting at -200m
     * 3) Sharp 38-deg nose-up toss release at -135m
     * 4) Immediate 180-deg full-afterburner breakaway + defensive tail flares while chute bomb airbursts behind
     */
    private static void q5Nuke(VehicleEntity v, AutoLandController.Task t) {
        v.setSprintInputDown(true);
        double progress = progress(v, t);
        double targetY = t.strikeTarget.f_82480_;
        if (t.attackStage == 0) {
            boolean tossPull = progress >= -170;
            double desiredAlt = tossPull ? Math.max(targetY + 68, v.m_20186_() + 12) : targetY + 26;
            double prefPitch = tossPull ? -38.0 : 0.0;
            fly(v, t, along(t, 120, desiredAlt), 2.40, 38, prefPitch, tossPull);
            if (progress >= -205 && t.stageTicks % 4 == 0) {
                spawnDecoyFlares(v, 2);
            }
            if (progress > -95 && t.shots == 0) {
                report(v, "§e[CAS] 强-5 拉起或高度未达标，保留挂弹并脱离。");
                t.attackStage = 1;
                t.stageTicks = 0;
                return;
            }
            if (progress >= -135 && t.shots == 0 && v.m_146909_() <= -28 && v.m_20184_().f_82480_ > 0.15) {
                ServerPlayer commander = CasMissionManager.getCommander(v.m_19879_());
                if (!KuangbiaoNukeManager.releaseFromQ5(t.missionLevel, v, commander, t.strikeTarget)) {
                    report(v, "§e[CAS] 强-5 未挂弹，脱离返航。");
                    t.attackStage = 1;
                    t.stageTicks = 0;
                    return;
                }
                t.shots = 1;
                spawnDecoyFlares(v, 6);
                AerialFormationManager.notifyNukeReleased(t.missionLevel, t.formationId);
                report(v, "§c§l[绝密战报] ✈ 强-5 全程加力超低空甩投「狂飙一号」氢弹，正在急转脱离！");
                t.attackStage = 1;
                t.stageTicks = 0;
            }
            return;
        }
        // Stage 1: immediate 180-deg full-afterburner breakaway away from the target
        Vec3 awayPoint = v.m_20182_().m_82549_(t.attackDirection.m_82490_(-240));
        double escapeAlt = Math.max(targetY + 85, v.m_20186_());
        fly(v, t, new Vec3(awayPoint.f_82479_, escapeAlt, awayPoint.f_82481_), 2.45, 22, -14, true);
        if (t.stageTicks % 6 == 0 && t.stageTicks <= 36) {
            spawnDecoyFlares(v, 3);
        }
        if (t.stageTicks >= 80) {
            if (AerialFormationManager.enterPostNukeRejoin(v, t)) {
                return;
            }
            startEgress(v, t);
        }
    }

    private static void casLoop(VehicleEntity v, AutoLandController.Task t) {
        Vec3 forward = t.attackDirection;
        Vec3 right = new Vec3(-forward.f_82481_, 0, forward.f_82479_);
        Vec3 startOffset = deltaHorizontal(t.strikeTarget, t.loopStart);
        double startAlong = startOffset.f_82479_ * forward.f_82479_ + startOffset.f_82481_ * forward.f_82481_;
        double reverseLength = startAlong + BREAK_PULL_UP - t.loopReturnAlong;
        double firstTurnEnd = BREAK_PULL_UP + BREAK_HALF_TURN;
        double secondTurnStart = firstTurnEnd + reverseLength;
        double secondTurnEnd = secondTurnStart + BREAK_HALF_TURN;
        double distance = t.stageTicks * BREAK_SPEED;
        double targetY = t.strikeTarget.f_82480_;
        double altitude = targetY + 70;
        float roll = 0;
        float pullPitch = 0;
        boolean pullUp = distance < BREAK_PULL_UP;

        // Minecraft yaw increases when turning right; SBW fly() banks opposite the yaw error.
        // Both 180-degree turns therefore use negative roll (right wing down).
        if (pullUp) {
            roll = -75;
            pullPitch = -24;
        } else if (distance < firstTurnEnd) {
            double angle = (distance - BREAK_PULL_UP) / BREAK_RADIUS;
            roll = (float) -(72 + 8 * Math.pow(Math.sin(angle), 4));
            pullPitch = -22;
            if (distance < BREAK_PULL_UP + 36 * BREAK_SPEED && t.stageTicks % 6 == 0) spawnDecoyFlares(v, 2);
        } else if (distance < secondTurnStart) {
            // Bank into the second turn during the last 10 ticks of the reverse leg.
            if (secondTurnStart - distance <= 10 * BREAK_SPEED) roll = -75;
        } else if (distance < secondTurnEnd) {
            double fraction = (distance - secondTurnStart) / BREAK_HALF_TURN;
            roll = (float) -(72 + 8 * Math.pow(Math.sin(fraction * Math.PI), 4));
            pullPitch = -20;
            altitude = targetY + 70 - 25 * smoothStep(fraction);
        } else {
            altitude = targetY + 45;
        }

        Vec3 next = breakPoint(t, forward, right, reverseLength, (t.stageTicks + 1) * BREAK_SPEED);
        Vec3 movement = deltaHorizontal(v.m_20182_(), next);
        // Follow the next point on the actual arc, correcting position error without fly()'s velocity lag.
        double speed = horizontalLength(movement);
        if (speed > BREAK_SPEED * 1.15) movement = movement.m_82490_(BREAK_SPEED * 1.15 / speed);

        double currentY = v.m_20186_();
        AABB bounds = v.m_20191_();
        double bottomOffset = Math.max(0, currentY - bounds.f_82289_);
        // Follow the curved route for terrain look-ahead, including across the phase boundaries.
        for (int look = 0; look <= 64; look++) {
            Vec3 ahead = breakPoint(t, forward, right, reverseLength, distance + look);
            altitude = Math.max(altitude, ChunkForceLoadManager.floor(t.missionLevel,
                    (int) Math.floor(ahead.f_82479_), (int) Math.floor(ahead.f_82481_)) + BREAK_CLEARANCE + bottomOffset);
        }
        double vertical = Mth.m_14008_((altitude - currentY) * 0.10, -0.55, 0.78);
        if (pullUp) vertical = Math.max(vertical, 0.72); // Immediately eliminate the preceding dive rate.
        // A steep block face may require more climb than the normal pitch profile permits.
        // Check the entire swept aircraft bounding box, including the wings, for the next tick.
        int minX = (int) Math.floor(bounds.f_82288_ + Math.min(0, movement.f_82479_));
        int maxX = (int) Math.floor(bounds.f_82291_ + Math.max(0, movement.f_82479_));
        int minZ = (int) Math.floor(bounds.f_82290_ + Math.min(0, movement.f_82481_));
        int maxZ = (int) Math.floor(bounds.f_82293_ + Math.max(0, movement.f_82481_));
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                double floor = ChunkForceLoadManager.floor(t.missionLevel, x, z) + BREAK_CLEARANCE + bottomOffset;
                vertical = Math.max(vertical, floor - currentY);
            }
        }

        float trackYaw = (float) Math.toDegrees(Math.atan2(-movement.f_82479_, movement.f_82481_));
        float yawError = Mth.m_14177_(trackYaw - v.m_146908_());
        v.m_146922_(v.m_146908_() + Mth.m_14036_(yawError, -6, 6));
        float pitch = pullPitch != 0 ? pullPitch :
                (float) -Math.toDegrees(Math.atan2(vertical, Math.max(0.1, horizontalLength(movement))));
        if (pullUp) v.m_146926_(pitch);
        else v.m_146926_(Mth.m_14179_(0.25f, v.m_146909_(), pitch));
        v.setRoll(Mth.m_14179_(0.30f, v.getRoll(), roll));
        v.setMouseMoveSpeedX(0);
        v.setMouseMoveSpeedY(0);
        v.setDeltaRot(0);
        v.setPower(Mth.m_14179_(0.08f, v.getPower(), 1.25f));
        t.pendingPostVel = new Vec3(movement.f_82479_, vertical, movement.f_82481_);
        v.m_20256_(t.pendingPostVel);

        if (distance >= secondTurnEnd) {
            float attackYaw = (float) Math.toDegrees(Math.atan2(-forward.f_82479_, forward.f_82481_));
            double headingError = Math.abs(Mth.m_14177_(attackYaw - v.m_146908_()));
            double crossError = Math.abs(breakCrossTrack(t, right, v.m_20182_()));
            boolean aligned = Math.abs(v.getRoll()) <= 8 && headingError <= 6 && crossError <= 10;
            boolean timedOut = distance - secondTurnEnd >= 32 * BREAK_SPEED;
            if (!aligned && !timedOut) return;
            t.attackStage = 1;
            t.stageTicks = 0;
            t.shots = 0;
            t.bombCooldown = 0;
            t.phase = PHASE_STRIKE_ATTACK;
            report(v, "§e[CAS 战报] " + t.aircraft.name() + " 第二轮水平低空投弹清场！");
        }
    }

    private static double breakCrossTrack(AutoLandController.Task t, Vec3 right, Vec3 point) {
        Vec3 offset = deltaHorizontal(t.strikeTarget, point);
        return offset.f_82479_ * right.f_82479_ + offset.f_82481_ * right.f_82481_;
    }

    private static double smoothStep(double fraction) {
        return fraction * fraction * (3 - 2 * fraction);
    }

    /** A continuous racetrack: pull-up, right semicircle, reverse leg, right semicircle, inbound straight. */
    private static Vec3 breakPoint(AutoLandController.Task t, Vec3 forward, Vec3 right,
                                   double reverseLength, double distance) {
        if (distance <= BREAK_PULL_UP) return t.loopStart.m_82549_(forward.m_82490_(distance));
        Vec3 turnStart = t.loopStart.m_82549_(forward.m_82490_(BREAK_PULL_UP));
        distance -= BREAK_PULL_UP;
        if (distance <= BREAK_HALF_TURN) return breakArc(turnStart, forward, right, distance);
        Vec3 turnEnd = turnStart.m_82549_(right.m_82490_(2 * BREAK_RADIUS));
        distance -= BREAK_HALF_TURN;
        if (distance <= reverseLength) {
            // Blend out any first-pass cross-track error while keeping both arc tangents continuous.
            double lateralCorrection = breakCrossTrack(t, right, t.loopStart) * smoothStep(distance / reverseLength);
            return turnEnd.m_82549_(forward.m_82490_(-distance)).m_82549_(right.m_82490_(-lateralCorrection));
        }
        Vec3 secondStart = along(t, t.loopReturnAlong, 0).m_82549_(right.m_82490_(2 * BREAK_RADIUS));
        distance -= reverseLength;
        if (distance <= BREAK_HALF_TURN) return breakArc(secondStart, forward.m_82490_(-1), right.m_82490_(-1), distance);
        return along(t, t.loopReturnAlong + distance - BREAK_HALF_TURN, 0);
    }

    private static Vec3 breakArc(Vec3 start, Vec3 forward, Vec3 right, double distance) {
        double angle = distance / BREAK_RADIUS;
        return start.m_82549_(forward.m_82490_(BREAK_RADIUS * Math.sin(angle)))
                .m_82549_(right.m_82490_(BREAK_RADIUS * (1 - Math.cos(angle))));
    }

    private static void orbit(VehicleEntity v, AutoLandController.Task t) {
        boolean drone = t.aircraft.drone();
        double radius = drone ? 205 : 175;
        double desiredAltitude = orbitAltitude(t);
        // The aim point changes immediately on retarget. The orbit centre and altitude follow smoothly.
        Vec3 delta = t.strikeTarget.m_82546_(t.orbitCenter);
        double shift = Math.min(0.025, 1.7 / Math.max(1, horizontalLength(delta)));
        t.orbitCenter = t.orbitCenter.m_82549_(delta.m_82490_(shift));
        double angle = t.missionLevel.m_46467_() * ORBIT_RATE - t.formationSlot * (Math.PI * 2 / 3);
        Vec3 trackPoint = circle(t.orbitCenter, radius, angle + 0.18, desiredAltitude);
        fly(v, t, trackPoint, horizontalDistance(v, trackPoint) > 120 ? 2.5 : radius * ORBIT_RATE, 15);
        double distance = horizontalDistance(v, t.strikeTarget);
        boolean onStation = Math.abs(distance - radius) < 60 && Math.abs(v.m_20186_() - desiredAltitude) < 20;
        if (t.phase != PHASE_ORBIT && onStation) {
            t.phase = PHASE_ORBIT;
            report(v, "§b[编队战报] " + t.aircraft.name() + " 已进入错层盘旋，持续压制直到手动召回。");
        }
        if (t.phase == PHASE_ORBIT && distance < radius + 90 && cooldown(t)) {
            if (drone) {
                boolean missile = t.orbitShots % 2 == 0;
                if (fire(v, missile ? AGM65 : MK82, missile ? AGM65 : MK82, t.strikeTarget, missile ? 3.2 : 2.8)) {
                    report(v, "§b[编队战报] MQ-9 " + (missile ? "AGM-114 地狱火" : "GBU-12 激光制导炸弹") + " 点射！");
                    t.orbitShots++;
                }
                t.bombCooldown = 80;
            } else {
                int cycle = t.orbitShots % 18;
                String weapon = cycle == 0 ? CANNON : SMALL_CANNON;
                GunProfile profile = cycle == 0 ? new GunProfile(300, 200, 11, 50)
                        : cycle < 6 ? new GunProfile(60, 80, 6, 40) : new GunProfile(25, 12, 3.5f, 40);
                double projectileSpeed = cycle == 0 ? 14 : cycle < 6 ? 16 : 18;
                if (fire(v, weapon, weapon, spreadAim(t, t.orbitShots, cycle < 6 ? 1.6 : 4),
                        projectileSpeed, profile)) {
                    if (cycle == 0 || cycle == 1 || cycle == 6) report(v, "§b[编队战报] AC-130H "
                            + (cycle == 0 ? "105mm 榴弹炮" : cycle < 6 ? "40mm 博福斯" : "25mm 加特林") + " 火力压制！");
                    t.orbitShots++;
                }
                t.bombCooldown = cycle == 0 ? 30 : cycle < 6 ? 8 : 2;
            }
        }
    }

    private static double orbitAltitude(AutoLandController.Task t) {
        double y = t.orbitCenter.f_82480_;
        return switch (t.formationSlot) {
            case 1 -> Math.max(178, y + 105);
            case 2 -> Math.max(194, y + 120);
            default -> Math.max(155, y + 82);
        };
    }

    static void holdForReturn(VehicleEntity v, AutoLandController.Task t) {
        AirportConfig.Airport.Runway ap = t.activeRunway;
        // Separate waiting circles outside the existing five-sided traffic pattern.
        int slot = Math.max(0, t.returnHoldSlot);
        double radius = 200 + 35 * Math.min(2, slot);
        double alt = ap.holdAltitude + 55 + slot * 25;
        double angle = t.missionLevel.m_46467_() * ORBIT_RATE - slot * Math.PI * 2 / 3;
        Vec3 center = new Vec3(ap.touchdownX - ap.fwdX() * 900 + ap.sideX() * 450,
                alt, ap.touchdownZ - ap.fwdZ() * 900 + ap.sideZ() * 450);
        Vec3 point = circle(center, radius, angle + 0.15, alt);
        fly(v, t, point, horizontalDistance(v, point) > 130 ? 2.4 : radius * ORBIT_RATE, 15);
    }

    private static Vec3 circle(Vec3 center, double radius, double angle, double altitude) {
        return new Vec3(center.f_82479_ + Math.cos(angle) * radius, altitude,
                center.f_82481_ + Math.sin(angle) * radius);
    }

    private static void startEgress(VehicleEntity v, AutoLandController.Task t) {
        t.phase = PHASE_STRIKE_EGRESS;
        t.egressTicks = 65;
        spawnDecoyFlares(v, 8);
        report(v, "§e[CAS 战报] " + t.aircraft.name() + " 任务结束，拉起抛热诱弹返航 " + t.airport.name + "。");
    }

    private static void egress(VehicleEntity v, AutoLandController.Task t) {
        boolean q5 = t.loadout.mode() == Q5_NUKE;
        double altitude = Math.max(t.strikeTarget.f_82480_ + 100, v.m_20186_() + (q5 ? 0 : 25));
        Vec3 point = v.m_20182_().m_82549_(t.attackDirection.m_82490_(q5 ? -160 : 160));
        fly(v, t, new Vec3(point.f_82479_, altitude, point.f_82481_), 2, 20, -16, q5);
        if (t.egressTicks % 8 == 0) spawnDecoyFlares(v, 3);
        if (--t.egressTicks <= 0) {
            if (q5) {
                v.setSprintInputDown(false);
                v.setForwardInputDown(false);
            }
            beginReturn(t);
        }
    }

    private static Vec3 along(AutoLandController.Task t, double along, double altitude) {
        return new Vec3(t.strikeTarget.f_82479_ + t.attackDirection.f_82479_ * along, altitude,
                t.strikeTarget.f_82481_ + t.attackDirection.f_82481_ * along);
    }

    private static double progress(VehicleEntity v, AutoLandController.Task t) {
        Vec3 delta = deltaHorizontal(t.strikeTarget, v.m_20182_());
        return delta.f_82479_ * t.attackDirection.f_82479_ + delta.f_82481_ * t.attackDirection.f_82481_;
    }

    private static Vec3 spreadAim(AutoLandController.Task t, int index, double spread) {
        double angle = index * 2.399963;
        return t.strikeTarget.m_82520_(Math.cos(angle) * spread, 0, Math.sin(angle) * spread);
    }

    private static boolean cooldown(AutoLandController.Task t) {
        if (t.bombCooldown > 0) t.bombCooldown--;
        return t.bombCooldown <= 0;
    }

    private static void report(VehicleEntity v, String text) {
        ServerPlayer commander = CasMissionManager.getCommander(v.m_19879_());
        if (commander != null) commander.m_5661_(Component.m_237113_(text), false);
    }

    static void fly(VehicleEntity v, AutoLandController.Task t, Vec3 point, double speed, double pitchLimit) {
        fly(v, t, point, speed, pitchLimit, 0);
    }

    private static void fly(VehicleEntity v, AutoLandController.Task t, Vec3 point, double speed,
                            double pitchLimit, double preferredPitch) {
        fly(v, t, point, speed, pitchLimit, preferredPitch, false);
    }

    private static void fly(VehicleEntity v, AutoLandController.Task t, Vec3 point, double speed,
                            double pitchLimit, double preferredPitch, boolean prohibitDescent) {
        Vec3 direction = normalizeHorizontal(deltaHorizontal(v.m_20182_(), point));
        Vec3 old = v.m_20184_();
        double curHSpeed = horizontalLength(old);
        float curHeadingDeg = flightHeading(v);
        float desiredHeadingDeg = heading(direction);
        float headingErr = Mth.m_14177_(desiredHeadingDeg - curHeadingDeg);
        float turnRate = speed > 3 ? 2.0f : 3.0f;
        float turn = Mth.m_14036_(headingErr, -turnRate, turnRate);
        float newHeadingDeg = curHeadingDeg + turn;
        double rad = Math.toRadians(newHeadingDeg);
        double newHSpeed = Mth.m_14139_(0.15, Math.max(curHSpeed, speed * 0.75), speed);
        double vx = -Math.sin(rad) * newHSpeed;
        double vz = Math.cos(rad) * newHSpeed;

        double ground = sampleGroundAhead(t.missionLevel, v.m_20182_(), -Math.sin(rad), Math.cos(rad), 112, 10);
        boolean q5 = t.loadout != null && t.loadout.mode() == Q5_NUKE;
        if (q5) {
            // Resolve the whole near swept hull and look-ahead corridor, including unloaded terrain.
            // Heightmap uses the canopy top; the Q-5's original OBB spans about 10x17 blocks.
            ground = q5TerrainAhead(t.missionLevel, v.m_20182_(), -Math.sin(rad), Math.cos(rad));
        }
        double terrainFloor = ground + (q5 ? 26 : 28);
        boolean q5Ingress = q5 && !prohibitDescent && (t.phase == PHASE_STRIKE_ENROUTE
                || (t.phase == PHASE_STRIKE_ATTACK && t.attackStage == 0));
        double altitude = q5Ingress ? terrainFloor : Math.max(point.f_82480_, terrainFloor);
        double error = altitude - v.m_20186_();
        double maximumVertical = speed * Math.tan(Math.toRadians(pitchLimit));
        // The SCALP clearance inversion can demand hundreds of blocks of extra altitude near the target.
        if (prohibitDescent) maximumVertical = Math.max(maximumVertical, Mth.m_14008_(error * 0.045, 0, 1.6));
        boolean evasiveClimb = v.m_20186_() < terrainFloor;
        if (evasiveClimb) maximumVertical = Math.max(maximumVertical, terrainClimbRate(terrainFloor - v.m_20186_()));
        double vertical = Mth.m_14008_(error * 0.055, -maximumVertical, maximumVertical);
        double vy = old.f_82480_ + (vertical - old.f_82480_) * 0.22;
        if (evasiveClimb) vy = Math.max(vy, terrainClimbRate(terrainFloor - v.m_20186_()));
        if (prohibitDescent) vy = Math.max(0, vy);
        vy = terrainSafeVertical(v, t.missionLevel, vx, vy, vz);
        if (q5) {
            double nearFloor = q5TerrainAhead(t.missionLevel, v.m_20182_().m_82520_(vx, 0, vz), 0, 0) + 8;
            vy = Math.max(vy, nearFloor - v.m_20186_());
        }
        v.m_146922_(newHeadingDeg);
        float pitch = (float) -Math.toDegrees(Math.atan2(vy, Math.max(0.1, Math.hypot(vx, vz))));
        if (preferredPitch > 0 && vy < -0.12) pitch = (float) preferredPitch;
        if (preferredPitch < 0 && vy > 0.12) pitch = (float) preferredPitch;
        v.m_146926_(Mth.m_14179_(0.16f, v.m_146909_(), pitch));
        v.setRoll(Mth.m_14179_(0.12f, v.getRoll(), Mth.m_14036_(-turn * 9.0f, -28, 28)));
        v.setMouseMoveSpeedX(0);
        v.setMouseMoveSpeedY(0);
        v.setDeltaRot(0);
        v.setLeftInputDown(false);
        v.setRightInputDown(false);
        boolean q5Afterburner = q5 && (t.phase == PHASE_STRIKE_ENROUTE || t.phase == PHASE_STRIKE_ATTACK
                || t.phase == PHASE_STRIKE_EGRESS);
        if (q5) {
            v.setSprintInputDown(q5Afterburner);
            v.setForwardInputDown(q5Afterburner);
            v.setBackInputDown(false);
            v.setDownInputDown(false);
            v.setServerYaw(v.m_146908_());
            v.setServerPitch(v.m_146909_());
        }
        // The native aircraft engine allows power 3 only while sprint/afterburner is active.
        v.setPower(Mth.m_14179_(0.08f, v.getPower(), q5Afterburner ? 3.0f : 1.25f));
        t.pendingPostVel = new Vec3(vx, vy, vz);
        v.m_20256_(t.pendingPostVel);
    }

    private static double q5TerrainAhead(ServerLevel level, Vec3 from, double dx, double dz) {
        double ground = Double.NEGATIVE_INFINITY;
        // Resolve the nearest square for the real hull (including the tail and wingtips).
        int cx = (int) Math.floor(from.f_82479_);
        int cz = (int) Math.floor(from.f_82481_);
        for (int x = cx - 10; x <= cx + 10; x++) {
            for (int z = cz - 10; z <= cz + 10; z++) {
                ground = Math.max(ground, ChunkForceLoadManager.floor(level, x, z));
            }
        }
        if (dx == 0 && dz == 0) return ground;
        for (int ahead = 8; ahead <= 112; ahead += 4) {
            for (int side = -8; side <= 8; side += 4) {
                int x = (int) Math.floor(from.f_82479_ + dx * ahead - dz * side);
                int z = (int) Math.floor(from.f_82481_ + dz * ahead + dx * side);
                // Never skip an unloaded ridge: the next tick may otherwise be too late to climb.
                ground = Math.max(ground, ChunkForceLoadManager.floor(level, x, z));
            }
        }
        return ground;
    }

    private static float heading(Vec3 direction) {
        return (float) Math.toDegrees(Math.atan2(-direction.f_82479_, direction.f_82481_));
    }

    private static float flightHeading(VehicleEntity v) {
        Vec3 velocity = v.m_20184_();
        return horizontalLength(velocity) < 0.1 ? v.m_146908_() : heading(velocity);
    }

    private static Vec3 deltaHorizontal(Vec3 from, Vec3 to) {
        return new Vec3(to.f_82479_ - from.f_82479_, 0, to.f_82481_ - from.f_82481_);
    }

    private static double horizontalLength(Vec3 v) { return Math.hypot(v.f_82479_, v.f_82481_); }

    private static Vec3 normalizeHorizontal(Vec3 v) {
        double length = horizontalLength(v);
        return length < 0.001 ? new Vec3(1, 0, 0) : v.m_82490_(1 / length);
    }

    private static double horizontalDistance(VehicleEntity v, Vec3 point) {
        return Math.hypot(point.f_82479_ - v.m_20185_(), point.f_82481_ - v.m_20189_());
    }

    private record GunProfile(float damage, float explosionDamage, float radius, int life) {}

    private static boolean fire(VehicleEntity v, String weapon, String fallback, Vec3 aim, double speed) {
        return fire(v, weapon, fallback, aim, speed, null);
    }

    private static boolean debit(VehicleEntity v,String weapon,AutoLandController.Task t){
        if(t.quota.rounds<=0)return false;
        boolean nativeWeapon=false;
        var seat=v.getSeat(0);
        if(seat!=null)for(int i=0;i<seat.weapons().size();i++){
            var gun=v.getGunData(0,i);
            if(gun==null)continue;
            var projectile=gun.get(com.atsuishio.superbwarfare.data.gun.GunProp.PROJECTILE);
            if(projectile==null || !weapon.equals(projectile.getId()))continue;
            nativeWeapon=true;
            int cost=Math.max(1,gun.get(com.atsuishio.superbwarfare.data.gun.GunProp.AMMO_COST_PER_SHOOT));
            var supplier=v.getAmmoSupplier();
            if(gun.useBackpackAmmo()){
                if(!gun.hasEnoughAmmoToShoot(supplier))continue;
                gun.consumeBackupAmmo(supplier,cost);
            }else{
                if(gun.ammo.get()<cost){
                    if(gun.hasBackupAmmo(supplier)){
                        if(!gun.reloading())com.atsuishio.superbwarfare.event.GunEventHandler.INSTANCE.tryStartReload(supplier,gun,false);
                        return false;
                    }
                    continue;
                }
                gun.ammo.add(-cost);
            }
            return t.quota.fire();
        }
        if(nativeWeapon){t.quota.rounds=0;return false;}
        return t.quota.fire();
    }
    private static boolean fire(VehicleEntity v,String weapon,String fallback,Vec3 aim,double speed,GunProfile profile) {
        var task=AutoLandController.task(v);
        if(task==null || task.returnToBase || task.recallRequested || task.standby || !debit(v,weapon,task)) return false;
        return EngagementPolicy.impact(task.missionLevel,aim,profile==null?10:profile.radius(),
                profile==null?120:profile.damage(),v);
    }
}
