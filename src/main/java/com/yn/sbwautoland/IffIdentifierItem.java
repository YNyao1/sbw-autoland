package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Team;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import java.util.List;

/**
 * IFF transponder: holding or carrying it in the inventory (including maid/NPC item-handler backpacks),
 * or right-clicking any vehicle/maid/fake-player/entity with it, identifies the target as friendly.
 * Also honours vanilla scoreboard teams (two entities on the same team never damage each other).
 */
public class IffIdentifierItem extends Item {
    public IffIdentifierItem(Properties props) {
        super(props);
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        Player player = event.getEntity();
        if (player == null || !(player.getMainHandItem().getItem() instanceof IffIdentifierItem)) return;
        Entity target = event.getTarget();
        if (target == null) return;
        if (!event.getLevel().isClientSide) {
            boolean marked = target.getTags().contains(KuangbiaoNukeManager.TAG_IFF_FRIENDLY)
                    || target.getPersistentData().getBoolean(KuangbiaoNukeManager.TAG_IFF_FRIENDLY);
            if (marked) {
                target.removeTag(KuangbiaoNukeManager.TAG_IFF_FRIENDLY);
                target.getPersistentData().remove(KuangbiaoNukeManager.TAG_IFF_FRIENDLY);
                player.displayClientMessage(Component.literal(
                        "§e[IFF] 已取消 " + target.getDisplayName().getString() + " 的友军标记（未带 IFF 将视为敌方目标）。"), true);
            } else {
                target.addTag(KuangbiaoNukeManager.TAG_IFF_FRIENDLY);
                target.getPersistentData().putBoolean(KuangbiaoNukeManager.TAG_IFF_FRIENDLY, true);
                player.displayClientMessage(Component.literal(
                        "§a[IFF] 已将 " + target.getDisplayName().getString() + " 标记为友军（免疫友军空袭与「狂飙一号」）。"), true);
            }
        }
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
    }

    public static boolean hasIdentifier(Entity entity) {
        if (entity == null) return false;
        if (entity.getTags().contains(KuangbiaoNukeManager.TAG_IFF_FRIENDLY)) return true;
        if (entity.getPersistentData().getBoolean(KuangbiaoNukeManager.TAG_IFF_FRIENDLY)) return true;
        if (entity instanceof LivingEntity living) {
            if (living.getMainHandItem().getItem() instanceof IffIdentifierItem) return true;
            if (living.getOffhandItem().getItem() instanceof IffIdentifierItem) return true;
            for (ItemStack armor : living.getArmorSlots()) {
                if (armor.getItem() instanceof IffIdentifierItem) return true;
            }
        }
        if (entity instanceof Player player) {
            var inv = player.getInventory();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (inv.getItem(i).getItem() instanceof IffIdentifierItem) return true;
            }
            for (ItemStack st : inv.armor) {
                if (st.getItem() instanceof IffIdentifierItem) return true;
            }
        } else {
            // Supports Touhou Little Maid / NPC / vehicle backpacks via Forge IItemHandler capability.
            boolean inCap = entity.getCapability(ForgeCapabilities.ITEM_HANDLER).map(handler -> {
                int slots = Math.min(handler.getSlots(), 64);
                for (int i = 0; i < slots; i++) {
                    if (handler.getStackInSlot(i).getItem() instanceof IffIdentifierItem) return true;
                }
                return false;
            }).orElse(false);
            if (inCap) return true;
        }
        for (Entity passenger : entity.getPassengers()) {
            if (hasIdentifier(passenger)) return true;
        }
        return false;
    }

    private static Entity resolveTeamOwner(Entity e) {
        if (e == null) return null;
        if (e instanceof VehicleEntity v) {
            Entity cmd = CasMissionManager.getCommander(v.getId());
            if (cmd != null) return cmd;
            cmd = AirdropSortieManager.getCommander(v.getId());
            if (cmd != null) return cmd;
            Entity driver = v.getNthEntity(0);
            if (driver != null) return resolveTeamOwner(driver);
        }
        if (e.getVehicle() instanceof VehicleEntity mount) {
            Entity cmd = CasMissionManager.getCommander(mount.getId());
            if (cmd != null) return cmd;
            cmd = AirdropSortieManager.getCommander(mount.getId());
            if (cmd != null) return cmd;
        }
        return e;
    }

    /** Vanilla scoreboard team check (also protects an unmanned aircraft's commander and shared-owner assets). */
    public static boolean sameTeam(Entity a, Entity b) {
        if (a == null || b == null || a == b) return false;
        Entity ownerA = resolveTeamOwner(a);
        Entity ownerB = resolveTeamOwner(b);
        if (ownerA == null || ownerB == null) return false;
        if (ownerA == ownerB) return true;
        try {
            Team ta = ownerA.getTeam();
            Team tb = ownerB.getTeam();
            return ta != null && ta == tb;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("放在背包 / 主手 / 副手（含女仆背包与假人）即可生效：友方识别（IFF）"));
        tooltip.add(Component.literal("手持右键载具 / 女仆 / 假人 / 生物可直接切换友军标记"));
        tooltip.add(Component.literal("佩戴者与其驾驶载具免疫友军空袭与「狂飙一号」，无 IFF 将视为敌军"));
    }
}
