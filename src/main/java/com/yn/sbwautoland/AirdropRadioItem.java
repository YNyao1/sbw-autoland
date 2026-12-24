package com.yn.sbwautoland;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import org.joml.Vector3f;

import java.util.List;

/**
 * 空降呼叫电台 (C-130)：
 * - 潜行 + 右键空气：切换 快反空投 (QRF) <-> 常规空投 (Regular)
 * - 右键地面方块 / 远距离瞄准地面（600m 射线）：呼叫最近已配置机场 C-130 无人空投
 * - 潜行 + 右键地面方块：中止并回收当前执行空投任务的 C-130
 */
public class AirdropRadioItem extends Item {
    private static final String MODE_TAG = "sbw_airdrop_qrf";
    private static final DustParticleOptions BEACON_QRF =
            new DustParticleOptions(new Vector3f(0.15f, 0.85f, 1.0f), 1.6f);
    private static final DustParticleOptions BEACON_REGULAR =
            new DustParticleOptions(new Vector3f(1.0f, 0.72f, 0.15f), 1.6f);

    public AirdropRadioItem(Properties props) {
        super(props);
    }

    public static boolean isQrfMode(ItemStack stack) {
        if (!stack.m_41782_() || !stack.m_41783_().m_128441_(MODE_TAG)) return true; // 默认快反模式
        return stack.m_41783_().m_128471_(MODE_TAG);
    }

    private static void setQrfMode(ItemStack stack, boolean qrf) {
        stack.m_41784_().m_128379_(MODE_TAG, qrf);
    }

    @Override
    public InteractionResult m_6225_(UseOnContext ctx) {
        Player player = ctx.m_43723_();
        Level level = ctx.m_43725_();
        if (player == null) return InteractionResult.PASS;
        ItemStack stack = ctx.m_43722_();

        if (player.m_6144_()) {
            if (!level.f_46443_ && player instanceof ServerPlayer sp) {
                AirdropSortieManager.abortAll(sp);
                playRadio(sp, 0.75f);
            }
            return InteractionResult.m_19078_(level.f_46443_);
        }

        BlockPos pos = ctx.m_8083_();
        if (!level.f_46443_ && player instanceof ServerPlayer sp) {
            boolean qrf = isQrfMode(stack);
            double tx = pos.m_123341_() + 0.5;
            double ty = pos.m_123342_() + 1.0;
            double tz = pos.m_123343_() + 0.5;
            AirdropSortieManager.requestAirdrop(sp, tx, ty, tz, false, qrf,
                    AirdropSortieManager.defaultAirbaseIndex(tx, tz));
            spawnBeacon((ServerLevel) level, tx, ty, tz, qrf);
            playRadio(sp, qrf ? 1.35f : 1.05f);
        }
        return InteractionResult.m_19078_(level.f_46443_);
    }

    @Override
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);
        if (player.m_6144_()) {
            if (!level.f_46443_ && player instanceof ServerPlayer sp) {
                boolean next = !isQrfMode(stack);
                setQrfMode(stack, next);
                sp.m_5661_(Component.m_237113_(next
                        ? "§b[空降呼叫电台] 切换模式 -> §e快反空投 (QRF · 高空快反切入)"
                        : "§6[空降呼叫电台] 切换模式 -> §e常规空投 (Regular · 全程实景飞行)"), true);
                playRadio(sp, next ? 1.4f : 1.0f);
            }
            return InteractionResultHolder.m_19090_(stack);
        }

        // 远距离 600 格射线标点呼叫空投
        if (!level.f_46443_ && player instanceof ServerPlayer sp) {
            Vec3 eye = sp.m_146892_();
            Vec3 end = eye.m_82549_(sp.m_20154_().m_82490_(600.0));
            BlockHitResult hit = level.m_45547_(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, sp));
            if (hit.m_6662_() == HitResult.Type.MISS) {
                sp.m_5661_(Component.m_237113_("§c[空降呼叫电台] 600m 内未锁定地面，请对准地面标点！"), true);
                return InteractionResultHolder.m_19098_(stack);
            }
            Vec3 pt = hit.m_82450_();
            boolean qrf = isQrfMode(stack);
            AirdropSortieManager.requestAirdrop(sp, pt.f_82479_, pt.f_82480_, pt.f_82481_, false, qrf,
                    AirdropSortieManager.defaultAirbaseIndex(pt.f_82479_, pt.f_82481_));
            spawnBeacon((ServerLevel) level, pt.f_82479_, pt.f_82480_ + 0.5, pt.f_82481_, qrf);
            playRadio(sp, qrf ? 1.35f : 1.05f);
        }
        return InteractionResultHolder.m_19090_(stack);
    }

    private static void spawnBeacon(ServerLevel level, double x, double y, double z, boolean qrf) {
        DustParticleOptions dust = qrf ? BEACON_QRF : BEACON_REGULAR;
        for (int i = 0; i < 18; i++) {
            double ang = (Math.PI * 2.0 * i) / 18.0;
            level.m_8767_(dust, x + Math.cos(ang) * 1.4, y + 0.2, z + Math.sin(ang) * 1.4, 1, 0, 0.08, 0, 0);
        }
        for (int h = 0; h < 8; h++) {
            level.m_8767_(dust, x, y + h * 1.2, z, 2, 0.15, 0.2, 0.15, 0);
        }
    }

    private static void playRadio(ServerPlayer sp, float pitch) {
        sp.m_284548_().m_5594_(null, sp.m_20183_(), SoundEvents.f_12513_, SoundSource.PLAYERS, 0.6f, pitch);
    }

    @Override
    public void m_7373_(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        boolean qrf = isQrfMode(stack);
        tooltip.add(Component.m_237113_("当前模式：" + (qrf ? "快反空投 (QRF · 高空快反切入)" : "常规空投 (Regular · 全程实景飞行)"))
                .m_130940_(qrf ? ChatFormatting.AQUA : ChatFormatting.GOLD));
        tooltip.add(Component.m_237113_("右键地面 / 远距瞄准地面：呼叫最近空港 C-130 无人空投").m_130940_(ChatFormatting.GREEN));
        tooltip.add(Component.m_237113_("潜行 + 右键空气：切换 快反 / 常规 呼叫模式").m_130940_(ChatFormatting.YELLOW));
        tooltip.add(Component.m_237113_("潜行 + 右键地面：中止并回收当前空投 C-130").m_130940_(ChatFormatting.GRAY));
    }
}
