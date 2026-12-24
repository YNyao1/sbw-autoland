package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleMotionUtils;
import com.yn.sbwautoland.AirdropManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.function.Predicate;

@Mixin(value = VehicleMotionUtils.class, remap = false)
public abstract class CargoMotionMixin {
    // Each path starts by checking the owner, so a tethered vehicle cannot push another entity.
    @Inject(method = {"preventStacking(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "supportEntities(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "crushEntities(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "collideBlocks(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "handleVehicleMoveOnDragonTeeth(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V"},
            at = @At("HEAD"), cancellable = true, require = 5)
    private static void sbwautoland$skipTetheredPhysics(VehicleEntity vehicle, CallbackInfo ci) {
        if (com.yn.sbwautoland.EngagementPolicy.controlled(vehicle) || AirdropManager.isCargoTethered(vehicle)) ci.cancel();
    }

    // SBW performs four typed entity searches which bypass Level.m_6249_.
    // Filter the actual searches before stacking, support or crush can apply
    // forces, including when the candidate is a passenger of the cargo.
    @Redirect(method = {"preventStacking(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "supportEntities(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V",
            "crushEntities(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)V"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;m_142425_(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"),
            require = 4)
    private static <T extends Entity> List<T> sbwautoland$excludeCargoFromMotionSearch(Level level,
            EntityTypeTest<Entity, T> type, AABB box, Predicate<? super T> predicate, VehicleEntity vehicle) {
        return level.m_142425_(type, box, candidate -> !AirdropManager.ignoresCargoCollision(vehicle, candidate)
                && predicate.test(candidate));
    }

    @Inject(method = "handleEntityObbCollision(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lnet/minecraft/world/entity/Entity;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$skipObbPair(VehicleEntity vehicle, Entity other, CallbackInfo ci) {
        if (AirdropManager.ignoresCargoCollision(vehicle, other)) ci.cancel();
    }

    @Inject(method = "terrainCompact(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Ljava/util/List;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void sbwautoland$skipTerrainPhysics(VehicleEntity vehicle, List<Vec3> wheels, CallbackInfo ci) {
        if (com.yn.sbwautoland.EngagementPolicy.controlled(vehicle) || AirdropManager.isCargoTethered(vehicle)) ci.cancel();
    }
}
