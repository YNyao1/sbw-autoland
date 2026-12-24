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
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slotId, boolean isSelected) {
        if (level.isClientSide || !(entity instanceof ServerPlayer sp)) return;
        boolean holding = isSelected || sp.getOffhandItem() == stack;
        if (holding && (level.getGameTime() + sp.getId()) % 40 == 0) {
            AirportSurveyorItem.syncToClient(sp);
        }
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            if (FMLEnvironment.dist.isClient()) {
                ClientBridge.openPlanner();
            }
            return InteractionResultHolder.success(stack);
        }
        if (player instanceof ServerPlayer sp) {
            if (!AirportSurveyorItem.hasEditPermission(sp)) {
                sp.displayClientMessage(Component.literal("§c[机场规划图] 需要 OP 权限（等级 2）才能保存机场配置（当前仅可预览）。"), false);
            }
            AirportSurveyorItem.syncToClient(sp);
        }
        return InteractionResultHolder.success(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("右键：打开 2D 俯视「机场规划绘图台」").withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.literal("鼠标直接画跑道(金) / 滑行道(青) / 停机位(绿) / 机场范围(紫)").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.literal("滚轮缩放 · 右键拖动地图 · 自动吸附节点 · 一键落地保存").withStyle(ChatFormatting.GRAY));
    }
}
