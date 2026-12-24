package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.client.overlay.VehicleHudOverlay;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = VehicleHudOverlay.class, remap = false)
public abstract class KuangbiaoHudMixin {
    @Redirect(method = "renderWeaponInfo(Lnet/minecraft/client/gui/GuiGraphics;Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;II)V",
            at = @At(value = "INVOKE", target = "Lcom/atsuishio/superbwarfare/data/gun/GunData;countBackupAmmo(Lnet/minecraft/world/entity/Entity;)I"), require = 1)
    private int sbwautoland$mountCapacity(GunData gun, Entity supplier) {
        return "sbw_autoland.kuangbiao".equals(gun.get(GunProp.NAME)) ? 1 : gun.countBackupAmmo(supplier);
    }
}
