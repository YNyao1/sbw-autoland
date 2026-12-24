package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import com.atsuishio.superbwarfare.tools.CustomExplosion;

@Mixin(value = CustomExplosion.class, remap = false)
public abstract class MissionCustomBlastMixin {
    @Inject(method = {"explode()V", "finalizeExplosion(Z)V"}, at = @At("HEAD"), cancellable = true, require = 2, remap = true)
    private void sbw$MissionCustomBlastVanilla(CallbackInfo ci){
        if(EngagementPolicy.deny((net.minecraft.world.level.Explosion)(Object)this))ci.cancel();
    }

    @Inject(method = {"explodeBlocks()V", "processBlockList(Ljava/util/Collection;)V"}, at = @At("HEAD"), cancellable = true, require = 2, remap = false)
    private void sbw$MissionCustomBlastMixin(CallbackInfo ci){
        if(EngagementPolicy.deny((net.minecraft.world.level.Explosion)(Object)this))ci.cancel();
    }
}
