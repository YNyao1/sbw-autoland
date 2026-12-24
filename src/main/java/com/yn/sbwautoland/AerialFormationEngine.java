package com.yn.sbwautoland;

import java.util.*;

/**
 * Pure-Java fixed-wing aerial formation & rendezvous engine (zero Minecraft/Forge dependencies).
 *
 * Supports:
 * 1. Offset Rendezvous Orbit Zone outside airport takeoff/approach corridors (works for single, parallel,
 *    intersecting, and opposing ping-pong takeoffs).
 * 2. Beard & McLain Orbit Vector Field (OVF) for asymptotic circle entry & staggered-altitude holding.
 * 3. Tangent breakout from RENDEZVOUS -> INGRESS once all airborne members join (with timeout failsafe).
 * 4. Complete formation shape catalog:
 *    - PAIR (2-ship fighter)
 *    - VEE_THREE (3-ship V)
 *    - FINGER_FOUR (4+ ship Finger-4 / extended echelon)
 *    - BOMBER_ECHELON (pure bomber stepped V)
 *    - TRANSPORT_ESCORT (1x C-130 + flank escorts)
 *    - MULTI_TRANSPORT_ESCORT (2+ C-130 trail column + close flank escorts + high CAP cover)
 *    - STRIKE_PACKAGE_ESCORT (bomber/CAS strike core + forward-swept SEAD fighter escorts with early pre-release)
 *    - GUNSHIP_DRONE_ESCORT (AC-130 gunship leader + MQ-9/drone high-wing escorts)
 * 5. Hungarian min-cost bipartite slot assignment + cubic smoothstep (3t^2 - 2t^3) slot blending on
 *    dynamic leader change, member loss, or airborne re-formation (zero crossing collisions, zero teleport).
 * 6. Mid-flight retarget turn coordination + 3D minimum-separation anti-collision nudging.
 */
public final class AerialFormationEngine {

    public enum Stage {
        RENDEZVOUS,
        INGRESS,
        RELEASED,
        REJOIN,
        RTB_READY
    }

    public enum Role {
        FIGHTER,
        STRIKE,
        CAS,
        BOMBER,
        TRANSPORT,
        GUNSHIP,
        DRONE,
        NUKE_STRIKER
    }

    public enum EscortTactic {
        NONE,
        SEAD_DECOY_DIVE,
        BLAST_EVADE,
        REJOIN_CLIMB
    }

    public enum Shape {
        PAIR,
        VEE_THREE,
        FINGER_FOUR,
        BOMBER_ECHELON,
        TRANSPORT_ESCORT,
        MULTI_TRANSPORT_ESCORT,
        STRIKE_PACKAGE_ESCORT,
        GUNSHIP_DRONE_ESCORT,
        NUCLEAR_STRIKE_ESCORT
    }

    public record SlotOffset(double along, double side, double altOffset, boolean forwardEscort) {
        public SlotOffset(double along, double side, double altOffset) {
            this(along, side, altOffset, false);
        }
    }

    public record RendezvousZone(
            double centerX,
            double centerZ,
            double radius,
            double baseAltitude,
            int orbitDir // +1 = CW (increasing angle in XZ), -1 = CCW
    ) {}

    public record MemberState(
            UUID id,
            int slot,
            Role role,
            boolean airborne,
            double x,
            double y,
            double z,
            double vx,
            double vz,
            double headingDeg,
            double preferredCruiseSpeed,
            double maxSpeed,
            double releaseDist
    ) {}

    public record GuidanceCommand(
            UUID id,
            Stage stage,
            boolean isLeader,
            double aimX,
            double aimY,
            double aimZ,
            double speed,
            double pitchLimitDeg,
            boolean shouldRelease,
            EscortTactic tactic,
            boolean decoyFlares
    ) {
        public GuidanceCommand(UUID id, Stage stage, boolean isLeader,
                               double aimX, double aimY, double aimZ,
                               double speed, double pitchLimitDeg, boolean shouldRelease) {
            this(id, stage, isLeader, aimX, aimY, aimZ, speed, pitchLimitDeg, shouldRelease, EscortTactic.NONE, false);
        }
    }

    public record FormationSnapshot(
            UUID formationId,
            Stage stage,
            Shape shape,
            UUID leaderId,
            RendezvousZone rendezvous,
            double targetX,
            double targetY,
            double targetZ,
            int totalExpectedMembers,
            int airborneCount,
            int joinedCount,
            long rendezvousElapsedTicks
    ) {}

    public static final double DEFAULT_ORBIT_RADIUS = 135.0;
    public static final double DEFAULT_OFFSET_DIST = 290.0;
    public static final double ORBIT_VECTOR_GAIN = 1.65;
    public static final double JOIN_RADIAL_TOLERANCE = 95.0;
    public static final double BREAKOUT_HEADING_TOL_DEG = 34.0;
    public static final long RENDEZVOUS_TIMEOUT_TICKS = 1200L; // 60 seconds failsafe
    public static final double MIN_SEPARATION_H = 30.0;
    public static final double MIN_SEPARATION_V = 12.0;
    public static final long SLOT_BLEND_TICKS = 60L; // 3.0s smoothstep transition on leader swap
    public static final double SEAD_PRE_RELEASE_EXTRA_DIST = 220.0;
    public static final double NUKE_DECOY_TRIGGER_DIST = 780.0;
    public static final double NUKE_BLAST_EVADE_RADIUS = 230.0;
    public static final double NUKE_TOSS_WINDOW_DIST = 310.0;
    public static final double NUKE_REJOIN_SAFE_DIST = 420.0;
    public static final long NUKE_REJOIN_TIMEOUT_TICKS = 360L;

    private static final class SlotBlend {
        final SlotOffset from;
        final SlotOffset to;
        final long startTick;

        SlotBlend(SlotOffset from, SlotOffset to, long startTick) {
            this.from = from;
            this.to = to;
            this.startTick = startTick;
        }

        SlotOffset sample(long tick) {
            double u = clamp((double) (tick - startTick) / SLOT_BLEND_TICKS, 0.0, 1.0);
            double s = u * u * (3.0 - 2.0 * u); // cubic smoothstep
            return new SlotOffset(
                    from.along + (to.along - from.along) * s,
                    from.side + (to.side - from.side) * s,
                    from.altOffset + (to.altOffset - from.altOffset) * s,
                    to.forwardEscort
            );
        }
    }

    public static final class Formation {
        public final UUID formationId;
        public final RendezvousZone rendezvous;
        public final int expectedMembers;
        public double targetX;
        public double targetY;
        public double targetZ;
        public double homeX;
        public double homeZ;
        public boolean standby;
        public Stage stage = Stage.RENDEZVOUS;
        public Shape shape = Shape.FINGER_FOUR;
        public UUID leaderId;
        public UUID pinnedLeaderId; // Optional explicit leader selected by commander
        public long firstAirborneTick = -1L;
        public long stageStartTick = 0L;
        public boolean nukeReleased = false;
        public long nukeReleasedTick = -1L;
        final Map<UUID, SlotOffset> assignedSlots = new LinkedHashMap<>();
        final Map<UUID, SlotBlend> slotBlends = new LinkedHashMap<>();
        final Set<UUID> preReleasedMembers = new HashSet<>();
        final Map<UUID, EscortTactic> escortTactics = new HashMap<>();
        UUID lastAssignmentLeader;
        int lastAssignmentRosterHash;

        public Formation(UUID formationId,
                         RendezvousZone rendezvous,
                         int expectedMembers,
                         double homeX, double homeZ,
                         double targetX, double targetY, double targetZ,
                         boolean standby) {
            this.formationId = formationId;
            this.rendezvous = rendezvous;
            this.expectedMembers = Math.max(1, expectedMembers);
            this.homeX = homeX;
            this.homeZ = homeZ;
            this.targetX = targetX;
            this.targetY = targetY;
            this.targetZ = targetZ;
            this.standby = standby;
        }
    }

    private final Map<UUID, Formation> formations = new LinkedHashMap<>();

    public Formation get(UUID formationId) {
        return formations.get(formationId);
    }

    public Collection<Formation> all() {
        return Collections.unmodifiableCollection(formations.values());
    }

    public void remove(UUID formationId) {
        formations.remove(formationId);
    }

    public void clear() {
        formations.clear();
    }

    /**
     * Computes an offset rendezvous orbit zone that avoids the airport center, takeoff climb corridor,
     * and landing 5-leg approach pattern. Works for single, parallel, intersecting, and opposing runways.
     */
    public static RendezvousZone computeRendezvousZone(
            double airportX, double airportZ,
            double runwayFwdX, double runwayFwdZ,
            double holdAltitude,
            double targetX, double targetY, double targetZ) {
        double fwdLen = Math.hypot(runwayFwdX, runwayFwdZ);
        double fx = fwdLen > 1e-6 ? runwayFwdX / fwdLen : 1.0;
        double fz = fwdLen > 1e-6 ? runwayFwdZ / fwdLen : 0.0;
        double rx = -fz;
        double rz = fx;

        double toTgtX = targetX - airportX;
        double toTgtZ = targetZ - airportZ;
        double cross = toTgtX * rx + toTgtZ * rz;
        double sideSign = cross < -1e-3 ? -1.0 : 1.0;

        double centerX = airportX + fx * 240.0 + rx * (sideSign * DEFAULT_OFFSET_DIST);
        double centerZ = airportZ + fz * 240.0 + rz * (sideSign * DEFAULT_OFFSET_DIST);
        int orbitDir = sideSign > 0 ? 1 : -1;

        double baseAlt = Math.max(holdAltitude + 34.0, Math.min(210.0, targetY + 85.0));
        return new RendezvousZone(centerX, centerZ, DEFAULT_ORBIT_RADIUS, baseAlt, orbitDir);
    }

    public Formation registerFormation(
            UUID formationId,
            int expectedMembers,
            double airportX, double airportZ,
            double runwayFwdX, double runwayFwdZ,
            double holdAltitude,
            double targetX, double targetY, double targetZ,
            boolean standby) {
        RendezvousZone rz = computeRendezvousZone(
                airportX, airportZ, runwayFwdX, runwayFwdZ, holdAltitude, targetX, targetY, targetZ);
        Formation f = new Formation(formationId, rz, expectedMembers, airportX, airportZ, targetX, targetY, targetZ, standby);
        formations.put(formationId, f);
        return f;
    }

    /**
     * Called when the Q-5 nuclear striker completes Kuangbiao-1 toss release.
     * Transitions the formation into post-drop high-altitude REJOIN before RTB.
     */
    public void notifyNukeReleased(UUID formationId, long tick) {
        Formation f = formations.get(formationId);
        if (f == null || f.nukeReleased) return;
        f.nukeReleased = true;
        f.nukeReleasedTick = tick;
        f.stage = Stage.REJOIN;
        f.stageStartTick = tick;
        f.lastAssignmentLeader = null;
        f.escortTactics.replaceAll((id, old) -> EscortTactic.REJOIN_CLIMB);
    }

    /**
     * Dynamically assigns a new formation leader ("设为长机 ★").
     * Triggers Hungarian min-cost slot reassignment + cubic smoothstep transition on the next tick.
     */
    public boolean setLeader(UUID formationId, UUID newLeaderId) {
        Formation f = formations.get(formationId);
        if (f == null || newLeaderId == null) return false;
        f.pinnedLeaderId = newLeaderId;
        f.leaderId = newLeaderId;
        f.lastAssignmentLeader = null; // Force min-cost slot reassignment on next tick
        return true;
    }

    public void retarget(UUID formationId, double targetX, double targetY, double targetZ, boolean standby) {
        Formation f = formations.get(formationId);
        if (f == null) return;
        f.targetX = targetX;
        f.targetY = targetY;
        f.targetZ = targetZ;
        f.standby = standby;
        f.preReleasedMembers.clear();
        if (f.stage == Stage.RELEASED) {
            f.stage = Stage.INGRESS;
        }
    }

    /**
     * Selects the optimal formation geometry based on the active aircraft mix.
     */
    public static Shape selectShape(List<MemberState> members) {
        int transports = 0, bombers = 0, cas = 0, fighters = 0, gunships = 0, drones = 0, nukers = 0;
        for (MemberState m : members) {
            switch (m.role) {
                case TRANSPORT -> transports++;
                case BOMBER -> bombers++;
                case CAS -> cas++;
                case FIGHTER, STRIKE -> fighters++;
                case GUNSHIP -> gunships++;
                case DRONE -> drones++;
                case NUKE_STRIKER -> nukers++;
            }
        }
        if (nukers >= 1 && members.size() >= 2) return Shape.NUCLEAR_STRIKE_ESCORT;
        if (transports >= 2) return Shape.MULTI_TRANSPORT_ESCORT;
        if (transports == 1) return Shape.TRANSPORT_ESCORT;
        if (gunships >= 1 && (drones >= 1 || members.size() >= 2)) return Shape.GUNSHIP_DRONE_ESCORT;
        if ((bombers >= 1 || cas >= 1) && fighters >= 1) return Shape.STRIKE_PACKAGE_ESCORT;
        if (bombers == members.size() && bombers >= 2) return Shape.BOMBER_ECHELON;
        if (members.size() <= 2) return Shape.PAIR;
        if (members.size() == 3) return Shape.VEE_THREE;
        return Shape.FINGER_FOUR;
    }

    /**
     * Generates the ordered template of follower slots (excluding leader at 0,0,0) for a given shape and roster.
     */
    public static List<SlotOffset> buildSlotTemplates(Shape shape, List<MemberState> followers) {
        List<SlotOffset> out = new ArrayList<>(followers.size());
        int transportIdx = 0;
        int strikeCoreIdx = 0;
        int escortIdx = 0;
        int rank = 0;

        for (MemberState m : followers) {
            rank++;
            switch (shape) {
                case PAIR -> out.add(new SlotOffset(-26.0, 34.0, 6.0));
                case VEE_THREE -> {
                    double side = (rank % 2 == 1) ? 40.0 : -40.0;
                    out.add(new SlotOffset(-34.0, side, 8.0));
                }
                case FINGER_FOUR -> {
                    int pair = (rank + 1) / 2;
                    double sign = (rank % 2 == 1) ? 1.0 : -1.0;
                    double along = -24.0 - (rank - 1) * 14.0;
                    double side = sign * (32.0 + (pair - 1) * 30.0);
                    double alt = 6.0 + ((rank - 1) % 5) * 6.0;
                    out.add(new SlotOffset(along, side, alt));
                }
                case BOMBER_ECHELON -> {
                    int tier = (rank + 1) / 2;
                    double sign = (rank % 2 == 1) ? 1.0 : -1.0;
                    out.add(new SlotOffset(-46.0 * tier, sign * 52.0 * tier, 14.0 * (1 + (rank - 1) % 4)));
                }
                case TRANSPORT_ESCORT -> {
                    if (m.role == Role.TRANSPORT) {
                        transportIdx++;
                        out.add(new SlotOffset(-95.0 * transportIdx, 0.0, 12.0 * transportIdx));
                    } else {
                        escortIdx++;
                        int pair = (escortIdx + 1) / 2;
                        double sign = (escortIdx % 2 == 1) ? 1.0 : -1.0;
                        out.add(new SlotOffset(-22.0 - (pair - 1) * 26.0, sign * (62.0 + (pair - 1) * 22.0), 16.0 + (pair - 1) * 10.0));
                    }
                }
                case MULTI_TRANSPORT_ESCORT -> {
                    if (m.role == Role.TRANSPORT) {
                        transportIdx++;
                        // Heavy airlift trail column behind lead C-130
                        out.add(new SlotOffset(-95.0 * transportIdx, 0.0, 12.0 * transportIdx));
                    } else {
                        escortIdx++;
                        if (escortIdx <= 2) {
                            // Close flank escort pair
                            double sign = (escortIdx == 1) ? 1.0 : -1.0;
                            out.add(new SlotOffset(-25.0, sign * 68.0, 18.0));
                        } else {
                            // High CAP cover layer (+48~60m above transport column)
                            int capRank = escortIdx - 2;
                            int pair = (capRank + 1) / 2;
                            double sign = (capRank % 2 == 1) ? 1.0 : -1.0;
                            out.add(new SlotOffset(15.0 - (pair - 1) * 35.0, sign * (92.0 + (pair - 1) * 25.0), 46.0 + (capRank - 1) * 10.0));
                        }
                    }
                }
                case STRIKE_PACKAGE_ESCORT -> {
                    if (m.role == Role.BOMBER || m.role == Role.CAS) {
                        strikeCoreIdx++;
                        double sign = (strikeCoreIdx % 2 == 1) ? 1.0 : -1.0;
                        out.add(new SlotOffset(-40.0 * strikeCoreIdx, sign * 44.0, 14.0 * strikeCoreIdx));
                    } else {
                        escortIdx++;
                        int pair = (escortIdx + 1) / 2;
                        double sign = (escortIdx % 2 == 1) ? 1.0 : -1.0;
                        // Forward-swept SEAD/escort screen ahead of the strike core!
                        out.add(new SlotOffset(42.0 - (pair - 1) * 22.0, sign * (52.0 + (pair - 1) * 28.0), 20.0 + (escortIdx - 1) * 8.0, true));
                    }
                }
                case GUNSHIP_DRONE_ESCORT -> {
                    int pair = (rank + 1) / 2;
                    double sign = (rank % 2 == 1) ? 1.0 : -1.0;
                    out.add(new SlotOffset(-32.0 - (pair - 1) * 22.0, sign * (55.0 + (pair - 1) * 24.0), 18.0 + (rank - 1) * 10.0));
                }
                case NUCLEAR_STRIKE_ESCORT -> {
                    int pair = (rank + 1) / 2;
                    double sign = (rank % 2 == 1) ? 1.0 : -1.0;
                    // Escorts cruise on forward-swept flanks (+44m ahead, ±54m wide, +16m above Q-5)
                    out.add(new SlotOffset(44.0 - (pair - 1) * 20.0, sign * (54.0 + (pair - 1) * 26.0), 16.0 + (rank - 1) * 8.0, true));
                }
            }
        }
        return out;
    }

    /** Backwards-compatible single-slot lookup for tests and external callers. */
    public static SlotOffset slotOffsetFor(Shape shape, Role role, int followerRank) {
        if (followerRank <= 0) return new SlotOffset(0, 0, 0);
        List<MemberState> dummy = new ArrayList<>(followerRank);
        for (int i = 1; i <= followerRank; i++) {
            dummy.add(new MemberState(UUID.randomUUID(), i, role, true, 0, 0, 0, 1, 0, -90, 1.8, 2.4, 520));
        }
        return buildSlotTemplates(shape, dummy).get(followerRank - 1);
    }

    /**
     * Beard & McLain Orbit Vector Field (OVF).
     */
    public static double[] orbitVectorFieldAim(
            double x, double z,
            double cx, double cz,
            double radius,
            int orbitDir,
            double lookAheadDist) {
        double dx = x - cx;
        double dz = z - cz;
        double d = Math.hypot(dx, dz);
        if (d < 1.0) {
            dx = radius;
            dz = 0.0;
            d = radius;
        }
        double phi = Math.atan2(dz, dx);
        double approachAngle = phi + orbitDir * (Math.PI * 0.5 + Math.atan(ORBIT_VECTOR_GAIN * (d - radius) / radius));
        return new double[]{
                x + Math.cos(approachAngle) * lookAheadDist,
                z + Math.sin(approachAngle) * lookAheadDist,
                approachAngle
        };
    }

    /**
     * Advances a formation by one server tick and produces guidance commands for all airborne members.
     */
    public Map<UUID, GuidanceCommand> step(UUID formationId, long tick, List<MemberState> allMembers) {
        Formation f = formations.get(formationId);
        if (f == null || allMembers.isEmpty()) {
            return Map.of();
        }

        List<MemberState> sorted = new ArrayList<>(allMembers);
        sorted.sort(Comparator.comparingInt(MemberState::slot));

        List<MemberState> airborne = new ArrayList<>();
        for (MemberState m : sorted) {
            if (m.airborne) airborne.add(m);
        }
        if (airborne.isEmpty()) {
            return Map.of();
        }

        if (f.firstAirborneTick < 0) {
            f.firstAirborneTick = tick;
            f.stageStartTick = tick;
        }

        f.shape = selectShape(sorted);
        MemberState leader = electLeader(f, airborne);
        f.leaderId = leader.id;

        if (f.stage == Stage.RTB_READY) {
            return buildReleaseCommands(airborne, leader, f);
        }

        if (f.stage == Stage.REJOIN) {
            return computeRejoinCommands(f, tick, airborne, leader, computeFormationCruiseSpeed(airborne));
        }

        if (f.stage == Stage.RELEASED) {
            if (f.shape == Shape.NUCLEAR_STRIKE_ESCORT && !f.nukeReleased) {
                return computeNuclearTerminalCommands(f, tick, airborne, leader);
            }
            return buildReleaseCommands(airborne, leader, f);
        }

        if (sorted.size() <= 1 && f.expectedMembers <= 1) {
            f.stage = Stage.RELEASED;
            return buildReleaseCommands(airborne, leader, f);
        }

        double formationSpeed = computeFormationCruiseSpeed(airborne);

        // Stage 1: RENDEZVOUS
        if (f.stage == Stage.RENDEZVOUS) {
            boolean allAirborne = airborne.size() >= sorted.size();
            long elapsed = tick - f.firstAirborneTick;
            boolean timedOut = elapsed >= RENDEZVOUS_TIMEOUT_TICKS;

            int joinedCount = 0;
            for (MemberState m : airborne) {
                double distToCenter = Math.hypot(m.x - f.rendezvous.centerX, m.z - f.rendezvous.centerZ);
                if (distToCenter <= f.rendezvous.radius + JOIN_RADIAL_TOLERANCE) {
                    joinedCount++;
                }
            }
            boolean allJoined = joinedCount >= airborne.size();

            double bearingToTarget = headingFromVec(f.targetX - leader.x, f.targetZ - leader.z);
            double leaderHeading = velocityHeading(leader);
            double headingDiff = Math.abs(wrapDegrees(bearingToTarget - leaderHeading));
            boolean tangentAligned = headingDiff <= BREAKOUT_HEADING_TOL_DEG;

            boolean readyToBreakout = (allAirborne && allJoined && tangentAligned)
                    || (timedOut && (allJoined || elapsed >= RENDEZVOUS_TIMEOUT_TICKS + 120));

            double leaderDistTarget = Math.hypot(f.targetX - leader.x, f.targetZ - leader.z);
            double minRelease = computeReleaseDistance(f, airborne);
            if (leaderDistTarget <= minRelease && allAirborne) {
                f.stage = Stage.RELEASED;
                return buildReleaseCommands(airborne, leader, f);
            }

            if (readyToBreakout) {
                f.stage = Stage.INGRESS;
                f.stageStartTick = tick;
                f.lastAssignmentLeader = null; // Compute fresh min-cost slot mapping upon breakout!
            } else {
                return computeRendezvousCommands(f, airborne, leader, formationSpeed);
            }
        }

        // Stage 2: INGRESS (Leader-Follower Formation Flight to Target Perimeter)
        double leaderDistToTarget = Math.hypot(f.targetX - leader.x, f.targetZ - leader.z);
        double releaseDist = computeReleaseDistance(f, airborne);
        if (f.shape == Shape.NUCLEAR_STRIKE_ESCORT && !f.standby && leaderDistToTarget <= NUKE_DECOY_TRIGGER_DIST) {
            // Enter coordinated nuclear terminal phase: escorts dive ahead as SEAD decoys & evade blast,
            // while Q-5 releases to its low-altitude toss-bombing script once within releaseDist.
            return computeNuclearTerminalCommands(f, tick, airborne, leader);
        }
        if (leaderDistToTarget <= releaseDist) {
            f.stage = Stage.RELEASED;
            f.stageStartTick = tick;
            return buildReleaseCommands(airborne, leader, f);
        }

        return computeIngressCommands(f, tick, airborne, leader, formationSpeed, leaderDistToTarget, releaseDist);
    }

    public FormationSnapshot snapshot(UUID formationId, long tick, List<MemberState> allMembers) {
        Formation f = formations.get(formationId);
        if (f == null) return null;
        int airborneCount = 0;
        int joinedCount = 0;
        for (MemberState m : allMembers) {
            if (!m.airborne) continue;
            airborneCount++;
            if (Math.hypot(m.x - f.rendezvous.centerX, m.z - f.rendezvous.centerZ)
                    <= f.rendezvous.radius + JOIN_RADIAL_TOLERANCE) {
                joinedCount++;
            }
        }
        long elapsed = f.firstAirborneTick < 0 ? 0 : (tick - f.firstAirborneTick);
        return new FormationSnapshot(
                f.formationId, f.stage, f.shape, f.leaderId, f.rendezvous,
                f.targetX, f.targetY, f.targetZ,
                Math.max(f.expectedMembers, allMembers.size()),
                airborneCount, joinedCount, elapsed);
    }

    private static int leaderPriority(Role role) {
        // Transport > Gunship > Bomber > CAS > Strike > Fighter > Drone
        // Ensures slower/core mission aircraft set the formation pace so escorts never outrun them.
        return switch (role) {
            case NUKE_STRIKER -> -1;
            case TRANSPORT -> 0;
            case GUNSHIP -> 1;
            case BOMBER -> 2;
            case CAS -> 3;
            case STRIKE -> 4;
            case FIGHTER -> 5;
            case DRONE -> 6;
        };
    }

    private static MemberState electLeader(Formation f, List<MemberState> airborne) {
        // 1. Respect explicit commander-pinned leader if still airborne
        if (f.pinnedLeaderId != null) {
            for (MemberState m : airborne) {
                if (m.id.equals(f.pinnedLeaderId)) return m;
            }
            f.pinnedLeaderId = null; // Pinned leader lost; fall back to automatic succession
        }

        // 2. Find highest-priority role currently airborne
        int bestPri = Integer.MAX_VALUE;
        for (MemberState m : airborne) {
            bestPri = Math.min(bestPri, leaderPriority(m.role));
        }

        // 3. Keep existing leader if it still has the highest-priority role
        if (f.leaderId != null) {
            for (MemberState m : airborne) {
                if (m.id.equals(f.leaderId) && leaderPriority(m.role) == bestPri) {
                    return m;
                }
            }
        }

        // 4. Otherwise pick lowest-slot member among highest-priority role
        for (MemberState m : airborne) {
            if (leaderPriority(m.role) == bestPri) return m;
        }
        return airborne.get(0);
    }

    private static double computeFormationCruiseSpeed(List<MemberState> airborne) {
        double minCruise = Double.POSITIVE_INFINITY;
        for (MemberState m : airborne) {
            minCruise = Math.min(minCruise, m.preferredCruiseSpeed);
        }
        return Double.isFinite(minCruise) ? Math.max(1.25, minCruise) : 1.75;
    }

    private static double computeReleaseDistance(Formation f, List<MemberState> airborne) {
        if (f.standby) return 300.0;
        double dist = 540.0;
        for (MemberState m : airborne) {
            dist = Math.max(dist, m.releaseDist);
        }
        return dist;
    }

    private static Map<UUID, GuidanceCommand> buildReleaseCommands(
            List<MemberState> airborne, MemberState leader, Formation f) {
        Map<UUID, GuidanceCommand> out = new LinkedHashMap<>();
        for (MemberState m : airborne) {
            out.put(m.id, new GuidanceCommand(
                    m.id, f.stage, m.id.equals(leader.id),
                    f.targetX, f.targetY + 90.0, f.targetZ,
                    m.preferredCruiseSpeed, 14.0, true));
        }
        return out;
    }

    /**
     * Dedicated Nuclear Strike Escort terminal choreography (交接11 战术 1):
     * 1. Escorts break ahead at full afterburner, diving to decoy altitude (targetY + 34m) ahead of Q-5,
     *    dumping decoy flares to draw AA fire and suppress defenses (SEAD_DECOY_DIVE).
     * 2. Before Q-5 enters its toss window (or once escort reaches <= 230m from ground zero),
     *    escorts bank sharply off-axis (±170m) and climb to safe high altitude (BLAST_EVADE).
     * 3. Q-5 releases to its dedicated low-altitude toss-bombing controller once within releaseDist (~520m).
     */
    private static Map<UUID, GuidanceCommand> computeNuclearTerminalCommands(
            Formation f, long tick, List<MemberState> airborne, MemberState leader) {
        Map<UUID, GuidanceCommand> out = new LinkedHashMap<>();
        double lToTgtX = f.targetX - leader.x;
        double lToTgtZ = f.targetZ - leader.z;
        double lDist = Math.hypot(lToTgtX, lToTgtZ);
        double ax = lDist > 1.0 ? lToTgtX / lDist : 1.0;
        double az = lDist > 1.0 ? lToTgtZ / lDist : 0.0;
        double rx = -az;
        double rz = ax;

        double releaseDist = Math.max(460.0, leader.releaseDist);
        boolean q5ShouldRelease = lDist <= releaseDist;
        if (q5ShouldRelease) {
            f.stage = Stage.RELEASED;
        }

        // Leader (Q-5): either still closing at high speed or handed off to CasFlightDirector.q5Nuke()
        out.put(leader.id, new GuidanceCommand(
                leader.id, f.stage, true,
                f.targetX, Math.max(f.targetY + 42.0, leader.y - 4.0), f.targetZ,
                leader.preferredCruiseSpeed, 16.0, q5ShouldRelease, EscortTactic.NONE, lDist <= 380.0));

        int escortIdx = 0;
        for (MemberState m : airborne) {
            if (m.id.equals(leader.id)) continue;
            escortIdx++;
            double sideSign = (escortIdx % 2 == 1) ? 1.0 : -1.0;
            double mDist = Math.hypot(f.targetX - m.x, f.targetZ - m.z);

            EscortTactic cur = f.escortTactics.getOrDefault(m.id, EscortTactic.SEAD_DECOY_DIVE);
            if (cur == EscortTactic.SEAD_DECOY_DIVE
                    && (mDist <= NUKE_BLAST_EVADE_RADIUS || lDist <= NUKE_TOSS_WINDOW_DIST)) {
                cur = EscortTactic.BLAST_EVADE;
            }
            f.escortTactics.put(m.id, cur);

            double[] sep = separationNudge(m, airborne);
            if (cur == EscortTactic.SEAD_DECOY_DIVE) {
                // Race ahead of Q-5 at ultra-low decoy altitude (+34m AGL) with decoy flares!
                double decoyAlt = f.targetY + 34.0 + (escortIdx - 1) * 10.0;
                double aimX = f.targetX + rx * (sideSign * 42.0) + sep[0];
                double aimZ = f.targetZ + rz * (sideSign * 42.0) + sep[2];
                out.put(m.id, new GuidanceCommand(
                        m.id, Stage.INGRESS, false,
                        aimX, decoyAlt + sep[1], aimZ,
                        Math.min(m.maxSpeed, 2.45), 18.0, false,
                        EscortTactic.SEAD_DECOY_DIVE, true));
            } else {
                // BLAST_EVADE: sharp lateral breakaway + high climb away from ground zero toward home vector
                double awayX = f.homeX - f.targetX;
                double awayZ = f.homeZ - f.targetZ;
                double awayLen = Math.hypot(awayX, awayZ);
                double hx = awayLen > 1.0 ? awayX / awayLen : -ax;
                double hz = awayLen > 1.0 ? awayZ / awayLen : -az;
                double evadeAlt = Math.max(f.targetY + 125.0, f.rendezvous.baseAltitude + escortIdx * 12.0);
                double safeX = f.targetX + hx * NUKE_REJOIN_SAFE_DIST + rx * (sideSign * 220.0) + sep[0];
                double safeZ = f.targetZ + hz * NUKE_REJOIN_SAFE_DIST + rz * (sideSign * 220.0) + sep[2];
                out.put(m.id, new GuidanceCommand(
                        m.id, Stage.INGRESS, false,
                        safeX, evadeAlt + sep[1], safeZ,
                        Math.min(m.maxSpeed, 2.40), 22.0, false,
                        EscortTactic.BLAST_EVADE, mDist <= 420.0));
            }
        }
        return out;
    }

    /**
     * Post-drop high-altitude REJOIN (交接11 战术 1 Step 3):
     * Q-5 climbs out toward home airport at safe high altitude while escorts smoothly reform on its wings.
     * Once all surviving escorts are within 140m of their rejoin slots (or timeout), transitions to RTB_READY.
     */
    private static Map<UUID, GuidanceCommand> computeRejoinCommands(
            Formation f, long tick, List<MemberState> airborne, MemberState leader, double formationSpeed) {
        Map<UUID, GuidanceCommand> out = new LinkedHashMap<>();
        double toHomeX = f.homeX - leader.x;
        double toHomeZ = f.homeZ - leader.z;
        double toHomeLen = Math.hypot(toHomeX, toHomeZ);
        double hx = toHomeLen > 1.0 ? toHomeX / toHomeLen : -1.0;
        double hz = toHomeLen > 1.0 ? toHomeZ / toHomeLen : 0.0;
        double rx = -hz;
        double rz = hx;

        double rejoinAlt = Math.max(f.targetY + 130.0, f.rendezvous.baseAltitude + 20.0);
        long elapsed = tick - f.stageStartTick;

        boolean allRejoined = true;
        int rank = 0;
        for (MemberState m : airborne) {
            if (m.id.equals(leader.id)) continue;
            rank++;
            double sign = (rank % 2 == 1) ? 1.0 : -1.0;
            double sx = leader.x - hx * 35.0 + rx * (sign * 48.0);
            double sz = leader.z - hz * 35.0 + rz * (sign * 48.0);
            if (Math.hypot(m.x - sx, m.z - sz) > 130.0) {
                allRejoined = false;
            }
        }

        if ((allRejoined && elapsed >= 100L) || elapsed >= NUKE_REJOIN_TIMEOUT_TICKS || toHomeLen <= 550.0) {
            f.stage = Stage.RTB_READY;
            return buildReleaseCommands(airborne, leader, f);
        }

        // Leader climbs out toward home at slightly reduced pace so escorts catch up cleanly
        double leaderSpd = allRejoined ? formationSpeed : formationSpeed * 0.88;
        out.put(leader.id, new GuidanceCommand(
                leader.id, Stage.REJOIN, true,
                leader.x + hx * 160.0, rejoinAlt, leader.z + hz * 160.0,
                leaderSpd, 18.0, false, EscortTactic.REJOIN_CLIMB, elapsed < 40L));

        rank = 0;
        for (MemberState m : airborne) {
            if (m.id.equals(leader.id)) continue;
            rank++;
            double sign = (rank % 2 == 1) ? 1.0 : -1.0;
            double slotX = leader.x - hx * 35.0 + rx * (sign * 48.0);
            double slotZ = leader.z - hz * 35.0 + rz * (sign * 48.0);
            double slotY = rejoinAlt + rank * 10.0;
            double[] sep = separationNudge(m, airborne);

            double ex = slotX - m.x;
            double ez = slotZ - m.z;
            double errAlong = ex * hx + ez * hz;
            double cmdSpd = clamp(leaderSpd + errAlong * 0.015, leaderSpd * 0.80, Math.min(m.maxSpeed, 2.40));

            out.put(m.id, new GuidanceCommand(
                    m.id, Stage.REJOIN, false,
                    slotX + hx * 65.0 + sep[0], slotY + sep[1], slotZ + hz * 65.0 + sep[2],
                    cmdSpd, 18.0, false, EscortTactic.REJOIN_CLIMB, elapsed < 35L));
        }
        return out;
    }

    private static Map<UUID, GuidanceCommand> computeRendezvousCommands(
            Formation f, List<MemberState> airborne, MemberState leader, double formationSpeed) {
        Map<UUID, GuidanceCommand> out = new LinkedHashMap<>();
        RendezvousZone rz = f.rendezvous;
        double leaderPhi = Math.atan2(leader.z - rz.centerZ, leader.x - rz.centerX);

        int rank = 0;
        for (MemberState m : airborne) {
            boolean isLeader = m.id.equals(leader.id);
            int altRank = isLeader ? 0 : ++rank;
            double desiredAlt = rz.baseAltitude + (altRank % 5) * 12.0;

            double[] ovf = orbitVectorFieldAim(
                    m.x, m.z, rz.centerX, rz.centerZ, rz.radius, rz.orbitDir, 80.0);
            double dist = Math.hypot(m.x - rz.centerX, m.z - rz.centerZ);

            double cmdSpeed = formationSpeed;
            if (!isLeader) {
                if (dist > rz.radius + 70.0) {
                    cmdSpeed = Math.min(m.maxSpeed, formationSpeed * 1.24);
                } else {
                    double myPhi = Math.atan2(m.z - rz.centerZ, m.x - rz.centerX);
                    double targetPhi = leaderPhi - rz.orbitDir * (altRank * 0.28);
                    double phaseErr = wrapRadians((targetPhi - myPhi) * rz.orbitDir);
                    double speedAdjust = clamp(phaseErr * 0.35, -0.22, 0.28);
                    cmdSpeed = clamp(formationSpeed + speedAdjust,
                            formationSpeed * 0.85, Math.min(m.maxSpeed, formationSpeed * 1.25));
                }
            } else {
                cmdSpeed = formationSpeed * 0.94;
            }

            double[] sep = separationNudge(m, airborne);
            out.put(m.id, new GuidanceCommand(
                    m.id, Stage.RENDEZVOUS, isLeader,
                    ovf[0] + sep[0], desiredAlt + sep[1], ovf[1] + sep[2],
                    cmdSpeed, 15.0, false));
        }
        return out;
    }

    private static Map<UUID, GuidanceCommand> computeIngressCommands(
            Formation f, long tick, List<MemberState> airborne, MemberState leader,
            double formationSpeed, double leaderDistToTarget, double releaseDist) {
        Map<UUID, GuidanceCommand> out = new LinkedHashMap<>();

        // Leader local frame (f = forward, r = right)
        double spd = Math.hypot(leader.vx, leader.vz);
        double fx, fz;
        if (spd > 0.15) {
            fx = leader.vx / spd;
            fz = leader.vz / spd;
        } else {
            double rad = Math.toRadians(leader.headingDeg);
            fx = -Math.sin(rad);
            fz = Math.cos(rad);
        }
        double rx = -fz;
        double rz = fx;

        // Recompute Hungarian min-cost slot assignment only when leader or active follower roster changes
        List<MemberState> followers = new ArrayList<>();
        int rosterHash = 1;
        for (MemberState m : airborne) {
            if (m.id.equals(leader.id) || f.preReleasedMembers.contains(m.id)) continue;
            followers.add(m);
            rosterHash = 31 * rosterHash + m.id.hashCode();
        }
        if (!leader.id.equals(f.lastAssignmentLeader) || rosterHash != f.lastAssignmentRosterHash) {
            reassignSlotsHungarian(f, tick, leader, fx, fz, rx, rz, followers);
            f.lastAssignmentLeader = leader.id;
            f.lastAssignmentRosterHash = rosterHash;
        }

        double cruiseAlt = f.rendezvous.baseAltitude;
        double toTgtX = f.targetX - leader.x;
        double toTgtZ = f.targetZ - leader.z;
        double toTgtLen = Math.hypot(toTgtX, toTgtZ);
        double lAimX = toTgtLen > 1.0 ? leader.x + (toTgtX / toTgtLen) * 140.0 : f.targetX;
        double lAimZ = toTgtLen > 1.0 ? leader.z + (toTgtZ / toTgtLen) * 140.0 : f.targetZ;

        // During large mid-flight retarget turns (>25 deg heading change), leader eases to 88% speed
        // so outer-wing followers can turn cleanly without lagging far behind.
        double targetBearing = headingFromVec(toTgtX, toTgtZ);
        double turnErrDeg = Math.abs(wrapDegrees(targetBearing - velocityHeading(leader)));

        double maxLag = 0.0;
        for (MemberState m : followers) {
            double lag = (leader.x - m.x) * fx + (leader.z - m.z) * fz;
            if (lag > maxLag) maxLag = lag;
        }
        double leaderSpeed = formationSpeed;
        if (turnErrDeg > 25.0) {
            leaderSpeed = formationSpeed * 0.88;
        } else if (maxLag > 110.0) {
            leaderSpeed = formationSpeed * 0.90;
        }

        out.put(leader.id, new GuidanceCommand(
                leader.id, Stage.INGRESS, true,
                lAimX, cruiseAlt, lAimZ,
                leaderSpeed, 14.0, false));

        for (MemberState m : airborne) {
            if (m.id.equals(leader.id)) continue;

            // Already pre-released forward SEAD escorts stay released
            if (f.preReleasedMembers.contains(m.id)) {
                out.put(m.id, new GuidanceCommand(
                        m.id, Stage.RELEASED, false,
                        f.targetX, f.targetY + 90.0, f.targetZ,
                        m.preferredCruiseSpeed, 14.0, true));
                continue;
            }

            SlotOffset off = currentSlotOffset(f, m.id, tick);

            // In STRIKE_PACKAGE_ESCORT, forward SEAD escorts break off early (~220m before main release)
            // to sprint ahead and suppress air defenses before the strike core arrives!
            if (!f.standby && off.forwardEscort && leaderDistToTarget <= releaseDist + SEAD_PRE_RELEASE_EXTRA_DIST) {
                f.preReleasedMembers.add(m.id);
                out.put(m.id, new GuidanceCommand(
                        m.id, Stage.RELEASED, false,
                        f.targetX, f.targetY + 90.0, f.targetZ,
                        m.maxSpeed, 16.0, true));
                continue;
            }

            double slotX = leader.x + fx * off.along + rx * off.side;
            double slotZ = leader.z + fz * off.along + rz * off.side;
            double slotY = Math.max(cruiseAlt + off.altOffset, leader.y + off.altOffset);

            double ex = slotX - m.x;
            double ez = slotZ - m.z;
            double errAlong = ex * fx + ez * fz;
            double errCross = ex * rx + ez * rz;

            double[] sep = separationNudge(m, airborne);

            double lookAhead = clamp(55.0 + Math.abs(errCross) * 0.35, 45.0, 110.0);
            double aimX = slotX + fx * lookAhead + sep[0];
            double aimZ = slotZ + fz * lookAhead + sep[2];
            double aimY = slotY + sep[1];

            double speedDelta = errAlong * 0.012;
            double minAllowed = Math.max(1.10, leaderSpeed * 0.78);
            double maxAllowed = Math.min(m.maxSpeed, leaderSpeed * 1.38);
            double cmdSpeed = clamp(leaderSpeed + speedDelta, minAllowed, maxAllowed);

            out.put(m.id, new GuidanceCommand(
                    m.id, Stage.INGRESS, false,
                    aimX, aimY, aimZ,
                    cmdSpeed, 15.0, false));
        }

        return out;
    }

    /**
     * Reassigns follower slots using the Hungarian algorithm (min-cost bipartite matching) over
     * horizontal distance^2 + altitude delta + role mismatch, then initiates a 60-tick smoothstep blend
     * from each aircraft's current relative offset so leader switches never cause crossing collisions or teleports.
     */
    private static void reassignSlotsHungarian(
            Formation f, long tick, MemberState leader,
            double fx, double fz, double rx, double rz,
            List<MemberState> followers) {
        int n = followers.size();
        if (n == 0) return;

        List<SlotOffset> templates = buildSlotTemplates(f.shape, followers);
        double[][] cost = new double[n][n];
        for (int i = 0; i < n; i++) {
            MemberState m = followers.get(i);
            double curAlong = (m.x - leader.x) * fx + (m.z - leader.z) * fz;
            double curSide = (m.x - leader.x) * rx + (m.z - leader.z) * rz;
            double curAlt = m.y - leader.y;
            for (int j = 0; j < n; j++) {
                SlotOffset s = templates.get(j);
                double da = curAlong - s.along;
                double ds = curSide - s.side;
                double dh = curAlt - s.altOffset;
                // Role affinity penalty: keep transports in transport trail slots, fighters in escort slots
                double rolePenalty = 0.0;
                boolean slotIsTrail = (f.shape == Shape.TRANSPORT_ESCORT || f.shape == Shape.MULTI_TRANSPORT_ESCORT)
                        && Math.abs(s.side) < 1.0;
                if (m.role == Role.TRANSPORT && !slotIsTrail && (f.shape == Shape.TRANSPORT_ESCORT || f.shape == Shape.MULTI_TRANSPORT_ESCORT)) {
                    rolePenalty = 1_000_000.0;
                } else if (m.role != Role.TRANSPORT && slotIsTrail) {
                    rolePenalty = 1_000_000.0;
                }
                if (f.shape == Shape.STRIKE_PACKAGE_ESCORT) {
                    boolean isCoreRole = (m.role == Role.BOMBER || m.role == Role.CAS);
                    if (isCoreRole && s.forwardEscort) rolePenalty = 1_000_000.0;
                    if (!isCoreRole && !s.forwardEscort) rolePenalty = 1_000_000.0;
                }
                cost[i][j] = da * da + ds * ds + 4.0 * dh * dh + rolePenalty;
            }
        }

        int[] match = hungarian(cost);
        for (int i = 0; i < n; i++) {
            MemberState m = followers.get(i);
            SlotOffset next = templates.get(match[i]);
            SlotOffset prev = f.assignedSlots.get(m.id);
            if (prev == null) {
                // Start blending from current actual relative offset (clamped for stability)
                double curAlong = clamp((m.x - leader.x) * fx + (m.z - leader.z) * fz, -160, 120);
                double curSide = clamp((m.x - leader.x) * rx + (m.z - leader.z) * rz, -160, 160);
                double curAlt = clamp(m.y - leader.y, -20, 80);
                prev = new SlotOffset(curAlong, curSide, curAlt, next.forwardEscort);
            }
            f.assignedSlots.put(m.id, next);
            f.slotBlends.put(m.id, new SlotBlend(prev, next, tick));
        }
    }

    private static SlotOffset currentSlotOffset(Formation f, UUID memberId, long tick) {
        SlotBlend blend = f.slotBlends.get(memberId);
        if (blend != null) {
            return blend.sample(tick);
        }
        return f.assignedSlots.getOrDefault(memberId, new SlotOffset(-30.0, 35.0, 8.0));
    }

    /**
     * Classic O(n^3) Hungarian algorithm for square min-cost assignment.
     * Returns assignment array where result[row] = assigned column.
     */
    public static int[] hungarian(double[][] cost) {
        int n = cost.length;
        double[] u = new double[n + 1];
        double[] v = new double[n + 1];
        int[] p = new int[n + 1];
        int[] way = new int[n + 1];

        for (int i = 1; i <= n; i++) {
            p[0] = i;
            int j0 = 0;
            double[] minv = new double[n + 1];
            Arrays.fill(minv, Double.POSITIVE_INFINITY);
            boolean[] used = new boolean[n + 1];
            do {
                used[j0] = true;
                int i0 = p[j0];
                double delta = Double.POSITIVE_INFINITY;
                int j1 = 0;
                for (int j = 1; j <= n; j++) {
                    if (!used[j]) {
                        double cur = cost[i0 - 1][j - 1] - u[i0] - v[j];
                        if (cur < minv[j]) {
                            minv[j] = cur;
                            way[j] = j0;
                        }
                        if (minv[j] < delta) {
                            delta = minv[j];
                            j1 = j;
                        }
                    }
                }
                for (int j = 0; j <= n; j++) {
                    if (used[j]) {
                        u[p[j]] += delta;
                        v[j] -= delta;
                    } else {
                        minv[j] -= delta;
                    }
                }
                j0 = j1;
            } while (p[j0] != 0);
            do {
                int j1 = way[j0];
                p[j0] = p[j1];
                j0 = j1;
            } while (j0 != 0);
        }

        int[] result = new int[n];
        for (int j = 1; j <= n; j++) {
            if (p[j] > 0) result[p[j] - 1] = j - 1;
        }
        return result;
    }

    private static double[] separationNudge(MemberState m, List<MemberState> airborne) {
        double sepX = 0.0, sepY = 0.0, sepZ = 0.0;
        for (MemberState other : airborne) {
            if (other.id.equals(m.id)) continue;
            double odx = m.x - other.x;
            double odz = m.z - other.z;
            double ody = m.y - other.y;
            double hDist = Math.hypot(odx, odz);
            if (hDist < MIN_SEPARATION_H && Math.abs(ody) < MIN_SEPARATION_V) {
                double push = (MIN_SEPARATION_H - hDist) / MIN_SEPARATION_H;
                if (hDist > 0.1) {
                    sepX += (odx / hDist) * push * 38.0;
                    sepZ += (odz / hDist) * push * 38.0;
                }
                double vSign = Math.abs(ody) > 0.2 ? Math.signum(ody) : (m.slot >= other.slot ? 1.0 : -1.0);
                sepY += vSign * push * 14.0;
            }
        }
        return new double[]{sepX, sepY, sepZ};
    }

    public static double headingFromVec(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static double velocityHeading(MemberState m) {
        return Math.hypot(m.vx, m.vz) > 0.1 ? headingFromVec(m.vx, m.vz) : m.headingDeg;
    }

    public static double wrapDegrees(double deg) {
        double d = deg % 360.0;
        if (d >= 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    public static double wrapRadians(double rad) {
        double r = rad % (Math.PI * 2.0);
        if (r >= Math.PI) r -= Math.PI * 2.0;
        if (r < -Math.PI) r += Math.PI * 2.0;
        return r;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
