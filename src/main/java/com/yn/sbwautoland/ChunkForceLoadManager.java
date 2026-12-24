package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;

/** Transient level-31 region tickets. Never touches the world's persisted /forceload list. */
final class ChunkForceLoadManager {
    private static final TicketType<Long> TYPE=TicketType.m_9462_("sbw_autoland:c2",Long::compare);
    private static final Map<ServerLevel,World> worlds=new IdentityHashMap<>();
    private static final class World {
        final ServerLevel level;
        final Set<Long> centers=new HashSet<>(), live=new HashSet<>(), cleanup=new HashSet<>();
        final LinkedHashSet<Long> urgent=new LinkedHashSet<>(),normal=new LinkedHashSet<>(),survey=new LinkedHashSet<>();
        final C2Policy.Budget budget;
        World(ServerLevel l){level=l;budget=new C2Policy.Budget(SbwAutoLandConfig.maxForceLoadedChunks(),this::change);}
        void change(long key,boolean on){
            if(on){centers.add(key);normal.add(key);}
            else{
                centers.remove(key);urgent.remove(key);normal.remove(key);survey.remove(key);
                if(live.remove(key))remove(key);
            }
        }
        void remove(long key){
            try{
                level.m_7726_().m_8438_(TYPE,new ChunkPos(key),2,key);
                cleanup.remove(key);
            }catch(RuntimeException failure){
                cleanup.add(key);
                SbwAutoLandMod.LOGGER.error("Region ticket removal deferred {}",key,failure);
            }
        }
        void pump(){
            for(long key:List.copyOf(cleanup))remove(key);
            if(!cleanup.isEmpty())return;
            for(int n=0;n<4;n++){
                var q=!urgent.isEmpty()?urgent:!normal.isEmpty()?normal:survey;
                if(q.isEmpty())return;
                long key=q.iterator().next();
                try{level.m_7726_().m_8387_(TYPE,new ChunkPos(key),2,key);}
                catch(RuntimeException failure){
                    remove(key);
                    SbwAutoLandMod.LOGGER.error("Region ticket activation failed {}",key,failure);
                    return;
                }
                live.add(key);q.remove(key);
            }
        }
    }
    static UUID acquire(ServerLevel level,String owner,Collection<Long> keys){
        World w=worlds.computeIfAbsent(level,World::new);
        boolean low=owner.equals("survey");
        boolean fast=owner.startsWith("flight/") || owner.startsWith("rtb") || owner.startsWith("ace/");
        int cap = SbwAutoLandConfig.maxForceLoadedChunks();
        int limit = low ? Math.max(64, (int) (cap * 0.6)) : cap;
        if(!w.cleanup.isEmpty() || !C2Policy.fits(w.centers,keys,limit))return null;
        var id=w.budget.acquire(owner,keys,level.m_46467_());
        if(id!=null)for(long k:keys){
            if(w.live.contains(k))continue;
            if(fast){w.normal.remove(k);w.survey.remove(k);w.urgent.add(k);}
            else if(low && w.normal.remove(k))w.survey.add(k);
            else if(!low && w.survey.remove(k))w.normal.add(k);
        }
        return id;
    }
    static boolean ready(ServerLevel level,UUID id){
        var w=worlds.get(level);
        return w!=null && w.budget.ready(id,w.live);
    }
    static boolean loaded(ServerLevel l,int x,int z){return l.m_7726_().m_7131_(x>>4,z>>4)!=null;}
    static int floor(ServerLevel l,int x,int z){
        return loaded(l,x,z)?l.m_6924_(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,x,z):l.m_151558_();
    }
    static boolean follow(com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity v,AutoLandController.Task task){
        var l=task.missionLevel;
        double x=v.m_20185_(),z=v.m_20189_();
        long center=key(x,z);
        var velocity=v.m_20184_();
        double speed=Math.hypot(velocity.f_82479_,velocity.f_82481_);
        double dx=velocity.f_82479_/Math.max(.01,speed),dz=velocity.f_82481_/Math.max(.01,speed);
        if(task.center!=center || task.corridor==null || l.m_46467_()>=task.nextProbe){
            Set<Long> keys=new LinkedHashSet<>();
            keys.add(center);
            if(speed>.05){
                keys.add(key(x+dx*16,z+dz*16));
                if(!v.m_20096_()){
                    keys.add(key(x+dx*32,z+dz*32));
                    for(int d=64;d<=128;d+=32)keys.add(key(x+dx*d,z+dz*d));
                }
            }
            UUID next=acquire(l,"flight/"+task.aircraftId,keys);
            if(next==null)next=acquire(l,"flight/"+task.aircraftId,List.of(center,key(x+dx*16,z+dz*16)));
            if(next==null)return false;
            release(l,task.corridor);task.corridor=next;task.center=center;task.nextProbe=l.m_46467_()+20;
        }
        renew(l,task.corridor);
        return speed<.05 || loaded(l,(int)Math.floor(x+dx*10),(int)Math.floor(z+dz*10));
    }
    static boolean sightline(ServerLevel l,net.minecraft.world.phys.Vec3 from,net.minecraft.world.phys.Vec3 to){
        double x=to.f_82479_-from.f_82479_,z=to.f_82481_-from.f_82481_;
        int n=1+(int)(Math.hypot(x,z)/4);
        if(n>512)return false;
        for(int i=0;i<=n;i++){
            int a=(int)Math.floor(from.f_82479_+x*i/n),b=(int)Math.floor(from.f_82481_+z*i/n);
            if(!loaded(l,a-4,b-4)||!loaded(l,a+4,b+4)||!loaded(l,a-4,b+4)||!loaded(l,a+4,b-4))return false;
        }
        return true;
    }
    static void unload(ServerLevel l){
        var w=worlds.remove(l);if(w!=null)w.budget.expire(Long.MAX_VALUE);
    }
    static UUID airport(ServerLevel level,AirportConfig.Airport ap, Long... extra){
        Set<Long> keys=new HashSet<>();
        Collections.addAll(keys,extra);
        for(var h:ap.hangars) keys.add(key(h.parkX,h.parkZ));
        keys.add(key(ap.touchdownX,ap.touchdownZ));
        return acquire(level,"stands",keys);
    }
    static long key(double x,double z){return ChunkPos.m_45589_((int)Math.floor(x)>>4,(int)Math.floor(z)>>4);}
    static UUID around(ServerLevel l,String owner,double x,double z,int r){
        Set<Long> keys=new HashSet<>();
        for(int i=-r;i<=r;i++) for(int j=-r;j<=r;j++) keys.add(key(x+16*i,z+16*j));
        return acquire(l,owner,keys);
    }
    static void renew(ServerLevel l,UUID... ids){
        if(!worlds.containsKey(l))return;
        for(UUID id:ids) if(id!=null)worlds.get(l).budget.renew(id,l.m_46467_());
    }
    static void release(ServerLevel l,UUID id){
        if(id!=null && worlds.containsKey(l))worlds.get(l).budget.release(id);
    }
    static void tick(TickEvent.ServerTickEvent e){
        if(e.phase==TickEvent.Phase.END)worlds.forEach((l,b)->{b.budget.expire(l.m_46467_());b.pump();});
    }
    static void stop(ServerStoppingEvent e){
        worlds.values().forEach(b->b.budget.expire(Long.MAX_VALUE));
        worlds.clear();
    }
}
