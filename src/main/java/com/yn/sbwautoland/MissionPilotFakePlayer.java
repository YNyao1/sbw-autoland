package com.yn.sbwautoland;

import com.mojang.authlib.GameProfile;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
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
    private NoOpConnection noOpConn;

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
        ServerLevel level = server.getLevel(dimension);
        if (level == null) return null;

        UUID uuid = UUID.nameUUIDFromBytes(("SBW_PILOT:" + username).getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(uuid, username);
        MissionPilotFakePlayer pilot = new MissionPilotFakePlayer(server, level, profile);
        NoOpConnection conn = new NoOpConnection(PacketFlow.SERVERBOUND);
        pilot.noOpConn = conn;
        pilot.connection = new NoOpPacketListener(server, conn, pilot);

        pilot.moveTo(pos.x, pos.y, pos.z, (float) yaw, (float) pitch);
        pilot.setYHeadRot((float) yaw);
        pilot.setGameMode(gameMode);
        pilot.setInvulnerable(true);
        pilot.setInvisible(true);
        pilot.setOnGround(false);

        level.addNewPlayer(pilot);
        return pilot;
    }

    @Override
    public void tick() {
        if (disconnected) return;
        // Keep entity tick lightweight; aircraft flight is driven directly by AutoLandController.
        Entity veh = this.getVehicle();
        if (veh != null) {
            this.setDeltaMovement(Vec3.ZERO);
            float vyaw = veh.getYRot();
            float vpitch = veh.getXRot();
            this.setYRot(vyaw);
            this.yRotO = vyaw;
            this.setYHeadRot(vyaw);
            this.yHeadRotO = vyaw;
            this.setXRot(vpitch);
            this.xRotO = vpitch;
        }
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        // Unmanned mission pilots are invulnerable to stray damage while piloting.
        return false;
    }

    public void kill(Component reason) {
        if (disconnected) return;
        disconnected = true;
        try {
            this.stopRiding();
        } catch (Throwable ignored) {
        }
        try {
            if (this.noOpConn != null) this.noOpConn.closeDummy();
        } catch (Throwable ignored) {
        }
        try {
            if (this.level() instanceof ServerLevel sl) {
                sl.removePlayerImmediately(this, Entity.RemovalReason.DISCARDED);
            } else {
                this.discard();
            }
        } catch (Throwable ignored) {
            this.discard();
        }
    }

    private static final class NoOpConnection extends Connection {
        private final EmbeddedChannel dummyChannel;

        NoOpConnection(PacketFlow flow) {
            super(flow);
            this.dummyChannel = new EmbeddedChannel();
            this.dummyChannel.attr(Connection.ATTRIBUTE_PROTOCOL).set(ConnectionProtocol.PLAY);
        }

        @Override
        public Channel channel() {
            return dummyChannel;
        }

        void closeDummy() {
            if (dummyChannel.isOpen()) {
                dummyChannel.finishAndReleaseAll();
            }
        }

        @Override
        public void send(Packet<?> packet) {
        }

        @Override
        public void send(Packet<?> packet, PacketSendListener listener) {
        }

        @Override
        public void disconnect(Component reason) {
        }

        @Override
        public void setReadOnly() {
        }

        @Override
        public void handleDisconnection() {
        }

        @Override
        public boolean isConnected() {
            return true;
        }

        @Override
        public boolean isConnecting() {
            return false;
        }
    }

    private static final class NoOpPacketListener extends ServerGamePacketListenerImpl {
        NoOpPacketListener(MinecraftServer server, Connection conn, ServerPlayer player) {
            super(server, conn, player);
        }

        @Override
        public void send(Packet<?> packet) {
        }

        @Override
        public void tick() {
        }

        @Override
        public void disconnect(Component reason) {
        }
    }
}
