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
        if (entity.m_19880_().contains(KuangbiaoNukeManager.TAG_IFF_FRIENDLY)) return true;
        if (entity.getPersistentData().m_128471_(KuangbiaoNukeManager.TAG_IFF_FRIENDLY)) return true;
        if (entity instanceof LivingEntity living) {
            if (living.m_21205_().m_41720_() instanceof IffIdentifierItem) return true;
            if (living.m_21206_().m_41720_() instanceof IffIdentifierItem) return true;
            for (ItemStack armor : living.m_6168_()) {
                if (armor.m_41720_() instanceof IffIdentifierItem) return true;
            }
        }
        if (entity instanceof Player player) {
            var inv = player.m_150109_();
            for (int i = 0; i < inv.m_6643_(); i++) {
                if (inv.m_8020_(i).m_41720_() instanceof IffIdentifierItem) return true;
            }
            for (ItemStack st : inv.f_35975_) {
                if (st.m_41720_() instanceof IffIdentifierItem) return true;
            }
        }
        for (Entity passenger : entity.m_20197_()) {
            if (hasIdentifier(passenger)) return true;
        }
        return false;
    }

    private static Entity resolveTeamOwner(Entity e) {
        if (e == null) return null;
        if (e instanceof VehicleEntity v) {
            Entity cmd = CasMissionManager.getCommander(v.m_19879_());
            if (cmd != null) return cmd;
            cmd = AirdropSortieManager.getCommander(v.m_19879_());
            if (cmd != null) return cmd;
            Entity driver = v.getNthEntity(0);
            if (driver != null) return resolveTeamOwner(driver);
        }
        if (e.m_20202_() instanceof VehicleEntity mount) {
            Entity cmd = CasMissionManager.getCommander(mount.m_19879_());
            if (cmd != null) return cmd;
            cmd = AirdropSortieManager.getCommander(mount.m_19879_());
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
            Team ta = ownerA.m_5647_();
            Team tb = ownerB.m_5647_();
            return ta != null && ta == tb;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("放在背包 / 主手 / 副手即可生效：友方识别（IFF）"));
        tooltip.add(Component.m_237113_("佩戴者与其驾驶载具免疫友军空袭与「狂飙一号」"));
        tooltip.add(Component.m_237113_("原版计分板同队成员同样免伤"));
    }
}
