package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.yn.sbwautoland.AirdropManager;
import com.yn.sbwautoland.CargoTetherState;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VehicleEntity.class, remap = false)
public abstract class CargoVehicleMixin implements CargoTetherState {
    @Shadow private int interpolationSteps;
    @Unique
    private static final EntityDataAccessor<Integer> sbwautoland$carrierId =
            SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.INT);
    @Unique
    private static final EntityDataAccessor<Float> sbwautoland$slideProgress =
            SynchedEntityData.defineId(VehicleEntity.class, EntityDataSerializers.FLOAT);

    @Inject(method = "defineSynchedData()V", at = @At("RETURN"), require = 1, remap = true)
    private void sbwautoland$defineCargoData(CallbackInfo ci) {
        Entity cargo = (Entity) (Object) this;
        cargo.getEntityData().define(sbwautoland$carrierId, NO_CARRIER);
        cargo.getEntityData().define(sbwautoland$slideProgress, 0.0f);
    }

    @Override
    public int sbwautoland$getCarrierId() {
        return ((Entity) (Object) this).getEntityData().get(sbwautoland$carrierId);
    }

    @Override
    public float sbwautoland$getSlideProgress() {
        return ((Entity) (Object) this).getEntityData().get(sbwautoland$slideProgress);
    }

    @Override
    public void sbwautoland$setTether(int carrierId, float slideProgress) {
        Entity cargo = (Entity) (Object) this;
        cargo.getEntityData().set(sbwautoland$slideProgress, slideProgress);
        cargo.getEntityData().set(sbwautoland$carrierId, carrierId);
    }

    @Inject(method = "onSyncedDataUpdated(Lnet/minecraft/network/syncher/EntityDataAccessor;)V", at = @At("RETURN"), require = 1, remap = true)
    private void sbwautoland$onTetherChanged(EntityDataAccessor<?> key, CallbackInfo ci) {
        if (key != sbwautoland$carrierId) return;
        Entity cargo = (Entity) (Object) this;
        cargo.noPhysics = sbwautoland$getCarrierId() != NO_CARRIER;
        if (cargo.noPhysics) {
            cargo.setDeltaMovement(Vec3.ZERO);
            cargo.setOnGround(false);
            cargo.resetFallDistance();
        }
        else if (cargo.level().isClientSide) interpolationSteps = 0;
    }

    @Inject(method = "move(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true, require = 1, remap = true)
    private void sbwautoland$blockPhysicalMoveVanilla(MoverType mover, Vec3 movement, CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) {
            Entity cargo = (Entity) (Object) this;
            cargo.setOnGround(false);
            cargo.resetFallDistance();
            ci.cancel();
        }
    }

    @Inject(method = "vMove(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true, require = 1, remap = false)
    private void sbwautoland$blockPhysicalMove(MoverType mover, Vec3 movement, CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) {
            Entity cargo = (Entity) (Object) this;
            cargo.setOnGround(false);
            cargo.resetFallDistance();
            ci.cancel();
        }
    }

    @Inject(method = "vCollide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockObbMove(Vec3 motion, CallbackInfoReturnable<Vec3> cir) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) cir.setReturnValue(Vec3.ZERO);
    }

    @Inject(method = "setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true, require = 1, remap = true)
    private void sbwautoland$blockPhysicsVelocity(Vec3 velocity, CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER && velocity.lengthSqr() != 0.0) ci.cancel();
    }

    @Inject(method = "canBeCollidedWith()Z", at = @At("HEAD"), cancellable = true, require = 1, remap = true)
    private void sbwautoland$disableVanillaCollision(CallbackInfoReturnable<Boolean> cir) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) cir.setReturnValue(false);
    }

    // A mounted driver can still run the track engine from baseTick.travel.
    // While tied down, only the carrier anchor controls the cargo's motion.
    @Inject(method = "travel()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$skipCargoEngine(CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) ci.cancel();
    }

    @Inject(method = "handleClientSync()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$useCarrierPosition(CallbackInfo ci) {
        Entity cargo = (Entity) (Object) this;
        if (cargo.level().isClientSide && sbwautoland$getCarrierId() >= 0
                && cargo.level().getEntity(sbwautoland$getCarrierId()) instanceof VehicleEntity) {
            AirdropManager.alignClientCargo(cargo);
            ci.cancel();
        }
    }
}
