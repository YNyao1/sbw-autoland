package com.yn.sbwautoland;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.EntityRenderersEvent;
import org.joml.Matrix4f;
import static com.yn.sbwautoland.C2Plot.*;
import static com.yn.sbwautoland.C2Policy.Kind;
import static com.yn.sbwautoland.C2Wire.*;

final class C2DisplayRenderer implements BlockEntityRenderer<C2DisplayEntity> {
    static void register(EntityRenderersEvent.RegisterRenderers e) {
        e.registerBlockEntityRenderer(C2Display.TYPE.get(), ctx -> new C2DisplayRenderer());
    }

    private static final ResourceLocation WHITE = new ResourceLocation("minecraft", "textures/misc/white.png");
    private static final int W = 540, H = 300;

    private record View(boolean map, boolean global, double x, double z, double span) {}
    private record Label(String text, int x, int y, int color) {}
    private record Tile(ResourceLocation texture, int x, int y, int size) {}

    private static final Map<View, Layer> cache = new LinkedHashMap<>(16, .75f, true);

    static void clear() {
        var manager = Minecraft.getInstance().getTextureManager();
        for (var layer : cache.values()) manager.release(layer.id);
        cache.clear();
    }

    // One transparent overlay for crisp tactical vectors, zones, and cards. Text stays at native font resolution.
    private static final class Layer implements Draw {
        final List<Label> labels = new ArrayList<>();
        final List<Tile> tiles = new ArrayList<>();
        final NativeImage pixels = new NativeImage(W, H, true);
        final ResourceLocation id;
        final DynamicTexture texture;
        int veilColor = 0;
        long next, revision = -1, images = -1;

        Layer(int slot) {
            id = new ResourceLocation("sbw_autoland", "wall/" + slot);
            texture = new DynamicTexture(pixels);
            Minecraft.getInstance().getTextureManager().register(id, texture);
        }

        @Override public void label(String text, int x, int y, int c) { labels.add(new Label(text, x, y, c)); }
        @Override public void image(ResourceLocation id, int x, int y, int size, int w, int h) { tiles.add(new Tile(id, x, y, size)); }
        @Override public void veil(int argb) { veilColor = argb; }
        @Override public int textWidth(String s) {
            var mc = Minecraft.getInstance();
            return (mc != null && mc.font != null && s != null) ? mc.font.width(s) : (s == null ? 0 : s.length() * 6);
        }

        @Override
        public void rect(int x, int y, int w, int h, int argb) {
            if (w == W && h == H) return;
            int alpha = (argb >>> 24) & 0xff;
            if (alpha == 0) return;
            int a = Math.max(0, x), b = Math.max(0, y), r = Math.min(W, x + w), end = Math.min(H, y + h);
            if (r <= a || end <= b) return;
            if (alpha == 255) {
                int abgr = (argb & 0xff00ff00) | ((argb & 255) << 16) | ((argb >> 16) & 255);
                pixels.fillRect(a, b, r - a, end - b, abgr);
                return;
            }
            int sr = (argb >>> 16) & 0xff;
            int sg = (argb >>> 8) & 0xff;
            int sb = argb & 0xff;
            int invA = 255 - alpha;
            for (int py = b; py < end; py++) {
                for (int px = a; px < r; px++) {
                    int dst = pixels.getPixelRGBA(px, py); // ABGR in NativeImage
                    int da = (dst >>> 24) & 0xff;
                    if (da == 0) {
                        int abgr = (alpha << 24) | (sb << 16) | (sg << 8) | sr;
                        pixels.setPixelRGBA(px, py, abgr);
                    } else {
                        int dr = dst & 0xff;
                        int dg = (dst >>> 8) & 0xff;
                        int db = (dst >>> 16) & 0xff;
                        int oa = alpha + (da * invA) / 255;
                        int or = (sr * alpha + dr * da * invA / 255) / Math.max(1, oa);
                        int og = (sg * alpha + dg * da * invA / 255) / Math.max(1, oa);
                        int ob = (sb * alpha + db * da * invA / 255) / Math.max(1, oa);
                        pixels.setPixelRGBA(px, py, (Math.min(255, oa) << 24) | (Math.min(255, ob) << 16)
                                | (Math.min(255, og) << 8) | Math.min(255, or));
                    }
                }
            }
        }

        void draw(Surface surface) {
            surface.rect(0, 0, W, H, INK);
            surface.depth = 1;
            for (var t : tiles) surface.image(t.texture, t.x, t.y, t.size, W, H);
            if ((veilColor >>> 24) != 0) {
                surface.depth = 1.5f;
                surface.rect(0, 0, W, H, veilColor);
            }
            surface.depth = 2;
            surface.quad(id, 0, 0, W, H, 0, 0, 1, 1, 0xffffffff);
            surface.depth = 3;
            for (var l : labels) surface.label(l.text, l.x, l.y, l.color);
        }
    }

    @Override
    public void render(C2DisplayEntity b, float partial, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (b.getLevel() == null) return;
        C2Client.watch(b.getBlockPos().asLong());
        var facing = b.getBlockState().getValue(C2Display.FACE);
        pose.pushPose();
        pose.translate(.5, 2.964, .5);
        pose.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
        pose.translate(-2.46, 0, .513);
        pose.scale(4.92f / W, -2.73f / H, .004f);
        Surface surface = new Surface(pose.last().pose(), buffers);
        boolean map = b.getBlockState().is(C2Display.MAP.get());
        var key = new View(map, b.global, b.x, b.z, b.span);
        Layer layer = cache.get(key);
        if (layer == null) {
            if (cache.size() >= 12) {
                layer = cache.remove(cache.keySet().iterator().next());
                layer.revision = -1;
                layer.next = 0;
            } else layer = new Layer(cache.size());
            cache.put(key, layer);
        }
        long now = C2Client.clock;
        if (layer.revision < 0 || now >= layer.next && (layer.revision != C2Client.revision
                || layer.images != JourneyMapTileLoader.changes || now >= layer.next + 20)) {
            layer.pixels.fillRect(0, 0, W, H, 0);
            layer.tiles.clear();
            layer.labels.clear();
            layer.veilColor = 0;
            compose(layer, b, map);
            layer.texture.upload();
            layer.next = now + (map ? 2 : 5);
            layer.revision = C2Client.revision;
            layer.images = JourneyMapTileLoader.changes;
        }
        layer.draw(surface);
        pose.popPose();
    }

    private static void compose(Draw s, C2DisplayEntity b, boolean map) {
        if (map) {
            C2Plot view = new C2Plot(W, H, b.x, b.z, b.span);
            if (b.global) view.fit();
            view.render(s, Set.of(), null, true);
            drawStrategicOverlays(s, b);
        } else {
            board(s, b);
        }
        drawHeader(s, b, map);
    }

    private static void drawHeader(Draw s, C2DisplayEntity b, boolean map) {
        s.rect(0, 0, W, 26, 0xee141921);
        s.rect(0, 25, W, 1, BORDER);

        int badgeFill = map ? 0x3075a8d6 : 0x306cc497;
        int badgeBorder = map ? 0x8075a8d6 : 0x806cc497;
        int badgeCol = map ? CYAN : MINT;
        card(s, 8, 5, 22, 16, badgeFill, badgeBorder);
        s.label(map ? "01" : "02", 13, 9, badgeCol);

        s.label(map ? "STRATEGIC  ·  战略态势" : "READINESS  ·  联队战备总览", 37, 9, TEXT);

        boolean linked = !C2Client.rows.isEmpty();
        String status = (b.global ? "全域" : "战区") + " · " + (linked ? "LIVE " + C2Client.revision : "LINK…");
        int sw = Math.max(92, s.textWidth(status) + 22);
        int sx = W - sw - 8;
        int stCol = linked ? MINT : GOLD;
        card(s, sx, 5, sw, 16, (0x24 << 24) | (stCol & 0x00ffffff), (0x66 << 24) | (stCol & 0x00ffffff));
        s.rect(sx + 6, 11, 4, 4, stCol);
        s.label(status, sx + 14, 9, stCol);
    }

    private static void drawStrategicOverlays(Draw s, C2DisplayEntity b) {
        int active = 0, ready = 0, armed = 0, ground = 0;
        for (var r : C2Client.rows.values()) {
            if (!C2Policy.visible(b.global, b.x, b.z, b.span, r.x(), r.z())) continue;
            if (r.kind() == Kind.SQUAD) ground++;
            else if (r.kind() != Kind.STAND && r.kind() != Kind.ACE) {
                if (r.active()) active++;
                else if (r.ready()) ready++;
                if (r.state().contains("核备便")) armed++;
            }
        }

        // Bottom-left compact summary card
        card(s, 8, 260, 198, 32, 0xdc141921, BORDER);
        drawMiniStat(s, 17, 265, "在空", Integer.toString(active), CYAN);
        drawMiniStat(s, 65, 265, "待命", Integer.toString(ready), MINT);
        drawMiniStat(s, 113, 265, "核备便", Integer.toString(armed), GOLD);
        drawMiniStat(s, 165, 265, "地面", Integer.toString(ground), GROUND);

        // Bottom-right compact legend card
        card(s, 368, 272, 164, 20, 0xd8141921, BORDER);
        drawLegendItem(s, 376, 278, CYAN, "空优");
        drawLegendItem(s, 416, 278, DANGER, "清剿");
        drawLegendItem(s, 456, 278, VIOLET, "侦察");
        drawLegendItem(s, 496, 278, GOLD, "运输");
    }

    private static void drawMiniStat(Draw s, int x, int y, String lbl, String val, int col) {
        s.label(lbl, x, y, MUTED);
        s.label(val, x, y + 12, col);
    }

    private static void drawLegendItem(Draw s, int x, int y, int col, String txt) {
        s.rect(x, y + 1, 5, 5, col);
        s.label(txt, x + 8, y, SUBTEXT);
    }

    private static void board(Draw s, C2DisplayEntity b) {
        s.rect(0, 0, W, H, INK);

        List<Row> stands = new ArrayList<>();
        List<Row> squads = new ArrayList<>();
        List<Row> aces = new ArrayList<>();
        int readyStands = 0, activePlanes = 0, q5Total = 0, q5Armed = 0;

        for (var r : C2Client.rows.values()) {
            if (!C2Policy.visible(b.global, b.x, b.z, b.span, r.x(), r.z())) continue;
            if (r.kind() == Kind.STAND) {
                stands.add(r);
                if (r.ready()) readyStands++;
            } else if (r.kind() == Kind.SQUAD) {
                squads.add(r);
            } else if (r.kind() == Kind.ACE) {
                aces.add(r);
            } else {
                if (r.active()) activePlanes++;
                if (r.label().startsWith("Q-5") || r.label().contains("强-5")) {
                    q5Total++;
                    if (r.state().contains("核备便")) q5Armed++;
                }
            }
        }

        List<List<Row>> visibleFlights = new ArrayList<>();
        for (var group : groups().values()) {
            var local = group.stream().filter(row -> C2Policy.visible(b.global, b.x, b.z, b.span, row.x(), row.z())).toList();
            if (!local.isEmpty()) visibleFlights.add(local);
        }

        // Row 1: 4 Bento KPI Cards
        drawKpiCard(s, 10, 34, 124, 42, "待命机位",
                readyStands + " / " + stands.size(),
                stands.isEmpty() ? 0f : (float) readyStands / stands.size(), MINT);
        drawKpiCard(s, 141, 34, 124, 42, "在空编队",
                visibleFlights.size() + " 组 · " + activePlanes + " 架",
                Math.min(1f, activePlanes / 8f), CYAN);
        drawKpiCard(s, 272, 34, 124, 42, "强-5 核备便",
                q5Armed + " / " + q5Total,
                q5Total == 0 ? 0f : (float) q5Armed / q5Total, GOLD);
        drawKpiCard(s, 403, 34, 127, 42, "协同 / 王牌",
                (squads.size() + aces.size()) + " 单位",
                Math.min(1f, (squads.size() + aces.size()) / 6f), VIOLET);

        // Left Bento Card: Apron Stands (3 cols x 6 rows max -> zero overflow!)
        int lx = 10, ly = 84, lw = 296, lh = 206;
        card(s, lx, ly, lw, lh, PANEL, BORDER);
        s.label("停机坪与机位状态  /  APRON", lx + 10, ly + 8, SUBTEXT);
        s.rect(lx + 10, ly + 21, lw - 20, 1, 0x4494aecc);

        // Prioritize occupied/ready/cached/reserved stands first
        stands.sort(Comparator.comparingInt(r -> r.ready() ? 0 : r.state().equals("缓存") ? 1 : r.state().equals("预约") ? 2 : 3));
        int maxCells = 18;
        boolean hasOverflow = stands.size() > maxCells;
        int showCount = hasOverflow ? maxCells - 1 : stands.size();
        for (int i = 0; i < showCount; i++) {
            Row r = stands.get(i);
            int col = i % 3, row = i / 3;
            int sx = lx + 10 + col * 93, sy = ly + 28 + row * 25;
            card(s, sx, sy, 88, 20, ELEVATED, 0x3394aecc);
            int dotCol = r.state().equals("缓存") ? CYAN : r.ready() ? MINT : r.state().equals("预约") ? GOLD : 0xff4c5b6b;
            s.rect(sx + 4, sy + 5, 3, 10, dotCol);
            String txt = clipToWidth(s, r.label(), 74);
            s.label(txt, sx + 11, sy + 6, r.ready() || r.state().equals("缓存") ? TEXT : MUTED);
        }
        if (hasOverflow) {
            int sx = lx + 10 + 2 * 93, sy = ly + 28 + 5 * 25;
            card(s, sx, sy, 88, 20, 0xff10151c, BORDER);
            s.label("+" + (stands.size() - showCount) + " 更多机位", sx + 10, sy + 6, SUBTEXT);
        } else if (stands.isEmpty()) {
            s.label("当前视野暂无登记机位", lx + 14, ly + 40, MUTED);
        }

        // Apron legend footer
        drawLegendItem(s, lx + 12, ly + lh - 15, MINT, "待命");
        drawLegendItem(s, lx + 64, ly + lh - 15, CYAN, "缓存");
        drawLegendItem(s, lx + 116, ly + lh - 15, GOLD, "预约");
        drawLegendItem(s, lx + 168, ly + lh - 15, 0xff4c5b6b, "空置");

        // Right Top Bento Card: Active Flights
        int rx = 314, ry = 84, rw = 216, rh = 116;
        card(s, rx, ry, rw, rh, PANEL, BORDER);
        s.label("活动编队  /  FLIGHTS", rx + 10, ry + 8, CYAN);
        if (visibleFlights.size() > 3) {
            String more = "+" + (visibleFlights.size() - 3) + " 组";
            s.label(more, rx + rw - s.textWidth(more) - 10, ry + 8, MUTED);
        }
        s.rect(rx + 10, ry + 21, rw - 20, 1, 0x4494aecc);

        if (visibleFlights.isEmpty()) {
            s.label("当前无在空活动编队", rx + 12, ry + 36, MUTED);
        } else {
            for (int i = 0; i < Math.min(3, visibleFlights.size()); i++) {
                var group = visibleFlights.get(i);
                Row lead = group.get(0);
                int fy = ry + 28 + i * 27;
                card(s, rx + 9, fy, rw - 18, 22, ELEVATED, 0x3394aecc);
                int acc = isRedZone(lead) ? DANGER : isReconZone(lead) ? VIOLET : lead.state().startsWith("RTB") ? MINT : CYAN;
                s.rect(rx + 9, fy + 4, 3, 14, acc);
                String code = number(lead.group()) + " ×" + group.size();
                s.label(code, rx + 17, fy + 7, TEXT);
                String st = clipToWidth(s, lead.state(), 108);
                s.label(st, rx + rw - s.textWidth(st) - 14, fy + 7, acc);
            }
        }

        // Right Bottom Bento Card: Ground & Ace
        int by = 208, bh = 82;
        card(s, rx, by, rw, bh, PANEL, BORDER);
        s.label("协同单位  /  GROUND & ACE", rx + 10, by + 8, SUBTEXT);
        s.rect(rx + 10, by + 21, rw - 20, 1, 0x4494aecc);

        List<Row> allies = new ArrayList<>();
        allies.addAll(squads);
        allies.addAll(aces);
        if (allies.isEmpty()) {
            s.label("当前无协同地面/王牌单位", rx + 12, by + 36, MUTED);
        } else {
            int maxAlly = 3;
            for (int i = 0; i < Math.min(maxAlly, allies.size()); i++) {
                Row a = allies.get(i);
                int ay = by + 28 + i * 17;
                boolean isAce = a.kind() == Kind.ACE;
                int col = isAce ? VIOLET : GROUND;
                String name = clipToWidth(s, (isAce ? "◇ " : "▪ ") + a.label(), 102);
                s.label(name, rx + 10, ay, col);
                String st = clipToWidth(s, isAce ? "只读 · " + a.state() : a.state(), 92);
                s.label(st, rx + rw - s.textWidth(st) - 10, ay, MUTED);
            }
            if (allies.size() > maxAlly) {
                String more = "+" + (allies.size() - maxAlly);
                s.label(more, rx + rw - s.textWidth(more) - 10, by + 8, MUTED);
            }
        }
    }

    private static void drawKpiCard(Draw s, int x, int y, int w, int h, String title, String value, float pct, int col) {
        card(s, x, y, w, h, PANEL, BORDER);
        s.label(title, x + 9, y + 7, MUTED);
        s.label(value, x + 9, y + 19, TEXT);
        int barW = w - 18;
        s.rect(x + 9, y + h - 7, barW, 3, 0xff222b36);
        int fillW = Math.max(pct > 0 ? 3 : 0, Math.round(barW * Math.max(0f, Math.min(1f, pct))));
        if (fillW > 0) s.rect(x + 9, y + h - 7, fillW, 3, col);
    }

    private static String clipToWidth(Draw s, String txt, int maxPx) {
        if (txt == null || s.textWidth(txt) <= maxPx) return txt == null ? "" : txt;
        String t = txt;
        while (t.length() > 1 && s.textWidth(t + "…") > maxPx) t = t.substring(0, t.length() - 1);
        return t + "…";
    }

    private static final class Surface implements Draw {
        final Matrix4f pose;
        final MultiBufferSource out;
        float depth;

        Surface(Matrix4f pose, MultiBufferSource out) {
            this.pose = pose;
            this.out = out;
        }

        @Override public void rect(int x, int y, int w, int h, int c) { quad(WHITE, x, y, x + w, y + h, 0, 0, 1, 1, c); }

        @Override
        public void label(String text, int x, int y, int c) {
            Minecraft.getInstance().font.drawInBatch(text, x, y, c, false, new Matrix4f(pose).translate(0, 0, depth),
                    out, Font.DisplayMode.NORMAL, 0, 0xf000f0);
        }

        @Override
        public void image(ResourceLocation id, int x, int y, int size, int w, int h) {
            int a = Math.max(0, x), b = Math.max(0, y), c = Math.min(x + size, w), d = Math.min(y + size, h);
            if (c > a && d > b)
                quad(id, a, b, c, d, (a - x) / (float) size, (b - y) / (float) size, (c - x) / (float) size, (d - y) / (float) size, 0xffffffff);
        }

        void quad(ResourceLocation id, int x, int y, int r, int b, float u, float v, float u2, float v2, int c) {
            VertexConsumer vc = out.getBuffer(RenderType.text(id));
            vertex(vc, x, y, u, v, c);
            vertex(vc, x, b, u, v2, c);
            vertex(vc, r, b, u2, v2, c);
            vertex(vc, r, y, u2, v, c);
        }

        void vertex(VertexConsumer v, int x, int y, float u, float t, int c) {
            v.vertex(pose, x, y, depth).color(c).uv(u, t).uv2(0xf000f0).endVertex();
        }
    }
}
