package com.yn.sbwautoland;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;

import java.util.Collections;
import java.util.List;

/**
 * Persistent 3D wireframe & zone-colored overlay when holding AirportSurveyorItem.
 * Color coding:
 *  - Runways: Gold / Amber (#FFCC00) — outer runway rectangle, centerline, threshold pillars
 *  - Taxiways: Cyan / Sky Blue (#33CCFF) — connected taxi segments, node beacons, active tail highlight
 *  - Stands / Hangars: Emerald Green (#44FF66) — stand box + exit heading arrow
 *  - Saved airports: softer translucent tint of the same zone colors
 */
public final class AirportSurveyorClientRenderer {
    private static final RenderType BEAM_TYPE = RenderType.m_110458_(
            new ResourceLocation("minecraft", "textures/misc/white.png"));

    private static volatile NetworkHandler.SurveyorSyncPacket state = null;

    private AirportSurveyorClientRenderer() {}

    public static void update(NetworkHandler.SurveyorSyncPacket packet) {
        state = packet;
    }

    public static NetworkHandler.SurveyorSyncPacket latestState() {
        return state;
    }

    public static void clear() {
        state = null;
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null || mc.f_91074_ == null) {
            state = null;
            return;
        }
        boolean holdingSurveyor = mc.f_91074_.m_21205_().m_41720_() instanceof AirportSurveyorItem
                || mc.f_91074_.m_21206_().m_41720_() instanceof AirportSurveyorItem;
        boolean holdingPlanner = mc.f_91074_.m_21205_().m_41720_() instanceof AirportPlannerItem
                || mc.f_91074_.m_21206_().m_41720_() instanceof AirportPlannerItem;
        if (!holdingSurveyor && !holdingPlanner) return;

        NetworkHandler.SurveyorSyncPacket s = state;
        Camera camera = event.getCamera();
        Vec3 cam = camera.m_90583_();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.m_91269_().m_110104_();
        VertexConsumer vc = buffers.m_6299_(BEAM_TYPE);

        pose.m_85836_();
        pose.m_85837_(-cam.f_82479_, -cam.f_82480_, -cam.f_82481_);
        PoseStack.Pose entry = pose.m_85850_();

        if (s != null) {
            // 1. Runways — Gold (#FFCC00) for active session, soft amber for saved airports
            for (NetworkHandler.SurveyorRunway r : s.runways()) {
                float a = r.saved() ? 0.38f : 0.90f;
                float cr = 1.0f, cg = r.saved() ? 0.68f : 0.82f, cb = r.saved() ? 0.15f : 0.05f;
                drawRunwayWireframe(vc, entry, r.x1(), r.y(), r.z1(), r.x2(), r.y(), r.z2(), r.halfWidth(), cr, cg, cb, a);
            }
            // 2. Taxiways — Cyan (#33CCFF) for active session, soft blue for saved airports
            for (NetworkHandler.SurveyorTaxi t : s.taxiways()) {
                float a = t.saved() ? 0.35f : 0.88f;
                float cr = t.saved() ? 0.20f : 0.20f, cg = t.saved() ? 0.65f : 0.85f, cb = 1.0f;
                drawRibbon(vc, entry, t.x1(), t.y() + 0.35, t.z1(), t.x2(), t.y() + 0.35, t.z2(), 0.28f, cr, cg, cb, a);
                if (!t.saved()) {
                    drawPillar(vc, entry, t.x1(), t.y(), t.z1(), 2.2f, 0.18f, cr, cg, cb, 0.85f);
                    drawPillar(vc, entry, t.x2(), t.y(), t.z2(), 2.2f, 0.18f, cr, cg, cb, 0.85f);
                }
            }
            // 3. Stands — Emerald Green (#44FF66) for standard (18x18m), Teal-Green (#33FFAA) for heavy (30x30m)
            for (NetworkHandler.SurveyorStand st : s.stands()) {
                float a = st.saved() ? 0.35f : 0.88f;
                float cr = st.saved() ? 0.25f : (st.heavy() ? 0.15f : 0.20f);
                float cg = 1.0f;
                float cb = st.saved() ? (st.heavy() ? 0.65f : 0.35f) : (st.heavy() ? 0.72f : 0.40f);
                drawStandBox(vc, entry, st.x(), st.y(), st.z(), st.yaw(), st.heavy() ? 15.0 : 9.0, cr, cg, cb, a);
            }

            // 4. Pending anchor markers & live rubber-band preview to crosshair target (surveyor only)
            Vec3 aim = null;
            if (holdingSurveyor) {
                HitResult hr = mc.f_91077_;
                if (hr instanceof BlockHitResult bhr && hr.m_6662_() == HitResult.Type.BLOCK) {
                    Vec3 hp = bhr.m_82450_();
                    aim = new Vec3(Math.floor(hp.f_82479_) + 0.5, hp.f_82480_, Math.floor(hp.f_82481_) + 0.5);
                }
            }
            if (s.hasRunwayStart()) {
                drawPillar(vc, entry, s.rsx(), s.rsy(), s.rsz(), 6.0f, 0.30f, 1.0f, 0.92f, 0.25f, 0.95f);
                if (holdingSurveyor && s.mode() == 0 && aim != null) {
                    drawRunwayWireframe(vc, entry, s.rsx(), s.rsy(), s.rsz(), aim.f_82479_, s.rsy(), aim.f_82481_,
                            12.0, 1.0f, 0.95f, 0.45f, 0.55f);
                }
            }
            if (s.hasLastTaxi()) {
                drawPillar(vc, entry, s.ltx(), s.lty(), s.ltz(), 4.5f, 0.24f, 0.80f, 0.97f, 1.0f, 0.95f);
                if (holdingSurveyor && s.mode() == 1 && aim != null) {
                    drawRibbon(vc, entry, s.ltx(), s.lty() + 0.4, s.ltz(), aim.f_82479_, aim.f_82480_ + 0.4, aim.f_82481_,
                            0.22f, 0.75f, 0.95f, 1.0f, 0.60f);
                }
            }
            if (holdingSurveyor && (s.mode() == 2 || s.mode() == 3) && aim != null) {
                boolean heavy = s.mode() == 3;
                drawStandBox(vc, entry, aim.f_82479_, aim.f_82480_, aim.f_82481_, mc.f_91074_.m_146908_(),
                        heavy ? 15.0 : 9.0, heavy ? 0.35f : 0.45f, 1.0f, heavy ? 0.85f : 0.60f, 0.55f);
            }
        }

        pose.m_85849_();
        buffers.m_109912_(BEAM_TYPE);
    }

    private static void drawRunwayWireframe(VertexConsumer vc, PoseStack.Pose entry,
                                            double x1, double y1, double z1,
                                            double x2, double y2, double z2,
                                            double halfWidth, float r, float g, float b, float a) {
        double dx = x2 - x1, dz = z2 - z1;
        double len = Math.hypot(dx, dz);
        if (len < 1.0) return;
        double px = -dz / len * halfWidth;
        double pz = dx / len * halfWidth;
        double y = y1 + 0.40;
        // Centerline
        drawRibbon(vc, entry, x1, y, z1, x2, y, z2, 0.35f, r, g, b, a);
        // Left & right runway edges
        drawRibbon(vc, entry, x1 + px, y, z1 + pz, x2 + px, y, z2 + pz, 0.28f, r, g, b, a);
        drawRibbon(vc, entry, x1 - px, y, z1 - pz, x2 - px, y, z2 - pz, 0.28f, r, g, b, a);
        // Threshold bars
        drawRibbon(vc, entry, x1 + px, y, z1 + pz, x1 - px, y, z1 - pz, 0.32f, r, g, b, a);
        drawRibbon(vc, entry, x2 + px, y, z2 + pz, x2 - px, y, z2 - pz, 0.32f, r, g, b, a);
        // Threshold corner pillars
        drawPillar(vc, entry, x1, y1, z1, 5.0f, 0.25f, r, g, b, a);
        drawPillar(vc, entry, x2, y2, z2, 5.0f, 0.25f, r, g, b, a);
    }

    private static void drawStandBox(VertexConsumer vc, PoseStack.Pose entry,
                                     double x, double y, double z, float yawDeg, double hs,
                                     float r, float g, float b, float a) {
        double rad = Math.toRadians(yawDeg);
        double fx = -Math.sin(rad), fz = Math.cos(rad);
        double rx = -fz, rz = fx;
        double by = y + 0.38;
        double c1x = x + (fx + rx) * hs, c1z = z + (fz + rz) * hs;
        double c2x = x + (fx - rx) * hs, c2z = z + (fz - rz) * hs;
        double c3x = x + (-fx - rx) * hs, c3z = z + (-fz - rz) * hs;
        double c4x = x + (-fx + rx) * hs, c4z = z + (-fz + rz) * hs;
        drawRibbon(vc, entry, c1x, by, c1z, c2x, by, c2z, 0.22f, r, g, b, a);
        drawRibbon(vc, entry, c2x, by, c2z, c3x, by, c3z, 0.22f, r, g, b, a);
        drawRibbon(vc, entry, c3x, by, c3z, c4x, by, c4z, 0.22f, r, g, b, a);
        drawRibbon(vc, entry, c4x, by, c4z, c1x, by, c1z, 0.22f, r, g, b, a);
        // Exit direction arrow (forward from center)
        double arrowLen = hs + 3.5;
        double tipX = x + fx * arrowLen, tipZ = z + fz * arrowLen;
        drawRibbon(vc, entry, x, by + 0.08, z, tipX, by + 0.08, tipZ, 0.26f, 0.95f, 1.0f, 0.35f, a);
        drawRibbon(vc, entry, tipX, by + 0.08, tipZ, x + fx * (arrowLen - 2.4) + rx * 2.0, by + 0.08, z + fz * (arrowLen - 2.4) + rz * 2.0, 0.22f, 0.95f, 1.0f, 0.35f, a);
        drawRibbon(vc, entry, tipX, by + 0.08, tipZ, x + fx * (arrowLen - 2.4) - rx * 2.0, by + 0.08, z + fz * (arrowLen - 2.4) - rz * 2.0, 0.22f, 0.95f, 1.0f, 0.35f, a);
        drawPillar(vc, entry, x, y, z, 3.0f, 0.18f, r, g, b, a);
    }

    /** Horizontal double-sided ribbon between two world points. */
    private static void drawRibbon(VertexConsumer vc, PoseStack.Pose entry,
                                   double x1, double y1, double z1,
                                   double x2, double y2, double z2,
                                   float halfWidth, float r, float g, float b, float a) {
        double dx = x2 - x1, dz = z2 - z1;
        double len = Math.hypot(dx, dz);
        if (len < 0.05) return;
        double px = -dz / len * halfWidth;
        double pz = dx / len * halfWidth;
        quad(vc, entry,
                (float) (x1 + px), (float) y1, (float) (z1 + pz),
                (float) (x1 - px), (float) y1, (float) (z1 - pz),
                (float) (x2 - px), (float) y2, (float) (z2 - pz),
                (float) (x2 + px), (float) y2, (float) (z2 + pz),
                r, g, b, a);
    }

    /** Crossed vertical beacon pillar visible from any horizontal angle. */
    private static void drawPillar(VertexConsumer vc, PoseStack.Pose entry,
                                   double x, double y, double z, float height, float halfWidth,
                                   float r, float g, float b, float a) {
        float x0 = (float) x, y0 = (float) y, y1 = (float) (y + height), z0 = (float) z;
        quad(vc, entry, x0 - halfWidth, y0, z0, x0 + halfWidth, y0, z0, x0 + halfWidth, y1, z0, x0 - halfWidth, y1, z0, r, g, b, a);
        quad(vc, entry, x0, y0, z0 - halfWidth, x0, y0, z0 + halfWidth, x0, y1, z0 + halfWidth, x0, y1, z0 - halfWidth, r, g, b, a);
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose entry,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        int light = LightTexture.m_109885_(15, 15);
        // Front face
        v(vc, entry, x1, y1, z1, r, g, b, a, light);
        v(vc, entry, x2, y2, z2, r, g, b, a, light);
        v(vc, entry, x3, y3, z3, r, g, b, a, light);
        v(vc, entry, x4, y4, z4, r, g, b, a, light);
        // Back face (visible from underneath / opposite side)
        v(vc, entry, x4, y4, z4, r, g, b, a, light);
        v(vc, entry, x3, y3, z3, r, g, b, a, light);
        v(vc, entry, x2, y2, z2, r, g, b, a, light);
        v(vc, entry, x1, y1, z1, r, g, b, a, light);
    }

    private static void v(VertexConsumer vc, PoseStack.Pose entry,
                          float x, float y, float z,
                          float r, float g, float b, float a, int light) {
        vc.m_252986_(entry.m_252922_(), x, y, z)
                .m_85950_(r, g, b, a)
                .m_7421_(0.5f, 0.5f)
                .m_86008_(OverlayTexture.f_118083_)
                .m_85969_(light)
                .m_252939_(entry.m_252943_(), 0f, 1f, 0f)
                .m_5752_();
    }
}
