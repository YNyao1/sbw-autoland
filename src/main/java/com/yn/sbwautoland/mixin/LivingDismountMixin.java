package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.AirdropManager;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LivingEntity.class, remap = false)
public abstract class LivingDismountMixin {
    @Inject(method = "m_8127_()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$blockStopRiding(CallbackInfo ci) {
        if (AirdropManager.isDismountLocked((LivingEntity) (Object) this)) ci.cancel();
    }
}
