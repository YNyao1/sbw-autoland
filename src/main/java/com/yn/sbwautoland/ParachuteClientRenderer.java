package com.yn.sbwautoland;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端 3D 军用降落伞渲染器（单兵圆伞 + 重装步战车三联主伞）。
 */
public class ParachuteClientRenderer {
    private static final RenderType CHUTE_RENDER_TYPE = RenderType.m_110458_(
            new ResourceLocation("minecraft", "textures/misc/white.png"));
    private static final Map<Integer, NetworkHandler.ChuteEntry> CLIENT_CHUTES = new ConcurrentHashMap<>();

    public static void updateChutes(List<NetworkHandler.ChuteEntry> list) {
        CLIENT_CHUTES.clear();
        if (list != null) {
            for (NetworkHandler.ChuteEntry e : list) {
                CLIENT_CHUTES.put(e.entityId(), e);
            }
        }
    }

    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null) {
            CLIENT_CHUTES.clear();
            return;
        }
        for (Entity entity : mc.f_91073_.m_104735_()) {
            AirdropManager.alignClientCargo(entity);
        }
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (CLIENT_CHUTES.isEmpty()) return;

        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null) return;

        Camera camera = event.getCamera();
        Vec3 camPos = camera.m_90583_();
        float pt = event.getPartialTick();
        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.m_91269_().m_110104_();

        float timeSec = (mc.f_91073_.m_46467_() + pt) * 0.05f;

        for (NetworkHandler.ChuteEntry chute : CLIENT_CHUTES.values()) {
            Entity e = mc.f_91073_.m_6815_(chute.entityId());
            if (e == null || !e.m_6084_()) continue;

            double ex = Mth.m_14139_(pt, e.f_19790_, e.m_20185_());
            double ey = Mth.m_14139_(pt, e.f_19791_, e.m_20186_());
            double ez = Mth.m_14139_(pt, e.f_19792_, e.m_20189_());

            poseStack.m_85836_();
            poseStack.m_85837_(ex - camPos.f_82479_, ey - camPos.f_82480_, ez - camPos.f_82481_);

            float scale = chute.openProgress();
            float swayX = (float) Math.sin(timeSec * 1.9 + chute.entityId()) * 0.18f;
            float swayZ = (float) Math.cos(timeSec * 1.5 + chute.entityId()) * 0.18f;

            if (chute.chuteType() == AirdropManager.CHUTE_HEAVY_TRIPLE) {
                renderHeavyTripleChutes(poseStack, buffers, scale, swayX, swayZ);
            } else if (chute.chuteType() == AirdropManager.CHUTE_SINGLE) {
                renderSingleTroopChute(poseStack, buffers, scale, swayX, swayZ, e.m_20206_() * 0.85f);
            }

            poseStack.m_85849_();
        }

        buffers.m_109912_(CHUTE_RENDER_TYPE);
    }

    /** 单兵圆顶军用伞（女仆/伞兵） */
    private static void renderSingleTroopChute(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                               float scale, float swayX, float swayZ, float anchorY) {
        float radius = 1.65f * scale;
        float canopyY = anchorY + 2.05f;
        float cx = swayX * 0.6f;
        float cz = swayZ * 0.6f;

        drawDomeCanopy(poseStack, buffers, cx, canopyY, cz, radius, 0.95f * scale, 10, false);
        drawRiggingLines(poseStack, buffers, cx, canopyY, cz, radius, 10, 0f, anchorY, 0f);
    }

    /** 重装步战车三联群伞（品字形 3 顶大型军用主伞 + 吊带） */
    private static void renderHeavyTripleChutes(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                                float scale, float swayX, float swayZ) {
        float spread = 2.9f * scale;
        float radius = 2.65f * scale;
        float canopyY = 9.2f;

        for (int k = 0; k < 3; k++) {
            double ang = Math.toRadians(k * 120.0 + 30.0);
            float cx = (float) (Math.cos(ang) * spread) + swayX;
            float cz = (float) (Math.sin(ang) * spread) + swayZ;
            // 对应车体顶部吊点
            float anchorX = (float) (Math.cos(ang) * 1.15);
            float anchorZ = (float) (Math.sin(ang) * 1.85);
            float anchorY = 2.15f;

            drawDomeCanopy(poseStack, buffers, cx, canopyY, cz, radius, 1.45f * scale, 12, true);
            drawRiggingLines(poseStack, buffers, cx, canopyY, cz, radius, 8, anchorX, anchorY, anchorZ);
        }
    }

    /** 绘制双层军用弧面圆顶伞篷（军绿/橄榄绿交替分片） */
    private static void drawDomeCanopy(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                       float cx, float baseY, float cz,
                                       float radius, float height, int segments, boolean heavy) {
        VertexConsumer vc = buffers.m_6299_(CHUTE_RENDER_TYPE);
        PoseStack.Pose pose = poseStack.m_85850_();

        float midR = radius * 0.64f;
        float midY = baseY + height * 0.72f;
        float topR = radius * 0.16f; // 顶部透气孔
        float topY = baseY + height;

        for (int i = 0; i < segments; i++) {
            double a0 = (Math.PI * 2.0 * i) / segments;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segments;

            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);

            // 军绿 / 深橄榄 / 沙绿交替分片，重装伞带醒目高能见度橙红/沙色识别条
            int r, g, b;
            if (heavy && (i == 0 || i == segments / 2)) {
                r = 178; g = 132; b = 78; // 沙黄军用识别片
            } else if (i % 2 == 0) {
                r = 78; g = 102; b = 64;  // 军用橄榄绿
            } else {
                r = 62; g = 84; b = 52;   // 深军绿
            }
            int a = 255;

            // 下弧面环（base -> mid）
            float x0 = cx + c0 * radius, z0 = cz + s0 * radius;
            float x1 = cx + c1 * radius, z1 = cz + s1 * radius;
            float mx0 = cx + c0 * midR, mz0 = cz + s0 * midR;
            float mx1 = cx + c1 * midR, mz1 = cz + s1 * midR;

            quad(vc, pose, x0, baseY, z0, x1, baseY, z1, mx1, midY, mz1, mx0, midY, mz0, r, g, b, a);

            // 上弧面环（mid -> top）稍微提亮增加立体感
            int r2 = Math.min(255, r + 16), g2 = Math.min(255, g + 16), b2 = Math.min(255, b + 12);
            float tx0 = cx + c0 * topR, tz0 = cz + s0 * topR;
            float tx1 = cx + c1 * topR, tz1 = cz + s1 * topR;

            quad(vc, pose, mx0, midY, mz0, mx1, midY, mz1, tx1, topY, tz1, tx0, topY, tz0, r2, g2, b2, a);
        }
    }

    /** entityCutoutNoCull 自带双面显示，无需重复绘制共面的反向四边形。 */
    private static void quad(VertexConsumer vc, PoseStack.Pose pose,
                             float x0, float y0, float z0,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             int r, int g, int b, int a) {
        Vector3f normal = new Vector3f(x2 - x0, y2 - y0, z2 - z0)
                .cross(new Vector3f(x1 - x0, y1 - y0, z1 - z0)).normalize();
        canopyVertex(vc, pose, x0, y0, z0, 0, 0, r, g, b, a, normal);
        canopyVertex(vc, pose, x1, y1, z1, 1, 0, r, g, b, a, normal);
        canopyVertex(vc, pose, x2, y2, z2, 1, 1, r, g, b, a, normal);
        canopyVertex(vc, pose, x3, y3, z3, 0, 1, r, g, b, a, normal);
    }

    private static void canopyVertex(VertexConsumer vc, PoseStack.Pose pose,
                                     float x, float y, float z, float u, float v,
                                     int r, int g, int b, int a, Vector3f normal) {
        vc.m_252986_(pose.m_252922_(), x, y, z)
                .m_6122_(r, g, b, a)
                .m_7421_(u, v)
                .m_86008_(OverlayTexture.f_118083_)
                .m_85969_(LightTexture.f_173040_)
                .m_252939_(pose.m_252943_(), normal.x, normal.y, normal.z)
                .m_5752_();
    }

    /** 交叉的细带组成伞绳，与伞篷共用实体深度缓冲和渲染目标。 */
    private static void drawRiggingLines(PoseStack poseStack, MultiBufferSource.BufferSource buffers,
                                         float cx, float baseY, float cz, float radius, int lines,
                                         float ax, float ay, float az) {
        VertexConsumer vc = buffers.m_6299_(CHUTE_RENDER_TYPE);
        PoseStack.Pose pose = poseStack.m_85850_();
        for (int i = 0; i < lines; i++) {
            double ang = (Math.PI * 2.0 * i) / lines;
            float ex = cx + (float) Math.cos(ang) * radius;
            float ez = cz + (float) Math.sin(ang) * radius;
            Vector3f direction = new Vector3f(ex - ax, baseY - ay, ez - az);
            Vector3f side = new Vector3f(direction.z, 0, -direction.x);
            if (side.lengthSquared() < 1e-8f) side.set(1, 0, 0);
            side.normalize().mul(0.015f);
            Vector3f across = new Vector3f(direction).cross(side).normalize().mul(0.015f);
            ropeQuad(vc, pose, ax, ay, az, ex, baseY, ez, side);
            ropeQuad(vc, pose, ax, ay, az, ex, baseY, ez, across);
        }
    }

    private static void ropeQuad(VertexConsumer vc, PoseStack.Pose pose,
                                 float ax, float ay, float az, float ex, float ey, float ez, Vector3f side) {
        quad(vc, pose, ax - side.x, ay - side.y, az - side.z,
                ex - side.x, ey - side.y, ez - side.z,
                ex + side.x, ey + side.y, ez + side.z,
                ax + side.x, ay + side.y, az + side.z, 220, 215, 195, 255);
    }
}
