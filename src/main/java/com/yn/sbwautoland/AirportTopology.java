package com.yn.sbwautoland;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 100% generic airport topology analyzer (交接17 Section IV.B & IV.C).
 * Automatically discovers at airport initialization without any hardcoded airport names:
 * 1. Crossing / V-converging (< 30m) runway conflict groups (Union-Find)
 * 2. Blind-end / no-parallel-taxiway (backtrack-only) runways (BFS)
 * 3. Single-lane dead-end narrow corridors / civilian piers (iterative leaf peeling)
 * 4. Per-corridor stand depth ordering from corridor mouth (prevents dead-end inversion jams)
 */
public final class AirportTopology {
    public static final double CONVERGING_CONFLICT_GAP_METERS = 30.0;

    public record Corridor(String id, TaxiwayGraph.Point mouth, Set<TaxiwayGraph.Edge> edges,
                           Map<String, Double> standDepthFromMouth) {
        public boolean containsEdge(TaxiwayGraph.Edge e) {
            return e != null && edges.contains(e);
        }

        public boolean containsStand(String standId) {
            return standId != null && standDepthFromMouth.containsKey(standId);
        }

        public double depthOfStand(String standId) {
            return standDepthFromMouth.getOrDefault(standId, Double.POSITIVE_INFINITY);
        }
    }

    public record RunwayInfo(String runwayId, int conflictGroupId, boolean endAReachable,
                             boolean endBReachable, boolean hasParallelTaxiway, boolean backtrackOnly,
                             double holdAltOffset) {}

    private final Map<String, RunwayInfo> runwayInfos;
    private final Map<String, Map<String, Double>> runwaySeparations;
    private final List<Corridor> corridors;
    private final Map<TaxiwayGraph.Edge, Corridor> edgeToCorridor;
    private final Map<String, Corridor> standToCorridor;
    private final Map<TaxiwayGraph.Edge, String> edgeCrossesRunway;

    private AirportTopology(Map<String, RunwayInfo> runwayInfos, Map<String, Map<String, Double>> runwaySeparations,
                            List<Corridor> corridors,
                            Map<TaxiwayGraph.Edge, Corridor> edgeToCorridor,
                            Map<String, Corridor> standToCorridor,
                            Map<TaxiwayGraph.Edge, String> edgeCrossesRunway) {
        this.runwayInfos = Collections.unmodifiableMap(runwayInfos);
        this.runwaySeparations = Map.copyOf(runwaySeparations);
        this.corridors = Collections.unmodifiableList(corridors);
        this.edgeToCorridor = Collections.unmodifiableMap(edgeToCorridor);
        this.standToCorridor = Collections.unmodifiableMap(standToCorridor);
        this.edgeCrossesRunway = Collections.unmodifiableMap(edgeCrossesRunway);
    }

    public static AirportTopology analyze(AirportConfig.Airport airport) {
        if (airport == null) {
            return new AirportTopology(Map.of(), Map.of(), List.of(), Map.of(), Map.of(), Map.of());
        }
        List<AirportConfig.Airport.Runway> runways = airport.runways();
        int n = runways.size();
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) parent[i] = i;

        RunwayTower.RunwayGeometry[] geoms = new RunwayTower.RunwayGeometry[n];
        for (int i = 0; i < n; i++) {
            geoms[i] = RunwayTower.RunwayGeometry.from(airport, runways.get(i));
        }

        // Precompute pairwise planning separation (ground + extended airspace convergence) and conflict groups.
        Map<String, Map<String, Double>> separations = new HashMap<>();
        boolean[][] airspaceConflict = new boolean[n][n];
        for (int i = 0; i < n; i++) {
            Map<String, Double> row = new HashMap<>();
            for (int j = 0; j < n; j++) {
                double gap = runwayGap(geoms[i], geoms[j]);
                double alignment = Math.abs(geoms[i].endA().fwdX() * geoms[j].endA().fwdX()
                        + geoms[i].endA().fwdZ() * geoms[j].endA().fwdZ());
                boolean converges = i != j && airspaceRaysConverge(geoms[i], geoms[j]);
                if (converges) airspaceConflict[i][j] = true;
                double separation = i == j ? 0.0
                        : (gap < CONVERGING_CONFLICT_GAP_METERS || converges) ? 10.0
                        : gap < 200.0 && alignment >= Math.cos(Math.toRadians(5.0)) ? 5.0 : 0.0;
                row.put(runways.get(j).id, separation);
                if (i < j && gap < CONVERGING_CONFLICT_GAP_METERS) union(parent, i, j);
            }
            separations.put(runways.get(i).id, Map.copyOf(row));
        }
        Map<Integer, Integer> rootToGroup = new HashMap<>();
        int nextGroup = 0;
        int[] groupIds = new int[n];
        for (int i = 0; i < n; i++) {
            int r = find(parent, i);
            Integer g = rootToGroup.get(r);
            if (g == null) {
                g = nextGroup++;
                rootToGroup.put(r, g);
            }
            groupIds[i] = g;
        }

        TaxiwayGraph graph = airport.taxiwayGraph();
        Map<String, RunwayInfo> infoMap = new HashMap<>();
        double[] assignedHoldAlts = new double[n];
        for (int i = 0; i < n; i++) {
            AirportConfig.Airport.Runway rw = runways.get(i);
            RunwayTower.RunwayGeometry geom = geoms[i];
            boolean endAReach = true;
            boolean endBReach = geom.bidirectional();
            boolean hasParallel = true;

            if (graph != null) {
                List<TaxiwayGraph.Point> connectors = findRunwayTaxiConnectors(graph, rw.id);
                hasParallel = hasNonRunwayBypassBetweenConnectors(graph, geom, connectors);
                endAReach = !connectors.isEmpty();
                endBReach = geom.bidirectional();
            }
            boolean backtrackOnly = !hasParallel;

            // Patch 2 (graph-colored multi-runway airspace separation): ensure no two close (<320m)
            // or airspace-converging runways ever share the same holding altitude!
            int rank = 0;
            while (true) {
                double candAlt = rw.holdAltitude + rank * 15.0;
                boolean clash = false;
                for (int j = 0; j < i; j++) {
                    double sep = runwayCenterSeparation(geoms[i], geoms[j]);
                    if ((sep < 320.0 || airspaceConflict[i][j]) && Math.abs(candAlt - assignedHoldAlts[j]) < 14.0) {
                        clash = true;
                        break;
                    }
                }
                if (!clash) break;
                rank++;
            }
            double holdAltOffset = rank * 15.0;
            assignedHoldAlts[i] = rw.holdAltitude + holdAltOffset;

            infoMap.put(rw.id, new RunwayInfo(rw.id, groupIds[i], endAReach, endBReach,
                    hasParallel, backtrackOnly, holdAltOffset));
        }

        // 2. Auto-detect narrow single-lane dead-end corridors (e.g. civilian piers / dead-end taxiways)
        List<Corridor> corridorList = new ArrayList<>();
        Map<TaxiwayGraph.Edge, Corridor> edgeMap = new HashMap<>();
        Map<String, Corridor> standMap = new HashMap<>();
        Map<TaxiwayGraph.Edge, String> crossesMap = new HashMap<>();
        if (graph != null) {
            detectDeadEndCorridors(airport, graph, corridorList, edgeMap, standMap);
            detectRunwayCrossingEdges(runways, geoms, graph, crossesMap);
        }

        return new AirportTopology(infoMap, separations, corridorList, edgeMap, standMap, crossesMap);
    }

    /** Additional release-to-entry spacing between runways; same-runway spacing is handled by the tower. */
    public double runwaySeparationSeconds(String r1, String r2) {
        return runwaySeparations.getOrDefault(r1, Map.of()).getOrDefault(r2, 0.0);
    }

    public RunwayInfo runwayInfo(String runwayId) {
        return runwayInfos.get(runwayId);
    }

    public int conflictGroupId(String runwayId) {
        RunwayInfo info = runwayInfos.get(runwayId);
        return info != null ? info.conflictGroupId() : -1;
    }

    public boolean isBacktrackOnly(String runwayId) {
        RunwayInfo info = runwayInfos.get(runwayId);
        return info != null && info.backtrackOnly();
    }

    public boolean isRunwayPairConflicting(String r1, String r2) {
        if (r1 == null || r2 == null) return false;
        if (r1.equals(r2)) return true;
        int g1 = conflictGroupId(r1);
        int g2 = conflictGroupId(r2);
        return g1 >= 0 && g1 == g2;
    }

    public List<Corridor> corridors() {
        return corridors;
    }

    public Corridor corridorForEdge(TaxiwayGraph.Edge edge) {
        return edge != null ? edgeToCorridor.get(edge) : null;
    }

    public Corridor corridorForStand(String standId) {
        return standId != null ? standToCorridor.get(standId) : null;
    }

    /** Patch 1: returns the runwayId crossed by this taxiway edge (or null if it does not cross any runway). */
    public String crossesRunwayId(TaxiwayGraph.Edge edge) {
        return edge != null ? edgeCrossesRunway.get(edge) : null;
    }

    public double holdAltOffset(String runwayId) {
        RunwayInfo info = runwayInfos.get(runwayId);
        return info != null ? info.holdAltOffset() : 0.0;
    }

    /**
     * Ground interlocking for one airport in one world. Route indexes address centerline waypoints.
     * Identical junction movements and same-direction edges may have arbitrarily many holders.
     */
    public static final class GroundTraffic {
        public static final double JUNCTION_RADIUS = 20.0;
        private final TaxiwayGraph graph;
        private final AirportConfig.Airport airport;
        private final Object level;
        private final Map<Integer, Corridor> corridors = new HashMap<>();
        private final Map<Integer, Claims> holders = new HashMap<>();
        private final Map<Integer, OppositeWait> oppositeWaits = new HashMap<>();
        private final Map<TaxiwayGraph.Edge, Integer> laneDirections = new HashMap<>();

        public record OppositeWait(int aircraft, TaxiwayGraph.Edge edge) {}

        private record Passage(TaxiwayGraph.DirectedEdge in, TaxiwayGraph.DirectedEdge out) {}
        private record Claims(Set<TaxiwayGraph.DirectedEdge> edges,
                              Map<TaxiwayGraph.Point, Passage> junctions) {}

        public GroundTraffic(Object level, AirportConfig.Airport airport) {
            this.graph = airport.taxiwayGraph();
            this.airport = airport;
            this.level = level;
            indexSingleLanes();
        }

        // A bend or a split of a long centerline at a degree-two waypoint supplies
        // no passing opportunity. Treat the whole span between junctions as one lane,
        // ignoring stand spurs so hangar rows remain a single head-on-protected lane.
        private void indexSingleLanes() {
            Map<TaxiwayGraph.Point, List<TaxiwayGraph.Edge>> adjacency = new HashMap<>();
            for (var edge : graph.edges()) {
                if (edge.runway() != null || edge.standId() != null) continue;
                adjacency.computeIfAbsent(edge.a(), p -> new ArrayList<>()).add(edge);
                adjacency.computeIfAbsent(edge.b(), p -> new ArrayList<>()).add(edge);
            }
            int laneId = 0;
            for (var entry : adjacency.entrySet()) {
                if (entry.getValue().size() == 2) continue;
                for (var edge : entry.getValue()) {
                    if (!laneDirections.containsKey(edge)) indexLane(adjacency, entry.getKey(), edge, ++laneId);
                }
            }
            for (var edge : graph.edges()) {
                if (edge.runway() == null && edge.standId() == null && !laneDirections.containsKey(edge))
                    indexLane(adjacency, edge.a(), edge, ++laneId);
            }
            for (var edge : graph.edges()) {
                if (edge.runway() == null && edge.standId() != null && !laneDirections.containsKey(edge))
                    laneDirections.put(edge, ++laneId);
            }
        }

        private void indexLane(Map<TaxiwayGraph.Point, List<TaxiwayGraph.Edge>> adjacency,
                               TaxiwayGraph.Point start, TaxiwayGraph.Edge edge, int laneId) {
            while (edge != null && !laneDirections.containsKey(edge)) {
                boolean forward = edge.a().equals(start);
                laneDirections.put(edge, forward ? laneId : -laneId);
                start = forward ? edge.b() : edge.a();
                List<TaxiwayGraph.Edge> exits = adjacency.get(start);
                edge = exits.size() == 2 ? exits.get(exits.get(0).equals(edge) ? 1 : 0) : null;
            }
        }

        private int laneDirection(TaxiwayGraph.DirectedEdge move) {
            int direction = laneDirections.getOrDefault(move.edge(), 0);
            return move.forward() ? direction : -direction;
        }

        private boolean opposite(TaxiwayGraph.DirectedEdge first, TaxiwayGraph.DirectedEdge second) {
            return first.equals(second.opposite()) || laneDirection(first) != 0
                    && laneDirection(first) == -laneDirection(second);
        }

        public void release(int aircraft) {
            holders.remove(aircraft);
            oppositeWaits.remove(aircraft);
            releaseCorridor(aircraft);
        }

        public boolean isEmpty() { return holders.isEmpty() && corridors.isEmpty(); }

        public OppositeWait oppositeWait(int aircraft) { return oppositeWaits.get(aircraft); }

        public void clearOppositeWait(int aircraft) { oppositeWaits.remove(aircraft); }

        private void releaseCorridor(int aircraft) {
            Corridor corridor = corridors.remove(aircraft);
            if (corridor != null) MultiRunwayScheduler.CorridorTokenManager.release(
                    level, airport, corridor.id(), aircraft);
        }

        private Corridor corridorOf(TaxiwayGraph.DirectedEdge move) {
            if (move == null) return null;
            var topology = airport.topology();
            var corridor = topology.corridorForEdge(move.edge());
            return corridor != null ? corridor : topology.corridorForStand(move.edge().standId());
        }

        private TaxiwayGraph.DirectedEdge movement(List<TaxiwayGraph.Point> path, int step) {
            if (step <= 0 || step >= path.size()) return null;
            var from = path.get(step - 1);
            var to = path.get(step);
            var edge = graph.edgeBetween(from, to);
            if (edge == null || edge.runway() != null) return null;
            return new TaxiwayGraph.DirectedEdge(edge, from.distance(edge.a()) < to.distance(edge.a()));
        }

        public boolean tryAdvance(int aircraft, List<TaxiwayGraph.Point> path, int step,
                                  TaxiwayGraph.Point position, boolean departure) {
            if (step >= path.size()) {
                release(aircraft);
                return true;
            }
            oppositeWaits.remove(aircraft);
            Set<TaxiwayGraph.DirectedEdge> edges = new HashSet<>();
            Map<TaxiwayGraph.Point, Passage> junctions = new HashMap<>();
            double ahead = 0;
            Corridor desiredCorridor = null;
            Corridor currentCorridor = corridorOf(movement(path, step));
            // Claim the current edge and any outgoing edge reached within the junction radius.
            // Other aircraft going the same way never conflict with these claims.
            for (int i = step; i < path.size(); i++) {
                var move = movement(path, i);
                if (move != null) edges.add(move);
                if (desiredCorridor == null) desiredCorridor = corridorOf(move);
                ahead += (i == step ? position : path.get(i - 1)).distance(path.get(i));
                if (ahead > JUNCTION_RADIUS) break;
                if (graph.taxiwayDegree(path.get(i)) >= 3) {
                    junctions.put(path.get(i), new Passage(move, movement(path, i + 1)));
                }
            }
            // Retain junctions while the aircraft is physically clearing their radius.
            var currentMove = movement(path, step);
            var previousMove = movement(path, step - 1);
            Corridor heldCorridor = corridors.get(aircraft);
            if (heldCorridor != null && heldCorridor != desiredCorridor && heldCorridor != currentCorridor
                    && heldCorridor.mouth().distance(position) > JUNCTION_RADIUS
                    && heldCorridor.edges().stream().noneMatch(e -> e.project(position).distance(position) <= 16.0)) {
                releaseCorridor(aircraft);
            }
            Claims old = holders.get(aircraft);
            Map<TaxiwayGraph.Point, Passage> retained = new HashMap<>();
            Set<TaxiwayGraph.DirectedEdge> occupied = new HashSet<>();
            if (old != null) {
                old.junctions.forEach((point, passage) -> {
                    if (point.distance(position) <= JUNCTION_RADIUS) retained.put(point, passage);
                });
                for (var edge : old.edges) {
                    boolean onEdge = edge.edge().project(position).distance(position) <= 3.0;
                    var exit = edge.forward() ? edge.edge().b() : edge.edge().a();
                    boolean clearing = edge.equals(previousMove) && exit.distance(position) <= JUNCTION_RADIUS
                            && (onEdge || retained.containsKey(exit));
                    if (clearing || onEdge && edge.equals(currentMove)) occupied.add(edge);
                }
            }
            edges.addAll(occupied);
            junctions.putAll(retained);
            for (var entry : holders.entrySet()) {
                if (entry.getKey() == aircraft) continue;
                Claims other = entry.getValue();
                var opposite = edges.stream().filter(edge -> other.edges.stream().anyMatch(held -> opposite(edge, held)))
                        .findFirst().orElse(null);
                boolean crossing = junctions.entrySet().stream().anyMatch(j ->
                        other.junctions.containsKey(j.getKey())
                                && !other.junctions.get(j.getKey()).equals(j.getValue()));
                if (opposite != null || crossing) {
                    if (opposite != null) oppositeWaits.put(aircraft, new OppositeWait(entry.getKey(), opposite.edge()));
                    // Never retain an unentered lookahead claim while waiting for a conflict.
                    holders.put(aircraft, new Claims(occupied, retained));
                    return false;
                }
            }
            if (desiredCorridor != null && !MultiRunwayScheduler.CorridorTokenManager.tryAcquire(
                    level, airport, desiredCorridor.id(), aircraft, departure
                            ? MultiRunwayScheduler.CorridorDirection.OUTBOUND
                            : MultiRunwayScheduler.CorridorDirection.INBOUND)) {
                holders.put(aircraft, new Claims(occupied, retained));
                return false;
            }
            if (desiredCorridor != null) {
                if (heldCorridor != null && heldCorridor != desiredCorridor) releaseCorridor(aircraft);
                corridors.put(aircraft, desiredCorridor);
            }
            holders.put(aircraft, new Claims(edges, junctions));
            return true;
        }

        public record Steering(double yaw, double dirX, double dirZ, double speed) {}

        /** Shared instantaneous steering calculation for the game controller and the 20Hz simulation. */
        public static Steering steer(double yaw, TaxiwayGraph.Point from, TaxiwayGraph.Point to,
                                     boolean heavy, double maxSpeed, boolean brakeAtEnd, double minCreep) {
            double dx = to.x() - from.x(), dz = to.z() - from.z();
            double distance = Math.hypot(dx, dz);
            double desiredYaw = Math.toDegrees(Math.atan2(-dx, dz));
            double error = (desiredYaw - yaw) % 360.0;
            if (error >= 180) error -= 360;
            if (error < -180) error += 360;
            double maxTurn = heavy ? 4.5 : 6.0;
            double nextYaw = yaw + Math.max(-maxTurn, Math.min(maxTurn, error * 0.24));
            double turnScale = Math.max(0.35, Math.min(1.0, 1.0 - Math.abs(error) / 135.0));
            if (distance < 8.0 && Math.abs(error) > 35.0) {
                turnScale = Math.min(turnScale, Math.max(0.05,
                        Math.cos(Math.toRadians(Math.min(87.0, Math.abs(error))))));
            }
            double speed = maxSpeed * turnScale;
            if (brakeAtEnd) speed = Math.min(speed, Math.max(minCreep, distance * 0.10));
            double rad = Math.toRadians(nextYaw);
            return new Steering(nextYaw, -Math.sin(rad), Math.cos(rad), speed);
        }

        public static double arrivalRadius(List<TaxiwayGraph.Point> path, int step,
                                           TaxiwayGraph.Point position, boolean heavy, double lastRadius) {
            if (step == path.size() - 1) return lastRadius;
            var from = step > 0 ? path.get(step - 1) : position;
            var to = path.get(step);
            var next = path.get(step + 1);
            double l1 = from.distance(to), l2 = to.distance(next);
            double dot = l1 > 0.1 && l2 > 0.1
                    ? ((to.x() - from.x()) * (next.x() - to.x()) + (to.z() - from.z()) * (next.z() - to.z())) / (l1 * l2)
                    : 1.0;
            if (dot >= 0.94) return 4.2;
            return Math.max(3.2, Math.min(Math.min(l1, l2) * 0.35, heavy ? 11.0 : 7.5));
        }

        /** Narrow forward physical radar, shared by runtime and the deterministic aircraft simulation. */
        public static double radarScale(double nearestMeters) {
            return Math.max(0.0, Math.min(1.0, (nearestMeters - 16.0) / 12.0));
        }

        /** At a curved junction a closing aircraft can briefly leave the narrow forward cone. */
        public static boolean inCollisionRadar(TaxiwayGraph.Point position, double dirX, double dirZ,
                                               TaxiwayGraph.Point other) {
            double dx = other.x() - position.x(), dz = other.z() - position.z();
            double lateralClearance = Math.abs(dx * dirZ - dz * dirX);
            return inRadar(position, dirX, dirZ, other)
                    || Math.hypot(dx, dz) < 22.0 && dx * dirX + dz * dirZ > 0 && lateralClearance < 14.5;
        }

        /** Runway entry requires a clear steering cone as well as the line to the threshold. */
        public static boolean blocksRunwayEntry(TaxiwayGraph.Point position, TaxiwayGraph.Point threshold,
                                                double dirX, double dirZ, TaxiwayGraph.Point other) {
            double dx = threshold.x() - position.x(), dz = threshold.z() - position.z();
            double distance = Math.hypot(dx, dz);
            return inCollisionRadar(position, dirX, dirZ, other)
                    || distance > 1e-6 && inRadar(position, dx / distance, dz / distance, other);
        }

        public static boolean inRadar(TaxiwayGraph.Point position, double dirX, double dirZ,
                                      TaxiwayGraph.Point other) {
            double dx = other.x() - position.x(), dz = other.z() - position.z();
            double distance = Math.hypot(dx, dz);
            return distance < 0.01 || (distance <= 35
                    && (dx * dirX + dz * dirZ) / distance >= Math.cos(Math.toRadians(35)));
        }
    }

    private static double runwayCenterSeparation(RunwayTower.RunwayGeometry g1, RunwayTower.RunwayGeometry g2) {
        double c1x = 0.5 * (g1.endA().startX() + g1.endB().startX());
        double c1z = 0.5 * (g1.endA().startZ() + g1.endB().startZ());
        double c2x = 0.5 * (g2.endA().startX() + g2.endB().startX());
        double c2z = 0.5 * (g2.endA().startZ() + g2.endB().startZ());
        return Math.hypot(c1x - c2x, c1z - c2z);
    }

    /**
     * Patch 1: Detect taxiway edges that enter/cross a runway rectangle (e.g. same-side dual parallel runways
     * where aircraft must cross the inner runway to reach the outer runway).
     */
    private static void detectRunwayCrossingEdges(List<AirportConfig.Airport.Runway> runways,
                                                  RunwayTower.RunwayGeometry[] geoms,
                                                  TaxiwayGraph graph,
                                                  Map<TaxiwayGraph.Edge, String> outCrosses) {
        for (TaxiwayGraph.Edge edge : graph.edges()) {
            if (edge.runway() != null || edge.standId() != null) continue;
            for (int i = 0; i < runways.size(); i++) {
                AirportConfig.Airport.Runway rw = runways.get(i);
                RunwayTower.RunwayGeometry g = geoms[i];
                double ax = g.endA().startX(), az = g.endA().startZ();
                double bx = g.endB().startX(), bz = g.endB().startZ();
                double dA = pointToSegmentDist(edge.a().x(), edge.a().z(), ax, az, bx, bz);
                double dB = pointToSegmentDist(edge.b().x(), edge.b().z(), ax, az, bx, bz);
                boolean intersects = segmentsIntersect(edge.a().x(), edge.a().z(), edge.b().x(), edge.b().z(),
                        ax, az, bx, bz);
                if (intersects || dA <= 2.0 || dB <= 2.0) {
                    outCrosses.put(edge, rw.id);
                    break;
                }
            }
        }
    }

    // =========================================================================
    // Geometry & graph analysis helpers
    // =========================================================================

    private static double runwayGap(RunwayTower.RunwayGeometry g1, RunwayTower.RunwayGeometry g2) {
        double a1x = g1.endA().startX(), a1z = g1.endA().startZ();
        double b1x = g1.endB().startX(), b1z = g1.endB().startZ();
        double a2x = g2.endA().startX(), a2z = g2.endA().startZ();
        double b2x = g2.endB().startX(), b2z = g2.endB().startZ();

        if (segmentsIntersect(a1x, a1z, b1x, b1z, a2x, a2z, b2x, b2z)) {
            return 0.0;
        }
        // Check endpoint-to-segment distances (catches V-converging thresholds < 30m)
        return Math.min(
                Math.min(pointToSegmentDist(a1x, a1z, a2x, a2z, b2x, b2z),
                        pointToSegmentDist(b1x, b1z, a2x, a2z, b2x, b2z)),
                Math.min(pointToSegmentDist(a2x, a2z, a1x, a1z, b1x, b1z),
                        pointToSegmentDist(b2x, b2z, a1x, a1z, b1x, b1z)));
    }

    private static boolean segmentsIntersect(double ax, double az, double bx, double bz,
                                             double cx, double cz, double dx, double dz) {
        double rX = bx - ax, rZ = bz - az;
        double sX = dx - cx, sZ = dz - cz;
        double denom = rX * sZ - rZ * sX;
        if (Math.abs(denom) < 1e-9) return false;
        double qpX = cx - ax, qpZ = cz - az;
        double t = (qpX * sZ - qpZ * sX) / denom;
        double u = (qpX * rZ - qpZ * rX) / denom;
        return t >= 0.0 && t <= 1.0 && u >= 0.0 && u <= 1.0;
    }

    /**
     * Computes the along-track distance from {@code r1.end(end)} to the conflict zone (Zone_X)
     * shared with {@code r2} (exact intersection point or closest V-converging point), or -1 if disjoint.
     */
    public static double crossingDistanceAlong(RunwayTower.RunwayGeometry r1, RunwayTower.RunwayEnd end,
                                               RunwayTower.RunwayGeometry r2) {
        if (r1 == null || r2 == null || end == null) return -1.0;
        RunwayTower.EndGeometry e1 = r1.end(end);
        double ax = e1.startX(), az = e1.startZ();
        double bx = ax + e1.fwdX() * r1.usableLength(), bz = az + e1.fwdZ() * r1.usableLength();
        double cx = r2.endA().startX(), cz = r2.endA().startZ();
        double dx = r2.endB().startX(), dz = r2.endB().startZ();
        double rX = bx - ax, rZ = bz - az;
        double sX = dx - cx, sZ = dz - cz;
        double denom = rX * sZ - rZ * sX;
        if (Math.abs(denom) >= 1e-9) {
            double qpX = cx - ax, qpZ = cz - az;
            double t = (qpX * sZ - qpZ * sX) / denom;
            double u = (qpX * rZ - qpZ * rX) / denom;
            if (t >= 0.0 && t <= 1.0 && u >= 0.0 && u <= 1.0) {
                return t * r1.usableLength();
            }
        }
        // V-converging (< 30m): project closest endpoint of r2 onto r1
        double dC = pointToSegmentDist(cx, cz, ax, az, bx, bz);
        double dD = pointToSegmentDist(dx, dz, ax, az, bx, bz);
        if (Math.min(dC, dD) < CONVERGING_CONFLICT_GAP_METERS) {
            double px = dC <= dD ? cx : dx;
            double pz = dC <= dD ? cz : dz;
            return Math.max(0.0, Math.min(r1.usableLength(), (px - ax) * e1.fwdX() + (pz - az) * e1.fwdZ()));
        }
        return -1.0;
    }

    private static double pointToSegmentDist(double px, double pz, double ax, double az, double bx, double bz) {
        double dx = bx - ax, dz = bz - az;
        double len2 = dx * dx + dz * dz;
        if (len2 < 1e-9) return Math.hypot(px - ax, pz - az);
        double t = Math.max(0.0, Math.min(1.0, ((px - ax) * dx + (pz - az) * dz) / len2));
        return Math.hypot(px - (ax + t * dx), pz - (az + t * dz));
    }

    private static List<TaxiwayGraph.Point> findRunwayTaxiConnectors(TaxiwayGraph graph, String runwayId) {
        Map<TaxiwayGraph.Point, Boolean> onRunway = new HashMap<>();
        Map<TaxiwayGraph.Point, Boolean> hasTaxi = new HashMap<>();
        for (TaxiwayGraph.Edge e : graph.edges()) {
            if (runwayId.equals(e.runway())) {
                onRunway.put(e.a(), true);
                onRunway.put(e.b(), true);
            } else if (e.runway() == null && e.standId() == null) {
                hasTaxi.put(e.a(), true);
                hasTaxi.put(e.b(), true);
            }
        }
        List<TaxiwayGraph.Point> result = new ArrayList<>();
        for (TaxiwayGraph.Point p : onRunway.keySet()) {
            if (Boolean.TRUE.equals(hasTaxi.get(p))) {
                result.add(p);
            }
        }
        return result;
    }

    private static boolean airspaceRaysConverge(RunwayTower.RunwayGeometry r1, RunwayTower.RunwayGeometry r2) {
        double rayLen = 1000.0;
        double minClearance = 60.0;
        // Extended departure centerlines from each usable departure end (acute convergence < 75 deg)
        List<double[]> dep1 = new ArrayList<>();
        List<double[]> dep2 = new ArrayList<>();
        addDepartureRays(r1, rayLen, dep1);
        addDepartureRays(r2, rayLen, dep2);
        for (double[] s1 : dep1) {
            for (double[] s2 : dep2) {
                if (raysAcutelyConverge(s1, s2, minClearance)) return true;
            }
        }
        // Extended final approach corridors (1000m before touchdown)
        double[] app1 = approachRay(r1, rayLen);
        double[] app2 = approachRay(r2, rayLen);
        return raysAcutelyConverge(app1, app2, minClearance);
    }

    private static boolean raysAcutelyConverge(double[] s1, double[] s2, double minClearance) {
        double dx1 = s1[2] - s1[0], dz1 = s1[3] - s1[1];
        double dx2 = s2[2] - s2[0], dz2 = s2[3] - s2[1];
        double l1 = Math.hypot(dx1, dz1), l2 = Math.hypot(dx2, dz2);
        if (l1 < 1e-6 || l2 < 1e-6) return false;
        double dot = (dx1 * dx2 + dz1 * dz2) / (l1 * l2);
        // Acute convergence (3°..75°): catches converging V/fan departure & approach streams without
        // falsely coupling distant 90° orthogonal runways (e.g. TRIPLE).
        if (dot < Math.cos(Math.toRadians(75.0)) || dot > Math.cos(Math.toRadians(3.0))) return false;
        return segmentGap(s1[0], s1[1], s1[2], s1[3], s2[0], s2[1], s2[2], s2[3]) < minClearance;
    }

    private static void addDepartureRays(RunwayTower.RunwayGeometry r, double rayLen, List<double[]> out) {
        double aEndX = r.endA().startX() + r.endA().fwdX() * r.usableLength();
        double aEndZ = r.endA().startZ() + r.endA().fwdZ() * r.usableLength();
        out.add(new double[]{aEndX, aEndZ, aEndX + r.endA().fwdX() * rayLen, aEndZ + r.endA().fwdZ() * rayLen});
        if (r.bidirectional()) {
            double bEndX = r.endB().startX() + r.endB().fwdX() * r.usableLength();
            double bEndZ = r.endB().startZ() + r.endB().fwdZ() * r.usableLength();
            out.add(new double[]{bEndX, bEndZ, bEndX + r.endB().fwdX() * rayLen, bEndZ + r.endB().fwdZ() * rayLen});
        }
    }

    private static double[] approachRay(RunwayTower.RunwayGeometry r, double rayLen) {
        RunwayTower.EndGeometry entry = r.end(r.landingEntryEnd());
        return new double[]{
                entry.startX() - r.landingFwdX() * rayLen, entry.startZ() - r.landingFwdZ() * rayLen,
                entry.startX(), entry.startZ()
        };
    }

    private static double segmentGap(double a1x, double a1z, double b1x, double b1z,
                                     double a2x, double a2z, double b2x, double b2z) {
        if (segmentsIntersect(a1x, a1z, b1x, b1z, a2x, a2z, b2x, b2z)) return 0.0;
        return Math.min(
                Math.min(pointToSegmentDist(a1x, a1z, a2x, a2z, b2x, b2z),
                        pointToSegmentDist(b1x, b1z, a2x, a2z, b2x, b2z)),
                Math.min(pointToSegmentDist(a2x, a2z, a1x, a1z, b1x, b1z),
                        pointToSegmentDist(b2x, b2z, a1x, a1z, b1x, b1z)));
    }

    private static boolean hasNonRunwayBypassBetweenConnectors(TaxiwayGraph graph,
                                                               RunwayTower.RunwayGeometry geom,
                                                               List<TaxiwayGraph.Point> connectors) {
        if (connectors.size() < 2) return false;
        // Collect nodes on OTHER runways so a triangle of runways cannot masquerade as a parallel taxiway
        Set<TaxiwayGraph.Point> otherRunwayNodes = new HashSet<>();
        Map<TaxiwayGraph.Point, List<TaxiwayGraph.Point>> taxiAdj = new HashMap<>();
        for (TaxiwayGraph.Edge e : graph.edges()) {
            if (e.runway() != null) {
                if (!geom.runwayId().equals(e.runway())) {
                    otherRunwayNodes.add(e.a());
                    otherRunwayNodes.add(e.b());
                }
                continue;
            }
            if (e.standId() != null) continue;
            taxiAdj.computeIfAbsent(e.a(), k -> new ArrayList<>()).add(e.b());
            taxiAdj.computeIfAbsent(e.b(), k -> new ArrayList<>()).add(e.a());
        }
        double minSpan = Math.max(80.0, geom.usableLength() * 0.45);
        double fwdX = geom.endA().fwdX(), fwdZ = geom.endA().fwdZ();
        for (int i = 0; i < connectors.size(); i++) {
            TaxiwayGraph.Point start = connectors.get(i);
            double startAlong = (start.x() - geom.endA().startX()) * fwdX + (start.z() - geom.endA().startZ()) * fwdZ;
            Set<TaxiwayGraph.Point> farTargets = new HashSet<>();
            for (int j = i + 1; j < connectors.size(); j++) {
                TaxiwayGraph.Point cand = connectors.get(j);
                double candAlong = (cand.x() - geom.endA().startX()) * fwdX + (cand.z() - geom.endA().startZ()) * fwdZ;
                if (Math.abs(candAlong - startAlong) >= minSpan) {
                    farTargets.add(cand);
                }
            }
            if (farTargets.isEmpty()) continue;
            Set<TaxiwayGraph.Point> visited = new HashSet<>();
            Queue<TaxiwayGraph.Point> q = new ArrayDeque<>();
            visited.add(start);
            q.add(start);
            while (!q.isEmpty()) {
                TaxiwayGraph.Point cur = q.poll();
                for (TaxiwayGraph.Point nxt : taxiAdj.getOrDefault(cur, List.of())) {
                    if (farTargets.contains(nxt)) return true;
                    if (visited.add(nxt)) q.add(nxt);
                }
            }
        }
        return false;
    }

    private static void detectDeadEndCorridors(AirportConfig.Airport airport, TaxiwayGraph graph,
                                               List<Corridor> outCorridors,
                                               Map<TaxiwayGraph.Edge, Corridor> outEdgeMap,
                                               Map<String, Corridor> outStandMap) {
        // Build taxiway-only adjacency (excluding runways and stand spokes)
        Set<TaxiwayGraph.Point> runwayNodes = new HashSet<>();
        Map<TaxiwayGraph.Point, List<TaxiwayGraph.Edge>> taxiAdj = new HashMap<>();
        for (TaxiwayGraph.Edge e : graph.edges()) {
            if (e.runway() != null) {
                runwayNodes.add(e.a());
                runwayNodes.add(e.b());
                continue;
            }
            if (e.standId() != null) continue;
            taxiAdj.computeIfAbsent(e.a(), k -> new ArrayList<>()).add(e);
            taxiAdj.computeIfAbsent(e.b(), k -> new ArrayList<>()).add(e);
        }

        // Iterative leaf peeling: nodes of degree 1 that are NOT runway endpoints belong to dead-end branches
        Map<TaxiwayGraph.Point, Integer> degree = new HashMap<>();
        Queue<TaxiwayGraph.Point> leaves = new ArrayDeque<>();
        for (Map.Entry<TaxiwayGraph.Point, List<TaxiwayGraph.Edge>> entry : taxiAdj.entrySet()) {
            int deg = entry.getValue().size();
            degree.put(entry.getKey(), deg);
            if (deg == 1 && !runwayNodes.contains(entry.getKey())) {
                leaves.add(entry.getKey());
            }
        }

        Set<TaxiwayGraph.Edge> peeledEdges = new HashSet<>();
        Set<TaxiwayGraph.Point> peeledNodes = new HashSet<>();
        while (!leaves.isEmpty()) {
            TaxiwayGraph.Point leaf = leaves.poll();
            if (peeledNodes.contains(leaf)) continue;
            peeledNodes.add(leaf);
            for (TaxiwayGraph.Edge e : taxiAdj.getOrDefault(leaf, List.of())) {
                if (peeledEdges.contains(e)) continue;
                peeledEdges.add(e);
                TaxiwayGraph.Point other = e.a().equals(leaf) ? e.b() : e.a();
                int newDeg = degree.getOrDefault(other, 0) - 1;
                degree.put(other, newDeg);
                if (newDeg == 1 && !runwayNodes.contains(other)) {
                    leaves.add(other);
                }
            }
        }

        if (peeledEdges.isEmpty()) return;

        // Group peeled edges into connected components; each component has a unique mouth node (not in peeledNodes)
        Set<TaxiwayGraph.Edge> visitedEdges = new HashSet<>();
        int corridorIdx = 0;
        for (TaxiwayGraph.Edge seed : peeledEdges) {
            if (!visitedEdges.add(seed)) continue;
            Set<TaxiwayGraph.Edge> compEdges = new HashSet<>();
            Set<TaxiwayGraph.Point> compNodes = new HashSet<>();
            Queue<TaxiwayGraph.Edge> q = new ArrayDeque<>();
            q.add(seed);
            compEdges.add(seed);
            while (!q.isEmpty()) {
                TaxiwayGraph.Edge cur = q.poll();
                compNodes.add(cur.a());
                compNodes.add(cur.b());
                for (TaxiwayGraph.Point endpoint : List.of(cur.a(), cur.b())) {
                    if (!peeledNodes.contains(endpoint)) continue; // Do not cross through mouth into another corridor
                    for (TaxiwayGraph.Edge adj : taxiAdj.getOrDefault(endpoint, List.of())) {
                        if (peeledEdges.contains(adj) && visitedEdges.add(adj)) {
                            compEdges.add(adj);
                            q.add(adj);
                        }
                    }
                }
            }
            TaxiwayGraph.Point mouth = null;
            for (TaxiwayGraph.Point p : compNodes) {
                if (!peeledNodes.contains(p)) {
                    mouth = p;
                    break;
                }
            }
            if (mouth == null) continue;

            // Compute graph distance from mouth to every node in this corridor
            Map<TaxiwayGraph.Point, Double> distFromMouth = new HashMap<>();
            distFromMouth.put(mouth, 0.0);
            Queue<TaxiwayGraph.Point> dq = new ArrayDeque<>();
            dq.add(mouth);
            while (!dq.isEmpty()) {
                TaxiwayGraph.Point cur = dq.poll();
                double d = distFromMouth.get(cur);
                for (TaxiwayGraph.Edge e : compEdges) {
                    TaxiwayGraph.Point nxt = null;
                    if (e.a().equals(cur)) nxt = e.b();
                    else if (e.b().equals(cur)) nxt = e.a();
                    if (nxt != null && !distFromMouth.containsKey(nxt)) {
                        distFromMouth.put(nxt, d + e.length());
                        dq.add(nxt);
                    }
                }
            }

            // Map every stand whose entry lies on this corridor
            Map<String, Double> standDepths = new HashMap<>();
            if (airport.hangars != null) {
                for (AirportConfig.Airport.Hangar h : airport.hangars) {
                    TaxiwayGraph.Point entryPt = new TaxiwayGraph.Point(h.entryX(), h.entryZ);
                    for (Map.Entry<TaxiwayGraph.Point, Double> nodeEntry : distFromMouth.entrySet()) {
                        if (nodeEntry.getKey().equals(mouth)) continue;
                        if (nodeEntry.getKey().distance(entryPt) <= 1.5) {
                            standDepths.put(h.id, nodeEntry.getValue());
                            break;
                        }
                    }
                }
            }

            // Only register corridors that actually serve >= 1 stand (ignore decorative stubs)
            if (!standDepths.isEmpty()) {
                String cid = "CORRIDOR-" + (corridorIdx++);
                Corridor corridor = new Corridor(cid, mouth, Collections.unmodifiableSet(compEdges),
                        Collections.unmodifiableMap(standDepths));
                outCorridors.add(corridor);
                for (TaxiwayGraph.Edge e : compEdges) outEdgeMap.put(e, corridor);
                for (String sid : standDepths.keySet()) outStandMap.put(sid, corridor);
            }
        }
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a), rb = find(parent, b);
        if (ra != rb) parent[ra] = rb;
    }
}
