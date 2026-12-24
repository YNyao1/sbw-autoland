package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import net.minecraft.world.level.Explosion;

@Mixin(value = Explosion.class, remap = false)
public abstract class MissionBlastMixin {
    @Inject(method = {"m_46061_()V","m_46075_(Z)V"}, at=@At("HEAD"), cancellable=true, require=2)
    private void sbw$MissionBlastMixin(CallbackInfo ci){
        if(EngagementPolicy.deny((net.minecraft.world.level.Explosion)(Object)this))ci.cancel();
    }
}
