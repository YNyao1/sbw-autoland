package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;

/** Return manifest only. No target, attack phase, ordnance or drop instructions are serialized. */
final class C2WorldState extends SavedData {
    record Home(UUID actor,String base,String stand,long chunk, int mode, UUID cargo){
        Home(UUID actor,String base,String stand,long chunk){this(actor,base,stand,chunk,0,null);}
    }
    final Set<UUID> detach=new HashSet<>();
    void invalidate(UUID id){detach.add(id);setDirty();}
    boolean detachOnJoin(UUID id){boolean result=detach.remove(id);if(result)setDirty();return result;}
    final Map<UUID,Home> flights=new HashMap<>();
    final Map<UUID,UUID> waking=new HashMap<>();
    static C2WorldState get(ServerLevel level){
        return level.getDataStorage().computeIfAbsent(C2WorldState::load,C2WorldState::new,"sbw_c2");
    }
    static C2WorldState load(CompoundTag tag){
        var result=new C2WorldState();
        int version=tag.getInt("version");
        if(version<0 || version>2)throw new IllegalArgumentException("Unsupported sbw_c2 version "+version);
        var stale=tag.getList("detach",10);
        for(int i=0;i<stale.size();i++)if(stale.getCompound(i).hasUUID("id"))result.detach.add(stale.getCompound(i).getUUID("id"));
        ListTag list=tag.getList("returns",10);
        for(int i=0;i<list.size();i++){
            var t=list.getCompound(i);
            if(!t.hasUUID("id")||!t.hasUUID("owner"))continue;
            result.flights.put(t.getUUID("id"),new Home(t.getUUID("owner"),t.getString("base"),
                    t.getString("stand"),t.getLong("chunk"),version<2?0:t.getInt("mode"),
                version>=2 && t.hasUUID("cargo")?t.getUUID("cargo"):null));
        }
        return result;
    }
    public CompoundTag save(CompoundTag tag){
        tag.putInt("version",2);
        var stale=new ListTag();
        for(UUID id:detach){var entry=new CompoundTag();entry.putUUID("id",id);stale.add(entry);}
        tag.put("detach",stale);
        ListTag list=new ListTag();
        flights.forEach((id,home)->{
            var t=new CompoundTag();
            t.putUUID("id",id);
            t.putUUID("owner",home.actor);
            t.putString("base",home.base);
            t.putString("stand",home.stand);
            t.putLong("chunk",home.chunk);
            if(home.mode!=0)t.putInt("mode",home.mode);
            if(home.cargo!=null)t.putUUID("cargo",home.cargo);
            list.add(t);
        });
        tag.put("returns",list);
        return tag;
    }
    static void track(VehicleEntity v,AutoLandController.Task t){
        var data=get(t.missionLevel);
        long key=ChunkForceLoadManager.key(v.getX(),v.getZ());
        Home old=data.flights.get(t.aircraftId);
        if(old!=null && Objects.equals(old.cargo,AirdropManager.cargoId(v)) && old.chunk==key && old.actor.equals(t.commanderUuid)
                && old.stand.equals(t.hangar==null?"":t.hangar.id) && old.base.equals(UnitRegistry.airport(t.airport)))return;
        data.flights.put(t.aircraftId,new Home(t.commanderUuid,UnitRegistry.airport(t.airport),
                t.hangar==null?"":t.hangar.id,key,t.mode,AirdropManager.cargoId(v)));
        data.setDirty();
    }
    static void done(ServerLevel l,UUID id){
        var data=get(l);
        if(data.flights.remove(id)==null)return;
        data.retry.remove(id);
        UnitRegistry.release(l,id);
        ChunkForceLoadManager.release(l,data.waking.remove(id));
        data.setDirty();
    }
    static final class Recovery {
        long started=-1,next,release;
        int retries;
        boolean quarantined;
        boolean step(long tick,boolean present,Runnable acquire,Runnable renew,Runnable drop,
                     java.util.function.BooleanSupplier takeover){
            if(started<0)started=tick;
            if(present && tick>=next){
                if(takeover.getAsBoolean()){drop.run();return true;}
                next=tick+40;
            }
            if(release>0 && tick>=release){
                drop.run(); release=0;
                next=tick+Math.min(1200,40L<<Math.min(5,retries));
            }else if(release>0)renew.run();
            else if(tick>=next || retries==0){
                retries++; acquire.run();release=tick+Math.min(1800,240L*retries);
            }
            return false;
        }
    }
    private final Map<UUID,Recovery> retry=new LinkedHashMap<>();
    private boolean initialized;
    void isolate(ServerLevel l){
        initialized=true;
        flights.forEach((id,h)->{UnitRegistry.quarantine(l,id,h);retry.computeIfAbsent(id,k->new Recovery());});
    }
    void joined(ServerLevel l,UUID id){
        if(!flights.containsKey(id))return;
        UnitRegistry.quarantine(l,id,flights.get(id));
        retry.computeIfAbsent(id,k->new Recovery()).next=0;
    }
    void restore(ServerLevel l){
        if(!initialized)isolate(l);
        long now=l.getGameTime();
        if(now%2!=0)return;
        int budget=4;
        for(UUID id:List.copyOf(retry.keySet())){
            if(budget--<=0)break;
            Recovery r=retry.remove(id);
            Home h=flights.get(id);
            if(h==null)continue;
            VehicleEntity plane=l.getEntity(id) instanceof VehicleEntity v?v:null;
            boolean success=false;
            try{
                success=r.step(now,plane!=null,
                ()->waking.computeIfAbsent(id,k->ChunkForceLoadManager.acquire(l,"rtb/"+id,List.of(h.chunk))),
                ()->ChunkForceLoadManager.renew(l,waking.get(id)),
                ()->ChunkForceLoadManager.release(l,waking.remove(id)),
                ()->takeover(l,id,plane,h,r));
            }catch(RuntimeException ex){
                r.next=now+200;
                SbwAutoLandMod.LOGGER.error("Deferred safe recovery {}",id,ex);
            }finally{
                if(!success && flights.containsKey(id))retry.put(id,r);
            }
        }
    }
    private boolean takeover(ServerLevel l,UUID id,VehicleEntity v,Home home,Recovery r){
        if(AutoLandController.task(v)!=null)return true;
        AirdropManager.cancelDrop(v);
        v.setLoiterActive(false);
        if(AirdropManager.isC130Public(v))AirdropSortieManager.finishProtection(v);
        if(!v.isAlive()||v.isWreck()){done(l,id);return true;}
        if(!UnitRegistry.quarantine(l,id,home))return false;
        for(var ap:AirportConfig.getAirports())if(home.base.equals(UnitRegistry.airport(ap))){
            var h=ap.hangars.stream().filter(s->s.id.equals(home.stand)).findFirst().orElse(null);
            if(h==null && !home.stand.isEmpty())break;
            if(v.onGround()){
                if(h!=null && Math.hypot(v.getX()-h.parkX,v.getZ()-h.parkZ)<3){
                    v.setPower(0);done(l,id);return true;
                }
                if(h==null || !ap.bounds().contains(v.position()))break;
            }
            boolean aboard=v.getNthEntity(0) instanceof net.minecraft.server.level.ServerPlayer p
                && home.actor.equals(p.getUUID());
            return aboard?AutoLandController.recover(v,home.actor,ap,h):CasMissionManager.recover(v,home.actor,ap,h);
        }
        if(!r.quarantined)SbwAutoLandMod.LOGGER.warn("RTB isolated {} at unknown base/stand or off runway: {}",id,home);
        r.quarantined=true;
        return false;
    }
}
