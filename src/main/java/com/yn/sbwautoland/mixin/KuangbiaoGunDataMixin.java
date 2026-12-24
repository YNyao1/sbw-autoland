package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.data.gun.GunData;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A Kuangbiao can only be mounted with the custom cradle or item interaction. */
@Mixin(value = GunData.class, remap = false)
public abstract class KuangbiaoGunDataMixin {
    @Unique private boolean sbwautoland$isKuangbiao() {
        return com.yn.sbwautoland.SbwAutoLandConfig.enableKuangbiaoNuke()
                && "sbw_autoland.kuangbiao".equals(((GunData) (Object) this).getDefault().getName());
    }
    @Inject(method = "shouldStartReloading(Lnet/minecraft/world/entity/Entity;)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$noReload(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (sbwautoland$isKuangbiao()) cir.setReturnValue(false);
    }
    @Inject(method = "startReload()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$noReloadStart(CallbackInfo ci) {
        if (sbwautoland$isKuangbiao()) ci.cancel();
    }
    @Inject(method = "reloadAmmo(Lnet/minecraft/world/entity/Entity;Z)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$noNativeReload(Entity entity, boolean partial, CallbackInfo ci) {
        if (sbwautoland$isKuangbiao()) ci.cancel();
    }
    @Inject(method = "countBackupAmmo(Lnet/minecraft/world/entity/Entity;)I", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$noNativeReserve(Entity entity, CallbackInfoReturnable<Integer> cir) {
        if (sbwautoland$isKuangbiao()) cir.setReturnValue(0);
    }
}
