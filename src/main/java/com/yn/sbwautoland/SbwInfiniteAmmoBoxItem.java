package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.item.gun.GunItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.NonNullList;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.items.IItemHandler;

import java.lang.reflect.Method;
import java.util.List;

/**
 * SBW 战术无限弹药箱（卓越前线全适配）：
 * - 右键女仆：直接挂载无限弹药模块（不占背包格，潜行右键取下返还），女仆手持任意 SBW 枪械无限备弹；
 * - 右键 SBW 载具：直接加装车载无限弹药箱（潜行右键卸下返还），主炮/机枪/导弹全武器无限备弹；
 * - 放进女仆背包/副手/饰品栏、玩家背包或载具仓库同样自动生效；佩戴了本弹药箱的女仆上车后，载具也同步享受无限弹药！
 */
public class SbwInfiniteAmmoBoxItem extends Item {
    private static final String INSTALLED_TAG = "sbw_autoland:infinite_ammo";
    private static volatile boolean taczInit = false;
    private static Class<?> taczIGunClass;
    private static Method taczGetDummyAmmo;
    private static Method taczSetDummyAmmo;
    private static Method taczGetCurrentAmmo;
    private static Method taczSetCurrentAmmo;

    public SbwInfiniteAmmoBoxItem(Properties props) {
        super(props);
    }

    public static boolean hasInHandler(IItemHandler handler) {
        if (handler == null || !SbwAutoLandConfig.enableInfiniteAmmoBox()) return false;
        int slots = handler.getSlots();
        for (int i = 0; i < slots; i++) {
            if (handler.getStackInSlot(i).m_41720_() instanceof SbwInfiniteAmmoBoxItem) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasInList(NonNullList<ItemStack> items) {
        if (items == null || !SbwAutoLandConfig.enableInfiniteAmmoBox()) return false;
        for (ItemStack stack : items) {
            if (stack.m_41720_() instanceof SbwInfiniteAmmoBoxItem) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasOnEntity(Entity entity) {
        if (entity == null || !SbwAutoLandConfig.enableInfiniteAmmoBox()) return false;
        if (entity instanceof VehicleEntity vehicle) {
            return hasOnVehicle(vehicle);
        }
        if (entity.getPersistentData().m_128471_(INSTALLED_TAG)) return true;
        if (entity instanceof LivingEntity living) {
            if (living.m_21205_().m_41720_() instanceof SbwInfiniteAmmoBoxItem
                    || living.m_21206_().m_41720_() instanceof SbwInfiniteAmmoBoxItem) {
                return true;
            }
        }
        if (entity instanceof Player player) {
            if (hasInList(player.m_150109_().f_35974_) || hasInList(player.m_150109_().f_35976_)) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasOnVehicle(VehicleEntity vehicle) {
        if (vehicle == null) return false;
        if (vehicle.getPersistentData().m_128471_(INSTALLED_TAG)) return true;
        if (hasInHandler(vehicle.getInventory())) return true;
        for (Entity passenger : vehicle.m_20197_()) {
            if (hasOnEntity(passenger)) return true;
        }
        return false;
    }

    private static void initTaczReflection() {
        if (taczInit) return;
        try {
            taczIGunClass = Class.forName("com.tacz.guns.api.item.IGun");
            taczGetDummyAmmo = taczIGunClass.getMethod("getDummyAmmoAmount", ItemStack.class);
            taczSetDummyAmmo = taczIGunClass.getMethod("setDummyAmmoAmount", ItemStack.class, int.class);
            taczGetCurrentAmmo = taczIGunClass.getMethod("getCurrentAmmoCount", ItemStack.class);
            taczSetCurrentAmmo = taczIGunClass.getMethod("setCurrentAmmoCount", ItemStack.class, int.class);
        } catch (Throwable ignored) {
            taczIGunClass = null;
        }
        taczInit = true;
    }

    /** 每 10 tick 为携带无限弹药箱的实体兜底补给主手 SBW / TaCZ 枪械备弹。 */
    public static void onLivingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity == null || entity.m_9236_().f_46443_) return;
        if (!SbwAutoLandConfig.enableInfiniteAmmoBox()) return;
        if (!(entity instanceof Player)) return;
        if ((entity.m_9236_().m_46467_() + entity.m_19879_()) % 10 != 0) return;
        if (!hasOnEntity(entity)) return;

        ItemStack main = entity.m_21205_();
        if (main.m_41619_()) return;

        // 1. SBW (卓越前线) 枪械兜底补弹（兼容消耗物品/能量的特殊武器）
        if (main.m_41720_() instanceof GunItem) {
            try {
                GunData gun = GunData.from(main);
                if (gun != null && !gun.reloading()) {
                    int mag = Math.max(1, gun.get(GunProp.MAGAZINE));
                    if (gun.ammo.get() <= 0) {
                        gun.ammo.set(mag);
                        gun.save();
                    }
                }
            } catch (Throwable ignored) {}
            return;
        }

        // 2. TaCZ (永恒枪械工坊) 枪械自动补给虚拟备弹（DummyAmmo），零依赖反射支持全部 TaCZ 枪械！
        initTaczReflection();
        if (taczIGunClass != null && taczIGunClass.isInstance(main.m_41720_())) {
            try {
                Object gunObj = main.m_41720_();
                int dummy = (Integer) taczGetDummyAmmo.invoke(gunObj, main);
                if (dummy < 200) {
                    taczSetDummyAmmo.invoke(gunObj, main, 999);
                }
                int cur = (Integer) taczGetCurrentAmmo.invoke(gunObj, main);
                if (cur <= 0 && dummy >= 999) {
                    // 防止首次拿到空弹匣枪时发呆
                    taczSetCurrentAmmo.invoke(gunObj, main, 1);
                }
            } catch (Throwable ignored) {}
        }
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        Player player = event.getEntity();
        ItemStack stack = player.m_21205_();
        if (!(stack.m_41720_() instanceof SbwInfiniteAmmoBoxItem)) return;
        if (!SbwAutoLandConfig.enableInfiniteAmmoBox()) return;

        Entity target = event.getTarget();
        if (!(target instanceof VehicleEntity)) return;

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.m_19078_(event.getLevel().f_46443_));
        if (event.getLevel().f_46443_ || !(player instanceof ServerPlayer sp)) return;

        boolean installed = target.getPersistentData().m_128471_(INSTALLED_TAG);
        String name = target.m_5446_().getString();
        if (player.m_6144_()) {
            if (!installed) {
                sp.m_213846_(Component.m_237113_("§e[SBW无限弹药箱] §f" + name + "§e 当前未加装无限弹药箱。"));
                return;
            }
            target.getPersistentData().m_128473_(INSTALLED_TAG);
            if (!sp.m_7500_()) {
                ItemStack refund = new ItemStack(ModItems.SBW_INFINITE_AMMO_BOX.get());
                if (!sp.m_36356_(refund)) sp.m_36176_(refund, false);
            }
            sp.m_284548_().m_5594_(null, target.m_20183_(), SoundEvents.f_11681_, SoundSource.PLAYERS, 0.8f, 0.85f);
            sp.m_213846_(Component.m_237113_("§e[SBW无限弹药箱] 已从 §f" + name + "§e 卸下无限弹药箱。"));
            return;
        }

        if (installed) {
            sp.m_213846_(Component.m_237113_("§b[SBW无限弹药箱] §f" + name + "§b 已加装无限弹药箱（全武器无限备弹）。潜行右键可卸下。"));
            return;
        }

        target.getPersistentData().m_128379_(INSTALLED_TAG, true);
        if (!sp.m_7500_()) {
            stack.m_41774_(1);
        }
        ServerLevel level = sp.m_284548_();
        level.m_5594_(null, target.m_20183_(), SoundEvents.f_11913_, SoundSource.PLAYERS, 0.9f, 1.25f);
        level.m_8767_(ParticleTypes.f_123747_, target.m_20185_(), target.m_20186_() + 1.1, target.m_20189_(),
                16, 0.45, 0.45, 0.45, 0.04);
        sp.m_213846_(Component.m_237113_("§a[SBW无限弹药箱] ✅ 已为 §f" + name + "§a 加装无限弹药箱！全部车载主炮/机枪/导弹无限备弹！"));
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("右键 SBW 载具：直接加装无限弹药（不占格子，永久生效）").m_130940_(ChatFormatting.GREEN));
        tooltip.add(Component.m_237113_("潜行 + 右键载具：卸下并返还弹药箱").m_130940_(ChatFormatting.YELLOW));
        tooltip.add(Component.m_237113_("也可放进玩家背包或载具仓库自动生效").m_130940_(ChatFormatting.AQUA));
        tooltip.add(Component.m_237113_("适配：卓越前线 (SBW) 全部枪械/载具 + TaCZ 全部枪械无限备弹").m_130940_(ChatFormatting.GOLD));
    }
}
