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
            near = KuangbiaoNukeManager.findNearestCradle(level, player.getX(), player.getY(), player.getZ(), range);
        }
        return near;
    }

    private static void pickupCradle(ServerLevel level, ServerPlayer player, KuangbiaoNukeData.Cradle target) {
        KuangbiaoNukeManager.removeCradle(level, target);
        if (!player.isCreative()) {
            ItemStack refund = new ItemStack(ModItems.KUANGBIAO_CRADLE.get());
            if (!player.addItem(refund)) {
                player.drop(refund, false);
            }
        }
        player.displayClientMessage(Component.literal("§e[狂飙一号] 已收回核弹保养托架 #" + target.id), true);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (!(ctx.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }
        BlockPos clicked = ctx.getClickedPos();
        BlockPos placePos = clicked.relative(ctx.getClickedFace());
        double px = placePos.getX() + 0.5;
        double py = placePos.getY();
        double pz = placePos.getZ() + 0.5;

        // Shift + Right-Click NEVER places a new cradle; always picks up the nearest cradle within 6.5 blocks
        if (player.isShiftKeyDown()) {
            KuangbiaoNukeData.Cradle near = findTargetCradle(serverLevel, player, px, py, pz, 6.5);
            if (near != null) {
                pickupCradle(serverLevel, player, near);
            } else {
                player.displayClientMessage(Component.literal("§7[狂飙一号] 附近 6.5 格内没有可收回的核弹保养托架。"), true);
            }
            return InteractionResult.CONSUME;
        }

        KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(serverLevel, px, py, pz, 4.2);
        if (near != null) {
            KuangbiaoNukeManager.interactCradleMountToggle(player, serverLevel, near);
            return InteractionResult.CONSUME;
        }

        float yaw = Math.round(player.getYRot() / 45.0f) * 45.0f;
        KuangbiaoNukeData.Cradle created = KuangbiaoNukeManager.placeCradle(serverLevel, px, py, pz, yaw);
        player.displayClientMessage(Component.literal("§a[狂飙一号] 已部署核弹保养托架 #" + created.id
                + "（空手或持托架 Shift+右键即可收回，右键与 16 格内强-5 装挂/卸弹）。"), false);
        return InteractionResult.CONSUME;
    }

    /** Also allow Shift + Right-Click in air (when aiming straight at the 3D cradle model) to pick it up. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp && sp.isShiftKeyDown()) {
            KuangbiaoNukeData.Cradle near = findTargetCradle(serverLevel, sp, sp.getX(), sp.getY(), sp.getZ(), 6.5);
            if (near != null) {
                pickupCradle(serverLevel, sp, near);
                return InteractionResultHolder.success(stack);
            }
        }
        return InteractionResultHolder.pass(stack);
    }

    /** Allow empty hand or KuangbiaoBombItem to Shift+Right-Click ground near a cradle to pick it up, or empty-hand Right-Click to mount/unmount. */
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (event.getLevel().isClientSide || !(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        ItemStack held = event.getItemStack();
        boolean isEmpty = held.isEmpty();
        boolean isBomb = held.is(ModItems.KUANGBIAO_BOMB.get());
        if (!isEmpty && !isBomb) return;

        BlockPos pos = event.getPos();
        double cx = pos.getX() + 0.5;
        double cy = pos.getY() + 1.0;
        double cz = pos.getZ() + 0.5;

        if (player.isShiftKeyDown()) {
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
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("§6强-5 专属「狂飙一号」核弹保养与装挂托架"));
        tooltip.add(Component.literal("§7• 右键地面：部署托架（平时氢弹放此保养）"));
        tooltip.add(Component.literal("§7• 右键托架（或空手右键）：装挂到 16 格内强-5 机腹 / 卸回保养"));
        tooltip.add(Component.literal("§7• Shift+右键（空手/托架/氢弹均可）：收回拆除托架"));
    }
}
