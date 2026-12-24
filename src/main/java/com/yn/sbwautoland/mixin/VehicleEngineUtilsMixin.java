package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleEngineUtils;
import com.yn.sbwautoland.AutoLandController;
import com.yn.sbwautoland.C130FlightTuning;
import com.yn.sbwautoland.KuangbiaoNukeManager;
import net.minecraft.world.entity.EntityType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = VehicleEngineUtils.class, remap = false)
public class VehicleEngineUtilsMixin {

    @Inject(method = "aircraftEngine(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lcom/atsuishio/superbwarfare/data/vehicle/subdata/EngineInfo$Aircraft;)V",
            at = @At("HEAD"), require = 1, remap = false)
    private static void sbwAutoLand$tuneC130Flight(VehicleEntity vehicle, EngineInfo.Aircraft engineInfo, CallbackInfo ci) {
        C130FlightTuning.apply(vehicle, engineInfo);
        if (!com.yn.sbwautoland.SbwAutoLandConfig.enableDragonRiseFlightTuning()) return;
        // SBW caches the deserialized EngineInfo and reads its fields at this call's HEAD.
        if (KuangbiaoNukeManager.isQ5(vehicle)) {
            engineInfo.setSpeedRate(1.25f);
            engineInfo.setLiftSpeed(1.45f);
            engineInfo.setIncrement(1.2f);
            engineInfo.setPitchSpeed(1.25f);
            engineInfo.setYawSpeed(1.25f);
            engineInfo.setRollSpeed(1.25f);
            // Native liftOffset -= .0005 while the plane is nose-down but still rising.
            // Prevent sustained negative lift when levelling off after a climb.
            if (vehicle.getLiftOffset() < -0.0005f) vehicle.setLiftOffset(-0.0005f);
        } else if ("dragonrise_reforge:f14".equals(EntityType.getKey(vehicle.getType()).toString())) {
            engineInfo.setIncrement(1.0f);
            engineInfo.setLiftSpeed(1.45f);
        }
    }

    @Inject(method = "aircraftLoiter", at = @At("HEAD"), cancellable = true, require = 1, remap = false)
    private static void sbwAutoLand$onAircraftLoiter(VehicleEntity vehicle, CallbackInfo ci) {
        // Suppress vanilla circular loiter whenever our AutoLand / Racetrack / Taxi / Takeoff task is active
        if (AutoLandController.hasActiveTask(vehicle.getId())) {
            ci.cancel();
        }
    }

    @Inject(method = "aircraftEngine(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lcom/atsuishio/superbwarfare/data/vehicle/subdata/EngineInfo$Aircraft;)V", at = @At("TAIL"), require = 1, remap = false)
    private static void sbwAutoLand$afterAircraftEngine(VehicleEntity vehicle, EngineInfo.Aircraft engineInfo, CallbackInfo ci) {
        // Runs EVERY tick both in air AND on ground (unlike aircraftLoiter which is skipped when onGround() == true!)
        AutoLandController.tick(vehicle);
        AutoLandController.postEngineTick(vehicle);
    }
}
