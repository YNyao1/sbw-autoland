package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.client.model.entity.VehicleModelInstance;
import com.atsuishio.superbwarfare.client.renderer.entity.GeoVehicleRenderer;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.yn.sbwautoland.AircraftGearPose;
import com.yn.sbwautoland.KuangbiaoClientRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Map;
import java.util.WeakHashMap;

@Mixin(value = GeoVehicleRenderer.class, remap = false)
public abstract class SwingWingClientMixin {
    @Unique private static final Map<VehicleEntity, float[]> sbwautoland$SWEEP_STATE = new WeakHashMap<>();

    @Inject(method = "transformCustomModelPart(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lcom/atsuishio/superbwarfare/client/model/entity/VehicleModelInstance;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
            at = @At("TAIL"), require = 1)
    private void sbwautoland$applySwingWing(VehicleEntity vehicle, VehicleModelInstance model,
                                            PoseStack poseStack, float entityYaw, float partialTick, CallbackInfo ci) {
        ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(vehicle.m_6095_());
        if (id == null || !"dragonrise_reforge".equals(id.m_135827_())) return;
        String path = id.m_135815_();
        if ("f14".equals(path) || "q5".equals(path)) {
            // The native renderer has already applied the additive idle/gear animation. Override
            // these exact gear bones from their bind pose regardless of resource-pack priority.
            AircraftGearPose.apply(model, path, vehicle.getSynchedGearRot());
        }
        if (!"f14".equals(path) && !"su24m".equals(path)) return;
        Vec3 vel = vehicle.m_20184_();
        double speed = Math.hypot(vel.f_82479_, vel.f_82481_);
        float target = vehicle.m_20096_() || !vehicle.getGearUp() ? 0f :
                Mth.m_14036_((float) ((speed - 0.45) / 0.85), 0f, 1f);
        float now = vehicle.f_19797_ + partialTick;
        float[] state = sbwautoland$SWEEP_STATE.computeIfAbsent(vehicle, unused -> new float[]{target, now});
        float elapsed = Math.max(0, now - state[1]);
        state[0] += (target - state[0]) * (1f - (float) Math.exp(-elapsed / 12f));
        state[1] = now;
        float sweep = state[0];
        if (Math.abs(sweep - target) < 0.002f) sweep = target;
        state[0] = sweep;
        if ("f14".equals(path)) {
            // Use DragonRise's highspeed_on Bedrock angles, then convert using SBM's real convention.
            AircraftGearPose.setRotation(model.getBone("bone4"), -1.90883f * sweep, 47.54283f * sweep, 1.47946f * sweep);
            AircraftGearPose.setRotation(model.getBone("bone3"), -1.90883f * sweep, -47.54283f * sweep, -1.47946f * sweep);
        } else {
            AircraftGearPose.setRotation(model.getBone("3"), 0, 55f * sweep, 0);
            AircraftGearPose.setRotation(model.getBone("4"), 0, -55f * sweep, 0);
            AircraftGearPose.setRotation(model.getBone("guajia2"), 0, -55f * sweep, 0);
            AircraftGearPose.setRotation(model.getBone("guajia"), 0, 55f * sweep, 0);
        }
    }

    @Inject(method = "renderCustomPart(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lcom/atsuishio/superbwarfare/client/model/entity/VehicleModelInstance;Lcom/mojang/blaze3d/vertex/PoseStack;FFLnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("TAIL"), require = 1)
    private void sbwautoland$renderQ5BellyNuke(VehicleEntity vehicle, VehicleModelInstance modelInstance,
                                               PoseStack poseStack, float entityYaw, float partialTick,
                                               MultiBufferSource buffer, int packedLight, CallbackInfo ci) {
        if (KuangbiaoClientRenderer.isQ5Loaded(vehicle.m_19879_())) {
            KuangbiaoClientRenderer.renderBellyBombInVehicleSpace(poseStack, buffer);
        }
    }
}
