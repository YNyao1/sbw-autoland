package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.tools.InventoryTool;
import com.yn.sbwautoland.SbwInfiniteAmmoBoxItem;
import net.minecraft.core.NonNullList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = InventoryTool.class, remap = false)
public abstract class SbwInfiniteAmmoMixin {
    @Inject(method = "hasCreativeAmmoBox(Lnet/minecraftforge/items/IItemHandler;)Z",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void sbwautoland$handlerInfiniteAmmo(IItemHandler handler, CallbackInfoReturnable<Boolean> cir) {
        if (SbwInfiniteAmmoBoxItem.hasInHandler(handler)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "hasCreativeAmmoBox(Lnet/minecraft/core/NonNullList;)Z",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void sbwautoland$listInfiniteAmmo(NonNullList<ItemStack> items, CallbackInfoReturnable<Boolean> cir) {
        if (SbwInfiniteAmmoBoxItem.hasInList(items)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "hasCreativeAmmoBox(Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void sbwautoland$entityInfiniteAmmo(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (SbwInfiniteAmmoBoxItem.hasOnEntity(entity)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "hasCreativeAmmoBoxForVehicle(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;)Z",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void sbwautoland$vehicleInfiniteAmmo(VehicleEntity vehicle, CallbackInfoReturnable<Boolean> cir) {
        if (SbwInfiniteAmmoBoxItem.hasOnVehicle(vehicle)) {
            cir.setReturnValue(true);
        }
    }
}
