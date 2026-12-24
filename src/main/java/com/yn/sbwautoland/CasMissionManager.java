package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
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

public class CasMissionManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("sbw_autoland");
    private static final AtomicInteger PILOT_SEQ = new AtomicInteger(1);
    public static final int STRIKE_PRECISION = AircraftCatalog.AUTO; // legacy callers use type-specific default
    public static final int STRIKE_HEAVY = AircraftCatalog.HEAVY;
    public static final int STRIKE_CARPET = AircraftCatalog.CARPET;

    private static final Map<Integer, PilotSession> ACTIVE_PILOTS = new HashMap<>();
    private static final List<PendingStrike> PENDING = new ArrayList<>();

    public static final int FORMATION_NONE = 0;
    public static final int FORMATION_ORBIT = 1;
    public static final int FORMATION_BOMBER = 2;

    private record PendingStrike(UUID commander, ServerLevel level, Vec3 target, boolean autoY,
                                 int mode, int airport, int hangar, int formationType, long due,
                                 UUID chunks) {}

    private static class PilotSession {
        final MissionPilotFakePlayer fakePlayer;
        final UUID commanderUuid;
        final ServerLevel level;
        final UUID airportChunks;
        UUID targetChunks;
        int missingTicks;
        PilotSession(MissionPilotFakePlayer pilot, UUID commanderUuid, ServerLevel level,
                     UUID airportChunks, UUID targetChunks) {
            this.fakePlayer = pilot;
            this.commanderUuid = commanderUuid;
            this.level = level;
            this.airportChunks = airportChunks;
            this.targetChunks = targetChunks;
        }
    }

    public static String strikeModeName(int mode) {
        return switch (mode) {
            case STRIKE_HEAVY -> "重磅钻地（第2类）";
            case STRIKE_CARPET -> "地毯轰炸（第2类）";
            case AircraftCatalog.Q5_NUKE -> "狂飙一号（强-5 专属）";
            default -> "按机型默认挂载";
        };
    }

    public static boolean isReady(VehicleEntity v) {
        Vec3 velocity = v.m_20184_();
        return !UnitRegistry.busy(v) && !v.isWreck() && v.m_6084_() && v.m_20197_().isEmpty() && Math.hypot(velocity.f_82479_, velocity.f_82481_) < 0.15
                && Math.abs(velocity.f_82480_) < 0.16 && !AutoLandController.hasActiveTask(v.m_19879_())
                && !ACTIVE_PILOTS.containsKey(v.m_19879_())
                && v.getEngineInfo() instanceof EngineInfo.Aircraft && AircraftCatalog.identify(v) != null;
    }

    public static List<VehicleEntity> airportVehicles(ServerLevel level, AirportConfig.Airport ap) {
        return level.m_45976_(VehicleEntity.class, ap.bounds());
    }

    public static AirportConfig.Airport.Hangar parkedHangar(AirportConfig.Airport ap, VehicleEntity v) {
        if (ap.hangars == null) return null;
        return ap.hangars.stream().filter(h -> distance(v, h) < ("heavy".equals(h.size) ? 24.0 : 13.0))
                .min(Comparator.comparingDouble(h -> distance(v, h))).orElse(null);
    }

    private static double distance(VehicleEntity v, AirportConfig.Airport.Hangar h) {
        return Math.hypot(v.m_20185_() - h.parkX, v.m_20189_() - h.parkZ);
    }

    public static void requestStrike(ServerPlayer commander, double x, double y, double z,
                                     boolean autoY, int mode, int airport, int hangar) {
        queueStrike(commander, x, y, z, autoY, mode, airport, hangar, FORMATION_NONE);
    }

    public static void requestFormation(ServerPlayer commander, double x, double z, int airport) {
        queueStrike(commander, x, 0, z, true, AircraftCatalog.ORBIT, airport, -1, FORMATION_ORBIT);
    }

    public static void requestBomberFormation(ServerPlayer commander, double x, double z, int airport) {
        queueStrike(commander, x, 0, z, true, AircraftCatalog.AUTO, airport, -1, FORMATION_BOMBER);
    }

    private static void queueStrike(ServerPlayer commander, double x, double y, double z,
                                    boolean autoY, int mode, int airport, int hangar, int formationType) {
        if (commander == null || !(commander.m_9236_() instanceof ServerLevel level)) return;
        if (ACTIVE_PILOTS.size() + AirdropSortieManager.activeCount() >= SbwAutoLandConfig.maxActiveSorties()) {
            message(commander, "§c[CAS] 已达到最大同时出击数上限 (" + SbwAutoLandConfig.maxActiveSorties() + ")。");
            return;
        }
        if(mode==AircraftCatalog.Q5_NUKE){
            message(commander,"§c请在联合调度台点选强-5 并完成双确认。");
            return;
        }
        if (Math.hypot(x-commander.m_20185_(),z-commander.m_20189_())>65536 || !validTarget(x,y,z) || airport<0 || airport>=AirportConfig.getAirports().size()) {
            message(commander, "§c[CAS] 目标坐标无效。");
            return;
        }
        AirportConfig.Airport ap = AirportConfig.getAirport(airport);
        if (ap == null || (hangar >= 0 && (ap.hangars == null || hangar >= ap.hangars.size()))) {
            message(commander, "§c[CAS] 机场或机库不存在。");
            return;
        }
        // Allow the forced airport chunks to load their entities before selecting aircraft.
        UUID chunks = ChunkForceLoadManager.airport(level,ap,ChunkForceLoadManager.key(x,z));
        if(chunks==null){message(commander,"§c区块预算不足");return;}
        PENDING.add(new PendingStrike(commander.m_20148_(), level, new Vec3(x, y, z), autoY,
                mode, airport, hangar, formationType, level.m_46467_() + 20, chunks));
        message(commander, "§7[CAS] 正在唤醒机场并查找待命飞机...");
    }

    private static boolean validTarget(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) < 29999984 && Math.abs(z) < 29999984;
    }

    private static Vec3 resolveTarget(ServerLevel level, Vec3 pos, boolean autoY) {
        int x = (int) Math.floor(pos.f_82479_);
        int z = (int) Math.floor(pos.f_82481_);
        if(autoY && !ChunkForceLoadManager.loaded(level,x,z))return null;
        double y = autoY ? level.m_6924_(Heightmap.Types.MOTION_BLOCKING, x, z) - 0.25 : pos.f_82480_;
        return new Vec3(pos.f_82479_, y, pos.f_82481_);
    }

    private static void dispatch(PendingStrike request, ServerPlayer commander) {
        ServerLevel level = request.level();
        AirportConfig.Airport ap = AirportConfig.getAirport(request.airport());
        if (ap == null) return;
        List<VehicleEntity> all = airportVehicles(level, ap);
        List<VehicleEntity> idle = all.stream().filter(CasMissionManager::isReady)
                .sorted(Comparator.<VehicleEntity>comparingInt(v -> parkingPreference(ap, v, parkedHangar(ap, v)))
                        .thenComparingInt(VehicleEntity::m_19879_)).toList();
        List<VehicleEntity> chosen = new ArrayList<>();
        if (request.formationType() == FORMATION_ORBIT) {
            idle.stream().filter(v -> isOrbitType(v, false)).findFirst().ifPresent(chosen::add);
            idle.stream().filter(v -> isOrbitType(v, true)).limit(2).forEach(chosen::add);
        } else if (request.formationType() == FORMATION_BOMBER) {
            idle.stream().filter(CasMissionManager::isBomberType).limit(3).forEach(chosen::add);
        } else if (request.hangar() >= 0) {
            AirportConfig.Airport.Hangar home = ap.getHangar(request.hangar());
            idle.stream().filter(v -> parkedHangar(ap, v) == home)
                    .min(Comparator.comparingDouble(v -> distance(v, home))).ifPresent(chosen::add);
        } else if (!idle.isEmpty()) {
            // Respect the requested mode when an eligible aircraft exists, otherwise use its default.
            VehicleEntity v = idle.stream().filter(j -> AircraftCatalog.identify(j).loadouts().stream()
                    .anyMatch(w -> w.mode() == request.mode())).findFirst().orElse(idle.get(0));
            chosen.add(v);
        }
        if (chosen.isEmpty()) {
            message(commander, "§c[CAS] 未找到指定机库或编队所需的空闲现代固定翼飞机。");
            return;
        }

        Vec3 target = resolveTarget(level, request.target(), request.autoY());
        if(target==null){message(commander,"目标未加载，请重试");return;}
        UUID formationId = UUID.randomUUID();
        int drones = 0, launched = 0;
        Set<AirportConfig.Airport.Hangar> occupied = new HashSet<>();
        Set<AirportConfig.Airport.Hangar> assigned = new HashSet<>();
        for (VehicleEntity v : all) {
            AirportConfig.Airport.Hangar h = parkedHangar(ap, v);
            if (h != null && !chosen.contains(v)) occupied.add(h);
        }
        boolean runwayOnlyAssigned = AutoLandController.hasRunwayOnlyMission(level, ap);
        for (VehicleEntity v : chosen) {
            AircraftCatalog.Aircraft aircraft = AircraftCatalog.identify(v);
            int slot = (request.formationType() == FORMATION_BOMBER) ? launched : (aircraft.drone() ? ++drones : 0);
            int delay = (request.formationType() == FORMATION_BOMBER) ? launched * 160
                    : (request.formationType() == FORMATION_ORBIT ? launched * 130 : 0);
            AirportConfig.Airport.Hangar original = parkedHangar(ap, v);
            AirportConfig.Airport.Hangar home = original;
            if (home != null && (occupied.contains(home) || assigned.contains(home)
                    || AutoLandController.isHangarReserved(level, ap, home))) home = null;
            if ((home == null || parkingPreference(ap, v, home) != 0) && ap.hangars != null) {
                AirportConfig.Airport.Hangar alternative = ap.hangars.stream()
                        .filter(h -> !occupied.contains(h) && !assigned.contains(h)
                        && !AutoLandController.isHangarReserved(level, ap, h)
                        && chosen.stream().noneMatch(jet -> jet != v && parkedHangar(ap, jet) == h))
                        .min(Comparator.<AirportConfig.Airport.Hangar>comparingInt(h -> parkingPreference(ap, v, h))
                                .thenComparingDouble(h -> distance(v, h))).orElse(null);
                if (alternative != null && (home == null ||
                        parkingPreference(ap, v, alternative) < parkingPreference(ap, v, home))) home = alternative;
            }
            if (home == null && (original != null || runwayOnlyAssigned)) {
                message(commander, "§e[CAS] " + aircraft.name() + " 无独立返航停机位，保留待命。");
                if (original != null) occupied.add(original);
                continue;
            }
            if (launch(commander, level, v, ap, home, target, aircraft, request.mode(), formationId, slot, delay)) {
                launched++;
                if (home == null) runwayOnlyAssigned = true;
                else assigned.add(home);
            } else if (original != null) occupied.add(original);
        }
        if (launched >= 2) {
            AerialFormationManager.registerFormation(formationId, launched, ap, ap.runways().get(0), target, false);
        }
        if (request.formationType() == FORMATION_ORBIT) {
            message(commander, "§b[编队战报] 已派出 " + launched + " 架第4类盘旋编队，依次错峰起飞。");
        } else if (request.formationType() == FORMATION_BOMBER) {
            message(commander, "§d[战略轰炸编队] 已派出 " + launched + " 架战略轰炸机（B-2/B-52/F-117），高空错层依次出击！");
        }
    }

    private static int parkingPreference(AirportConfig.Airport ap, VehicleEntity v, AirportConfig.Airport.Hangar h) {
        if (ap.runways().size() < 2) return 0;
        if (h == null) return 2;
        boolean heavy = AircraftCatalog.requiresHeavyRunway(v);
        return heavy == "heavy".equals(h.size) ? 0 : 1;
    }

    private static boolean isBomberType(VehicleEntity v) {
        AircraftCatalog.Aircraft a = AircraftCatalog.identify(v);
        return a != null && a.aircraftClass() == AircraftCatalog.CLASS_BOMBER;
    }

    private static boolean isOrbitType(VehicleEntity v, boolean drone) {
        AircraftCatalog.Aircraft a = AircraftCatalog.identify(v);
        return a != null && a.aircraftClass() == AircraftCatalog.CLASS_GUNSHIP_ORBIT && a.drone() == drone;
    }

    static boolean launch(ServerPlayer commander, ServerLevel level, VehicleEntity v,
                                  AirportConfig.Airport ap, AirportConfig.Airport.Hangar home, Vec3 target,
                                  AircraftCatalog.Aircraft aircraft, int mode, UUID formation, int slot, int delay) {
        if(!isReady(v) || mode==AircraftCatalog.Q5_NUKE && !C2Server.consumeNuclear(commander,v,target)) return false;
        AircraftCatalog.Loadout loadout = mode==AircraftCatalog.Q5_NUKE
                ? aircraft.loadouts().stream().filter(o->o.mode()==AircraftCatalog.Q5_NUKE).findFirst().orElse(null)
                : aircraft.loadout(mode);
        if(loadout==null)return false;
        String pilotName = "CAS_Pilot_" + PILOT_SEQ.getAndIncrement();
        MissionPilotFakePlayer pilot = null;
        UUID airportChunks=null,targetChunks=null;
        boolean committed=false, reserved=false;
        try {
            reserved=UnitRegistry.reserveFlight(v,ap,home);
            if(!reserved)return false;
            airportChunks = ChunkForceLoadManager.around(level,"home/"+v.m_20148_(),
                home==null?ap.touchdownX:home.parkX,home==null?ap.touchdownZ:home.parkZ,0);
            targetChunks = acquireTarget(level, target);
            if(airportChunks==null || targetChunks==null)throw new IllegalStateException("区块预算不足");
            if(mode==AircraftCatalog.Q5_NUKE && !KuangbiaoNukeManager.ensureLoadedForSortie(level,v,commander))
                throw new IllegalStateException("强-5 无可用挂弹");
            pilot = MissionPilotFakePlayer.createFake(pilotName, level.m_7654_(),
                    new Vec3(v.m_20185_(), v.m_20186_() + 1, v.m_20189_()), v.m_146908_(), 0,
                    level.m_46472_(), GameType.CREATIVE, false);
            if (pilot == null || !pilot.m_7998_(v, true)) throw new IllegalStateException("驾驶舱登机失败");
            ACTIVE_PILOTS.put(v.m_19879_(), new PilotSession(pilot, commander.m_20148_(), level, airportChunks, targetChunks));
            AutoLandController.startCasStrike(v, commander.m_20148_(), ap, home, target, aircraft,
                    loadout, formation, slot, delay);
            if(mode==AircraftCatalog.Q5_NUKE)C2Server.grant(commander,v,target);
            message(commander, String.format("§a[CAS] %s %s | %s | %s → (%.0f, %.0f, %.0f) | 出库延时 %d ticks",
                    aircraft.country(), aircraft.name(), home == null ? "跑道停机位" : home.id, loadout.label(),
                    target.f_82479_, target.f_82480_, target.f_82481_, delay));
            committed=true;
            return true;
        } catch (Throwable t) {
            LOGGER.error("[CAS] Pilot launch failed", t);
            if (ACTIVE_PILOTS.containsKey(v.m_19879_())) {
                AutoLandController.stop(v, null, true);
                cleanupPilot(v.m_19879_(), "CAS launch failed");
            } else {
                if (pilot != null) pilot.kill(Component.m_237113_("CAS launch failed"));
            }
            message(commander, "§c[CAS] " + aircraft.name() + " 出击失败：" + t.getMessage());
            return false;
        } finally {
            if(reserved && !committed){
                UnitRegistry.release(level,v.m_20148_());
                release(level,airportChunks);release(level,targetChunks);
            }
        }
    }

    public static int retarget(ServerPlayer requester, double x, double z) {
        if (requester == null || !(requester.m_9236_() instanceof ServerLevel level) || Math.hypot(x-requester.m_20185_(),z-requester.m_20189_())>65536 || !validTarget(x, 0, z)) return 0;
        UUID group=AutoLandController.uniqueOrbit(level,requester.m_20148_());
        if(group==null){message(requester,"§e请在联合调度台选择唯一编队");return 0;}
        Vec3 target = resolveTarget(level, new Vec3(x, 0, z), true);
        if(target==null){message(requester,"目标未加载，请通过调度台转火");return 0;}
        int count = AutoLandController.route(level, requester.m_20148_(),group,Set.of(),target,false);
        message(requester, count == 0 ? "§e[编队战报] 当前无可转火的第4类任务。"
                : String.format("§b[编队战报] 收到新目标 (%.0f, %.0f)！AC-130H + MQ-9 编队正在转移阵位并重新锁定火力！", x, z));
        return count;
    }

    public static boolean moveTargetChunks(int vehicleId, Vec3 target) {
        PilotSession s = ACTIVE_PILOTS.get(vehicleId);
        if(s==null)return false;
        UUID next = acquireTarget(s.level, target);
        if(next==null)return false;
        release(s.level,s.targetChunks);
        s.targetChunks=next;
        return true;
    }

    public static int recall(ServerPlayer requester) {
        if (requester == null || !(requester.m_9236_() instanceof ServerLevel level)) return 0;
        UUID group=AutoLandController.uniqueOrbit(level,requester.m_20148_());
        if(group==null){message(requester,"§e请在联合调度台选择唯一编队");return 0;}
        int count=AutoLandController.route(level,requester.m_20148_(),group,Set.of(),null,false);
        message(requester, count == 0 ? "§e[编队战报] 当前无可召回的第4类任务。"
                : "§b[编队战报] " + count + " 架盘旋飞机释放热诱弹，错峰返航入库！");
        return count;
    }

    static boolean validPilot(VehicleEntity plane){
        var s=ACTIVE_PILOTS.get(plane.m_19879_());
        return s!=null && s.fakePlayer.m_6084_() && !s.fakePlayer.m_213877_() && plane.getNthEntity(0)==s.fakePlayer;
    }
    public static ServerPlayer getCommander(int vehicleId) {
        PilotSession s = ACTIVE_PILOTS.get(vehicleId);
        return s == null ? null : s.level.m_7654_().m_6846_().m_11259_(s.commanderUuid);
    }

    static boolean recover(VehicleEntity v,UUID owner,AirportConfig.Airport ap,AirportConfig.Airport.Hangar h){
        ServerLevel l=(ServerLevel)v.m_9236_();
        if(v.getNthEntity(0)!=null)return false;
        UUID home=null,current=null;
        boolean transferred=false;
        MissionPilotFakePlayer pilot=null;
        try{
            home=ChunkForceLoadManager.around(l,"rtb-home",h==null?ap.touchdownX:h.parkX,h==null?ap.touchdownZ:h.parkZ,0);
            current=ChunkForceLoadManager.around(l,"rtb",v.m_20185_(),v.m_20189_(),0);
            if(home==null || current==null)return false;
            pilot=MissionPilotFakePlayer.createFake("RTB_"+PILOT_SEQ.getAndIncrement(),l.m_7654_(),
                    v.m_20182_(),v.m_146908_(),0,l.m_46472_(),GameType.CREATIVE,false);
            if(pilot==null || !pilot.m_7998_(v,true) || !AutoLandController.recover(v,owner,ap,h))
                throw new IllegalStateException("RTB unavailable");
            ACTIVE_PILOTS.put(v.m_19879_(),new PilotSession(pilot,owner,l,home,current));
            transferred=true;
            if(AirdropManager.isC130Public(v))AirdropManager.setC130Hatch(v,false);
            return true;
        }catch(Throwable error){
            if(pilot!=null)pilot.kill(Component.m_237113_("RTB retry"));

            LOGGER.warn("RTB recovery deferred",error);
            return false;
        }finally{
            if(!transferred){release(l,home);release(l,current);}
        }
    }

    public static boolean isUnmannedCas(int vehicleId) { return ACTIVE_PILOTS.containsKey(vehicleId); }

    public static int activeCount() { return ACTIVE_PILOTS.size(); }

    public static void cleanupPilot(int vehicleId, String reason) {
        PilotSession session = ACTIVE_PILOTS.remove(vehicleId);
        if (session == null) return;
        try {
            session.fakePlayer.m_8127_();
            session.fakePlayer.kill(Component.m_237113_(reason));
        } catch (Throwable t) {
            LOGGER.warn("[CAS] Error disconnecting fake pilot", t);
        } finally {
            release(session.level, session.airportChunks);
            release(session.level, session.targetChunks);
        }
    }

    public static int abortAll(ServerPlayer requester) {
        if(requester==null)return 0;
        var l=requester.m_284548_();
        var actor=requester.m_20148_();
        Set<UUID> selected=new java.util.HashSet<>();
        for(var entry:List.copyOf(ACTIVE_PILOTS.entrySet())){
            var session=entry.getValue();
            if(session.level==l && actor.equals(session.commanderUuid) && l.m_6815_(entry.getKey()) instanceof VehicleEntity plane)
                selected.add(plane.m_20148_());
        }
        PENDING.removeIf(r->{
            if(!actor.equals(r.commander()) || l!=r.level())return false;
            release(l,r.chunks());return true;
        });
        int count=AutoLandController.route(l,actor,null,selected,null,false);
        message(requester,"§e[CAS] 已取消攻击并召回 "+count+" 架战机");
        return count;
    }

    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        for (PendingStrike request : new ArrayList<>(PENDING)) {
            if (request.level().m_46467_() < request.due()) continue;
            if(!ChunkForceLoadManager.ready(request.level(),request.chunks()) && request.level().m_46467_()<request.due()+70)continue;
            PENDING.remove(request);
            try {
                ServerPlayer commander = request.level().m_7654_().m_6846_().m_11259_(request.commander());
                if (commander != null && commander.m_9236_() == request.level()) dispatch(request, commander);
            } finally {
                release(request.level(), request.chunks());
            }
        }
        for (Integer vid : new ArrayList<>(ACTIVE_PILOTS.keySet())) {
            PilotSession s = ACTIVE_PILOTS.get(vid);

            if (s.level.m_6815_(vid) instanceof VehicleEntity v && v.m_6084_()
                    && !v.isWreck() && v.getNthEntity(0)==s.fakePlayer && s.fakePlayer.m_6084_() && !s.fakePlayer.m_213877_()
                    && AutoLandController.task(v)!=null) {
                ChunkForceLoadManager.renew(s.level,s.airportChunks,s.targetChunks);
                s.missingTicks = 0;
            } else {
                AutoLandController.forgetTask(vid);
                cleanupPilot(vid, "CAS aircraft or pilot lost");
            }
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        for(Integer id:new ArrayList<>(ACTIVE_PILOTS.keySet())) cleanupPilot(id,"Server stopping");
        PENDING.clear();
    }

    private static UUID acquireAirport(ServerLevel level,AirportConfig.Airport ap){
        return ChunkForceLoadManager.airport(level,ap);
    }
    private static UUID acquireTarget(ServerLevel level,Vec3 p){
        return ChunkForceLoadManager.around(level,"cas",p.f_82479_,p.f_82481_,1);
    }
    private static void release(ServerLevel level,UUID ticket){ChunkForceLoadManager.release(level,ticket); }

    private static void message(ServerPlayer player, String text) {
        if (player != null) player.m_5661_(Component.m_237113_(text), false);
    }
}
