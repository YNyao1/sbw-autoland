package com.yn.sbwautoland;

import java.util.*;
import java.nio.charset.StandardCharsets;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.network.PacketDistributor;
import static com.yn.sbwautoland.C2Wire.*;
import static com.yn.sbwautoland.C2Policy.Kind;

/** Only the server builds contact identities and resolves aircraft. All calls on the game thread. */
final class C2Server {
    private static final C2Policy.Authorization nuclear=new C2Policy.Authorization();
    private static final C2Policy.Authorization manual=new C2Policy.Authorization();
    private static final C2Policy.Permits permits=new C2Policy.Permits();
    private static final Map<UUID,Viewer> viewers=new HashMap<>();
    private static final Map<UUID,Row> parked=new HashMap<>();
    private static final Map<UUID,C2Policy.AirPicture> pictures=new HashMap<>();
    private static boolean airClear(ServerLevel l,AutoLandController.Task t){
        Vec3 p=t.strikeTarget;
        int x=(int)Math.floor(p.x),z=(int)Math.floor(p.z);
        var plane=l.getEntity(t.aircraftId);
        boolean covered=plane!=null && !plane.onGround() && Math.abs(plane.getY()-(Math.max(158,p.y+85)+t.formationSlot*8))<35 && Math.hypot(plane.getX()-x,plane.getZ()-z)<=160 && l.hasChunksAt(x-120,z-120,x+120,z+120);
        boolean threat=false;
        if(covered){
            var area=new net.minecraft.world.phys.AABB(x-120,p.y+10,z-120,x+120,p.y+220,z+120);
            for(var e:l.getEntities(null,area)){
                if(e instanceof net.minecraft.world.entity.projectile.Projectile shot && shot.getOwner()!=null && EngagementPolicy.target(plane,shot.getOwner()) ||
                        (!e.onGround() && EngagementPolicy.target(plane,e))){threat=true;break;}
            }
        }
        return pictures.computeIfAbsent(t.aircraftId,k->new C2Policy.AirPicture()).sample(covered,threat);
    }
    private static final List<UUID> survey=new ArrayList<>();
    private static long nextSurvey,releaseAt,lastSample;
    private static class Viewer {
        long until,source=HAND,revision,sequence,issued,interactiveUntil;
        final Map<Long,Long> passive=new HashMap<>();
        UUID authorization,submitted;
        long armedSource,bucket;
        int received;
        boolean accept(Op op,long now){
            if(bucket!=now){bucket=now;received=0;}
            return ++received<=20;
        }
        String notice="";
        Map<UUID,Row> last=Map.of();
        Order pending;
        long due;
        UUID wake;
    }
    static boolean hasMap(ServerPlayer p){return p!=null && p.isHolding(ModItems.TACTICAL_STRIKE_MAP.get());}
    static boolean hasTool(ServerPlayer p){return hasMap(p)||p!=null && p.isHolding(ModItems.LASER_DESIGNATOR.get());}
    static boolean manualConfirmation(ServerPlayer p,VehicleEntity v,boolean confirmKey){
        String key=binding(v,null);
        long now=v.level().getGameTime();
        UUID token=manual.token(p.getUUID());
        if(confirmKey && manual.consume(p.getUUID(),key,now)){
            permits.issue(v.getUUID(),token,p.getUUID(),NONE,key,now);return true;
        }
        manual.arm(p.getUUID(),key,now);
        p.displayClientMessage(Component.literal("§c核投放预备 · 请在 8 秒内按核投放键（默认 B）确认"),false);
        return false;
    }
    private static String binding(VehicleEntity v,Vec3 target){
        return v.level().dimension()+"/"+v.getUUID()+"/"+v.getPersistentData().getLong("c2_mount")
            +(target==null?"/manual":"/"+target.x+"/"+target.z);
    }
    static void revoke(UUID plane){permits.revoke(plane);}
    static void changedSeat(ServerPlayer player,VehicleEntity v){
        manual.cancel(player.getUUID());
        if(KuangbiaoNukeManager.isQ5(v))revoke(v.getUUID());
    }
    static void seat(net.minecraftforge.event.entity.EntityMountEvent e){
        if(e.isMounting() && e.getEntityBeingMounted() instanceof VehicleEntity plane &&
                EngagementPolicy.lockedSeat(plane)){
            e.setCanceled(true);
            return;
        }
        if(e.getEntityMounting() instanceof ServerPlayer p){
            manual.cancel(p.getUUID());
            if(e.isDismounting() && e.getEntityBeingMounted() instanceof VehicleEntity v)revoke(v.getUUID());
        }
    }
    static void logout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            var id=p.getUUID();
            manual.cancel(id);nuclear.cancel(id);permits.cancel(id);
            var v=viewers.remove(id);if(v!=null)clearPending(p.serverLevel().getServer().overworld(),v);
        }
    }
    static boolean consumeNuclear(ServerPlayer p,VehicleEntity v,Vec3 target){
        var viewer=viewers.get(p.getUUID());
        if(viewer==null || viewer.authorization==null || !viewer.authorization.equals(nuclear.token(p.getUUID()))
            || !KuangbiaoNukeManager.isQ5Loaded(v) || !access(p,viewer.armedSource,false))return false;
        return nuclear.consume(p.getUUID(),binding(v,target),v.level().getGameTime());
    }
    static void grant(ServerPlayer p,VehicleEntity plane,Vec3 target){
        Viewer viewer=viewers.get(p.getUUID());
        var task=AutoLandController.task(plane);
        permits.issue(plane.getUUID(),viewer.authorization,p.getUUID(),task.missionId,binding(plane,target),
            plane.level().getGameTime()+24000);
        viewer.submitted=viewer.authorization;viewer.authorization=null;
    }
    static boolean release(ServerLevel level,VehicleEntity plane,ServerPlayer p,Vec3 target){
        if(p==null || !p.isAlive() || p.isRemoved() || p.isSpectator() || p.level()!=level || plane.level()!=level
            || plane.isWreck() || !plane.isAlive() || plane.onGround() || !KuangbiaoNukeManager.isQ5Loaded(plane))return false;
        var task=AutoLandController.task(plane);
        if(target==null){
            if(task!=null || plane.getNthEntity(0)!=p || UnitRegistry.busy(plane))return false;
        }else if(task==null || !task.isUnmannedCas || task.loadout==null || task.loadout.mode()!=AircraftCatalog.Q5_NUKE
            || !p.getUUID().equals(task.commanderUuid) || !target.equals(task.strikeTarget)
            || task.returnToBase || task.recallRequested || task.standby || !CasMissionManager.validPilot(plane))return false;
        return permits.release(plane.getUUID(),p.getUUID(),task==null?NONE:task.missionId,binding(plane,target),level.getGameTime());
    }
    private static void clearPending(ServerLevel l,Viewer v){
        ChunkForceLoadManager.release(l,v.wake);v.pending=null;v.wake=null;
    }
    static void cancelTransport(ServerPlayer p,UUID aircraft){
        Viewer v=viewers.get(p.getUUID());
        if(v!=null && v.pending!=null && p.serverLevel()==p.serverLevel().getServer().overworld() && v.pending.picks().stream().filter(k->aircraft==null||aircraft.equals(k.id())).map(k->v.last.get(k.id()))
            .anyMatch(r->r==null || r.kind()==Kind.TRANSPORT))clearPending(p.serverLevel(),v);
    }
    private static boolean access(ServerPlayer p,long source,boolean watch){
        var l=p.serverLevel();
        if(l!=l.getServer().overworld() || p.isSpectator())return false;
        if(source==HAND)return hasMap(p);
        var pos=BlockPos.of(source);
        return p.distanceToSqr(pos.getX()+0.5,pos.getY()+1.5,pos.getZ()+0.5)<(watch?4096:100)
                && C2Display.complete(l,pos) && l.getBlockEntity(pos) instanceof C2DisplayEntity;
    }
    static void receive(ServerPlayer p,Order o){
        var l=p.serverLevel();
        long now=l.getGameTime();
        UUID id=p.getUUID();
        if(o.op()==Op.CANCEL){
            nuclear.cancel(id);manual.cancel(id);
            var existing=viewers.get(id);
            if(existing!=null){
                existing.authorization=null;
                if(!NONE.equals(o.permit()) && o.permit().equals(existing.submitted)){
                    var selected=new HashSet<UUID>();
                    permits.entries.forEach((plane,permit)->{
                        if(permit.actor().equals(id) && permit.token().equals(o.permit()))selected.add(plane);
                    });
                    selected.forEach(C2Server::revoke);
                    AutoLandController.route(l,id,null,selected,null,false);
                    existing.submitted=null;
                }
                if(existing.pending!=null && (existing.pending.op()==Op.ARM || existing.pending.op()==Op.CONFIRM))
                    clearPending(l.getServer().overworld(),existing);
            }
            return;
        }
        if(!p.isAlive() || p.isRemoved())return;
        Viewer known=viewers.get(id);
        if(known!=null && !known.accept(o.op(),now))return;
        if(!access(p,o.source(),o.op()==Op.WATCH))return;
        Viewer v=viewers.computeIfAbsent(id,k->new Viewer());
        if(o.op()==Op.WATCH || o.op()==Op.INTERACT){
            if(o.op()==Op.INTERACT){
                if(v.source!=o.source()){
                    nuclear.cancel(id);v.authorization=null;
                    if(v.pending!=null)clearPending(l,v);
                }
                v.source=o.source();v.interactiveUntil=now+65;
                NetworkHandler.syncExtremeMode(p,RunwayTower.isExtremeMode());
            }else if(v.passive.size()<16 || v.passive.containsKey(o.source()))v.passive.put(o.source(),now+65);
            v.until=now+65;
            if(o.revision()==0 || o.revision()>v.revision)v.revision=0;
            return;
        }
        if(v.interactiveUntil<now || o.source()!=v.source)return;
        if(o.op()==Op.CONFIRM && (!o.permit().equals(v.authorization) || o.source()!=v.armedSource || !nuclear.pending(id,now)))return;
        if(v.until<now || v.pending!=null || o.seq()<=v.sequence || o.revision()<=0 ||
                o.revision()>v.revision || o.revision()<v.revision-8 || now-v.issued<3)return;
        v.sequence=o.seq();v.issued=now;
        if(!Double.isFinite(o.x()+o.z()+o.span()) || Math.abs(o.x())>29999000 || Math.abs(o.z())>29999000)return;
        if(o.op()==Op.FOCUS || o.op()==Op.LOCAL || o.op()==Op.GLOBAL){
            if(o.source()!=HAND && l.getBlockEntity(BlockPos.of(o.source())) instanceof C2DisplayEntity b){
                if(!p.getAbilities().mayBuild)return;
                if(o.op()==Op.LOCAL)b.update(b.x,b.z,b.span,false);
                else b.update(o.x(),o.z(),Math.min(80000,Math.max(32,o.span())),o.op()==Op.GLOBAL);
                v.notice="巨幕视角已更新";
            }
            return;
        }
        Set<Long> wake=new HashSet<>();
        Set<UUID> distinct=new HashSet<>();
        if(o.picks().isEmpty())return;
        for(Pick pick:o.picks()){
            Row row=v.last.get(pick.id());
            if(row==null || !C2Policy.writable(row.kind()) || !row.pick().equals(pick) || !distinct.add(pick.id())){
                v.notice="只读单位或选择已失效";return;
            }
            if(row.active()){
                if(!(l.getEntity(pick.id()) instanceof VehicleEntity plane))return;
                var task=AutoLandController.task(plane);
                if(task==null || !id.equals(task.commanderUuid) || !task.isUnmannedCas || task.returnToBase || task.recallRequested
                    || !pick.group().equals(task.formationId) || (o.op()!=Op.RTB && o.op()!=Op.SET_LEADER) && (task.mode!=AutoLandController.MODE_CAS_STRIKE
                    || task.loadout==null || task.loadout.mode()==AircraftCatalog.Q5_NUKE)){
                    v.notice="归属或任务类型不允许该操作";return;
                }
            }else if(!row.ready() || (o.op()==Op.HOLD || o.op()==Op.CAP || o.op()==Op.SEARCH_DESTROY || o.op()==Op.BOMB_LINE || o.op()==Op.RECON) && row.kind()==Kind.TRANSPORT){v.notice="所选飞机不可用";return;}
            if(o.op()==Op.ARM || o.op()==Op.CONFIRM){
                // Nuclear package allows 1 loaded Q-5 + 0..N ready combat escorts (validated below)
                if(row.kind()==Kind.TRANSPORT){
                    v.notice="核突防打击包不支持混编运输机";return;
                }
            }
            if(row.ready() && l.getEntity(pick.id()) instanceof VehicleEntity idle && !ready(home(idle))){
                v.notice="机位或载荷已变更";return;
            }
            if(l.getEntity(pick.id())==null && row.ready())wake.add(ChunkForceLoadManager.key(row.x(),row.z()));
        }
        if(o.op()==Op.ARM || o.op()==Op.CONFIRM){
            if(!SbwAutoLandConfig.enableKuangbiaoNuke()){
                v.notice="服务器已禁用「狂飙一号」核任务";return;
            }
            long loadedQ5Count=o.picks().stream()
                .map(k->l.getEntity(k.id()))
                .filter(e->e instanceof VehicleEntity q5 && KuangbiaoNukeManager.isQ5Loaded(q5))
                .count();
            if(loadedQ5Count!=1){
                v.notice="核任务必须且仅能包含 1 架已挂弹强-5（可搭配多架护航战机）";return;
            }
        }
        long airborne=o.picks().stream().filter(k->!NONE.equals(k.group())).count();
        if(airborne>0 && airborne<o.picks().size() || airborne>0 && (o.op()==Op.LAUNCH || o.op()==Op.ARM || o.op()==Op.CONFIRM)
            || airborne==0 && (o.op()==Op.RTB || o.op()==Op.RETARGET || o.op()==Op.SET_LEADER)){
            v.notice="请分开选择待命机和在空飞机";return;
        }
        if(o.op()==Op.SET_LEADER){
            if(o.picks().size()!=1){v.notice="请单选 1 架在空飞机设为长机";return;}
            Pick pick=o.picks().get(0);
            if(l.getEntity(pick.id()) instanceof VehicleEntity plane){
                var task=AutoLandController.task(plane);
                if(task!=null && AerialFormationManager.setLeader(task.formationId, task.aircraftId)){
                    v.notice="★ 已设为编队长机，僚机平滑重排槽位";
                }else v.notice="当前不在空中编队中";
            }
            return;
        }
        if(o.op()!=Op.RTB && o.op()!=Op.ARM){
            if(Math.hypot(o.x()-p.getX(),o.z()-p.getZ())>65536){
                v.notice="目标超过 65536 格";return;
            }
            if(!l.hasChunkAt(BlockPos.containing(o.x(),64,o.z())))wake.add(ChunkForceLoadManager.key(o.x(),o.z()));
        }
        if(!wake.isEmpty()){
            v.wake=ChunkForceLoadManager.acquire(l,"selection/"+p.getUUID(),wake);
            if(v.wake==null){v.notice="区块预算不足";return;}
            v.pending=o;v.due=now+20;v.notice="正在复核待命机";
        }else execute(p,v,o);
    }
    private record Candidate(VehicleEntity plane,AirportConfig.Airport ap,AirportConfig.Airport.Hangar stand){}
    private static Candidate home(VehicleEntity v){
        for(var ap:AirportConfig.getAirports()){
            var h=CasMissionManager.parkedHangar(ap,v);
            if(h!=null && Math.abs(v.getY()-ap.touchdownY)<12)return new Candidate(v,ap,h);
        }
        return null;
    }
    private static boolean ready(Candidate c){
        return c!=null && !AutoLandController.isHangarReserved((ServerLevel)c.plane.level(),c.ap,c.stand)
                && (CasMissionManager.isReady(c.plane)||AirdropSortieManager.isReadyC130(c.plane) && AirdropManager.hasPayload(c.plane));
    }
    private static void execute(ServerPlayer p,Viewer viewer,Order o){
        var l=p.serverLevel();
        UUID actor=p.getUUID();
        boolean special=o.op()==Op.ARM || o.op()==Op.CONFIRM;
        if(o.op()==Op.CONFIRM && (!o.permit().equals(viewer.authorization) || !nuclear.pending(actor,l.getGameTime()))){
            viewer.notice="授权已撤销或过期";return;
        }
        List<Candidate> idle=new ArrayList<>();
        Set<UUID> flying=new HashSet<>();
        Set<String> stands=new HashSet<>();
        viewer.notice="未执行 · 请复核机位、任务归属及挂载";
        for(Pick pick:o.picks()){
            if(!(l.getEntity(pick.id()) instanceof VehicleEntity v) || !v.isAlive() || v.isWreck())return;
            var t=AutoLandController.task(v);
            if(t!=null){
                if(special || !actor.equals(t.commanderUuid) || !pick.group().equals(t.formationId) || t.returnToBase || t.recallRequested)return;
                if(o.op()!=Op.RTB && (t.mode!=AutoLandController.MODE_CAS_STRIKE || t.loadout.mode()==AircraftCatalog.Q5_NUKE))return;
                flying.add(pick.id());
            }else{
                Candidate c=home(v);
                if(!ready(c)||!pick.group().equals(NONE)||!pick.stand().equals(UnitRegistry.stand(c.ap,c.stand))
                        || !stands.add(pick.stand()))return;
                if(special && AirdropManager.isC130Public(v))return;
                if(o.op()==Op.HOLD && AirdropManager.isC130Public(v))return;
                idle.add(c);
            }
        }
        if(!idle.isEmpty() && !flying.isEmpty())return;
        if(idle.isEmpty() && flying.isEmpty())return;
        if(o.op()!=Op.RTB && Math.hypot(o.x()-p.getX(),o.z()-p.getZ())>65536){viewer.notice="目标超过 65536 格";return;}
        if(o.op()==Op.BOMB_LINE){
            if(Math.hypot(o.ex()-p.getX(),o.ez()-p.getZ())>65536){viewer.notice="轰炸终点超过 65536 格";return;}
            double lineLen=Math.hypot(o.ex()-o.x(),o.ez()-o.z());
            if(lineLen<20.0 || lineLen>2000.0){viewer.notice="轰炸航线长度需在 20m ~ 2000m 之间";return;}
        }
        Candidate nukeCarrier=null;
        if(special){
            if(!SbwAutoLandConfig.enableKuangbiaoNuke()){
                viewer.notice="服务器已禁用「狂飙一号」核任务";return;
            }
            for(Candidate c:idle){
                if(KuangbiaoNukeManager.isQ5Loaded(c.plane)){
                    if(nukeCarrier!=null)return; // Never allow >1 nuclear carrier in one package
                    nukeCarrier=c;
                }
            }
            if(nukeCarrier==null)return;
        }
        if(o.op()==Op.ARM){
            nuclear.arm(actor,binding(nukeCarrier.plane,new Vec3(o.x(),0,o.z())),l.getGameTime());
            viewer.authorization=nuclear.token(actor);viewer.armedSource=o.source();
            viewer.notice=idle.size()>1?"核突防打击包预备（1×强-5 + "+(idle.size()-1)+"×护航）· 8 秒内再次确认":"核任务预备 · 8 秒内再次确认";return;
        }
        if(o.op()!=Op.RTB && !l.hasChunkAt(BlockPos.containing(o.x(),64,o.z()))){
            viewer.notice="目标区块未就绪，未出击";return;
        }
        Vec3 target=o.op()==Op.RTB?null:new Vec3(o.x(),l.getHeight(Heightmap.Types.MOTION_BLOCKING,
                (int)Math.floor(o.x()),(int)Math.floor(o.z())),o.z());
        Vec3 endTarget=o.op()==Op.BOMB_LINE?new Vec3(o.ex(),target.y,o.ez()):null;
        double tacticRadius=o.span()>=80 && o.span()<=450 ? o.span() : 200.0;
        TacticalAttackEngine.TacticMode explicitTactic = switch (o.op()) {
            case CAP -> TacticalAttackEngine.TacticMode.CAP_ZONE;
            case SEARCH_DESTROY -> TacticalAttackEngine.TacticMode.SEARCH_DESTROY_ZONE;
            case BOMB_LINE -> TacticalAttackEngine.TacticMode.BOMBING_RUN_AB;
            case RECON -> TacticalAttackEngine.TacticMode.MQ9_ISR_RECON;
            default -> TacticalAttackEngine.TacticMode.NONE;
        };
        for(UUID id:flying)pictures.remove(id);
        int n=AutoLandController.route(l,actor,null,flying,target,o.op()==Op.HOLD);
        if(!flying.isEmpty() && explicitTactic != TacticalAttackEngine.TacticMode.NONE && target != null){
            Set<UUID> touchedGroups = new HashSet<>();
            for(UUID fidPlane : flying){
                if(l.getEntity(fidPlane) instanceof VehicleEntity fv){
                    var ft = AutoLandController.task(fv);
                    if(ft != null && ft.formationId != null){
                        ft.tacticalMode = explicitTactic;
                        ft.tacticalRadius = tacticRadius;
                        ft.tacticalEndTarget = endTarget;
                        if(touchedGroups.add(ft.formationId)){
                            TacticalAttackManager.registerMission(ft.formationId, explicitTactic, ft.airport, target, tacticRadius, endTarget, 10);
                        }
                        if(ft.phase == AutoLandController.PHASE_STRIKE_ENROUTE || ft.phase == AutoLandController.PHASE_TACTICAL_EXEC){
                            ft.phase = AutoLandController.PHASE_TACTICAL_EXEC;
                        }
                    }
                }
            }
        }
        // Unified Multi-Runway Wave Allocation (交接17 Section II):
        // 1. Constrained-first (heavy/fewest eligible runways claim first)
        // 2. Min-Makespan Marginal ETA with SIPP space-time reservations
        // 3. Physical exit order across runway assignments and dead-end corridors
        UUID group=UUID.randomUUID();
        int slot=0;
        AirportConfig.Airport firstAp=null;
        AirportConfig.Airport.Runway firstRw=null;
        Map<AirportConfig.Airport,List<Candidate>> byAirport=new LinkedHashMap<>();
        for(Candidate c:idle){
            byAirport.computeIfAbsent(c.ap,k->new ArrayList<>()).add(c);
        }
        List<String> unroutableStands=new ArrayList<>();
        for(Map.Entry<AirportConfig.Airport,List<Candidate>> entry:byAirport.entrySet()){
            AirportConfig.Airport ap=entry.getKey();
            List<Candidate> apCandidates=entry.getValue();
            List<MultiRunwayScheduler.DepartureRequest> reqs=new ArrayList<>(apCandidates.size());
            for(int i=0;i<apCandidates.size();i++){
                Candidate c=apCandidates.get(i);
                boolean heavy=AircraftCatalog.requiresHeavyRunway(c.plane)
                        ||(c.stand!=null && "heavy".equals(c.stand.size));
                double sx=c.plane.getX();
                double sz=c.plane.getZ();
                String sid=c.stand!=null?c.stand.id:("AC-"+i);
                reqs.add(new MultiRunwayScheduler.DepartureRequest(i,sid,sx,sz,heavy,c.stand));
            }
            MultiRunwayScheduler.WavePlan plan=MultiRunwayScheduler.planDepartureWaveWithReservations(
                    ap,reqs,
                    AutoLandController.snapshotRunwayLedgers(l,ap),
                    AutoLandController.snapshotTaxiReservations(l,ap),
                    RunwayTower.isExtremeMode());
            for(MultiRunwayScheduler.DepartureRequest bad:plan.unroutable()){
                unroutableStands.add(bad.standId());
            }
            for(MultiRunwayScheduler.DepartureAssignment a:plan.assignments()){
                Candidate c=apCandidates.get(a.request().index());
                VehicleEntity v=c.plane;
                int delay=a.launchDelayTicks();
                boolean isNukeCarrier=special && nukeCarrier!=null && v==nukeCarrier.plane;
                boolean ok=AirdropManager.isC130Public(v)?
                    AirdropSortieManager.launch(p,l,v,c.ap,c.stand,target,false):
                    CasMissionManager.launch(p,l,v,c.ap,c.stand,target,AircraftCatalog.identify(v),
                            isNukeCarrier?AircraftCatalog.Q5_NUKE:AircraftCatalog.AUTO,group,slot,delay);
                if(ok){
                    AutoLandController.applyPresetDeparture(v,a);
                    var task=AutoLandController.task(v);
                    task.packageId=group;task.formationId=group;task.formationSlot=slot++;
                    task.standby=o.op()==Op.HOLD;
                    task.tacticalMode=explicitTactic;
                    task.tacticalRadius=tacticRadius;
                    task.tacticalEndTarget=endTarget;
                    if (firstAp == null) { firstAp = c.ap; firstRw = task.activeRunway; }
                    parked.remove(v.getUUID());
                    n++;
                }
            }
        }
        if (slot >= 1 && firstAp != null && target != null) {
            TacticalAttackEngine.TacticMode resolvedTactic = explicitTactic;
            if (resolvedTactic == TacticalAttackEngine.TacticMode.NONE && !special && o.op() == Op.LAUNCH) {
                boolean hasTransport = idle.stream().anyMatch(c -> AirdropManager.isC130Public(c.plane));
                boolean hasCombat = idle.stream().anyMatch(c -> !AirdropManager.isC130Public(c.plane));
                boolean allA10 = !idle.isEmpty() && idle.stream().allMatch(c -> {
                    var ac = AircraftCatalog.identify(c.plane);
                    return ac != null && "a10".equalsIgnoreCase(ac.key());
                });
                boolean allGunship = !idle.isEmpty() && idle.stream().allMatch(c -> {
                    var ac = AircraftCatalog.identify(c.plane);
                    return ac != null && ac.aircraftClass() == AircraftCatalog.CLASS_GUNSHIP_ORBIT && !ac.drone();
                });
                boolean allDrone = !idle.isEmpty() && idle.stream().allMatch(c -> {
                    var ac = AircraftCatalog.identify(c.plane);
                    return ac != null && ac.drone();
                });
                if (hasTransport && hasCombat) resolvedTactic = TacticalAttackEngine.TacticMode.AIRDROP_ESCORT_SPLIT;
                else if (allA10) resolvedTactic = TacticalAttackEngine.TacticMode.CAS_ARMOR_PRIORITY;
                else if (allGunship) resolvedTactic = TacticalAttackEngine.TacticMode.GUNSHIP_PYLON;
                else if (allDrone) resolvedTactic = TacticalAttackEngine.TacticMode.MQ9_ISR_RECON;
            }
            if (resolvedTactic != TacticalAttackEngine.TacticMode.NONE) {
                TacticalAttackManager.registerMission(group, resolvedTactic, firstAp, target, tacticRadius, endTarget, 10);
                for (var pt : AutoLandController.formationTasks(l, group)) {
                    pt.tacticalMode = resolvedTactic;
                    pt.tacticalRadius = tacticRadius;
                    pt.tacticalEndTarget = endTarget;
                }
            }
            if (slot >= 2) {
                AerialFormationManager.registerFormation(group, slot, firstAp, firstRw, target, o.op() == Op.HOLD);
            }
        }
        if(!unroutableStands.isEmpty()){
            p.sendSystemMessage(Component.literal("§c[地面调度] 机位 " + String.join(", ", unroutableStands)
                    + " 滑行道断路或跑道长度不足（战斗机需≥150m，重型机需≥230m），已跳过派发！"));
        }
        viewer.notice="执行 "+n+" / "+o.picks().size()+(special && n==0?" · 重新授权或检查挂弹":
            !unroutableStands.isEmpty()?" · 跑道不足150m(重型230m)或滑行道未连通":
            n<o.picks().size()?" · 部分飞机未通过任务或资源复核":"");
    }
    private static UUID stable(String name){return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));}
    private static String clip(String text,int length){
        return text.length()<=length?text:text.substring(0,length);
    }
    private static boolean reportable(Vec3 p){
        return p!=null && Math.abs(p.x)<=29999984 && Math.abs(p.z)<=29999984 && Math.abs(p.y)<65536;
    }
    private static Row fixed(String id,Kind k,String label,String status,double x,double y,double z,boolean ready,String stand){
        if(y!=-65536 && !reportable(new Vec3(x,y,z)) || !(Math.abs(x)<=29999984 && Math.abs(z)<=29999984)){
            x=0;y=-65536;z=0;ready=false;
        }
        return new Row(stable(id),k,clip(label,128),clip(status,256),x,y,z,x,z,0,NONE,0,ready,stand);
    }
    private static String phase(AutoLandController.Task t){
        if(t.returnToBase||t.recallRequested)return "RTB";
        if(t.standby && t.phase!=15 && t.phase>=11)return "盘旋待命";
        return switch(t.phase){
            case 15->"出库等待";case 8->"滑出";case 9,10->"起飞";case 21->"空中集结";case 22->"编队航渡";case 23->"战术执行";
            case 11,18->"航渡";
            case 12,16->"攻击";case 13,20->"脱离";case 14->"盘旋";case 19->"空投";default->"进近";
        };
    }
    private static Map<UUID,Row> snapshot(ServerLevel l){
        
        lastSample=l.getGameTime();
        Map<UUID,Row> rows=new LinkedHashMap<>();
        parked.values().removeIf(r->l.hasChunkAt(BlockPos.containing(r.x(),r.y(),r.z())) && l.getEntity(r.id())==null);
        for(var r:parked.values())rows.put(r.id(),new Row(r.id(),r.kind(),r.label(),"缓存 · "+r.state(),
                r.x(),r.y(),r.z(),r.tx(),r.tz(),r.radius(),r.group(),r.slot(),r.ready(),r.stand()));
        for(var v:UnitRegistry.all(l)){
            UUID id=v.getUUID();
            parked.remove(id);rows.remove(id);
            if(!v.isAlive() || !reportable(v.position()))continue;
            var t=AutoLandController.task(v);
            var c=home(v);
            var a=AircraftCatalog.identify(v);
            boolean transport=AirdropManager.isC130Public(v);
            String label=transport?"C-130":a==null?v.getType().getDescription().getString():a.name();
            Kind kind=(a==null && !transport || t!=null && !t.isUnmannedCas)
                    ?Kind.CONTACT:transport?Kind.TRANSPORT:Kind.PLANE;
            boolean ok=t==null && ready(c);
            String state=t!=null?phase(t):ok?"待命":"占用";
            if(t!=null && t.standby && !t.returnToBase && !t.recallRequested && t.phase==11){
                state+=pictures.containsKey(id) && pictures.get(id).confirmed?" · 空域净空":" · 未确认";
            }else pictures.remove(id);
            if(t!=null && !t.returnToBase && !t.recallRequested && t.tacticalMode!=null && t.tacticalMode!=TacticalAttackEngine.TacticMode.NONE){
                String tag=switch(t.tacticalMode){
                    case CAP_ZONE -> "蓝圈空优";
                    case SEARCH_DESTROY_ZONE -> "红圈清剿";
                    case MQ9_ISR_RECON -> "侦察天眼";
                    case BOMBING_RUN_AB -> "拉线轰炸";
                    case CAS_ARMOR_PRIORITY -> "对地支援";
                    case GUNSHIP_PYLON -> "炮艇盘旋";
                    default -> "";
                };
                if(!tag.isEmpty())state+=" · "+tag;
            }
            if(t!=null && t.loadout!=null && t.loadout.mode()==AircraftCatalog.Q5_NUKE)state+=" · 核任务";
            if(KuangbiaoNukeManager.isQ5(v))state+=KuangbiaoNukeManager.isQ5Loaded(v)?" · 核备便":" · 未挂弹";
            if(transport)state+=AirdropManager.hasPayload(v)?" · 满舱":" · 空舱";
            Vec3 goal=t==null||t.strikeTarget==null?v.position():t.strikeTarget;
            if(t!=null && (t.returnToBase||t.recallRequested))goal=new Vec3(t.airport.touchdownX,70,t.airport.touchdownZ);
            boolean zoneTactic=t!=null && !t.returnToBase && !t.recallRequested && (
                    t.tacticalMode==TacticalAttackEngine.TacticMode.CAP_ZONE
                    || t.tacticalMode==TacticalAttackEngine.TacticMode.SEARCH_DESTROY_ZONE
                    || t.tacticalMode==TacticalAttackEngine.TacticMode.MQ9_ISR_RECON);
            int radius=t==null||t.returnToBase||t.recallRequested?0
                    :zoneTactic?(int)Math.round(Math.max(80.0,Math.min(450.0,t.tacticalRadius>0?t.tacticalRadius:200.0)))
                    :t.standby?120
                    :t.phase==14?(t.aircraft.drone()?205:175):0;
            String stand=c==null?"":UnitRegistry.stand(c.ap,c.stand);
            if(!reportable(goal))continue;
            var row=new Row(id,kind,clip(label,128),state,v.getX(),v.getY(),v.getZ(),
                    goal.x,goal.z,radius,t==null || t.formationId==null?NONE:t.formationId,
                    t==null?0:t.formationSlot,ok,stand);
            rows.put(id,row);
            if(ok)parked.put(id,row);
        }
        Map<String,Row> byStand=new HashMap<>();
        for(var r:rows.values())if(!r.stand().isEmpty())byStand.put(r.stand(),r);
        for(var ap:AirportConfig.getAirports())for(var h:ap.hangars){
            String key=UnitRegistry.stand(ap,h);
            Row plane=byStand.get(key);
            String state=plane==null?(UnitRegistry.reserved(l,ap,h)?"预约":"空 / 未知"):plane.state().startsWith("缓存")?"缓存":plane.label();
            Row row=fixed(key,Kind.STAND,ap.name+"·"+h.id,state,h.parkX,ap.touchdownY,h.parkZ,
                    plane!=null && plane.ready(),key);
            rows.put(row.id(),row);
        }
        pictures.keySet().retainAll(rows.keySet());
        if(rows.size()>1024){
            var sorted=rows.values().stream().sorted(Comparator.comparing(r->r.kind()==Kind.CONTACT)).limit(1024).toList();
            rows.clear();for(var r:sorted)rows.put(r.id(),r);
        }
        return rows;
    }
    static void tick(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var l=e.getServer().overworld();
        long now=l.getGameTime();
        if(now%10==0){
            permits.entries.values().removeIf(permit->permit.expiry()<now);
            for(var plane:List.copyOf(UnitRegistry.all(l))){
                var t=AutoLandController.task(plane);
                if(t!=null && t.standby && t.strikeTarget!=null && !t.returnToBase && !t.recallRequested && t.phase==11)airClear(l,t);
                else pictures.remove(plane.getUUID());
            }
        }
        for(var world:e.getServer().getAllLevels()){
            C2WorldState.get(world).restore(world);
            if(now%100==0)UnitRegistry.audit(world);
        }
        if(now>=releaseAt && !survey.isEmpty()){
            survey.forEach(id->ChunkForceLoadManager.release(l,id));survey.clear();
        }
        if(now%5!=0)return;
        viewers.entrySet().removeIf(en->{
            var v=en.getValue();
            v.passive.values().removeIf(t->t<now);
            if(v.until>=now)return false;
            clearPending(l,v);nuclear.cancel(en.getKey());return true;
        });
        if(viewers.isEmpty())return;
        if(now>=nextSurvey){
            List<Long> keys=AirportConfig.getAirports().stream().flatMap(ap->ap.hangars.stream())
                .map(h->ChunkForceLoadManager.key(h.parkX,h.parkZ)).distinct().toList();
            if(!keys.isEmpty()){
                var batch=new LinkedHashSet<Long>();
                for(int i=0;i<Math.min(12,keys.size());i++)batch.add(keys.get((surveyIndex+i)%keys.size()));
                surveyIndex=(surveyIndex+batch.size())%keys.size();
                survey.add(ChunkForceLoadManager.acquire(l,"survey",batch));
            }
            nextSurvey=now+120;releaseAt=now+65;
        }
        C2Policy.executeBatch(l.players(),p->{
            var v=viewers.get(p.getUUID());
            if(v==null || v.pending==null || now<v.due)return;
            if(now<v.due+60 && (v.pending.picks().stream().anyMatch(k->l.getEntity(k.id())==null)
                || v.pending.op()!=Op.RTB && !ChunkForceLoadManager.loaded(l,(int)Math.floor(v.pending.x()),(int)Math.floor(v.pending.z()))))return;
            try{
                if(v.interactiveUntil>=now && v.source==v.pending.source() && access(p,v.pending.source(),false))execute(p,v,v.pending);
                else v.notice="操作会话已失效";
            }catch(RuntimeException failure){
                v.notice="复核失败，已取消出击";
                SbwAutoLandMod.LOGGER.error("Deferred C2 command",failure);
            }finally{clearPending(l,v);}
        },players->broadcast(l,now,players));
    }
    private static int surveyIndex;
    private static void broadcast(ServerLevel l,long now,List<ServerPlayer> players){
        Map<UUID,Row> rows=null;
        for(var p:players){
            var v=viewers.get(p.getUUID());
            if(v==null || !(v.interactiveUntil>=now && access(p,v.source,false))
                && v.passive.keySet().stream().noneMatch(key->access(p,key,true)))continue;
            if(rows==null)rows=snapshot(l);
            boolean full=v.revision%60==0;
            List<Row> delta=rows.values().stream().filter(r->full||!r.equals(v.last.get(r.id()))).toList();
            List<UUID> removed=v.last.keySet().stream().filter(java.util.function.Predicate.not(rows::containsKey)).toList();
            var frame=new Frame(full?0:v.revision,++v.revision,now,delta,removed,nuclear.pending(p.getUUID(),now),v.notice,
                v.interactiveUntil>=now?v.source:0,v.authorization==null?NONE:v.authorization);
            NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(()->p),frame);
            v.notice="";v.last=rows;
        }
    }
    static void stop(ServerStoppingEvent e){
        permits.entries.clear();
        UnitRegistry.clear();AutoLandController.clearTasks();
        nuclear.clear();manual.clear();viewers.clear();parked.clear();pictures.clear();survey.clear();
        nextSurvey=releaseAt=0;
    }
}
