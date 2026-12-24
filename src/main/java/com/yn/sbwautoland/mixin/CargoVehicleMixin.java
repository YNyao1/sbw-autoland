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
            SynchedEntityData.m_135353_(VehicleEntity.class, EntityDataSerializers.f_135028_);
    @Unique
    private static final EntityDataAccessor<Float> sbwautoland$slideProgress =
            SynchedEntityData.m_135353_(VehicleEntity.class, EntityDataSerializers.f_135029_);

    @Inject(method = "m_8097_()V", at = @At("RETURN"), require = 1)
    private void sbwautoland$defineCargoData(CallbackInfo ci) {
        Entity cargo = (Entity) (Object) this;
        cargo.m_20088_().m_135372_(sbwautoland$carrierId, NO_CARRIER);
        cargo.m_20088_().m_135372_(sbwautoland$slideProgress, 0.0f);
    }

    @Override
    public int sbwautoland$getCarrierId() {
        return ((Entity) (Object) this).m_20088_().m_135370_(sbwautoland$carrierId);
    }

    @Override
    public float sbwautoland$getSlideProgress() {
        return ((Entity) (Object) this).m_20088_().m_135370_(sbwautoland$slideProgress);
    }

    @Override
    public void sbwautoland$setTether(int carrierId, float slideProgress) {
        Entity cargo = (Entity) (Object) this;
        cargo.m_20088_().m_135381_(sbwautoland$slideProgress, slideProgress);
        cargo.m_20088_().m_135381_(sbwautoland$carrierId, carrierId);
    }

    @Inject(method = "m_7350_(Lnet/minecraft/network/syncher/EntityDataAccessor;)V", at = @At("RETURN"), require = 1)
    private void sbwautoland$onTetherChanged(EntityDataAccessor<?> key, CallbackInfo ci) {
        if (key != sbwautoland$carrierId) return;
        Entity cargo = (Entity) (Object) this;
        cargo.f_19794_ = sbwautoland$getCarrierId() != NO_CARRIER;
        if (cargo.f_19794_) {
            cargo.m_20256_(Vec3.f_82478_);
            cargo.m_6853_(false);
            cargo.m_183634_();
        }
        else if (cargo.m_9236_().f_46443_) interpolationSteps = 0;
    }

    @Inject(method = {"m_6478_(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            "vMove(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V"}, at = @At("HEAD"), cancellable = true, require = 2)
    private void sbwautoland$blockPhysicalMove(MoverType mover, Vec3 movement, CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) {
            Entity cargo = (Entity) (Object) this;
            cargo.m_6853_(false);
            cargo.m_183634_();
            ci.cancel();
        }
    }

    @Inject(method = "vCollide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockObbMove(Vec3 motion, CallbackInfoReturnable<Vec3> cir) {
        if (sbwautoland$getCarrierId() != NO_CARRIER) cir.setReturnValue(Vec3.f_82478_);
    }

    @Inject(method = "m_20256_(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockPhysicsVelocity(Vec3 velocity, CallbackInfo ci) {
        if (sbwautoland$getCarrierId() != NO_CARRIER && velocity.m_82556_() != 0.0) ci.cancel();
    }

    @Inject(method = "m_5829_()Z", at = @At("HEAD"), cancellable = true, require = 1)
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
        if (cargo.m_9236_().f_46443_ && sbwautoland$getCarrierId() >= 0
                && cargo.m_9236_().m_6815_(sbwautoland$getCarrierId()) instanceof VehicleEntity) {
            AirdropManager.alignClientCargo(cargo);
            ci.cancel();
        }
    }
}
