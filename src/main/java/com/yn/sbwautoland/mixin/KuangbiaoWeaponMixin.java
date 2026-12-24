package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.yn.sbwautoland.ClientBridge;
import com.yn.sbwautoland.KuangbiaoNukeManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.util.UUID;

/** The native weapon bar selects the named weapon. Physical inventory is the mounted bomb. */
@Mixin(value = VehicleEntity.class, remap = false)
public abstract class KuangbiaoWeaponMixin {
    @Unique private long sbwautoland$lastNukeClickTick = -100L;

    @Unique
    private boolean sbwautoland$selected(VehicleEntity self, int seat) {
        return seat == 0 && KuangbiaoNukeManager.isQ5(self) && "Kuangbiao".equals(self.getGunName(seat));
    }

    @Unique
    private boolean sbwautoland$selected(VehicleEntity self, LivingEntity living) {
        return living != null && KuangbiaoNukeManager.isQ5(self) && sbwautoland$selected(self, self.getSeatIndex(living));
    }

    @Unique
    private boolean sbwautoland$loaded(VehicleEntity self) {
        return self.m_9236_().f_46443_ ? ClientBridge.mounted(self.m_19879_())
                : KuangbiaoNukeManager.isQ5Loaded(self);
    }

    @Unique
    private void sbwautoland$release(VehicleEntity self, LivingEntity living) {
        if (!self.m_9236_().f_46443_ && living instanceof ServerPlayer sp && self.getSeatIndex(sp) == 0) {
            long now = self.m_9236_().m_46467_();
            if (now - sbwautoland$lastNukeClickTick >= 10L) {
                sbwautoland$lastNukeClickTick = now;
                KuangbiaoNukeManager.handleManualRelease(sp);
            }
        }
    }

    @Inject(method = "vehicleShoot(Lnet/minecraft/world/entity/LivingEntity;Ljava/util/UUID;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$interceptKuangbiaoShoot(LivingEntity living, UUID uuid, Vec3 targetPos, CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (!sbwautoland$selected(self, living)) return;
        ci.cancel();
        sbwautoland$release(self, living);
    }

    @Inject(method = "vehicleShoot(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/String;Ljava/util/UUID;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$interceptNamedShot(LivingEntity living, String name, UUID uuid, Vec3 pos, CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (!KuangbiaoNukeManager.isQ5(self) || !"Kuangbiao".equals(name)) return;
        ci.cancel();
        if (sbwautoland$selected(self, living)) sbwautoland$release(self, living);
    }

    @Inject(method = "vehicleShoot(Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/String;Lnet/minecraft/world/phys/Vec3;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$interceptNamedShotWithoutUuid(LivingEntity living, String name, Vec3 targetPos, CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (!KuangbiaoNukeManager.isQ5(self) || !"Kuangbiao".equals(name)) return;
        ci.cancel();
        if (sbwautoland$selected(self, living)) sbwautoland$release(self, living);
    }

    @Inject(method = "canShoot(Lnet/minecraft/world/entity/LivingEntity;)Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$canShoot(LivingEntity living, CallbackInfoReturnable<Boolean> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (sbwautoland$selected(self, living)) {
            cir.setReturnValue(!self.isWreck() && sbwautoland$loaded(self) && !self.m_20096_());
        }
    }

    @Inject(method = "getAmmoCount(Lnet/minecraft/world/entity/LivingEntity;)I", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$ammoByLiving(LivingEntity living, CallbackInfoReturnable<Integer> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (sbwautoland$selected(self, living)) cir.setReturnValue(sbwautoland$loaded(self) ? 1 : 0);
    }

    @Inject(method = "getAmmoCount(I)I", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$ammoBySeat(int seat, CallbackInfoReturnable<Integer> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (sbwautoland$selected(self, seat)) cir.setReturnValue(sbwautoland$loaded(self) ? 1 : 0);
    }

    @Inject(method = "getAmmoCount(Ljava/lang/String;)I", at = @At("HEAD"), cancellable = true, require = 1)
    private void sbwautoland$ammoByName(String name, CallbackInfoReturnable<Integer> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (KuangbiaoNukeManager.isQ5(self) && "Kuangbiao".equals(name)) cir.setReturnValue(sbwautoland$loaded(self) ? 1 : 0);
    }

    @Inject(method = {"firstPersonAmmoComponent(Lcom/atsuishio/superbwarfare/data/gun/GunData;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/network/chat/Component;",
                      "thirdPersonAmmoComponent(Lcom/atsuishio/superbwarfare/data/gun/GunData;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/network/chat/Component;"},
            at = @At("HEAD"), cancellable = true, require = 2)
    private void sbwautoland$ammoHud(GunData gun, Player player, CallbackInfoReturnable<Component> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (sbwautoland$selected(self, player)) {
            cir.setReturnValue(Component.m_237113_("狂飙一号 " + (sbwautoland$loaded(self) ? "1/1" : "0/1")));
        }
    }
}
