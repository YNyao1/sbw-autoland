package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import net.minecraft.world.level.Level;

@Mixin(Level.class)
public abstract class MissionLevelMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbw$protectState(CallbackInfoReturnable<Boolean> ci){
        if(EngagementPolicy.resolving())ci.setReturnValue(false);
    }
    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbw$protectBreak(net.minecraft.core.BlockPos p,boolean drop,net.minecraft.world.entity.Entity source,
                                 int flags,CallbackInfoReturnable<Boolean> ci){
        if(EngagementPolicy.resolving() || EngagementPolicy.guarded(source))ci.setReturnValue(false);
    }
    @Inject(method = {"removeBlockEntity","setBlockEntity"},at=@At("HEAD"),cancellable=true,require=2)
    private void sbw$protectData(CallbackInfo ci){
        if(EngagementPolicy.resolving())ci.cancel();
    }
}
