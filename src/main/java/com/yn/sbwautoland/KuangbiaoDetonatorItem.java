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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 「狂飙一号」地面一键起爆测试器：
 * - 普通右键地面 / 远程瞄准地面：触发真实伤害核爆（穿透封闭载具杀伤车内乘员 + 车体适度损伤 + 步兵清场，无地形破坏）
 * - Shift + 右键：仅触发纯视觉蘑菇云预览（不伤害任何实体）
 */
public class KuangbiaoDetonatorItem extends Item {
    public KuangbiaoDetonatorItem(Properties props) {
        super(props);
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
        BlockPos pos = ctx.getClickedPos();
        boolean visualOnly = player.isShiftKeyDown();
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 1.0;
        double z = pos.getZ() + 0.5;
        KuangbiaoNukeManager.triggerTestDetonation(serverLevel, x, y, z, visualOnly, player);
        player.displayClientMessage(Component.literal(visualOnly
                ? "§b[狂飙一号] 纯视觉蘑菇云预览（无伤害）"
                : "§6§l[狂飙一号] 实战核爆触发！（穿透载具直杀乘员，无地形破坏）"), true);
        return InteractionResult.CONSUME;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp) {
            Vec3 eye = sp.getEyePosition();
            Vec3 end = eye.add(sp.getLookAngle().scale(220.0));
            BlockHitResult hit = serverLevel.clip(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, sp));
            if (hit.getType() == HitResult.Type.MISS) {
                sp.displayClientMessage(Component.literal("§e[核爆测试器] 220 格内未对准地面，请瞄准地面后右键！"), true);
                return InteractionResultHolder.pass(stack);
            }
            Vec3 target = hit.getLocation();
            boolean visualOnly = sp.isShiftKeyDown();
            KuangbiaoNukeManager.triggerTestDetonation(serverLevel, target.x, target.y, target.z, visualOnly, sp);
            sp.displayClientMessage(Component.literal(visualOnly
                    ? String.format("§b[狂飙一号] 远程纯视觉预览（距离 %.0fm）", eye.distanceTo(target))
                    : String.format("§6§l[狂飙一号] 远程实战核爆触发！（距离 %.0fm，穿透载具杀伤乘员）", eye.distanceTo(target))), true);
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("§6「狂飙一号」地面起爆测试器"));
        tooltip.add(Component.literal("§7• 右键地面 / 远程瞄准：实战核爆（穿透封闭载具直杀乘员）"));
        tooltip.add(Component.literal("§7• Shift + 右键：仅纯视觉蘑菇云预览（无伤害）"));
    }
}
