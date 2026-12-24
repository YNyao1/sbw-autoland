package com.yn.sbwautoland;

import net.minecraft.util.Mth;

/**
 * 100% generic Layered Multi-Ring Phase-Locked Approach Stack (空中分组多环五边进近).
 *
 * <p>Returning aircraft are grouped into waves of {@link #RING_CAPACITY} (4) per approach ring,
 * stacked vertically by {@link #RING_ALT_STEP} (25m). Within each ring, aircraft are phase-locked
 * to evenly spaced slots (0, 1, 2, 3) moving at a uniform speed so aircraft B always trails
 * aircraft A by a guaranteed safe interval with zero overtaking, zero cut-ins, and ring-by-ring release.
 */
public final class ApproachStack {
    public static final int RING_CAPACITY = 4;
    public static final double RING_ALT_STEP = 22.0;
    public static final double RING_SPEED = 1.25; // blocks/tick (~25 m/s)

    private ApproachStack() {}

    public record RingGeometry(double straightLength, double patternWidth, double startAlong,
                               double endAlong, double perimeter, double slotSpacing) {
        /**
         * Sample a point (along, cross) on the racetrack for normalized progress u in [0, 1).
         * Segment 0: Final straight (startAlong -> endAlong, cross = 0)
         * Segment 1: Turn 1 (semi-circle at endAlong, cross 0 -> W)
         * Segment 2: Downwind straight (endAlong -> startAlong, cross = W)
         * Segment 3: Turn 2 (semi-circle at startAlong, cross W -> 0)
         */
        public double[] sample(double u) {
            double norm = u - Math.floor(u);
            double s = norm * perimeter;
            double r = patternWidth * 0.5;
            double halfArc = Math.PI * r;

            if (s < straightLength) {
                double t = s / straightLength;
                return new double[]{startAlong + t * straightLength, 0.0};
            }
            s -= straightLength;
            if (s < halfArc) {
                double ang = -Math.PI * 0.5 + (s / halfArc) * Math.PI;
                return new double[]{endAlong + r * Math.cos(ang), r + r * Math.sin(ang)};
            }
            s -= halfArc;
            if (s < straightLength) {
                double t = s / straightLength;
                return new double[]{endAlong - t * straightLength, patternWidth};
            }
            s -= straightLength;
            double ang = Math.PI * 0.5 + (s / halfArc) * Math.PI;
            return new double[]{startAlong + r * Math.cos(ang), r + r * Math.sin(ang)};
        }

        /**
         * Unit forward tangent vector (dAlong, dCross) along the racetrack at normalized progress u.
         */
        public double[] tangent(double u) {
            double eps = 1.0 / Math.max(400.0, perimeter);
            double[] p0 = sample(u);
            double[] p1 = sample(u + eps);
            double da = p1[0] - p0[0];
            double dc = p1[1] - p0[1];
            double len = Math.hypot(da, dc);
            return len > 1e-6 ? new double[]{da / len, dc / len} : new double[]{1.0, 0.0};
        }
    }

    /**
     * Builds a visible phase-locked approach ring right beside the runway with ~15-16.5s slot spacing
     * so each landing aircraft finishes rollout & vacates the 45-deg RET before the trailing jet reaches
     * the touchdown decision point (eliminates false GO_AROUNDs and delivers steady continuous landings).
     */
    public static RingGeometry buildRing(AirportConfig.Airport.Runway runway, boolean hasRet,
                                         boolean extremeMode, int ringLayer) {
        double straight = extremeMode ? 340.0 : 380.0;
        if (!hasRet) straight += 40.0;
        double width = extremeMode ? 340.0 : 420.0;
        double actualPerimeter = 2.0 * straight + Math.PI * width;
        double endAlong = -100.0 - ringLayer * 25.0;
        double startAlong = endAlong - straight;
        return new RingGeometry(straight, width, startAlong, endAlong, actualPerimeter, actualPerimeter / RING_CAPACITY);
    }

    /**
     * Computes the synchronized target progress u in [0, 1) for a slot (0..3) at worldTick.
     * Slot 0 leads; slot 1 trails by 1/4 ring; slot 2 by 2/4; slot 3 by 3/4.
     */
    public static double targetProgress(long worldTick, int slotInRing, double perimeter) {
        double base = (worldTick * RING_SPEED) / Math.max(1.0, perimeter);
        double u = base - (slotInRing % RING_CAPACITY) * (1.0 / RING_CAPACITY);
        return u - Math.floor(u);
    }

    /**
     * Shortest signed forward/backward phase error in [-0.5, 0.5].
     * Positive means target is ahead of current progress (speed up slightly);
     * negative means current aircraft is ahead of its slot (slow down slightly).
     */
    public static double phaseError(double currentU, double targetU) {
        double diff = targetU - currentU;
        while (diff > 0.5) diff -= 1.0;
        while (diff < -0.5) diff += 1.0;
        return diff;
    }

    /**
     * Smooth, discontinuity-free rabbit-chasing guidance for a phase-locked slot on the approach ring.
     * Never uses nearest-point progressAt() (which caused cross-oval jumping & spinning!).
     * Returns {aimAlong, aimCross, commandSpeed}.
     */
    public static double[] guideOnRing(RingGeometry ring, long worldTick, int slotInRing,
                                       double along, double cross) {
        double targetU = targetProgress(worldTick, slotInRing, ring.perimeter());
        double[] rabbit = ring.sample(targetU);
        double[] tan = ring.tangent(targetU);

        double da = rabbit[0] - along;
        double dc = rabbit[1] - cross;
        double distToRabbit = Math.hypot(da, dc);
        // Signed along-tangent offset: positive = rabbit is ahead (speed up), negative = we are ahead (slow down)
        double forwardGap = da * tan[0] + dc * tan[1];

        // Aim 55m ahead of the rabbit along the exact oval so aircraft smoothly glide on rails and NEVER U-turn
        double leadDist = distToRabbit > 120.0 ? 25.0 : 55.0;
        double[] aim = ring.sample(targetU + leadDist / ring.perimeter());

        double speed;
        if (distToRabbit > 120.0) {
            speed = 2.0; // Rapidly join the slot from transit
        } else {
            speed = Mth.m_14008_(RING_SPEED + forwardGap * 0.008, 0.92, 1.85);
        }
        return new double[]{aim[0], aim[1], speed};
    }

    public static double ringAltitude(AirportConfig.Airport.Runway runway, int ringLayer) {
        return ringAltitude(runway, ringLayer, 0.0);
    }

    public static double ringAltitude(AirportConfig.Airport.Runway runway, int ringLayer, double holdAltOffset) {
        return runway.holdAltitude + holdAltOffset + Math.max(0, ringLayer) * RING_ALT_STEP;
    }
}
