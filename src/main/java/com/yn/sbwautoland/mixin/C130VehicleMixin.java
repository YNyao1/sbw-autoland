package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.yn.sbwautoland.C130FlightTuning;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VehicleEntity.class, remap = false)
public abstract class C130VehicleMixin {
    @Inject(method = "getMouseSensitivity()D", at = @At("RETURN"), cancellable = true, require = 1)
    private void sbwautoland$c130MouseSensitivity(CallbackInfoReturnable<Double> cir) {
        if (com.yn.sbwautoland.SbwAutoLandConfig.enableC130FlightTuning()
                && C130FlightTuning.isC130((VehicleEntity) (Object) this)) {
            cir.setReturnValue(C130FlightTuning.MOUSE_SENSITIVITY);
        }
    }
}
