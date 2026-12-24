package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.init.ModDamageTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Manages Q-5 "Kuangbiao-1" belly-mounted H-bomb state, maintenance cradles,
 * parachute-retarded toss ballistics (Fuse Option A), and tactical safe-yield airburst.
 */
public final class KuangbiaoNukeManager {
    public static final String TAG_LOADED = "sbw_kuangbiao_loaded";
    /** Reserved IFF tag/NBT flag for upcoming friendly-identification curio/accessory. */
    public static final String TAG_IFF_FRIENDLY = "sbw_iff_friendly";
    private static final double CRADLE_MOUNT_RANGE = 16.0;
    private static final double CREW_PENETRATION_RADIUS = 110.0;
    private static final double INFANTRY_BLAST_RADIUS = 120.0;
    private static final double VEHICLE_HULL_RADIUS = 95.0;

    public static final class FlyingBomb {
        public final int id;
        public final ServerLevel level;
        public double x, y, z;
        public double vx, vy, vz;
        public float yaw, pitch;
        public int age;
        public boolean chuteDeployed;
        public float chuteOpen;
        public final UUID launcherVehicleUuid;
        public final UUID commanderUuid;

        FlyingBomb(int id, ServerLevel level, double x, double y, double z,
                   double vx, double vy, double vz, UUID launcherVehicleUuid, UUID commanderUuid) {
            this.id = id;
            this.level = level;
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.launcherVehicleUuid = launcherVehicleUuid;
            this.commanderUuid = commanderUuid;
            updateAngles();
        }

        void updateAngles() {
            double h = Math.hypot(vx, vz);
            if (h > 0.01) {
                yaw = (float) Math.toDegrees(Math.atan2(-vx, vz));
            }
            if (chuteDeployed) {
                pitch = Mth.m_14179_(0.15f, pitch, 72.0f);
            } else {
                pitch = (float) -Math.toDegrees(Math.atan2(vy, Math.max(0.05, h)));
            }
        }
    }

    private static int nextBombId = 1;
    private static final List<FlyingBomb> ACTIVE_BOMBS = new ArrayList<>();
    private static int syncTicker = 0;

    private KuangbiaoNukeManager() {}

    public static boolean isQ5(Entity e) {
        if (!(e instanceof VehicleEntity)) return false;
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(e.m_6095_());
        return id != null && "dragonrise_reforge".equals(id.m_135827_()) && "q5".equals(id.m_135815_());
    }

    public static boolean isQ5Loaded(VehicleEntity v) {
        return isQ5(v) && v.getPersistentData().m_128471_(TAG_LOADED);
    }

    public static void setQ5Loaded(VehicleEntity v, boolean loaded) {
        if (!isQ5(v)) return;
        C2Server.revoke(v.m_20148_());
        var data=v.getPersistentData();
        data.m_128356_("c2_mount",data.m_128454_("c2_mount")+1);
        data.m_128379_(TAG_LOADED, loaded);
    }

    /** Places a new maintenance cradle (initially loaded with 1 Kuangbiao-1 for convenience). */
    public static KuangbiaoNukeData.Cradle placeCradle(ServerLevel level, double x, double y, double z, float yaw) {
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        KuangbiaoNukeData.Cradle c = new KuangbiaoNukeData.Cradle(data.nextId++, x, y, z, yaw, true);
        data.cradles.add(c);
        data.m_77762_();
        broadcastSync(level);
        return c;
    }

    public static KuangbiaoNukeData.Cradle findNearestCradle(ServerLevel level, double x, double y, double z, double maxDist) {
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        KuangbiaoNukeData.Cradle best = null;
        double bestSq = maxDist * maxDist;
        for (KuangbiaoNukeData.Cradle c : data.cradles) {
            double dx = c.x - x, dy = c.y - y, dz = c.z - z;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 <= bestSq) {
                bestSq = d2;
                best = c;
            }
        }
        return best;
    }

    public static boolean removeCradle(ServerLevel level, KuangbiaoNukeData.Cradle target) {
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        boolean removed = data.cradles.remove(target);
        if (removed) {
            data.m_77762_();
            broadcastSync(level);
        }
        return removed;
    }

    public static VehicleEntity findNearestQ5(ServerLevel level, double x, double y, double z, double maxDist) {
        AABB box = new AABB(x - maxDist, y - maxDist, z - maxDist, x + maxDist, y + maxDist, z + maxDist);
        VehicleEntity best = null;
        double bestSq = maxDist * maxDist;
        for (Entity e : level.m_45933_(null, box)) {
            if (e instanceof VehicleEntity v && v.m_6084_() && isQ5(v)) {
                double d2 = v.m_20275_(x, y, z);
                if (d2 <= bestSq) {
                    bestSq = d2;
                    best = v;
                }
            }
        }
        return best;
    }

    /** Right-clicking a cradle toggles mounting/unmounting Kuangbiao-1 with a nearby Q-5. */
    public static boolean interactCradleMountToggle(ServerPlayer player, ServerLevel level, KuangbiaoNukeData.Cradle cradle) {
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        VehicleEntity q5 = findNearestQ5(level, cradle.x, cradle.y, cradle.z, CRADLE_MOUNT_RANGE);
        if (q5 == null) {
            player.m_5661_(Component.m_237113_("§e[狂飙一号] 托架 16 格内未检测到强-5（当前状态："
                    + (cradle.loaded ? "§a已装载待命" : "§7空架，需手持「狂飙一号」手动补弹") + "§e）。"), true);
            return false;
        }
        if(UnitRegistry.busy(q5)||AutoLandController.task(q5)!=null)return false;
        if (cradle.loaded) {
            if (isQ5Loaded(q5)) {
                player.m_5661_(Component.m_237113_("§e[狂飙一号] 旁边的强-5 机腹已挂载氢弹，无需重复装挂。"), true);
                return false;
            }
            cradle.loaded = false;
            setQ5Loaded(q5, true);
            data.m_77762_();
            broadcastSync(level);
            player.m_5661_(Component.m_237113_("§a[狂飙一号] 已将氢弹从保养托架装挂至强-5 机腹！（托架已空，返航后需手动补弹）"), false);
            return true;
        } else {
            if (!isQ5Loaded(q5)) {
                player.m_5661_(Component.m_237113_("§7[狂飙一号] 托架与强-5 机腹均为空，请手持「狂飙一号」右键托架手动补弹。"), true);
                return false;
            }
            setQ5Loaded(q5, false);
            cradle.loaded = true;
            data.m_77762_();
            broadcastSync(level);
            player.m_5661_(Component.m_237113_("§b[狂飙一号] 已从强-5 机腹安全卸下氢弹，放回保养托架维护！"), false);
            return true;
        }
    }

    /** Manually reloads an empty cradle using the Kuangbiao-1 bomb item. */
    public static boolean manualReloadCradle(ServerPlayer player, ServerLevel level, KuangbiaoNukeData.Cradle cradle) {
        if (cradle.loaded) {
            player.m_5661_(Component.m_237113_("§e[狂飙一号] 该保养托架上已经有一枚氢弹正在保养中。"), true);
            return false;
        }
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        cradle.loaded = true;
        data.m_77762_();
        broadcastSync(level);
        player.m_5661_(Component.m_237113_("§a[狂飙一号] 已手动将新的「狂飙一号」氢弹安放至保养托架！"), false);
        return true;
    }

    /** Called when unmanned Q-5 is dispatched for a nuclear sortie: auto-loads from nearby cradle if needed. */
    public static boolean ensureLoadedForSortie(ServerLevel level, VehicleEntity q5, ServerPlayer commander) {
        if (!isQ5(q5)) return false;
        if (isQ5Loaded(q5)) return true;
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        KuangbiaoNukeData.Cradle best = null;
        double bestSq = CRADLE_MOUNT_RANGE * CRADLE_MOUNT_RANGE;
        for (KuangbiaoNukeData.Cradle c : data.cradles) {
            if (!c.loaded) continue;
            double d2 = q5.m_20275_(c.x, c.y, c.z);
            if (d2 <= bestSq) {
                bestSq = d2;
                best = c;
            }
        }
        if (best == null) {
            if (commander != null) {
                commander.m_5661_(Component.m_237113_(
                        "§c[绝密管制] 强-5 机腹为空，且 16 格内没有已装弹的「狂飙一号核弹保养托架」！请先手动补弹。"), false);
            }
            return false;
        }
        best.loaded = false;
        setQ5Loaded(q5, true);
        data.m_77762_();
        broadcastSync(level);
        if (commander != null) {
            commander.m_5661_(Component.m_237113_(
                    "§6§l[绝密指令] 狂飙一号已从保养托架自动装挂至强-5 机腹（托架已空，返航后需手动补弹）！"), false);
        }
        return true;
    }

    /** Manual release triggered by player keybind while piloting a loaded Q-5. */
    public static void handleManualRelease(ServerPlayer player) {
        handleManualRelease(player,false);
    }
    static void handleManualRelease(ServerPlayer player,boolean confirmKey) {
        if (player == null || !(player.m_9236_() instanceof ServerLevel level)) return;
        if (!SbwAutoLandConfig.enableKuangbiaoNuke()) {
            player.m_5661_(Component.m_237113_("§c[狂飙一号] 本服务器已禁用该武器。"), true);
            return;
        }
        if (!(player.m_20202_() instanceof VehicleEntity v) || !isQ5(v) || v.getSeatIndex(player) != 0 || v.isWreck()) {
            return;
        }
        if (UnitRegistry.busy(v))return;
        if (!isQ5Loaded(v)) {
            player.m_5661_(Component.m_237113_("§e[狂飙一号] 当前强-5 机腹未挂载氢弹！请先在保养托架处装挂。"), true);
            return;
        }
        if (v.m_20096_()) {
            player.m_5661_(Component.m_237113_("§c[安全锁] 强-5 尚未离地，核弹保险未解除！"), true);
            return;
        }
        if(!C2Server.manualConfirmation(player,v,confirmKey))return;
        releaseFromQ5(level, v, player, null);
    }

    /** Releases Kuangbiao-1 from Q-5's belly with a realistic toss-bombing parabolic arc. */
    public static boolean releaseFromQ5(ServerLevel level, VehicleEntity q5, ServerPlayer commander, Vec3 aimTarget) {
        if (!SbwAutoLandConfig.enableKuangbiaoNuke()) return false;
        if (!C2Server.release(level,q5,commander,aimTarget))return false;
        setQ5Loaded(q5, false);

        Vec3 vel = q5.m_20184_();
        double bx = q5.m_20185_();
        double by = q5.m_20186_() + 0.55;
        double bz = q5.m_20189_();

        double vx, vy, vz;
        if (aimTarget != null) {
            // Solve toss trajectory: ~30 ticks to apex, then ~55 ticks parachute descent over target
            double dx = aimTarget.f_82479_ - bx;
            double dz = aimTarget.f_82481_ - bz;
            double horizDist = Math.hypot(dx, dz);
            double dirX = horizDist > 0.1 ? dx / horizDist : -Math.sin(Math.toRadians(q5.m_146908_()));
            double dirZ = horizDist > 0.1 ? dz / horizDist : Math.cos(Math.toRadians(q5.m_146908_()));
            // Target horizontal reach ~38 effective ticks before parachute kills horizontal velocity
            double tossH = Mth.m_14008_(horizDist / 38.0, 1.4, 3.6);
            vx = dirX * tossH;
            vz = dirZ * tossH;
            vy = 1.28; // High 35~40 deg toss-up arc
        } else {
            double yawRad = Math.toRadians(q5.m_146908_());
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            double hSpeed = Math.max(1.2, Math.hypot(vel.f_82479_, vel.f_82481_));
            vx = fwdX * hSpeed * 1.05;
            vz = fwdZ * hSpeed * 1.05;
            // Inherit upward nose pitch for player manual toss bombing
            double pitchRad = Math.toRadians(-q5.m_146909_());
            vy = Math.max(0.45, Math.sin(pitchRad) * hSpeed + 0.55);
        }

        FlyingBomb bomb = new FlyingBomb(nextBombId++, level, bx, by, bz, vx, vy, vz,
                q5.m_20148_(), commander != null ? commander.m_20148_() : null);
        ACTIVE_BOMBS.add(bomb);
        broadcastSync(level);

        if (commander != null) {
            commander.m_5661_(Component.m_237113_("§6§l[狂飙一号] 氢弹已甩投离机！抵达抛物线顶点将自动开伞延时空爆，请立即拉起脱离！"), false);
        }
        return true;
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ServerLevel overworld = event.getServer().m_129783_();
        if (overworld == null) return;

        // Tick flying Kuangbiao-1 bombs (Fuse Option A: parabolic apex -> retardation chute -> airburst at +17m AGL)
        if (!ACTIVE_BOMBS.isEmpty()) {
            Iterator<FlyingBomb> it = ACTIVE_BOMBS.iterator();
            while (it.hasNext()) {
                FlyingBomb b = it.next();
                b.age++;
                if (!b.chuteDeployed) {
                    b.vy -= 0.042;
                    b.vx *= 0.996;
                    b.vz *= 0.996;
                    if (b.age >= 22 && b.vy <= 0.06) {
                        b.chuteDeployed = true;
                        b.chuteOpen = 0.1f;
                    }
                } else {
                    b.chuteOpen = Math.min(1.0f, b.chuteOpen + 0.12f);
                    b.vx *= 0.88;
                    b.vz *= 0.88;
                    b.vy = Mth.m_14139_(0.22, b.vy, -0.32);
                }

                b.x += b.vx;
                b.y += b.vy;
                b.z += b.vz;
                b.updateAngles();

                int gx = (int) Math.floor(b.x);
                int gz = (int) Math.floor(b.z);
                if (!ChunkForceLoadManager.loaded(b.level,gx,gz)) {
                    if(b.age>=300)it.remove();
                    else if(b.age%20==1)ChunkForceLoadManager.around(b.level,"visual",gx,gz,0);
                    continue;
                }
                int groundY = b.level.m_6924_(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz);

                boolean airburst = (b.chuteDeployed && b.y <= groundY + 17.0)
                        || b.y <= groundY + 2.0
                        || b.age >= 300;
                if (airburst) {
                    double detY = Math.max(groundY + 14.0, b.y);
                    Entity launcher = b.launcherVehicleUuid != null ? b.level.m_8791_(b.launcherVehicleUuid) : null;
                    Entity commander = b.commanderUuid != null ? b.level.m_8791_(b.commanderUuid) : null;
                    detonateAirburst(b.level, b.x, detY, groundY, b.z, b.launcherVehicleUuid,
                            commander != null ? commander : launcher);
                    it.remove();
                }
            }
        }

        if (++syncTicker >= 4 || !ACTIVE_BOMBS.isEmpty()) {
            syncTicker = 0;
            for (ServerLevel level : event.getServer().m_129785_()) broadcastSync(level);
        }
    }

    /**
     * Central IFF hook for Kuangbiao-1 nuclear blast.
     * - Entities wearing/marked with TAG_IFF_FRIENDLY ("sbw_iff_friendly") or "c2_friendly" are protected as friendly.
     * - Creative/spectator players, maids, and active mission units are also protected for now.
     * - Everything else (including neutral mobs & crew inside enclosed vehicles) is treated as hostile!
     */
    public static boolean isNuclearFriendly(Entity e) {
        if (e == null) return true;
        if (e.m_19880_().contains(TAG_IFF_FRIENDLY) || e.m_19880_().contains("c2_friendly")
                || e.getPersistentData().m_128471_(TAG_IFF_FRIENDLY)) {
            return true;
        }
        if (IffIdentifierItem.hasIdentifier(e)) return true;
        if (e instanceof Player p && (p.m_7500_() || p.m_5833_())) return true;
        if (UnitRegistry.busy(e) || EngagementPolicy.missionPilot(e)) return true;
        return false;
    }

    private static boolean isProtectedVehicle(ServerLevel level, VehicleEntity v, UUID launcherVehicleUuid) {
        if (v == null || !v.m_6084_() || v.isWreck()) return true;
        if (launcherVehicleUuid != null && launcherVehicleUuid.equals(v.m_20148_())) return true;
        if (isNuclearFriendly(v)) return true;
        if (AutoLandController.task(v) != null
                || AirdropManager.isCargoTethered(v) || AirdropManager.isChuteActive(v)) {
            return true;
        }
        for (var a : AirportConfig.getAirports()) {
            if (a.bounds().m_82390_(v.m_20182_())) return true;
        }
        for (Entity passenger : v.m_20197_()) {
            if (isNuclearFriendly(passenger)) return true;
        }
        return false;
    }

    /** One-click test trigger on ground (visualOnly = true previews mushroom cloud without entity damage). */
    public static void triggerTestDetonation(ServerLevel level, double x, double y, double z, boolean visualOnly, ServerPlayer triggerPlayer) {
        int gx = (int) Math.floor(x);
        int gz = (int) Math.floor(z);
        if (!ChunkForceLoadManager.loaded(level, gx, gz)) return;
        int groundY = level.m_6924_(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz);
        double detY = groundY + 14.0;
        if (visualOnly) {
            NetworkHandler.broadcastKuangbiaoDetonate(level, x, detY, groundY, z);
        } else if (SbwAutoLandConfig.enableKuangbiaoNuke()) {
            detonateAirburst(level, x, detY, groundY, z, null, triggerPlayer);
        }
    }

    /**
     * Tactical neutron/thermonuclear airburst:
     * 1. Vehicle-penetrating crew kill (radius 110m): bypasses SBW enclosed armor via VEHICLE_EXPLOSION damage
     *    (0~60m: 500 dmg instant crew kill; 60~110m: 500 -> 120 dmg + radiation Wither/Blindness)
     * 2. Ground/open infantry & non-friendly mobs (radius 120m): 0~40m 600 dmg; 40~120m 600 -> 120 dmg + Wither/fire
     * 3. Moderate vehicle hull damage (radius 95m): 420 -> 100 dmg (cripples heavy tanks while leaving empty husks)
     * 4. Zero block/terrain destruction (strictly respects EngagementPolicy)
     */
    private static void detonateAirburst(ServerLevel level, double x, double y, double groundY, double z,
                                         UUID launcherVehicleUuid, Entity attacker) {
        NetworkHandler.broadcastKuangbiaoDetonate(level, x, y, groundY, z);

        float damageScale = (float) SbwAutoLandConfig.kuangbiaoDamageScale();
        DamageSource radPenetrate = ModDamageTypes.causeVehicleExplosionDamage(level.m_9598_(), null, attacker);
        double maxR = INFANTRY_BLAST_RADIUS;
        AABB area = new AABB(x - maxR, groundY - 32.0, z - maxR, x + maxR, groundY + 130.0, z + maxR);
        List<Entity> candidates = new ArrayList<>(level.m_45933_(null, area));

        // Pass 1: Living entities (penetrates enclosed vehicles to neutralize enemy crew!)
        for (Entity e : candidates) {
            if (!(e instanceof LivingEntity living) || !living.m_6084_()) continue;
            if (isNuclearFriendly(living)) continue;
            Entity mount = living.m_20202_();
            if (mount != null && launcherVehicleUuid != null && launcherVehicleUuid.equals(mount.m_20148_())) continue;
            if (mount instanceof VehicleEntity v && isProtectedVehicle(level, v, launcherVehicleUuid)) continue;

            double horizDist = Math.hypot(living.m_20185_() - x, living.m_20189_() - z);
            if (mount != null) {
                if (horizDist > CREW_PENETRATION_RADIUS) continue;
                float dmg;
                if (horizDist <= 60.0) {
                    dmg = 500.0f;
                } else {
                    float t = (float) ((horizDist - 60.0) / (CREW_PENETRATION_RADIUS - 60.0));
                    dmg = Mth.m_14179_(t, 500.0f, 120.0f);
                }
                float scaledDmg = dmg * damageScale;
                EngagementPolicy.scoped(() -> living.m_6469_(radPenetrate, scaledDmg));
                if (living.m_6084_()) {
                    int dur = (int) Mth.m_14179_((float) (horizDist / CREW_PENETRATION_RADIUS), 320.0f, 140.0f);
                    living.m_7292_(new MobEffectInstance(MobEffects.f_19615_, dur, 1)); // Wither II (radiation)
                    living.m_7292_(new MobEffectInstance(MobEffects.f_19610_, 100, 0)); // Blindness (flash)
                }
            } else {
                if (horizDist > INFANTRY_BLAST_RADIUS) continue;
                float dmg;
                if (horizDist <= 40.0) {
                    dmg = 600.0f;
                } else {
                    float t = (float) ((horizDist - 40.0) / (INFANTRY_BLAST_RADIUS - 40.0));
                    dmg = Mth.m_14179_(t, 600.0f, 120.0f);
                }
                float scaledDmg = dmg * damageScale;
                EngagementPolicy.scoped(() -> living.m_6469_(radPenetrate, scaledDmg));
                if (living.m_6084_()) {
                    int dur = (int) Mth.m_14179_((float) (horizDist / INFANTRY_BLAST_RADIUS), 300.0f, 120.0f);
                    living.m_7292_(new MobEffectInstance(MobEffects.f_19615_, dur, 1));
                    living.m_7292_(new MobEffectInstance(MobEffects.f_19610_, 100, 0));
                    living.m_20254_(Math.max(3, (int) (10 * (1.0 - horizDist / INFANTRY_BLAST_RADIUS))));
                }
            }
        }

        // Pass 2: Moderate vehicle hull damage (leaves heavy tanks crippled/empty rather than vaporized)
        for (Entity e : candidates) {
            if (!(e instanceof VehicleEntity v) || !v.m_6084_()) continue;
            if (isProtectedVehicle(level, v, launcherVehicleUuid)) continue;
            double horizDist = Math.hypot(v.m_20185_() - x, v.m_20189_() - z);
            if (horizDist > VEHICLE_HULL_RADIUS) continue;
            float t = (float) (horizDist / VEHICLE_HULL_RADIUS);
            float hullDmg = Mth.m_14179_(t, 420.0f, 100.0f) * damageScale;
            // SBW ignores damage when attacker == null and lastDriver == null; fall back to any available entity cause
            Entity hullAttacker = attacker != null ? attacker : level.m_6907_().stream().findFirst().orElse(null);
            DamageSource hullSource = ModDamageTypes.causeVehicleExplosionDamage(level.m_9598_(), null, hullAttacker);
            EngagementPolicy.scoped(() -> v.m_6469_(hullSource, hullDmg));
        }
    }

    public static void broadcastSync(ServerLevel level) {
        KuangbiaoNukeData data = KuangbiaoNukeData.get(level);
        List<NetworkHandler.CradleSyncEntry> cradleEntries = new ArrayList<>(data.cradles.size());
        for (KuangbiaoNukeData.Cradle c : data.cradles) {
            cradleEntries.add(new NetworkHandler.CradleSyncEntry(c.id, c.x, c.y, c.z, c.yaw, c.loaded));
        }
        List<Integer> loadedQ5Ids = new ArrayList<>();
        for (Entity e : UnitRegistry.all(level)) {
            if (e instanceof VehicleEntity v && v.m_6084_() && isQ5Loaded(v)) {
                loadedQ5Ids.add(v.m_19879_());
            }
        }
        List<NetworkHandler.FlyingBombSyncEntry> bombEntries = new ArrayList<>(ACTIVE_BOMBS.size());
        for (FlyingBomb b : ACTIVE_BOMBS) {
            if (b.level == level) {
                bombEntries.add(new NetworkHandler.FlyingBombSyncEntry(
                        b.id, b.x, b.y, b.z, b.yaw, b.pitch, b.chuteDeployed, b.chuteOpen));
            }
        }
        NetworkHandler.broadcastKuangbiaoState(level, cradleEntries, loadedQ5Ids, bombEntries);
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        ACTIVE_BOMBS.clear();
        syncTicker = 0;
    }
}
