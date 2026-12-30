package com.yn.sbwautoland;

import java.util.*;
import net.minecraft.resources.ResourceLocation;
import static com.yn.sbwautoland.C2Wire.*;
import static com.yn.sbwautoland.C2Policy.Kind;

final class C2Plot {
    // Minimalist Modern Tactical Tablet Palette (Matte Charcoal + Low-Saturation Slate/Mint/Amber/Coral)
    static final int INK = 0xff0e1217;
    static final int PANEL = 0xff151b23;
    static final int ELEVATED = 0xff1d2530;
    static final int BORDER = 0xff2c3746;
    static final int BORDER_STRONG = 0xff425368;
    static final int CYAN = 0xff75a8d6;       // Muted tactical slate-blue
    static final int MINT = 0xff6cc497;       // Sage-mint ready
    static final int GOLD = 0xffd9ae62;       // Muted tactical amber
    static final int DANGER = 0xffd96b6b;     // Soft coral-red (S&D / Nuke)
    static final int VIOLET = 0xffae8cd9;     // Dusty violet (Recon / Ace)
    static final int GROUND = 0xff8cc474;     // Muted green (Ground squad)
    static final int TEXT = 0xffe4ecf4;       // Crisp off-white
    static final int SUBTEXT = 0xff98a9bc;    // Secondary text
    static final int MUTED = 0xff607286;      // Dimmed metadata

    interface Draw {
        void rect(int x, int y, int w, int h, int color);
        void label(String text, int x, int y, int rgb);
        void image(ResourceLocation id, int x, int y, int size, int w, int h);
        default void veil(int argb) { rect(0, 0, 10000, 10000, argb); }
        default int textWidth(String s) { return s == null ? 0 : s.length() * 6; }
    }

    double x, z, scale;
    int w, h;

    C2Plot(int w, int h, double x, double z, double span) {
        this.w = w;
        this.h = h;
        this.x = x;
        this.z = z;
        scale = w / span;
    }

    void fit() {
        double[] area = JourneyMapTileLoader.extent();
        double minX = area == null ? Double.MAX_VALUE : area[0], maxX = area == null ? -Double.MAX_VALUE : area[2];
        double minZ = area == null ? Double.MAX_VALUE : area[1], maxZ = area == null ? -Double.MAX_VALUE : area[3];
        for (Row r : C2Client.rows.values()) {
            minX = Math.min(minX, Math.min(r.x(), r.tx()));
            maxX = Math.max(maxX, Math.max(r.x(), r.tx()));
            minZ = Math.min(minZ, Math.min(r.z(), r.tz()));
            maxZ = Math.max(maxZ, Math.max(r.z(), r.tz()));
        }
        if (maxX < minX) return;
        x = (minX + maxX) / 2;
        z = (minZ + maxZ) / 2;
        scale = Math.min(w / Math.max(512, maxX - minX), h / Math.max(512, maxZ - minZ)) * .78;
    }

    int px(double v) { return (int) Math.round((v - x) * scale + w * .5); }
    int py(double v) { return (int) Math.round((v - z) * scale + h * .5); }
    double wx(double u) { return x + (u - w * .5) / scale; }
    double wz(double v) { return z + (v - h * .5) / scale; }

    static int color(Row r) {
        return switch (r.kind()) {
            case ACE -> VIOLET;
            case SQUAD -> GROUND;
            case TRANSPORT -> GOLD;
            case STAND -> r.ready() ? MINT : MUTED;
            default -> {
                if (r.active()) {
                    if (isRedZone(r)) yield DANGER;
                    if (isReconZone(r)) yield VIOLET;
                    yield CYAN;
                }
                yield r.ready() ? MINT : MUTED;
            }
        };
    }

    static boolean isRedZone(Row r) {
        String s = r.state();
        return s.contains("红圈") || s.contains("清剿") || s.contains("核任务");
    }

    static boolean isBlueZone(Row r) {
        String s = r.state();
        return s.contains("蓝圈") || s.contains("空优");
    }

    static boolean isReconZone(Row r) {
        String s = r.state();
        return s.contains("侦察") || s.contains("天眼")
                || r.label().toUpperCase(Locale.ROOT).contains("MQ-9") || r.label().contains("死神");
    }

    static int zoneColor(Row r) {
        if (isRedZone(r)) return DANGER;
        if (isBlueZone(r)) return CYAN;
        if (isReconZone(r)) return VIOLET;
        return GOLD;
    }

    static String zoneTag(Row r) {
        if (isRedZone(r)) return "清剿 " + r.radius() + "m";
        if (isBlueZone(r)) return "空优 " + r.radius() + "m";
        if (isReconZone(r)) return "侦察 " + r.radius() + "m";
        return "盘旋 " + r.radius() + "m";
    }

    static String number(UUID id) { return id.toString().substring(0, 5).toUpperCase(Locale.ROOT); }

    private static final Map<UUID, Integer> slots = new HashMap<>();
    static void reset() { slots.clear(); }
    static int shortcut(UUID id) { return slots.getOrDefault(id, 0); }

    static Map<UUID, List<Row>> groups() {
        Map<UUID, List<Row>> list = new LinkedHashMap<>();
        for (Row r : C2Client.rows.values()) if (r.active()) list.computeIfAbsent(r.group(), k -> new ArrayList<>()).add(r);
        for (var g : list.values()) g.sort(Comparator.comparingInt(Row::slot));
        slots.keySet().retainAll(list.keySet());
        for (var id : list.keySet()) if (!slots.containsKey(id)) {
            int i = 1;
            while (slots.containsValue(i)) i++;
            slots.put(id, i);
        }
        Map<UUID, List<Row>> ordered = new LinkedHashMap<>();
        list.keySet().stream().sorted(Comparator.comparingInt(C2Plot::shortcut)).forEach(id -> ordered.put(id, list.get(id)));
        return ordered;
    }

    /** Draws a crisp 1px-chamfered modern card/panel. */
    static void card(Draw d, int x, int y, int w, int h, int fill, int border) {
        if (w <= 2 || h <= 2) return;
        // Main fill (chamfered 1px corners)
        d.rect(x + 1, y, w - 2, h, fill);
        d.rect(x, y + 1, 1, h - 2, fill);
        d.rect(x + w - 1, y + 1, 1, h - 2, fill);
        // Hairline border
        if ((border >>> 24) != 0) {
            d.rect(x + 1, y, w - 2, 1, border);
            d.rect(x + 1, y + h - 1, w - 2, 1, border);
            d.rect(x, y + 1, 1, h - 2, border);
            d.rect(x + w - 1, y + 1, 1, h - 2, border);
        }
    }

    void render(Draw d, Set<UUID> selected, UUID pinned) {
        render(d, selected, pinned, false);
    }

    void render(Draw d, Set<UUID> selected, UUID pinned, boolean wall) {
        d.rect(0, 0, w, h, INK);

        // 1. JourneyMap terrain tiles
        int factor = 1;
        while (factor < 65536 && (w / scale > 512 * factor * 5 || h / scale > 512 * factor * 5)) factor *= 4;
        double step = 512.0 * factor;
        boolean drewTiles = false;
        if (factor <= 64) {
            for (int a = (int) Math.floor(wx(0) / step); a <= Math.floor(wx(w) / step); a++) {
                for (int b = (int) Math.floor(wz(0) / step); b <= Math.floor(wz(h) / step); b++) {
                    var id = JourneyMapTileLoader.texture(a, b, factor);
                    if (id != null) {
                        d.image(id, px(a * step), py(b * step), (int) Math.ceil(step * scale), w, h);
                        drewTiles = true;
                    }
                }
            }
        }
        // Matte charcoal darkening veil over terrain so tactical overlays pop cleanly
        if (drewTiles) {
            d.veil(0xb20e1217);
        }

        // 2. Refined low-contrast coordinate grid & cross ticks
        double grid = Math.pow(2, Math.floor(Math.log(Math.max(1e-6, (wall ? 68.0 : 96.0) / scale)) / Math.log(2)));
        int gridCol = 0x1a94aecc;
        int tickCol = 0x3894aecc;
        List<Integer> gxList = new ArrayList<>();
        List<Integer> gyList = new ArrayList<>();
        for (double a = Math.ceil(wx(0) / grid) * grid; a < wx(w); a += grid) {
            int gx = px(a);
            if (gx >= 0 && gx < w) {
                d.rect(gx, 0, 1, h, gridCol);
                gxList.add(gx);
            }
        }
        for (double b = Math.ceil(wz(0) / grid) * grid; b < wz(h); b += grid) {
            int gy = py(b);
            if (gy >= 0 && gy < h) {
                d.rect(0, gy, w, 1, gridCol);
                gyList.add(gy);
            }
        }
        for (int gx : gxList) {
            for (int gy : gyList) {
                d.rect(gx - 2, gy, 5, 1, tickCol);
                d.rect(gx, gy - 2, 1, 5, tickCol);
            }
        }

        // 3. Tactical mission zones (deduplicated per group/center so alpha fills don't stack)
        Set<String> drawnZones = new HashSet<>();
        for (Row r : C2Client.rows.values()) {
            if (!r.active() || r.radius() <= 0) continue;
            int tx = px(r.tx()), ty = py(r.tz());
            int radPx = (int) Math.round(r.radius() * scale);
            if (radPx < 3) continue;
            if (tx + radPx < 0 || tx - radPx >= w || ty + radPx < 0 || ty - radPx >= h) continue;
            String zKey = r.group().toString() + ":" + (tx / 3) + ":" + (ty / 3) + ":" + (radPx / 3);
            if (!drawnZones.add(zKey)) continue;

            int zCol = zoneColor(r);
            int fillCol = (0x24 << 24) | (zCol & 0x00ffffff);
            int ringCol = (0xd8 << 24) | (zCol & 0x00ffffff);
            drawZoneCircle(d, tx, ty, radPx, fillCol, ringCol);
            drawCrosshair(d, tx, ty, wall ? 3 : 4, ringCol);

            if (radPx >= (wall ? 18 : 24)) {
                String tag = zoneTag(r);
                int tw = d.textWidth(tag);
                int lx = clamp(tx - tw / 2, 6, Math.max(6, w - tw - 10));
                int ly = ty - radPx - 12;
                if (ly < (wall ? 28 : 50)) ly = ty + radPx + 4;
                if (ly >= 24 && ly < h - (wall ? 24 : 36)) {
                    card(d, lx - 3, ly - 2, tw + 6, 12, 0xc80e1217, (0x66 << 24) | (zCol & 0x00ffffff));
                    d.label(tag, lx, ly, zCol);
                }
            }
        }

        // 4. Formation cohesion links (lead -> wingmen)
        for (var group : groups().values()) {
            Row lead = group.get(0);
            int lx = px(lead.x()), ly = py(lead.z());
            for (Row r : group) {
                if (r != lead) {
                    drawLine(d, lx, ly, px(r.x()), py(r.z()), 0x7075a8d6, false);
                }
            }
        }

        // 5. Active flight vectors (unit -> target)
        for (Row r : C2Client.rows.values()) {
            if (!r.active()) continue;
            int x1 = px(r.x()), y1 = py(r.z());
            int x2 = px(r.tx()), y2 = py(r.tz());
            if (Math.hypot(x2 - x1, y2 - y1) < 5) continue;
            int vecCol = isRedZone(r) ? 0xa8d96b6b : isReconZone(r) ? 0xa8ae8cd9 : 0xa8d9ae62;
            drawLine(d, x1, y1, x2, y2, vecCol, true);
            if (r.radius() <= 0) {
                drawCrosshair(d, x2, y2, 3, vecCol);
            }
        }

        // 6. Units (distinct oriented silhouettes + corner-bracket selection + pill labels)
        for (Row r : C2Client.rows.values()) {
            int a = px(r.x()), b = py(r.z());
            if (a < 6 || a > w - 6 || b < 6 || b > h - 6) continue;
            if (r.kind() == Kind.STAND) {
                if (scale > .22 && !r.ready()) {
                    d.rect(a - 1, b - 1, 3, 3, 0x884c5b6b);
                }
                continue;
            }
            boolean lit = !wall && r.group().equals(pinned);
            boolean chosen = !wall && selected.contains(r.id());
            boolean dimmed = !wall && pinned != null && !lit && !chosen;
            int col = dimmed ? MUTED : color(r);

            // Sleek corner brackets (never hides terrain with a solid black hole)
            if (chosen || lit) {
                int frame = (lit && r.slot() == 0) ? GOLD : CYAN;
                drawCornerBrackets(d, a, b, 8, 3, frame);
            }

            // Distinct icon by unit kind + heading
            double heading = (r.active() && Math.hypot(r.tx() - r.x(), r.tz() - r.z()) > 2.0)
                    ? Math.atan2(r.tz() - r.z(), r.tx() - r.x())
                    : -Math.PI / 2.0;
            drawUnitIcon(d, a, b, r.kind(), heading, col, wall);

            // Clean translucent pill label
            boolean showLabel = wall
                    ? (r.active() && r.slot() == 0 || r.kind() == Kind.ACE || r.kind() == Kind.TRANSPORT)
                    : (chosen || lit || r.active() || scale > .32 || r.kind() == Kind.ACE);
            if (showLabel && a < w - 36 && b > (wall ? 28 : 48) && b < h - (wall ? 26 : 38)) {
                String raw = (lit && r.slot() == 0 ? "★ " : "") + r.label();
                String label = raw.length() > 14 ? raw.substring(0, 14) : raw;
                int tw = d.textWidth(label);
                int lx = a + (wall ? 7 : 9);
                int ly = b - (wall ? 6 : 8);
                if (lx + tw + 6 > w - 4) lx = Math.max(4, a - tw - 12);
                int borderCol = chosen ? ((0x99 << 24) | (CYAN & 0x00ffffff)) : 0x553b4a5c;
                card(d, lx - 3, ly - 2, tw + 6, 12, 0xd011161e, borderCol);
                d.label(label, lx, ly, dimmed ? SUBTEXT : TEXT);
            }
        }
    }

    /** Draws a filled translucent zone circle with a crisp dashed perimeter ring. */
    void drawZoneCircle(Draw d, int cx, int cy, int r, int fillCol, int ringCol) {
        int clampedR = Math.min(r, Math.max(w, h) + 64);
        // Translucent fill using scanlines (clipped to viewport)
        if ((fillCol >>> 24) != 0 && clampedR <= Math.max(w, h)) {
            int yMin = Math.max(0, cy - clampedR);
            int yMax = Math.min(h - 1, cy + clampedR);
            // Step by 1px for crisp smooth disk
            long r2 = (long) clampedR * clampedR;
            for (int y = yMin; y <= yMax; y++) {
                long dy = y - cy;
                int dx = (int) Math.sqrt(Math.max(0, r2 - dy * dy));
                int x1 = Math.max(0, cx - dx);
                int x2 = Math.min(w, cx + dx + 1);
                if (x2 > x1) d.rect(x1, y, x2 - x1, 1, fillCol);
            }
        }
        // Crisp dashed/continuous perimeter ring
        int segs = Math.max(48, Math.min(360, clampedR * 3));
        for (int i = 0; i < segs; i++) {
            // Dashed cadence: 5 on, 3 off
            if ((i % 8) >= 5) continue;
            double ang = (i * 2.0 * Math.PI) / segs;
            int px = cx + (int) Math.round(Math.cos(ang) * clampedR);
            int py = cy + (int) Math.round(Math.sin(ang) * clampedR);
            if (px >= 0 && px < w - 1 && py >= 0 && py < h - 1) {
                d.rect(px, py, 2, 2, ringCol);
            }
        }
    }

    void drawCrosshair(Draw d, int cx, int cy, int arm, int col) {
        if (cx < -arm || cx >= w + arm || cy < -arm || cy >= h + arm) return;
        d.rect(cx - arm, cy, arm * 2 + 1, 1, col);
        d.rect(cx, cy - arm, 1, arm * 2 + 1, col);
    }

    private void drawCornerBrackets(Draw d, int cx, int cy, int r, int arm, int col) {
        // Top-left
        d.rect(cx - r, cy - r, arm, 1, col);
        d.rect(cx - r, cy - r, 1, arm, col);
        // Top-right
        d.rect(cx + r - arm + 1, cy - r, arm, 1, col);
        d.rect(cx + r, cy - r, 1, arm, col);
        // Bottom-left
        d.rect(cx - r, cy + r, arm, 1, col);
        d.rect(cx - r, cy + r - arm + 1, 1, arm, col);
        // Bottom-right
        d.rect(cx + r - arm + 1, cy + r, arm, 1, col);
        d.rect(cx + r, cy + r - arm + 1, 1, arm, col);
    }

    private void drawUnitIcon(Draw d, int cx, int cy, Kind kind, double heading, int col, boolean wall) {
        int halo = 0x990b0f14;
        switch (kind) {
            case ACE -> {
                // Hollow diamond + core dot
                int r = wall ? 4 : 5;
                drawLine(d, cx, cy - r, cx + r, cy, col, false);
                drawLine(d, cx + r, cy, cx, cy + r, col, false);
                drawLine(d, cx, cy + r, cx - r, cy, col, false);
                drawLine(d, cx - r, cy, cx, cy - r, col, false);
                d.rect(cx - 1, cy - 1, 3, 3, col);
            }
            case SQUAD -> {
                // Tactical ground unit box + core
                int r = wall ? 3 : 4;
                d.rect(cx - r, cy - r, r * 2 + 1, r * 2 + 1, halo);
                d.rect(cx - r, cy - r, r * 2 + 1, 1, col);
                d.rect(cx - r, cy + r, r * 2 + 1, 1, col);
                d.rect(cx - r, cy - r, 1, r * 2 + 1, col);
                d.rect(cx + r, cy - r, 1, r * 2 + 1, col);
                d.rect(cx - 1, cy - 1, 3, 3, col);
            }
            case TRANSPORT -> {
                // Straight-wing twin-engine silhouette
                int wing = wall ? 4 : 5;
                int body = wall ? 3 : 4;
                d.rect(cx - wing, cy - 1, wing * 2 + 1, 3, halo);
                d.rect(cx - 1, cy - body, 3, body * 2 + 1, halo);
                d.rect(cx - wing, cy, wing * 2 + 1, 1, col);
                d.rect(cx, cy - body, 1, body * 2 + 1, col);
                d.rect(cx - 2, cy + body - 1, 5, 1, col);
            }
            default -> {
                // Swept-delta fighter silhouette oriented along heading
                double cos = Math.cos(heading), sin = Math.sin(heading);
                double len = wall ? 4.5 : 6.0;
                double span = wall ? 3.5 : 4.5;
                int nx = cx + (int) Math.round(cos * len);
                int ny = cy + (int) Math.round(sin * len);
                int lx = cx + (int) Math.round(-cos * (len * 0.65) - sin * span);
                int ly = cy + (int) Math.round(-sin * (len * 0.65) + cos * span);
                int rx = cx + (int) Math.round(-cos * (len * 0.65) + sin * span);
                int ry = cy + (int) Math.round(-sin * (len * 0.65) - cos * span);
                int tx = cx + (int) Math.round(-cos * (len * 0.25));
                int ty = cy + (int) Math.round(-sin * (len * 0.25));

                // Draw crisp outline + filled core
                drawLine(d, nx, ny, lx, ly, col, false);
                drawLine(d, nx, ny, rx, ry, col, false);
                drawLine(d, lx, ly, tx, ty, col, false);
                drawLine(d, rx, ry, tx, ty, col, false);
                drawLine(d, nx, ny, tx, ty, col, false);
                d.rect(cx - 1, cy - 1, 3, 3, col);
            }
        }
    }

    void drawLine(Draw d, int x1, int y1, int x2, int y2, int color, boolean dashed) {
        int dx = Math.abs(x2 - x1), dy = Math.abs(y2 - y1);
        int steps = Math.max(dx, dy);
        if (steps == 0) {
            if (x1 >= 0 && x1 < w && y1 >= 0 && y1 < h) d.rect(x1, y1, 1, 1, color);
            return;
        }
        int cap = Math.min(steps, Math.max(w, h) * 2);
        for (int i = 0; i <= cap; i++) {
            if (dashed && (i % 9) >= 5) continue;
            int px = x1 + (int) Math.round((x2 - x1) * (double) i / cap);
            int py = y1 + (int) Math.round((y2 - y1) * (double) i / cap);
            if (px >= 0 && px < w && py >= 0 && py < h) {
                d.rect(px, py, 1, 1, color);
            }
        }
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
