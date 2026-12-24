package com.yn.sbwautoland;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 100% generic single-runway 3-state tower lock & ping-pong pre-positioning scheduler.
 *
 * <p>Core invariant: aircraft NEVER negotiate pairwise with each other for runway rights;
 * every departing or arriving aircraft talks exclusively to this per-runway tower state machine.
 */
public final class RunwayTower {
    public enum TowerState {
        FREE,
        LANDING_HOLD,
        LANDING_LOCK
    }

    public enum WaveMode {
        LAUNCH_WAVE,
        RECOVERY_WAVE
    }

    public enum RunwayEnd {
        END_A,
        END_B;

        public RunwayEnd opposite() {
            return this == END_A ? END_B : END_A;
        }
    }

    public record EndGeometry(RunwayEnd end, double startX, double startZ, float takeoffYaw,
                              double fwdX, double fwdZ) {
        public double distanceTo(double x, double z) {
            return Math.hypot(x - startX, z - startZ);
        }

        public double progressFromThreshold(double x, double z) {
            return (x - startX) * fwdX + (z - startZ) * fwdZ;
        }
    }

    public record RunwayGeometry(String runwayId, EndGeometry endA, EndGeometry endB,
                                 double usableLength, boolean bidirectional,
                                 RunwayEnd landingEntryEnd, double landingFwdX, double landingFwdZ) {
        public EndGeometry end(RunwayEnd end) {
            return end == RunwayEnd.END_B ? endB : endA;
        }

        public EndGeometry selectNearestEnd(double x, double z) {
            if (!bidirectional) return endA;
            return endB.distanceTo(x, z) < endA.distanceTo(x, z) ? endB : endA;
        }

        public static RunwayGeometry from(AirportConfig.Airport airport, AirportConfig.Airport.Runway runway) {
            double fwdAX = -Math.sin(Math.toRadians(runway.takeoffYaw));
            double fwdAZ = Math.cos(Math.toRadians(runway.takeoffYaw));
            EndGeometry endA = new EndGeometry(RunwayEnd.END_A, runway.takeoffStartX, runway.takeoffStartZ,
                    runway.takeoffYaw, fwdAX, fwdAZ);

            double oppX = runway.takeoffStartX + fwdAX * runway.runwayLength;
            double oppZ = runway.takeoffStartZ + fwdAZ * runway.runwayLength;
            boolean hasOppositeConnector = false;

            TaxiwayGraph graph = airport != null ? airport.taxiwayGraph() : null;
            if (graph != null) {
                TaxiwayGraph.Point opp = graph.findOppositeThreshold(runway);
                if (opp != null) {
                    oppX = opp.x();
                    oppZ = opp.z();
                    hasOppositeConnector = true;
                }
            } else if (airport != null && airport.connectorXs != null && airport.connectorXs.length >= 2
                    && Math.abs(fwdAX) > 0.7) {
                double bestAlong = -1.0;
                double bestX = oppX;
                for (double cx : airport.connectorXs) {
                    double along = (cx - runway.takeoffStartX) * fwdAX;
                    if (along > bestAlong) {
                        bestAlong = along;
                        bestX = cx;
                    }
                }
                if (bestAlong >= runway.runwayLength * 0.5) {
                    oppX = bestX;
                    oppZ = runway.takeoffStartZ;
                    hasOppositeConnector = true;
                }
            }

            float oppYaw = wrapDegrees(runway.takeoffYaw + 180.0f);
            EndGeometry endB = new EndGeometry(RunwayEnd.END_B, oppX, oppZ, oppYaw, -fwdAX, -fwdAZ);

            double usable = runway.runwayLength > 0 ? runway.runwayLength : endA.distanceTo(oppX, oppZ);
            boolean bidir = runway.bidirectionalTakeoff && (hasOppositeConnector || graph == null);

            double lFwdX = runway.fwdX();
            double lFwdZ = runway.fwdZ();
            RunwayEnd landingEntry = (lFwdX * fwdAX + lFwdZ * fwdAZ) >= 0.0 ? RunwayEnd.END_A : RunwayEnd.END_B;
            return new RunwayGeometry(runway.id, endA, endB, usable, bidir, landingEntry, lFwdX, lFwdZ);
        }
    }

    public static final class TakeoffSlot {
        public final int aircraftId;
        public final RunwayEnd end;
        public final boolean heavy;
        public double targetRollDist;
        public double distFromThreshold;
        public double altAbove;
        public boolean rolling;

        TakeoffSlot(int aircraftId, RunwayEnd end, boolean heavy, double targetRollDist, boolean rolling) {
            this.aircraftId = aircraftId;
            this.end = end;
            this.heavy = heavy;
            this.targetRollDist = targetRollDist;
            this.rolling = rolling;
        }
    }

    public static final class LandingSlot {
        public final int aircraftId;
        public final RunwayEnd entryEnd;
        public double etaSeconds;
        public boolean inFinalWindow;
        public boolean touchedDown;
        public boolean vacating;
        public double distFromThreshold;

        LandingSlot(int aircraftId, RunwayEnd entryEnd, double etaSeconds, boolean inFinalWindow) {
            this.aircraftId = aircraftId;
            this.entryEnd = entryEnd;
            this.etaSeconds = etaSeconds;
            this.inFinalWindow = inFinalWindow;
        }
    }

    public enum RunwayLengthTier {
        BANNED,
        SHORT_CONSERVATIVE,
        STANDARD_PINGPONG,
        SUPER_LONG
    }

    public static final double LIGHT_MIN_ROLL = 110.0;
    public static final double LIGHT_COMFORT_ROLL = 150.0;
    public static final double LIGHT_CLIMB_MARGIN = 80.0;
    public static final double HEAVY_MIN_ROLL = 190.0;
    public static final double HEAVY_COMFORT_ROLL = 230.0;
    public static final double HEAVY_CLIMB_MARGIN = 120.0;
    public static final double SUPER_LONG_RUNWAY_METERS = 550.0;

    public static final double CLEARANCE_ALTITUDE = 18.0;
    public static final double STANDARD_OPPOSITE_RELEASE_ALT = 4.0;
    public static final double EXTREME_LIFTOFF_ALTITUDE = 2.0;
    public static final double EXTREME_ROLL_RELEASE_RATIO = 0.50;
    public static final double EXTREME_EARLY_RELEASE_MARGIN = 110.0;
    public static final double SAFETY_MARGIN_METERS = 90.0;
    public static final double LANDING_HOLD_WINDOW_SEC = 35.0;
    public static final double SAME_DIR_TOUCHDOWN_MIN_DIST = 120.0;
    public static final double VACATING_TOUCHDOWN_MIN_DIST = 130.0;
    public static final double BUTT_ENTRY_MIN_DIST = 60.0;
    public static final double SAME_END_PREPOS_MIN_DIST = 65.0;
    public static final double MAYDAY_ENERGY_THRESHOLD = 0.15;
    public static final double MAYDAY_HEALTH_THRESHOLD = 0.30;

    public static boolean isMayday(double energyFraction, double healthFraction) {
        return (energyFraction >= 0.0 && energyFraction < MAYDAY_ENERGY_THRESHOLD)
                || (healthFraction >= 0.0 && healthFraction < MAYDAY_HEALTH_THRESHOLD);
    }

    private static volatile boolean extremeMode = false;

    public static boolean isExtremeMode() {
        return extremeMode;
    }

    public static void setExtremeMode(boolean enabled) {
        extremeMode = enabled;
    }

    /**
     * Generic along-track spacing (meters) between consecutive aircraft on the Final Approach Stream.
     * Calibrated for the compact visible holding rings (~16-22s landing intervals without waiting for hangar taxi).
     */
    public static double finalApproachSpacingMeters(boolean hasRet, boolean extreme) {
        if (extreme) {
            return hasRet ? 260.0 : 340.0;
        }
        return hasRet ? 330.0 : 420.0;
    }

    private static final Map<String, RunwayTower> REGISTRY = new ConcurrentHashMap<>();

    private RunwayGeometry geometry;
    private String conflictGroupKey;
    private boolean backtrackOnly;
    private TowerState state = TowerState.FREE;
    private TakeoffSlot activeTakeoff;
    private TakeoffSlot prePositioned;
    private LandingSlot activeLanding;
    private RunwayEnd lastTakeoffEnd;
    private boolean maydayActive;
    private final Map<RunwayEnd, Long> endHoldShortHeartbeat = new ConcurrentHashMap<>();
    private long clockTick;
    private long lastRecoveryPushTick = Long.MIN_VALUE;
    private long lastCrossGroupWaitingTick = Long.MIN_VALUE;
    private int consecutiveCrossGroupYields = 0;

    public boolean canPushNextRecovery(long nowTick, boolean hasRet, boolean extreme) {
        long intervalTicks = (extreme ? 18L : 22L) * 20L + (hasRet ? 0L : 80L);
        return lastRecoveryPushTick == Long.MIN_VALUE || nowTick - lastRecoveryPushTick >= intervalTicks;
    }

    public void markRecoveryPushed(long nowTick) {
        lastRecoveryPushTick = nowTick;
    }
    private int nextApproachSeq;

    public int allocateApproachSeq() {
        return nextApproachSeq++;
    }

    public void resetApproachSeq() {
        nextApproachSeq = 0;
    }

    public RunwayTower(RunwayGeometry geometry) {
        this.geometry = geometry;
    }

    public static RunwayTower get(Object levelKey, AirportConfig.Airport airport, AirportConfig.Airport.Runway runway) {
        String levelPrefix = (levelKey == null ? "default" : String.valueOf(System.identityHashCode(levelKey)))
                + "|" + airport.name;
        String key = levelPrefix + "|" + runway.id;
        AirportTopology topo = airport.topology();
        int groupId = topo.conflictGroupId(runway.id);
        String groupKey = groupId >= 0 ? (levelPrefix + "|G" + groupId) : null;
        boolean backtrack = topo.isBacktrackOnly(runway.id);
        return REGISTRY.compute(key, (k, existing) -> {
            if (existing == null) {
                RunwayTower t = new RunwayTower(RunwayGeometry.from(airport, runway));
                t.conflictGroupKey = groupKey;
                t.backtrackOnly = backtrack;
                return t;
            }
            existing.geometry = RunwayGeometry.from(airport, runway);
            existing.conflictGroupKey = groupKey;
            existing.backtrackOnly = backtrack;
            return existing;
        });
    }

    public static void clearAll() {
        REGISTRY.clear();
    }

    public static void releaseFromAll(int aircraftId) {
        for (RunwayTower tower : REGISTRY.values()) {
            tower.releaseAircraft(aircraftId);
        }
    }

    public static float wrapDegrees(float deg) {
        float f = deg % 360.0f;
        if (f >= 180.0f) f -= 360.0f;
        if (f < -180.0f) f += 360.0f;
        return f;
    }

    /**
     * Runway length adaptive target roll distance (交接17 Section IV.C):
     * targetRollDist = clamp(0.48 * L, minRoll, comfortRoll)
     * Light: [110m, 150m], Heavy: [190m, 230m].
     */
    public static double computeTargetRollDist(double usableLength, boolean heavy) {
        double minRoll = heavy ? HEAVY_MIN_ROLL : LIGHT_MIN_ROLL;
        double comfortRoll = heavy ? HEAVY_COMFORT_ROLL : LIGHT_COMFORT_ROLL;
        return Math.max(minRoll, Math.min(comfortRoll, usableLength * 0.48));
    }

    public static double effectiveRollDistForGate(double targetRollDist, boolean heavy) {
        return Math.max(targetRollDist, heavy ? HEAVY_MIN_ROLL : LIGHT_MIN_ROLL);
    }

    /**
     * 4-tier runway length classification (交接17 Section IV.C):
     * - Tier 1 (BANNED): L < minRoll + 40m (Light < 150m, Heavy < 230m)
     * - Tier 2 (SHORT_CONSERVATIVE): L < targetRollDist + climbMargin + 30m (ping-pong OFF)
     * - Tier 3 (STANDARD_PINGPONG): full ping-pong pre-positioning
     * - Tier 4 (SUPER_LONG): L >= 550m (clamped takeoff roll + mid-runway RET preference)
     */
    public static RunwayLengthTier classifyLengthTier(double usableLength, boolean heavy) {
        double minRoll = heavy ? HEAVY_MIN_ROLL : LIGHT_MIN_ROLL;
        if (usableLength < minRoll + 40.0) {
            return RunwayLengthTier.BANNED;
        }
        double targetRoll = computeTargetRollDist(usableLength, heavy);
        double climbMargin = heavy ? HEAVY_CLIMB_MARGIN : LIGHT_CLIMB_MARGIN;
        if (usableLength < targetRoll + climbMargin + 30.0) {
            return RunwayLengthTier.SHORT_CONSERVATIVE;
        }
        if (usableLength >= SUPER_LONG_RUNWAY_METERS) {
            return RunwayLengthTier.SUPER_LONG;
        }
        return RunwayLengthTier.STANDARD_PINGPONG;
    }

    public static boolean isRunwayEligible(AirportConfig.Airport.Runway runway, boolean heavy) {
        if (runway == null) return false;
        if (heavy && !runway.heavyAllowed) return false;
        return classifyLengthTier(runway.runwayLength, heavy) != RunwayLengthTier.BANNED;
    }

    /**
     * Universal physical safety gate (Iron Law 1 + 交接17 Tier-2 conservative gate):
     * Requires targetRollDist + climbMargin + 30m < usableLength (for light: +110m, heavy: +150m).
     */
    public static boolean canOppositePrePosition(double activeTargetRollDist, boolean activeHeavy,
                                                 boolean waitingHeavy, double usableLength) {
        boolean anyHeavy = activeHeavy || waitingHeavy;
        double effectiveRoll = effectiveRollDistForGate(activeTargetRollDist, anyHeavy);
        double climbMargin = anyHeavy ? HEAVY_CLIMB_MARGIN : LIGHT_CLIMB_MARGIN;
        return effectiveRoll + climbMargin + 30.0 < usableLength;
    }

    /**
     * Constant uniform landing deceleration formula (交接17 Section IV.C):
     * a_brake = (v_touchdown^2 - v_taxi^2) / (2 * (0.82 * L_rem))
     * Guarantees 0% overrun on short runways (180m) and graceful smooth rollout on long runways (600m+).
     */
    public static double computeLandingBrakeDecel(double touchdownSpeed, double taxiSpeed, double remainingLength) {
        double effDist = Math.max(30.0, 0.82 * remainingLength);
        double v2Diff = Math.max(0.02, touchdownSpeed * touchdownSpeed - taxiSpeed * taxiSpeed);
        double decel = v2Diff / (2.0 * effDist);
        return Math.max(0.0018, Math.min(0.035, decel));
    }

    public boolean isBacktrackOnly() {
        return backtrackOnly;
    }

    public String conflictGroupKey() {
        return conflictGroupKey;
    }

    public boolean isConflictGroupOccupiedByOther() {
        if (conflictGroupKey == null) return false;
        for (RunwayTower other : REGISTRY.values()) {
            if (other == this) continue;
            if (conflictGroupKey.equals(other.conflictGroupKey)) {
                if (other.prePositioned != null || other.activeLanding != null || other.state != TowerState.FREE) {
                    return true;
                }
                if (other.activeTakeoff != null) {
                    // Zone_X conservative early release: once the other runway's rolling jet has
                    // physically cleared the shared intersection by >= 30m or climbed >= 10m AGL,
                    // release Zone_X early so the crossing runway can launch immediately!
                    double dCross = AirportTopology.crossingDistanceAlong(
                            other.geometry, other.activeTakeoff.end, this.geometry);
                    boolean clearedZoneX = other.activeTakeoff.altAbove >= 10.0
                            || (dCross >= 0.0 && other.activeTakeoff.distFromThreshold >= dCross + 30.0);
                    if (!clearedZoneX) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public RunwayGeometry geometry() {
        return geometry;
    }

    public TowerState state() {
        return state;
    }

    public TakeoffSlot activeTakeoff() {
        return activeTakeoff;
    }

    public TakeoffSlot prePositioned() {
        return prePositioned;
    }

    public LandingSlot activeLanding() {
        return activeLanding;
    }

    public RunwayEnd lastTakeoffEnd() {
        return lastTakeoffEnd;
    }

    public void setClockTick(long tick) {
        this.clockTick = tick;
    }

    public void reportWaitingAtHoldShort(RunwayEnd end) {
        endHoldShortHeartbeat.put(end, clockTick);
    }

    private boolean isOppositeWaiting(RunwayEnd end) {
        Long last = endHoldShortHeartbeat.get(end.opposite());
        return last != null && Math.abs(clockTick - last) <= 5;
    }

    public boolean isRunwayEmptyOfTakeoffs() {
        return activeTakeoff == null && prePositioned == null;
    }

    public boolean isMaydayActive() {
        return maydayActive;
    }

    /**
     * Launch-priority wave alternation (交接17):
     * LAUNCH_WAVE has absolute priority whenever departures are queued or active;
     * RECOVERY_WAVE opens immediately once the departure queue drains to zero.
     */
    public WaveMode waveMode(boolean hasDeparturesQueued) {
        return (hasDeparturesQueued || !isRunwayEmptyOfTakeoffs())
                ? WaveMode.LAUNCH_WAVE
                : WaveMode.RECOVERY_WAVE;
    }

    /**
     * Whether a returning aircraft may request landing / descend out of the layered approach stack.
     * Normal returns wait in the sky during LAUNCH_WAVE; MAYDAY (<15% fuel/energy or <30% HP) always preempts.
     */
    public boolean canLandingInterrupt(boolean hasDeparturesQueued, boolean isMayday) {
        if (isMayday) return true;
        return waveMode(hasDeparturesQueued) == WaveMode.RECOVERY_WAVE;
    }

    /**
     * Iron Law 3: 3-state tower lock landing approach registration.
     * Triggered when an arriving aircraft is within >= 35s warning window (or starting final approach).
     */
    public void updateLandingApproach(int aircraftId, double etaSeconds, boolean inFinalWindow,
                                      boolean touchedDown, double distFromThreshold) {
        updateLandingApproach(aircraftId, etaSeconds, inFinalWindow, touchedDown, distFromThreshold, false);
    }

    public void updateLandingApproach(int aircraftId, double etaSeconds, boolean inFinalWindow,
                                      boolean touchedDown, double distFromThreshold, boolean isMayday) {
        updateLandingApproach(aircraftId, etaSeconds, inFinalWindow, touchedDown, distFromThreshold, isMayday, false);
    }

    public void updateLandingApproach(int aircraftId, double etaSeconds, boolean inFinalWindow,
                                      boolean touchedDown, double distFromThreshold, boolean isMayday,
                                      boolean vacating) {
        if (activeLanding != null && activeLanding.aircraftId != aircraftId) {
            boolean canPreemptForMayday = isMayday && !maydayActive && !activeLanding.touchedDown;
            boolean canTakeoverFromVacating = activeLanding.touchedDown && activeLanding.vacating
                    && activeLanding.distFromThreshold >= VACATING_TOUCHDOWN_MIN_DIST
                    && (touchedDown || inFinalWindow);
            if (!canPreemptForMayday && !canTakeoverFromVacating) {
                return; // Another aircraft already holds landing priority on this runway
            }
            activeLanding = null;
        }
        if (activeLanding == null) {
            activeLanding = new LandingSlot(aircraftId, geometry.landingEntryEnd, etaSeconds, inFinalWindow);
        }
        activeLanding.etaSeconds = etaSeconds;
        activeLanding.inFinalWindow = inFinalWindow;
        activeLanding.touchedDown = touchedDown;
        activeLanding.vacating = vacating;
        activeLanding.distFromThreshold = distFromThreshold;
        maydayActive = isMayday;

        if (touchedDown || inFinalWindow || isRunwayEmptyOfTakeoffs()) {
            state = TowerState.LANDING_LOCK;
        } else {
            state = TowerState.LANDING_HOLD;
        }
    }

    public boolean hasOtherLandingPriority(int aircraftId) {
        return activeLanding != null && activeLanding.aircraftId != aircraftId;
    }

    public void clearLanding(int aircraftId) {
        if (activeLanding != null && activeLanding.aircraftId == aircraftId) {
            activeLanding = null;
            maydayActive = false;
            state = TowerState.FREE;
        }
    }

    /**
     * Iron Law 1 & Iron Law 5: check whether a departing aircraft at {@code myEnd} may cross the hold-short line.
     */
    public boolean canEnterRunway(int aircraftId, RunwayEnd myEnd, boolean isHeavy, boolean hasExternalObstacle) {
        if ((prePositioned != null && prePositioned.aircraftId == aircraftId)
                || (activeTakeoff != null && activeTakeoff.aircraftId == aircraftId)) {
            return true;
        }
        if (hasExternalObstacle) return false;
        if (isConflictGroupOccupiedByOther()) {
            lastCrossGroupWaitingTick = clockTick;
            consecutiveCrossGroupYields++;
            return false;
        }
        if (backtrackOnly) {
            return state == TowerState.FREE && activeTakeoff == null && prePositioned == null && activeLanding == null;
        }

        if (state == TowerState.FREE) {
            if (activeTakeoff == null && prePositioned == null) {
                if (geometry.bidirectional && lastTakeoffEnd != null && myEnd == lastTakeoffEnd
                        && isOppositeWaiting(myEnd)) {
                    return false; // Fair alternation when both ends are queued on an empty runway
                }
                return true;
            }
            if (activeTakeoff != null && prePositioned == null) {
                boolean marginOk = canOppositePrePosition(activeTakeoff.targetRollDist, activeTakeoff.heavy,
                        isHeavy, geometry.usableLength);
                if (!marginOk) return false;
                if (geometry.bidirectional && myEnd == activeTakeoff.end.opposite()) {
                    return true;
                }
                // Same-end Line Up and Wait (LUAW): once the preceding aircraft has rolled >= 65m
                // away from the threshold (and no opposite-end aircraft is waiting for ping-pong),
                // allow the next same-end aircraft to enter and align on the centerline.
                return myEnd == activeTakeoff.end
                        && !isOppositeWaiting(myEnd)
                        && activeTakeoff.distFromThreshold >= SAME_END_PREPOS_MIN_DIST;
            }
            return false;
        }

        // Iron Law 5: Post-touchdown butt-entry pre-positioning
        if (state == TowerState.LANDING_LOCK
                && activeLanding != null
                && activeLanding.touchedDown
                && prePositioned == null
                && activeTakeoff == null
                && myEnd == activeLanding.entryEnd
                && activeLanding.distFromThreshold >= BUTT_ENTRY_MIN_DIST) {
            return true;
        }

        return false;
    }

    public boolean claimRunwayEntry(int aircraftId, RunwayEnd myEnd, boolean isHeavy, boolean hasExternalObstacle) {
        if (!canEnterRunway(aircraftId, myEnd, isHeavy, hasExternalObstacle)) return false;
        if (prePositioned != null && prePositioned.aircraftId == aircraftId) return true;
        if (activeTakeoff != null && activeTakeoff.aircraftId == aircraftId) return true;
        double estRoll = computeTargetRollDist(geometry.usableLength, isHeavy);
        prePositioned = new TakeoffSlot(aircraftId, myEnd, isHeavy, estRoll, false);
        return true;
    }

    /**
     * Check whether an aligned, held aircraft on the runway may release brakes and throttle up.
     * Note: allowed in FREE and LANDING_HOLD (existing runway aircraft finish forward without reversing!),
     * strictly forbidden in LANDING_LOCK (including butt-entry pre-positioned aircraft waiting for FREE).
     */
    /**
     * Patch 1 (Runway Crossing Guard): whether a taxiing aircraft may cross this runway
     * on a taxiway edge that intersects it. Requires zero active takeoff roll and zero active landing.
     */
    public boolean canCrossRunway(boolean hasExternalObstacle) {
        if (hasExternalObstacle) return false;
        if (isConflictGroupOccupiedByOther()) {
            lastCrossGroupWaitingTick = clockTick;
            consecutiveCrossGroupYields++;
            return false;
        }
        return state == TowerState.FREE && activeTakeoff == null && prePositioned == null && activeLanding == null;
    }

    public boolean canStartTakeoffRoll(int aircraftId, boolean hasExternalObstacle) {
        if (hasExternalObstacle) return false;
        if (isConflictGroupOccupiedByOther()) {
            lastCrossGroupWaitingTick = clockTick;
            consecutiveCrossGroupYields++;
            return false;
        }
        if (state == TowerState.LANDING_LOCK) return false;
        if (activeTakeoff != null && activeTakeoff.aircraftId != aircraftId) return false;
        return prePositioned == null || prePositioned.aircraftId == aircraftId;
    }

    public void beginTakeoffRoll(int aircraftId, RunwayEnd end, double targetRollDist, boolean heavy) {
        if (prePositioned != null && prePositioned.aircraftId == aircraftId) {
            prePositioned = null;
        }
        activeTakeoff = new TakeoffSlot(aircraftId, end, heavy, targetRollDist, true);
        lastTakeoffEnd = end;
        consecutiveCrossGroupYields = 0;
    }

    public void updateTakeoffProgress(int aircraftId, double distFromThreshold, double altAbove, boolean rolling) {
        updateTakeoffProgress(aircraftId, distFromThreshold, altAbove, rolling, false);
    }

    public void updateTakeoffProgress(int aircraftId, double distFromThreshold, double altAbove,
                                      boolean rolling, boolean extremeLiftoffReady) {
        if (activeTakeoff == null || activeTakeoff.aircraftId != aircraftId) return;
        activeTakeoff.distFromThreshold = distFromThreshold;
        activeTakeoff.altAbove = altAbove;
        activeTakeoff.rolling = rolling;
        boolean standardClear = altAbove >= CLEARANCE_ALTITUDE;
        boolean hasOppositeWaiting = state == TowerState.FREE
                && prePositioned != null
                && prePositioned.end == activeTakeoff.end.opposite()
                && canOppositePrePosition(activeTakeoff.targetRollDist, activeTakeoff.heavy,
                prePositioned.heavy, geometry.usableLength);

        // Standard Mode: release opposite end as soon as active aircraft lifts off into climb (>= 4m AGL).
        boolean standardOppositeRelease = hasOppositeWaiting && altAbove >= STANDARD_OPPOSITE_RELEASE_ALT;

        // Extreme Mode: release opposite end once active aircraft passes 50% of its ground roll
        // (guarantees >= ~18m vertical separation at horizontal crossing on >= 280m runways!).
        boolean anyHeavy = activeTakeoff.heavy || (prePositioned != null && prePositioned.heavy);
        boolean earlyRollMarginOk = effectiveRollDistForGate(activeTakeoff.targetRollDist, anyHeavy)
                + EXTREME_EARLY_RELEASE_MARGIN < geometry.usableLength;
        boolean extremeOppositeRelease = extremeMode && hasOppositeWaiting
                && ((earlyRollMarginOk && distFromThreshold >= activeTakeoff.targetRollDist * EXTREME_ROLL_RELEASE_RATIO)
                || altAbove >= EXTREME_LIFTOFF_ALTITUDE || extremeLiftoffReady);

        if (standardClear || standardOppositeRelease || extremeOppositeRelease) {
            activeTakeoff = null;
            if (state == TowerState.LANDING_HOLD && prePositioned == null) {
                state = TowerState.LANDING_LOCK;
            }
        }
    }

    /**
     * Iron Law 4: Same-direction buzzer-beater touchdown decision (5-line core rule).
     */
    public boolean isSafeToTouchdown(RunwayEnd landingEntryEnd, boolean hasUnknownObstacle) {
        return isSafeToTouchdown(-1, landingEntryEnd, hasUnknownObstacle);
    }

    public boolean isSafeToTouchdown(int landingAircraftId, RunwayEnd landingEntryEnd, boolean hasUnknownObstacle) {
        if (hasUnknownObstacle) return false;
        if (isConflictGroupOccupiedByOther()) {
            lastCrossGroupWaitingTick = clockTick;
            consecutiveCrossGroupYields++;
            return false;
        }
        // If another landing aircraft is still occupying the runway ahead of us, GO_AROUND —
        // EXCEPT when it has already reached the exit (>= 130m down-runway) and is actively vacating off the runway,
        // so it will be completely clear before we touch down (prevents false go-arounds dragging the landing stream!).
        if (activeLanding != null && landingAircraftId >= 0 && activeLanding.aircraftId != landingAircraftId) {
            boolean safelyVacatingAhead = activeLanding.touchedDown
                    && activeLanding.vacating
                    && activeLanding.distFromThreshold >= VACATING_TOUCHDOWN_MIN_DIST;
            if (!safelyVacatingAhead) {
                return false;
            }
        }
        if (activeTakeoff == null && prePositioned == null) return true;

        // Extreme squeeze: only 1 aircraft on runway, actively rolling takeoff in the SAME direction
        // as the landing aircraft, and already >= 120m past the entry threshold.
        if (activeTakeoff != null && prePositioned == null) {
            if (activeTakeoff.rolling
                    && activeTakeoff.end == landingEntryEnd
                    && activeTakeoff.distFromThreshold >= SAME_DIR_TOUCHDOWN_MIN_DIST) {
                return true;
            }
        }
        return false;
    }

    public void releaseAircraft(int aircraftId) {
        boolean changed = false;
        if (activeTakeoff != null && activeTakeoff.aircraftId == aircraftId) {
            activeTakeoff = null;
            changed = true;
        }
        if (prePositioned != null && prePositioned.aircraftId == aircraftId) {
            prePositioned = null;
            changed = true;
        }
        if (activeLanding != null && activeLanding.aircraftId == aircraftId) {
            activeLanding = null;
            maydayActive = false;
            state = TowerState.FREE;
            return;
        }
        if (changed && state == TowerState.LANDING_HOLD && isRunwayEmptyOfTakeoffs()) {
            state = TowerState.LANDING_LOCK;
        }
    }
}
