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
    public InteractionResult m_6225_(UseOnContext ctx) {
        Level level = ctx.m_43725_();
        if (level.f_46443_ || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }
        if (!(ctx.m_43723_() instanceof ServerPlayer player)) {
            return InteractionResult.PASS;
        }
        BlockPos pos = ctx.m_8083_();
        KuangbiaoNukeData.Cradle near = KuangbiaoNukeManager.findNearestCradle(
                serverLevel, pos.m_123341_() + 0.5, pos.m_123342_() + 0.5, pos.m_123343_() + 0.5, 4.5);
        if (near != null) {
            if (KuangbiaoNukeManager.manualReloadCradle(player, serverLevel, near)) {
                if (!player.m_7500_()) ctx.m_43722_().m_41774_(1);
            }
            return InteractionResult.CONSUME;
        }
        player.m_5661_(Component.m_237113_("§7[狂飙一号] 请对准空「核弹保养托架」或强-5 右键装弹。"), true);
        return InteractionResult.PASS;
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (!level.f_46443_ && player instanceof ServerPlayer sp && sp.m_20202_() instanceof VehicleEntity v
                && KuangbiaoNukeManager.isQ5(v)) {
            KuangbiaoNukeManager.handleManualRelease(sp);
            return InteractionResultHolder.m_19090_(stack);
        }
        return InteractionResultHolder.m_19098_(stack);
    }

    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().f_46443_ || !(event.getLevel() instanceof ServerLevel level)) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ItemStack held = event.getItemStack();
        if (!held.m_150930_(ModItems.KUANGBIAO_BOMB.get())) return;
        if (event.getTarget() instanceof VehicleEntity v && KuangbiaoNukeManager.isQ5(v)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.CONSUME);
            if(UnitRegistry.busy(v)||AutoLandController.task(v)!=null)return;
            if (KuangbiaoNukeManager.isQ5Loaded(v)) {
                player.m_5661_(Component.m_237113_("§e[狂飙一号] 该强-5 机腹已挂载氢弹！"), true);
                return;
            }
            KuangbiaoNukeManager.setQ5Loaded(v, true);
            KuangbiaoNukeManager.broadcastSync(level);
            if (!player.m_7500_()) held.m_41774_(1);
            player.m_5661_(Component.m_237113_("§a[狂飙一号] 已直接将氢弹装挂至强-5 机腹！"), false);
        }
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.m_237113_("§c1972「狂飙一号」强-5 机腹半埋式实战氢弹"));
        tooltip.add(Component.m_237113_("§7• 右键空保养托架：手动补弹待命"));
        tooltip.add(Component.m_237113_("§7• 右键强-5：直接挂上机腹"));
        tooltip.add(Component.m_237113_("§7• 驾驶强-5 时按释放键：上仰甩投 + 伞降延时空爆"));
    }
}
