package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.scores.Team;

import java.util.List;

/**
 * IFF transponder: holding or carrying it in the inventory identifies the carrier and their vehicle as friendly.
 * Also honours vanilla scoreboard teams (two entities on the same team never damage each other).
 */
public class IffIdentifierItem extends Item {
    public IffIdentifierItem(Properties props) {
        super(props);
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

    /** Vanilla scoreboard team check (resolving unmanned aircraft / fake pilots to their commander). */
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
        tooltip.add(Component.literal("放在背包 / 主手 / 副手即可生效：友方识别（IFF）"));
        tooltip.add(Component.literal("佩戴者与其驾驶载具免疫友军空袭与「狂飙一号」"));
        tooltip.add(Component.literal("原版计分板同队成员同样免伤"));
    }
}
