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
        if (!stack.hasTag() || !stack.getTag().contains(MODE_TAG)) return true; // 默认快反模式
        return stack.getTag().getBoolean(MODE_TAG);
    }

    private static void setQrfMode(ItemStack stack, boolean qrf) {
        stack.getOrCreateTag().putBoolean(MODE_TAG, qrf);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        Level level = ctx.getLevel();
        if (player == null) return InteractionResult.PASS;
        ItemStack stack = ctx.getItemInHand();

        if (player.isShiftKeyDown()) {
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                AirdropSortieManager.abortAll(sp);
                playRadio(sp, 0.75f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        BlockPos pos = ctx.getClickedPos();
        if (!level.isClientSide && player instanceof ServerPlayer sp) {
            boolean qrf = isQrfMode(stack);
            double tx = pos.getX() + 0.5;
            double ty = pos.getY() + 1.0;
            double tz = pos.getZ() + 0.5;
            AirdropSortieManager.requestAirdrop(sp, tx, ty, tz, false, qrf,
                    AirdropSortieManager.defaultAirbaseIndex(tx, tz));
            spawnBeacon((ServerLevel) level, tx, ty, tz, qrf);
            playRadio(sp, qrf ? 1.35f : 1.05f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide && player instanceof ServerPlayer sp) {
                boolean next = !isQrfMode(stack);
                setQrfMode(stack, next);
                sp.displayClientMessage(Component.literal(next
                        ? "§b[空降呼叫电台] 切换模式 -> §e快反空投 (QRF · 高空快反切入)"
                        : "§6[空降呼叫电台] 切换模式 -> §e常规空投 (Regular · 全程实景飞行)"), true);
                playRadio(sp, next ? 1.4f : 1.0f);
            }
            return InteractionResultHolder.success(stack);
        }

        // 远距离 600 格射线标点呼叫空投
        if (!level.isClientSide && player instanceof ServerPlayer sp) {
            Vec3 eye = sp.getEyePosition();
            Vec3 end = eye.add(sp.getLookAngle().scale(600.0));
            BlockHitResult hit = level.clip(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, sp));
            if (hit.getType() == HitResult.Type.MISS) {
                sp.displayClientMessage(Component.literal("§c[空降呼叫电台] 600m 内未锁定地面，请对准地面标点！"), true);
                return InteractionResultHolder.pass(stack);
            }
            Vec3 pt = hit.getLocation();
            boolean qrf = isQrfMode(stack);
            AirdropSortieManager.requestAirdrop(sp, pt.x, pt.y, pt.z, false, qrf,
                    AirdropSortieManager.defaultAirbaseIndex(pt.x, pt.z));
            spawnBeacon((ServerLevel) level, pt.x, pt.y + 0.5, pt.z, qrf);
            playRadio(sp, qrf ? 1.35f : 1.05f);
        }
        return InteractionResultHolder.success(stack);
    }

    private static void spawnBeacon(ServerLevel level, double x, double y, double z, boolean qrf) {
        DustParticleOptions dust = qrf ? BEACON_QRF : BEACON_REGULAR;
        for (int i = 0; i < 18; i++) {
            double ang = (Math.PI * 2.0 * i) / 18.0;
            level.sendParticles(dust, x + Math.cos(ang) * 1.4, y + 0.2, z + Math.sin(ang) * 1.4, 1, 0, 0.08, 0, 0);
        }
        for (int h = 0; h < 8; h++) {
            level.sendParticles(dust, x, y + h * 1.2, z, 2, 0.15, 0.2, 0.15, 0);
        }
    }

    private static void playRadio(ServerPlayer sp, float pitch) {
        sp.serverLevel().playSound(null, sp.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.6f, pitch);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        boolean qrf = isQrfMode(stack);
        tooltip.add(Component.literal("当前模式：" + (qrf ? "快反空投 (QRF · 高空快反切入)" : "常规空投 (Regular · 全程实景飞行)"))
                .withStyle(qrf ? ChatFormatting.AQUA : ChatFormatting.GOLD));
        tooltip.add(Component.literal("右键地面 / 远距瞄准地面：呼叫最近空港 C-130 无人空投").withStyle(ChatFormatting.GREEN));
        tooltip.add(Component.literal("潜行 + 右键空气：切换 快反 / 常规 呼叫模式").withStyle(ChatFormatting.YELLOW));
        tooltip.add(Component.literal("潜行 + 右键地面：中止并回收当前空投 C-130").withStyle(ChatFormatting.GRAY));
    }
}
