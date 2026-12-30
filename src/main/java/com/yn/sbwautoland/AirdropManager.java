package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.registries.ForgeRegistries;
import org.joml.Vector4d;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Objects;

/**
 * C-130 运输机货舱系留装卸、空中开尾门投放、重装步战车三联主伞与伞兵跳伞管理器。
 * 全程零耦合兼容 ashvehicle:c130 与 touhou_little_maid:maid。
 */
public class AirdropManager {
    public static final int CHUTE_SINGLE = 1;
    public static final int CHUTE_HEAVY_TRIPLE = 2;
    private static final String CARRIER_TAG = "sbw_autoland:carrier";
    private static final String CARGO_TAG = "sbw_autoland:cargo";
    private static final String CHUTE_TAG = "sbw_autoland:chute";
    private static final String TEST_ENTITY_TAG = "sbw_autoland:test_entity";
    private static final String LANDING_PROTECTION_TAG = "sbw_autoland:landing_protection_until";
    private static final int LANDING_PROTECTION_TICKS = 40;
    private static final String CONTROL_HINT = "§7按键可在‘选项 → 控制 → 按键绑定’中修改（默认小键盘 7 空投、8 开关尾门、9 装卸货舱）。";

    /** C-130 entity UUID -> 系留货舱状态 */
    private static final Map<UUID, CargoHold> CARGO_HOLDS = new HashMap<>();
    /** C-130 entity UUID -> 正在进行的空中投放序列 */
    private static final Map<UUID, DropSequence> ACTIVE_DROPS = new HashMap<>();
    /** 空投实体 UUID -> 伞降物理状态 */
    private static final Map<UUID, ActiveChute> ACTIVE_CHUTES = new HashMap<>();
    /** 登机/空投期间受下车、瞬移及坠落保护的女仆。 */
    private static final Map<UUID, Entity> PROTECTED_MAIDS = new HashMap<>();
    private static final Set<UUID> INTENTIONAL_DISMOUNTS = new HashSet<>();

    private static int syncTickCounter = 0;
    private static boolean lastSyncEmpty = true;

    private static class CargoHold {
        final ServerLevel level;
        final UUID planeUuid;
        final UUID vehicleUuid;
        final UUID ownerUuid;

        CargoHold(ServerLevel level, UUID planeUuid, UUID vehicleUuid, UUID ownerUuid) {
            this.level = level;
            this.planeUuid = planeUuid;
            this.vehicleUuid = vehicleUuid;
            this.ownerUuid = ownerUuid;
        }
    }

    record Manifest(UUID cargo,Set<UUID> crew,Set<UUID> troops){
        Manifest{crew=Set.copyOf(crew);troops=Set.copyOf(troops);}
        boolean empty(){return cargo==null && troops.isEmpty();}
        boolean valid(Manifest current,boolean released,Set<UUID> jumped){
            if(current==null || !Objects.equals(current.cargo,released?null:cargo)
                || !current.crew.equals(released?Set.of():crew))return false;
            Set<UUID> left=new HashSet<>(troops);
            left.removeAll(jumped);
            return left.equals(current.troops);
        }
    }
    static Manifest manifest(VehicleEntity plane){
        if(!(plane.level() instanceof ServerLevel level))return null;
        var crew=new HashSet<UUID>();var troops=new HashSet<UUID>();
        for(Entity p:plane.getPassengers()){
            if(p==plane.getNthEntity(0))continue;
            if(!isMaid(p)||!p.isAlive()||!p.getPassengers().isEmpty())return null;
            troops.add(p.getUUID());
        }
        UUID car=cargoId(plane);
        if(car!=null){
            if(!(level.getEntity(car) instanceof VehicleEntity v)||!v.isAlive()||v.isWreck()
                || !isCargoTethered(v)|| !v.getPersistentData().hasUUID(CARRIER_TAG)
                || !plane.getUUID().equals(v.getPersistentData().getUUID(CARRIER_TAG)))return null;
            for(Entity p:v.getPassengers()){
                if(!p.isAlive()||!p.getPassengers().isEmpty())return null;
                crew.add(p.getUUID());
            }
        }
        return new Manifest(car,crew,troops);
    }
    static void rollback(VehicleEntity plane,VehicleEntity car,Vec3 before){
        if(!car.getUUID().equals(cargoId(plane)))return;
        CARGO_HOLDS.remove(plane.getUUID());
        releaseCargo(car);
        car.teleportTo(before.x,before.y,before.z);
        for(Entity p:car.getPassengers())unlockMaidAfterLanding(p);
        setC130Hatch(plane,false);
    }
    private static class DropSequence {
        Manifest approved;
        UUID mission;
        final Set<UUID> jumped=new HashSet<>();
        final ServerLevel level;
        final UUID planeUuid;
        final UUID ownerUuid;
        UUID cargoVehicleUuid; // 可能为 null（纯伞兵模式）
        int tick = 0;
        boolean vehicleSlideStarted = false;
        int slideTicks = 0;
        boolean vehicleReleased = false;
        int nextTroopTick = 22;
        int closeHatchTick = -1;
        boolean hatchPaused = false;
        int hatchReopenTicks = 0;

        DropSequence(ServerLevel level, UUID planeUuid, UUID ownerUuid, UUID cargoVehicleUuid) {
            this.level = level;
            this.planeUuid = planeUuid;
            this.ownerUuid = ownerUuid;
            this.cargoVehicleUuid = cargoVehicleUuid;
        }
    }

    private static class ActiveChute {
        final ServerLevel level;
        final UUID entityUuid;
        final UUID ownerUuid;
        final int chuteType; // CHUTE_SINGLE or CHUTE_HEAVY_TRIPLE
        int ageTicks = 0;
        final int deployTick;
        boolean deployed = false;

        ActiveChute(ServerLevel level, UUID entityUuid, UUID ownerUuid, int chuteType) {
            this.level = level;
            this.entityUuid = entityUuid;
            this.ownerUuid = ownerUuid;
            this.chuteType = chuteType;
            this.deployTick = (chuteType == CHUTE_HEAVY_TRIPLE) ? 16 : 5;
        }

        float openProgress() {
            if (chuteType == CHUTE_SINGLE) {
                return Mth.clamp((ageTicks + 1) / (float) deployTick, 0.35f, 1.0f);
            }
            if (!deployed) return 0.0f;
            return Mth.clamp((ageTicks - deployTick + 1) / 10.0f, 0.15f, 1.0f);
        }
    }

    // ==================== 公共判定与反射工具 ====================

    public static boolean isTransportC130(Entity e) {
        if (!(e instanceof VehicleEntity v)) return false;
        ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(v.getType());
        if (key == null) return false;
        String path = key.getPath().toLowerCase();
        return path.equals("c130") || (path.contains("c130") && !path.contains("ac130") && !path.contains("ac_130"));
    }

    public static boolean isGroundVehicle(Entity e) {
        if (!(e instanceof VehicleEntity v)) return false;
        VehicleType vt = v.getVehicleType();
        if (vt == VehicleType.AIRPLANE || vt == VehicleType.HELICOPTER || vt == VehicleType.AIRSHIP || vt == VehicleType.BOAT) {
            return false;
        }
        ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(v.getType());
        if (key != null && key.getPath().contains("assembling_table")) return false;
        return true;
    }

    public static boolean isMaid(Entity e) {
        return false;
    }

    public static void setC130Hatch(Entity plane, boolean open) {
        if (plane == null) return;
        try {
            Field f = plane.getClass().getField("isOpenHatch");
            f.setBoolean(null, open);
        } catch (Throwable ignored) {
        }
    }

    public static boolean isMaidTeleportLocked(UUID id) {
        return PROTECTED_MAIDS.containsKey(id) || ACTIVE_CHUTES.containsKey(id);
    }

    public static boolean isMaidTeleportLocked(Entity maid) {
        if (maid.level().isClientSide) return false;
        return isMaidTeleportLocked(maid.getUUID()) || hasTransportLock(maid);
    }

    private static boolean hasTransportLock(Entity maid) {
        return ACTIVE_CHUTES.containsKey(maid.getUUID()) || hasProtectedMount(maid);
    }

    private static boolean hasProtectedMount(Entity maid) {
        if (!(maid.getVehicle() instanceof VehicleEntity mount)) return false;
        return isCargoTethered(mount) || ACTIVE_CHUTES.containsKey(mount.getUUID())
                || (isTransportC130(mount) && mount.getSeatIndex(maid) != 0);
    }

    /** 服务端权威下车锁：死亡、载具报废及管理器主动下车均允许正常清理乘客关系。 */
    public static boolean isDismountLocked(Entity entity) {
        return false;
    }

    /** 原版登乘及存档恢复也可进入锁定集合。 */
    public static void onMaidMounted(Entity entity) {
        if (entity.level() instanceof ServerLevel && isMaid(entity) && hasProtectedMount(entity)) {
            lockMaidForTransport(entity);
        }
    }

    public static boolean intentionalDismount(Entity entity) {
        UUID id = entity.getUUID();
        boolean added = INTENTIONAL_DISMOUNTS.add(id);
        try {
            entity.stopRiding();
            return !entity.isPassenger();
        } finally {
            if (added) INTENTIONAL_DISMOUNTS.remove(id);
        }
    }

    private static void lockMaidForTransport(Entity maid) {
        if (!isMaid(maid)) return;
        if (PROTECTED_MAIDS.put(maid.getUUID(), maid) == maid) return;
        // Mixin 锁定 AI 传送与下车，避免更改女仆原有 HomeMode 配置。
        if (maid instanceof TamableAnimal ta) ta.setOrderedToSit(false);
    }

    private static void unlockMaidAfterLanding(Entity maid) {
        if (!isMaid(maid)) return;
        PROTECTED_MAIDS.remove(maid.getUUID());
        if (maid instanceof TamableAnimal ta) ta.setOrderedToSit(false);
        if (maid instanceof LivingEntity le) le.removeEffect(MobEffects.SLOW_FALLING);
    }

    public static boolean isChuteActive(Entity entity) {
        return ACTIVE_CHUTES.containsKey(entity.getUUID());
    }

    public static boolean isCargoTethered(UUID id) {
        return CARGO_HOLDS.values().stream().anyMatch(hold -> hold.vehicleUuid.equals(id));
    }

    /** 使用原版同步实体数据，在服务端与远端客户端均能立即判断碰撞隔离。 */
    public static boolean isCargoTethered(Entity entity) {
        return entity instanceof CargoTetherState state && state.sbwautoland$getCarrierId() != CargoTetherState.NO_CARRIER;
    }

    /** Includes passengers of every tethered vehicle, on both logical sides. */
    public static boolean isCargoCollisionParticipant(Entity entity) {
        for (Entity mount = entity; mount != null; mount = mount.getVehicle()) {
            if (isCargoTethered(mount)) return true;
        }
        return false;
    }

    public static boolean ignoresCargoCollision(Entity first, Entity second) {
        return isCargoCollisionParticipant(first) || isCargoCollisionParticipant(second);
    }

    private static void tetherCargo(VehicleEntity plane, Entity cargo, float progress) {
        CargoTetherState state = (CargoTetherState) cargo;
        boolean newlyTethered = !isCargoTethered(cargo);
        if (newlyTethered) cargo.setDeltaMovement(Vec3.ZERO);
        state.sbwautoland$setTether(plane.getId(), progress);
        cargo.getPersistentData().putUUID(CARRIER_TAG, plane.getUUID());
        plane.getPersistentData().putUUID(CARGO_TAG, cargo.getUUID());
        cargo.noPhysics = true;
        cargo.setOnGround(false);
        // SBW 的重力/移动已由 Mixin 拦截，避免把临时无重力标记保存进世界 NBT。
        for (Entity passenger : cargo.getPassengers()) {
            lockMaidForTransport(passenger);
        }
        positionCargo(plane, cargo, progress);
    }

    private static void releaseCargo(Entity cargo) {
        CompoundTag data = cargo.getPersistentData();
        if (data.hasUUID(CARRIER_TAG) && cargo.level() instanceof ServerLevel level) {
            Entity plane = level.getEntity(data.getUUID(CARRIER_TAG));
            if (plane != null) plane.getPersistentData().remove(CARGO_TAG);
        }
        data.remove(CARRIER_TAG);
        if (cargo instanceof CargoTetherState state) state.sbwautoland$setTether(CargoTetherState.NO_CARRIER, 0);
        cargo.noPhysics = false;
        cargo.setOnGround(false);
        cargo.setNoGravity(false);
        cargo.setDeltaMovement(Vec3.ZERO);
        cargo.resetFallDistance();
        cargo.hurtMarked = true;
    }

    private static Vec3 positionCargo(VehicleEntity plane, Entity cargo, float progress) {
        double localZ = Mth.lerp(progress, 0.2, -13.0);
        double localY = Mth.lerp(Math.min(1.0, progress), 1.55, 0.8);
        VehicleEntity vehicle = (VehicleEntity) cargo;
        // SBW rotates each model about its own height offset. Anchor the cargo's
        // pivot in the carrier's full yaw/pitch/roll transform.
        double pivot = vehicle.getRotateOffsetHeight();
        Vec3 pos = planeLocalToWorld(plane, 0.0, localY + pivot, localZ).add(0, -pivot, 0);
        cargo.setPos(pos.x, pos.y, pos.z);
        cargo.setOnGround(false);
        cargo.resetFallDistance();
        cargo.setYRot(plane.getYRot());
        cargo.setXRot(plane.getXRot());
        vehicle.setRoll(plane.getRoll());
        cargo.yRotO = plane.yRotO;
        cargo.xRotO = plane.xRotO;
        vehicle.setPrevRoll(plane.getPrevRoll());
        if (!cargo.level().isClientSide) {
            // BaseTick.handleClientSync ran before this end-of-tick pose update.
            vehicle.setServerYaw(cargo.getYRot());
            vehicle.setServerPitch(cargo.getXRot());
        }
        vehicle.updateOBB();
        vehicle.refreshBoundingBoxFromOBBs();
        // End-of-tick anchoring happens after normal passenger ticks. Move the
        // occupied seats again with SBW's own positioning method.
        for (Entity passenger : cargo.getPassengers()) {
            cargo.positionRider(passenger);
            passenger.setOnGround(false);
            passenger.resetFallDistance();
        }
        return pos;
    }

    /** 客户端在母机更新后使用相同货舱坐标，避免独立预测造成漂移。 */
    public static void alignClientCargo(Entity cargo) {
        if (!isCargoTethered(cargo)) return;
        CargoTetherState state = (CargoTetherState) cargo;
        if (state.sbwautoland$getCarrierId() < 0) return;
        Entity carrier = cargo.level().getEntity(state.sbwautoland$getCarrierId());
        if (carrier instanceof VehicleEntity plane && plane.isAlive()) {
            positionCargo(plane, cargo, state.sbwautoland$getSlideProgress());
        }
    }

    private static boolean cargoClearOfPlane(VehicleEntity plane, VehicleEntity cargo) {
        // Both vehicles may have moved after their ordinary OBB update.
        plane.updateOBB();
        plane.invalidateAABBCache();
        cargo.updateOBB();
        cargo.refreshBoundingBoxFromOBBs();
        AABB planeBounds = plane.getCombinedAABB();
        AABB cargoBounds = cargo.getBoundingBox();
        if (planeBounds.intersects(cargoBounds)) return false;
        for (OBB obb : plane.getOBBs()) {
            if (OBB.isColliding(obb, cargoBounds)) return false;
        }
        for (OBB obb : cargo.getOBBs()) {
            if (OBB.isColliding(obb, planeBounds)) return false;
        }
        return true;
    }

    private static Vec3 planeLocalToWorld(VehicleEntity plane, double localX, double localY, double localZ) {
        Vector4d world = plane.transformPosition(plane.getVehicleTransform(1.0f), localX, localY, localZ);
        return new Vec3(world.x, world.y, world.z);
    }

    private static Vec3 getPlaneBackwardDir(VehicleEntity plane) {
        float yawRad = (float) Math.toRadians(plane.getYRot());
        // forward = (-sinY, 0, cosY) -> backward = (sinY, 0, -cosY)
        return new Vec3(Math.sin(yawRad), 0.0, -Math.cos(yawRad)).normalize();
    }

    // ==================== 玩家操作入口 ====================

    private static VehicleEntity findTargetC130(ServerPlayer sp) {
        if (sp.getVehicle() instanceof VehicleEntity v && isTransportC130(v) && v.isAlive()) {
            return v;
        }
        ServerLevel level = sp.serverLevel();
        AABB box = sp.getBoundingBox().inflate(32.0);
        VehicleEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity e : level.getEntities(sp, box)) {
            if (e instanceof VehicleEntity v && isTransportC130(v) && v.isAlive()) {
                double d = v.distanceToSqr(sp);
                if (d <= 32.0 * 32.0 && d < bestDist) {
                    bestDist = d;
                    best = v;
                }
            }
        }
        return best;
    }

    public static int toggleHatch(ServerPlayer sp) {
        return changeHatch(sp, null);
    }

    public static int setHatch(ServerPlayer sp, boolean open) {
        return changeHatch(sp, open);
    }

    private static int changeHatch(ServerPlayer sp, Boolean requestedOpen) {
        VehicleEntity plane = findTargetC130(sp);
        if (plane == null) {
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 附近 32 格内未找到 C-130 运输机！"));
            return 0;
        }
        if(UnitRegistry.busy(plane))return 0;
        boolean open;
        boolean changed;
        try {
            // ashvehicle 4.6 exposes a static hatch flag, shared by its C-130 entities.
            Field hatch = plane.getClass().getField("isOpenHatch");
            boolean wasOpen = hatch.getBoolean(null);
            open = requestedOpen == null ? !wasOpen : requestedOpen;
            hatch.setBoolean(null, open);
            changed = wasOpen != open;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            SbwAutoLandMod.LOGGER.warn("[C-130] Failed to change hatch state", ex);
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 无法切换尾门舱门，请检查 ashvehicle 版本。"));
            return 0;
        }

        if (changed) {
            sp.serverLevel().playSound(null, plane.getX(), plane.getY(), plane.getZ(),
                    open ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.NEUTRAL, 1.2f, 0.8f);
        }

        String status = open ? "§a[C-130空投] 已打开 C-130 尾门舱门。" : "§a[C-130空投] 已关闭 C-130 尾门舱门。";
        DropSequence sequence = ACTIVE_DROPS.get(plane.getUUID());
        if (sequence != null) {
            if (!open && sequence.closeHatchTick >= 0) {
                ACTIVE_DROPS.remove(plane.getUUID());
            } else if (!open) {
                sequence.hatchPaused = true;
                // Retract any cargo still tethered before pausing the ramp sequence.
                if (sequence.vehicleSlideStarted && !sequence.vehicleReleased) {
                    sequence.vehicleSlideStarted = false;
                    sequence.slideTicks = 0;
                }
                status += " §e空投已暂停，打开尾门后继续。";
            } else if (sequence.hatchPaused) {
                sequence.hatchPaused = false;
                sequence.hatchReopenTicks = 20;
                status += " §e尾门开启后继续空投。";
            }
        }
        sp.sendSystemMessage(Component.literal(status));
        return 1;
    }

    /** 地面快捷装卸：依据是否已系留载具决定装舱或卸车。 */
    public static int toggleCargo(ServerPlayer sp) {
        VehicleEntity plane = findTargetC130(sp);
        if (plane == null) {
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 附近 32 格内未找到 C-130 运输机！"));
            return 0;
        }
        if (ACTIVE_DROPS.containsKey(plane.getUUID())) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 正在执行空投，暂时无法装卸货舱。"));
            return 0;
        }
        if (!plane.onGround() && !plane.checkObbOnGroundCached()) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 请先将 C-130 降落到地面，再装卸货舱。"));
            return 0;
        }
        return CARGO_HOLDS.containsKey(plane.getUUID())
                ? unloadCargoGround(sp, plane) : loadCargo(sp, plane);
    }

    /** 一键将尾门附近的步战车（连同车内女仆）与散装女仆装入 C-130 货舱 */
    public static int loadCargo(ServerPlayer sp) {
        VehicleEntity plane = findTargetC130(sp);
        if (plane == null) {
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 附近 32 格内未找到 C-130 运输机！"));
            return 0;
        }
        return loadCargo(sp, plane);
    }

    private static int loadCargo(ServerPlayer sp, VehicleEntity plane) {
        if(UnitRegistry.busy(plane))return 0;
        ServerLevel level = sp.serverLevel();
        setC130Hatch(plane, true);

        int loadedVehicles = 0;
        int loadedMaidsInCar = 0;
        int loadedTroopMaids = 0;

        // 1. 装载地面步战车/装甲车（若货舱尚未系留车辆）
        if (!CARGO_HOLDS.containsKey(plane.getUUID())) {
            AABB search = plane.getBoundingBox().inflate(22.0);
            VehicleEntity bestCar = null;
            double bestDist = Double.MAX_VALUE;
            Vec3 tailPos = planeLocalToWorld(plane, 0, 1.0, -10.0);
            for (Entity e : level.getEntities(plane, search)) {
                if (isGroundVehicle(e) && !UnitRegistry.busy(e) && e != plane && !isCargoTethered(e)) {
                    double d = e.distanceToSqr(tailPos);
                    if (d < bestDist) {
                        bestDist = d;
                        bestCar = (VehicleEntity) e;
                    }
                }
            }
            if (bestCar != null) {
                CARGO_HOLDS.put(plane.getUUID(), new CargoHold(level, plane.getUUID(), bestCar.getUUID(), sp.getUUID()));
                // 必须先同步隔离状态再移动进入重叠的货舱。
                tetherCargo(plane, bestCar, 0);
                for (Entity p : bestCar.getPassengers()) {
                    if (isMaid(p)) {
                        lockMaidForTransport(p);
                        loadedMaidsInCar++;
                    }
                }
                loadedVehicles = 1;
            }
        }

        for (Entity passenger : plane.getPassengers()) {
            if (plane.getSeatIndex(passenger) != 0) lockMaidForTransport(passenger);
        }

        // 2. 将附近未乘车的散装车万女仆装入 C-130 货舱伞兵座（保留 0 号驾驶位）
        AABB maidBox = plane.getBoundingBox().inflate(18.0);
        for (Entity e : level.getEntities(plane, maidBox)) {
            if (!isMaid(e) || e.isPassenger()) continue;
            // 找一个空的后排伞兵座（seat >= 1）
            if (plane.getPassengers().size() >= 9) break;
            if (plane.getPassengers().isEmpty()) {
                // 如果 0 号驾驶位没人，先不让女仆抢占驾驶位；仅当驾驶位有人或把女仆切到后排
                if (e.startRiding(plane, true)) {
                    int idx = plane.getSeatIndex(e);
                    if (idx == 0) {
                        for (int s = 1; s < 9; s++) {
                            if (plane.getNthEntity(s) == null) {
                                plane.changeSeat(e, s);
                                break;
                            }
                        }
                    }
                    lockMaidForTransport(e);
                    loadedTroopMaids++;
                }
            } else {
                if (e.startRiding(plane, true)) {
                    lockMaidForTransport(e);
                    loadedTroopMaids++;
                }
            }
        }

        if (loadedVehicles == 0 && loadedTroopMaids == 0) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 尾门附近未发现可装载的步战车或未登机女仆（已为你打开尾门）。"));
            return 0;
        }

        level.playSound(null, plane.getX(), plane.getY(), plane.getZ(),
                SoundEvents.LAVA_EXTINGUISH, SoundSource.NEUTRAL, 1.2f, 0.8f);
        sp.sendSystemMessage(Component.literal(String.format(
                "§a[C-130空投] 装舱完成！系留步战车: §e%d§a 辆（车内女仆 §e%d§a 名），货舱伞兵座女仆: §e%d§a 名。起飞后使用空投按键或输入 §b/autoland airdrop§a 空投！\n%s",
                loadedVehicles, loadedMaidsInCar, loadedTroopMaids, CONTROL_HINT)));
        return 1;
    }

    /** 地面卸载货舱步战车 */
    public static int unloadCargoGround(ServerPlayer sp) {
        VehicleEntity plane = findTargetC130(sp);
        if (plane == null) {
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 附近未找到 C-130 运输机！"));
            return 0;
        }
        return unloadCargoGround(sp, plane);
    }

    private static int unloadCargoGround(ServerPlayer sp, VehicleEntity plane) {
        if(UnitRegistry.busy(plane))return 0;
        if (ACTIVE_DROPS.containsKey(plane.getUUID())) return 0;
        if (!plane.onGround() && !plane.checkObbOnGroundCached()) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 请先将 C-130 降落到地面，再卸载货舱。"));
            return 0;
        }
        CargoHold hold = CARGO_HOLDS.get(plane.getUUID());
        if (hold == null) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 当前 C-130 货舱内没有系留载具。"));
            return 0;
        }
        setC130Hatch(plane, true);
        Entity car = hold.level.getEntity(hold.vehicleUuid);
        if (car != null && car.isAlive()) {
            VehicleEntity cargo = (VehicleEntity) car;
            cargo.setXRot(0.0f);
            cargo.setRoll(0.0f);
            boolean clear = false;
            for (double localZ = -13.5; localZ >= -80; localZ -= 1.0) {
                Vec3 back = planeLocalToWorld(plane, 0.0, 0.3, localZ);
                cargo.setPos(back.x, back.y, back.z);
                if (cargoClearOfPlane(plane, cargo)) {
                    clear = true;
                    break;
                }
            }
            if (!clear) {
                tetherCargo(plane, cargo, 0);
                sp.sendSystemMessage(Component.literal("§c[C-130空投] 未找到无碰撞卸载位置，载具仍在货舱。"));
                return 0;
            }
            CARGO_HOLDS.remove(plane.getUUID());
            releaseCargo(car);
            for (Entity p : car.getPassengers()) {
                unlockMaidAfterLanding(p);
            }
            sp.sendSystemMessage(Component.literal("§a[C-130空投] 已将步战车卸载至尾门后方！"));
            return 1;
        }
        sp.sendSystemMessage(Component.literal("§e[C-130空投] 系留载具尚未加载，暂时无法卸载。"));
        return 0;
    }
    static void cancelManual(ServerLevel level,UUID actor,UUID aircraft){
        for(var seq:List.copyOf(ACTIVE_DROPS.values())){
            if(seq.mission!=null || seq.level!=level || !actor.equals(seq.ownerUuid)
                || aircraft!=null && !aircraft.equals(seq.planeUuid))continue;
            if(level.getEntity(seq.planeUuid) instanceof VehicleEntity plane)cancelDrop(plane);
            else ACTIVE_DROPS.remove(seq.planeUuid);
        }
    }
    static void cancelDrop(VehicleEntity plane){
        if(!isC130Public(plane))return;
        if(ACTIVE_DROPS.remove(plane.getUUID())!=null)syncTetheredCargoNow(plane);
        setC130Hatch(plane,false);
    }

    /** 触发空中开尾门空投（空投快捷键或 /autoland airdrop） */
    public static int triggerAirdrop(ServerPlayer sp) {
        VehicleEntity plane = findTargetC130(sp);
        if (plane == null) {
            sp.sendSystemMessage(Component.literal("§c[C-130空投] 请先驾驶或在 C-130 运输机附近触发空投！"));
            return 0;
        }
        if(UnitRegistry.busy(plane)||plane.getNthEntity(0)!=sp || manifest(plane)==null)return 0;
        UUID planeId = plane.getUUID();
        if (ACTIVE_DROPS.containsKey(planeId)) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 尾门投放序列正在执行中，请稍候..."));
            return 0;
        }

        CargoHold hold = CARGO_HOLDS.get(planeId);
        if (hold != null && hold.level.getEntity(hold.vehicleUuid) == null) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 系留载具所在区块尚未加载。"));
            return 0;
        }
        int troopCount = countDroppablePassengers(plane);
        if (hold == null && troopCount == 0) {
            sp.sendSystemMessage(Component.literal("§e[C-130空投] 货舱空空如也！请先用 §b/autoland loadcargo§e 装入步战车或女仆。"));
            return 0;
        }

        setC130Hatch(plane, true);
        for (Entity passenger : plane.getPassengers()) {
            if (plane.getSeatIndex(passenger) != 0) lockMaidForTransport(passenger);
        }
        if (hold != null) {
            Entity cargo = hold.level.getEntity(hold.vehicleUuid);
            for (Entity passenger : cargo.getPassengers()) lockMaidForTransport(passenger);
        }
        ACTIVE_DROPS.put(planeId, new DropSequence(
                sp.serverLevel(), planeId, sp.getUUID(), hold != null ? hold.vehicleUuid : null));
        ACTIVE_DROPS.get(planeId).approved=manifest(plane);

        sp.serverLevel().playSound(null, plane.getX(), plane.getY(), plane.getZ(),
                SoundEvents.LAVA_EXTINGUISH, SoundSource.NEUTRAL, 1.5f, 0.7f);
        sp.sendSystemMessage(Component.literal(String.format(
                "§b[C-130空投] 绿灯亮起！尾门正在打开，即将空投：%s%s",
                hold != null ? "§e1× 重装步战车 " : "",
                troopCount > 0 ? "§a" + troopCount + "× 伞兵" : "")));
        return 1;
    }

    /** 供无人战略空投飞控调用的公开接口 */
    public static boolean isC130Public(Entity entity) {
        return isTransportC130(entity);
    }

    public static boolean hasPayload(VehicleEntity plane) {
        if (plane == null) return false;
        return CARGO_HOLDS.containsKey(plane.getUUID()) || countDroppablePassengers(plane) > 0;
    }

    public static boolean isDropSequenceActive(VehicleEntity plane) {
        return plane != null && ACTIVE_DROPS.containsKey(plane.getUUID());
    }

    /** 程序化装机：将指定步战车（连同车内真实女仆）系留装入指定 C-130 货舱。 */
    static UUID cargoId(VehicleEntity plane){
        CargoHold h=CARGO_HOLDS.get(plane.getUUID());
        return h==null?null:h.vehicleUuid;
    }
    static boolean tetherVehicleToPlane(VehicleEntity plane,VehicleEntity vehicle,UUID owner) {
        if (plane == null || vehicle == null || !(plane.level() instanceof ServerLevel level)) return false;
        if (!plane.isAlive() || !vehicle.isAlive() || !isTransportC130(plane)) return false;
        if(hasPayload(plane) || isCargoTethered(vehicle) || isChuteActive(vehicle)
                || !UnitRegistry.reserveCargo(owner,plane,vehicle.getUUID()))return false;
        CARGO_HOLDS.put(plane.getUUID(), new CargoHold(level, plane.getUUID(), vehicle.getUUID(), null));
        for (Entity passenger : vehicle.getPassengers()) {
            lockMaidForTransport(passenger);
        }
        tetherCargo(plane, vehicle, 0);
        setC130Hatch(plane, false);
        level.playSound(null, plane.getX(), plane.getY(), plane.getZ(),
                SoundEvents.GENERIC_EXPLODE, SoundSource.NEUTRAL, 1.2f, 0.9f);
        return true;
    }

    /** 快反高空切入瞬移后立即同步货舱内系留步战车与乘客位置，防止脱钩或丢实体。 */
    public static void syncTetheredCargoNow(VehicleEntity plane) {
        if (plane == null || !(plane.level() instanceof ServerLevel level)) return;
        CargoHold hold = CARGO_HOLDS.get(plane.getUUID());
        if (hold == null) return;
        Entity ve = level.getEntity(hold.vehicleUuid);
        if (ve != null && ve.isAlive()) {
            ve.setOnGround(false);
            ve.resetFallDistance();
            tetherCargo(plane, ve, 0);
            for (Entity p : ve.getPassengers()) {
                p.resetFallDistance();
            }
        }
    }

    /** 无人 C-130 抵近空投点时直接触发开尾门空投序列（无需玩家坐在驾驶舱）。 */
    public static boolean triggerAirdropForPlane(VehicleEntity plane, UUID ownerUuid) {
        if (plane == null || !(plane.level() instanceof ServerLevel level)) return false;
        UUID planeId = plane.getUUID();
        var task=AutoLandController.task(plane);
        if(task==null||task.manifest==null||!ownerUuid.equals(task.commanderUuid)||task.returnToBase||task.recallRequested
            || !task.manifest.equals(manifest(plane)) || ACTIVE_DROPS.containsKey(planeId))return false;

        CargoHold hold = CARGO_HOLDS.get(planeId);
        if (hold != null && hold.level.getEntity(hold.vehicleUuid) == null) return false;
        int troopCount = countDroppablePassengers(plane);
        if (hold == null && troopCount == 0) return false;

        setC130Hatch(plane, true);
        for (Entity passenger : plane.getPassengers()) {
            if (plane.getSeatIndex(passenger) != 0) lockMaidForTransport(passenger);
        }
        if (hold != null) {
            Entity cargo = hold.level.getEntity(hold.vehicleUuid);
            if (cargo != null) {
                for (Entity passenger : cargo.getPassengers()) lockMaidForTransport(passenger);
            }
        }
        ACTIVE_DROPS.put(planeId, new DropSequence(
                level, planeId, ownerUuid, hold != null ? hold.vehicleUuid : null));
        ACTIVE_DROPS.get(planeId).approved=task.manifest;
        ACTIVE_DROPS.get(planeId).mission=task.missionId;
        level.playSound(null, plane.getX(), plane.getY(), plane.getZ(),
                SoundEvents.LAVA_EXTINGUISH, SoundSource.NEUTRAL, 1.5f, 0.7f);
        return true;
    }

    private static int countDroppablePassengers(VehicleEntity plane) {
        int c = 0;
        for (Entity p : plane.getPassengers()) {
            int seat = plane.getSeatIndex(p);
            if (seat != 0) c++;
        }
        return c;
    }

    // ==================== 超平坦一键实验指令 ====================

    /**
     * mode: "bradley" | "maids" | "c130"
     */
    public static int testDrop(ServerPlayer sp, String mode) {
        ServerLevel level = sp.serverLevel();
        Vec3 look = sp.getLookAngle();
        Vec3 horiz = new Vec3(look.x, 0, look.z);
        if (horiz.lengthSqr() < 0.01) horiz = new Vec3(0, 0, -1);
        horiz = horiz.normalize();

        if ("bradley".equalsIgnoreCase(mode)) {
            double sx = sp.getX() + horiz.x * 22.0;
            double sz = sp.getZ() + horiz.z * 22.0;
            double sy = sp.getY() + 75.0;
            VehicleEntity bradley = spawnTestBradley(level, sx, sy, sz, sp.getYRot());
            if (bradley == null) {
                sp.sendSystemMessage(Component.literal("§c[空投实验] 未找到实体 superbwarfare:bradley！"));
                return 0;
            }
            bradley.setDeltaMovement(new Vec3(horiz.x * 0.25, -0.15, horiz.z * 0.25));
            startChute(bradley, new ActiveChute(level, bradley.getUUID(), sp.getUUID(), CHUTE_HEAVY_TRIPLE));
            sp.sendSystemMessage(Component.literal("§a[空投实验] 已在前方 75 格高空投放 §eM2 布拉德利§a！抬头看三联主伞开伞！"));
            return 1;
        }

        if ("c130".equalsIgnoreCase(mode)) {
            EntityType<?> c130Type = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation("ashvehicle:c130"));
            if (c130Type == null) {
                sp.sendSystemMessage(Component.literal("§c[空投实验] 未找到实体 ashvehicle:c130！"));
                return 0;
            }
            double px = sp.getX() + horiz.x * 20.0;
            double pz = sp.getZ() + horiz.z * 20.0;
            double py = sp.getY() + 0.5;
            Entity c130 = c130Type.create(level);
            if (c130 != null) {
                c130.getPersistentData().putBoolean(TEST_ENTITY_TAG, true);
                c130.setPos(px, py, pz);
                c130.setYRot(sp.getYRot());
                level.addFreshEntity(c130);
                setC130Hatch(c130, true);
                Vec3 back = getPlaneBackwardDir((VehicleEntity) c130);
                spawnTestBradley(level, px + back.x * 14.0, py, pz + back.z * 14.0, sp.getYRot());
                sp.sendSystemMessage(Component.literal(
                        "§a[空投实验] 已生成 §eC-130 运输机§a + 尾门后方 §eM2 布拉德利§a！\n"
                                + "§7步骤：① 使用装卸货舱按键或输入 §b/autoland loadcargo§7 装车 → ② 上 C-130 起飞到高空 → ③ 使用空投按键或输入 §b/autoland airdrop§7 重装空投！\n"
                                + CONTROL_HINT));
                return 1;
            }
        }

        sp.sendSystemMessage(Component.literal("§e用法: /autoland testdrop <bradley|c130>"));
        return 0;
    }

    /** 清除当前维度中由 /autoland testdrop 生成的测试载具与测试机。 */
    public static int clearTestEntities(ServerPlayer sp) {
        if (sp == null) return 0;
        ServerLevel level = sp.serverLevel();
        int removedVehicles = 0;
        List<Entity> toRemove = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e.getPersistentData().getBoolean(TEST_ENTITY_TAG)) {
                toRemove.add(e);
            }
        }
        for (Entity e : toRemove) {
            if (e instanceof VehicleEntity v) {
                CARGO_HOLDS.remove(v.getUUID());
                ACTIVE_DROPS.remove(v.getUUID());
                ACTIVE_CHUTES.remove(v.getUUID());
                removedVehicles++;
            }
            e.discard();
        }
        sp.sendSystemMessage(Component.literal(String.format(
                "§a[空投清理] 已安全清除测试载具 %d 辆。",
                removedVehicles)));
        return removedVehicles;
    }

    private static VehicleEntity spawnTestBradley(ServerLevel level, double x, double y, double z, float yaw) {
        EntityType<?> bradleyType = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation("superbwarfare:bradley"));
        if (bradleyType == null) return null;
        Entity e = bradleyType.create(level);
        if (!(e instanceof VehicleEntity bradley)) return null;
        bradley.getPersistentData().putBoolean(TEST_ENTITY_TAG, true);
        bradley.setPos(x, y, z);
        bradley.setYRot(yaw);
        level.addFreshEntity(bradley);
        return bradley;
    }

    // ==================== 每 Tick 服务端驱动 ====================

    private static void startChute(Entity entity, ActiveChute chute) {
        entity.setOnGround(false);
        entity.resetFallDistance();
        ACTIVE_CHUTES.put(entity.getUUID(), chute);
        if (chute.chuteType == CHUTE_SINGLE) {
            lockMaidForTransport(entity);
            refreshSlowFalling(entity, 60);
        }
        for (Entity passenger : entity.getPassengers()) {
            lockMaidForTransport(passenger);
            passenger.setOnGround(false);
            passenger.resetFallDistance();
        }
        saveChute(entity, chute);
    }

    private static void refreshSlowFalling(Entity entity, int duration) {
        if (entity instanceof LivingEntity living) {
            living.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, duration, 0, false, false));
        }
    }

    private static void grantLandingProtection(Entity entity) {
        entity.resetFallDistance();
        entity.getPersistentData().putLong(LANDING_PROTECTION_TAG,
                entity.level().getGameTime() + LANDING_PROTECTION_TICKS);
        refreshSlowFalling(entity, LANDING_PROTECTION_TICKS);
    }

    private static boolean hasFallProtection(LivingEntity living) {
        return !living.level().isClientSide && (ACTIVE_CHUTES.containsKey(living.getUUID())
                || PROTECTED_MAIDS.containsKey(living.getUUID())
                || (isMaid(living) && hasTransportLock(living))
                || living.getPersistentData().getLong(LANDING_PROTECTION_TAG) > living.level().getGameTime());
    }

    public static void onLivingFall(LivingFallEvent event) {
        if (hasFallProtection(event.getEntity())) {
            event.getEntity().resetFallDistance();
            event.setCanceled(true);
        }
    }

    // 同时挡住其他模组直接提交的摔落伤害，独立于原版 LivingFallEvent 路径。
    public static void onLivingAttack(LivingAttackEvent event) {
        if (event.getSource().is(DamageTypeTags.IS_FALL) && hasFallProtection(event.getEntity())) {
            event.getEntity().resetFallDistance();
            event.setCanceled(true);
        }
    }

    private static void saveChute(Entity entity, ActiveChute chute) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Type", chute.chuteType);
        tag.putInt("Age", chute.ageTicks);
        if (chute.ownerUuid != null) tag.putUUID("Owner", chute.ownerUuid);
        entity.getPersistentData().put(CHUTE_TAG, tag);
    }

    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        CompoundTag data = entity.getPersistentData();
        if(entity instanceof VehicleEntity && C2WorldState.get(level).detachOnJoin(entity.getUUID())){
            if(data.hasUUID(CARRIER_TAG))releaseCargo(entity);
            data.remove(CARGO_TAG);
        }
        if (entity instanceof CargoTetherState state && data.hasUUID(CARRIER_TAG)) {
            UUID carrierId = data.getUUID(CARRIER_TAG);
            state.sbwautoland$setTether(CargoTetherState.WAITING_FOR_CARRIER, 0);
            CARGO_HOLDS.put(carrierId, new CargoHold(level, carrierId, entity.getUUID(), null));
        } else if (isTransportC130(entity) && data.hasUUID(CARGO_TAG)) {
            CARGO_HOLDS.putIfAbsent(entity.getUUID(), new CargoHold(level, entity.getUUID(), data.getUUID(CARGO_TAG), null));
        }
        if (data.contains(CHUTE_TAG, 10)) {
            CompoundTag tag = data.getCompound(CHUTE_TAG);
            int type = tag.getInt("Type");
            if (type == CHUTE_SINGLE || type == CHUTE_HEAVY_TRIPLE) {
                UUID owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
                ActiveChute chute = new ActiveChute(level, entity.getUUID(), owner, type);
                chute.ageTicks = tag.getInt("Age");
                chute.deployed = chute.ageTicks >= chute.deployTick;
                startChute(entity, chute);
            }
        }
    }

    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        Entity.RemovalReason reason = entity.getRemovalReason();
        if (reason == null || !reason.shouldDestroy()) return; // 普通区块卸载仍保留 NBT。
        UUID id = entity.getUUID();
        CargoHold hold = CARGO_HOLDS.remove(id);
        if (hold != null) {
            Entity cargo = level.getEntity(hold.vehicleUuid);
            if (cargo != null) releaseCargo(cargo);else C2WorldState.get(level).invalidate(hold.vehicleUuid);
        } else if (entity.getPersistentData().hasUUID(CARRIER_TAG)) {
            UUID carrier=entity.getPersistentData().getUUID(CARRIER_TAG);
            CARGO_HOLDS.remove(carrier);
            if(level.getEntity(carrier)==null)C2WorldState.get(level).invalidate(carrier);
            releaseCargo(entity);
        }
        ACTIVE_CHUTES.remove(id);
        PROTECTED_MAIDS.remove(id);
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        tickCargoHolds();
        tickDropSequences();
        tickActiveChutes();
        tickProtectedMaids();

        syncTickCounter++;
        if (syncTickCounter >= 2) {
            syncTickCounter = 0;
            broadcastChuteSync(event);
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        // 系留关系随 Forge 实体 NBT 保存，重进存档时在碰撞 tick 之前恢复。
        CARGO_HOLDS.clear();
        ACTIVE_DROPS.clear();
        ACTIVE_CHUTES.clear();
        PROTECTED_MAIDS.clear();
        INTENTIONAL_DISMOUNTS.clear();
    }

    /** 意外脱离座位后仍保留保护，直至获得单兵伞或确认实际地面支撑。 */
    private static void tickProtectedMaids() {
        for (Entity maid : new ArrayList<>(PROTECTED_MAIDS.values())) {
            if (!maid.isAlive() || !(maid.level() instanceof ServerLevel level)) {
                PROTECTED_MAIDS.remove(maid.getUUID(), maid);
                continue;
            }
            // SBW 的座位列表与原版 vehicle 字段分离，异常换座也可能留下失效的乘车关系。
            if (maid.getVehicle() instanceof VehicleEntity mount && !mount.getPassengers().contains(maid)) {
                if (!intentionalDismount(maid)) continue;
            }
            if (hasTransportLock(maid)) continue;
            if (!maid.isPassenger()) {
                ActiveChute rescue = new ActiveChute(level, maid.getUUID(), null, CHUTE_SINGLE);
                if (!hasTouchdownSupport(rescue, maid)) {
                    Vec3 velocity = maid.getDeltaMovement();
                    maid.setDeltaMovement(new Vec3(velocity.x, Math.max(velocity.y, -0.17), velocity.z));
                    startChute(maid, rescue);
                    continue;
                }
                unlockMaidAfterLanding(maid);
                grantLandingProtection(maid);
            } else {
                unlockMaidAfterLanding(maid);
            }
        }
    }

    private static void tickCargoHolds() {
        Iterator<Map.Entry<UUID, CargoHold>> it = CARGO_HOLDS.entrySet().iterator();
        while (it.hasNext()) {
            CargoHold hold = it.next().getValue();
            Entity pe = hold.level.getEntity(hold.planeUuid);
            Entity ve = hold.level.getEntity(hold.vehicleUuid);
            if (pe == null || ve == null) continue; // 区块暂未加载，保留关系。
            if (!(pe instanceof VehicleEntity plane) || !plane.isAlive() || !ve.isAlive()) {
                if (ve != null) releaseCargo(ve);
                it.remove();
                continue;
            }
            // 如果正在滑出尾门，位置由 DropSequence 接管。
            DropSequence seq = ACTIVE_DROPS.get(hold.planeUuid);
            ve.setOnGround(false);
            ve.resetFallDistance();
            if (seq == null || !seq.vehicleSlideStarted) tetherCargo(plane, ve, 0);
        }
    }

    private static void tickDropSequences() {
        Iterator<Map.Entry<UUID, DropSequence>> it = ACTIVE_DROPS.entrySet().iterator();
        while (it.hasNext()) {
            DropSequence seq = it.next().getValue();
            Entity pe = seq.level.getEntity(seq.planeUuid);
            if (!(pe instanceof VehicleEntity plane) || !plane.isAlive()) {
                it.remove();
                continue;
            }

            var task=AutoLandController.task(plane);
            boolean controlled=seq.mission==null ? plane.getNthEntity(0)!=null && seq.ownerUuid.equals(plane.getNthEntity(0).getUUID())
                : task!=null && seq.mission.equals(task.missionId) && !task.recallRequested && !task.returnToBase
                && (task.phase==AutoLandController.PHASE_AIRDROP_DROP || task.phase==AutoLandController.PHASE_TACTICAL_EXEC)
                && AirdropSortieManager.validPilot(plane);
            if(!controlled || seq.approved==null || !seq.approved.valid(manifest(plane),seq.vehicleReleased,seq.jumped)){
                it.remove();syncTetheredCargoNow(plane);setC130Hatch(plane,false);
                if(task!=null && seq.mission!=null)AutoLandController.beginReturn(task);
                continue;
            }
            if (seq.hatchPaused) continue;
            setC130Hatch(plane, true);
            if (seq.hatchReopenTicks > 0) {
                seq.hatchReopenTicks--;
                continue;
            }
            seq.tick++;

            // 1. 尾门打开 20 tick 后开始滑动推出步战车
            if (seq.cargoVehicleUuid != null && !seq.vehicleReleased && seq.tick >= 20) {
                Entity ve = seq.level.getEntity(seq.cargoVehicleUuid);
                if (ve == null || !ve.isAlive()) {
                    seq.vehicleReleased = true;
                } else {
                    seq.vehicleSlideStarted = true;
                    seq.slideTicks++;
                    float t = seq.slideTicks / 16.0f;
                    tetherCargo(plane, ve, t);
                    Vec3 pos = ve.position();

                    // 滑出尾门时的轨道烟雾
                    if (seq.slideTicks % 2 == 0) {
                        seq.level.sendParticles(ParticleTypes.CLOUD, pos.x, pos.y + 1.0, pos.z,
                                3, 0.4, 0.2, 0.4, 0.02);
                    }

                    if (seq.slideTicks >= 16 && cargoClearOfPlane(plane, (VehicleEntity) ve)) {
                        // 尾部的 OBB 与载具 AABB 完全分离后，才恢复碰撞并进入伞降托管。
                        // 先登记重装伞，随后撤销系留，车内女仆的保护连续生效。
                        startChute(ve, new ActiveChute(seq.level, ve.getUUID(), seq.ownerUuid, CHUTE_HEAVY_TRIPLE));
                        CARGO_HOLDS.remove(seq.planeUuid);
                        releaseCargo(ve);
                        Vec3 back = getPlaneBackwardDir(plane);
                        Vec3 planeVel = plane.getDeltaMovement();
                        ve.setDeltaMovement(new Vec3(
                                planeVel.x * 0.45 + back.x * 0.35,
                                -0.25,
                                planeVel.z * 0.45 + back.z * 0.35));
                        ve.resetFallDistance();
                        seq.level.playSound(null, pos.x, pos.y, pos.z,
                                SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.NEUTRAL, 1.4f, 0.85f);
                        seq.vehicleReleased = true;
                        seq.nextTroopTick = seq.tick + 12;
                    }
                }
            }

            // 2. 步战车滑出后（或无步战车时），依次放出货舱伞兵座上的乘客（保留 0 号驾驶员）
            boolean readyForTroops = (seq.cargoVehicleUuid == null && seq.tick >= 20) || seq.vehicleReleased;
            if (readyForTroops && seq.tick >= seq.nextTroopTick) {
                Entity nextTroop = null;
                for (Entity p : new ArrayList<>(plane.getPassengers())) {
                    if (plane.getSeatIndex(p) != 0 && isMaid(p) && seq.approved.troops.contains(p.getUUID())) {
                        nextTroop = p;
                        break;
                    }
                }
                if (nextTroop != null) {
                    Vec3 exitPos = planeLocalToWorld(plane, 0.0, 1.0, -11.5);
                    lockMaidForTransport(nextTroop);
                    if (!intentionalDismount(nextTroop)) {
                        seq.nextTroopTick = seq.tick + 8;
                        continue;
                    }
                    seq.jumped.add(nextTroop.getUUID());
                    nextTroop.teleportTo(exitPos.x, exitPos.y, exitPos.z);
                    Vec3 back = getPlaneBackwardDir(plane);
                    nextTroop.setDeltaMovement(new Vec3(back.x * 0.3, -0.2, back.z * 0.3));
                    nextTroop.resetFallDistance();
                    startChute(nextTroop, new ActiveChute(seq.level, nextTroop.getUUID(), seq.ownerUuid, CHUTE_SINGLE));
                    seq.level.playSound(null, exitPos.x, exitPos.y, exitPos.z,
                            SoundEvents.ENDER_DRAGON_DEATH, SoundSource.NEUTRAL, 1.0f, 1.1f);
                    seq.nextTroopTick = seq.tick + 8;
                } else {
                    if (seq.closeHatchTick < 0) {
                        seq.closeHatchTick = seq.tick + 50;
                    }
                }
            }

            if (seq.closeHatchTick > 0 && seq.tick >= seq.closeHatchTick) {
                setC130Hatch(plane, false);
                it.remove();
            }
        }
    }

    private static void tickActiveChutes() {
        Iterator<Map.Entry<UUID, ActiveChute>> it = ACTIVE_CHUTES.entrySet().iterator();
        while (it.hasNext()) {
            ActiveChute chute = it.next().getValue();
            Entity e = chute.level.getEntity(chute.entityUuid);
            if (e == null || !e.isAlive()) {
                it.remove();
                continue;
            }

            chute.ageTicks++;
            e.resetFallDistance(); // 始终清除摔落伤害
            if (chute.chuteType == CHUTE_SINGLE && chute.ageTicks % 10 == 0) {
                refreshSlowFalling(e, 60);
            }
            for (Entity passenger : e.getPassengers()) {
                lockMaidForTransport(passenger);
                passenger.resetFallDistance();
            }

            // 开伞前拉出牵引伞白烟
            if (!chute.deployed && chute.ageTicks < chute.deployTick) {
                if (chute.ageTicks % 2 == 0) {
                    chute.level.sendParticles(ParticleTypes.CLOUD, e.getX(), e.getY() + 2.5, e.getZ(),
                            2, 0.25, 0.2, 0.25, 0.01);
                }
            }

            // 开伞瞬间
            if (!chute.deployed && chute.ageTicks >= chute.deployTick) {
                chute.deployed = true;
                chute.level.playSound(null, e.getX(), e.getY() + 4.0, e.getZ(),
                        SoundEvents.ENDER_DRAGON_DEATH, SoundSource.NEUTRAL,
                        chute.chuteType == CHUTE_HEAVY_TRIPLE ? 2.0f : 1.1f, 0.75f);
                chute.level.sendParticles(ParticleTypes.CLOUD, e.getX(), e.getY() + 5.0, e.getZ(),
                        12, 1.5, 0.6, 1.5, 0.04);
            }

            // 伞降稳速控制
            if (chute.deployed) {
                Vec3 v = e.getDeltaMovement();
                double targetVy = (chute.chuteType == CHUTE_HEAVY_TRIPLE) ? -0.22 : -0.17;
                double newVy = Math.max(v.y, targetVy);
                // 防止重型载具重力覆盖：直接温柔拉向 targetVy
                if (chute.chuteType == CHUTE_HEAVY_TRIPLE) {
                    newVy = Mth.lerp(0.35, v.y, targetVy);
                    if (newVy < targetVy) newVy = targetVy;
                }
                e.setDeltaMovement(new Vec3(v.x * 0.93, newVy, v.z * 0.93));
                e.hurtMarked = true;
            }

            // onGround / isInWater 可能来自前一帧或 SBW 的 OBB 缓存，必须验证当前真实接触面。
            boolean supported = hasTouchdownSupport(chute, e);
            if (!supported) e.setOnGround(false);
            boolean touchedDown = chute.ageTicks >= 18 && supported && e.getDeltaMovement().y <= 0.03;

            if (touchedDown) {
                onChuteTouchdown(chute, e);
                e.getPersistentData().remove(CHUTE_TAG);
                it.remove();
            } else {
                saveChute(e, chute);
            }
        }
    }

    private static AABB landingBounds(Entity entity) {
        if (entity instanceof VehicleEntity vehicle) {
            vehicle.updateOBB();
            OBB collision = vehicle.getCollisionOBB();
            if (collision != null) return OBB.getWorldAABB(collision);
        }
        return entity.getBoundingBox();
    }

    private static boolean hasTouchdownSupport(ActiveChute chute, Entity entity) {
        AABB box = landingBounds(entity);
        // 单兵需接近脚底接触；重装 OBB 容许少量履带、坡地和物理误差。
        double depth = chute.chuteType == CHUTE_HEAVY_TRIPLE ? 0.45 : 0.025;
        double above = chute.chuteType == CHUTE_HEAVY_TRIPLE ? 0.25 : 0.025;
        AABB probe = new AABB(box.minX, box.minY - depth, box.minZ,
                box.maxX, box.minY + above, box.maxZ);
        if (Double.isFinite(AirdropLanding.highestSupport(probe, chute.level.getBlockCollisions(entity, probe)))) return true;

        // 检查水体的实际液面高度，包括脚底已经少量没入水中的情况。
        for (int x = Mth.floor(probe.minX); x <= Mth.floor(probe.maxX); x++) {
            for (int z = Mth.floor(probe.minZ); z <= Mth.floor(probe.maxZ); z++) {
                for (int y = Mth.floor(probe.minY); y <= Mth.floor(probe.maxY); y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    FluidState fluid = chute.level.getFluidState(pos);
                    if (fluid.is(FluidTags.WATER)
                            && AirdropLanding.touchesWater(probe, x, y, z, fluid.getHeight(chute.level, pos))) return true;
                }
            }
        }
        return false;
    }

    private static Vec3 findInfantryLanding(ServerLevel level, Entity infantry, double x, double z, double groundY) {
        // 以步战车接触地面高度为基准，避开树冠、洞顶及深沟等远离车身的高度面。
        double half = infantry.getBbWidth() * 0.5;
        double foot = Math.min(half, 0.20);
        AABB probe = new AABB(x - foot, groundY - 1.5, z - foot,
                x + foot, groundY + 1.5, z + foot);
        double y = AirdropLanding.highestSupport(probe, level.getBlockCollisions(infantry, probe));
        if (!Double.isFinite(y)) return null;
        AABB body = new AABB(x - half, y + 0.001, z - half,
                x + half, y + infantry.getBbHeight(), z + half);
        if (!level.noCollision(infantry, body)) return null;
        return new Vec3(x, y, z);
    }

    /** Find a separate supported and collision-free exit before releasing a ground crew member. */
    public static boolean dismountCrewSafely(VehicleEntity vehicle, Entity maid, int index) {
        if (!(vehicle.level() instanceof ServerLevel level) || maid.getVehicle() != vehicle) return false;
        Vec3 back = getPlaneBackwardDir(vehicle);
        Vec3 right = new Vec3(-back.z, 0, back.x);
        AABB bounds = landingBounds(vehicle);
        double radius = Math.max(4.8, Math.max(bounds.getXsize(), bounds.getZsize()) * 0.5 + 1.0);
        for (int attempt = 0; attempt < 16; attempt++) {
            double angle = Math.toRadians(25 * (index % 3 - 1) + (attempt % 8) * 45);
            double distance = radius + (attempt / 8) * 1.5;
            double x = vehicle.getX() + distance * (Math.cos(angle) * back.x + Math.sin(angle) * right.x);
            double z = vehicle.getZ() + distance * (Math.cos(angle) * back.z + Math.sin(angle) * right.z);
            Vec3 exit = findInfantryLanding(level, maid, x, z, bounds.minY);
            if (exit == null) continue;
            BlockPos feet = new BlockPos(Mth.floor(exit.x), Mth.floor(exit.y + 0.1), Mth.floor(exit.z));
            if (!level.getFluidState(feet).isEmpty()) continue;
            if (!intentionalDismount(maid)) return false;
            unlockMaidAfterLanding(maid);
            grantLandingProtection(maid);
            maid.teleportTo(exit.x, exit.y, exit.z);
            maid.resetFallDistance();
            maid.setDeltaMovement(Vec3.ZERO);
            return true;
        }
        return false;
    }

    private static void onChuteTouchdown(ActiveChute chute, Entity e) {
        e.resetFallDistance();
        e.setNoGravity(false);
        e.setDeltaMovement(Vec3.ZERO);

        // 落地烟尘粒子与音效
        chute.level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, e.getX(), e.getY() + 0.4, e.getZ(),
                chute.chuteType == CHUTE_HEAVY_TRIPLE ? 28 : 10,
                chute.chuteType == CHUTE_HEAVY_TRIPLE ? 2.2 : 0.7,
                0.3,
                chute.chuteType == CHUTE_HEAVY_TRIPLE ? 2.2 : 0.7,
                0.05);
        chute.level.playSound(null, e.getX(), e.getY(), e.getZ(),
                chute.chuteType == CHUTE_HEAVY_TRIPLE ? SoundEvents.LAVA_EXTINGUISH : SoundEvents.PLAYER_ATTACK_SWEEP,
                SoundSource.NEUTRAL, 1.3f, 0.8f);

        if (e instanceof VehicleEntity vehicle) {
            if (chute.ownerUuid != null) {
                ServerPlayer owner = chute.level.getServer().getPlayerList().getPlayer(chute.ownerUuid);
                if (owner != null) {
                    owner.sendSystemMessage(Component.literal("§a[重装空投] 载具已安全着陆！"));
                }
            }
        } else {
            grantLandingProtection(e);
        }
    }

    private static void broadcastChuteSync(TickEvent.ServerTickEvent event) {
        if (ACTIVE_CHUTES.isEmpty()) {
            if (!lastSyncEmpty) {
                lastSyncEmpty = true;
                NetworkHandler.broadcastChutes(List.of());
            }
            return;
        }
        lastSyncEmpty = false;
        List<NetworkHandler.ChuteEntry> entries = new ArrayList<>(ACTIVE_CHUTES.size());
        for (ActiveChute c : ACTIVE_CHUTES.values()) {
            float openProg = c.openProgress();
            if (openProg <= 0.0f) continue;
            Entity e = c.level.getEntity(c.entityUuid);
            if (e == null || !e.isAlive()) continue;
            entries.add(new NetworkHandler.ChuteEntry(e.getId(), c.chuteType, openProg));
        }
        NetworkHandler.broadcastChutes(entries);
    }
}
