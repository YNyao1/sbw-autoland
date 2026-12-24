package com.yn.sbwautoland;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;

public class LaserDesignatorItem extends Item {
    public static int clientStrikeMode = CasMissionManager.STRIKE_PRECISION;

    public LaserDesignatorItem(Properties props) {
        super(props);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);

        // Sneak + Right-Click: cycle strike ordnance mode
        if (player.isShiftKeyDown()) {
            if (level.isClientSide) {
                clientStrikeMode = switch (clientStrikeMode) {
                    case AircraftCatalog.AUTO -> AircraftCatalog.CARPET;
                    case AircraftCatalog.CARPET -> AircraftCatalog.HEAVY;
                    default -> AircraftCatalog.AUTO;
                };
                player.displayClientMessage(Component.literal("§6[激光指示器] 切换打击模式 -> §e" + CasMissionManager.strikeModeName(clientStrikeMode)), true);
            }
            return InteractionResultHolder.success(stack);
        }

        // Right-Click: 600-block laser raycast on client, send exact hit coordinates to server
        if (level.isClientSide) {
            Vec3 eye = player.getEyePosition();
            Vec3 look = player.getLookAngle();
            Vec3 end = eye.add(look.scale(600.0));
            BlockHitResult hit = level.clip(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player
            ));

            if (hit.getType() == HitResult.Type.MISS) {
                player.displayClientMessage(Component.literal("§c[激光指示器] 600m 内未锁定目标，请对准地面或建筑！"), true);
                return InteractionResultHolder.pass(stack);
            }

            Vec3 target = hit.getLocation();
            // Spawn crisp red laser dot & beam particles for visual feedback
            DustParticleOptions redLaser = new DustParticleOptions(new Vector3f(1.0f, 0.08f, 0.08f), 1.4f);
            double dist = eye.distanceTo(target);
            int steps = (int) Math.min(80, Math.max(12, dist / 6.0));
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                Vec3 p = eye.add(target.subtract(eye).scale(t));
                level.addParticle(redLaser, p.x, p.y, p.z, 0, 0, 0);
            }

            player.displayClientMessage(Component.literal(String.format(
                    "§c[激光锁定] §f已标点 (%.0f, %.0f, %.0f) | 距离 %.0fm，正在呼叫空袭或转移盘旋目标...",
                    target.x, target.y, target.z, dist
            )), true);

            NetworkHandler.sendLaserStrike(
                    target.x, target.y, target.z,
                    clientStrikeMode, ClientAutoLandState.selectedAirportIndex
            );
        } else if (player instanceof ServerPlayer) {
            // Handled via StrikeRequestPacket from client raycast
        }

        return InteractionResultHolder.success(stack);
    }

    private static void retargetFromLaser(Player player) {
        Level level = player.level();
        Vec3 eye = player.getEyePosition();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(600)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) {
            player.displayClientMessage(Component.literal("§c[激光指示器] 未锁定转火目标！"), true);
            return;
        }
        Vec3 target = hit.getLocation();
        NetworkHandler.sendRetarget(target.x, target.z);
    }

    private static boolean isRetargetGesture(Player player, ItemStack stack) {
        return player.isShiftKeyDown() && stack.getItem() instanceof LaserDesignatorItem;
    }

    public static void onLeftClickEmpty(PlayerInteractEvent.LeftClickEmpty event) {
        if (isRetargetGesture(event.getEntity(), event.getItemStack())) retargetFromLaser(event.getEntity());
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (!isRetargetGesture(event.getEntity(), event.getItemStack())) return;
        event.setCanceled(true);
        if (event.getLevel().isClientSide && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START) {
            retargetFromLaser(event.getEntity());
        }
    }

    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (!isRetargetGesture(player, player.getMainHandItem())) return;
        event.setCanceled(true);
        if (player.level().isClientSide) retargetFromLaser(player);
    }
}
