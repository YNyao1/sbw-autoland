package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.AirdropManager;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Entity.class, remap = false)
public abstract class CargoEntityMixin {
    @Inject(method = "m_8127_()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockStopRiding(CallbackInfo ci) {
        if (AirdropManager.isDismountLocked((Entity) (Object) this)) ci.cancel();
    }

    @Inject(method = "m_6038_()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockRemoveVehicle(CallbackInfo ci) {
        if (AirdropManager.isDismountLocked((Entity) (Object) this)) ci.cancel();
    }

    // Vanilla startRiding calls stopRiding and then unconditionally writes the new mount.
    @Inject(method = "m_7998_(Lnet/minecraft/world/entity/Entity;Z)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockVehicleChange(Entity mount, boolean force, CallbackInfoReturnable<Boolean> cir) {
        Entity entity = (Entity) (Object) this;
        if (AirdropManager.isDismountLocked(entity)) cir.setReturnValue(false);
    }

    @Inject(method = "m_7334_(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$skipPush(Entity other, CallbackInfo ci) {
        if (AirdropManager.ignoresCargoCollision((Entity) (Object) this, other)) ci.cancel();
    }

    @Inject(method = "m_7337_(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$skipCollision(Entity other, CallbackInfoReturnable<Boolean> cir) {
        if (AirdropManager.ignoresCargoCollision((Entity) (Object) this, other)) cir.setReturnValue(false);
    }
}
