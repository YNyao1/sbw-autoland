package com.yn.sbwautoland.mixin;

import com.yn.sbwautoland.EngagementPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;
import com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleDestroyUtils;

@Mixin(value = VehicleDestroyUtils.class, remap = false)
public abstract class MissionVehicleMixin {
    @Inject(method = "vehicleExplosion",at=@At("HEAD"),cancellable=true,require=1)
    private static void sbw$protectWreck(com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity v,
            com.atsuishio.superbwarfare.data.vehicle.subdata.DestroyInfo info,CallbackInfo ci){
        if(EngagementPolicy.guarded(v))ci.cancel();
    }
}
