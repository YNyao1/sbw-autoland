package com.yn.sbwautoland;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import static com.yn.sbwautoland.C2Plot.*;
import static com.yn.sbwautoland.C2Wire.*;
import static com.yn.sbwautoland.C2Policy.Kind;

public final class TacticalStrikeMapScreen extends Screen {
    private static final int TOP_BAR_Y = 8;
    private static final int TOP_BAR_H = 26;
    private static final int BOT_BAR_H = 22;
    private static final float RADIAL_INNER = 36f;
    private static final float RADIAL_OUTER = 92f;
    private static final float RADIAL_HOVER_OUTER = 96f;

    private final long source;
    private double homeX, homeZ, span;
    private boolean global;
    private C2Plot view;
    private final Set<UUID> selected = new LinkedHashSet<>();
    private UUID pinned;
    private boolean box, drag, right, cardVisible, confirming;
    private UUID follow;
    private double startX, startY, tx, tz;
    private int cx, cy;
    private long pressed, lastClick, armed;
    private String armKey = "";

    private record Slice(String label, Op action, int accent) {}
    private final List<Slice> menu = new ArrayList<>();

    // Interactive A->B bombing line state
    private boolean awaitingBombEnd;
    private double bombAx, bombAz;

    // Interactive drag-radius zone drawing state (CAP blue / S&D red / RECON violet)
    private Op awaitingZoneOp;
    private double zoneCx, zoneCz;

    public TacticalStrikeMapScreen() { this(null); }

    private TacticalStrikeMapScreen(C2DisplayEntity b) {
        super(Component.literal("联合战术调度台"));
        source = b == null ? HAND : b.getBlockPos().asLong();
        if (b == null) {
            var player = Minecraft.getInstance().player;
            homeX = player.getX();
            homeZ = player.getZ();
            span = 1500;
        } else {
            homeX = b.x;
            homeZ = b.z;
            span = b.span;
            global = b.global;
        }
    }

    static void open(C2DisplayEntity b) {
        Minecraft.getInstance().setScreen(new TacticalStrikeMapScreen(b));
    }

    @Override
    protected void init() {
        view = new C2Plot(width, height, homeX, homeZ, span);
        menu.clear();
        C2Client.lastWatch = -100;
        C2Client.interact(source);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    private void cancel() {
        if (!armKey.isEmpty() && Minecraft.getInstance().player != null)
            C2Client.send(Op.CANCEL, source, 0, 0, 0, List.of());
        armKey = "";
        confirming = false;
        awaitingBombEnd = false;
        awaitingZoneOp = null;
        menu.clear();
        box = drag = right = false;
    }

    @Override
    public void removed() { cancel(); }

    @Override
    public void tick() {
        C2Client.interact(source);
        if (!armKey.isEmpty()) {
            if (confirming && selection().stream().anyMatch(Row::active)) {
                armKey = "";
                confirming = false;
                menu.clear();
            } else return;
        }
        if (global) view.fit();
        if (follow != null) {
            var group = groups().get(follow);
            if (group == null) follow = null;
            else {
                view.x = group.get(0).x();
                view.z = group.get(0).z();
            }
        }
        if (!C2Client.rows.isEmpty()) selected.retainAll(C2Client.rows.keySet());
        if (pinned != null && !groups().containsKey(pinned)) pinned = null;
    }

    private int extremeX1() { return view.w - 176; }
    private int extremeX2() { return view.w - 92; }
    private int globalX1() { return view.w - 86; }
    private int globalX2() { return view.w - 14; }

    private boolean overlay(double x, double y) {
        if (y < TOP_BAR_Y + TOP_BAR_H + 4 || y >= view.h - BOT_BAR_H - 8) return true;
        if (cardVisible && x >= 10 && x <= 238 && y >= TOP_BAR_Y + TOP_BAR_H + 6 && y <= TOP_BAR_Y + TOP_BAR_H + 66)
            return true;
        int gCount = Math.min(9, groups().size());
        if (gCount > 0) {
            int topY = view.h - BOT_BAR_H - 12 - gCount * 20;
            if (x >= view.w - 138 && x <= view.w - 10 && y >= topY && y < view.h - BOT_BAR_H - 10)
                return true;
        }
        return false;
    }

    private Row hit(double x, double y) {
        if (overlay(x, y) || !menu.isEmpty() || !armKey.isEmpty()) return null;
        Row best = null;
        double distance = 10;
        for (Row r : C2Client.rows.values()) {
            if (r.kind() == Kind.STAND) continue;
            double d = Math.hypot(x - view.px(r.x()), y - view.py(r.z()));
            if (d < distance) {
                best = r;
                distance = d;
            }
        }
        return best;
    }

    private void selectGroup(UUID id) {
        var list = groups().get(id);
        if (list == null) return;
        if (id.equals(pinned) && C2Client.clock - lastClick < 8) {
            follow = id;
            view.x = list.get(0).x();
            view.z = list.get(0).z();
            view.scale = view.w / 700.;
            global = false;
        }
        if (!id.equals(pinned)) follow = null;
        pinned = id;
        lastClick = C2Client.clock;
        selected.clear();
        for (Row r : list) selected.add(r.id());
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if ((!menu.isEmpty() || !armKey.isEmpty() || awaitingZoneOp != null || awaitingBombEnd) && key != 256)
            return true;
        if (key >= 49 && key <= 57) {
            var ids = List.copyOf(groups().keySet());
            for (var id : ids) if (shortcut(id) == key - 48) selectGroup(id);
            return true;
        }
        if (key == 256 && (!menu.isEmpty() || !armKey.isEmpty() || awaitingBombEnd || awaitingZoneOp != null)) {
            cancel();
            return true;
        }
        if (key == 256 && pinned != null) {
            pinned = follow = null;
            selected.clear();
            return true;
        }
        if (key == 71) {
            camera(global ? Op.LOCAL : Op.GLOBAL);
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private double currentZoneRadius(double mx, double my) {
        double raw = Math.hypot(view.wx(mx) - zoneCx, view.wz(my) - zoneCz);
        if (raw < 15.0) {
            return awaitingZoneOp == Op.CAP ? 220.0 : 200.0;
        }
        return Math.max(80.0, Math.min(450.0, Math.round(raw / 5.0) * 5.0));
    }

    private int hoveredSliceIndex(double mx, double my) {
        if (menu.isEmpty()) return -1;
        double dx = mx - cx, dy = my - cy;
        double dist = Math.hypot(dx, dy);
        if (dist < RADIAL_INNER - 4 || dist > RADIAL_HOVER_OUTER + 10) return -1;
        int n = menu.size();
        if (n == 1) return 0;
        double step = (2.0 * Math.PI) / n;
        // Slice 0 is centered at 12 o'clock (-PI/2)
        double ang = Math.atan2(dy, dx) + Math.PI / 2.0 + step / 2.0;
        while (ang < 0) ang += 2.0 * Math.PI;
        while (ang >= 2.0 * Math.PI) ang -= 2.0 * Math.PI;
        return ((int) Math.floor(ang / step)) % n;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        // Confirming dragged zone radius (CAP blue / S&D red / RECON violet)
        if (awaitingZoneOp != null) {
            if (button == 0) {
                List<Pick> picks = selection().stream().map(Row::pick).toList();
                if (!picks.isEmpty() && picks.size() <= 64) {
                    double radius = currentZoneRadius(x, y);
                    C2Client.send(awaitingZoneOp, source, zoneCx, zoneCz, radius, picks);
                    String name = awaitingZoneOp == Op.CAP ? "蓝圈空优"
                            : awaitingZoneOp == Op.SEARCH_DESTROY ? "红圈清剿" : "侦察天眼";
                    C2Client.notify("已下达" + name + " · 半径 " + (int) radius + "m");
                }
            }
            awaitingZoneOp = null;
            return true;
        }
        // Confirming A->B bombing endpoint
        if (awaitingBombEnd) {
            if (button == 0) {
                List<Pick> picks = selection().stream().map(Row::pick).toList();
                if (!picks.isEmpty() && picks.size() <= 64) {
                    C2Client.sendBombLine(source, bombAx, bombAz, view.wx(x), view.wz(y), picks);
                    C2Client.notify("已下达 A→B 拉线轰炸航线");
                }
            }
            awaitingBombEnd = false;
            return true;
        }
        // Radial wheel selection
        if (!menu.isEmpty()) {
            Slice clicked = null;
            if (button == 0) {
                int idx = hoveredSliceIndex(x, y);
                if (idx >= 0 && idx < menu.size()) clicked = menu.get(idx);
            }
            if (clicked == null || clicked.action == Op.CANCEL) {
                cancel();
            } else if (clicked.action == Op.CONFIRM && (C2Client.clock - armed < 7 || !C2Client.armed
                    || C2Client.acknowledged != source || C2Client.permit.equals(NONE))) {
                C2Client.notify("请核对目标后再次确认");
                return true;
            } else {
                invoke(clicked.action);
            }
            menu.clear();
            return true;
        }
        if (!armKey.isEmpty()) return true;
        startX = x;
        startY = y;
        if (button != 0 && overlay(x, y)) return true;
        if (button == 1) {
            right = true;
            pressed = System.nanoTime();
            return true;
        }
        if (button != 0) return false;

        // Top bar buttons
        if (y >= TOP_BAR_Y + 3 && y <= TOP_BAR_Y + TOP_BAR_H - 3) {
            if (x >= extremeX1() && x <= extremeX2()) {
                boolean next = !C2Client.extremeMode;
                C2Client.extremeMode = next;
                NetworkHandler.sendToggleExtremeMode(next);
                C2Client.notify(next ? "⚡ 极限调度模式已开启：抬轮即放行 + 紧凑五边流水线" : "标准调度模式：18m 净空放行 + 稳妥五边间距");
                return true;
            }
            if (x >= globalX1() && x <= globalX2()) {
                camera(global ? Op.LOCAL : Op.GLOBAL);
                return true;
            }
        }

        // Right-bottom flight group pills
        int i = 0;
        for (UUID id : groups().keySet()) {
            if (i >= 9) break;
            int py = view.h - BOT_BAR_H - 12 - (i + 1) * 20;
            if (x >= view.w - 138 && x <= view.w - 10 && y >= py && y <= py + 17) {
                selectGroup(id);
                return true;
            }
            i++;
        }

        if (overlay(x, y)) return true;
        box = hasShiftDown();
        if (!box) {
            Row r = hit(x, y);
            if (r != null) {
                selected.clear();
                pinned = follow = null;
                selected.add(r.id());
            } else drag = true;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!menu.isEmpty() || !armKey.isEmpty() || awaitingZoneOp != null || awaitingBombEnd) return true;
        if (drag && button == 0) {
            global = false;
            follow = null;
            view.x -= dx / view.scale;
            view.z -= dy / view.scale;
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (!menu.isEmpty() || !armKey.isEmpty()) {
            box = drag = right = false;
            return true;
        }
        if (button == 1 && right) {
            right = false;
            if (!overlay(x, y) && System.nanoTime() - pressed < 420000000L && Math.hypot(x - startX, y - startY) < 6) {
                wheel(x, y);
            }
        }
        if (button == 0) {
            if (drag && Math.hypot(x - startX, y - startY) < 3) {
                selected.clear();
                pinned = follow = null;
            }
            if (box) {
                pinned = follow = null;
                for (Row r : C2Client.rows.values()) if (C2Policy.writable(r.kind())) {
                    int u = view.px(r.x()), v = view.py(r.z());
                    if (!overlay(u, v) && u >= Math.min(startX, x) - 3 && u <= Math.max(startX, x) + 3
                            && v >= Math.min(startY, y) - 3 && v <= Math.max(startY, y) + 3) {
                        selected.add(r.id());
                    }
                }
            }
            box = drag = false;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        if (!menu.isEmpty() || !armKey.isEmpty() || overlay(x, y)) return true;
        follow = null;
        double u = view.wx(x), v = view.wz(y);
        global = false;
        view.scale = Math.max(.002, Math.min(14, view.scale * Math.pow(1.16, delta)));
        view.x += u - view.wx(x);
        view.z += v - view.wz(y);
        return true;
    }

    private List<Row> selection() {
        return selected.stream().map(C2Client.rows::get).filter(Objects::nonNull).toList();
    }

    private void wheel(double x, double y) {
        Row r = hit(x, y);
        if (r != null && !selected.contains(r.id())) {
            selected.clear();
            selected.add(r.id());
            pinned = follow = null;
        }
        var units = selection();
        if (units.stream().anyMatch(a -> !C2Policy.writable(a.kind()))) {
            C2Client.notify("只读态势 · 不可调度");
            return;
        }
        tx = view.wx(x);
        tz = view.wz(y);
        int pad = (int) RADIAL_HOVER_OUTER + 16;
        cx = clamp((int) x, pad, Math.max(pad, view.w - pad));
        cy = clamp((int) y, Math.max(pad, TOP_BAR_Y + TOP_BAR_H + pad - 20), Math.max(pad, view.h - BOT_BAR_H - pad));

        boolean idle = units.stream().anyMatch(Row::ready), flight = units.stream().anyMatch(Row::active);
        if (idle && flight) {
            C2Client.notify("待命机与在空飞机请分别下令");
            return;
        }
        if (units.stream().anyMatch(a -> !a.active() && !a.ready())) {
            C2Client.notify("包含不可用飞机");
            return;
        }
        boolean combat = units.stream().noneMatch(a -> a.kind() == Kind.TRANSPORT || a.state().startsWith("RTB") || a.state().contains("核任务"));
        long loadedQ5 = units.stream().filter(a -> a.state().contains("核备便")).count();
        boolean hasDrone = units.stream().anyMatch(a -> a.label().toUpperCase(Locale.ROOT).contains("MQ-9") || a.label().contains("死神"));

        menu.clear();
        if (idle) menu.add(new Slice("派出出击", Op.LAUNCH, MINT));
        if (!units.isEmpty() && combat) {
            menu.add(new Slice("蓝圈空优", Op.CAP, CYAN));
            menu.add(new Slice("红圈清剿", Op.SEARCH_DESTROY, DANGER));
            menu.add(new Slice("A→B 轰炸", Op.BOMB_LINE, GOLD));
            if (hasDrone) menu.add(new Slice("侦察天眼", Op.RECON, VIOLET));
            menu.add(new Slice("盘旋待命", Op.HOLD, SUBTEXT));
        }
        if (flight && combat) menu.add(new Slice("转火目标", Op.RETARGET, CYAN));
        if (flight && units.stream().noneMatch(a -> a.state().startsWith("RTB")))
            menu.add(new Slice("返航归建", Op.RTB, MINT));
        if (flight && units.size() == 1 && units.get(0).active() && !units.get(0).state().startsWith("RTB"))
            menu.add(new Slice("设为长机", Op.SET_LEADER, GOLD));
        if (loadedQ5 == 1 && idle && units.stream().noneMatch(a -> a.kind() == Kind.TRANSPORT))
            menu.add(new Slice(units.size() > 1 ? "核突防包" : "核突防", Op.ARM, DANGER));
        if (units.isEmpty()) {
            menu.add(new Slice(global ? "默认战区" : "全域态势", global ? Op.LOCAL : Op.GLOBAL, CYAN));
            if (source != HAND) menu.add(new Slice("保存战区", Op.FOCUS, GOLD));
        } else if (source != HAND && menu.size() < 8) {
            menu.add(new Slice("保存战区", Op.FOCUS, SUBTEXT));
        }
    }

    private void camera(Op op) {
        follow = null;
        global = op == Op.GLOBAL;
        if (global) view.fit();
        else if (op == Op.LOCAL) {
            view.x = homeX;
            view.z = homeZ;
            view.scale = view.w / span;
        } else {
            homeX = view.x;
            homeZ = view.z;
            span = view.w / view.scale;
        }
        if (source != HAND) C2Client.send(op, source, view.x, view.z, view.w / view.scale, List.of());
    }

    private void invoke(Op op) {
        if (op == Op.GLOBAL || op == Op.LOCAL || op == Op.FOCUS) {
            camera(op);
            return;
        }
        List<Pick> picks = selection().stream().map(Row::pick).toList();
        if (picks.isEmpty() || picks.size() > 64) return;
        if (op == Op.CONFIRM && (!armKey.equals(picks.toString()) || C2Client.clock - armed > 160)) return;
        if (op == Op.BOMB_LINE) {
            awaitingBombEnd = true;
            bombAx = tx;
            bombAz = tz;
            C2Client.notify("已标定起点 A · 左键点击终点 B（右键或 ESC 取消）");
            return;
        }
        if (op == Op.CAP || op == Op.SEARCH_DESTROY || op == Op.RECON) {
            awaitingZoneOp = op;
            zoneCx = tx;
            zoneCz = tz;
            String tag = op == Op.CAP ? "蓝圈空优" : op == Op.SEARCH_DESTROY ? "红圈清剿" : "侦察天眼";
            C2Client.notify("拖动鼠标设定" + tag + "半径（80~450m）· 左键确认，右键/ESC 取消");
            return;
        }
        C2Client.send(op, source, tx, tz, 0, picks);
        if (op == Op.ARM) {
            C2Client.armed = false;
            C2Client.permit = NONE;
            C2Client.notify("等待服务器核打击复核");
            armed = C2Client.clock;
            armKey = picks.toString();
        } else if (op == Op.CONFIRM) {
            confirming = true;
        } else {
            armKey = "";
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        int w = view.w, h = view.h;
        Draw draw = new Draw() {
            @Override public void rect(int x, int y, int a, int b, int c) { g.fill(x, y, x + a, y + b, c); }
            @Override public void label(String s, int x, int y, int c) { text(g, s, x, y, c); }
            @Override public void image(ResourceLocation id, int x, int y, int size, int width, int height) {
                g.blit(id, x, y, 0f, 0f, size, size, size, size);
            }
            @Override public void veil(int argb) { g.fill(0, 0, w, h, argb); }
            @Override public int textWidth(String s) { return font.width(s); }
        };

        // 1. Tactical Map Base
        view.render(draw, selected, pinned, false);

        // 2. Shift-drag Box Selection
        if (box) {
            int x1 = Math.min((int) startX, mx), x2 = Math.max((int) startX, mx);
            int y1 = Math.min((int) startY, my), y2 = Math.max((int) startY, my);
            g.fill(x1, y1, x2, y2, 0x2675a8d6);
            g.fill(x1, y1, x2, y1 + 1, CYAN);
            g.fill(x1, y2, x2, y2 + 1, CYAN);
            g.fill(x1, y1, x1 + 1, y2, CYAN);
            g.fill(x2, y1, x2 + 1, y2 + 1, CYAN);
        }

        // 3. Interactive Zone Drawing Preview (CAP Blue / S&D Red / RECON Violet)
        if (awaitingZoneOp != null) {
            renderZonePreview(g, draw, mx, my);
        }

        // 4. Interactive A->B Bombing Line Preview
        if (awaitingBombEnd) {
            renderBombLinePreview(g, draw, mx, my);
        }

        // 5. Floating Matte Top Bar
        renderTopBar(g, draw, mx, my);

        // 6. Floating Matte Bottom Bar + Scale Bar
        renderBottomBar(g, draw, mx, my);

        // 7. Right-Bottom Flight Group Dock
        renderFlightDock(g, draw, mx, my);

        // 8. Top-Left Unit Inspector Card
        renderUnitCard(g, draw, mx, my);

        // 9. Centered Toast Notification
        if (C2Client.clock < C2Client.noticeUntil && !C2Client.notice.isEmpty()) {
            int tw = font.width(C2Client.notice);
            int px = (w - tw) / 2 - 10;
            int py = h - BOT_BAR_H - 30;
            card(draw, px, py, tw + 20, 18, 0xeb161d27, 0x99d9ae62);
            text(g, C2Client.notice, px + 10, py + 5, GOLD);
        }

        // 10. Nuclear confirmation wheel setup
        if (!armKey.isEmpty() && C2Client.clock - armed > 160) cancel();
        if (!armKey.isEmpty() && menu.isEmpty()) {
            if (!confirming) {
                menu.add(new Slice("确认核突防", Op.CONFIRM, DANGER));
                menu.add(new Slice("取消", Op.CANCEL, SUBTEXT));
            } else {
                card(draw, cx - 44, cy - 12, 88, 22, 0xeb141921, 0xaaD9AE62);
                String wait = "等待执行核任务";
                text(g, wait, cx - font.width(wait) / 2, cy - 5, GOLD);
            }
        }

        // 11. Scheme B: Smooth Blaze3D Tactical Radial Ring Menu
        if (!menu.isEmpty()) {
            renderRadialWheel(g, draw, mx, my);
        }
    }

    private void renderTopBar(GuiGraphics g, Draw draw, int mx, int my) {
        int w = view.w;
        int y = TOP_BAR_Y;
        card(draw, 10, y, w - 20, TOP_BAR_H, 0xe4141921, BORDER);

        // [C2] badge
        card(draw, 17, y + 5, 22, 16, 0x3375a8d6, 0x6675a8d6);
        text(g, "C2", 22, y + 9, CYAN);

        // Title & metadata
        text(g, "联合战术调度台", 45, y + 9, TEXT);
        int sepX = 45 + font.width("联合战术调度台") + 10;
        g.fill(sepX, y + 7, sepX + 1, y + TOP_BAR_H - 7, BORDER);
        String meta = (source == HAND ? "手持终端" : "巨幕终端") + "  ·  已选 " + selected.size();
        text(g, meta, sepX + 10, y + 9, SUBTEXT);

        // Extreme mode pill button
        int ex1 = extremeX1(), ex2 = extremeX2();
        boolean ex = C2Client.extremeMode;
        boolean exHover = mx >= ex1 && mx <= ex2 && my >= y + 4 && my <= y + TOP_BAR_H - 4;
        int exFill = ex ? 0x38d9ae62 : (exHover ? 0xff242e3b : ELEVATED);
        int exBorder = ex ? 0xaaD9AE62 : (exHover ? BORDER_STRONG : BORDER);
        card(draw, ex1, y + 4, ex2 - ex1, 18, exFill, exBorder);
        String exLbl = ex ? "⚡ 极限调度" : "调度 · 标准";
        text(g, exLbl, (ex1 + ex2 - font.width(exLbl)) / 2, y + 9, ex ? GOLD : SUBTEXT);

        // Global / Local view pill button
        int gx1 = globalX1(), gx2 = globalX2();
        boolean gHover = mx >= gx1 && mx <= gx2 && my >= y + 4 && my <= y + TOP_BAR_H - 4;
        int gFill = global ? 0x3375a8d6 : (gHover ? 0xff242e3b : ELEVATED);
        int gBorder = global ? 0x9975a8d6 : (gHover ? BORDER_STRONG : BORDER);
        card(draw, gx1, y + 4, gx2 - gx1, 18, gFill, gBorder);
        String gLbl = global ? "[G] 全域" : "[G] 战区";
        text(g, gLbl, (gx1 + gx2 - font.width(gLbl)) / 2, y + 9, global ? CYAN : TEXT);
    }

    private void renderBottomBar(GuiGraphics g, Draw draw, int mx, int my) {
        int w = view.w, h = view.h;
        int y = h - BOT_BAR_H - 6;
        card(draw, 10, y, w - 20, BOT_BAR_H, 0xdc141921, BORDER);

        String coord = "X " + (int) view.wx(mx) + "   Z " + (int) view.wz(my);
        text(g, coord, 18, y + 7, TEXT);

        // Dynamic world scale bar
        double rawMeters = 60.0 / Math.max(1e-4, view.scale);
        int[] nice = {25, 50, 100, 200, 500, 1000, 2000, 5000};
        int meters = nice[nice.length - 1];
        for (int n : nice) if (n >= rawMeters * 0.7) { meters = n; break; }
        int barPx = clamp((int) Math.round(meters * view.scale), 18, 96);
        int sx = 18 + Math.max(106, font.width(coord) + 18);
        g.fill(sx, y + 13, sx + barPx, y + 14, SUBTEXT);
        g.fill(sx, y + 10, sx + 1, y + 14, SUBTEXT);
        g.fill(sx + barPx - 1, y + 10, sx + barPx, y + 14, SUBTEXT);
        text(g, meters + "m", sx + barPx + 6, y + 7, MUTED);

        String hint = "Shift 框选   右键轮盘   1-9 编队   G 全域";
        int hw = font.width(hint);
        if (w - hw - 22 > sx + barPx + 42) {
            text(g, hint, w - hw - 18, y + 7, MUTED);
        }
    }

    private void renderFlightDock(GuiGraphics g, Draw draw, int mx, int my) {
        int w = view.w, h = view.h;
        int i = 0;
        for (var group : groups().entrySet()) {
            if (i >= 9) break;
            int py = h - BOT_BAR_H - 12 - (i + 1) * 20;
            int px = w - 138;
            boolean lit = group.getKey().equals(pinned);
            boolean hov = mx >= px && mx <= w - 10 && my >= py && my <= py + 17;
            int fill = lit ? 0xdc1d2d3d : (hov ? 0xe01f2834 : 0xd4141921);
            int border = lit ? 0xaa75a8d6 : (hov ? BORDER_STRONG : BORDER);
            card(draw, px, py, 128, 17, fill, border);

            // Keycap badge
            int keyNum = shortcut(group.getKey());
            card(draw, px + 4, py + 3, 13, 11, lit ? CYAN : 0xff0f141b, lit ? CYAN : BORDER_STRONG);
            text(g, Integer.toString(keyNum), px + 8, py + 5, lit ? 0xff0b0f14 : CYAN);

            // Group code & count
            text(g, number(group.getKey()), px + 22, py + 5, lit ? TEXT : SUBTEXT);
            String cnt = "×" + group.getValue().size();
            text(g, cnt, px + 122 - font.width(cnt), py + 5, lit ? GOLD : MUTED);
            i++;
        }
    }

    private void renderUnitCard(GuiGraphics g, Draw draw, int mx, int my) {
        Row cardRow = hit(mx, my);
        if (cardRow == null && selected.size() == 1) cardRow = C2Client.rows.get(selected.iterator().next());
        cardVisible = cardRow != null;
        if (cardRow == null) return;

        int x = 10, y = TOP_BAR_Y + TOP_BAR_H + 8, cw = Math.min(228, view.w - 20), ch = 56;
        card(draw, x, y, cw, ch, 0xe4141921, BORDER);

        // Name + status pill
        String name = (cardRow.active() && cardRow.slot() == 0 ? "★ " : "") + cardRow.label();
        if (name.length() > 16) name = name.substring(0, 16);
        text(g, name, x + 9, y + 7, TEXT);

        boolean writable = C2Policy.writable(cardRow.kind());
        String chip = !writable ? "只读" : cardRow.active() ? (cardRow.slot() == 0 ? "在空·长机" : "在空·僚机") : cardRow.ready() ? "待命" : "占用";
        int chipCol = !writable ? VIOLET : cardRow.active() ? color(cardRow) : cardRow.ready() ? MINT : MUTED;
        int chipW = font.width(chip) + 8;
        card(draw, x + cw - chipW - 8, y + 5, chipW, 13, (0x28 << 24) | (chipCol & 0x00ffffff), (0x66 << 24) | (chipCol & 0x00ffffff));
        text(g, chip, x + cw - chipW - 4, y + 8, chipCol);

        // Inset state strip
        card(draw, x + 8, y + 22, cw - 16, 14, 0xff10151c, 0x3394aecc);
        String st = cardRow.state();
        if (font.width(st) > cw - 26) {
            while (st.length() > 4 && font.width(st + "…") > cw - 26) st = st.substring(0, st.length() - 1);
            st += "…";
        }
        text(g, st, x + 13, y + 25, SUBTEXT);

        // Coordinates row
        String pos = "X " + (int) cardRow.x() + "   Z " + (int) cardRow.z()
                + "   ALT " + (cardRow.located() ? Integer.toString((int) cardRow.y()) : "--");
        text(g, pos, x + 10, y + 41, MUTED);
    }

    private void renderZonePreview(GuiGraphics g, Draw draw, int mx, int my) {
        int zcx = view.px(zoneCx), zcy = view.py(zoneCz);
        double radMeters = currentZoneRadius(mx, my);
        float radPx = (float) Math.max(8.0, radMeters * view.scale);
        int zCol = awaitingZoneOp == Op.CAP ? CYAN : awaitingZoneOp == Op.SEARCH_DESTROY ? DANGER : VIOLET;
        int fillCol = (0x2c << 24) | (zCol & 0x00ffffff);

        // Smooth Blaze3D translucent disk + perimeter ring
        g.flush();
        Matrix4f mat = g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        drawFilledDisk(mat, zcx, zcy, radPx, fillCol, 72);
        drawRingArc(mat, zcx, zcy, Math.max(1f, radPx - 1.5f), radPx, 0f, (float) (Math.PI * 2.0), (0xe6 << 24) | (zCol & 0x00ffffff), 72);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();

        // Center crosshair + radius guide line to cursor
        view.drawCrosshair(draw, zcx, zcy, 5, zCol);
        view.drawLine(draw, zcx, zcy, mx, my, (0xaa << 24) | (zCol & 0x00ffffff), true);

        // Floating radius pill near cursor
        String opName = awaitingZoneOp == Op.CAP ? "蓝圈空优" : awaitingZoneOp == Op.SEARCH_DESTROY ? "红圈清剿" : "侦察天眼";
        String pill = opName + " · 半径 " + (int) radMeters + "m（左键确认）";
        int pw = font.width(pill) + 12;
        int px = clamp(mx + 12, 12, Math.max(12, view.w - pw - 12));
        int py = clamp(my - 18, TOP_BAR_Y + TOP_BAR_H + 6, view.h - BOT_BAR_H - 30);
        card(draw, px, py, pw, 16, 0xeb141921, (0xaa << 24) | (zCol & 0x00ffffff));
        text(g, pill, px + 6, py + 4, zCol);
    }

    private void renderBombLinePreview(GuiGraphics g, Draw draw, int mx, int my) {
        int ax = view.px(bombAx), ay = view.py(bombAz);
        double bx = view.wx(mx), bz = view.wz(my);
        double len = Math.hypot(bx - bombAx, bz - bombAz);
        boolean valid = len >= 20.0 && len <= 2000.0;
        int col = valid ? GOLD : DANGER;

        view.drawLine(draw, ax, ay, mx, my, col, true);
        view.drawCrosshair(draw, ax, ay, 5, GOLD);
        view.drawCrosshair(draw, mx, my, 4, col);

        card(draw, ax + 6, ay - 14, 34, 14, 0xe4141921, 0x88d9ae62);
        text(g, "A 起点", ax + 10, ay - 11, GOLD);

        String lbl = valid ? ("B 终点 · " + (int) len + "m") : ("航线需 20~2000m (" + (int) len + "m)");
        int pw = font.width(lbl) + 12;
        int px = clamp(mx + 10, 12, Math.max(12, view.w - pw - 12));
        int py = clamp(my - 16, TOP_BAR_Y + TOP_BAR_H + 6, view.h - BOT_BAR_H - 30);
        card(draw, px, py, pw, 16, 0xeb141921, (0xaa << 24) | (col & 0x00ffffff));
        text(g, lbl, px + 6, py + 4, col);
    }

    /** Scheme B: True smooth Blaze3D radial ring command wheel. */
    private void renderRadialWheel(GuiGraphics g, Draw draw, int mx, int my) {
        int n = menu.size();
        int hov = hoveredSliceIndex(mx, my);
        float step = (float) ((2.0 * Math.PI) / n);
        float gap = n == 1 ? 0f : (n <= 3 ? 0.045f : 0.032f);

        // Target crosshair at exact right-click world coordinate
        int tgtX = view.px(tx), tgtY = view.py(tz);
        view.drawCrosshair(draw, tgtX, tgtY, 5, CYAN);

        g.flush();
        Matrix4f mat = g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        // Outer soft charcoal halo
        drawRingArc(mat, cx, cy, RADIAL_INNER - 2f, RADIAL_HOVER_OUTER + 3f, 0f, (float) (Math.PI * 2.0), 0x660a0d12, 72);

        for (int i = 0; i < n; i++) {
            Slice s = menu.get(i);
            boolean isHov = (i == hov);
            float a0 = (float) (-Math.PI / 2.0 - step / 2.0 + i * step + gap);
            float a1 = (float) (-Math.PI / 2.0 - step / 2.0 + (i + 1) * step - gap);
            float rOut = isHov ? RADIAL_HOVER_OUTER : RADIAL_OUTER;
            int segs = Math.max(10, (int) Math.ceil((a1 - a0) * 18));

            int fill = isHov ? 0xf2253140 : 0xe8151b23;
            int borderRing = isHov ? s.accent : 0x553b4b5e;
            int accentArc = isHov ? s.accent : ((0xb8 << 24) | (s.accent & 0x00ffffff));

            // Main sector body
            drawRingArc(mat, cx, cy, RADIAL_INNER, rOut, a0, a1, fill, segs);
            // Inner hairline edge
            drawRingArc(mat, cx, cy, RADIAL_INNER, RADIAL_INNER + 1.1f, a0, a1, borderRing, segs);
            // Outer colored indicator arc (2.4px sleek accent strip)
            drawRingArc(mat, cx, cy, rOut - 2.4f, rOut, a0 + 0.015f, a1 - 0.015f, accentArc, segs);
        }

        // Center hub disk + border ring
        int hubBorder = (hov >= 0 && hov < n) ? menu.get(hov).accent : BORDER_STRONG;
        drawFilledDisk(mat, cx, cy, RADIAL_INNER - 3f, 0xf20e1217, 48);
        drawRingArc(mat, cx, cy, RADIAL_INNER - 4.2f, RADIAL_INNER - 2.8f, 0f, (float) (Math.PI * 2.0), hubBorder, 48);

        RenderSystem.enableCull();
        RenderSystem.disableBlend();

        // Sector labels (drawn after Blaze3D pass with crisp MC font)
        for (int i = 0; i < n; i++) {
            Slice s = menu.get(i);
            boolean isHov = (i == hov);
            float mid = (float) (-Math.PI / 2.0 + i * step);
            float midR = (RADIAL_INNER + (isHov ? RADIAL_HOVER_OUTER : RADIAL_OUTER)) * 0.5f - 1f;
            int lx = cx + Math.round((float) Math.cos(mid) * midR);
            int ly = cy + Math.round((float) Math.sin(mid) * midR);
            int tw = font.width(s.label);
            text(g, s.label, lx - tw / 2, ly - 4, isHov ? TEXT : SUBTEXT);
        }

        // Center hub title & target coordinates
        String centerTitle = (hov >= 0 && hov < n) ? menu.get(hov).label : (armKey.isEmpty() ? "战术指令" : "核打击复核");
        int titleCol = (hov >= 0 && hov < n) ? menu.get(hov).accent : (armKey.isEmpty() ? TEXT : GOLD);
        text(g, centerTitle, cx - font.width(centerTitle) / 2, cy - 9, titleCol);

        String sub = (int) tx + "," + (int) tz;
        text(g, sub, cx - font.width(sub) / 2, cy + 3, MUTED);
    }

    private static void drawRingArc(Matrix4f mat, float cx, float cy, float rIn, float rOut,
                                    float a0, float a1, int argb, int segs) {
        if (a1 <= a0 || segs < 1) return;
        int a = (argb >>> 24) & 0xff;
        int r = (argb >>> 16) & 0xff;
        int g = (argb >>> 8) & 0xff;
        int b = argb & 0xff;
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.TRIANGLE_STRIP, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i <= segs; i++) {
            float ang = a0 + (a1 - a0) * ((float) i / segs);
            float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
            buf.vertex(mat, cx + cos * rOut, cy + sin * rOut, 0f).color(r, g, b, a).endVertex();
            buf.vertex(mat, cx + cos * rIn, cy + sin * rIn, 0f).color(r, g, b, a).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private static void drawFilledDisk(Matrix4f mat, float cx, float cy, float radius, int argb, int segs) {
        int a = (argb >>> 24) & 0xff;
        int r = (argb >>> 16) & 0xff;
        int g = (argb >>> 8) & 0xff;
        int b = argb & 0xff;
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.TRIANGLE_FAN, DefaultVertexFormat.POSITION_COLOR);
        buf.vertex(mat, cx, cy, 0f).color(r, g, b, a).endVertex();
        for (int i = 0; i <= segs; i++) {
            float ang = (float) (2.0 * Math.PI * i / segs);
            buf.vertex(mat, cx + (float) Math.cos(ang) * radius, cy + (float) Math.sin(ang) * radius, 0f)
                    .color(r, g, b, a).endVertex();
        }
        BufferUploader.drawWithShader(buf.end());
    }

    private void text(GuiGraphics g, String s, int x, int y, int c) {
        g.drawString(font, s, x, y, c, false);
    }
}
