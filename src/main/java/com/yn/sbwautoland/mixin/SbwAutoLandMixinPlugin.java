package com.yn.sbwautoland.mixin;

import net.minecraftforge.fml.loading.LoadingModList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Conditional Mixin loader for optional mod integrations.
 * <p>
 * IMPORTANT: Never touch ForgeConfig or MC/mod business classes here; only use
 * {@link LoadingModList} and string checks.
 */
public final class SbwAutoLandMixinPlugin implements IMixinConfigPlugin {
    private static final Logger LOGGER = LogManager.getLogger("sbw_autoland");

    public static final String DRAGONRISE_MOD_ID = "dragonrise_reforge";

    public static final Set<String> DRAGONRISE_GATED_MIXINS = Set.of(
            "com.yn.sbwautoland.mixin.VehicleDataPatchMixin",
            "com.yn.sbwautoland.mixin.VehicleDataFieldsMixin",
            "com.yn.sbwautoland.mixin.SeatInfoWeaponsMixin",
            "com.yn.sbwautoland.mixin.SwingWingClientMixin",
            "com.yn.sbwautoland.mixin.KuangbiaoWeaponMixin",
            "com.yn.sbwautoland.mixin.KuangbiaoGunDataMixin",
            "com.yn.sbwautoland.mixin.KuangbiaoHudMixin"
    );

    private boolean dragonRisePresent;

    @Override
    public void onLoad(String mixinPackage) {
        LoadingModList modList = LoadingModList.get();
        this.dragonRisePresent = modList != null && modList.getModFileById(DRAGONRISE_MOD_ID) != null;
        if (!this.dragonRisePresent) {
            LOGGER.info("[SBW AutoLand] Optional mod '{}' not detected; skipping {} DragonRise/Kuangbiao mixins (16 core mixins remain active).",
                    DRAGONRISE_MOD_ID, DRAGONRISE_GATED_MIXINS.size());
        } else {
            LOGGER.info("[SBW AutoLand] Optional mod '{}' detected; enabling all {} DragonRise/Kuangbiao mixins.",
                    DRAGONRISE_MOD_ID, DRAGONRISE_GATED_MIXINS.size());
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return shouldApplyMixin(mixinClassName, this.dragonRisePresent);
    }

    public static boolean shouldApplyMixin(String mixinClassName, boolean dragonRiseLoaded) {
        if (DRAGONRISE_GATED_MIXINS.contains(mixinClassName)) {
            return dragonRiseLoaded;
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
