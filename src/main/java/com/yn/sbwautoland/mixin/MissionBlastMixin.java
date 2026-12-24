package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import net.minecraft.world.level.Explosion;

@Mixin(Explosion.class)
public abstract class MissionBlastMixin {
    @Inject(method = {"explode()V","finalizeExplosion(Z)V"}, at=@At("HEAD"), cancellable=true, require=2)
    private void sbw$MissionBlastMixin(CallbackInfo ci){
        if(EngagementPolicy.deny((net.minecraft.world.level.Explosion)(Object)this))ci.cancel();
    }
}
