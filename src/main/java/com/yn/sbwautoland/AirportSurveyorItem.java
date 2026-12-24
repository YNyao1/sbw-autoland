package com.yn.sbwautoland;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * In-world airport surveyor: lay out runways, taxiways and stands, validate, then save the airport.
 */
public class AirportSurveyorItem extends Item {
    private static final String[] MODE_NAMES = {
            "1. 标定跑道两端",
            "2. 连接滑行道节点",
            "3. 标定标准停机位（战斗机 18×18m）",
            "4. 标定重型停机位（运输/轰炸机 30×30m）",
            "5. 校验连通性 & 保存机场"
    };
    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static int counter = 0;

    static final class Session {
        final String name;
        int mode = 0;
        final AirportConfig.Airport airport = new AirportConfig.Airport();
        double[] runwayStart;
        double[] lastTaxiNode; // {x, y, z}
        double[] pendingStand; // {x, y, z, heavy(0/1)} — 1st click locks center for preview, 2nd click confirms heading
        final List<double[]> taxiNodes = new ArrayList<>();
        final List<Double> taxiSegYs = new ArrayList<>();
        final List<Double> standYs = new ArrayList<>();
        final List<String[]> undo = new ArrayList<>();

        Session(String name) {
            this.name = name;
            airport.name = name;
            airport.type = "runway";
            airport.runways = new ArrayList<>();
            airport.hangars = new ArrayList<>();
            airport.connectorXs = new double[0];
            airport.taxiwayZ = 0.0;
            airport.customTaxiwaySegments = new double[0][];
            airport.turnSide = 1;
            airport.straightLength = 300;
            airport.patternWidth = 180;
        }
    }

    public AirportSurveyorItem(Properties props) {
        super(props);
    }

    public static void clearSessions() {
        SESSIONS.clear();
    }

    static boolean hasEditPermission(ServerPlayer sp) {
        return !SbwAutoLandConfig.requireOpToEditAirports() || sp.hasPermissions(2);
    }

    private static Session session(Player player) {
        return SESSIONS.computeIfAbsent(player.getUUID(), id -> new Session("机场-" + (++counter)));
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slotId, boolean isSelected) {
        if (level.isClientSide || !(entity instanceof ServerPlayer sp)) return;
        boolean holding = isSelected || sp.getOffhandItem() == stack;
        if (holding && (level.getGameTime() + sp.getId()) % 40 == 0) {
            syncToClient(sp);
        }
    }

    static void syncToClient(ServerPlayer sp) {
        Session s = SESSIONS.get(sp.getUUID());
        List<NetworkHandler.SurveyorRunway> rws = new ArrayList<>();
        List<NetworkHandler.SurveyorTaxi> taxis = new ArrayList<>();
        List<NetworkHandler.SurveyorStand> stands = new ArrayList<>();

        // 1. Include already-saved airports in softer translucent colors (within 1500m)
        for (AirportConfig.Airport ap : AirportConfig.getAirports()) {
            if (Math.hypot(ap.touchdownX - sp.getX(), ap.touchdownZ - sp.getZ()) > 1500.0) continue;
            for (AirportConfig.Airport.Runway r : ap.runways()) {
                if (rws.size() >= 120) break;
                double ex = r.touchdownX + r.fwdX() * r.runwayLength;
                double ez = r.touchdownZ + r.fwdZ() * r.runwayLength;
                rws.add(new NetworkHandler.SurveyorRunway(r.touchdownX, r.touchdownY, r.touchdownZ, ex, ez, 12.0, true));
            }
            if (ap.customTaxiwaySegments != null) {
                for (double[] seg : ap.customTaxiwaySegments) {
                    if (taxis.size() >= 480 || seg == null || seg.length < 4) break;
                    taxis.add(new NetworkHandler.SurveyorTaxi(seg[0], ap.touchdownY, seg[1], seg[2], seg[3], true));
                }
            }
            if (ap.hangars != null) {
                for (AirportConfig.Airport.Hangar h : ap.hangars) {
                    if (stands.size() >= 220) break;
                    stands.add(new NetworkHandler.SurveyorStand(h.parkX, ap.touchdownY, h.parkZ, h.exitYaw, "heavy".equals(h.size), true));
                }
            }
        }

        // 2. Active surveying session in bright zone colors
        int mode = 0;
        boolean hasRs = false; double rsx = 0, rsy = 0, rsz = 0;
        boolean hasLt = false; double ltx = 0, lty = 0, ltz = 0;
        boolean hasPs = false; double psx = 0, psy = 0, psz = 0; boolean psHeavy = false;
        if (s != null) {
            mode = s.mode;
            if (s.runwayStart != null) {
                hasRs = true; rsx = s.runwayStart[0]; rsy = s.runwayStart[1]; rsz = s.runwayStart[2];
            }
            if (s.lastTaxiNode != null) {
                hasLt = true; ltx = s.lastTaxiNode[0]; lty = s.lastTaxiNode[1]; ltz = s.lastTaxiNode[2];
            }
            if (s.pendingStand != null) {
                hasPs = true; psx = s.pendingStand[0]; psy = s.pendingStand[1]; psz = s.pendingStand[2];
                psHeavy = s.pendingStand[3] > 0.5;
            }
            for (AirportConfig.Airport.Runway r : s.airport.runways) {
                if (rws.size() >= 128) break;
                double ex = r.touchdownX + r.fwdX() * r.runwayLength;
                double ez = r.touchdownZ + r.fwdZ() * r.runwayLength;
                rws.add(new NetworkHandler.SurveyorRunway(r.touchdownX, r.touchdownY, r.touchdownZ, ex, ez, 12.0, false));
            }
            if (s.airport.customTaxiwaySegments != null) {
                for (int i = 0; i < s.airport.customTaxiwaySegments.length && taxis.size() < 512; i++) {
                    double[] seg = s.airport.customTaxiwaySegments[i];
                    if (seg == null || seg.length < 4) continue;
                    double ty = i < s.taxiSegYs.size() ? s.taxiSegYs.get(i) : sp.getY();
                    taxis.add(new NetworkHandler.SurveyorTaxi(seg[0], ty, seg[1], seg[2], seg[3], false));
                }
            }
            for (int i = 0; i < s.airport.hangars.size() && stands.size() < 256; i++) {
                AirportConfig.Airport.Hangar h = s.airport.hangars.get(i);
                double sy = i < s.standYs.size() ? s.standYs.get(i) : sp.getY();
                stands.add(new NetworkHandler.SurveyorStand(h.parkX, sy, h.parkZ, h.exitYaw, "heavy".equals(h.size), false));
            }
        }
        NetworkHandler.syncSurveyor(sp, new NetworkHandler.SurveyorSyncPacket(
                mode, hasRs, rsx, rsy, rsz, hasLt, ltx, lty, ltz, hasPs, psx, psy, psz, psHeavy, rws, taxis, stands));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) return InteractionResultHolder.success(stack);
        if (!(player instanceof ServerPlayer sp) || !(level instanceof ServerLevel sl)) {
            return InteractionResultHolder.success(stack);
        }
        if (!hasEditPermission(sp)) {
            msg(sp, "§c[机场测绘棒] 需要 OP 权限（等级 2）才能编辑并保存服务器机场配置。");
            return InteractionResultHolder.success(stack);
        }
        Session s = session(sp);

        if (sp.isShiftKeyDown()) {
            s.mode = (s.mode + 1) % MODE_NAMES.length;
            s.runwayStart = null;
            s.lastTaxiNode = null;
            s.pendingStand = null;
            msg(sp, "§6[机场测绘棒] 模式 -> §e" + MODE_NAMES[s.mode] + " §7(" + s.name + ")");
            syncToClient(sp);
            return InteractionResultHolder.success(stack);
        }

        if (s.mode == 4) {
            validateAndSave(sp, s);
            syncToClient(sp);
            return InteractionResultHolder.success(stack);
        }

        Vec3 eye = sp.getEyePosition();
        Vec3 end = eye.add(sp.getLookAngle().scale(80.0));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE,
                ClipContext.Fluid.NONE, sp));
        if (hit.getType() == HitResult.Type.MISS) {
            msg(sp, "§c[机场测绘棒] 80m 内未对准地面方块。");
            return InteractionResultHolder.success(stack);
        }
        Vec3 p = hit.getLocation();
        double x = Math.floor(p.x) + 0.5;
        double y = p.y;
        double z = Math.floor(p.z) + 0.5;
        switch (s.mode) {
            case 0 -> clickRunway(sp, sl, s, x, y, z);
            case 1 -> clickTaxiway(sp, sl, s, x, y, z);
            case 2 -> clickStand(sp, sl, s, x, y, z, false);
            case 3 -> clickStand(sp, sl, s, x, y, z, true);
            default -> s.mode = 0;
        }
        syncToClient(sp);
        return InteractionResultHolder.success(stack);
    }

    private static void clickRunway(ServerPlayer sp, ServerLevel level, Session s, double x, double y, double z) {
        if (s.runwayStart == null) {
            s.runwayStart = new double[]{x, y, z};
            drawMarker(level, x, y, z, 0xffcc00);
            msg(sp, String.format("§e[测绘] 跑道起点 (%.1f, %.1f, %.1f)，再点终点。", x, y, z));
            return;
        }
        double[] a = s.runwayStart;
        double dx = x - a[0], dz = z - a[2];
        double len = Math.hypot(dx, dz);
        if (len < 150.0) {
            msg(sp, "§c[测绘] 跑道太短 (" + String.format("%.1f", len) + "m)，战斗机起降至少需 150m（重型机需 230m），请重新点终点。");
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        AirportConfig.Airport.Runway r = new AirportConfig.Airport.Runway();
        r.id = "RWY-" + String.format("%02d", s.airport.runways.size() + 1);
        r.touchdownX = a[0]; r.touchdownY = a[1]; r.touchdownZ = a[2];
        r.headingYaw = yaw; r.runwayLength = len; r.holdAltitude = a[1] + 55.0;
        r.straightLength = 300; r.patternWidth = 180; r.turnSide = 1;
        r.takeoffStartX = x; r.takeoffStartZ = z; r.takeoffYaw = yaw + 180f;
        r.minX = Math.min(a[0], x) - 20; r.maxX = Math.max(a[0], x) + 20;
        r.minZ = Math.min(a[2], z) - 20; r.maxZ = Math.max(a[2], z) + 20;
        s.airport.runways.add(r);
        s.undo.add(new String[]{"runway", r.id});
        if (s.airport.runways.size() == 1) {
            s.airport.touchdownX = a[0]; s.airport.touchdownY = a[1]; s.airport.touchdownZ = a[2];
            s.airport.headingYaw = yaw; s.airport.runwayLength = len; s.airport.holdAltitude = a[1] + 55.0;
            s.airport.takeoffStartX = x; s.airport.takeoffStartZ = z; s.airport.takeoffYaw = yaw + 180f;
        }
        s.runwayStart = null;
        drawLine(level, a[0], a[1] + 0.3, a[2], x, y + 0.3, z, 0xffcc00);
        msg(sp, String.format("§a[测绘] 跑道 %s: 长 %.1fm 朝向 %.0f°", r.id, len, yaw));
    }

    private static void clickTaxiway(ServerPlayer sp, ServerLevel level, Session s, double x, double y, double z) {
        double[] snapped = snapToSession(s, x, z, 6.0);
        x = snapped[0];
        z = snapped[1];
        if (s.lastTaxiNode != null) {
            double[] prev = s.lastTaxiNode;
            double[][] old = s.airport.customTaxiwaySegments;
            double[][] segs = new double[old.length + 1][];
            System.arraycopy(old, 0, segs, 0, old.length);
            segs[old.length] = new double[]{prev[0], prev[2], x, z};
            s.airport.customTaxiwaySegments = segs;
            s.taxiSegYs.add(y);
            s.undo.add(new String[]{"taxi", "1"});
            drawLine(level, prev[0], y + 0.3, prev[2], x, y + 0.3, z, 0x33ccff);
        }
        s.lastTaxiNode = new double[]{x, y, z};
        s.taxiNodes.add(new double[]{x, y, z});
        drawMarker(level, x, y, z, 0x33ccff);
        msg(sp, String.format("§b[测绘] 滑行道节点 (%.1f, %.1f)%s，共 %d 段。",
                x, z, snapped[2] > 0.5 ? " §a(已吸附)" : "", s.airport.customTaxiwaySegments.length));
    }

    private static double[] snapToSession(Session s, double x, double z, double maxDist) {
        double bestD = maxDist;
        double bx = x, bz = z;
        boolean snapped = false;
        for (AirportConfig.Airport.Runway r : s.airport.runways) {
            double[] proj = projectOntoSegment(x, z, r.touchdownX, r.touchdownZ, r.takeoffStartX, r.takeoffStartZ);
            double d = Math.hypot(x - proj[0], z - proj[1]);
            if (d < bestD) { bestD = d; bx = proj[0]; bz = proj[1]; snapped = true; }
        }
        for (double[] node : s.taxiNodes) {
            double d = Math.hypot(x - node[0], z - node[2]);
            if (d < bestD) { bestD = d; bx = node[0]; bz = node[2]; snapped = true; }
        }
        if (s.airport.customTaxiwaySegments != null) {
            for (double[] seg : s.airport.customTaxiwaySegments) {
                if (seg == null || seg.length < 4) continue;
                double[] proj = projectOntoSegment(x, z, seg[0], seg[1], seg[2], seg[3]);
                double d = Math.hypot(x - proj[0], z - proj[1]);
                if (d < bestD) { bestD = d; bx = proj[0]; bz = proj[1]; snapped = true; }
            }
        }
        for (AirportConfig.Airport.Hangar h : s.airport.hangars) {
            double d = Math.hypot(x - h.parkX, z - h.parkZ);
            if (d < bestD) { bestD = d; bx = h.parkX; bz = h.parkZ; snapped = true; }
        }
        return new double[]{bx, bz, snapped ? 1.0 : 0.0};
    }

    static double[] projectOntoSegment(double px, double pz, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double len2 = dx * dx + dz * dz;
        if (len2 < 1e-9) return new double[]{ax, az};
        double t = Math.max(0.0, Math.min(1.0, ((px - ax) * dx + (pz - az) * dz) / len2));
        return new double[]{ax + t * dx, az + t * dz};
    }

    /**
     * Auto-snaps taxiway endpoints that enter a runway box (within 14m of runway centerline)
     * directly onto the runway centerline, and welds near-touching taxiway endpoints (<= 2.0m),
     * so hand-drawn airports never fail connectivity over sub-block alignment gaps.
     */
    static void snapTaxiwaysToRunways(AirportConfig.Airport ap) {
        if (ap == null) return;
        // Always invalidate cached graph/topology so newly added or snapped taxiways take effect immediately!
        ap.setTaxiwayGraph(null);
        if (ap.customTaxiwaySegments == null || ap.customTaxiwaySegments.length == 0) return;
        List<AirportConfig.Airport.Runway> rws = ap.runways();
        // 1. Weld near-touching taxiway endpoints (<= 2.0m) FIRST so separate strokes join cleanly
        List<double[]> anchors = new ArrayList<>();
        for (double[] seg : ap.customTaxiwaySegments) {
            if (seg == null || seg.length < 4) continue;
            for (int end = 0; end < 2; end++) {
                double px = seg[end * 2], pz = seg[end * 2 + 1];
                double[] matched = null;
                for (double[] a : anchors) {
                    if (Math.hypot(px - a[0], pz - a[1]) <= 2.0) { matched = a; break; }
                }
                if (matched != null) {
                    seg[end * 2] = matched[0];
                    seg[end * 2 + 1] = matched[1];
                } else {
                    anchors.add(new double[]{px, pz});
                }
            }
        }
        // 2. Snap any taxiway endpoint within runway half-width + margin (14m) onto the exact runway centerline LAST
        //    (so welding can never pull a snapped endpoint back off the runway centerline)
        for (double[] seg : ap.customTaxiwaySegments) {
            if (seg == null || seg.length < 4) continue;
            for (int end = 0; end < 2; end++) {
                double px = seg[end * 2], pz = seg[end * 2 + 1];
                double bestD = 14.0;
                double bx = px, bz = pz;
                for (AirportConfig.Airport.Runway r : rws) {
                    double tFwdX = -Math.sin(Math.toRadians(r.takeoffYaw));
                    double tFwdZ = Math.cos(Math.toRadians(r.takeoffYaw));
                    double ax, az, cx, cz;
                    if (Math.abs(tFwdX) > 0.005 && Math.abs(tFwdZ) > 0.005) {
                        ax = r.takeoffStartX - tFwdX * 15.0;
                        az = r.takeoffStartZ - tFwdZ * 15.0;
                        cx = r.takeoffStartX + tFwdX * (r.runwayLength + 45.0);
                        cz = r.takeoffStartZ + tFwdZ * (r.runwayLength + 45.0);
                    } else if (Math.abs(tFwdX) >= Math.abs(tFwdZ)) {
                        double rz = (r.takeoffStartZ != 0.0 || r.touchdownZ == 0.0) ? r.takeoffStartZ : r.touchdownZ;
                        ax = r.minX; az = rz; cx = r.maxX; cz = rz;
                    } else {
                        double rx = (r.takeoffStartX != 0.0 || r.touchdownX == 0.0) ? r.takeoffStartX : r.touchdownX;
                        ax = rx; az = r.minZ; cx = rx; cz = r.maxZ;
                    }
                    double[] proj = projectOntoSegment(px, pz, ax, az, cx, cz);
                    double d = Math.hypot(px - proj[0], pz - proj[1]);
                    if (d < bestD) {
                        bestD = d;
                        bx = proj[0];
                        bz = proj[1];
                    }
                }
                seg[end * 2] = bx;
                seg[end * 2 + 1] = bz;
            }
        }
    }

    private static void clickStand(ServerPlayer sp, ServerLevel level, Session s, double x, double y, double z, boolean heavy) {
        if (s.pendingStand == null) {
            s.pendingStand = new double[]{x, y, z, heavy ? 1.0 : 0.0};
            drawMarker(level, x, y, z, heavy ? 0x33ffaa : 0x66ff66);
            msg(sp, String.format("§e[测绘] 已锁定%s停机位中心 (%.1f, %.1f)，移动准星瞄准出库方向后再次右键确认（潜行+左键取消）。",
                    heavy ? "重型(30×30m)" : "标准(18×18m)", x, z));
            return;
        }
        double px = s.pendingStand[0], py = s.pendingStand[1], pz = s.pendingStand[2];
        boolean isHeavy = s.pendingStand[3] > 0.5;
        double dx = x - px, dz = z - pz;
        float yaw = Math.hypot(dx, dz) >= 1.5
                ? (float) Math.toDegrees(Math.atan2(-dx, dz))
                : sp.getYRot();
        s.pendingStand = null;
        AirportConfig.Airport.Hangar h = new AirportConfig.Airport.Hangar();
        h.id = String.format(isHeavy ? "H-%02d" : "S-%02d", s.airport.hangars.size() + 1);
        h.parkX = px; h.parkZ = pz;
        h.entryX = px; h.entryZ = pz;
        h.exitYaw = yaw;
        h.size = isHeavy ? "heavy" : "standard";
        if (!s.airport.runways.isEmpty()) h.preferredRunway = s.airport.runways.get(0).id;
        s.airport.hangars.add(h);
        s.standYs.add(py);
        s.undo.add(new String[]{"stand", h.id});
        drawMarker(level, px, py, pz, isHeavy ? 0x33ffaa : 0x66ff66);
        msg(sp, String.format("§a[测绘] 已放置%s停机位 %s: (%.1f, %.1f) 出库朝向 %.0f°",
                isHeavy ? "重型" : "标准", h.id, px, pz, h.exitYaw));
    }

    private static void validateAndSave(ServerPlayer sp, Session s) {
        AirportConfig.Airport ap = s.airport;
        if (ap.runways == null || ap.runways.isEmpty()) {
            msg(sp, "§c[测绘] 校验失败：尚未标定任何跑道。");
            return;
        }
        if (ap.hangars == null || ap.hangars.isEmpty()) {
            msg(sp, "§c[测绘] 校验失败：尚未标定任何停机位。");
            return;
        }
        snapTaxiwaysToRunways(ap);
        int reachable = 0;
        boolean analyzed = false;
        try {
            AirportTopology topo = AirportTopology.analyze(ap);
            analyzed = true;
            for (AirportConfig.Airport.Runway rw : ap.runways()) {
                AirportTopology.RunwayInfo info = topo.runwayInfo(rw.id);
                if (info != null && (info.endAReachable() || info.endBReachable())) reachable++;
            }
        } catch (RuntimeException e) {
            msg(sp, "§e[测绘] 拓扑分析不可用：" + e.getMessage() + "，仍按基础校验保存。");
        }
        if (analyzed && reachable == 0) {
            msg(sp, "§c[测绘] 校验未通过：当前没有任何跑道与停机位通过滑行道连通！请切回模式 2 补连滑行道后再保存。");
            return;
        }
        AirportConfig.putOrReplaceAirport(ap);
        msg(sp, String.format("§a[测绘] 已保存机场「%s」：跑道 %d 条、滑行道 %d 段、停机位 %d 个，可达跑道 %d/%d。",
                ap.name, ap.runways.size(), ap.customTaxiwaySegments == null ? 0 : ap.customTaxiwaySegments.length,
                ap.hangars.size(), reachable, ap.runways.size()));
        SESSIONS.remove(sp.getUUID());
    }

    /** Sneak + left click in mid-air (client-side): send undo packet so flying players can undo too. */
    public static void onLeftClickEmpty(PlayerInteractEvent.LeftClickEmpty event) {
        Player player = event.getEntity();
        if (!(player.getMainHandItem().getItem() instanceof AirportSurveyorItem)) return;
        if (!player.isShiftKeyDown()) return;
        NetworkHandler.sendSurveyorAction(0);
    }

    /** Sneak + left click on block: undo the last marker in the current session. */
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        Player player = event.getEntity();
        if (!(player.getMainHandItem().getItem() instanceof AirportSurveyorItem)) return;
        if (!player.isShiftKeyDown()) return;
        event.setCanceled(true);
        if (event.getLevel().isClientSide) return;
        if (player instanceof ServerPlayer sp) {
            undoLast(sp);
        }
    }

    static void undoLast(ServerPlayer sp) {
        if (sp == null) return;
        if (!hasEditPermission(sp)) {
            msg(sp, "§c[机场测绘棒] 需要 OP 权限（等级 2）才能编辑机场。");
            return;
        }
        Session s = SESSIONS.get(sp.getUUID());
        if (s == null) {
            sp.displayClientMessage(Component.literal("§7[测绘] 当前没有可撤销的标定步骤。"), true);
            return;
        }
        if (s.pendingStand != null) {
            s.pendingStand = null;
            sp.displayClientMessage(Component.literal("§e[测绘] 已取消未确认的停机位预览。"), true);
            syncToClient(sp);
            return;
        }
        if (s.runwayStart != null) {
            s.runwayStart = null;
            sp.displayClientMessage(Component.literal("§e[测绘] 已取消未完成的跑道起点。"), true);
            syncToClient(sp);
            return;
        }
        if (s.undo.isEmpty()) {
            if (s.lastTaxiNode != null) {
                s.lastTaxiNode = null;
                if (!s.taxiNodes.isEmpty()) s.taxiNodes.remove(s.taxiNodes.size() - 1);
                sp.displayClientMessage(Component.literal("§e[测绘] 已取消滑行道起点节点。"), true);
                syncToClient(sp);
            } else {
                sp.displayClientMessage(Component.literal("§7[测绘] 当前没有可撤销的标定步骤。"), true);
            }
            return;
        }
        String[] last = s.undo.remove(s.undo.size() - 1);
        switch (last[0]) {
            case "runway" -> s.airport.runways.removeIf(r -> r.id.equals(last[1]));
            case "stand" -> {
                s.airport.hangars.removeIf(h -> h.id.equals(last[1]));
                if (!s.standYs.isEmpty()) s.standYs.remove(s.standYs.size() - 1);
            }
            case "taxi" -> {
                double[][] old = s.airport.customTaxiwaySegments;
                if (old.length > 0) {
                    double[][] segs = new double[old.length - 1][];
                    System.arraycopy(old, 0, segs, 0, segs.length);
                    s.airport.customTaxiwaySegments = segs;
                }
                if (!s.taxiSegYs.isEmpty()) s.taxiSegYs.remove(s.taxiSegYs.size() - 1);
                if (!s.taxiNodes.isEmpty()) {
                    s.taxiNodes.remove(s.taxiNodes.size() - 1);
                    s.lastTaxiNode = s.taxiNodes.isEmpty() ? null : s.taxiNodes.get(s.taxiNodes.size() - 1);
                }
            }
            default -> { }
        }
        sp.displayClientMessage(Component.literal("§e[测绘] 已撤销上一步（" + last[0] + "），剩余 " + s.undo.size() + " 步。"), true);
        syncToClient(sp);
    }

    static void clearSession(ServerPlayer sp) {
        if (sp == null) return;
        SESSIONS.remove(sp.getUUID());
        msg(sp, "§e[测绘] 已清空当前未保存的测绘草稿。");
        syncToClient(sp);
    }

    private static void drawMarker(ServerLevel level, double x, double y, double z, int rgb) {
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(
                ((rgb >> 16) & 0xff) / 255f, ((rgb >> 8) & 0xff) / 255f, (rgb & 0xff) / 255f), 1.4f);
        level.sendParticles(dust, x, y + 1.0, z, 12, 0.4, 0.6, 0.4, 0.0);
    }

    private static void drawLine(ServerLevel level, double x1, double y1, double z1,
                                 double x2, double y2, double z2, int rgb) {
        DustParticleOptions dust = new DustParticleOptions(new Vector3f(
                ((rgb >> 16) & 0xff) / 255f, ((rgb >> 8) & 0xff) / 255f, (rgb & 0xff) / 255f), 1.2f);
        int steps = (int) Math.min(64, Math.max(4, Math.hypot(x2 - x1, z2 - z1) / 2.0));
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            level.sendParticles(dust, x1 + (x2 - x1) * t, y1 + (y2 - y1) * t, z1 + (z2 - z1) * t, 1, 0, 0, 0, 0);
        }
    }

    private static void msg(ServerPlayer sp, String text) {
        sp.displayClientMessage(Component.literal(text), false);
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.literal("潜行 + 右键：切换测绘模式（跑道 / 滑行道 / 停机位 / 校验保存）"));
        tooltip.add(Component.literal("右键地面：记录当前模式的标定点（滑行道自动吸附跑道中线）"));
        tooltip.add(Component.literal("潜行 + 左键（空中/地面均可）：撤销上一步标定"));
        tooltip.add(Component.literal("指令：/autoland survey clear 清空草稿 · /autoland delete <编号> 删机场"));
    }
}
