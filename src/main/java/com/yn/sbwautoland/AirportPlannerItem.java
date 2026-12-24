package com.yn.sbwautoland;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.loading.FMLEnvironment;

import java.util.List;

/**
 * 2D top-down Airport Planner Map: right-click to open an interactive tactical blueprint UI
 * where players can draw runways, taxiways, stands and airfield bounds directly with the mouse.
 */
public class AirportPlannerItem extends Item {
    public AirportPlannerItem(Properties props) {
        super(props);
    }

    @Override
    public void m_6883_(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slotId, boolean isSelected) {
        if (level.f_46443_ || !(entity instanceof ServerPlayer sp)) return;
        boolean holding = isSelected || sp.m_21206_() == stack;
        if (holding && (level.m_46467_() + sp.m_19879_()) % 40 == 0) {
            AirportSurveyorItem.syncToClient(sp);
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (level.f_46443_) {
            if (FMLEnvironment.dist.isClient()) {
                ClientBridge.openPlanner();
            }
            return InteractionResultHolder.m_19090_(stack);
        }
        if (player instanceof ServerPlayer sp) {
            if (!AirportSurveyorItem.hasEditPermission(sp)) {
                sp.m_5661_(Component.m_237113_("§c[机场规划图] 需要 OP 权限（等级 2）才能保存机场配置（当前仅可预览）。"), false);
            }
            AirportSurveyorItem.syncToClient(sp);
        }
        return InteractionResultHolder.m_19090_(stack);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("右键：打开 2D 俯视「机场规划绘图台」").m_130940_(ChatFormatting.AQUA));
        tooltip.add(Component.m_237113_("鼠标直接画跑道(金) / 滑行道(青) / 停机位(绿) / 机场范围(紫)").m_130940_(ChatFormatting.GREEN));
        tooltip.add(Component.m_237113_("滚轮缩放 · 右键拖动地图 · 自动吸附节点 · 一键落地保存").m_130940_(ChatFormatting.GRAY));
    }
}
