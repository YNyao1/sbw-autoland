package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.data.gun.DefaultGunData;
import com.atsuishio.superbwarfare.data.vehicle.DefaultVehicleData;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.Map;

@Mixin(value = DefaultVehicleData.class, remap = false)
public interface VehicleDataFieldsMixin {
    @Accessor("weapons") Map<String, JsonObject> sbwautoland$getWeapons();
    @Accessor("weapons") void sbwautoland$setWeapons(Map<String, JsonObject> value);
    @Accessor("processedWeapons") void sbwautoland$setProcessedWeapons(Map<String, DefaultGunData> value);
}
