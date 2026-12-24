package com.yn.sbwautoland;

import java.util.*;
import com.atsuishio.superbwarfare.data.vehicle.subdata.VehicleType;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerLevel;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;

final class UnitRegistry {
    private static final C2Policy.Dimensions<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>> locks=new C2Policy.Dimensions<>();
    private static C2Policy.Locks locks(ServerLevel l){return locks.in(l.dimension());}
    static void unload(net.minecraftforge.event.level.LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel l){
            locks.levels.remove(l.dimension());
            aircraft.remove(l);
            ChunkForceLoadManager.unload(l);
        }
    }
    static void load(net.minecraftforge.event.level.LevelEvent.Load event){
        if(event.getLevel() instanceof ServerLevel l)C2WorldState.get(l).isolate(l);
    }
    private static final Map<ServerLevel,Map<UUID,VehicleEntity>> aircraft=new IdentityHashMap<>();
    static void join(EntityJoinLevelEvent e) {
        if(!(e.getLevel() instanceof ServerLevel l) || !(e.getEntity() instanceof VehicleEntity v))return;
        C2WorldState.get(l).joined(l,v.getUUID());
        var type=v.getVehicleType();
        if(AirdropManager.isC130Public(v)||AircraftCatalog.identify(v)!=null
                || type==VehicleType.AIRPLANE || type==VehicleType.HELICOPTER || type==VehicleType.AIRSHIP)
            aircraft.computeIfAbsent(l,k->new HashMap<>()).put(v.getUUID(),v);
    }
    static void leave(EntityLeaveLevelEvent e){
        if(!(e.getLevel() instanceof ServerLevel))return;
        if(e.getEntity() instanceof VehicleEntity v){
            var task=AutoLandController.task(v);
            if(task!=null){
                AirdropManager.cancelDrop(v);
                AirdropSortieManager.finishProtection(v);
                AutoLandController.forgetTask(task.vehicleId);
                CasMissionManager.cleanupPilot(task.vehicleId,"Aircraft unloaded");
                AirdropSortieManager.cleanupPilot(task.vehicleId,"Aircraft unloaded");
            }
            var reason=v.getRemovalReason();
            if(reason!=null && reason.shouldDestroy() )C2WorldState.done((ServerLevel)e.getLevel(),v.getUUID());
        }
        var index=aircraft.get(e.getLevel());
        if(index!=null)index.remove(e.getEntity().getUUID(),e.getEntity());
    }
    static Collection<VehicleEntity> all(ServerLevel l){return aircraft.getOrDefault(l,Map.of()).values();}
    static String airport(AirportConfig.Airport ap){return ap.type+"/"+ap.touchdownX+"/"+ap.touchdownZ;}
    static String stand(AirportConfig.Airport ap, AirportConfig.Airport.Hangar h){
        return airport(ap)+"/"+(h==null?"runway":h.id);
    }
    static boolean busy(Entity e){return e.level() instanceof ServerLevel l && locks(l).busy("v/"+e.getUUID());}
    static boolean reserved(ServerLevel level,AirportConfig.Airport ap,AirportConfig.Airport.Hangar h){return locks(level).busy(stand(ap,h));}
    static boolean reserveCargo(UUID job,VehicleEntity plane,UUID car){
        var ap=AirportConfig.getAirport(AirdropSortieManager.defaultAirbaseIndex());
        if(ap==null || car==null || car.equals(plane.getUUID()))return false;
        var h=CasMissionManager.parkedHangar(ap,plane);
        return locks((ServerLevel)plane.level()).reserve(job,"v/"+car,"v/"+plane.getUUID(),"bay/"+plane.getUUID(),stand(ap,h));
    }
    static boolean reserveFlight(VehicleEntity v, AirportConfig.Airport ap,AirportConfig.Airport.Hangar h){
        UUID id=v.getUUID(), cargo=AirdropManager.cargoId(v);
        if(busy(v) || AutoLandController.hasActiveTask(v.getId())
                || h!=null && AutoLandController.isHangarReserved((ServerLevel)v.level(),ap,h))return false;
        var original=CasMissionManager.parkedHangar(ap,v);
        String departure=original==null?stand(ap,h):stand(ap,original);
        return locks((ServerLevel)v.level()).reserve(id,"v/"+id,stand(ap,h),departure,"bay/"+id,"v/"+(cargo==null?id:cargo));
    }
    static boolean transfer(ServerLevel l,UUID job,VehicleEntity v,AirportConfig.Airport ap,AirportConfig.Airport.Hangar h){
        UUID id=v.getUUID(),car=AirdropManager.cargoId(v);
        return car!=null && locks(l).transfer(job,id,"v/"+id,"v/"+car,"bay/"+id,stand(ap,h));
    }
    static boolean quarantine(ServerLevel l,UUID id,C2WorldState.Home h){
        return locks(l).reserve(id,"v/"+id,"bay/"+id,h.base()+"/"+(h.stand().isEmpty()?"runway":h.stand()),
            "v/"+(h.cargo()==null?id:h.cargo()));
    }
    static void release(ServerLevel l,UUID owner){locks(l).release(owner);}
    static void audit(ServerLevel level){
        // Persisted recovery records intentionally quarantine stands until handoff or confirmed destruction.
        var live=new HashSet<>(C2WorldState.get(level).flights.keySet());
        for(var plane:List.copyOf(all(level))){
            var task=AutoLandController.task(plane);
            if(task!=null)live.add(task.aircraftId);
        }
        locks(level).retain(live);
    }
    static void clear(){locks.levels.clear();aircraft.clear();}
}
