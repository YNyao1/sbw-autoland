package com.yn.sbwautoland;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.yn.sbwautoland.C2Plot.*;

/**
 * Interactive 2D top-down Airport Planner Screen (reuses C2Plot + JourneyMap tiles).
 */
public final class AirportPlannerScreen extends Screen {
    private static final int TOOL_RUNWAY = 0;
    private static final int TOOL_TAXI   = 1;
    private static final int TOOL_STAND  = 2;
    private static final int TOOL_BOUNDS = 3;
    private static final int TOOL_ERASE  = 4;

    private static final int COL_RUNWAY = 0xffffcc00;
    private static final int COL_TAXI   = 0xff33ccff;
    private static final int COL_STAND  = 0xff44ff66;
    private static final int COL_BOUNDS = 0xffc878ff;
    private static final int COL_ERASE  = 0xffff6666;

    private C2Plot view;
    private double homeX, homeZ;
    private int tool = TOOL_RUNWAY;
    private String statusMsg = "左键绘制 · 右键拖图 · 滚轮缩放 · 1~5 切工具（5=橡皮擦）· Ctrl+Z 撤销";
    private int statusColor = MUTED;

    private record DraftRunway(double x1, double z1, double x2, double z2) {}
    private record DraftTaxi(double x1, double z1, double x2, double z2) {}
    private record DraftStand(double x, double z, float yaw, boolean heavy) {}

    private boolean standHeavy = false;

    private final List<DraftRunway> runways = new ArrayList<>();
    private final List<DraftTaxi> taxiways = new ArrayList<>();
    private final List<DraftStand> stands = new ArrayList<>();
    private double[] boundsRect = null; // {minX, minZ, maxX, maxZ}
    private final List<String> undoStack = new ArrayList<>();

    // Drag / interactive state
    private boolean draggingLeft = false;
    private boolean draggingPan = false;
    private double dragStartWx, dragStartWz;
    private double panLastMx, panLastMy;
    private double[] lastTaxiNode = null; // {wx, wz}
    private double[] pendingStand = null; // {wx, wz} — 1st click picks position, 2nd click picks exit direction

    private record Btn(String label, int x1, int y1, int x2, int y2, int color, Runnable action, boolean active) {}
    private final List<Btn> buttons = new ArrayList<>();
    private int toolbarH = 26;

    private AirportPlannerScreen() {
        super(Component.literal("机场规划绘图台"));
        var player = Minecraft.getInstance().player;
        homeX = player != null ? player.getX() : 0;
        homeZ = player != null ? player.getZ() : 0;
    }

    static void open() {
        Minecraft.getInstance().setScreen(new AirportPlannerScreen());
    }

    @Override
    protected void init() {
        view = new C2Plot(width, height, homeX, homeZ, 500.0);
        JourneyMapTileLoader.prepare();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void rebuildButtons() {
        buttons.clear();
        int pad = 6;
        int gap = 4;
        int row1Y1 = 4, row1Y2 = 22;
        int row2Y1 = 26, row2Y2 = 44;

        // Left tool buttons (wrap cleanly onto row 2 if screen is narrow)
        record ToolDef(String label, int color, boolean active, Runnable action) {}
        List<ToolDef> left = List.of(
                new ToolDef("[1]跑道", COL_RUNWAY, tool == TOOL_RUNWAY, () -> { tool = TOOL_RUNWAY; lastTaxiNode = null; pendingStand = null; setStatus("跑道模式：左键拖出起点→终点（战斗机≥150m，重型机≥230m）", COL_RUNWAY); }),
                new ToolDef("[2]滑行道", COL_TAXI, tool == TOOL_TAXI, () -> { tool = TOOL_TAXI; pendingStand = null; setStatus("滑行道模式：左键连续点节点连线（8m内自动吸附），右键断笔", COL_TAXI); }),
                new ToolDef("[3]机位", COL_STAND, tool == TOOL_STAND, () -> { tool = TOOL_STAND; lastTaxiNode = null; pendingStand = null; setStatus("停机位(" + (standHeavy ? "重型30×30m" : "标准18×18m") + ")：第1次左键选位置，第2次左键定方向（右键取消，按S切尺寸）", COL_STAND); }),
                new ToolDef(standHeavy ? "[S]重型" : "[S]标准", standHeavy ? 0xff33ffaa : COL_STAND, standHeavy, () -> {
                    standHeavy = !standHeavy;
                    setStatus("已切换停机位规格：" + (standHeavy ? "重型机位（30×30m，需≥230m跑道）" : "标准机位（18×18m，需≥150m跑道）"), standHeavy ? 0xff33ffaa : COL_STAND);
                }),
                new ToolDef("[4]范围", COL_BOUNDS, tool == TOOL_BOUNDS, () -> { tool = TOOL_BOUNDS; lastTaxiNode = null; pendingStand = null; setStatus("范围模式：左键拉框标定机场边界（可选）", COL_BOUNDS); }),
                new ToolDef("[5]橡皮", COL_ERASE, tool == TOOL_ERASE, () -> { tool = TOOL_ERASE; lastTaxiNode = null; pendingStand = null; setStatus("橡皮擦模式：左键点击任意草稿元素即可删除", COL_ERASE); })
        );
        List<ToolDef> right = List.of(
                new ToolDef("保存机场", 0xff44ff88, false, this::saveAirport),
                new ToolDef("清空", 0xffff736d, false, this::clearAll),
                new ToolDef("撤销", GOLD, false, this::undoLast)
        );

        int leftW = 0;
        for (ToolDef t : left) leftW += font.width(t.label) + 10 + gap;
        int rightW = 0;
        for (ToolDef t : right) rightW += font.width(t.label) + 10 + gap;

        boolean twoRows = (pad + leftW + rightW + pad) > view.w;
        toolbarH = twoRows ? 48 : 26;

        int x = pad;
        int y1 = row1Y1, y2 = row1Y2;
        for (ToolDef t : left) {
            int bw = font.width(t.label) + 10;
            if (x + bw > view.w - pad && y1 == row1Y1) {
                x = pad;
                y1 = row2Y1;
                y2 = row2Y2;
                toolbarH = 48;
            }
            buttons.add(new Btn(t.label, x, y1, x + bw, y2, t.color, t.action, t.active));
            x += bw + gap;
        }

        int rx = view.w - pad;
        int ry1 = twoRows ? row2Y1 : row1Y1;
        int ry2 = twoRows ? row2Y2 : row1Y2;
        for (ToolDef t : right) {
            int bw = font.width(t.label) + 10;
            buttons.add(new Btn(t.label, rx - bw, ry1, rx, ry2, t.color, t.action, false));
            rx -= bw + gap;
        }
    }

    private void setStatus(String s, int col) {
        statusMsg = s;
        statusColor = col;
    }

    private double[] snapPoint(double wx, double wz) {
        double bestD = 8.0;
        double bx = Math.floor(wx) + 0.5, bz = Math.floor(wz) + 0.5;
        for (DraftRunway r : runways) {
            double[] proj = AirportSurveyorItem.projectOntoSegment(wx, wz, r.x1, r.z1, r.x2, r.z2);
            double d = Math.hypot(wx - proj[0], wz - proj[1]);
            if (d < bestD) { bestD = d; bx = proj[0]; bz = proj[1]; }
        }
        for (DraftTaxi t : taxiways) {
            double[] proj = AirportSurveyorItem.projectOntoSegment(wx, wz, t.x1, t.z1, t.x2, t.z2);
            double d = Math.hypot(wx - proj[0], wz - proj[1]);
            if (d < bestD) { bestD = d; bx = proj[0]; bz = proj[1]; }
        }
        for (DraftStand st : stands) {
            double d = Math.hypot(wx - st.x, wz - st.z);
            if (d < bestD) { bestD = d; bx = st.x; bz = st.z; }
        }
        return new double[]{bx, bz};
    }

    private void eraseNearest(double wx, double wz) {
        double maxDist = Math.max(12.0, 14.0 / Math.max(0.1, view.scale));
        double bestD = maxDist;
        String bestType = null;
        int bestIdx = -1;
        for (int i = 0; i < stands.size(); i++) {
            DraftStand st = stands.get(i);
            double d = Math.hypot(wx - st.x, wz - st.z);
            if (d < bestD) { bestD = d; bestType = "stand"; bestIdx = i; }
        }
        for (int i = 0; i < taxiways.size(); i++) {
            DraftTaxi t = taxiways.get(i);
            double[] p = AirportSurveyorItem.projectOntoSegment(wx, wz, t.x1, t.z1, t.x2, t.z2);
            double d = Math.hypot(wx - p[0], wz - p[1]);
            if (d < bestD) { bestD = d; bestType = "taxi"; bestIdx = i; }
        }
        for (int i = 0; i < runways.size(); i++) {
            DraftRunway r = runways.get(i);
            double[] p = AirportSurveyorItem.projectOntoSegment(wx, wz, r.x1, r.z1, r.x2, r.z2);
            double d = Math.hypot(wx - p[0], wz - p[1]);
            if (d < bestD) { bestD = d; bestType = "runway"; bestIdx = i; }
        }
        if (bestType == null && boundsRect != null) {
            if (wx >= boundsRect[0] && wx <= boundsRect[2] && wz >= boundsRect[1] && wz <= boundsRect[3]) {
                boundsRect = null;
                setStatus("已删除机场范围框", COL_ERASE);
                return;
            }
        }
        if (bestType == null) {
            setStatus("附近没有可删除的草稿元素（请贴近跑道/滑行道/机位点击）", MUTED);
            return;
        }
        switch (bestType) {
            case "stand" -> { stands.remove(bestIdx); setStatus("已删除停机位 S-" + String.format("%02d", bestIdx + 1), COL_ERASE); }
            case "taxi" -> { taxiways.remove(bestIdx); setStatus("已删除 1 段滑行道（剩余 " + taxiways.size() + " 段）", COL_ERASE); }
            case "runway" -> { runways.remove(bestIdx); setStatus("已删除跑道 RWY-" + String.format("%02d", bestIdx + 1), COL_ERASE); }
            default -> {}
        }
    }

    private void undoLast() {
        if (pendingStand != null) {
            pendingStand = null;
            setStatus("已取消待定停机位位置", GOLD);
            return;
        }
        if (undoStack.isEmpty()) {
            setStatus("没有可撤销的步骤", MUTED);
            return;
        }
        String last = undoStack.remove(undoStack.size() - 1);
        switch (last) {
            case "runway" -> { if (!runways.isEmpty()) runways.remove(runways.size() - 1); }
            case "taxi" -> {
                if (!taxiways.isEmpty()) {
                    DraftTaxi removed = taxiways.remove(taxiways.size() - 1);
                    lastTaxiNode = new double[]{removed.x1, removed.z1};
                }
            }
            case "stand" -> { if (!stands.isEmpty()) stands.remove(stands.size() - 1); }
            case "bounds" -> boundsRect = null;
            default -> {}
        }
        setStatus("已撤销上一步 (" + last + ")", GOLD);
    }

    private void clearAll() {
        runways.clear();
        taxiways.clear();
        stands.clear();
        boundsRect = null;
        undoStack.clear();
        lastTaxiNode = null;
        pendingStand = null;
        draggingLeft = false;
        setStatus("已清空当前规划草稿", 0xffff736d);
    }

    private void saveAirport() {
        if (runways.isEmpty()) {
            setStatus("请至少绘制 1 条跑道（工具 [1]）", 0xffff736d);
            return;
        }
        if (stands.isEmpty()) {
            setStatus("请至少放置 1 个停机位（工具 [3]）", 0xffff736d);
            return;
        }
        List<NetworkHandler.SurveyorRunway> rws = new ArrayList<>();
        for (DraftRunway r : runways) {
            rws.add(new NetworkHandler.SurveyorRunway(r.x1, 0, r.z1, r.x2, r.z2, 12.0, false));
        }
        List<NetworkHandler.SurveyorTaxi> txs = new ArrayList<>();
        for (DraftTaxi t : taxiways) {
            txs.add(new NetworkHandler.SurveyorTaxi(t.x1, 0, t.z1, t.x2, t.z2, false));
        }
        List<NetworkHandler.SurveyorStand> sts = new ArrayList<>();
        for (DraftStand st : stands) {
            sts.add(new NetworkHandler.SurveyorStand(st.x, 0, st.z, st.yaw, st.heavy, false));
        }
        boolean hasB = boundsRect != null;
        NetworkHandler.sendPlannerSave(new NetworkHandler.PlannerSavePacket(
                "",
                hasB, hasB ? boundsRect[0] : 0, hasB ? boundsRect[1] : 0,
                hasB ? boundsRect[2] : 0, hasB ? boundsRect[3] : 0,
                rws, txs, sts));
        setStatus("已提交服务端校验并保存机场！", 0xff44ff88);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (my <= toolbarH) {
            if (button == 0) {
                for (Btn b : buttons) {
                    if (mx >= b.x1 && mx <= b.x2 && my >= b.y1 && my <= b.y2) {
                        b.action.run();
                        return true;
                    }
                }
            }
            return true;
        }
        if (button == 1 || button == 2) {
            if (button == 1 && tool == TOOL_STAND && pendingStand != null) {
                pendingStand = null;
                setStatus("已取消待定停机位（可重新左键选位置）", COL_STAND);
            } else if (button == 1 && tool == TOOL_TAXI && lastTaxiNode != null) {
                lastTaxiNode = null;
                setStatus("已断开当前滑行道折线（可另起分支或右键拖图）", COL_TAXI);
            }
            draggingPan = true;
            panLastMx = mx;
            panLastMy = my;
            return true;
        }
        if (button == 0) {
            double wx = view.wx(mx), wz = view.wz(my);
            if (tool == TOOL_ERASE) {
                eraseNearest(wx, wz);
                return true;
            }
            if (tool == TOOL_STAND) {
                if (pendingStand == null) {
                    pendingStand = new double[]{Math.floor(wx) + 0.5, Math.floor(wz) + 0.5};
                    setStatus("已选定停机位中心 (" + (int) pendingStand[0] + ", " + (int) pendingStand[1] + ")，移动鼠标瞄准出库方向后再次左键确认（右键取消）", GOLD);
                } else {
                    double dx = wx - pendingStand[0], dz = wz - pendingStand[1];
                    float yaw = Math.hypot(dx, dz) >= 1.5
                            ? (float) Math.toDegrees(Math.atan2(-dx, dz))
                            : (Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getYRot() : 0f);
                    stands.add(new DraftStand(pendingStand[0], pendingStand[1], yaw, standHeavy));
                    undoStack.add("stand");
                    setStatus(String.format("已添加%s停机位 %s-%02d：(%d, %d) 出库朝向 %.0f°",
                            standHeavy ? "重型" : "标准", standHeavy ? "H" : "S",
                            stands.size(), (int) pendingStand[0], (int) pendingStand[1], yaw), standHeavy ? 0xff33ffaa : COL_STAND);
                    pendingStand = null;
                }
                return true;
            }
            if (tool == TOOL_TAXI) {
                double[] pt = snapPoint(wx, wz);
                if (lastTaxiNode != null) {
                    if (Math.hypot(pt[0] - lastTaxiNode[0], pt[1] - lastTaxiNode[1]) >= 2.0) {
                        taxiways.add(new DraftTaxi(lastTaxiNode[0], lastTaxiNode[1], pt[0], pt[1]));
                        undoStack.add("taxi");
                    }
                }
                lastTaxiNode = pt;
                setStatus("滑行道节点 (" + (int) pt[0] + ", " + (int) pt[1] + ") · 共 " + taxiways.size() + " 段", COL_TAXI);
                return true;
            }
            double[] pt = (tool == TOOL_RUNWAY) ? snapPoint(wx, wz) : new double[]{Math.floor(wx) + 0.5, Math.floor(wz) + 0.5};
            draggingLeft = true;
            dragStartWx = pt[0];
            dragStartWz = pt[1];
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingPan) {
            view.x -= (mx - panLastMx) / view.scale;
            view.z -= (my - panLastMy) / view.scale;
            panLastMx = mx;
            panLastMy = my;
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (draggingPan && (button == 1 || button == 2)) {
            draggingPan = false;
            return true;
        }
        if (draggingLeft && button == 0) {
            draggingLeft = false;
            double wx = view.wx(mx), wz = view.wz(my);
            if (tool == TOOL_RUNWAY) {
                double[] end = snapPoint(wx, wz);
                double len = Math.hypot(end[0] - dragStartWx, end[1] - dragStartWz);
                if (len < 150.0) {
                    setStatus("跑道太短 (" + (int) len + "m)，战斗机起降至少需 150m（重型机需 230m）", 0xffff736d);
                } else {
                    runways.add(new DraftRunway(dragStartWx, dragStartWz, end[0], end[1]));
                    undoStack.add("runway");
                    float yaw = (float) Math.toDegrees(Math.atan2(-(end[0] - dragStartWx), end[1] - dragStartWz));
                    String tier = len >= 230.0 ? "全机型通用" : "仅战斗机/轻型";
                    setStatus(String.format("已添加跑道 RWY-%02d：长 %.0fm（%s），航向 %.0f°", runways.size(), len, tier, yaw), COL_RUNWAY);
                }
            } else if (tool == TOOL_STAND) {
                double dx = wx - dragStartWx, dz = wz - dragStartWz;
                float yaw = Math.hypot(dx, dz) >= 2.0
                        ? (float) Math.toDegrees(Math.atan2(-dx, dz))
                        : (Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getYRot() : 0f);
                stands.add(new DraftStand(dragStartWx, dragStartWz, yaw, standHeavy));
                undoStack.add("stand");
                setStatus(String.format("已添加%s停机位 %s-%02d：(%d, %d) 朝向 %.0f°",
                        standHeavy ? "重型" : "标准", standHeavy ? "H" : "S",
                        stands.size(), (int) dragStartWx, (int) dragStartWz, yaw), standHeavy ? 0xff33ffaa : COL_STAND);
            } else if (tool == TOOL_BOUNDS) {
                double minX = Math.min(dragStartWx, wx), maxX = Math.max(dragStartWx, wx);
                double minZ = Math.min(dragStartWz, wz), maxZ = Math.max(dragStartWz, wz);
                if (maxX - minX >= 20 && maxZ - minZ >= 20) {
                    boundsRect = new double[]{minX, minZ, maxX, maxZ};
                    undoStack.add("bounds");
                    setStatus(String.format("已框定机场范围：%.0fm × %.0fm", maxX - minX, maxZ - minZ), COL_BOUNDS);
                } else {
                    setStatus("机场范围框太小（至少 20m × 20m）", 0xffff736d);
                }
            }
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        double beforeX = view.wx(mx), beforeZ = view.wz(my);
        double factor = delta > 0 ? 1.2 : 1.0 / 1.2;
        view.scale = Math.max(0.08, Math.min(8.0, view.scale * factor));
        view.x += beforeX - view.wx(mx);
        view.z += beforeZ - view.wz(my);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == 49) { tool = TOOL_RUNWAY; lastTaxiNode = null; pendingStand = null; return true; }
        if (key == 50) { tool = TOOL_TAXI; pendingStand = null; return true; }
        if (key == 51) { tool = TOOL_STAND; lastTaxiNode = null; pendingStand = null; return true; }
        if (key == 52) { tool = TOOL_BOUNDS; lastTaxiNode = null; pendingStand = null; return true; }
        if (key == 53 || key == 261) { tool = TOOL_ERASE; lastTaxiNode = null; pendingStand = null; setStatus("橡皮擦模式：左键点击任意草稿元素即可删除", COL_ERASE); return true; }
        if (key == 83) { standHeavy = !standHeavy; setStatus("已切换停机位规格：" + (standHeavy ? "重型机位（30×30m）" : "标准机位（18×18m）"), standHeavy ? 0xff33ffaa : COL_STAND); return true; }
        if (key == 259 || (key == 90 && (mods & 2) != 0)) { undoLast(); return true; } // Backspace or Ctrl+Z
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        view.w = width;
        view.h = height;
        rebuildButtons();
        JourneyMapTileLoader.prepare();
        JourneyMapTileLoader.upload();

        // 1. Background map via C2Plot (JourneyMap tiles + aviation grid)
        view.render(new Draw() {
            public void rect(int x, int y, int a, int b, int c) { g.fill(x, y, x + a, y + b, c); }
            public void label(String s, int x, int y, int c) { g.drawString(font, s, x, y, c); }
            public void image(ResourceLocation id, int x, int y, int size, int width, int height) {
                g.blit(id, x, y, 0f, 0f, size, size, size, size);
            }
        }, Set.of(), null);

        // 2. Existing saved airports from latest surveyor sync (soft translucent colors)
        NetworkHandler.SurveyorSyncPacket synced = AirportSurveyorClientRenderer.latestState();
        if (synced != null) {
            for (var r : synced.runways()) {
                drawRunway2D(g, r.x1(), r.z1(), r.x2(), r.z2(), r.saved() ? 0x66cc9922 : 0x99ffcc00, null);
            }
            for (var t : synced.taxiways()) {
                drawLine2D(g, t.x1(), t.z1(), t.x2(), t.z2(), t.saved() ? 0x553399cc : 0x9933ccff, 2);
            }
            for (var st : synced.stands()) {
                drawStand2D(g, st.x(), st.z(), st.yaw(), st.heavy(), st.saved() ? 0x6633aa55 : 0x9944ff66);
            }
        }

        // 3. Active draft elements
        if (boundsRect != null) {
            drawRect2D(g, boundsRect[0], boundsRect[1], boundsRect[2], boundsRect[3], COL_BOUNDS, 0x22c878ff);
        }
        for (int i = 0; i < runways.size(); i++) {
            DraftRunway r = runways.get(i);
            int len = (int) Math.hypot(r.x2 - r.x1, r.z2 - r.z1);
            drawRunway2D(g, r.x1, r.z1, r.x2, r.z2, COL_RUNWAY, String.format("RWY-%02d (%dm)", i + 1, len));
        }
        for (DraftTaxi t : taxiways) {
            drawLine2D(g, t.x1, t.z1, t.x2, t.z2, COL_TAXI, 2);
            drawNode2D(g, t.x1, t.z1, COL_TAXI);
            drawNode2D(g, t.x2, t.z2, COL_TAXI);
        }
        for (DraftStand st : stands) {
            drawStand2D(g, st.x, st.z, st.yaw, st.heavy, st.heavy ? 0xff33ffaa : COL_STAND);
        }

        // 4. Live rubber-band & hover previews
        if (my > toolbarH && my < view.h - 20) {
            double wx = view.wx(mx), wz = view.wz(my);
            if (draggingLeft) {
                if (tool == TOOL_RUNWAY) {
                    double[] end = snapPoint(wx, wz);
                    int len = (int) Math.hypot(end[0] - dragStartWx, end[1] - dragStartWz);
                    int rCol = len < 150 ? 0xccff5555 : (len < 230 ? 0xccffee55 : 0xcc55ff88);
                    String rLbl = len < 150 ? (len + "m (需≥150m)") : (len < 230 ? (len + "m 轻/战斗机") : (len + "m 全机型"));
                    drawRunway2D(g, dragStartWx, dragStartWz, end[0], end[1], rCol, rLbl);
                } else if (tool == TOOL_STAND) {
                    double dx = wx - dragStartWx, dz = wz - dragStartWz;
                    float yaw = Math.hypot(dx, dz) >= 2.0 ? (float) Math.toDegrees(Math.atan2(-dx, dz)) : 0f;
                    drawStand2D(g, dragStartWx, dragStartWz, yaw, standHeavy, standHeavy ? 0xcc66ffcc : 0xcc88ff99);
                } else if (tool == TOOL_BOUNDS) {
                    drawRect2D(g, Math.min(dragStartWx, wx), Math.min(dragStartWz, wz),
                            Math.max(dragStartWx, wx), Math.max(dragStartWz, wz), COL_BOUNDS, 0x33c878ff);
                }
            } else if (tool == TOOL_STAND) {
                if (pendingStand != null) {
                    double dx = wx - pendingStand[0], dz = wz - pendingStand[1];
                    float yaw = Math.hypot(dx, dz) >= 1.5
                            ? (float) Math.toDegrees(Math.atan2(-dx, dz))
                            : (Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getYRot() : 0f);
                    drawStand2D(g, pendingStand[0], pendingStand[1], yaw, standHeavy, 0xffffe055);
                    g.drawString(font, String.format("出库朝向 %.0f°（左键确认 / 右键取消）", yaw), mx + 10, my - 12, GOLD);
                } else {
                    float defaultYaw = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getYRot() : 0f;
                    double sx = Math.floor(wx) + 0.5, sz = Math.floor(wz) + 0.5;
                    drawStand2D(g, sx, sz, defaultYaw, standHeavy, standHeavy ? 0x9933ffaa : 0x9944ff66);
                    g.drawString(font, standHeavy ? "重型 30×30m（第1次左键选位置）" : "标准 18×18m（第1次左键选位置）",
                            mx + 10, my - 12, standHeavy ? 0xff33ffaa : COL_STAND);
                }
            } else if (tool == TOOL_TAXI) {
                double[] end = snapPoint(wx, wz);
                boolean snapped = Math.hypot(end[0] - (Math.floor(wx) + 0.5), end[1] - (Math.floor(wz) + 0.5)) > 0.01;
                if (lastTaxiNode != null) {
                    drawLine2D(g, lastTaxiNode[0], lastTaxiNode[1], end[0], end[1], 0xaa99eeff, 2);
                    drawNode2D(g, lastTaxiNode[0], lastTaxiNode[1], 0xffffffff);
                }
                drawNode2D(g, end[0], end[1], snapped ? 0xff44ff66 : 0xaa99eeff);
            }
        }

        // 5. Player position marker
        var player = Minecraft.getInstance().player;
        if (player != null) {
            int px = view.px(player.getX()), py = view.py(player.getZ());
            g.fill(px - 3, py - 3, px + 4, py + 4, 0xffffffff);
            g.fill(px - 2, py - 2, px + 3, py + 3, 0xff22aaff);
        }

        // 6. Top toolbar & bottom status bar
        g.fill(0, 0, view.w, toolbarH, INK);
        g.fill(0, toolbarH - 1, view.w, toolbarH, CYAN);
        for (Btn b : buttons) {
            boolean hov = mx >= b.x1 && mx <= b.x2 && my >= b.y1 && my <= b.y2;
            int fill = b.active ? 0xff163a4a : (hov ? PANEL : 0xff0a1924);
            g.fill(b.x1, b.y1, b.x2, b.y2, b.color);
            g.fill(b.x1 + 1, b.y1 + 1, b.x2 - 1, b.y2 - 1, fill);
            g.drawString(font, b.label, b.x1 + 5, b.y1 + 5, b.color);
        }

        g.fill(0, view.h - 20, view.w, view.h, INK);
        String coords = String.format("X %d  Z %d  |  跑道 %d · 滑行道 %d · 机位 %d",
                (int) view.wx(mx), (int) view.wz(my), runways.size(), taxiways.size(), stands.size());
        g.drawString(font, statusMsg, 8, view.h - 14, statusColor);
        g.drawString(font, coords, view.w - font.width(coords) - 8, view.h - 14, TEXT);
    }

    private void drawRunway2D(GuiGraphics g, double x1, double z1, double x2, double z2, int col, String label) {
        double dx = x2 - x1, dz = z2 - z1;
        double len = Math.hypot(dx, dz);
        if (len < 1.0) return;
        double px = -dz / len * 12.0, pz = dx / len * 12.0;
        drawLine2D(g, x1, z1, x2, z2, col, 2);
        drawLine2D(g, x1 + px, z1 + pz, x2 + px, z2 + pz, col, 1);
        drawLine2D(g, x1 - px, z1 - pz, x2 - px, z2 - pz, col, 1);
        drawLine2D(g, x1 + px, z1 + pz, x1 - px, z1 - pz, col, 2);
        drawLine2D(g, x2 + px, z2 + pz, x2 - px, z2 - pz, col, 2);
        if (label != null) {
            int mx = view.px((x1 + x2) * 0.5), my = view.py((z1 + z2) * 0.5);
            g.drawString(font, label, mx + 4, my - 10, col);
        }
    }

    private void drawStand2D(GuiGraphics g, double x, double z, float yaw, boolean heavy, int col) {
        int px = view.px(x), py = view.py(z);
        double hs = heavy ? 15.0 : 9.0;
        int r = Math.max(heavy ? 5 : 3, (int) Math.round(hs * view.scale));
        g.fill(px - r, py - r, px + r, py - r + 1, col);
        g.fill(px - r, py + r - 1, px + r, py + r, col);
        g.fill(px - r, py - r, px - r + 1, py + r, col);
        g.fill(px + r - 1, py - r, px + r, py + r, col);
        double rad = Math.toRadians(yaw);
        drawLine2D(g, x, z, x - Math.sin(rad) * (hs + 3.5), z + Math.cos(rad) * (hs + 3.5), 0xffeeff66, 2);
    }

    private void drawRect2D(GuiGraphics g, double minX, double minZ, double maxX, double maxZ, int border, int fill) {
        int x1 = view.px(minX), y1 = view.py(minZ), x2 = view.px(maxX), y2 = view.py(maxZ);
        if (x2 < x1) { int t = x1; x1 = x2; x2 = t; }
        if (y2 < y1) { int t = y1; y1 = y2; y2 = t; }
        g.fill(x1, y1, x2, y2, fill);
        g.fill(x1, y1, x2, y1 + 1, border);
        g.fill(x1, y2 - 1, x2, y2, border);
        g.fill(x1, y1, x1 + 1, y2, border);
        g.fill(x2 - 1, y1, x2, y2, border);
    }

    private void drawNode2D(GuiGraphics g, double wx, double wz, int col) {
        int px = view.px(wx), py = view.py(wz);
        g.fill(px - 2, py - 2, px + 3, py + 3, col);
    }

    private void drawLine2D(GuiGraphics g, double x1, double z1, double x2, double z2, int col, int thick) {
        int ax = view.px(x1), ay = view.py(z1), bx = view.px(x2), by = view.py(z2);
        int steps = Math.max(2, (int) Math.hypot(bx - ax, by - ay));
        int half = thick / 2;
        for (int i = 0; i <= steps; i++) {
            int x = ax + (bx - ax) * i / steps;
            int y = ay + (by - ay) * i / steps;
            g.fill(x - half, y - half, x + half + 1, y + half + 1, col);
        }
    }
}
