package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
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
 * 「狂飙一号」实战氢弹道具：
 * - 右键空保养托架：手动补充一枚新氢弹到托架
 * - 右键强-5：直接装挂到强-5 机腹
 * - 驾驶已挂载强-5 时右键（或按释放快捷键）：低空甩投释放氢弹
 */
public class KuangbiaoBombItem extends Item {
    public KuangbiaoBombItem(Properties props) {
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
        KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(
                serverLevel, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 4.5);
        if (near != null) {
            if (KuangbiaoNukeManager.manualReloadCradle(player, serverLevel, near)) {
                if (!player.isCreative()) ctx.getItemInHand().shrink(1);
            }
            return InteractionResult.CONSUME;
        }
        player.displayClientMessage(Component.literal("§7[狂飙一号] 请对准空「核弹保养托架」或强-5 右键装弹。"), true);
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide && player instanceof ServerPlayer sp && sp.getVehicle() instanceof VehicleEntity v
                && KuangbiaoNukeManager.isQ5(v)) {
            KuangbiaoNukeManager.handleManualRelease(sp);
            return InteractionResultHolder.success(stack);
        }
        return InteractionResultHolder.pass(stack);
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide || !(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack held = event.getItemStack();
        if (!held.is(ModItems.KUANGBIAO_BOMB.get())) return;
        if (event.getTarget() instanceof VehicleEntity v && KuangbiaoNukeManager.isQ5(v)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.CONSUME);
            if(UnitRegistry.busy(v)||AutoLandController.task(v)!=null)return;
            if (KuangbiaoNukeManager.isQ5Loaded(v)) {
                player.displayClientMessage(Component.literal("§e[狂飙一号] 该强-5 机腹已挂载氢弹！"), true);
                return;
            }
            KuangbiaoNukeManager.setQ5Loaded(v, true);
            KuangbiaoNukeManager.broadcastSync(level);
            if (!player.isCreative()) held.shrink(1);
            player.displayClientMessage(Component.literal("§a[狂飙一号] 已直接将氢弹装挂至强-5 机腹！"), false);
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("§c1972「狂飙一号」强-5 机腹半埋式实战氢弹"));
        tooltip.add(Component.literal("§7• 右键空保养托架：手动补弹待命"));
        tooltip.add(Component.literal("§7• 右键强-5：直接挂上机腹"));
        tooltip.add(Component.literal("§7• 驾驶强-5 时按释放键：上仰甩投 + 伞降延时空爆"));
    }
}
