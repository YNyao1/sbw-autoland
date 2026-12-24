package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Client-side 3D renderer for:
 * 1. "Kuangbiao-1" nuclear bomb maintenance cradles (hazard yellow/black dolly + arms + status lamp + resting bomb)
 * 2. Belly-mounted "Kuangbiao-1" H-bomb semi-recessed under loaded Q-5 aircraft
 * 3. In-flight "Kuangbiao-1" bomb + white-orange retardation parachute (Fuse Option A)
 * 4. 100m rising mushroom cloud + expanding shockwave ring + brief white screen flash
 */
public final class KuangbiaoClientRenderer {
    private static final RenderType SOLID_TYPE = RenderType.m_110458_(
            new ResourceLocation("minecraft", "textures/misc/white.png"));
    private static final RenderType TRANSLUCENT_TYPE = RenderType.m_110473_(
            new ResourceLocation("minecraft", "textures/misc/white.png"));
    private static final RenderType PUFF_TYPE = RenderType.m_110473_(
            new ResourceLocation(SbwAutoLandMod.MODID, "textures/effect/nuke_puff.png"));
    private static final RenderType RING_TYPE = RenderType.m_110473_(
            new ResourceLocation(SbwAutoLandMod.MODID, "textures/effect/nuke_ring.png"));

    private static final List<NetworkHandler.CradleSyncEntry> CRADLES = new CopyOnWriteArrayList<>();
    private static final Set<Integer> LOADED_Q5_IDS = new CopyOnWriteArraySet<>();
    private static final List<NetworkHandler.FlyingBombSyncEntry> FLYING_BOMBS = new CopyOnWriteArrayList<>();
    private static final List<MushroomCloud> CLOUDS = new ArrayList<>();
    private static long lastFlashMs = 0L;
    private static double lastFlashX = 0.0;
    private static double lastFlashY = 0.0;
    private static double lastFlashZ = 0.0;

    private static final class PuffSeed {
        static final int ROLE_FIREBALL = 0;
        static final int ROLE_SURGE = 1;
        static final int ROLE_STEM = 2;
        static final int ROLE_CAP = 3;
        static final int ROLE_CROWN = 4;

        final int role;
        final float azimuth;      // 0..2pi horizontal angle
        final float phase;        // initial poloidal / vertical phase
        final float speed;        // circulation or rise speed
        final float radialScale;  // variation in radial offset
        final float sizeScale;    // variation in puff size
        final float spinInit;     // initial billboard rotation
        final float spinRate;     // billboard spin rad/s
        final float tint;         // slight per-puff color variation 0..1

        PuffSeed(int role, float azimuth, float phase, float speed,
                 float radialScale, float sizeScale, float spinInit, float spinRate, float tint) {
            this.role = role;
            this.azimuth = azimuth;
            this.phase = phase;
            this.speed = speed;
            this.radialScale = radialScale;
            this.sizeScale = sizeScale;
            this.spinInit = spinInit;
            this.spinRate = spinRate;
            this.tint = tint;
        }
    }

    private static final class RenderPuff {
        float x, y, z;
        float size, spin;
        int r, g, b, a;
        float distSq;
    }

    private static final class MushroomCloud {
        final double x, burstY, groundY, z;
        final long startMs;
        final List<PuffSeed> seeds;
        final List<RenderPuff> scratch;

        MushroomCloud(double x, double burstY, double groundY, double z) {
            this.x = x;
            this.burstY = burstY;
            this.groundY = groundY;
            this.z = z;
            this.startMs = System.currentTimeMillis();
            this.seeds = buildSeeds(((long) x) * 73856093L ^ ((long) z) * 19349663L ^ startMs);
            this.scratch = new ArrayList<>(this.seeds.size());
            for (int i = 0; i < this.seeds.size(); i++) this.scratch.add(new RenderPuff());
        }

        private static List<PuffSeed> buildSeeds(long seed) {
            Random rng = new Random(seed);
            List<PuffSeed> list = new ArrayList<>(380);
            // 24 incandescent fireball puffs
            for (int i = 0; i < 24; i++) {
                list.add(new PuffSeed(PuffSeed.ROLE_FIREBALL,
                        rng.nextFloat() * 6.283185f,
                        rng.nextFloat() * 3.14159f - 1.57079f,
                        0.65f + rng.nextFloat() * 0.55f,
                        0.28f + rng.nextFloat() * 0.62f,
                        0.85f + rng.nextFloat() * 0.45f,
                        rng.nextFloat() * 6.283185f,
                        (rng.nextFloat() - 0.5f) * 0.8f,
                        rng.nextFloat()));
            }
            // 58 ground base-surge dusty wave puffs
            for (int i = 0; i < 58; i++) {
                float baseAng = (float) (Math.PI * 2.0 * i / 58.0) + (rng.nextFloat() - 0.5f) * 0.16f;
                list.add(new PuffSeed(PuffSeed.ROLE_SURGE,
                        baseAng,
                        rng.nextFloat(),
                        0.72f + rng.nextFloat() * 0.52f,
                        0.76f + rng.nextFloat() * 0.44f,
                        0.85f + rng.nextFloat() * 0.48f,
                        rng.nextFloat() * 6.283185f,
                        (rng.nextFloat() - 0.5f) * 0.50f,
                        rng.nextFloat()));
            }
            // 78 continuously rising suction stem puffs
            for (int i = 0; i < 78; i++) {
                list.add(new PuffSeed(PuffSeed.ROLE_STEM,
                        rng.nextFloat() * 6.283185f,
                        (float) i / 78.0f + rng.nextFloat() * 0.012f,
                        0.12f + rng.nextFloat() * 0.05f,
                        0.18f + rng.nextFloat() * 0.72f,
                        0.88f + rng.nextFloat() * 0.48f,
                        rng.nextFloat() * 6.283185f,
                        (rng.nextFloat() - 0.5f) * 0.40f,
                        rng.nextFloat()));
            }
            // 150 tightly-packed toroidal vortex mushroom cap puffs (dense outer boiling skin)
            for (int i = 0; i < 150; i++) {
                float az = (float) (Math.PI * 2.0 * (i % 30) / 30.0) + (rng.nextFloat() - 0.5f) * 0.18f;
                float pol = (float) (Math.PI * 2.0 * i / 150.0) + (rng.nextFloat() - 0.5f) * 0.25f;
                list.add(new PuffSeed(PuffSeed.ROLE_CAP,
                        az,
                        pol,
                        0.28f + rng.nextFloat() * 0.18f,
                        0.72f + rng.nextFloat() * 0.32f,
                        0.92f + rng.nextFloat() * 0.42f,
                        rng.nextFloat() * 6.283185f,
                        (rng.nextFloat() - 0.5f) * 0.32f,
                        rng.nextFloat()));
            }
            // 70 solid central boiling crown & dome interior puffs (eliminates any hollow center or gaps!)
            for (int i = 0; i < 70; i++) {
                float az = rng.nextFloat() * 6.283185f;
                float elev = 0.05f + rng.nextFloat() * 0.95f; // 0 = inner underside, 1 = apex crown
                list.add(new PuffSeed(PuffSeed.ROLE_CROWN,
                        az,
                        elev,
                        0.18f + rng.nextFloat() * 0.22f,
                        (float) Math.sqrt(rng.nextFloat()) * 0.95f, // uniform disk distribution from center 0..0.95
                        0.95f + rng.nextFloat() * 0.42f,
                        rng.nextFloat() * 6.283185f,
                        (rng.nextFloat() - 0.5f) * 0.28f,
                        rng.nextFloat()));
            }
            return list;
        }
    }

    private KuangbiaoClientRenderer() {}

    public static void updateState(List<NetworkHandler.CradleSyncEntry> cradles,
                                   List<Integer> loadedQ5s,
                                   List<NetworkHandler.FlyingBombSyncEntry> bombs) {
        CRADLES.clear();
        if (cradles != null) CRADLES.addAll(cradles);
        LOADED_Q5_IDS.clear();
        if (loadedQ5s != null) LOADED_Q5_IDS.addAll(loadedQ5s);
        FLYING_BOMBS.clear();
        if (bombs != null) FLYING_BOMBS.addAll(bombs);
    }

    public static boolean isQ5Loaded(int entityId) {
        return LOADED_Q5_IDS.contains(entityId);
    }

    /** Renders Kuangbiao-1 directly inside Q-5's own rotated PoseStack (0 clipping during any maneuver). */
    public static void renderBellyBombInVehicleSpace(PoseStack ps, MultiBufferSource buffers) {
        ps.m_85836_();
        // Semi-recessed centerline belly position on DragonRise Q-5, nose pointing forward (-Z in Bedrock space)
        ps.m_85837_(0.0, 0.84, 0.35);
        ps.m_252781_(Axis.f_252436_.m_252977_(180.0f));
        renderKuangbiaoBomb(ps, buffers, 0.96f);
        ps.m_85849_();
    }

    public static void triggerDetonation(double x, double burstY, double groundY, double z) {
        lastFlashMs = System.currentTimeMillis();
        lastFlashX = x;
        lastFlashY = burstY;
        lastFlashZ = z;
        synchronized (CLOUDS) {
            CLOUDS.add(new MushroomCloud(x, burstY, groundY, z));
        }
        // Spawn lightweight ground-zero smoke & ember particles to blend the 3D cloud into MC terrain
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ != null) {
            for (int i = 0; i < 42; i++) {
                double ang = Math.PI * 2.0 * i / 42.0 + (i % 3) * 0.11;
                double r = 3.0 + (i % 7) * 2.4;
                double vx = Math.cos(ang) * (0.35 + (i % 5) * 0.12);
                double vz = Math.sin(ang) * (0.35 + (i % 5) * 0.12);
                mc.f_91073_.m_7106_(ParticleTypes.f_123747_, x + Math.cos(ang) * r, groundY + 0.8, z + Math.sin(ang) * r,
                        vx, 0.25 + (i % 4) * 0.12, vz);
                if (i % 2 == 0) {
                    mc.f_91073_.m_7106_(ParticleTypes.f_123744_, x + Math.cos(ang) * (r * 0.5), groundY + 1.2, z + Math.sin(ang) * (r * 0.5),
                            vx * 1.4, 0.45 + (i % 3) * 0.18, vz * 1.4);
                }
            }
        }
    }

    public static void onRenderGuiOverlay(RenderGuiOverlayEvent.Post event) {
        // Render only once per frame (HOTBAR layer) instead of stacking across every HUD layer
        if (!VanillaGuiOverlay.HOTBAR.id().equals(event.getOverlay().id())) return;
        long elapsed = System.currentTimeMillis() - lastFlashMs;
        if (elapsed < 0 || elapsed > 900L) return;

        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91074_ == null || mc.f_91063_ == null) return;

        Camera cam = mc.f_91063_.m_109153_();
        Vec3 camPos = cam.m_90583_();
        Vec3 toBlast = new Vec3(lastFlashX - camPos.f_82479_, lastFlashY - camPos.f_82480_, lastFlashZ - camPos.f_82481_);
        double dist = toBlast.m_82553_();
        // Beyond 220 blocks, no screen flash at all
        if (dist > 220.0) return;

        float distLinear = Mth.m_14036_((float) (1.0 - (dist - 25.0) / 195.0), 0.0f, 1.0f);
        float distFactor = distLinear * distLinear;

        // Attenuate strongly when facing away from the detonation
        float viewFactor = 1.0f;
        if (dist > 4.0) {
            Vec3 look = mc.f_91074_.m_20154_().m_82541_();
            double dot = look.m_82526_(toBlast.m_82541_());
            viewFactor = 0.15f + 0.85f * Mth.m_14036_((float) ((dot + 0.2) / 1.2), 0.0f, 1.0f);
        }

        float t = elapsed / 900.0f;
        float timeCurve = (t < 0.09f) ? (t / 0.09f) : (float) Math.pow(1.0f - (t - 0.09f) / 0.91f, 1.8);
        // Cap peak opacity at 0.48 so the player can always see the fireball & mushroom cloud
        float alpha = Mth.m_14036_(timeCurve * distFactor * viewFactor * 0.48f, 0.0f, 0.48f);
        if (alpha <= 0.01f) return;

        int a = (int) (alpha * 255) & 0xFF;
        int color = (a << 24) | 0xFFF5E0;
        GuiGraphics gg = event.getGuiGraphics();
        gg.m_280509_(0, 0, event.getWindow().m_85445_(), event.getWindow().m_85446_(), color);
    }

    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.m_91087_();
        if (mc.f_91073_ == null) return;
        if (CRADLES.isEmpty() && LOADED_Q5_IDS.isEmpty() && FLYING_BOMBS.isEmpty() && CLOUDS.isEmpty()) return;

        Camera camera = event.getCamera();
        Vec3 camPos = camera.m_90583_();
        float pt = event.getPartialTick();
        PoseStack ps = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.m_91269_().m_110104_();

        // 1. Render maintenance cradles
        for (NetworkHandler.CradleSyncEntry c : CRADLES) {
            ps.m_85836_();
            ps.m_85837_(c.x() - camPos.f_82479_, c.y() - camPos.f_82480_, c.z() - camPos.f_82481_);
            ps.m_252781_(Axis.f_252436_.m_252977_(-c.yaw()));
            renderCradle(ps, buffers, c.loaded());
            ps.m_85849_();
        }

        // 2. Belly-mounted Kuangbiao-1 is now rendered inside GeoVehicleRenderer.renderCustomPart (0 clipping!)

        // 3. Render active flying / parachute-retarded Kuangbiao-1 bombs
        for (NetworkHandler.FlyingBombSyncEntry b : FLYING_BOMBS) {
            ps.m_85836_();
            ps.m_85837_(b.x() - camPos.f_82479_, b.y() - camPos.f_82480_, b.z() - camPos.f_82481_);
            ps.m_85836_();
            ps.m_252781_(Axis.f_252436_.m_252977_(-b.yaw()));
            ps.m_252781_(Axis.f_252529_.m_252977_(b.pitch()));
            renderKuangbiaoBomb(ps, buffers, 1.15f);
            ps.m_85849_();
            if (b.chuteDeployed() && b.chuteOpen() > 0.02f) {
                renderRetardationChute(ps, buffers, b.chuteOpen());
            }
            ps.m_85849_();
        }

        buffers.m_109912_(SOLID_TYPE);

        // 4. Render ground-anchored cinematic volumetric mushroom clouds
        long now = System.currentTimeMillis();
        Quaternionf camRot = camera.m_253121_();
        Vector3f camRight = new Vector3f(1.0f, 0.0f, 0.0f).rotate(camRot);
        Vector3f camUp = new Vector3f(0.0f, 1.0f, 0.0f).rotate(camRot);

        synchronized (CLOUDS) {
            Iterator<MushroomCloud> it = CLOUDS.iterator();
            while (it.hasNext()) {
                MushroomCloud cloud = it.next();
                float sec = (now - cloud.startMs) / 1000.0f;
                if (sec > 24.0f) {
                    it.remove();
                    continue;
                }
                float burstH = Mth.m_14036_((float) (cloud.burstY - cloud.groundY), 2.0f, 36.0f);
                float relCamX = (float) (camPos.f_82479_ - cloud.x);
                float relCamY = (float) (camPos.f_82480_ - cloud.groundY);
                float relCamZ = (float) (camPos.f_82481_ - cloud.z);
                ps.m_85836_();
                ps.m_85837_(cloud.x - camPos.f_82479_, cloud.groundY - camPos.f_82480_, cloud.z - camPos.f_82481_);
                renderMushroomCloud(ps, buffers, cloud, sec, burstH, relCamX, relCamY, relCamZ, camRight, camUp);
                ps.m_85849_();
            }
        }
        buffers.m_109912_(TRANSLUCENT_TYPE);
        buffers.m_109912_(RING_TYPE);
        buffers.m_109912_(PUFF_TYPE);
    }

    /** Yellow-black hazard wheeled dolly + dual hydraulic arms + status lamp + resting Kuangbiao-1 */
    private static void renderCradle(PoseStack ps, MultiBufferSource.BufferSource buffers, boolean loaded) {
        VertexConsumer vc = buffers.m_6299_(SOLID_TYPE);
        PoseStack.Pose pose = ps.m_85850_();
        // Wheels (4 dark rubber blocks)
        drawBox(vc, pose, -0.78f, 0.0f, -1.35f, -0.56f, 0.28f, -1.00f, 38, 40, 44, 255);
        drawBox(vc, pose,  0.56f, 0.0f, -1.35f,  0.78f, 0.28f, -1.00f, 38, 40, 44, 255);
        drawBox(vc, pose, -0.78f, 0.0f,  1.00f, -0.56f, 0.28f,  1.35f, 38, 40, 44, 255);
        drawBox(vc, pose,  0.56f, 0.0f,  1.00f,  0.78f, 0.28f,  1.35f, 38, 40, 44, 255);

        // Main steel frame (military dark slate + hazard yellow side rails)
        drawBox(vc, pose, -0.68f, 0.24f, -1.65f, 0.68f, 0.42f, 1.65f, 68, 76, 84, 255);
        drawBox(vc, pose, -0.72f, 0.28f, -1.50f, -0.66f, 0.44f, 1.50f, 232, 184, 32, 255);
        drawBox(vc, pose,  0.66f, 0.28f, -1.50f,  0.72f, 0.44f, 1.50f, 232, 184, 32, 255);

        // Dual hydraulic cradle support arms (front & rear)
        drawBox(vc, pose, -0.45f, 0.42f, -0.95f, -0.25f, 0.92f, -0.75f, 198, 152, 28, 255);
        drawBox(vc, pose,  0.25f, 0.42f, -0.95f,  0.45f, 0.92f, -0.75f, 198, 152, 28, 255);
        drawBox(vc, pose, -0.45f, 0.42f,  0.75f, -0.25f, 0.92f,  0.95f, 198, 152, 28, 255);
        drawBox(vc, pose,  0.25f, 0.42f,  0.75f,  0.45f, 0.92f,  0.95f, 198, 152, 28, 255);

        // Control console + status beacon (Red/Amber = Bomb on Cradle, Green = Mounted/Ready)
        drawBox(vc, pose, -0.62f, 0.42f, 1.45f, -0.32f, 1.25f, 1.68f, 52, 58, 66, 255);
        if (loaded) {
            drawBox(vc, pose, -0.54f, 1.25f, 1.50f, -0.40f, 1.42f, 1.64f, 245, 65, 55, 255);
            ps.m_85836_();
            ps.m_85837_(0.0, 1.02, 0.0);
            renderKuangbiaoBomb(ps, buffers, 1.0f);
            ps.m_85849_();
        } else {
            drawBox(vc, pose, -0.54f, 1.25f, 1.50f, -0.40f, 1.42f, 1.64f, 55, 225, 110, 255);
        }
    }

    /** Sleek 1972 "Kuangbiao-1" white-and-red spindle H-bomb with cruciform tail fins */
    private static void renderKuangbiaoBomb(PoseStack ps, MultiBufferSource buffers, float s) {
        VertexConsumer vc = buffers.m_6299_(SOLID_TYPE);
        ps.m_85836_();
        ps.m_85841_(s, s, s);
        PoseStack.Pose pose = ps.m_85850_();
        // Nose cone (dark metallic tip -> tapered white ogive)
        drawCylinderZ(vc, pose, 1.85f, 2.20f, 0.14f, 0.03f, 10, 58, 64, 72, 255);
        drawCylinderZ(vc, pose, 1.10f, 1.85f, 0.30f, 0.14f, 10, 238, 240, 242, 255);
        // Forward red warning band
        drawCylinderZ(vc, pose, 0.82f, 1.10f, 0.31f, 0.30f, 10, 215, 42, 38, 255);
        // Main white thermonuclear casing
        drawCylinderZ(vc, pose, -0.85f, 0.82f, 0.31f, 0.31f, 10, 240, 242, 244, 255);
        // Rear red identification band
        drawCylinderZ(vc, pose, -1.12f, -0.85f, 0.27f, 0.31f, 10, 215, 42, 38, 255);
        // Tapered tailcone
        drawCylinderZ(vc, pose, -1.95f, -1.12f, 0.12f, 0.27f, 10, 225, 228, 232, 255);
        // Cruciform stabilizing tail fins + ring shroud
        drawBox(vc, pose, -0.58f, -0.025f, -1.92f, 0.58f, 0.025f, -1.25f, 210, 45, 40, 255);
        drawBox(vc, pose, -0.025f, -0.58f, -1.92f, 0.025f, 0.58f, -1.25f, 210, 45, 40, 255);
        ps.m_85849_();
    }

    /** White-orange retardation drogue parachute deployed at toss apex */
    private static void renderRetardationChute(PoseStack ps, MultiBufferSource.BufferSource buffers, float open) {
        VertexConsumer vc = buffers.m_6299_(SOLID_TYPE);
        PoseStack.Pose pose = ps.m_85850_();
        float radius = 2.6f * open;
        float baseY = 3.2f;
        float topY = baseY + 1.55f * open;
        int segs = 12;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            boolean orange = (i % 2 == 0);
            int r = orange ? 235 : 242;
            int g = orange ? 98 : 242;
            int b = orange ? 34 : 240;
            quad(vc, pose,
                    c0 * radius, baseY, s0 * radius,
                    c1 * radius, baseY, s1 * radius,
                    c1 * radius * 0.25f, topY, s1 * radius * 0.25f,
                    c0 * radius * 0.25f, topY, s0 * radius * 0.25f,
                    r, g, b, 255);
            // Shroud cord
            quad(vc, pose,
                    -0.02f, 0.4f, -0.02f,
                    0.02f, 0.4f, 0.02f,
                    c0 * radius + 0.02f, baseY, s0 * radius + 0.02f,
                    c0 * radius - 0.02f, baseY, s0 * radius - 0.02f,
                    220, 220, 215, 255);
        }
    }

    /**
     * Cinematic volumetric billboard + toroidal vortex nuclear detonation:
     * - 284 depth-sorted, rotating 128x128 fBM-textured cloud puffs (zero hard polygon edges!)
     * - Real toroidal vortex circulation in mushroom cap + continuous upward suction in stem
     * - Feathered mist-textured Mach shockwave ring + dual Wilson condensation collars
     * - Dynamic internal fireball illumination + sunlit ivory cauliflower top + ground thermal glow
     */
    private static void renderMushroomCloud(PoseStack ps, MultiBufferSource.BufferSource buffers,
                                            MushroomCloud cloud, float sec, float burstH,
                                            float relCamX, float relCamY, float relCamZ,
                                            Vector3f camRight, Vector3f camUp) {
        PoseStack.Pose pose = ps.m_85850_();

        float fade = sec > 16.0f ? Mth.m_14036_(1.0f - (sec - 16.0f) / 8.0f, 0.0f, 1.0f) : 1.0f;
        float rise = Mth.m_14036_(sec / 11.5f, 0.0f, 1.0f);
        float riseEase = (float) Math.pow(rise, 0.58);
        float heat = Mth.m_14036_(1.0f - (sec - 0.8f) / 9.5f, 0.0f, 1.0f);
        heat = heat * heat;
        float anvil = Mth.m_14036_((sec - 7.5f) / 12.0f, 0.0f, 1.0f);
        float windDriftX = Math.max(0.0f, sec - 8.0f) * 0.45f;

        float capCenterY = burstH + 84.0f * riseEase;
        // Tighter, plump closed torus (majorR ≈ minorR) so the mushroom cap is a unified dense dome with zero center hole
        float capMajorR = (6.5f + 16.5f * (float) Math.pow(Math.min(1.0f, sec / 9.0f), 0.55)) * (1.0f + 0.14f * anvil);
        float capMinorR = (6.8f + 15.0f * (float) Math.pow(Math.min(1.0f, sec / 8.0f), 0.58)) * (1.0f - 0.08f * anvil);
        float stemTopY = Math.max(4.0f, capCenterY - capMinorR * 0.15f);

        // --- A. Translucent smooth geometric accents (pressure dome + ground thermal scorch glow) ---
        VertexConsumer vcPlain = buffers.m_6299_(TRANSLUCENT_TYPE);
        if (sec < 1.45f) {
            float dt = sec / 1.45f;
            float domeR = 5.5f + 82.0f * (float) Math.pow(dt, 0.66);
            int domeA = (int) ((1.0f - dt) * (1.0f - dt) * 92);
            if (domeA > 4) {
                drawCloudPuff(vcPlain, pose, 0.0f, burstH, 0.0f, domeR, domeR * 0.90f, 16, 10,
                        250, 253, 255, 224, 234, 252, domeA);
            }
        }
        if (sec < 6.0f) {
            float gt = sec / 6.0f;
            float gR = 9.0f + 22.0f * (float) Math.sqrt(gt);
            int gA = (int) ((1.0f - gt) * (1.0f - gt) * 165);
            if (gA > 4) {
                drawGroundGlowDisc(vcPlain, pose, 0.16f, gR, 20, 255, 160, 52, gA);
            }
        }

        // --- B. Feathered mist-textured rings (Mach shockwave + dual Wilson condensation collars) ---
        VertexConsumer vcRing = buffers.m_6299_(RING_TYPE);
        if (sec < 4.4f) {
            float st = sec / 4.4f;
            float ringR = 4.5f + 135.0f * (float) Math.pow(st, 0.78);
            float ringW = 6.0f + 15.0f * st;
            float archH = 1.8f + 6.5f * (1.0f - st * 0.45f);
            int ringA = (int) ((1.0f - st) * (1.0f - st * 0.35f) * 215);
            drawTexturedShockwave(vcRing, pose, ringR, ringR + ringW, archH, 36, 248, 250, 255, ringA);
        }
        if (sec > 1.0f && sec < 12.5f) {
            float wt = (sec - 1.0f) / 11.5f;
            float wFade = (wt < 0.16f ? wt / 0.16f : 1.0f - (wt - 0.16f) / 0.84f) * fade;
            int wA = (int) (Mth.m_14036_(wFade, 0.0f, 1.0f) * 185);
            if (wA > 6) {
                float s1Y = capCenterY * 0.56f;
                float s1R = 14.0f + 18.0f * (float) Math.sqrt(wt);
                drawTexturedCollar(vcRing, pose, windDriftX * 0.5f, s1Y, s1R * 0.52f, s1R, 2.6f, 28, 246, 249, 255, wA);
                float s2Y = capCenterY - capMinorR * 0.78f;
                float s2R = capMajorR * 1.18f;
                drawTexturedCollar(vcRing, pose, windDriftX * 0.85f, s2Y, s2R * 0.60f, s2R, 2.2f, 28, 242, 246, 252, (int) (wA * 0.80f));
            }
        }

        // --- C. Populate & depth-sort all 284 volumetric fBM billboard puffs ---
        int activeCount = 0;
        List<PuffSeed> seeds = cloud.seeds;
        List<RenderPuff> scratch = cloud.scratch;

        for (int i = 0; i < seeds.size(); i++) {
            PuffSeed s = seeds.get(i);
            RenderPuff p = scratch.get(activeCount);
            boolean visible = false;

            if (s.role == PuffSeed.ROLE_FIREBALL) {
                if (sec < 6.2f) {
                    float ft = sec / 6.2f;
                    float expand = (float) Math.pow(Math.min(1.0f, sec / 1.4f), 0.52) * (1.0f + 0.35f * ft);
                    float rad = (5.0f + 15.5f * expand) * s.radialScale;
                    float cosLat = (float) Math.cos(s.phase);
                    float sinLat = (float) Math.sin(s.phase);
                    float swirl = s.azimuth + sec * 0.25f * s.speed;
                    float fbCenterY = Mth.m_14179_(Math.min(1.0f, ft * 1.2f), burstH, capCenterY);
                    p.x = (float) Math.cos(swirl) * cosLat * rad;
                    p.y = fbCenterY + sinLat * rad * 0.85f;
                    p.z = (float) Math.sin(swirl) * cosLat * rad;
                    p.size = (6.5f + 10.5f * expand) * s.sizeScale;
                    p.spin = s.spinInit + sec * s.spinRate;

                    float coreHot = Mth.m_14036_(1.0f - ft * 1.45f, 0.0f, 1.0f);
                    p.r = 255;
                    p.g = (int) Mth.m_14179_(coreHot, 118 + s.tint * 55, 246);
                    p.b = (int) Mth.m_14179_(coreHot, 32 + s.tint * 30, 205);
                    float alphaF = (1.0f - ft) * (1.0f - ft * 0.25f) * fade;
                    p.a = (int) Mth.m_14036_(alphaF * 225.0f, 0.0f, 235.0f);
                    visible = p.a > 5;
                }
            } else if (s.role == PuffSeed.ROLE_SURGE) {
                if (sec > 0.18f) {
                    float ts = sec - 0.18f;
                    // Real aerodynamic drag expansion along ground (fast burst -> slow rolling dust collar)
                    float dist = (5.5f + 32.0f * (1.0f - (float) Math.exp(-ts * 0.36 * s.speed))) * s.radialScale;
                    float waveH = (float) Math.sin(s.phase * 6.28f + ts * 0.65f) * 1.6f;
                    p.size = (5.5f + 8.5f * (float) Math.pow(Math.min(1.0f, ts / 6.0f), 0.55)) * s.sizeScale;
                    p.x = (float) Math.cos(s.azimuth) * dist;
                    p.z = (float) Math.sin(s.azimuth) * dist;
                    p.y = Math.max(p.size * 0.28f, p.size * 0.42f + waveH);
                    p.spin = s.spinInit + ts * s.spinRate;

                    // Warm dusty tan/grey with inner ground-zero firelight
                    float innerGlow = heat * Mth.m_14036_(1.0f - dist / 28.0f, 0.0f, 1.0f);
                    float sun = 0.80f + 0.22f * (float) (Math.cos(s.azimuth) * 0.6 + Math.sin(s.azimuth) * 0.4);
                    int baseR = (int) ((156 + s.tint * 34) * sun);
                    int baseG = (int) ((144 + s.tint * 30) * sun);
                    int baseB = (int) ((130 + s.tint * 26) * sun);
                    p.r = Mth.m_14045_((int) Mth.m_14179_(innerGlow, baseR, 250), 0, 255);
                    p.g = Mth.m_14045_((int) Mth.m_14179_(innerGlow, baseG, 152), 0, 255);
                    p.b = Mth.m_14045_((int) Mth.m_14179_(innerGlow, baseB, 78), 0, 255);
                    float appear = Mth.m_14036_(ts / 0.65f, 0.0f, 1.0f);
                    p.a = (int) (appear * fade * (165.0f + s.tint * 45.0f));
                    visible = p.a > 5;
                }
            } else if (s.role == PuffSeed.ROLE_STEM) {
                if (sec > 0.30f) {
                    float ts = sec - 0.30f;
                    float stemGrow = Mth.m_14036_(ts / 1.5f, 0.0f, 1.0f);
                    // Continuous upward suction flow (modulo 1.0) so dust visibly rushes up the column!
                    float hFrac = (s.phase + ts * s.speed) % 1.0f;
                    float py = hFrac * stemTopY * stemGrow;
                    float colR = stemProfileRadius(hFrac, riseEase) * (0.30f + 0.70f * s.radialScale);
                    float twistAz = s.azimuth + hFrac * 1.4f + ts * 0.09f;
                    p.x = (float) Math.cos(twistAz) * colR + windDriftX * hFrac * 0.7f;
                    p.y = py;
                    p.z = (float) Math.sin(twistAz) * colR;
                    p.size = (6.5f + 7.2f * (1.0f - Math.abs(hFrac - 0.5f)) + 3.8f * riseEase) * s.sizeScale;
                    p.spin = s.spinInit + ts * s.spinRate;

                    // Hot core glows orange-amber inside; outer dust is sunlit charcoal/tan
                    float coreFactor = (1.0f - s.radialScale) * heat * (0.35f + 0.65f * hFrac);
                    float sun = 0.78f + 0.24f * (float) (Math.cos(twistAz) * 0.6 + Math.sin(twistAz) * 0.4);
                    int baseR = (int) ((134 + hFrac * 42 + s.tint * 28) * sun);
                    int baseG = (int) ((124 + hFrac * 38 + s.tint * 24) * sun);
                    int baseB = (int) ((116 + hFrac * 34 + s.tint * 22) * sun);
                    p.r = Mth.m_14045_((int) Mth.m_14179_(coreFactor, baseR, 255), 0, 255);
                    p.g = Mth.m_14045_((int) Mth.m_14179_(coreFactor, baseG, 146), 0, 255);
                    p.b = Mth.m_14045_((int) Mth.m_14179_(coreFactor, baseB, 64), 0, 255);
                    // Smoothly fade in at ground root and blend into cap throat
                    float endFade = Mth.m_14036_(hFrac * 5.0f, 0.0f, 1.0f) * Mth.m_14036_((1.0f - hFrac) * 4.0f, 0.0f, 1.0f);
                    p.a = (int) (stemGrow * endFade * fade * (175.0f + s.tint * 40.0f));
                    visible = p.a > 5;
                }
            } else if (s.role == PuffSeed.ROLE_CAP) {
                if (sec > 0.25f) {
                    float ts = sec - 0.25f;
                    float capGrow = Mth.m_14036_(ts / 1.35f, 0.0f, 1.0f);
                    // TRUE 3D TOROIDAL VORTEX: poloidal angle rolls up inside -> over top -> down outer rim -> under!
                    float pol = s.phase - ts * s.speed * (0.85f - 0.35f * anvil);
                    float cosP = (float) Math.cos(pol);
                    float sinP = (float) Math.sin(pol);
                    float minorR = capMinorR * s.radialScale;
                    // Radial distance from stem axis (always >= 0 so center fills solidly too)
                    float rAxis = Math.max(1.5f, capMajorR + cosP * minorR);
                    float az = s.azimuth + (float) Math.sin(pol) * 0.08f;

                    p.x = (float) Math.cos(az) * rAxis + windDriftX;
                    p.z = (float) Math.sin(az) * rAxis;
                    // Smooth domed profile so outer torus merges into central cauliflower crown
                    float domeLift = (1.0f - Mth.m_14036_(rAxis / (capMajorR + capMinorR), 0.0f, 1.0f)) * capMinorR * 0.38f;
                    p.y = capCenterY + sinP * minorR * 0.78f + domeLift;
                    p.size = (9.5f + 13.5f * (float) Math.pow(Math.min(1.0f, ts / 7.0f), 0.55)) * s.sizeScale * (0.90f + 0.22f * Math.max(0.0f, sinP));
                    p.spin = s.spinInit + ts * s.spinRate;

                    float topLight = Mth.m_14036_((sinP + 1.0f) * 0.5f, 0.0f, 1.0f);
                    float sunSide = 0.84f + 0.20f * (float) (Math.cos(az) * 0.6 + Math.sin(az) * 0.4);
                    float fireGlow = heat * Mth.m_14036_((0.35f - sinP * 0.65f) * (1.15f - cosP * 0.45f), 0.0f, 1.0f);

                    int coolR = Mth.m_14045_((int) (Mth.m_14179_(topLight, 114, 248) * sunSide + (s.tint - 0.5f) * 14), 0, 255);
                    int coolG = Mth.m_14045_((int) (Mth.m_14179_(topLight, 106, 242) * sunSide + (s.tint - 0.5f) * 12), 0, 255);
                    int coolB = Mth.m_14045_((int) (Mth.m_14179_(topLight, 102, 234) * sunSide + (s.tint - 0.5f) * 10), 0, 255);

                    p.r = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolR, 255), 0, 255);
                    p.g = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolG, 156 + s.tint * 52), 0, 255);
                    p.b = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolB, 56 + s.tint * 30), 0, 255);
                    p.a = (int) (capGrow * fade * (212.0f + s.tint * 36.0f));
                    visible = p.a > 5;
                }
            } else if (s.role == PuffSeed.ROLE_CROWN) {
                if (sec > 0.22f) {
                    float ts = sec - 0.22f;
                    float capGrow = Mth.m_14036_(ts / 1.30f, 0.0f, 1.0f);
                    // Dense boiling dome filling r = 0..capMajorR*1.05 so the top of the mushroom cloud is 100% cohesive & full
                    float rDisk = capMajorR * 1.05f * s.radialScale;
                    float az = s.azimuth + ts * 0.06f;
                    // Parabolic cauliflower dome profile: highest in center, curving cleanly down to outer shoulder
                    float normR = Mth.m_14036_(s.radialScale, 0.0f, 1.0f);
                    float domeTop = (1.0f - normR * normR * 0.65f) * capMinorR * 1.15f;
                    float boil = (float) Math.sin(s.phase * 6.28f + ts * s.speed * 2.2f) * 2.0f;
                    float yOff = Mth.m_14179_(s.phase, -capMinorR * 0.18f, domeTop) + boil;

                    p.x = (float) Math.cos(az) * rDisk + windDriftX;
                    p.z = (float) Math.sin(az) * rDisk;
                    p.y = capCenterY + yOff;
                    p.size = (10.5f + 14.0f * (float) Math.pow(Math.min(1.0f, ts / 7.0f), 0.55)) * s.sizeScale;
                    p.spin = s.spinInit + ts * s.spinRate;

                    float topLight = Mth.m_14036_(s.phase * 0.85f + 0.15f, 0.0f, 1.0f);
                    float sunSide = 0.86f + 0.18f * (float) (Math.cos(az) * 0.6 + Math.sin(az) * 0.4);
                    // Lower inner core glows fiercely orange-gold from the rising fireball
                    float fireGlow = heat * Mth.m_14036_(1.1f - s.phase * 1.35f, 0.0f, 1.0f);

                    int coolR = Mth.m_14045_((int) (Mth.m_14179_(topLight, 138, 252) * sunSide), 0, 255);
                    int coolG = Mth.m_14045_((int) (Mth.m_14179_(topLight, 130, 247) * sunSide), 0, 255);
                    int coolB = Mth.m_14045_((int) (Mth.m_14179_(topLight, 124, 240) * sunSide), 0, 255);

                    p.r = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolR, 255), 0, 255);
                    p.g = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolG, 185 + s.tint * 48), 0, 255);
                    p.b = Mth.m_14045_((int) Mth.m_14179_(fireGlow, coolB, 78 + s.tint * 35), 0, 255);
                    p.a = (int) (capGrow * fade * (222.0f + s.tint * 30.0f));
                    visible = p.a > 5;
                }
            }

            if (visible) {
                float dx = p.x - relCamX;
                float dy = p.y - relCamY;
                float dz = p.z - relCamZ;
                p.distSq = dx * dx + dy * dy + dz * dz;
                activeCount++;
            }
        }

        // Strict back-to-front depth sort for silky-smooth volumetric blending
        List<RenderPuff> active = scratch.subList(0, activeCount);
        active.sort(Comparator.comparingDouble((RenderPuff a) -> -a.distSq));

        VertexConsumer vcPuff = buffers.m_6299_(PUFF_TYPE);
        for (int i = 0; i < activeCount; i++) {
            RenderPuff p = active.get(i);
            drawBillboardPuff(vcPuff, pose, p.x, p.y, p.z, p.size, p.spin, camRight, camUp, p.r, p.g, p.b, p.a);
        }
    }

    /** Emits a single camera-facing, screen-space-rotated soft cloud sprite quad */
    private static void drawBillboardPuff(VertexConsumer vc, PoseStack.Pose pose,
                                          float cx, float cy, float cz, float halfSize, float spin,
                                          Vector3f camRight, Vector3f camUp,
                                          int r, int g, int b, int a) {
        float cos = (float) Math.cos(spin);
        float sin = (float) Math.sin(spin);
        float rx = (camRight.x * cos + camUp.x * sin) * halfSize;
        float ry = (camRight.y * cos + camUp.y * sin) * halfSize;
        float rz = (camRight.z * cos + camUp.z * sin) * halfSize;
        float ux = (-camRight.x * sin + camUp.x * cos) * halfSize;
        float uy = (-camRight.y * sin + camUp.y * cos) * halfSize;
        float uz = (-camRight.z * sin + camUp.z * cos) * halfSize;

        Vector3f n = new Vector3f(0.0f, 1.0f, 0.0f);
        vtx(vc, pose, cx - rx - ux, cy - ry - uy, cz - rz - uz, 0.0f, 1.0f, r, g, b, a, n);
        vtx(vc, pose, cx + rx - ux, cy + ry - uy, cz + rz - uz, 1.0f, 1.0f, r, g, b, a, n);
        vtx(vc, pose, cx + rx + ux, cy + ry + uy, cz + rz + uz, 1.0f, 0.0f, r, g, b, a, n);
        vtx(vc, pose, cx - rx + ux, cy - ry + uy, cz - rz + uz, 0.0f, 0.0f, r, g, b, a, n);
    }

    /** Feathered mist-textured 3D ground Mach shockwave arch */
    private static void drawTexturedShockwave(VertexConsumer vc, PoseStack.Pose pose,
                                              float rIn, float rOut, float archH, int segs,
                                              int r, int g, int b, int a) {
        if (a <= 2) return;
        float rMid = (rIn + rOut) * 0.5f;
        Vector3f n = new Vector3f(0.0f, 1.0f, 0.0f);
        for (int i = 0; i < segs; i++) {
            float u0 = (float) i / segs * 4.0f;
            float u1 = (float) (i + 1) / segs * 4.0f;
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Rising inner face (v: 0 -> 0.5)
            vtx(vc, pose, c0 * rIn, 0.35f, s0 * rIn, u0, 0.0f, r, g, b, a, n);
            vtx(vc, pose, c1 * rIn, 0.35f, s1 * rIn, u1, 0.0f, r, g, b, a, n);
            vtx(vc, pose, c1 * rMid, archH, s1 * rMid, u1, 0.5f, r, g, b, a, n);
            vtx(vc, pose, c0 * rMid, archH, s0 * rMid, u0, 0.5f, r, g, b, a, n);
            // Falling outer face (v: 0.5 -> 1.0)
            vtx(vc, pose, c0 * rMid, archH, s0 * rMid, u0, 0.5f, r, g, b, a, n);
            vtx(vc, pose, c1 * rMid, archH, s1 * rMid, u1, 0.5f, r, g, b, a, n);
            vtx(vc, pose, c1 * rOut, 0.35f, s1 * rOut, u1, 1.0f, r, g, b, a, n);
            vtx(vc, pose, c0 * rOut, 0.35f, s0 * rOut, u0, 1.0f, r, g, b, a, n);
        }
    }

    /** Feathered mist-textured Wilson condensation collar ring */
    private static void drawTexturedCollar(VertexConsumer vc, PoseStack.Pose pose, float ox, float y,
                                           float rIn, float rOut, float thickness, int segs,
                                           int r, int g, int b, int a) {
        if (a <= 2) return;
        Vector3f n = new Vector3f(0.0f, 1.0f, 0.0f);
        for (int i = 0; i < segs; i++) {
            float u0 = (float) i / segs * 3.0f;
            float u1 = (float) (i + 1) / segs * 3.0f;
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            vtx(vc, pose, ox + c0 * rIn, y + thickness, s0 * rIn, u0, 0.0f, r, g, b, a, n);
            vtx(vc, pose, ox + c1 * rIn, y + thickness, s1 * rIn, u1, 0.0f, r, g, b, a, n);
            vtx(vc, pose, ox + c1 * rOut, y, s1 * rOut, u1, 1.0f, r, g, b, a, n);
            vtx(vc, pose, ox + c0 * rOut, y, s0 * rOut, u0, 1.0f, r, g, b, a, n);
        }
    }

    /** Flared ground root -> pinched mid-waist -> widened cap throat */
    private static float stemProfileRadius(float hFrac, float riseEase) {
        float scale = 0.72f + 0.45f * riseEase;
        float rootFlare = 9.5f * (float) Math.pow(1.0f - hFrac, 3.0);
        float throatFlare = 6.5f * (float) Math.pow(hFrac, 2.5);
        return (5.5f + rootFlare + throatFlare) * scale;
    }

    /** Volumetric 3D puff sphere with 3D directional sunlight + bottom ambient occlusion */
    private static void drawCloudPuff(VertexConsumer vc, PoseStack.Pose pose,
                                      float cx, float cy, float cz, float rx, float ry,
                                      int lonSegs, int latSegs,
                                      int topR, int topG, int topB,
                                      int botR, int botG, int botB, int alpha) {
        if (alpha <= 2) return;
        for (int lat = 0; lat < latSegs; lat++) {
            float v0 = (float) lat / latSegs;
            float v1 = (float) (lat + 1) / latSegs;
            double phi0 = -Math.PI * 0.5 + Math.PI * v0;
            double phi1 = -Math.PI * 0.5 + Math.PI * v1;
            float y0 = cy + (float) Math.sin(phi0) * ry;
            float y1 = cy + (float) Math.sin(phi1) * ry;
            float r0 = (float) Math.cos(phi0) * rx;
            float r1 = (float) Math.cos(phi1) * rx;
            float vShade = (v0 + v1) * 0.5f;

            for (int lon = 0; lon < lonSegs; lon++) {
                double a0 = Math.PI * 2.0 * lon / lonSegs;
                double a1 = Math.PI * 2.0 * (lon + 1) / lonSegs;
                double aMid = (a0 + a1) * 0.5;
                // Directional sunlight from upper-southeast (+X, +Y, +Z) for rich 3D volume
                float sunDot = (float) (Math.cos(aMid) * 0.55 + Math.sin(aMid) * 0.45) * (float) Math.cos((phi0 + phi1) * 0.5);
                float dirBoost = 0.86f + 0.20f * sunDot;
                int r = Mth.m_14045_((int) (Mth.m_14179_(vShade, botR, topR) * dirBoost), 0, 255);
                int g = Mth.m_14045_((int) (Mth.m_14179_(vShade, botG, topG) * dirBoost), 0, 255);
                int b = Mth.m_14045_((int) (Mth.m_14179_(vShade, botB, topB) * dirBoost), 0, 255);

                float b0 = 1.0f + 0.06f * (float) Math.sin(a0 * 3.0 + phi0 * 2.0);
                float b1 = 1.0f + 0.06f * (float) Math.sin(a1 * 3.0 + phi0 * 2.0);
                float b2 = 1.0f + 0.06f * (float) Math.sin(a1 * 3.0 + phi1 * 2.0);
                float b3 = 1.0f + 0.06f * (float) Math.sin(a0 * 3.0 + phi1 * 2.0);
                float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
                quad(vc, pose,
                        cx + c0 * r0 * b0, y0, cz + s0 * r0 * b0,
                        cx + c1 * r0 * b1, y0, cz + s1 * r0 * b1,
                        cx + c1 * r1 * b2, y1, cz + s1 * r1 * b2,
                        cx + c0 * r1 * b3, y1, cz + s0 * r1 * b3,
                        r, g, b, alpha);
            }
        }
    }

    /** Radiant ground-zero thermal glow disc on terrain */
    private static void drawGroundGlowDisc(VertexConsumer vc, PoseStack.Pose pose, float y,
                                           float radius, int segs, int r, int g, int b, int a) {
        if (a <= 2) return;
        float rInner = radius * 0.45f;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Hot core
            quad(vc, pose, 0, y, 0, c0 * rInner, y, s0 * rInner,
                    c1 * rInner, y, s1 * rInner, 0, y, 0, 255, 228, 138, a);
            // Warm outer halo
            quad(vc, pose, c0 * rInner, y, s0 * rInner, c1 * rInner, y, s1 * rInner,
                    c1 * radius, y, s1 * radius, c0 * radius, y, s0 * radius, r, g, b, (int) (a * 0.55f));
        }
    }

    /** Sculpted vertical stem ring with radial ripples */
    private static void drawOrganicCylinderY(VertexConsumer vc, PoseStack.Pose pose, float y0, float y1,
                                             float r0, float r1, int segs, float phase,
                                             int r, int g, int b, int a) {
        if (a <= 2) return;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float w0 = 1.0f + 0.11f * (float) Math.sin(a0 * 4.0 + phase);
            float w1 = 1.0f + 0.11f * (float) Math.sin(a1 * 4.0 + phase);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Directional shading around column circumference for depth
            float light = 0.82f + 0.18f * (c0 * 0.7f + s0 * 0.7f);
            int lr = Mth.m_14045_((int) (r * light), 0, 255);
            int lg = Mth.m_14045_((int) (g * light), 0, 255);
            int lb = Mth.m_14045_((int) (b * light), 0, 255);
            quad(vc, pose, c0 * r0 * w0, y0, s0 * r0 * w0, c1 * r0 * w1, y0, s1 * r0 * w1,
                    c1 * r1 * w1, y1, s1 * r1 * w1, c0 * r1 * w0, y1, s0 * r1 * w0, lr, lg, lb, a);
        }
    }

    /** 3D arched ground shockwave wall (instead of a flat paper ring) */
    private static void drawShockwaveArch(VertexConsumer vc, PoseStack.Pose pose,
                                          float rIn, float rOut, float archH, int segs,
                                          int r, int g, int b, int a) {
        if (a <= 2) return;
        float rMid = (rIn + rOut) * 0.5f;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Inner rising slope
            quad(vc, pose, c0 * rIn, 0.4f, s0 * rIn, c1 * rIn, 0.4f, s1 * rIn,
                    c1 * rMid, archH, s1 * rMid, c0 * rMid, archH, s0 * rMid, r, g, b, a);
            // Outer falling slope
            quad(vc, pose, c0 * rMid, archH, s0 * rMid, c1 * rMid, archH, s1 * rMid,
                    c1 * rOut, 0.4f, s1 * rOut, c0 * rOut, 0.4f, s0 * rOut, r, g, b, (int) (a * 0.72f));
        }
    }

    /** Tapered 3D Wilson condensation collar ring around the stem */
    private static void drawCondensationCollar(VertexConsumer vc, PoseStack.Pose pose, float y,
                                               float rIn, float rOut, float thickness, int segs,
                                               int r, int g, int b, int a) {
        if (a <= 2) return;
        float rMid = (rIn + rOut) * 0.5f;
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            // Upper face (bright white)
            quad(vc, pose, c0 * rIn, y + thickness, s0 * rIn, c1 * rIn, y + thickness, s1 * rIn,
                    c1 * rOut, y, s1 * rOut, c0 * rOut, y, s0 * rOut, r, g, b, a);
            // Lower face (slightly shaded)
            quad(vc, pose, c0 * rOut, y, s0 * rOut, c1 * rOut, y, s1 * rOut,
                    c1 * rMid, y - thickness * 0.7f, s1 * rMid, c0 * rMid, y - thickness * 0.7f, s0 * rMid,
                    (int) (r * 0.85f), (int) (g * 0.85f), (int) (b * 0.88f), (int) (a * 0.8f));
        }
    }

    private static void drawCylinderZ(VertexConsumer vc, PoseStack.Pose pose, float z0, float z1,
                                      float r0, float r1, int segs, int r, int g, int b, int a) {
        for (int i = 0; i < segs; i++) {
            double a0 = Math.PI * 2.0 * i / segs;
            double a1 = Math.PI * 2.0 * (i + 1) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            quad(vc, pose, c0 * r0, s0 * r0, z0, c1 * r0, s1 * r0, z0,
                    c1 * r1, s1 * r1, z1, c0 * r1, s0 * r1, z1, r, g, b, a);
        }
    }

    private static void drawBox(VertexConsumer vc, PoseStack.Pose pose,
                                float x0, float y0, float z0, float x1, float y1, float z1,
                                int r, int g, int b, int a) {
        quad(vc, pose, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, r, g, b, a); // top
        quad(vc, pose, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, r, g, b, a); // bottom
        quad(vc, pose, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, r, g, b, a); // +Z
        quad(vc, pose, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, r, g, b, a); // -Z
        quad(vc, pose, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, r, g, b, a); // +X
        quad(vc, pose, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, r, g, b, a); // -X
    }

    private static void quad(VertexConsumer vc, PoseStack.Pose pose,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float x2, float y2, float z2, float x3, float y3, float z3,
                             int r, int g, int b, int a) {
        Vector3f n = new Vector3f(x2 - x0, y2 - y0, z2 - z0)
                .cross(new Vector3f(x1 - x0, y1 - y0, z1 - z0));
        if (n.lengthSquared() < 1e-8f) n.set(0, 1, 0);
        else n.normalize();
        vtx(vc, pose, x0, y0, z0, 0, 0, r, g, b, a, n);
        vtx(vc, pose, x1, y1, z1, 1, 0, r, g, b, a, n);
        vtx(vc, pose, x2, y2, z2, 1, 1, r, g, b, a, n);
        vtx(vc, pose, x3, y3, z3, 0, 1, r, g, b, a, n);
    }

    private static void vtx(VertexConsumer vc, PoseStack.Pose pose,
                            float x, float y, float z, float u, float v,
                            int r, int g, int b, int a, Vector3f n) {
        vc.m_252986_(pose.m_252922_(), x, y, z)
                .m_6122_(r, g, b, a)
                .m_7421_(u, v)
                .m_86008_(OverlayTexture.f_118083_)
                .m_85969_(LightTexture.f_173040_)
                .m_252939_(pose.m_252943_(), n.x, n.y, n.z)
                .m_5752_();
    }
}
