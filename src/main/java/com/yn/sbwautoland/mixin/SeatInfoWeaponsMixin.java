package com.yn.sbwautoland.mixin;

import com.atsuishio.superbwarfare.data.ObjectToList;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = SeatInfo.class, remap = false)
public interface SeatInfoWeaponsMixin {
    @Accessor("weapons") void sbwautoland$setWeapons(ObjectToList<String> weapons);
}
