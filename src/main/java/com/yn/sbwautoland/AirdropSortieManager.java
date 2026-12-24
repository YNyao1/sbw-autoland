package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 无人 C-130 战略空投出动管理器（与 CasMissionManager 并行，零冲突）：
 * - 支持任意已配置机场自动滑跑起飞、自主返航降落入库；
 * - QRF 快反排与常规排均全程实体飞行；
 * - 支持 Regular 常规模式（全程真实飞行 + 3x3 滚动区块强载）；
 * - 抵近 160m 自动开尾门、提前量触发空投、释放完毕关尾门返航。
 */
public final class AirdropSortieManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("sbw_autoland");
    private static final AtomicInteger PILOT_SEQ = new AtomicInteger(1);

    private static final double CRUISE_SPEED = 1.55;
    private static final double DROP_SPEED = 1.45;
    private static final double PRE_OPEN_DIST = 165.0;
    private static final double DROP_LEAD_DIST = 52.0;

    private static final Map<Integer, SortieSession> ACTIVE_SORTIES = new HashMap<>();
    private static final List<PendingCall> PENDING = new ArrayList<>();


    private record PendingCall(UUID commander, ServerLevel level, Vec3 target, boolean autoY,
                               boolean qrf, int airportIndex, long dueTick, UUID chunks) {}

    private static final class SortieSession {
        final MissionPilotFakePlayer fakePlayer;
        final UUID commanderUuid;
        final ServerLevel level;
        final UUID airportChunks;
        final UUID targetChunks;
        UUID rollingChunks;
        int lastChunkX = Integer.MIN_VALUE;
        int lastChunkZ = Integer.MIN_VALUE;
        int missingTicks = 0;

        SortieSession(MissionPilotFakePlayer pilot, UUID commanderUuid, ServerLevel level,
                      UUID airportChunks, UUID targetChunks) {
            this.fakePlayer = pilot;
            this.commanderUuid = commanderUuid;
            this.level = level;
            this.airportChunks = airportChunks;
            this.targetChunks = targetChunks;
        }
    }

    private AirdropSortieManager() {}

    public static int defaultAirbaseIndex() {
        return defaultAirbaseIndex(0.0, 0.0);
    }

    /** Pick the nearest configured airport (with hangars) to the given position. */
    public static int defaultAirbaseIndex(double x, double z) {
        List<AirportConfig.Airport> all = AirportConfig.getAirports();
        int best = -1;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < all.size(); i++) {
            AirportConfig.Airport ap = all.get(i);
            if (ap == null || ap.hangars == null || ap.hangars.isEmpty()) continue;
            double d = Math.hypot(ap.touchdownX - x, ap.touchdownZ - z);
            if (d < bestDist) { bestDist = d; best = i; }
        }
        if (best < 0 && !all.isEmpty()) best = 0;
        return best;
    }

    private static int findAirportFor(ServerLevel level, VehicleEntity plane) {
        List<AirportConfig.Airport> all = AirportConfig.getAirports();
        for (int i = 0; i < all.size(); i++) {
            AirportConfig.Airport ap = all.get(i);
            if (CasMissionManager.parkedHangar(ap, plane) != null) return i;
        }
        return defaultAirbaseIndex(plane.m_20185_(), plane.m_20189_());
    }

    public static boolean isSortieActive(int vehicleId) {
        return ACTIVE_SORTIES.containsKey(vehicleId);
    }

    public static int activeCount() {
        return ACTIVE_SORTIES.size();
    }

    public static ServerPlayer getCommander(int vehicleId) {
        SortieSession s = ACTIVE_SORTIES.get(vehicleId);
        return s == null ? null : s.level.m_7654_().m_6846_().m_11259_(s.commanderUuid);
    }

    public static int requestAirdrop(ServerPlayer commander, double x, double y, double z,
                                     boolean autoY, boolean qrf, int airportIndex) {
        if (commander == null || !(commander.m_9236_() instanceof ServerLevel level)) return 0;
        if (ACTIVE_SORTIES.size() + CasMissionManager.activeCount() >= SbwAutoLandConfig.maxActiveSorties()) {
            msg(commander, "§c[C-130空投] 已达到最大同时出击数上限 (" + SbwAutoLandConfig.maxActiveSorties() + ")。");
            return 0;
        }
        if (!Double.isFinite(x+y+z) || Math.abs(x)>29999000 || Math.abs(z)>29999000 || Math.hypot(x-commander.m_20185_(),z-commander.m_20189_())>65536) {
            msg(commander, "§c[C-130空投] 目标坐标无效。");
            return 0;
        }
        AirportConfig.Airport ap = AirportConfig.getAirport(airportIndex);
        if (ap == null) {
            msg(commander, "§c[C-130空投] 未找到机场配置。");
            return 0;
        }
        UUID chunks = ChunkForceLoadManager.airport(level,ap,ChunkForceLoadManager.key(x,z));
        if(chunks==null){msg(commander,"§c区块预算不足");return 0;}
        PENDING.add(new PendingCall(
                commander.m_20148_(), level, new Vec3(x, y, z), autoY, qrf,
                airportIndex, level.m_46467_() + 10, chunks));
        msg(commander, String.format("§b[C-130%s] 已收到落点 (%.0f, %.0f)，正在唤醒 %s 运输机...",
                qrf ? "快反空投" : "常规空投", x, z, ap.name));
        return 1;
    }

    private static void dispatch(PendingCall req, ServerPlayer commander) {
        ServerLevel level = req.level();
        AirportConfig.Airport ap = AirportConfig.getAirport(req.airportIndex());
        if (ap == null) return;

        List<VehicleEntity> candidates = new ArrayList<>();
        for (VehicleEntity v : CasMissionManager.airportVehicles(level, ap)) {
            if (!isReadyC130(v) || !AirdropManager.hasPayload(v)) continue;
            candidates.add(v);
        }
        if (candidates.isEmpty()) {
            msg(commander, "§e[C-130空投] " + ap.name + " 当前没有空闲待命的 C-130 运输机！请先停放一架 ashvehicle:c130 并装好步战车。");
            return;
        }
        // 优先选择已经装载步战车/女仆的 C-130；其次优先停在东侧重型停机位/机库的 C-130
        candidates.sort(Comparator
                .comparingInt((VehicleEntity v) -> AirdropManager.hasPayload(v) ? 0 : 1)
                .thenComparingDouble(v -> Math.hypot(v.m_20185_() - ap.touchdownX,
                        v.m_20189_() - ap.touchdownZ)));

        VehicleEntity plane = candidates.get(0);
        AirportConfig.Airport.Hangar home = findHomeStand(ap, plane);
        Vec3 target = resolveTarget(level, req.target(), req.autoY());

        if(target==null)return;
        launch(commander, level, plane, ap, home, target, req.qrf());
    }

    /** 检查任意已配置机场是否存在已手动装车/装伞兵且空闲待命的 C-130。 */
    public static boolean hasAnyLoadedC130(ServerLevel level) {
        if (level == null) return false;
        for (AirportConfig.Airport ap : AirportConfig.getAirports()) {
            for (VehicleEntity v : CasMissionManager.airportVehicles(level, ap)) {
                if (isReadyC130(v) && AirdropManager.hasPayload(v)) return true;
            }
        }
        return false;
    }

    /** 由 AirborneDispatchManager 在步战车自动装上 C-130 后直接放飞该架飞机。 */
    public static boolean launchPreparedPlane(ServerPlayer commander, ServerLevel level, VehicleEntity plane,
                                              Vec3 target, boolean qrf) {
        return launchPreparedPlane(commander == null ? null : commander.m_20148_(), commander, level, plane, target, qrf);
    }

    public static boolean launchPreparedPlane(UUID commanderUuid, ServerPlayer commander, ServerLevel level,
                                              VehicleEntity plane, Vec3 target, boolean qrf) {
        if (level == null || plane == null || !plane.m_6084_()) return false;
        AirportConfig.Airport ap = AirportConfig.getAirport(findAirportFor(level, plane));
        if (ap == null) return false;
        AirportConfig.Airport.Hangar home = findHomeStand(ap, plane);
        return launch(commanderUuid, commander, level, plane, ap, home, target, qrf,null);
    }

    static boolean validPilot(VehicleEntity v){
        var s=ACTIVE_SORTIES.get(v.m_19879_());
        return s!=null && s.level==v.m_9236_() && s.fakePlayer.m_6084_() && !s.fakePlayer.m_213877_()
            && v.getNthEntity(0)==s.fakePlayer && s.fakePlayer.m_20202_()==v && AutoLandController.task(v)!=null;
    }
    static boolean isReadyC130(VehicleEntity v) {return available(v,false);}
    private static boolean available(VehicleEntity v,boolean prepared) {
        if (v == null || !v.m_6084_() || v.isWreck() || !AirdropManager.isC130Public(v)) return false;
        if (!prepared && UnitRegistry.busy(v) || AutoLandController.hasActiveTask(v.m_19879_()) || ACTIVE_SORTIES.containsKey(v.m_19879_())
                || CasMissionManager.isUnmannedCas(v.m_19879_())) return false;
        // 驾驶位 (seat 0) 必须空闲；允许后舱坐着伞兵女仆或货舱系留步战车！
        if (v.getNthEntity(0) != null || AirdropManager.manifest(v)==null || AirdropManager.isDropSequenceActive(v)) return false;
        Vec3 vel = v.m_20184_();
        return Math.hypot(vel.f_82479_, vel.f_82481_) < 0.2 && Math.abs(vel.f_82480_) < 0.2;
    }

    private static AirportConfig.Airport.Hangar findHomeStand(AirportConfig.Airport ap, VehicleEntity plane) {
        AirportConfig.Airport.Hangar parked = CasMissionManager.parkedHangar(ap, plane);
        if (parked != null) return parked;
        if (ap.hangars == null || ap.hangars.isEmpty()) return null;
        return ap.hangars.stream()
                .filter(h -> "heavy".equals(h.size))
                .min(Comparator.comparingDouble(h -> Math.hypot(plane.m_20185_() - h.parkX, plane.m_20189_() - h.parkZ)))
                .orElse(ap.hangars.get(0));
    }

    static boolean launch(ServerPlayer commander, ServerLevel level, VehicleEntity plane,
                                  AirportConfig.Airport ap, AirportConfig.Airport.Hangar home,
                                  Vec3 target, boolean qrf) {
        return launch(commander == null ? null : commander.m_20148_(), commander, level, plane, ap, home, target, qrf,null);
    }

    static boolean launch(UUID commanderUuid, ServerPlayer commander, ServerLevel level, VehicleEntity plane,
                                  AirportConfig.Airport ap, AirportConfig.Airport.Hangar home,
                                  Vec3 target, boolean qrf,UUID job) {
        if(!available(plane,job!=null)||commanderUuid==null||target==null)return false;
        var manifest=AirdropManager.manifest(plane);
        if(manifest==null || manifest.empty() || plane.hasEnergyStorage() && plane.getEnergy()<=plane.getMaxEnergy()/10)return false;
        
        String pilotName = "Airdrop_Pilot_" + PILOT_SEQ.getAndIncrement();
        MissionPilotFakePlayer pilot = null;
        UUID airportChunks=null,targetChunks=null;
        boolean committed=false, reserved=false;
        try {
            reserved=job==null?UnitRegistry.reserveFlight(plane,ap,home):UnitRegistry.transfer(level,job,plane,ap,home);
            if(!reserved)return false;
            airportChunks = ChunkForceLoadManager.around(level,"home/"+plane.m_20148_(),
                home==null?ap.touchdownX:home.parkX,home==null?ap.touchdownZ:home.parkZ,0);
            targetChunks = acquireRadius(level, target.f_82479_, target.f_82481_, 1);
            if(airportChunks==null || targetChunks==null) throw new IllegalStateException("区块预算不足");
            AirdropManager.setC130Hatch(plane, false);
            plane.getPersistentData().m_128379_(PROTECTION,plane.m_20147_());
            plane.m_20331_(true); // 无人空投出动期间免疫滑行/起飞/快反转场刮碰自爆
            plane.m_183634_();
            pilot = MissionPilotFakePlayer.createFake(pilotName, level.m_7654_(),
                    new Vec3(plane.m_20185_(), plane.m_20186_() + 1.0, plane.m_20189_()),
                    plane.m_146908_(), 0, level.m_46472_(), GameType.CREATIVE, false);
            if (pilot == null || !pilot.m_7998_(plane, true)) {
                throw new IllegalStateException("C-130 驾驶舱登机失败");
            }
            UUID ownerId = commanderUuid != null ? commanderUuid : pilot.m_20148_();
            SortieSession session = new SortieSession(pilot, ownerId, level, airportChunks, targetChunks);
            ACTIVE_SORTIES.put(plane.m_19879_(), session);
            updateRollingChunks(session, plane);

            AutoLandController.startAirdropSortie(plane, ownerId, ap, home, target, qrf);
            var task=AutoLandController.task(plane);
            task.manifest=manifest;
            task.packageId=job==null?task.missionId:job;
            if(task.formationId==null)task.formationId=task.packageId;
            msg(commander, String.format("§a[C-130%s] ✈ 已启动！停机位 %s → 北跑道 RW-N 滑跑起飞 → 目标 (%.0f, %.0f, %.0f)",
                    qrf ? "快反空投" : "常规空投",
                    home == null ? "停机坪" : home.id,
                    target.f_82479_, target.f_82480_, target.f_82481_));
            committed=true;
            return true;
        } catch (Throwable t) {
            LOGGER.error("[AirdropSortie] Launch failed", t);
            if (ACTIVE_SORTIES.containsKey(plane.m_19879_())) {
                AutoLandController.stop(plane, null, true);
                cleanupPilot(plane.m_19879_(), "Airdrop launch failed");
            } else {
                if (pilot != null) pilot.kill(Component.m_237113_("Airdrop launch failed"));
            }
            msg(commander, "§c[C-130空投] 出动失败：" + t.getMessage());
            return false;
        } finally {
            if(reserved && !committed){
                finishProtection(plane);
                UnitRegistry.release(level,plane.m_20148_());
                release(level,airportChunks);release(level,targetChunks);
            }
        }
    }

    /** 由 AutoLandController 在 PHASE_AIRDROP_ENROUTE / DROP / EGRESS 每 tick 驱动。 */
    static void tickFlight(VehicleEntity plane, AutoLandController.Task task) {
        plane.setGearUp(true);
        plane.m_20331_(true);
        plane.m_183634_();
        task.stageTicks++;
        SortieSession session = ACTIVE_SORTIES.get(plane.m_19879_());
        if(!validPilot(plane) || task.phase==AutoLandController.PHASE_AIRDROP_ENROUTE &&
            (task.manifest==null || !task.manifest.equals(AirdropManager.manifest(plane)))){
            AutoLandController.beginReturn(task);return;
        }

        Vec3 target = task.strikeTarget;
        if (target == null) {
            AutoLandController.beginReturn(task);
            return;
        }

        double dropAlt = Math.max(175.0, target.f_82480_ + 95.0);
        if (task.attackDirection == null) {
            Vec3 fromPlane = new Vec3(target.f_82479_ - plane.m_20185_(), 0, target.f_82481_ - plane.m_20189_());
            task.attackDirection = fromPlane.m_82556_() > 1.0 ? fromPlane.m_82541_() : new Vec3(1, 0, 0);
        }

        double dx = target.f_82479_ - plane.m_20185_();
        double dz = target.f_82481_ - plane.m_20189_();
        double horizDist = Math.hypot(dx, dz);

        if (task.phase == AutoLandController.PHASE_AIRDROP_ENROUTE) {
            // 飞越目标点正上方（瞄准目标点前方 60 格防止绕圈）
            Vec3 aimPoint = new Vec3(
                    target.f_82479_ + task.attackDirection.f_82479_ * 60.0,
                    dropAlt,
                    target.f_82481_ + task.attackDirection.f_82481_ * 60.0);
            CasFlightDirector.fly(plane, task, aimPoint, CRUISE_SPEED, 14);

            // 距目标 165 格提前开尾门
            if (horizDist <= PRE_OPEN_DIST) {
                AirdropManager.setC130Hatch(plane, true);
            }

            // 距目标 <= 52 格（或已飞过目标点）时触发空投
            double along = (plane.m_20185_() - target.f_82479_) * task.attackDirection.f_82479_
                    + (plane.m_20189_() - target.f_82481_) * task.attackDirection.f_82481_;
            if (horizDist <= DROP_LEAD_DIST || (horizDist <= 120.0 && along >= -DROP_LEAD_DIST)) {
                boolean started = AirdropManager.triggerAirdropForPlane(plane, task.commanderUuid);
                task.airdropDropTriggered = started;
                task.phase = AutoLandController.PHASE_AIRDROP_DROP;
                task.stageTicks = 0;
                report(plane, started
                        ? "§a[C-130空投] 🟢 绿灯亮起！尾门全开，正在投放重装步战车与空降女仆！"
                        : "§e[C-130空投] 已飞越目标点（货舱为空），准备关尾门返航。");
            }
            return;
        }

        if (task.phase == AutoLandController.PHASE_AIRDROP_DROP) {
            // 投放期间保持平飞直航，确保步战车顺畅滑出尾门
            Vec3 ahead = new Vec3(
                    plane.m_20185_() + task.attackDirection.f_82479_ * 120.0,
                    dropAlt,
                    plane.m_20189_() + task.attackDirection.f_82481_ * 120.0);
            CasFlightDirector.fly(plane, task, ahead, DROP_SPEED, 10);

            boolean stillDropping = AirdropManager.isDropSequenceActive(plane);
            if ((!stillDropping && task.stageTicks >= 35) || task.stageTicks >= 160) {
                AirdropManager.cancelDrop(plane);
                AirdropManager.setC130Hatch(plane, false);
                task.phase = AutoLandController.PHASE_AIRDROP_EGRESS;
                task.stageTicks = 0;
                report(plane, "§b[C-130空投] 空投完毕，尾门已关闭，正在脱离并自主返航 " + task.airport.name + "！");
            }
            return;
        }

        if (task.phase == AutoLandController.PHASE_AIRDROP_EGRESS) {
            Vec3 ahead = new Vec3(
                    plane.m_20185_() + task.attackDirection.f_82479_ * 160.0,
                    dropAlt + 15.0,
                    plane.m_20189_() + task.attackDirection.f_82481_ * 160.0);
            CasFlightDirector.fly(plane, task, ahead, CRUISE_SPEED, 12);

            if (task.stageTicks >= 55) {
                AutoLandController.beginReturn(task);
            }
        }
    }

    private static final String PROTECTION="sbw_autoland:c130_previous_invulnerable";
    static void finishProtection(VehicleEntity plane){
        var nbt=plane.getPersistentData();
        if(nbt.m_128441_(PROTECTION)){
            plane.m_20331_(nbt.m_128471_(PROTECTION));
            nbt.m_128473_(PROTECTION);
        }
    }
    public static void cleanupPilot(int vehicleId, String reason) {
        SortieSession session = ACTIVE_SORTIES.remove(vehicleId);
        if (session == null) return;
        try {
            if (session.level.m_6815_(vehicleId) instanceof VehicleEntity plane) {
                finishProtection(plane);
            }
            session.fakePlayer.m_8127_();
            session.fakePlayer.kill(Component.m_237113_(reason));
        } catch (Throwable t) {
            LOGGER.warn("[AirdropSortie] Error disconnecting fake pilot", t);
        } finally {
            release(session.level, session.airportChunks);
            release(session.level, session.targetChunks);
            release(session.level, session.rollingChunks);
        }
    }

    public static int abortAll(ServerPlayer requester) {
        return abort(requester,null,null,null);
    }
    static int abort(ServerPlayer p,UUID group,UUID pack,UUID aircraft){
        if(p==null)return 0;
        var l=p.m_284548_();UUID owner=p.m_20148_();
        if(group==null && pack==null)AirdropManager.cancelManual(l,owner,aircraft);
        Set<UUID> selected=new java.util.HashSet<>();
        for(var entry:List.copyOf(ACTIVE_SORTIES.entrySet())){
            var s=entry.getValue();
            if(s.level!=l || !owner.equals(s.commanderUuid) || !(l.m_6815_(entry.getKey()) instanceof VehicleEntity plane))continue;
            var t=AutoLandController.task(plane);
            if(t!=null && C2Policy.matches(owner,t.commanderUuid,t.formationId,t.packageId,t.aircraftId,group,pack,aircraft)){
                selected.add(t.aircraftId);
                AirdropManager.cancelDrop(plane);
            }
        }
        if(group==null && pack==null && aircraft==null)PENDING.removeIf(r->{
            if(r.level()!=l || !owner.equals(r.commander()))return false;
            release(l,r.chunks());return true;
        });
        int n=AutoLandController.route(l,owner,null,selected,null,false);
        msg(p,"已取消投放并召回 "+n+" 架运输机");
        return n;
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        for (PendingCall req : new ArrayList<>(PENDING)) {
            if (req.level().m_46467_() < req.dueTick()) continue;
            if(!ChunkForceLoadManager.ready(req.level(),req.chunks()) && req.level().m_46467_()<req.dueTick()+70)continue;
            PENDING.remove(req);
            try {
                ServerPlayer cmd = req.level().m_7654_().m_6846_().m_11259_(req.commander());
                if (cmd != null && cmd.m_9236_() == req.level()) dispatch(req, cmd);
            } finally {
                release(req.level(), req.chunks());
            }
        }

        for (Map.Entry<Integer, SortieSession> entry : new ArrayList<>(ACTIVE_SORTIES.entrySet())) {
            int vid = entry.getKey();
            SortieSession s = entry.getValue();
            if (!(s.level.m_6815_(vid) instanceof VehicleEntity plane) || !plane.m_6084_() || plane.isWreck() || !validPilot(plane)) {
                if(s.level.m_6815_(vid) instanceof VehicleEntity lost)AirdropManager.cancelDrop(lost);
                AutoLandController.forgetTask(vid);
                cleanupPilot(vid, "C-130 session invalid");
                continue;
            }
            ChunkForceLoadManager.renew(s.level,s.airportChunks,s.targetChunks,s.rollingChunks);
            s.missingTicks = 0;
            plane.m_20331_(true);
            plane.m_183634_();
            updateRollingChunks(s, plane);
            if (!AutoLandController.hasActiveTask(vid)) {
                cleanupPilot(vid, "Airdrop task ended");
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        for (Integer vid : new ArrayList<>(ACTIVE_SORTIES.keySet())) {
            cleanupPilot(vid, "Server stopping");
        }
        for (PendingCall req : PENDING) release(req.level(), req.chunks());
        PENDING.clear();
    }

    private static void updateRollingChunks(SortieSession s, VehicleEntity plane) {
        int cx = (int) Math.floor(plane.m_20185_()) >> 4;
        int cz = (int) Math.floor(plane.m_20189_()) >> 4;
        if (cx == s.lastChunkX && cz == s.lastChunkZ) return;
        UUID next = acquireRadius(s.level, plane.m_20185_(), plane.m_20189_(), 1);
        if(next==null)return;
        release(s.level,s.rollingChunks);
        s.rollingChunks = next;
        s.lastChunkX = cx;
        s.lastChunkZ = cz;
    }

    private static Vec3 resolveTarget(ServerLevel level, Vec3 target, boolean autoY) {
        if (!autoY) return target;
        int bx = (int) Math.floor(target.f_82479_), bz = (int) Math.floor(target.f_82481_);
        if(!ChunkForceLoadManager.loaded(level,bx,bz))return null;
        int y = level.m_6924_(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        return new Vec3(target.f_82479_, y > level.m_141937_() ? y : Math.max(64, target.f_82480_), target.f_82481_);
    }

    private static UUID acquireAirport(ServerLevel level, AirportConfig.Airport ap){
        return ChunkForceLoadManager.airport(level,ap);
    }
    private static UUID acquireRadius(ServerLevel level,double x,double z,int radius){
        return ChunkForceLoadManager.around(level,"transport",x,z,radius);
    }
    private static void release(ServerLevel level,UUID ticket){ChunkForceLoadManager.release(level,ticket);}
    private static void report(VehicleEntity plane, String text) {
        ServerPlayer cmd = getCommander(plane.m_19879_());
        if (cmd != null) msg(cmd, text);
    }

    private static void msg(ServerPlayer player, String text) {
        if (player != null) player.m_213846_(Component.m_237113_(text));
    }
}
