package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;

/** Mission effects only. Never instantiate third-party explosives or run explosion/block callbacks. */
public final class EngagementPolicy {
    private static final ThreadLocal<Integer> depth=ThreadLocal.withInitial(()->0);
    private static final String MARK="sbw_autoland:mission_damage";
    public static boolean resolving(){return depth.get()>0;}
    static boolean scoped(java.util.function.BooleanSupplier action){
        depth.set(depth.get()+1);
        try{return action.getAsBoolean();}finally{depth.set(depth.get()-1);}
    }
    public static boolean lockedSeat(VehicleEntity v){
        if(!(v.level() instanceof ServerLevel))return false;
        var t=AutoLandController.task(v);
        return t!=null && t.isUnmannedCas || AirdropManager.isCargoTethered(v);
    }
    public static void changedSeat(Entity e, VehicleEntity v){
        if(e instanceof net.minecraft.server.level.ServerPlayer p)C2Server.changedSeat(p,v);
    }
    public static boolean guarded(Entity e){
        return controlled(e) || e!=null && e.getPersistentData().getBoolean(MARK);
    }
    public static boolean controlled(Entity e){
        if(e==null || !(e.level() instanceof ServerLevel))return false;
        if(resolving() || UnitRegistry.busy(e) || e instanceof MissionPilotFakePlayer && missionPilot(e))return true;
        if(e instanceof VehicleEntity v && (AutoLandController.task(v)!=null ||
            AirdropManager.isCargoTethered(v) || AirdropManager.isChuteActive(v)))return true;
        var mount=e.getVehicle();
        return mount!=null && controlled(mount);
    }
    public static boolean missionPilot(Entity e){
        if(!(e instanceof MissionPilotFakePlayer p))return false;
        String name=p.getGameProfile().getName();
        return name.startsWith("CAS_Pilot_")||name.startsWith("Airdrop_Pilot_")||name.startsWith("RTB_");
    }
    static void projectile(net.minecraftforge.event.entity.EntityJoinLevelEvent event){
        if(event.getLevel() instanceof ServerLevel && event.getEntity() instanceof net.minecraft.world.entity.projectile.Projectile p
            && (resolving() || controlled(p) || controlled(p.getOwner())))event.setCanceled(true);
    }
    public static boolean deny(net.minecraft.world.level.Explosion x){
        return resolving() || guarded(x.getDirectSourceEntity()) || x.getDamageSource()!=null &&
            (guarded(x.getDamageSource().getEntity()) || guarded(x.getDamageSource().getDirectEntity())) ||
             x.getDirectSourceEntity() instanceof net.minecraft.world.entity.projectile.Projectile p && guarded(p.getOwner());
    }
    static void preventSecondaryBlast(net.minecraftforge.event.level.ExplosionEvent.Start event){
        if(event.getLevel() instanceof ServerLevel && deny(event.getExplosion()))event.setCanceled(true);
    }
    static void detonate(net.minecraftforge.event.level.ExplosionEvent.Detonate e){
        if(deny(e.getExplosion())){e.getAffectedBlocks().clear();e.getAffectedEntities().clear();}
    }
    static void destroy(net.minecraftforge.event.entity.living.LivingDestroyBlockEvent e){
        if(guarded(e.getEntity()))e.setCanceled(true);
    }
    static void grief(net.minecraftforge.event.entity.EntityMobGriefingEvent e){
        if(guarded(e.getEntity()))e.setResult(net.minecraftforge.eventbus.api.Event.Result.DENY);
    }
    static void place(net.minecraftforge.event.level.BlockEvent.EntityPlaceEvent e){
        if(resolving()||guarded(e.getEntity()))e.setCanceled(true);
    }
    private static boolean protectedCrew(Entity e){
        return e instanceof Player || e.getPassengers().stream().anyMatch(EngagementPolicy::protectedCrew);
    }
    static boolean target(Entity e){
        if(e==null || !e.isAlive() || e instanceof net.minecraft.world.entity.boss.wither.WitherBoss
            || e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon
            || e instanceof net.minecraft.world.entity.monster.Creeper
            || e instanceof net.minecraft.world.entity.monster.EnderMan
            || e instanceof net.minecraft.world.entity.monster.Silverfish)return false;
        boolean vehicle=e instanceof VehicleEntity;
        boolean friend=UnitRegistry.busy(e)||e.getTags().contains("c2_friendly") || e.getVehicle()!=null
                || IffIdentifierItem.hasIdentifier(e);
        if(vehicle){
            VehicleEntity v=(VehicleEntity)e;
            if(v.isWreck() || AutoLandController.task(v)!=null)return false;
            if(e.getPassengers().stream().anyMatch(EngagementPolicy::protectedCrew)
                    || AirdropManager.isCargoTethered(e) || AirdropManager.isChuteActive(e))return false;
            if(e.level() instanceof ServerLevel l){
                for(var a:AirportConfig.getAirports()) if(a.bounds().contains(e.position()))return false;
            }
        }
        return C2Policy.hostile(e instanceof Player,false,friend,
                vehicle?e.getTags().contains("c2_hostile"):e instanceof Enemy);
    }
    private static final String TYPE="c2_impact";
    static boolean damage(ServerLevel level,Entity source,Entity e,float amount){
        if(!target(e) || source==e || !(amount>0) || !Float.isFinite(amount))return false;
        if (IffIdentifierItem.sameTeam(source, e)) return false;
        // SBW also rejects null attacker == null last driver. Use the firing platform as cause.
        if(e instanceof VehicleEntity && source==null)return false;
        var registry=net.minecraft.core.registries.Registries.DAMAGE_TYPE;
        var key=net.minecraft.resources.ResourceKey.create(registry,new net.minecraft.resources.ResourceLocation("sbw_autoland",TYPE));
        var holder=level.registryAccess().registryOrThrow(registry).getHolderOrThrow(key);
        var hit=new net.minecraft.world.damagesource.DamageSource(holder,null,source);
        float before=e instanceof VehicleEntity v?v.getHealth():0;
        boolean accepted=scoped(()->e.hurt(hit,amount));
        if(e instanceof VehicleEntity v)accepted=vehicleResult(before,v.getHealth(),v.isWreck()||!v.isAlive());
        if(!accepted)return false;
        if(e instanceof VehicleEntity && (!e.isAlive() || ((VehicleEntity)e).isWreck()))
            e.getPersistentData().putBoolean(MARK,true);
        return true;
    }
    // SBW calls onHurt before returning Entity.hurt(), which returns false even after setHealth.
    static boolean vehicleResult(float before,float after,boolean destroyed){
        return before>0 && (destroyed || after<before);
    }
    static boolean impact(ServerLevel level,Vec3 point,double radius,float damage,Entity source){
        boolean success=false;
        double x=point.x,y=point.y,z=point.z;
        if(!Double.isFinite(x+y+z))return false;
        level.sendParticles(radius>=5?ParticleTypes.EXPLOSION:ParticleTypes.CRIT,x,y,z,5,1,1,1,0.05);
        for(Entity e:level.getEntities(null,new AABB(x-radius,y-radius,z-radius,x+radius,y+radius,z+radius))){
            if(!target(e))continue;
            double range=Math.sqrt(e.distanceToSqr(x,y,z));
            if(range<=radius){
                success|=damage(level,source,e,damage*(float)(1-0.75*range/radius));
            }
        }
        return success;
    }
}
