package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.yn.sbwautoland.AirdropManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.function.Predicate;

@Mixin(value = Level.class, remap = false, priority = 900)
public abstract class CargoLevelMixin {
    // EntityGetter.m_183134_ uses a composed predicate, while ashvehicle's
    // platform queries use the default one. Filter both kinds of vehicle query
    // before any resulting entity AABB becomes a collision shape.
    @Inject(method = "m_6249_(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At("RETURN"), require = 1)
    private void sbwautoland$excludeCargoFromVehicleSearch(Entity source, AABB box,
            Predicate<? super Entity> predicate, CallbackInfoReturnable<List<Entity>> cir) {
        if (!(source instanceof VehicleEntity || source instanceof Player)
                && !(source == null && predicate == EntitySelector.f_185987_)) return;
        List<Entity> nearby = cir.getReturnValue();
        boolean sourceIsCargo = AirdropManager.isCargoCollisionParticipant(source);
        nearby.removeIf(entity -> AirdropManager.isCargoCollisionParticipant(entity)
                || (sourceIsCargo && entity instanceof VehicleEntity));
    }
}
