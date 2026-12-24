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
    public InteractionResult m_6225_(UseOnContext ctx) {
        Level level = ctx.m_43725_();
        if (level.f_46443_ || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (!(ctx.m_43723_() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }
        BlockPos pos = ctx.m_8083_();
        boolean visualOnly = player.m_6144_();
        double x = pos.m_123341_() + 0.5;
        double y = pos.m_123342_() + 1.0;
        double z = pos.m_123343_() + 0.5;
        KuangbiaoNukeManager.triggerTestDetonation(serverLevel, x, y, z, visualOnly, player);
        player.m_5661_(Component.m_237113_(visualOnly
                ? "§b[狂飙一号] 纯视觉蘑菇云预览（无伤害）"
                : "§6§l[狂飙一号] 实战核爆触发！（穿透载具直杀乘员，无地形破坏）"), true);
        return InteractionResult.CONSUME;
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (!level.f_46443_ && level instanceof ServerLevel serverLevel && player instanceof ServerPlayer sp) {
            Vec3 eye = sp.m_146892_();
            Vec3 end = eye.m_82549_(sp.m_20154_().m_82490_(220.0));
            BlockHitResult hit = serverLevel.m_45547_(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, sp));
            if (hit.m_6662_() == HitResult.Type.MISS) {
                sp.m_5661_(Component.m_237113_("§e[核爆测试器] 220 格内未对准地面，请瞄准地面后右键！"), true);
                return InteractionResultHolder.m_19098_(stack);
            }
            Vec3 target = hit.m_82450_();
            boolean visualOnly = sp.m_6144_();
            KuangbiaoNukeManager.triggerTestDetonation(serverLevel, target.f_82479_, target.f_82480_, target.f_82481_, visualOnly, sp);
            sp.m_5661_(Component.m_237113_(visualOnly
                    ? String.format("§b[狂飙一号] 远程纯视觉预览（距离 %.0fm）", eye.m_82554_(target))
                    : String.format("§6§l[狂飙一号] 远程实战核爆触发！（距离 %.0fm，穿透载具杀伤乘员）", eye.m_82554_(target))), true);
            return InteractionResultHolder.m_19090_(stack);
        }
        return InteractionResultHolder.m_19090_(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("§6「狂飙一号」地面起爆测试器"));
        tooltip.add(Component.m_237113_("§7• 右键地面 / 远程瞄准：实战核爆（穿透封闭载具直杀乘员）"));
        tooltip.add(Component.m_237113_("§7• Shift + 右键：仅纯视觉蘑菇云预览（无伤害）"));
    }
}
