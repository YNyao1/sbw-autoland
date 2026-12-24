package com.yn.sbwautoland;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Self-contained lightweight unmanned pilot fake player (zero Carpet dependency).
 * Registered directly into ServerLevel with a no-op connection so Superb Warfare sees
 * a genuine ServerPlayer pilot without join/leave chat spam, Tab list clutter, or sleep locks.
 */
public class MissionPilotFakePlayer extends ServerPlayer {
    private boolean disconnected = false;

    private MissionPilotFakePlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
        super(server, level, profile);
    }

    public static MissionPilotFakePlayer createFake(
            String username,
            MinecraftServer server,
            Vec3 pos,
            double yaw,
            double pitch,
            ResourceKey<Level> dimension,
            GameType gameMode,
            boolean flying) {
        if (server == null || username == null || username.isBlank()) return null;
        ServerLevel level = server.m_129880_(dimension);
        if (level == null) return null;

        UUID uuid = UUID.nameUUIDFromBytes(("SBW_PILOT:" + username).getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(uuid, username);
        MissionPilotFakePlayer pilot = new MissionPilotFakePlayer(server, level, profile);
        NoOpConnection conn = new NoOpConnection(PacketFlow.SERVERBOUND);
        pilot.f_8906_ = new NoOpPacketListener(server, conn, pilot);

        pilot.m_7678_(pos.f_82479_, pos.f_82480_, pos.f_82481_, (float) yaw, (float) pitch);
        pilot.m_5616_((float) yaw);
        pilot.m_143403_(gameMode);
        pilot.m_20331_(true);
        pilot.m_6842_(true);
        pilot.m_6853_(false);

        level.m_8834_(pilot);
        return pilot;
    }

    @Override
    public void m_8119_() {
        if (disconnected) return;
        // Keep entity tick lightweight; aircraft flight is driven directly by AutoLandController.
        if (this.m_20202_() != null) {
            this.m_20256_(Vec3.f_82478_);
        }
    }

    @Override
    public boolean m_6469_(DamageSource source, float amount) {
        // Unmanned mission pilots are invulnerable to stray damage while piloting.
        return false;
    }

    public void kill(Component reason) {
        if (disconnected) return;
        disconnected = true;
        try {
            this.m_8127_();
        } catch (Throwable ignored) {
        }
        try {
            if (this.m_9236_() instanceof ServerLevel sl) {
                sl.m_143261_(this, Entity.RemovalReason.DISCARDED);
            } else {
                this.m_146870_();
            }
        } catch (Throwable ignored) {
            this.m_146870_();
        }
    }

    private static final class NoOpConnection extends Connection {
        NoOpConnection(PacketFlow flow) {
            super(flow);
        }

        @Override
        public void m_129512_(Packet<?> packet) {
        }

        @Override
        public void m_243124_(Packet<?> packet, PacketSendListener listener) {
        }

        @Override
        public void m_129507_(Component reason) {
        }

        @Override
        public void m_129540_() {
        }

        @Override
        public void m_129541_() {
        }

        @Override
        public boolean m_129536_() {
            return true;
        }

        @Override
        public boolean m_129537_() {
            return false;
        }
    }

    private static final class NoOpPacketListener extends ServerGamePacketListenerImpl {
        NoOpPacketListener(MinecraftServer server, Connection conn, ServerPlayer player) {
            super(server, conn, player);
        }

        @Override
        public void m_9829_(Packet<?> packet) {
        }

        @Override
        public void m_9933_() {
        }

        @Override
        public void m_9942_(Component reason) {
        }
    }
}
