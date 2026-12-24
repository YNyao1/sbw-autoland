package com.yn.sbwautoland;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import java.util.List;

/**
 * 「狂飙一号核弹保养托架」部署与交互道具：
 * - 右键地面：放置一台保养托架（默认已放好一枚狂飙一号）
 * - 右键已有托架附近（或空手右键）：在托架与 16 格内强-5 机腹之间装挂 / 卸弹
 * - Shift + 右键（空手、手持托架或手持氢弹均可，点地面或对空都行）：回收拆除附近托架
 */
public class KuangbiaoCradleItem extends Item {
    public KuangbiaoCradleItem(Properties props) {
        super(props);
    }

    private static KuangbiaoNukeData.Cradle findTargetCradle(ServerLevel level, ServerPlayer player, double x, double y, double z, double range) {
        KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(level, x, y, z, range);
        if (near == null && player != null) {
            near = KuangbiaoNukeManager.findNearestCradle(level, player.m_20185_(), player.m_20186_(), player.m_20189_(), range);
        }
        return near;
    }

    private static void pickupCradle(ServerLevel level, ServerPlayer player, KuangbiaoNukeData.Cradle target) {
        KuangbiaoNukeManager.removeCradle(level, target);
        if (!player.m_7500_()) {
            ItemStack refund = new ItemStack(ModItems.KUANGBIAO_CRADLE.get());
            if (!player.m_36356_(refund)) {
                player.m_36176_(refund, false);
            }
        }
        player.m_5661_(Component.m_237113_("§e[狂飙一号] 已收回核弹保养托架 #" + target.id), true);
    }

    @Override
    public InteractionResult m_6225_(UseOnContext ctx) {
        Level level = ctx.m_43725_();
        if (level.f_46443_ || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (!(ctx.m_43723_() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }
        BlockPos clicked = ctx.m_8083_();
        BlockPos placePos = clicked.m_121945_(ctx.m_43719_());
        double px = placePos.m_123341_() + 0.5;
        double py = placePos.m_123342_();
        double pz = placePos.m_123343_() + 0.5;

        // Shift + Right-Click NEVER places a new cradle; always picks up the nearest cradle within 6.5 blocks
        if (player.m_6144_()) {
            KuangbiaoNukeData.Cradle near = findTargetCradle(serverLevel, player, px, py, pz, 6.5);
            if (near != null) {
                pickupCradle(serverLevel, player, near);
            } else {
                player.m_5661_(Component.m_237113_("§7[狂飙一号] 附近 6.5 格内没有可收回的核弹保养托架。"), true);
            }
            return InteractionResult.CONSUME;
        }

        KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(serverLevel, px, py, pz, 4.2);
        if (near != null) {
            KuangbiaoNukeManager.interactCradleMountToggle(player, serverLevel, near);
            return InteractionResult.CONSUME;
        }

        float yaw = Math.round(player.m_146908_() / 45.0f) * 45.0f;
        KuangbiaoNukeData.Cradle created = KuangbiaoNukeManager.placeCradle(serverLevel, px, py, pz, yaw);
        player.m_5661_(Component.m_237113_("§a[狂飙一号] 已部署核弹保养托架 #" + created.id
                + "（空手或持托架 Shift+右键即可收回，右键与 16 格内强-5 装挂/卸弹）。"), false);
        return InteractionResult.CONSUME;
    }

    /** Also allow Shift + Right-Click in air (when aiming straight at the 3D cradle model) to pick it up. */
    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (!level.f_46443_ && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp && sp.m_6144_()) {
            KuangbiaoNukeData.Cradle near = findTargetCradle(serverLevel, sp, sp.m_20185_(), sp.m_20186_(), sp.m_20189_(), 6.5);
            if (near != null) {
                pickupCradle(serverLevel, sp, near);
                return InteractionResultHolder.m_19090_(stack);
            }
        }
        return InteractionResultHolder.m_19098_(stack);
    }

    /** Allow empty hand or KuangbiaoBombItem to Shift+Right-Click ground near a cradle to pick it up, or empty-hand Right-Click to mount/unmount. */
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (event.getLevel().f_46443_ || !(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        ItemStack held = event.getItemStack();
        boolean isEmpty = held.m_41619_();
        boolean isBomb = held.m_150930_(ModItems.KUANGBIAO_BOMB.get());
        if (!isEmpty && !isBomb) return;

        BlockPos pos = event.getPos();
        double cx = pos.m_123341_() + 0.5;
        double cy = pos.m_123342_() + 1.0;
        double cz = pos.m_123343_() + 0.5;

        if (player.m_6144_()) {
            KuangbiaoNukeData.Cradle near = findTargetCradle(level, player, cx, cy, cz, 5.0);
            if (near != null) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
                pickupCradle(level, player, near);
            }
        } else if (isEmpty) {
            KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(level, cx, cy, cz, 3.5);
            if (near != null) {
                event.setCanceled(true);
                event.setCancellationResult(InteractionResult.CONSUME);
                KuangbiaoNukeManager.interactCradleMountToggle(player, level, near);
            }
        }
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("§6强-5 专属「狂飙一号」核弹保养与装挂托架"));
        tooltip.add(Component.m_237113_("§7• 右键地面：部署托架（平时氢弹放此保养）"));
        tooltip.add(Component.m_237113_("§7• 右键托架（或空手右键）：装挂到 16 格内强-5 机腹 / 卸回保养"));
        tooltip.add(Component.m_237113_("§7• Shift+右键（空手/托架/氢弹均可）：收回拆除托架"));
    }
}
