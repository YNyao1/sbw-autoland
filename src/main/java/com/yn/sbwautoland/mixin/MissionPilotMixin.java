package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import net.minecraft.server.level.ChunkMap;

@Mixin(value = ChunkMap.class, remap = false)
public abstract class MissionPilotMixin {
    // Mission pilots use only budgeted moving region tickets, never a vanilla player view radius.
    @Inject(method = "m_140329_",at=@At("HEAD"),cancellable=true,require=1)
    private void sbw$skipPilot(net.minecraft.server.level.ServerPlayer p,CallbackInfoReturnable<Boolean> ci){
        if(EngagementPolicy.missionPilot(p))ci.setReturnValue(true);
    }
}
