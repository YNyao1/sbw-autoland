package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public class NetworkHandler {
    private static final String PROTOCOL = "9";
    public static SimpleChannel CHANNEL;

    private static final java.util.Map<ServerPlayer,java.util.Map<Class<?>,Long>> times=new java.util.WeakHashMap<>();
    private static boolean admit(ServerPlayer p,Object packet){
        if(p==null || packet==null || p.m_5833_() || !p.m_6084_() || p.m_213877_())return false;
        long now=p.m_284548_().m_46467_();
        var seen=times.computeIfAbsent(p,k->new java.util.HashMap<>());
        int delay=packet instanceof MapSyncRequestPacket?5:2;
        if(now-seen.getOrDefault(packet.getClass(),-100L)<delay)return false;
        seen.put(packet.getClass(),now);return true;
    }
    private static boolean airport(int i,int stand){
        var a=AirportConfig.getAirport(i);
        return a!=null && (stand==-1 || stand>=0 && a.getHangar(stand)!=null);
    }
    private static boolean transport(ServerPlayer sp){
        return sp.m_20202_() instanceof VehicleEntity v && AirdropManager.isC130Public(v)
            && v.getNthEntity(0)==sp && !UnitRegistry.busy(v);
    }
    public static void register() {
        CHANNEL = NetworkRegistry.newSimpleChannel(
                new ResourceLocation(SbwAutoLandMod.MODID, "main"),
                () -> PROTOCOL,
                PROTOCOL::equals,
                PROTOCOL::equals
        );
        int id = 0;
        CHANNEL.messageBuilder(C2Wire.Order.class,id++,NetworkDirection.PLAY_TO_SERVER)
                .encoder(C2Wire.Order::encode).decoder(C2Wire.Order::decode).consumerMainThread(C2Wire.Order::handle).add();
        CHANNEL.messageBuilder(C2Wire.Frame.class,id++,NetworkDirection.PLAY_TO_CLIENT)
                .encoder(C2Wire.Frame::encode).decoder(C2Wire.Frame::decode).consumerMainThread(C2Wire.Frame::handle).add();
        CHANNEL.messageBuilder(ActionPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ActionPacket::encode)
                .decoder(b->C2Wire.end(b,ActionPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))ActionPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();

        CHANNEL.messageBuilder(StatusPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(StatusPacket::encode)
                .decoder(b->C2Wire.end(b,StatusPacket.decode(b)))
                .consumerMainThread(StatusPacket::handle)
                .add();

        CHANNEL.messageBuilder(StrikeRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(StrikeRequestPacket::encode)
                .decoder(b->C2Wire.end(b,StrikeRequestPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))StrikeRequestPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();

        CHANNEL.messageBuilder(MapSyncRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(MapSyncRequestPacket::encode)
                .decoder(b->C2Wire.end(b,MapSyncRequestPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))MapSyncRequestPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();

        CHANNEL.messageBuilder(MapTelemetryPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(MapTelemetryPacket::encode)
                .decoder(b->C2Wire.end(b,MapTelemetryPacket.decode(b)))
                .consumerMainThread(MapTelemetryPacket::handle)
                .add();
        CHANNEL.messageBuilder(FormationRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(FormationRequestPacket::encode)
                .decoder(b->C2Wire.end(b,FormationRequestPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))FormationRequestPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(RetargetOrbitPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RetargetOrbitPacket::encode)
                .decoder(b->C2Wire.end(b,RetargetOrbitPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))RetargetOrbitPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(RecallOrbitPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RecallOrbitPacket::encode)
                .decoder(b->C2Wire.end(b,RecallOrbitPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))RecallOrbitPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(AirdropTriggerPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(AirdropTriggerPacket::encode)
                .decoder(b->C2Wire.end(b,AirdropTriggerPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))AirdropTriggerPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(ChuteSyncPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(ChuteSyncPacket::encode)
                .decoder(b->C2Wire.end(b,ChuteSyncPacket.decode(b)))
                .consumerMainThread(ChuteSyncPacket::handle)
                .add();
        CHANNEL.messageBuilder(ToggleHatchPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ToggleHatchPacket::encode)
                .decoder(b->C2Wire.end(b,ToggleHatchPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))ToggleHatchPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(ToggleCargoPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ToggleCargoPacket::encode)
                .decoder(b->C2Wire.end(b,ToggleCargoPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))ToggleCargoPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(KuangbiaoSyncPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(KuangbiaoSyncPacket::encode)
                .decoder(b->C2Wire.end(b,KuangbiaoSyncPacket.decode(b)))
                .consumerMainThread(KuangbiaoSyncPacket::handle)
                .add();
        CHANNEL.messageBuilder(KuangbiaoDetonatePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(KuangbiaoDetonatePacket::encode)
                .decoder(b->C2Wire.end(b,KuangbiaoDetonatePacket.decode(b)))
                .consumerMainThread(KuangbiaoDetonatePacket::handle)
                .add();
        CHANNEL.messageBuilder(KuangbiaoReleasePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(KuangbiaoReleasePacket::encode)
                .decoder(b->C2Wire.end(b,KuangbiaoReleasePacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))KuangbiaoReleasePacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(ToggleExtremeModePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(ToggleExtremeModePacket::encode)
                .decoder(b->C2Wire.end(b,ToggleExtremeModePacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))ToggleExtremeModePacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(SyncExtremeModePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SyncExtremeModePacket::encode)
                .decoder(b->C2Wire.end(b,SyncExtremeModePacket.decode(b)))
                .consumerMainThread(SyncExtremeModePacket::handle)
                .add();
        CHANNEL.messageBuilder(SurveyorSyncPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(SurveyorSyncPacket::encode)
                .decoder(b->C2Wire.end(b,SurveyorSyncPacket.decode(b)))
                .consumerMainThread(SurveyorSyncPacket::handle)
                .add();
        CHANNEL.messageBuilder(PlannerSavePacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(PlannerSavePacket::encode)
                .decoder(b->C2Wire.end(b,PlannerSavePacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))PlannerSavePacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
        CHANNEL.messageBuilder(SurveyorActionPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(SurveyorActionPacket::encode)
                .decoder(b->C2Wire.end(b,SurveyorActionPacket.decode(b)))
                .consumerMainThread((p,c)->{if(admit(c.get().getSender(),p))SurveyorActionPacket.handle(p,c);else c.get().setPacketHandled(true);})
                .add();
    }

    public static void sendSurveyorAction(int action) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new SurveyorActionPacket(action));
        }
    }

    public static void syncSurveyor(ServerPlayer player, SurveyorSyncPacket packet) {
        if (CHANNEL != null && player != null && packet != null) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    public static void sendPlannerSave(PlannerSavePacket packet) {
        if (CHANNEL != null && packet != null) {
            CHANNEL.sendToServer(packet);
        }
    }

    public static void sendToggleExtremeMode(boolean enabled) {
        if (CHANNEL != null) CHANNEL.sendToServer(new ToggleExtremeModePacket(enabled));
    }

    public static void syncExtremeMode(ServerPlayer player, boolean enabled) {
        if (CHANNEL != null && player != null) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new SyncExtremeModePacket(enabled));
        }
    }

    public static void broadcastExtremeMode(boolean enabled) {
        if (CHANNEL != null) {
            CHANNEL.send(PacketDistributor.ALL.noArg(), new SyncExtremeModePacket(enabled));
        }
    }

    public static void sendAirdropTrigger() {
        if (CHANNEL != null) CHANNEL.sendToServer(new AirdropTriggerPacket());
    }

    public static void sendToggleHatch() {
        if (CHANNEL != null) CHANNEL.sendToServer(new ToggleHatchPacket());
    }

    public static void sendToggleCargo() {
        if (CHANNEL != null) CHANNEL.sendToServer(new ToggleCargoPacket());
    }

    public static void sendKuangbiaoRelease() {
        if (CHANNEL != null) CHANNEL.sendToServer(new KuangbiaoReleasePacket());
    }

    public static void broadcastKuangbiaoState(net.minecraft.server.level.ServerLevel level, java.util.List<CradleSyncEntry> cradles,
                                               java.util.List<Integer> loadedQ5Ids,
                                               java.util.List<FlyingBombSyncEntry> bombs) {
        if (CHANNEL != null) {
            CHANNEL.send(PacketDistributor.DIMENSION.with(level::m_46472_), new KuangbiaoSyncPacket(cradles, loadedQ5Ids, bombs));
        }
    }

    public static void broadcastKuangbiaoDetonate(net.minecraft.server.level.ServerLevel level, double x, double burstY, double groundY, double z) {
        if (CHANNEL != null) {
            CHANNEL.send(PacketDistributor.DIMENSION.with(level::m_46472_), new KuangbiaoDetonatePacket(x, burstY, groundY, z));
        }
    }

    public static void broadcastChutes(java.util.List<ChuteEntry> entries) {
        if (CHANNEL != null) {
            CHANNEL.send(PacketDistributor.ALL.noArg(), new ChuteSyncPacket(entries));
        }
    }

    public static void sendFormation(double x, double z, int airport) {
        if (CHANNEL != null) CHANNEL.sendToServer(new FormationRequestPacket(x, z, airport, CasMissionManager.FORMATION_ORBIT));
    }

    public static void sendBomberFormation(double x, double z, int airport) {
        if (CHANNEL != null) CHANNEL.sendToServer(new FormationRequestPacket(x, z, airport, CasMissionManager.FORMATION_BOMBER));
    }

    public static void sendRetarget(double x, double z) {
        if (CHANNEL != null) CHANNEL.sendToServer(new RetargetOrbitPacket(x, z));
    }

    public static void sendRecall() {
        if (CHANNEL != null) CHANNEL.sendToServer(new RecallOrbitPacket());
    }

    // Laser retarget-or-strike is decided on the server, independent of stale map telemetry.
    public static void sendLaserStrike(double x, double y, double z, int mode, int airport) {
        if (CHANNEL != null) CHANNEL.sendToServer(new StrikeRequestPacket(x, y, z, false, mode, airport, -1, true));
    }

    public record FormationRequestPacket(double x, double z, int airport, int formationType) {
        public static void encode(FormationRequestPacket p, FriendlyByteBuf buf) {
            buf.writeDouble(p.x); buf.writeDouble(p.z); buf.writeInt(p.airport); buf.writeInt(p.formationType);
        }
        public static FormationRequestPacket decode(FriendlyByteBuf buf) {
            return new FormationRequestPacket(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), buf.readInt(), buf.readInt());
        }
        public static void handle(FormationRequestPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if(!C2Server.hasMap(ctx.getSender()) || !NetworkHandler.airport(p.airport,-1) || p.formationType<1 || p.formationType>2){ctx.setPacketHandled(true);return;}
            if (p.formationType == CasMissionManager.FORMATION_BOMBER) {
                CasMissionManager.requestBomberFormation(ctx.getSender(), p.x, p.z, p.airport);
            } else {
                CasMissionManager.requestFormation(ctx.getSender(), p.x, p.z, p.airport);
            }
            ctx.setPacketHandled(true);
        }
    }

    public record RetargetOrbitPacket(double x, double z) {
        public static void encode(RetargetOrbitPacket p, FriendlyByteBuf buf) {
            buf.writeDouble(p.x); buf.writeDouble(p.z);
        }
        public static RetargetOrbitPacket decode(FriendlyByteBuf buf) {
            return new RetargetOrbitPacket(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()));
        }
        public static void handle(RetargetOrbitPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if(C2Server.hasTool(ctx.getSender())) CasMissionManager.retarget(ctx.getSender(), p.x, p.z);
            ctx.setPacketHandled(true);
        }
    }

    public record RecallOrbitPacket() {
        public static void encode(RecallOrbitPacket p, FriendlyByteBuf buf) {}
        public static RecallOrbitPacket decode(FriendlyByteBuf buf) { return new RecallOrbitPacket(); }
        public static void handle(RecallOrbitPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if(C2Server.hasMap(ctx.getSender())) CasMissionManager.recall(ctx.getSender());
            ctx.setPacketHandled(true);
        }
    }

    public static void requestMapTelemetry(int airportIndex) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new MapSyncRequestPacket(airportIndex));
        }
    }

    public static void sendMapTelemetry(ServerPlayer player, MapTelemetryPacket pkt) {
        if (CHANNEL != null && player != null) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), pkt);
        }
    }

    public static void sendStrikeToServer(double tx, double ty, double tz, boolean autoGroundY,
                                          int strikeMode, int airportIndex, int hangarIndex) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new StrikeRequestPacket(tx, ty, tz, autoGroundY, strikeMode, airportIndex, hangarIndex));
        }
    }

    public static void sendActionToServer(int vehicleId, int mode, int airportIndex, int hangarIndex) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new ActionPacket(vehicleId, mode, airportIndex, hangarIndex));
        }
    }

    public static void sendStatusToClient(ServerPlayer player, int vehicleId, int mode, int phase,
                                          String airportName, float dist, float cross, float alt) {
        if (CHANNEL != null && player != null) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                    new StatusPacket(vehicleId, mode, phase, airportName, dist, cross, alt));
        }
    }

    public static class ActionPacket {
        public final int vehicleId;
        public final int mode;
        public final int airportIndex;
        public final int hangarIndex;

        public ActionPacket(int vehicleId, int mode, int airportIndex, int hangarIndex) {
            this.vehicleId = vehicleId;
            this.mode = mode;
            this.airportIndex = airportIndex;
            this.hangarIndex = hangarIndex;
        }

        public static void encode(ActionPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.vehicleId);
            buf.writeInt(msg.mode);
            buf.writeInt(msg.airportIndex);
            buf.writeInt(msg.hangarIndex);
        }

        public static ActionPacket decode(FriendlyByteBuf buf) {
            return new ActionPacket(buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt());
        }

        public static void handle(ActionPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            ServerPlayer player = ctx.getSender();
            if (player != null && msg.mode>=0 && msg.mode<=4 && (msg.mode==0 || airport(msg.airportIndex,msg.hangarIndex))) {
                Entity e = player.m_9236_().m_6815_(msg.vehicleId);
                if (e instanceof VehicleEntity vehicle && vehicle.m_146895_()==player && !UnitRegistry.busy(vehicle)) {
                    if (msg.mode == AutoLandController.MODE_OFF) {
                        AutoLandController.stop(vehicle, player, false);
                    } else {
                        AutoLandController.start(vehicle, player, msg.mode, msg.airportIndex, msg.hangarIndex);
                    }
                }
            }
            ctx.setPacketHandled(true);
        }
    }

    public static class StatusPacket {
        public final int vehicleId;
        public final int mode;
        public final int phase;
        public final String airportName;
        public final float dist;
        public final float cross;
        public final float alt;

        public StatusPacket(int vehicleId, int mode, int phase, String airportName,
                            float dist, float cross, float alt) {
            this.vehicleId = vehicleId;
            this.mode = mode;
            this.phase = phase;
            this.airportName = airportName != null ? airportName : "";
            this.dist = dist;
            this.cross = cross;
            this.alt = alt;
        }

        public static void encode(StatusPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.vehicleId);
            buf.writeInt(msg.mode);
            buf.writeInt(msg.phase);
            buf.m_130070_(C2Wire.string(msg.airportName,128));
            buf.writeFloat(msg.dist);
            buf.writeFloat(msg.cross);
            buf.writeFloat(msg.alt);
        }

        public static StatusPacket decode(FriendlyByteBuf buf) {
            return new StatusPacket(
                    buf.readInt(),
                    buf.readInt(),
                    buf.readInt(),
                    buf.m_130136_(128),
                    C2Wire.finite(buf.readFloat()),
                    C2Wire.finite(buf.readFloat()),
                    C2Wire.finite(buf.readFloat())
            );
        }

        public static void handle(StatusPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            if (msg.mode == AutoLandController.MODE_OFF) {
                ClientAutoLandState.clear();
            } else {
                ClientAutoLandState.update(msg.vehicleId, msg.mode, msg.phase,
                        msg.airportName, msg.dist, msg.cross, msg.alt);
            }
            ctxSupplier.get().setPacketHandled(true);
        }
    }

    public static class StrikeRequestPacket {
        public final double tx, ty, tz;
        public final boolean autoGroundY;
        public final int strikeMode;
        public final int airportIndex;
        public final int hangarIndex;
        public final boolean laser;

        public StrikeRequestPacket(double tx, double ty, double tz, boolean autoGroundY,
                                   int strikeMode, int airportIndex, int hangarIndex) {
            this(tx, ty, tz, autoGroundY, strikeMode, airportIndex, hangarIndex, false);
        }

        public StrikeRequestPacket(double tx, double ty, double tz, boolean autoGroundY,
                                   int strikeMode, int airportIndex, int hangarIndex, boolean laser) {
            this.laser = laser;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
            this.autoGroundY = autoGroundY;
            this.strikeMode = strikeMode;
            this.airportIndex = airportIndex;
            this.hangarIndex = hangarIndex;
        }

        public static void encode(StrikeRequestPacket msg, FriendlyByteBuf buf) {
            buf.writeDouble(msg.tx);
            buf.writeDouble(msg.ty);
            buf.writeDouble(msg.tz);
            buf.writeBoolean(msg.autoGroundY);
            buf.writeInt(msg.strikeMode);
            buf.writeInt(msg.airportIndex);
            buf.writeInt(msg.hangarIndex);
            buf.writeBoolean(msg.laser);
        }

        public static StrikeRequestPacket decode(FriendlyByteBuf buf) {
            return new StrikeRequestPacket(
                    C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                    buf.readBoolean(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readBoolean()
            );
        }

        public static void handle(StrikeRequestPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            ServerPlayer player = ctx.getSender();
            if (C2Server.hasTool(player) && airport(msg.airportIndex,msg.hangarIndex) && msg.strikeMode>=-1 && msg.strikeMode<=10
                && (msg.laser?player.m_21055_(ModItems.LASER_DESIGNATOR.get()):C2Server.hasMap(player))
                && (msg.autoGroundY || msg.ty>=player.m_284548_().m_141937_() && msg.ty<player.m_284548_().m_151558_())) {
                if (msg.laser && msg.strikeMode != AircraftCatalog.Q5_NUKE && player.m_9236_() instanceof net.minecraft.server.level.ServerLevel level
                        && AutoLandController.hasOrbitMission(level,player.m_20148_())) {
                    CasMissionManager.retarget(player, msg.tx, msg.tz);
                } else {
                    CasMissionManager.requestStrike(player, msg.tx, msg.ty, msg.tz,
                            msg.autoGroundY, msg.strikeMode, msg.airportIndex, msg.hangarIndex);
                }
            }
            ctx.setPacketHandled(true);
        }
    }

    public static class MapSyncRequestPacket {
        public final int airportIndex;

        public MapSyncRequestPacket(int airportIndex) {
            this.airportIndex = airportIndex;
        }

        public static void encode(MapSyncRequestPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.airportIndex);
        }

        public static MapSyncRequestPacket decode(FriendlyByteBuf buf) {
            return new MapSyncRequestPacket(buf.readInt());
        }

        public static void handle(MapSyncRequestPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            NetworkEvent.Context ctx = ctxSupplier.get();
            ServerPlayer player = ctx.getSender();
            if(C2Server.hasMap(player) && airport(msg.airportIndex,-1)){
                MapTelemetryPacket pkt = AutoLandController.buildMapTelemetry(player, msg.airportIndex);
                sendMapTelemetry(player, pkt);
            }
            ctx.setPacketHandled(true);
        }
    }

    public static class MapTelemetryPacket {
        public final int airportIndex;
        public final java.util.List<ClientAutoLandState.LiveJetInfo> jets;
        public final int[] hangarStates;
        public final String[] hangarAircraftNames;
        public final int[] hangarAircraftClasses;
        public final String[] hangarAircraftKeys;
        public final boolean hasActiveOrbitFormation;

        public MapTelemetryPacket(int airportIndex, java.util.List<ClientAutoLandState.LiveJetInfo> jets, int[] hangarStates,
                                  String[] names, int[] classes, String[] keys, boolean orbit) {
            this.airportIndex = airportIndex;
            this.jets = jets;
            this.hangarStates = hangarStates;
            this.hangarAircraftNames = names;
            this.hangarAircraftClasses = classes;
            this.hangarAircraftKeys = keys;
            this.hasActiveOrbitFormation = orbit;
        }

        public static void encode(MapTelemetryPacket msg, FriendlyByteBuf buf) {
            buf.writeInt(msg.airportIndex);
            buf.writeInt(C2Wire.size(msg.jets.size(),512));
            for (ClientAutoLandState.LiveJetInfo j : msg.jets) {
                buf.writeInt(j.vehicleId);
                buf.writeDouble(j.x);
                buf.writeDouble(j.y);
                buf.writeDouble(j.z);
                buf.writeFloat(j.yaw);
                buf.writeInt(j.phase);
                buf.writeBoolean(j.hasTarget);
                buf.writeDouble(j.targetX);
                buf.writeDouble(j.targetZ);
                buf.writeDouble(j.runwayX);
                buf.writeDouble(j.runwayZ);
            }
            buf.writeInt(C2Wire.size(msg.hangarStates.length,256));
            for (int i = 0; i < msg.hangarStates.length; i++) {
                buf.writeInt(msg.hangarStates[i]);
                buf.m_130070_(C2Wire.string(msg.hangarAircraftNames[i],128));
                buf.writeInt(msg.hangarAircraftClasses[i]);
                buf.m_130070_(C2Wire.string(msg.hangarAircraftKeys[i],128));
            }
            buf.writeBoolean(msg.hasActiveOrbitFormation);
        }

        public static MapTelemetryPacket decode(FriendlyByteBuf buf) {
            int airportIndex = buf.readInt();
            int n = C2Wire.size(buf.readInt(),512);
            java.util.List<ClientAutoLandState.LiveJetInfo> jets = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                jets.add(new ClientAutoLandState.LiveJetInfo(
                        buf.readInt(),
                        C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.finite(buf.readFloat()), buf.readInt(),
                        buf.readBoolean(), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble())
                ));
            }
            int h = C2Wire.size(buf.readInt(),256);
            int[] states = new int[h];
            String[] names = new String[h];
            int[] classes = new int[h];
            String[] keys = new String[h];
            for (int i = 0; i < h; i++) {
                states[i] = buf.readInt();
                names[i] = buf.m_130136_(128);
                classes[i] = buf.readInt();
                keys[i] = buf.m_130136_(128);
            }
            return new MapTelemetryPacket(airportIndex, jets, states, names, classes, keys, buf.readBoolean());
        }

        public static void handle(MapTelemetryPacket msg, Supplier<NetworkEvent.Context> ctxSupplier) {
            if (msg.airportIndex != ClientAutoLandState.selectedAirportIndex) {
                ctxSupplier.get().setPacketHandled(true);
                return;
            }
            ClientAutoLandState.liveJets = msg.jets;
            ClientAutoLandState.hangarStates = msg.hangarStates;
            ClientAutoLandState.hangarAircraftNames = msg.hangarAircraftNames;
            ClientAutoLandState.hangarAircraftClasses = msg.hangarAircraftClasses;
            ClientAutoLandState.hangarAircraftKeys = msg.hangarAircraftKeys;
            ClientAutoLandState.hasActiveOrbitFormation = msg.hasActiveOrbitFormation;
            ctxSupplier.get().setPacketHandled(true);
        }
    }

    public record ChuteEntry(int entityId, int chuteType, float openProgress) {}
    public record CradleSyncEntry(int id, double x, double y, double z, float yaw, boolean loaded) {}
    public record FlyingBombSyncEntry(int id, double x, double y, double z, float yaw, float pitch,
                                      boolean chuteDeployed, float chuteOpen) {}

    public record KuangbiaoReleasePacket() {
        public static void encode(KuangbiaoReleasePacket p, FriendlyByteBuf buf) {}
        public static KuangbiaoReleasePacket decode(FriendlyByteBuf buf) { return new KuangbiaoReleasePacket(); }
        public static void handle(KuangbiaoReleasePacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if (ctx.getSender() != null) {
                KuangbiaoNukeManager.handleManualRelease(ctx.getSender(),true);
            }
            ctx.setPacketHandled(true);
        }
    }

    public record KuangbiaoDetonatePacket(double x, double burstY, double groundY, double z) {
        public static void encode(KuangbiaoDetonatePacket p, FriendlyByteBuf buf) {
            buf.writeDouble(p.x); buf.writeDouble(p.burstY); buf.writeDouble(p.groundY); buf.writeDouble(p.z);
        }
        public static KuangbiaoDetonatePacket decode(FriendlyByteBuf buf) {
            return new KuangbiaoDetonatePacket(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()));
        }
        public static void handle(KuangbiaoDetonatePacket p, Supplier<NetworkEvent.Context> supplier) {
            if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
                ClientBridge.apply(p);
            }
            supplier.get().setPacketHandled(true);
        }
    }

    public record KuangbiaoSyncPacket(java.util.List<CradleSyncEntry> cradles,
                                      java.util.List<Integer> loadedQ5Ids,
                                      java.util.List<FlyingBombSyncEntry> bombs) {
        public static void encode(KuangbiaoSyncPacket p, FriendlyByteBuf buf) {
            buf.writeInt(C2Wire.size(p.cradles.size(),512));
            for (CradleSyncEntry c : p.cradles) {
                buf.writeInt(c.id()); buf.writeDouble(c.x()); buf.writeDouble(c.y()); buf.writeDouble(c.z());
                buf.writeFloat(c.yaw()); buf.writeBoolean(c.loaded());
            }
            buf.writeInt(C2Wire.size(p.loadedQ5Ids.size(),512));
            for (int id : p.loadedQ5Ids) buf.writeInt(id);
            buf.writeInt(C2Wire.size(p.bombs.size(),128));
            for (FlyingBombSyncEntry b : p.bombs) {
                buf.writeInt(b.id()); buf.writeDouble(b.x()); buf.writeDouble(b.y()); buf.writeDouble(b.z());
                buf.writeFloat(b.yaw()); buf.writeFloat(b.pitch());
                buf.writeBoolean(b.chuteDeployed()); buf.writeFloat(b.chuteOpen());
            }
        }
        public static KuangbiaoSyncPacket decode(FriendlyByteBuf buf) {
            int cn = C2Wire.size(buf.readInt(),512);
            java.util.List<CradleSyncEntry> cradles = new java.util.ArrayList<>(cn);
            for (int i = 0; i < cn; i++) {
                cradles.add(new CradleSyncEntry(buf.readInt(), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.finite(buf.readFloat()), buf.readBoolean()));
            }
            int qn = C2Wire.size(buf.readInt(),512);
            java.util.List<Integer> q5s = new java.util.ArrayList<>(qn);
            for (int i = 0; i < qn; i++) q5s.add(buf.readInt());
            int bn = C2Wire.size(buf.readInt(),128);
            java.util.List<FlyingBombSyncEntry> bombs = new java.util.ArrayList<>(bn);
            for (int i = 0; i < bn; i++) {
                bombs.add(new FlyingBombSyncEntry(buf.readInt(), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.finite(buf.readFloat()), C2Wire.finite(buf.readFloat()), buf.readBoolean(), C2Wire.finite(buf.readFloat())));
            }
            return new KuangbiaoSyncPacket(cradles, q5s, bombs);
        }
        public static void handle(KuangbiaoSyncPacket p, Supplier<NetworkEvent.Context> supplier) {
            if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
                ClientBridge.apply(p);
            }
            supplier.get().setPacketHandled(true);
        }
    }

    public record AirdropTriggerPacket() {
        public static void encode(AirdropTriggerPacket p, FriendlyByteBuf buf) {}
        public static AirdropTriggerPacket decode(FriendlyByteBuf buf) { return new AirdropTriggerPacket(); }
        public static void handle(AirdropTriggerPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if (transport(ctx.getSender())) {
                AirdropManager.triggerAirdrop(ctx.getSender());
            }
            ctx.setPacketHandled(true);
        }
    }

    public record ToggleHatchPacket() {
        public static void encode(ToggleHatchPacket p, FriendlyByteBuf buf) {}
        public static ToggleHatchPacket decode(FriendlyByteBuf buf) { return new ToggleHatchPacket(); }
        public static void handle(ToggleHatchPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if (transport(ctx.getSender())) {
                AirdropManager.toggleHatch(ctx.getSender());
            }
            ctx.setPacketHandled(true);
        }
    }

    public record ToggleCargoPacket() {
        public static void encode(ToggleCargoPacket p, FriendlyByteBuf buf) {}
        public static ToggleCargoPacket decode(FriendlyByteBuf buf) { return new ToggleCargoPacket(); }
        public static void handle(ToggleCargoPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context ctx = supplier.get();
            if (transport(ctx.getSender())) {
                AirdropManager.toggleCargo(ctx.getSender());
            }
            ctx.setPacketHandled(true);
        }
    }

    public record ChuteSyncPacket(java.util.List<ChuteEntry> entries) {
        public static void encode(ChuteSyncPacket p, FriendlyByteBuf buf) {
            buf.writeInt(C2Wire.size(p.entries.size(),512));
            for (ChuteEntry e : p.entries) {
                buf.writeInt(e.entityId());
                buf.writeInt(e.chuteType());
                buf.writeFloat(e.openProgress());
            }
        }
        public static ChuteSyncPacket decode(FriendlyByteBuf buf) {
            int n = C2Wire.size(buf.readInt(),512);
            java.util.List<ChuteEntry> list = new java.util.ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                list.add(new ChuteEntry(buf.readInt(), buf.readInt(), C2Wire.finite(buf.readFloat())));
            }
            return new ChuteSyncPacket(list);
        }
        public static void handle(ChuteSyncPacket p, Supplier<NetworkEvent.Context> supplier) {
            if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
                ClientBridge.apply(p);
            }
            supplier.get().setPacketHandled(true);
        }
    }

    public static class ToggleExtremeModePacket {
        public final boolean enabled;
        public ToggleExtremeModePacket(boolean enabled) { this.enabled = enabled; }
        public static void encode(ToggleExtremeModePacket msg, FriendlyByteBuf buf) { buf.writeBoolean(msg.enabled); }
        public static ToggleExtremeModePacket decode(FriendlyByteBuf buf) { return new ToggleExtremeModePacket(buf.readBoolean()); }
        public static void handle(ToggleExtremeModePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sp = ctx.get().getSender();
            if (sp != null) {
                RunwayTower.setExtremeMode(msg.enabled);
                broadcastExtremeMode(msg.enabled);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public static class SyncExtremeModePacket {
        public final boolean enabled;
        public SyncExtremeModePacket(boolean enabled) { this.enabled = enabled; }
        public static void encode(SyncExtremeModePacket msg, FriendlyByteBuf buf) { buf.writeBoolean(msg.enabled); }
        public static SyncExtremeModePacket decode(FriendlyByteBuf buf) { return new SyncExtremeModePacket(buf.readBoolean()); }
        public static void handle(SyncExtremeModePacket msg, Supplier<NetworkEvent.Context> ctx) {
            if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
                ClientBridge.setExtremeMode(msg.enabled);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record SurveyorRunway(double x1, double y, double z1, double x2, double z2, double halfWidth, boolean saved) {}
    public record SurveyorTaxi(double x1, double y, double z1, double x2, double z2, boolean saved) {}
    public record SurveyorStand(double x, double y, double z, float yaw, boolean heavy, boolean saved) {}

    public record SurveyorSyncPacket(
            int mode,
            boolean hasRunwayStart, double rsx, double rsy, double rsz,
            boolean hasLastTaxi, double ltx, double lty, double ltz,
            java.util.List<SurveyorRunway> runways,
            java.util.List<SurveyorTaxi> taxiways,
            java.util.List<SurveyorStand> stands) {
        public static void encode(SurveyorSyncPacket p, FriendlyByteBuf buf) {
            buf.writeInt(p.mode);
            buf.writeBoolean(p.hasRunwayStart);
            if (p.hasRunwayStart) { buf.writeDouble(p.rsx); buf.writeDouble(p.rsy); buf.writeDouble(p.rsz); }
            buf.writeBoolean(p.hasLastTaxi);
            if (p.hasLastTaxi) { buf.writeDouble(p.ltx); buf.writeDouble(p.lty); buf.writeDouble(p.ltz); }
            buf.writeInt(C2Wire.size(p.runways.size(), 128));
            for (SurveyorRunway r : p.runways) {
                buf.writeDouble(r.x1); buf.writeDouble(r.y); buf.writeDouble(r.z1);
                buf.writeDouble(r.x2); buf.writeDouble(r.z2); buf.writeDouble(r.halfWidth);
                buf.writeBoolean(r.saved);
            }
            buf.writeInt(C2Wire.size(p.taxiways.size(), 512));
            for (SurveyorTaxi t : p.taxiways) {
                buf.writeDouble(t.x1); buf.writeDouble(t.y); buf.writeDouble(t.z1);
                buf.writeDouble(t.x2); buf.writeDouble(t.z2); buf.writeBoolean(t.saved);
            }
            buf.writeInt(C2Wire.size(p.stands.size(), 256));
            for (SurveyorStand s : p.stands) {
                buf.writeDouble(s.x); buf.writeDouble(s.y); buf.writeDouble(s.z);
                buf.writeFloat(s.yaw); buf.writeBoolean(s.heavy); buf.writeBoolean(s.saved);
            }
        }
        public static SurveyorSyncPacket decode(FriendlyByteBuf buf) {
            int mode = buf.readInt();
            boolean hasRs = buf.readBoolean();
            double rsx = hasRs ? C2Wire.coord(buf.readDouble()) : 0;
            double rsy = hasRs ? C2Wire.coord(buf.readDouble()) : 0;
            double rsz = hasRs ? C2Wire.coord(buf.readDouble()) : 0;
            boolean hasLt = buf.readBoolean();
            double ltx = hasLt ? C2Wire.coord(buf.readDouble()) : 0;
            double lty = hasLt ? C2Wire.coord(buf.readDouble()) : 0;
            double ltz = hasLt ? C2Wire.coord(buf.readDouble()) : 0;
            int rn = C2Wire.size(buf.readInt(), 128);
            java.util.List<SurveyorRunway> rws = new java.util.ArrayList<>(rn);
            for (int i = 0; i < rn; i++) {
                rws.add(new SurveyorRunway(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), Math.max(2.0, Math.min(80.0, C2Wire.coord(buf.readDouble()))), buf.readBoolean()));
            }
            int tn = C2Wire.size(buf.readInt(), 512);
            java.util.List<SurveyorTaxi> taxis = new java.util.ArrayList<>(tn);
            for (int i = 0; i < tn; i++) {
                taxis.add(new SurveyorTaxi(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), buf.readBoolean()));
            }
            int sn = C2Wire.size(buf.readInt(), 256);
            java.util.List<SurveyorStand> stands = new java.util.ArrayList<>(sn);
            for (int i = 0; i < sn; i++) {
                stands.add(new SurveyorStand(C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()),
                        C2Wire.finite(buf.readFloat()), buf.readBoolean(), buf.readBoolean()));
            }
            return new SurveyorSyncPacket(mode, hasRs, rsx, rsy, rsz, hasLt, ltx, lty, ltz, rws, taxis, stands);
        }
        public static void handle(SurveyorSyncPacket msg, Supplier<NetworkEvent.Context> ctx) {
            if (net.minecraftforge.fml.loading.FMLEnvironment.dist.isClient()) {
                ClientBridge.apply(msg);
            }
            ctx.get().setPacketHandled(true);
        }
    }

    public record PlannerSavePacket(
            String name,
            boolean hasBounds, double minX, double minZ, double maxX, double maxZ,
            java.util.List<SurveyorRunway> runways,
            java.util.List<SurveyorTaxi> taxiways,
            java.util.List<SurveyorStand> stands) {
        public static void encode(PlannerSavePacket p, FriendlyByteBuf buf) {
            buf.m_130070_(C2Wire.string(p.name == null ? "" : p.name, 64));
            buf.writeBoolean(p.hasBounds);
            if (p.hasBounds) {
                buf.writeDouble(p.minX); buf.writeDouble(p.minZ);
                buf.writeDouble(p.maxX); buf.writeDouble(p.maxZ);
            }
            buf.writeInt(C2Wire.size(p.runways.size(), 32));
            for (SurveyorRunway r : p.runways) {
                buf.writeDouble(r.x1); buf.writeDouble(r.z1);
                buf.writeDouble(r.x2); buf.writeDouble(r.z2);
            }
            buf.writeInt(C2Wire.size(p.taxiways.size(), 256));
            for (SurveyorTaxi t : p.taxiways) {
                buf.writeDouble(t.x1); buf.writeDouble(t.z1);
                buf.writeDouble(t.x2); buf.writeDouble(t.z2);
            }
            buf.writeInt(C2Wire.size(p.stands.size(), 128));
            for (SurveyorStand s : p.stands) {
                buf.writeDouble(s.x); buf.writeDouble(s.z);
                buf.writeFloat(s.yaw); buf.writeBoolean(s.heavy);
            }
        }
        public static PlannerSavePacket decode(FriendlyByteBuf buf) {
            String name = buf.m_130136_(64);
            boolean hasB = buf.readBoolean();
            double bMinX = hasB ? C2Wire.coord(buf.readDouble()) : 0;
            double bMinZ = hasB ? C2Wire.coord(buf.readDouble()) : 0;
            double bMaxX = hasB ? C2Wire.coord(buf.readDouble()) : 0;
            double bMaxZ = hasB ? C2Wire.coord(buf.readDouble()) : 0;
            int rn = C2Wire.size(buf.readInt(), 32);
            java.util.List<SurveyorRunway> rws = new java.util.ArrayList<>(rn);
            for (int i = 0; i < rn; i++) {
                rws.add(new SurveyorRunway(C2Wire.coord(buf.readDouble()), 0, C2Wire.coord(buf.readDouble()),
                        C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), 12.0, false));
            }
            int tn = C2Wire.size(buf.readInt(), 256);
            java.util.List<SurveyorTaxi> taxis = new java.util.ArrayList<>(tn);
            for (int i = 0; i < tn; i++) {
                taxis.add(new SurveyorTaxi(C2Wire.coord(buf.readDouble()), 0, C2Wire.coord(buf.readDouble()),
                        C2Wire.coord(buf.readDouble()), C2Wire.coord(buf.readDouble()), false));
            }
            int sn = C2Wire.size(buf.readInt(), 128);
            java.util.List<SurveyorStand> stands = new java.util.ArrayList<>(sn);
            for (int i = 0; i < sn; i++) {
                stands.add(new SurveyorStand(C2Wire.coord(buf.readDouble()), 0, C2Wire.coord(buf.readDouble()),
                        C2Wire.finite(buf.readFloat()), buf.readBoolean(), false));
            }
            return new PlannerSavePacket(name, hasB, bMinX, bMinZ, bMaxX, bMaxZ, rws, taxis, stands);
        }
        public static void handle(PlannerSavePacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sp = ctx.get().getSender();
            ctx.get().setPacketHandled(true);
            if (sp == null || !sp.m_21055_(ModItems.AIRPORT_PLANNER.get())) return;
            if (!AirportSurveyorItem.hasEditPermission(sp)) {
                sp.m_5661_(net.minecraft.network.chat.Component.m_237113_("§c[机场规划图] 需要 OP 权限（等级 2）才能保存服务器机场。"), false);
                return;
            }
            if (msg.runways.isEmpty() || msg.stands.isEmpty()) {
                sp.m_5661_(net.minecraft.network.chat.Component.m_237113_("§c[机场规划图] 至少需要 1 条跑道和 1 个停机位。"), false);
                return;
            }
            net.minecraft.server.level.ServerLevel level = sp.m_284548_();
            AirportConfig.Airport ap = new AirportConfig.Airport();
            ap.name = (msg.name != null && !msg.name.isBlank()) ? msg.name.trim()
                    : ("规划机场-" + (AirportConfig.getAirports().size() + 1));
            ap.type = "runway";
            ap.runways = new java.util.ArrayList<>();
            ap.hangars = new java.util.ArrayList<>();
            ap.connectorXs = new double[0];
            ap.taxiwayZ = 0.0;
            ap.turnSide = 1;
            ap.straightLength = 300;
            ap.patternWidth = 180;

            double fallbackY = Math.round(sp.m_20186_());
            for (int i = 0; i < msg.runways.size(); i++) {
                SurveyorRunway sr = msg.runways.get(i);
                double len = Math.hypot(sr.x2 - sr.x1, sr.z2 - sr.z1);
                if (len < 40.0) continue;
                int gx = (int) Math.floor(sr.x1), gz = (int) Math.floor(sr.z1);
                double gy = level.m_46805_(new net.minecraft.core.BlockPos(gx, (int) fallbackY, gz))
                        ? level.m_6924_(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, gx, gz)
                        : fallbackY;
                float yaw = (float) Math.toDegrees(Math.atan2(-(sr.x2 - sr.x1), sr.z2 - sr.z1));
                AirportConfig.Airport.Runway r = new AirportConfig.Airport.Runway();
                r.id = String.format("RWY-%02d", ap.runways.size() + 1);
                r.touchdownX = sr.x1; r.touchdownY = gy; r.touchdownZ = sr.z1;
                r.headingYaw = yaw; r.runwayLength = len; r.holdAltitude = gy + 55.0;
                r.straightLength = 300; r.patternWidth = 180; r.turnSide = 1;
                r.takeoffStartX = sr.x2; r.takeoffStartZ = sr.z2; r.takeoffYaw = yaw + 180f;
                r.minX = Math.min(sr.x1, sr.x2) - 20; r.maxX = Math.max(sr.x1, sr.x2) + 20;
                r.minZ = Math.min(sr.z1, sr.z2) - 20; r.maxZ = Math.max(sr.z1, sr.z2) + 20;
                ap.runways.add(r);
                if (ap.runways.size() == 1) {
                    ap.touchdownX = r.touchdownX; ap.touchdownY = r.touchdownY; ap.touchdownZ = r.touchdownZ;
                    ap.headingYaw = r.headingYaw; ap.runwayLength = r.runwayLength; ap.holdAltitude = r.holdAltitude;
                    ap.takeoffStartX = r.takeoffStartX; ap.takeoffStartZ = r.takeoffStartZ; ap.takeoffYaw = r.takeoffYaw;
                }
            }
            if (ap.runways.isEmpty()) {
                sp.m_5661_(net.minecraft.network.chat.Component.m_237113_("§c[机场规划图] 没有长度 ≥40m 的有效跑道。"), false);
                return;
            }
            double[][] segs = new double[msg.taxiways.size()][];
            for (int i = 0; i < msg.taxiways.size(); i++) {
                SurveyorTaxi t = msg.taxiways.get(i);
                segs[i] = new double[]{t.x1, t.z1, t.x2, t.z2};
            }
            ap.customTaxiwaySegments = segs;
            for (int i = 0; i < msg.stands.size(); i++) {
                SurveyorStand st = msg.stands.get(i);
                AirportConfig.Airport.Hangar h = new AirportConfig.Airport.Hangar();
                h.id = String.format("S-%02d", i + 1);
                h.parkX = st.x; h.parkZ = st.z;
                h.entryX = st.x; h.entryZ = st.z;
                h.exitYaw = st.yaw;
                h.size = st.heavy ? "heavy" : "standard";
                h.preferredRunway = ap.runways.get(0).id;
                ap.hangars.add(h);
            }
            AirportSurveyorItem.snapTaxiwaysToRunways(ap);
            int reachable = 0;
            boolean analyzed = false;
            try {
                AirportTopology topo = AirportTopology.analyze(ap);
                analyzed = true;
                for (AirportConfig.Airport.Runway rw : ap.runways()) {
                    AirportTopology.RunwayInfo info = topo.runwayInfo(rw.id);
                    if (info != null && (info.endAReachable() || info.endBReachable())) reachable++;
                }
            } catch (RuntimeException ignored) {
            }
            if (analyzed && reachable == 0) {
                sp.m_5661_(net.minecraft.network.chat.Component.m_237113_("§c[机场规划图] 校验失败：跑道与停机位未通过滑行道连通！请用滑行道连起来后再保存。"), false);
                return;
            }
            AirportConfig.putOrReplaceAirport(ap);
            AirportSurveyorItem.syncToClient(sp);
            sp.m_5661_(net.minecraft.network.chat.Component.m_237113_(String.format(
                    "§a[机场规划图] ✅ 已保存机场「%s」：跑道 %d 条 · 滑行道 %d 段 · 停机位 %d 个（可达跑道 %d/%d）",
                    ap.name, ap.runways.size(), segs.length, ap.hangars.size(), reachable, ap.runways.size())), false);
        }
    }

    public record SurveyorActionPacket(int action) {
        public static void encode(SurveyorActionPacket p, FriendlyByteBuf buf) { buf.writeByte(p.action); }
        public static SurveyorActionPacket decode(FriendlyByteBuf buf) { return new SurveyorActionPacket(buf.readByte()); }
        public static void handle(SurveyorActionPacket msg, Supplier<NetworkEvent.Context> ctx) {
            ServerPlayer sp = ctx.get().getSender();
            ctx.get().setPacketHandled(true);
            if (sp == null) return;
            if (msg.action == 0) AirportSurveyorItem.undoLast(sp);
            else if (msg.action == 1) AirportSurveyorItem.clearSession(sp);
        }
    }
}
