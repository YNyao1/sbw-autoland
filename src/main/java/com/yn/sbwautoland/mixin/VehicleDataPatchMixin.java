package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.data.ObjectToList;
import com.atsuishio.superbwarfare.data.vehicle.DefaultVehicleData;
import com.atsuishio.superbwarfare.data.vehicle.VehicleData;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Use the registry id: DefaultVehicleData.copy() serializes away its transient id. */
@Mixin(value = VehicleData.class, remap = false)
public abstract class VehicleDataPatchMixin {
    @Shadow @Final public String id;
    @Unique private DefaultVehicleData sbwautoland$patchedData;
    @Unique private static volatile JsonObject sbwautoland$definition;

    @Inject(method = "getDefault(Ljava/lang/String;)Lcom/atsuishio/superbwarfare/data/vehicle/DefaultVehicleData;",
            at = @At("RETURN"), require = 1)
    private static void sbwautoland$patchDefault(String id, CallbackInfoReturnable<DefaultVehicleData> cir) {
        DefaultVehicleData data = cir.getReturnValue();
        if (!data.isDefaultData) sbwautoland$patch(id, data);
    }

    @Inject(method = "compute()Lcom/atsuishio/superbwarfare/data/vehicle/DefaultVehicleData;",
            at = @At("RETURN"), require = 1)
    private void sbwautoland$patchComputed(CallbackInfoReturnable<DefaultVehicleData> cir) {
        DefaultVehicleData data = cir.getReturnValue();
        if (sbwautoland$patchedData != data) {
            sbwautoland$patch(id, data);
            sbwautoland$patchedData = data;
        }
    }

    @Unique
    private static void sbwautoland$patch(String id, DefaultVehicleData data) {
        if (!"dragonrise_reforge:q5".equals(id) && !"dragonrise_reforge:f14".equals(id)) return;
        boolean tuneFlight = com.yn.sbwautoland.SbwAutoLandConfig.enableDragonRiseFlightTuning();
        boolean enableNuke = com.yn.sbwautoland.SbwAutoLandConfig.enableKuangbiaoNuke();
        synchronized (data) {
            JsonObject engine = data.getEngineInfo();
            if ("dragonrise_reforge:f14".equals(id)) {
                if (tuneFlight) {
                    engine.addProperty("Increment", 1.0);
                    engine.addProperty("LiftSpeed", 1.45);
                }
                return;
            }
            if (tuneFlight) {
                engine.addProperty("SpeedRate", 1.25);
                engine.addProperty("LiftSpeed", 1.45);
                engine.addProperty("Increment", 1.2);
                engine.addProperty("PitchSpeed", 1.25);
                engine.addProperty("YawSpeed", 1.25);
                engine.addProperty("RollSpeed", 1.25);
            }
            if (!enableNuke) return;
            VehicleDataFieldsMixin fields = (VehicleDataFieldsMixin) (Object) data;
            JsonObject definition = sbwautoland$readWeapon();
            if (!definition.equals(fields.sbwautoland$getWeapons().get("Kuangbiao"))) {
                var weapons = new HashMap<>(fields.sbwautoland$getWeapons());
                weapons.put("Kuangbiao", definition.deepCopy());
                fields.sbwautoland$setWeapons(weapons);
                fields.sbwautoland$setProcessedWeapons(null);
            }
            List<SeatInfo> seats = data.seats();
            if (!seats.isEmpty() && !seats.get(0).weapons().contains("Kuangbiao")) {
                var names = new ArrayList<>(seats.get(0).weapons());
                names.add("Kuangbiao");
                ((SeatInfoWeaponsMixin) (Object) seats.get(0)).sbwautoland$setWeapons(new ObjectToList<>(names));
            }
        }
    }

    @Unique
    private static JsonObject sbwautoland$readWeapon() {
        // Read the same definition shipped in the datapack without relying on its priority.
        if (sbwautoland$definition != null) return sbwautoland$definition;
        try (var stream = com.yn.sbwautoland.SbwAutoLandMod.class.getResourceAsStream("/assets/sbw_autoland/kuangbiao_weapon.json")) {
            if (stream == null) throw new IllegalStateException("Missing Kuangbiao weapon definition");
            sbwautoland$definition = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            return sbwautoland$definition;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot load Kuangbiao weapon definition", e);
        }
    }
}
