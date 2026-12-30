package com.yn.sbwautoland;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Centerline graph. Intersections and stand entrances split the paved segments into reservable edges. */
public final class TaxiwayGraph {
    public record Point(double x, double z) {
        public double distance(Point p) { return Math.hypot(x - p.x, z - p.z); }
    }
    public record DirectedEdge(Edge edge, boolean forward) {
        public DirectedEdge opposite() {
            return new DirectedEdge(edge, !forward);
        }
    }

    public record Edge(Point a, Point b, int preferredDirection, String runway, String standId, double returnWeight) {
        Edge(Point a, Point b, int preferredDirection, String runway) {
            this(a, b, preferredDirection, runway, null, 1.0);
        }
        public Edge(Point a, Point b, int preferredDirection, String runway, String standId) {
            this(a, b, preferredDirection, runway, standId, 1.0);
        }
        double length() { return a.distance(b); }
        Point project(Point p) {
            double dx = b.x - a.x, dz = b.z - a.z;
            double t = Math.max(0, Math.min(1, ((p.x - a.x) * dx + (p.z - a.z) * dz) / (dx * dx + dz * dz)));
            return new Point(a.x + t * dx, a.z + t * dz);
        }
        boolean contains(Point p) { return project(p).distance(p) < 0.0001; }
        double cost(Point from, Point to, Set<Edge> occupied, boolean ignoreDirection) {
            boolean forward = from.distance(a) < to.distance(a);
            double direction = ignoreDirection || preferredDirection == 0 || (preferredDirection > 0) == forward ? 1 : 3.0;
            double retScale = (!ignoreDirection && returnWeight > 0.0 && returnWeight < 1.0) ? returnWeight : 1.0;
            return from.distance(to) * direction * retScale * (runway == null ? 1 : 3) * (occupied.contains(this) ? 5 : 1);
        }
    }
    record Link(Point to, Edge edge) {}
    record RouteNetwork(Point start, Point goal, Map<Point, List<Link>> links) {}
    private record State(Point point, Point prev) {}
    private record Visit(State state, double cost) {}
    private final List<Edge> edges;
    private final Map<Point, List<Link>> adjacency = new HashMap<>();
    private final Map<String, Double> runwayWidths;

    private TaxiwayGraph(List<Edge> lines) {
        this(lines, Map.of());
    }

    private static Point canonicalPoint(Point p, List<Point> pool) {
        for (Point existing : pool) {
            if (existing.distance(p) < 1e-4) return existing;
        }
        pool.add(p);
        return p;
    }

    private TaxiwayGraph(List<Edge> lines, Map<String, Double> runwayWidths) {
        this.runwayWidths = Map.copyOf(runwayWidths);
        // Globally cluster near-identical endpoints/intersections (< 1e-4m) so non-orthogonal T-junctions never split chains.
        List<Point> pool = new ArrayList<>();
        List<Edge> split = new ArrayList<>();
        for (Edge line : lines) {
            Point start = canonicalPoint(line.a, pool);
            Point end = canonicalPoint(line.b, pool);
            Set<Point> nodes = new HashSet<>(List.of(start, end));
            for (Edge other : lines) {
                if (line.contains(other.a)) nodes.add(canonicalPoint(other.a, pool));
                if (line.contains(other.b)) nodes.add(canonicalPoint(other.b, pool));
                Point crossing = intersection(line, other);
                if (crossing != null) nodes.add(canonicalPoint(crossing, pool));
            }
            List<Point> sorted = nodes.stream().sorted(Comparator.comparingDouble(start::distance)).toList();
            for (int i = 1; i < sorted.size(); i++) {
                Point a = sorted.get(i - 1), b = sorted.get(i);
                if (a.distance(b) < 0.0001) continue;
                Edge edge = new Edge(a, b, line.preferredDirection, line.runway, line.standId, line.returnWeight);
                split.add(edge);
                link(adjacency, a, b, edge);
            }
        }
        edges = List.copyOf(split);
    }

    private static Point intersection(Edge a, Edge b) {
        double ax = a.b.x - a.a.x, az = a.b.z - a.a.z;
        double bx = b.b.x - b.a.x, bz = b.b.z - b.a.z;
        double determinant = ax * bz - az * bx;
        if (Math.abs(determinant) < 1e-9) return null;
        double dx = b.a.x - a.a.x, dz = b.a.z - a.a.z;
        double t = (dx * bz - dz * bx) / determinant;
        double u = (dx * az - dz * ax) / determinant;
        if (t < 0 || t > 1 || u < 0 || u > 1) return null;
        return new Point(Math.round((a.a.x + t * ax) * 1e8) / 1e8,
                Math.round((a.a.z + t * az) * 1e8) / 1e8);
    }

    public Set<Point> points() { return Set.copyOf(adjacency.keySet()); }
    public List<Edge> edges() { return edges; }

    public Edge edgeBetween(Point a, Point b) {
        if (a.distance(b) < 1e-6) return null;
        for (Edge edge : edges) if (edge.contains(a) && edge.contains(b)) return edge;
        return null;
    }

    public double pathLength(List<Point> path) {
        if (path == null || path.size() < 2) return 0.0;
        double total = 0.0;
        for (int i = 1; i < path.size(); i++) {
            total += path.get(i - 1).distance(path.get(i));
        }
        return total;
    }

    public List<DirectedEdge> directedTrunkEdges(List<Point> path) {
        if (path == null || path.size() < 2) return List.of();
        List<DirectedEdge> list = new ArrayList<>();
        for (int i = 1; i < path.size(); i++) {
            Point p0 = path.get(i - 1), p1 = path.get(i);
            Edge e = edgeBetween(p0, p1);
            if (e == null || e.runway() != null || e.standId() != null) continue;
            boolean fwd = p0.distance(e.a()) < p1.distance(e.a());
            list.add(new DirectedEdge(e, fwd));
        }
        return list;
    }

    public int taxiwayDegree(Point p) {
        if (p == null) return 0;
        List<Link> links = adjacency.get(p);
        if (links == null) {
            for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
                if (entry.getKey().distance(p) <= 0.5) {
                    links = entry.getValue();
                    break;
                }
            }
        }
        if (links == null) return 0;
        int deg = 0;
        for (Link l : links) {
            if (l.edge.runway == null) deg++;
        }
        return deg;
    }

    private static void link(Map<Point, List<Link>> links, Point a, Point b, Edge e) {
        if (a.equals(b)) return;
        links.computeIfAbsent(a, ignored -> new ArrayList<>()).add(new Link(b, e));
        links.computeIfAbsent(b, ignored -> new ArrayList<>()).add(new Link(a, e));
    }

    private boolean allowed(Edge edge, String runway, Set<Edge> excluded) {
        return (edge.runway == null || edge.runway.equals(runway)) && !excluded.contains(edge);
    }

    private boolean allowedForRoute(Edge edge, String runway, Set<Edge> excluded,
                                    Set<String> startStands, Set<String> goalStands) {
        if (!allowed(edge, runway, excluded)) return false;
        if (edge.standId != null) {
            return startStands.contains(edge.standId) || goalStands.contains(edge.standId);
        }
        return true;
    }

    private Set<String> standsAt(Point p) {
        Set<String> found = new HashSet<>();
        for (Edge edge : edges) {
            if (edge.standId != null && edge.contains(p)) found.add(edge.standId);
        }
        return found;
    }

    private Point snap(Point p, String runway, boolean allowWideFallback) {
        // Junction tolerances absorb the sub-block stop error without projecting into an excluded edge.
        Point nearestNode = null;
        double nodeDistance = 0.26;
        for (Point node : adjacency.keySet()) {
            double d = node.distance(p);
            if (d < nodeDistance && adjacency.get(node).stream().anyMatch(l -> allowed(l.edge, runway, Set.of()))) {
                nearestNode = node; nodeDistance = d;
            }
        }
        if (nearestNode != null) return nearestNode;
        Point nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Edge edge : edges) {
            if (!allowed(edge, runway, Set.of())) continue;
            Point q = edge.project(p);
            double d = q.distance(p);
            // Generous snap width inside wide parking stands (H-01..07 are 52m wide!) and on runways.
            double width = edge.runway != null ? runwayWidths.getOrDefault(edge.runway, 22.5)
                    : (edge.standId != null ? 20.0 : 3.5);
            if (d <= width && d < distance) { distance = d; nearest = q; }
        }
        if (nearest != null || !allowWideFallback) return nearest;
        // Fallback for aircraft parked slightly off-line anywhere on the open apron (never freeze!).
        for (Edge edge : edges) {
            if (!allowed(edge, runway, Set.of())) continue;
            Point q = edge.project(p);
            double d = q.distance(p);
            if (d <= 45.0 && d < distance) { distance = d; nearest = q; }
        }
        return nearest;
    }

    public static TaxiwayGraph fromEdges(List<Edge> lines) {
        return new TaxiwayGraph(lines);
    }

    static TaxiwayGraph fromAirportSegments(AirportConfig.Airport airport, double[][] segments) {
        List<Edge> lines = new ArrayList<>();
        double[][] returnLoops = airport != null ? airport.returnLoopSegments : null;
        if (segments != null) {
            for (double[] s : segments) {
                if (s != null && s.length >= 4) {
                    double rw = isReturnLoopSegment(s, returnLoops) ? 0.68 : 1.0;
                    lines.add(new Edge(new Point(s[0], s[1]), new Point(s[2], s[3]), 0, null, null, rw));
                }
            }
        }
        for (AirportConfig.Airport.Runway r : airport.runways()) {
            double tFwdX = -Math.sin(Math.toRadians(r.takeoffYaw));
            double tFwdZ = Math.cos(Math.toRadians(r.takeoffYaw));
            if (Math.abs(tFwdX) > 0.005 && Math.abs(tFwdZ) > 0.005) {
                double sx = r.takeoffStartX - tFwdX * 15.0;
                double sz = r.takeoffStartZ - tFwdZ * 15.0;
                double ex = r.takeoffStartX + tFwdX * (r.runwayLength + 45.0);
                double ez = r.takeoffStartZ + tFwdZ * (r.runwayLength + 45.0);
                lines.add(new Edge(new Point(sx, sz), new Point(ex, ez), 0, r.id));
            } else if (Math.abs(tFwdX) >= Math.abs(tFwdZ)) {
                double rz = (r.takeoffStartZ != 0.0 || r.touchdownZ == 0.0) ? r.takeoffStartZ : r.touchdownZ;
                lines.add(new Edge(new Point(r.minX, rz), new Point(r.maxX, rz), 0, r.id));
            } else {
                double rx = (r.takeoffStartX != 0.0 || r.touchdownX == 0.0) ? r.takeoffStartX : r.touchdownX;
                lines.add(new Edge(new Point(rx, r.minZ), new Point(rx, r.maxZ), 0, r.id));
            }
        }
        if (airport.hangars != null) {
            for (AirportConfig.Airport.Hangar h : airport.hangars) {
                addStand(lines, 0, h.id, h.parkX, h.parkZ, h.entryX(), h.entryZ);
            }
        }
        return new TaxiwayGraph(lines, runwayWidths(airport));
    }

    private static Map<String, Double> runwayWidths(AirportConfig.Airport airport) {
        Map<String, Double> result = new HashMap<>();
        for (var runway : airport.runways()) {
            double dx = Math.abs(Math.sin(Math.toRadians(runway.takeoffYaw)));
            double dz = Math.abs(Math.cos(Math.toRadians(runway.takeoffYaw)));
            double width = dz < 0.15 ? (runway.maxZ - runway.minZ) / 2
                    : dx < 0.15 ? (runway.maxX - runway.minX) / 2 : 22.5;
            result.put(runway.id, width > 0 ? width : 22.5);
        }
        return result;
    }

    /**
     * Generically discovers the opposite runway threshold node that has a taxiway connector,
     * farthest along the runway's primary takeoff direction.
     */
    public Point findOppositeThreshold(AirportConfig.Airport.Runway runway) {
        if (runway == null) return null;
        double tFwdX = -Math.sin(Math.toRadians(runway.takeoffYaw));
        double tFwdZ = Math.cos(Math.toRadians(runway.takeoffYaw));
        Point best = null;
        double bestAlong = runway.runwayLength * 0.5;
        for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
            Point node = entry.getKey();
            List<Link> nodeLinks = entry.getValue();
            boolean onRunway = nodeLinks.stream().anyMatch(l -> runway.id.equals(l.edge.runway));
            boolean hasTaxiConnector = nodeLinks.stream().anyMatch(l -> l.edge.runway == null && l.edge.standId == null);
            if (!onRunway || !hasTaxiConnector) continue;
            double along = (node.x - runway.takeoffStartX) * tFwdX + (node.z - runway.takeoffStartZ) * tFwdZ;
            if (along > bestAlong) {
                bestAlong = along;
                best = node;
            }
        }
        return best;
    }

    /**
     * Generically discovers the best forward-angled (~45 deg) Rapid Exit Taxiway (RET)
     * along the runway's landing direction, returning its distance along from touchdown (or -1 if none).
     */
    public double findRapidExitAlong(AirportConfig.Airport.Runway runway) {
        if (runway == null) return -1.0;
        double lFwdX = runway.fwdX();
        double lFwdZ = runway.fwdZ();
        double idealAlong = runway.runwayLength * 0.58;
        double minAlong = Math.max(80.0, runway.runwayLength * 0.35);
        double maxAlong = runway.runwayLength * 0.80;
        double bestAlong = -1.0;
        double bestErr = Double.POSITIVE_INFINITY;
        for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
            Point node = entry.getKey();
            List<Link> nodeLinks = entry.getValue();
            boolean onRunway = nodeLinks.stream().anyMatch(l -> runway.id.equals(l.edge.runway));
            if (!onRunway) continue;
            double along = (node.x - runway.touchdownX) * lFwdX + (node.z - runway.touchdownZ) * lFwdZ;
            if (along < minAlong || along > maxAlong) continue;
            boolean hasObtuseExit = false;
            for (Link l : nodeLinks) {
                if (l.edge.runway != null || l.edge.standId != null) continue;
                double outX = l.to.x - node.x, outZ = l.to.z - node.z;
                double len = Math.hypot(outX, outZ);
                if (len > 1e-6 && (outX * lFwdX + outZ * lFwdZ) / len >= 0.35) {
                    hasObtuseExit = true;
                    break;
                }
            }
            if (hasObtuseExit) {
                double err = Math.abs(along - idealAlong);
                if (err < bestErr) {
                    bestErr = err;
                    bestAlong = along;
                }
            }
        }
        return bestAlong;
    }

    /**
     * Discovers the best physical landing exit distance along from touchdown:
     * prefers a 45-deg RET, otherwise snaps to the nearest real taxiway exit connector on the runway
     * so landing aircraft roll directly to a real turn-off instead of taxiing slowly down the centerline.
     */
    public double findBestExitAlong(AirportConfig.Airport.Runway runway) {
        if (runway == null) return -1.0;
        double ret = findRapidExitAlong(runway);
        if (ret > 0) return ret;
        double lFwdX = runway.fwdX();
        double lFwdZ = runway.fwdZ();
        double minAlong = Math.max(90.0, runway.runwayLength * 0.45);
        double maxAlong = runway.runwayLength + 20.0;
        double targetAlong = runway.runwayLength * 0.85;
        double bestAlong = -1.0;
        double bestErr = Double.POSITIVE_INFINITY;
        for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
            Point node = entry.getKey();
            List<Link> nodeLinks = entry.getValue();
            boolean onRunway = nodeLinks.stream().anyMatch(l -> runway.id.equals(l.edge.runway));
            boolean hasTaxi = nodeLinks.stream().anyMatch(l -> l.edge.runway == null && l.edge.standId == null);
            if (!onRunway || !hasTaxi) continue;
            double along = (node.x - runway.touchdownX) * lFwdX + (node.z - runway.touchdownZ) * lFwdZ;
            if (along < minAlong || along > maxAlong) continue;
            double err = Math.abs(along - targetAlong);
            if (err < bestErr) {
                bestErr = err;
                bestAlong = along;
            }
        }
        return bestAlong > 0 ? bestAlong : runway.runwayLength * 0.82;
    }

    public record IntersectionTakeoff(Point point, double remainingLength) {}

    /**
     * Automatically discovers a smooth forward-angled (~45 deg) mid-runway intersection takeoff entry
     * on the given runway, requiring at least 200m of remaining takeoff length.
     */
    public IntersectionTakeoff findIntersectionTakeoff(AirportConfig.Airport.Runway runway) {
        if (runway == null) return null;
        double tFwdX = -Math.sin(Math.toRadians(runway.takeoffYaw));
        double tFwdZ = Math.cos(Math.toRadians(runway.takeoffYaw));
        double lFwdX = runway.fwdX();
        double lFwdZ = runway.fwdZ();
        double farAlong = runway.runwayLength > 0 ? runway.runwayLength : Math.max(
                (runway.minX - runway.takeoffStartX) * tFwdX + (runway.touchdownZ - runway.takeoffStartZ) * tFwdZ,
                (runway.maxX - runway.takeoffStartX) * tFwdX + (runway.touchdownZ - runway.takeoffStartZ) * tFwdZ);
        IntersectionTakeoff best = null;
        double bestAdvance = Double.POSITIVE_INFINITY;
        for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
            Point node = entry.getKey();
            List<Link> nodeLinks = entry.getValue();
            boolean onRunway = nodeLinks.stream().anyMatch(l -> runway.id.equals(l.edge.runway));
            if (!onRunway) continue;
            double advance = (node.x - runway.takeoffStartX) * tFwdX + (node.z - runway.takeoffStartZ) * tFwdZ;
            double remaining = farAlong - advance;
            if (advance < 80.0 || remaining < 200.0) continue;
            boolean hasForwardEntry = false;
            for (Link l : nodeLinks) {
                if (l.edge.runway != null || l.edge.standId != null) continue;
                // Exclude 45-deg Rapid Exit Taxiways (RET) whose outbound vector aligns with landing rollout
                double outX = l.to.x - node.x, outZ = l.to.z - node.z;
                double len = Math.hypot(outX, outZ);
                if (len <= 1e-6) continue;
                double retDot = (outX * lFwdX + outZ * lFwdZ) / len;
                if (retDot >= 0.35 && retDot <= 0.96) continue;
                // Vector approaching the runway node along this taxiway connector
                double inX = -outX, inZ = -outZ;
                if ((inX * tFwdX + inZ * tFwdZ) / len >= 0.35) {
                    hasForwardEntry = true;
                    break;
                }
            }
            if (hasForwardEntry && advance < bestAdvance) {
                bestAdvance = advance;
                best = new IntersectionTakeoff(node, remaining);
            }
        }
        return best;
    }

    public List<Point> route(Point from, Point to, String runway, Set<Edge> occupied, Set<Edge> excluded) {
        return route(from, to, runway, occupied, excluded, 0.0, 0.0, false);
    }

    public List<Point> route(Point from, Point to, String runway, Set<Edge> occupied, Set<Edge> excluded,
                             double initDirX, double initDirZ) {
        return route(from, to, runway, occupied, excluded, initDirX, initDirZ, false);
    }

    public List<Point> route(Point from, Point to, String runway, Set<Edge> occupied, Set<Edge> excluded,
                             double initDirX, double initDirZ, boolean ignoreDirection) {
        return route(from, to, runway, occupied, excluded, initDirX, initDirZ, ignoreDirection, Map.of());
    }

    /** Routes with the existing trunk direction held fixed. Same-direction edges remain freely usable. */
    public List<Point> route(Point from, Point to, String runway, Set<Edge> occupied, Set<Edge> excluded,
                             double initDirX, double initDirZ, boolean ignoreDirection,
                             Map<Edge, Integer> directedFlow) {
        // A plane already on the other runway may taxi OFF it. Subsequent routing may not re-enter it.
        // Do not snap aircraft already sitting on an adjacent taxiway/connector back onto an active runway.
        double minTaxiDist = edges.stream().filter(e -> e.runway == null)
                .mapToDouble(e -> e.project(from).distance(from)).min().orElse(Double.POSITIVE_INFINITY);
        Edge sourceRunway = edges.stream().filter(e -> {
            if (e.runway == null || e.runway.equals(runway)) return false;
            double dx = e.b.x - e.a.x, dz = e.b.z - e.a.z;
            double lenSq = dx * dx + dz * dz;
            if (lenSq < 1e-6) return false;
            double along = ((from.x - e.a.x) * dx + (from.z - e.a.z) * dz) / lenSq;
            if (along < 0.0 || along > 1.0) return false;
            double rwDist = e.project(from).distance(from);
            if (rwDist > runwayWidths.getOrDefault(e.runway, 22.5)) return false;
            return minTaxiDist > 3.0 || rwDist + 1e-3 < minTaxiDist;
        }).min(Comparator.comparingDouble(e -> e.project(from).distance(from))).orElse(null);
        if (sourceRunway != null) {
            Set<Edge> exitOnly = new HashSet<>(excluded);
            for (Edge edge : edges) if (!sourceRunway.runway.equals(edge.runway)) exitOnly.add(edge);
            List<Point> best = List.of();
            double bestCost = Double.POSITIVE_INFINITY;
            Point onSourceRunway = sourceRunway.project(from);
            for (Map.Entry<Point, List<Link>> entry : adjacency.entrySet()) {
                if (entry.getValue().stream().noneMatch(l -> sourceRunway.runway.equals(l.edge.runway))
                        || entry.getValue().stream().noneMatch(l -> l.edge.runway == null)) continue;
                List<Point> first = routeInternal(onSourceRunway, entry.getKey(),
                        sourceRunway.runway, occupied, exitOnly, initDirX, initDirZ, ignoreDirection, directedFlow);
                if (first.isEmpty()) continue;
                double exitDx = initDirX, exitDz = initDirZ;
                if (first.size() >= 2) {
                    Point pA = first.get(first.size() - 2), pB = first.get(first.size() - 1);
                    double len = pA.distance(pB);
                    if (len > 1e-6) { exitDx = (pB.x - pA.x) / len; exitDz = (pB.z - pA.z) / len; }
                }
                List<Point> second = routeInternal(entry.getKey(), to, runway, occupied, excluded, exitDx, exitDz, ignoreDirection, directedFlow);
                if (second.isEmpty()) continue;
                double cost = routeCost(first, occupied, initDirX, initDirZ, ignoreDirection)
                        + routeCost(second, occupied, exitDx, exitDz, ignoreDirection);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = new ArrayList<>(first);
                    best.addAll(second.subList(1, second.size()));
                }
            }
            if (!best.isEmpty()) return best;
        }
        return routeInternal(from, to, runway, occupied, excluded, initDirX, initDirZ, ignoreDirection, directedFlow);
    }

    /** Taxiway-only departure routing, including virtual endpoints, with no runway exit fallback. */
    public List<Point> routeTaxiOnly(Point from, Point to, Set<Edge> excluded,
                                     double dirX, double dirZ, Map<Edge, Integer> flow) {
        return routeTaxiOnly(from, to, Set.of(), excluded, dirX, dirZ, false, flow);
    }

    public List<Point> routeTaxiOnly(Point from, Point to, Set<Edge> occupied, Set<Edge> excluded,
                                     double dirX, double dirZ, boolean ignoreDirection, Map<Edge, Integer> flow) {
        return routeInternal(from, to, null, occupied, excluded, dirX, dirZ, ignoreDirection, flow);
    }

    public boolean isOnRunway(Point point) {
        return isOnRunway(point, null);
    }

    public boolean isOnRunway(Point point, String runway) {
        for (Edge edge : edges) {
            if (edge.runway == null || runway != null && !runway.equals(edge.runway)) continue;
            double dx = edge.b.x - edge.a.x, dz = edge.b.z - edge.a.z;
            double along = ((point.x - edge.a.x) * dx + (point.z - edge.a.z) * dz) / (dx * dx + dz * dz);
            if (along >= 0 && along <= 1 && edge.project(point).distance(point) <= runwayWidths.getOrDefault(edge.runway, 22.5))
                return true;
        }
        return false;
    }

    RouteNetwork routeNetwork(Point from, Point to, String runway, Set<Edge> excluded) {
        Point start = snap(from, runway, true), goal = snap(to, runway, false);
        if (start == null || goal == null || goal.distance(to) > 0.0001) return null;
        // If a point lies on an excluded edge, prefer its exact runway projection for the initial exit.
        Point initialStart = start;
        if (excluded.stream().anyMatch(e -> e.contains(initialStart)) && !adjacency.containsKey(initialStart)) {
            Point projected = edges.stream().filter(e -> allowed(e, runway, excluded))
                    .map(e -> e.project(from)).min(Comparator.comparingDouble(from::distance)).orElse(null);
            if (projected != null && projected.distance(from) <= 3) start = projected;
        }
        Map<Point, List<Link>> links = new HashMap<>();
        Point finalStart = start;
        Set<String> startStands = standsAt(finalStart);
        if (!startStands.isEmpty() && edges.stream().noneMatch(e -> e.standId == null && e.contains(finalStart))) {
            // Pull-through heavy stands split :entry (Z=555->511) and :exit (Z=511->473); an aircraft
            // parked anywhere inside the box (even south of Z=511) may exit straight forward without U-turning.
            for (String s : new ArrayList<>(startStands)) {
                if (s.endsWith(":entry")) {
                    startStands.add(s.substring(0, s.length() - ":entry".length()) + ":exit");
                } else if (s.endsWith(":exit")) {
                    startStands.add(s.substring(0, s.length() - ":exit".length()) + ":entry");
                }
            }
        }
        Set<String> goalStands = standsAt(goal);
        // Keep the base topology immutable, attach virtual start/end to their enclosing edges.
        // Stand spokes (including pull-through H-01..07) are restricted to aircraft starting or ending at that stand!
        for (Edge edge : edges) {
            if (!allowedForRoute(edge, runway, excluded, startStands, goalStands)) continue;
            link(links, edge.a, edge.b, edge);
            if (edge.contains(start)) {
                link(links, start, edge.a, edge); link(links, start, edge.b, edge);
            }
            if (edge.contains(goal)) {
                link(links, goal, edge.a, edge); link(links, goal, edge.b, edge);
            }
            if (edge.contains(start) && edge.contains(goal)) link(links, start, goal, edge);
        }
        return new RouteNetwork(start, goal, links);
    }

    static double turnPenalty(double inX, double inZ, Point cur, Point next) {
        double inLen = Math.hypot(inX, inZ);
        if (inLen < 1e-6) return 0.0;
        double outX = next.x - cur.x, outZ = next.z - cur.z;
        double outLen = Math.hypot(outX, outZ);
        if (outLen < 1e-6) return 0.0;
        double dot = (inX * outX + inZ * outZ) / (inLen * outLen);
        if (dot >= 0.35) return 0.0;        // Straight or smooth obtuse rapid-exit (<= ~70 deg turn)
        if (dot >= -0.25) return 18.0;      // ~90 deg corner (prefer 45 deg rapid exits when available)
        return 350.0;                       // Sharp acute hairpin (> ~105 deg) or 180 deg reversal
    }

    private double routeCost(List<Point> path, Set<Edge> occupied, double initDirX, double initDirZ, boolean ignoreDirection) {
        double cost = 0;
        double prevX = initDirX, prevZ = initDirZ;
        for (int i = 1; i < path.size(); i++) {
            Point a = path.get(i - 1), b = path.get(i);
            Edge e = edgeBetween(a, b);
            cost += e.cost(a, b, occupied, ignoreDirection) + turnPenalty(prevX, prevZ, a, b);
            prevX = b.x - a.x; prevZ = b.z - a.z;
        }
        return cost;
    }

    private List<Point> routeInternal(Point from, Point to, String runway, Set<Edge> occupied, Set<Edge> excluded,
                                      double initDirX, double initDirZ, boolean ignoreDirection,
                                      Map<Edge, Integer> directedFlow) {
        RouteNetwork network = routeNetwork(from, to, runway, excluded);
        if (network == null) return List.of();
        Point start = network.start(), goal = network.goal();
        Map<Point, List<Link>> links = network.links();
        if (start.equals(goal)) return List.of(goal);
        Map<State, Double> distance = new HashMap<>();
        Map<State, State> previous = new HashMap<>();
        PriorityQueue<Visit> queue = new PriorityQueue<>(Comparator.comparingDouble(Visit::cost));
        State startState = new State(start, null);
        distance.put(startState, 0.0);
        queue.add(new Visit(startState, 0));
        State goalState = null;
        while (!queue.isEmpty()) {
            Visit visit = queue.remove();
            if (visit.cost > distance.getOrDefault(visit.state, Double.POSITIVE_INFINITY)) continue;
            if (visit.state.point.equals(goal)) {
                goalState = visit.state;
                break;
            }
            Point cur = visit.state.point;
            double inX = visit.state.prev == null ? initDirX : cur.x - visit.state.prev.x;
            double inZ = visit.state.prev == null ? initDirZ : cur.z - visit.state.prev.z;
            for (Link link : links.getOrDefault(cur, List.of())) {
                if (link.to.equals(visit.state.prev)) continue; // Never bounce straight back along same edge
                Integer flow = directedFlow.get(link.edge);
                if (flow != null && (flow == 0
                        || (flow > 0) != (cur.distance(link.edge.a) < link.to.distance(link.edge.a)))) continue;
                double cost = visit.cost + link.edge.cost(cur, link.to, occupied, ignoreDirection)
                        + turnPenalty(inX, inZ, cur, link.to);
                State nextState = new State(link.to, cur);
                if (cost < distance.getOrDefault(nextState, Double.POSITIVE_INFINITY)) {
                    distance.put(nextState, cost);
                    previous.put(nextState, visit.state);
                    queue.add(new Visit(nextState, cost));
                }
            }
        }
        if (goalState == null) return List.of();
        List<Point> path = new ArrayList<>();
        for (State s = goalState; s != null; s = previous.get(s)) path.add(s.point);
        java.util.Collections.reverse(path);
        return path;
    }

    static TaxiwayGraph eastCoast(AirportConfig.Airport airport) {
        List<Edge> lines = new ArrayList<>();
        // Alpha westbound; Bravo, AMC and SQH eastbound. Both directions remain legal.
        add(lines, -1, 13102,473, 13715,473, 13725,478, 13843,478);
        add(lines, 1, 13109,690, 13846,690);
        add(lines, 0, 13260,411.5, 13260,690);
        add(lines, 0, 13705,473, 13705,690);
        add(lines, 0, 13710,411.5, 13710,473);
        add(lines, 0, 13315,690, 13315,750);
        add(lines, 0, 13685,690, 13685,750);
        add(lines, 0, 13355,411.5, 13416.5,473);
        add(lines, 0, 13455,411.5, 13393.5,473);
        add(lines, 0, 13515,411.5, 13576.5,473);
        add(lines, 0, 13615,411.5, 13553.5,473);
        add(lines, 0, 13375,750, 13435,690);
        add(lines, 0, 13465,750, 13405,690);
        add(lines, 0, 13530,750, 13590,690);
        add(lines, 0, 13620,750, 13560,690);
        add(lines, 1, 13260,555, 13705,555);
        add(lines, 1, 13260,669, 13705,669);
        addReturnLoop(lines, 0, 0.68, 13260,549, 13112,549, 13102,539, 13102,484, 13102,473);
        add(lines, 0, 13705,559, 13846,559, 13846,684, 13846,690);
        for (AirportConfig.Airport.Runway r : airport.runways()) {
            lines.add(new Edge(new Point(r.minX, r.touchdownZ), new Point(r.maxX, r.touchdownZ), -1, r.id));
        }
        // Spokes are the actual hangar centerlines (stand-only so other planes never shortcut through a parking box!).
        // Pull-through heavy stands (H-01..H-07) split entry (:entry from AMC Z=555) and exit (:exit to TWY-Alpha Z=473)
        // so arriving planes always enter from AMC Z=555 heading North, never backwards from Z=473!
        for (AirportConfig.Airport.Hangar h : airport.hangars) {
            if ("heavy".equals(h.size)) {
                addStand(lines, 1, h.id + ":entry", h.parkX, h.entryZ, h.parkX, h.parkZ);
                addStand(lines, 1, h.id + ":exit", h.parkX, h.parkZ, h.parkX, 473.0);
            } else {
                addStand(lines, 0, h.id, h.parkX, h.parkZ, h.parkX, h.entryZ);
            }
        }
        return new TaxiwayGraph(lines, runwayWidths(airport));
    }

    private static boolean isReturnLoopSegment(double[] s, double[][] returnLoops) {
        if (returnLoops == null) return false;
        for (double[] r : returnLoops) {
            if (r == null || r.length < 4) continue;
            boolean same = (Math.hypot(s[0] - r[0], s[1] - r[1]) < 0.5 && Math.hypot(s[2] - r[2], s[3] - r[3]) < 0.5)
                    || (Math.hypot(s[0] - r[2], s[1] - r[3]) < 0.5 && Math.hypot(s[2] - r[0], s[3] - r[1]) < 0.5);
            if (same) return true;
        }
        return false;
    }

    private static void addReturnLoop(List<Edge> lines, int preferred, double returnWeight, double... coords) {
        for (int i = 2; i < coords.length; i += 2)
            lines.add(new Edge(new Point(coords[i - 2], coords[i - 1]),
                    new Point(coords[i], coords[i + 1]), preferred, null, null, returnWeight));
    }

    private static void add(List<Edge> lines, int preferred, double... coords) {
        for (int i = 2; i < coords.length; i += 2)
            lines.add(new Edge(new Point(coords[i - 2], coords[i - 1]),
                    new Point(coords[i], coords[i + 1]), preferred, null, null));
    }

    private static void addStand(List<Edge> lines, int preferred, String standId, double... coords) {
        for (int i = 2; i < coords.length; i += 2)
            lines.add(new Edge(new Point(coords[i - 2], coords[i - 1]),
                    new Point(coords[i], coords[i + 1]), preferred, null, standId));
    }
}
