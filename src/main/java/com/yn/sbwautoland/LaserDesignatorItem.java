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
    public InteractionResultHolder<ItemStack> m_7203_(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.m_21120_(hand);

        // Sneak + Right-Click: cycle strike ordnance mode
        if (player.m_6144_()) {
            if (level.f_46443_) {
                clientStrikeMode = switch (clientStrikeMode) {
                    case AircraftCatalog.AUTO -> AircraftCatalog.CARPET;
                    case AircraftCatalog.CARPET -> AircraftCatalog.HEAVY;
                    default -> AircraftCatalog.AUTO;
                };
                player.m_5661_(Component.m_237113_("§6[激光指示器] 切换打击模式 -> §e" + CasMissionManager.strikeModeName(clientStrikeMode)), true);
            }
            return InteractionResultHolder.m_19090_(stack);
        }

        // Right-Click: 600-block laser raycast on client, send exact hit coordinates to server
        if (level.f_46443_) {
            Vec3 eye = player.m_146892_();
            Vec3 look = player.m_20154_();
            Vec3 end = eye.m_82549_(look.m_82490_(600.0));
            BlockHitResult hit = level.m_45547_(new ClipContext(
                    eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player
            ));

            if (hit.m_6662_() == HitResult.Type.MISS) {
                player.m_5661_(Component.m_237113_("§c[激光指示器] 600m 内未锁定目标，请对准地面或建筑！"), true);
                return InteractionResultHolder.m_19098_(stack);
            }

            Vec3 target = hit.m_82450_();
            // Spawn crisp red laser dot & beam particles for visual feedback
            DustParticleOptions redLaser = new DustParticleOptions(new Vector3f(1.0f, 0.08f, 0.08f), 1.4f);
            double dist = eye.m_82554_(target);
            int steps = (int) Math.min(80, Math.max(12, dist / 6.0));
            for (int i = 1; i <= steps; i++) {
                double t = (double) i / steps;
                Vec3 p = eye.m_82549_(target.m_82546_(eye).m_82490_(t));
                level.m_7106_(redLaser, p.f_82479_, p.f_82480_, p.f_82481_, 0, 0, 0);
            }

            player.m_5661_(Component.m_237113_(String.format(
                    "§c[激光锁定] §f已标点 (%.0f, %.0f, %.0f) | 距离 %.0fm，正在呼叫空袭或转移盘旋目标...",
                    target.f_82479_, target.f_82480_, target.f_82481_, dist
            )), true);

            NetworkHandler.sendLaserStrike(
                    target.f_82479_, target.f_82480_, target.f_82481_,
                    clientStrikeMode, ClientAutoLandState.selectedAirportIndex
            );
        } else if (player instanceof ServerPlayer) {
            // Handled via StrikeRequestPacket from client raycast
        }

        return InteractionResultHolder.m_19090_(stack);
    }

    private static void retargetFromLaser(Player player) {
        Level level = player.m_9236_();
        Vec3 eye = player.m_146892_();
        BlockHitResult hit = level.m_45547_(new ClipContext(eye, eye.m_82549_(player.m_20154_().m_82490_(600)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.m_6662_() == HitResult.Type.MISS) {
            player.m_5661_(Component.m_237113_("§c[激光指示器] 未锁定转火目标！"), true);
            return;
        }
        Vec3 target = hit.m_82450_();
        NetworkHandler.sendRetarget(target.f_82479_, target.f_82481_);
    }

    private static boolean isRetargetGesture(Player player, ItemStack stack) {
        return player.m_6144_() && stack.m_41720_() instanceof LaserDesignatorItem;
    }

    public static void onLeftClickEmpty(PlayerInteractEvent.LeftClickEmpty event) {
        if (isRetargetGesture(event.getEntity(), event.getItemStack())) retargetFromLaser(event.getEntity());
    }

    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (!isRetargetGesture(event.getEntity(), event.getItemStack())) return;
        event.setCanceled(true);
        if (event.getLevel().f_46443_ && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START) {
            retargetFromLaser(event.getEntity());
        }
    }

    public static void onAttackEntity(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (!isRetargetGesture(player, player.m_21205_())) return;
        event.setCanceled(true);
        if (player.m_9236_().f_46443_) retargetFromLaser(player);
    }
}
