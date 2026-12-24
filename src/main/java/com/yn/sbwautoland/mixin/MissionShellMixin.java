package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.projectile.CannonShellEntity;
import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = CannonShellEntity.class, remap = false)
public abstract class MissionShellMixin {
    @Inject(method = {"afterHitBlock","causeWPEffect","releaseClusterMunitions","releaseWp"},
            at=@At("HEAD"), cancellable=true, require=4)
    private void sbw$protectTerrain(CallbackInfo ci){
        CannonShellEntity shell=(CannonShellEntity)(Object)this;
        if(EngagementPolicy.guarded(shell)||EngagementPolicy.guarded(shell.m_19749_()))ci.cancel();
    }
}
