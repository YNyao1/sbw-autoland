package com.yn.sbwautoland;

import com.yn.sbwautoland.TaxiwayGraph.DirectedEdge;
import com.yn.sbwautoland.TaxiwayGraph.Edge;
import com.yn.sbwautoland.TaxiwayGraph.Point;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Prioritized, continuous-time SIPP. Search is read-only; only the chosen trajectory is committed. */
public final class SippTaxiPlanner {
    public static final double HEADWAY_SEC = 3.5;
    public static final double CLEARANCE_SEC = 3.2;
    public static final double JUNCTION_CLEARANCE_SEC = 2 * CLEARANCE_SEC;
    private static final double SPEED = MultiRunwayScheduler.TAXI_SPEED_MPS;
    private static final double EPS = 1e-7;

    private SippTaxiPlanner() {}

    public record Interval(double enter, double leave) {}
    public record Leg(DirectedEdge edge, double enter, double leave) {}
    public record Plan(List<Point> path, List<Interval> nodes, List<Leg> legs,
                       double pushbackDelaySec, double arrivalSec) {
        public List<Integer> departureTicks() {
            List<Integer> ticks = new ArrayList<>(nodes.size());
            for (int i = 0; i < nodes.size(); i++) {
                Interval node = nodes.get(i);
                double wait = i == 0 ? pushbackDelaySec : node.leave() - node.enter();
                ticks.add(wait > 0.15 ? (int) Math.round(node.leave() * 20.0) : 0);
            }
            return List.copyOf(ticks);
        }
    }

    /** A node visit carries its approach and exit, so a convoy can share the same movement. */
    private record Passage(Point prev, Point node, Point next) {
        static Passage at(List<Point> path, int index) {
            return new Passage(index == 0 ? null : path.get(index - 1), path.get(index),
                    index + 1 == path.size() ? null : path.get(index + 1));
        }

        double clearance(Passage other) {
            if (equals(other) && prev != null && next != null) return HEADWAY_SEC;
            return JUNCTION_CLEARANCE_SEC;
        }
    }

    private record NodeReservation(Passage passage, Interval interval) {}

    static double nodeClearance(List<Point> a, int ai, List<Point> b, int bi) {
        return Passage.at(a, ai).clearance(Passage.at(b, bi));
    }

    public static final class ReservationTable {
        private final Map<Point, List<NodeReservation>> nodes = new HashMap<>();
        private final Map<Edge, List<Leg>> edges = new HashMap<>();

        public ReservationTable copy() {
            ReservationTable copy = new ReservationTable();
            nodes.forEach((point, intervals) -> copy.nodes.put(point, new ArrayList<>(intervals)));
            edges.forEach((edge, legs) -> copy.edges.put(edge, new ArrayList<>(legs)));
            return copy;
        }

        /** Project the remaining live route from its current position and earliest waypoint times. */
        public void reserveActivePath(TaxiwayGraph graph, List<Point> path, int step, Point position,
                                      double launchDelaySec, List<Integer> notBeforeTicks, long elapsedTicks,
                                      double goalClearSec) {
            if (path.isEmpty()) return;
            if (step >= path.size()) {
                reserveNode(Passage.at(path, path.size() - 1),
                        new Interval(0, Math.max(MultiRunwayScheduler.T_ALIGN_SEC, goalClearSec)));
                return;
            }
            int next = Math.max(1, step);
            double time = Math.max(0, launchDelaySec);
            for (int i = next; i < path.size(); i++) {
                Point from = path.get(i - 1), to = path.get(i);
                Edge edge = graph.edgeBetween(from, to);
                if (edge == null) continue;
                double enter = i <= notBeforeTicks.size() && notBeforeTicks.get(i - 1) > 0
                        ? Math.max(time, (notBeforeTicks.get(i - 1) - elapsedTicks) / 20.0) : time;
                if (i != next || position.distance(from) < 5.0)
                    reserveNode(Passage.at(path, i - 1), new Interval(time, enter));
                Point actualFrom = i == next ? edge.project(position) : from;
                if (i == next && launchDelaySec <= EPS && actualFrom.distance(from) > 5.0
                        && actualFrom.distance(position) <= 5.0) enter = 0;
                double turn = i > next ? turnSeconds(from.x() - path.get(i - 2).x(),
                        from.z() - path.get(i - 2).z(), from, to) : 0;
                double leave = enter + actualFrom.distance(to) / SPEED + turn;
                reserve(new Leg(new DirectedEdge(edge, from.distance(edge.a()) < to.distance(edge.a())), enter, leave));
                time = leave;
            }
            reserveNode(Passage.at(path, path.size() - 1),
                    new Interval(time, Math.max(time + MultiRunwayScheduler.T_ALIGN_SEC, goalClearSec)));
        }

        public void commit(Plan plan, double goalClearSec) {
            for (int i = 0; i < plan.path.size(); i++) {
                Interval visit = plan.nodes.get(i);
                double leave = i == plan.path.size() - 1 ? Math.max(visit.leave, goalClearSec) : visit.leave;
                reserveNode(Passage.at(plan.path, i), new Interval(visit.enter, leave));
            }
            for (Leg leg : plan.legs) edges.computeIfAbsent(leg.edge.edge(), e -> new ArrayList<>()).add(leg);
        }

        /** A snapshot of active traffic has directions but no ETA. Give it a finite clearing window. */
        public void reserveActiveFlow(Map<Edge, Integer> flow) {
            if (flow == null) return;
            for (var entry : flow.entrySet()) {
                Edge edge = entry.getKey();
                double clear = edge.length() / SPEED + CLEARANCE_SEC;
                if (entry.getValue() >= 0) reserve(new Leg(new DirectedEdge(edge, true), 0, clear));
                if (entry.getValue() <= 0) reserve(new Leg(new DirectedEdge(edge, false), 0, clear));
            }
        }

        private void reserve(Leg leg) {
            edges.computeIfAbsent(leg.edge.edge(), e -> new ArrayList<>()).add(leg);
        }

        private void reserveNode(Passage passage, Interval interval) {
            nodes.computeIfAbsent(passage.node, p -> new ArrayList<>()).add(new NodeReservation(passage, interval));
        }

        public List<Interval> safeIntervals(Point point) {
            return safeIntervals(new Passage(null, point, null));
        }

        private List<Interval> safeIntervals(Passage passage) {
            List<Interval> occupied = nodes.entrySet().stream()
                    .filter(entry -> entry.getKey().distance(passage.node) < 14.5)
                    .flatMap(entry -> entry.getValue().stream())
                    .map(n -> {
                        double clearance = passage.clearance(n.passage);
                        return new Interval(n.interval.enter - clearance, n.interval.leave + clearance);
                    })
                    .sorted(Comparator.comparingDouble(Interval::enter)).toList();
            List<Interval> safe = new ArrayList<>();
            double begin = 0;
            for (Interval interval : occupied) {
                if (interval.enter > begin + EPS) safe.add(new Interval(begin, interval.enter));
                begin = Math.max(begin, interval.leave);
            }
            safe.add(new Interval(begin, Double.POSITIVE_INFINITY));
            return safe;
        }

        /** Earliest admissible entry, allowing convoys to overlap and preventing overtakes. */
        double nextEntry(DirectedEdge edge, double enter, double duration) {
            List<Leg> reserved = edges.getOrDefault(edge.edge(), List.of());
            double before;
            do {
                before = enter;
                for (Leg leg : reserved) {
                    if (leg.edge.forward() != edge.forward()) {
                        if (enter < leg.leave + CLEARANCE_SEC - EPS
                                && enter + duration > leg.enter - CLEARANCE_SEC + EPS)
                            enter = leg.leave + CLEARANCE_SEC;
                    } else {
                        boolean leads = enter <= leg.enter - HEADWAY_SEC + EPS
                                && enter + duration <= leg.leave - HEADWAY_SEC + EPS;
                        boolean follows = enter >= leg.enter + HEADWAY_SEC - EPS
                                && enter + duration >= leg.leave + HEADWAY_SEC - EPS;
                        if (!leads && !follows) enter = Math.max(leg.enter + HEADWAY_SEC,
                                leg.leave + HEADWAY_SEC - duration);
                    }
                }
            } while (enter > before + EPS);
            return enter;
        }
    }

    private static double turnSeconds(double inX, double inZ, Point node, Point next) {
        double penalty = TaxiwayGraph.turnPenalty(inX, inZ, node, next);
        return penalty >= 350 ? 4.0 : penalty > 0 ? 2.0 : 0.0;
    }

    private record State(Passage passage, int interval) {}
    private record Visit(State state, double arrival, double estimate) {}
    private record Parent(State state, Leg leg) {}

    public static Plan plan(TaxiwayGraph graph, Point from, Point goal, String runway,
                            boolean forbidRunwayEdges, double dirX, double dirZ,
                            ReservationTable table, double earliestLaunch, double goalReadySec) {
        return plan(graph, from, goal, runway, forbidRunwayEdges, dirX, dirZ,
                table, earliestLaunch, goalReadySec, Map.of());
    }

    static Plan plan(TaxiwayGraph graph, Point from, Point goal, String runway,
                     boolean forbidRunwayEdges, double dirX, double dirZ,
                     ReservationTable table, double earliestLaunch, double goalReadySec,
                     Map<Point, Double> earliestAtNode) {
        var network = graph.routeNetwork(from, goal, forbidRunwayEdges ? null : runway, Set.of());
        if (network == null) return null;
        Point start = network.start(), target = network.goal();
        Map<Passage, List<Interval>> safe = new HashMap<>();
        Map<State, Double> arrivals = new HashMap<>();
        Map<State, Parent> parents = new HashMap<>();
        PriorityQueue<Visit> open = new PriorityQueue<>(Comparator.comparingDouble(Visit::estimate)
                .thenComparingDouble(Visit::arrival));
        for (Passage passage : passages(network, null, start)) {
            var initial = safe.computeIfAbsent(passage, table::safeIntervals);
            for (int i = 0; i < initial.size(); i++) {
                double time = Math.max(earliestLaunch, initial.get(i).enter);
                if (time > initial.get(i).leave) continue;
                State state = new State(passage, i);
                arrivals.put(state, time);
                open.add(new Visit(state, time, time + start.distance(target) / SPEED));
            }
        }
        while (!open.isEmpty()) {
            Visit visit = open.remove();
            State state = visit.state;
            if (visit.arrival > arrivals.get(state) + EPS) continue;
            Passage passage = state.passage;
            Point node = passage.node;
            Interval current = safe.get(passage).get(state.interval);
            if (node.equals(target)) {
                if (current.leave >= Math.max(visit.arrival + MultiRunwayScheduler.T_ALIGN_SEC, goalReadySec) + EPS)
                    return reconstruct(state, arrivals, parents);
                continue;
            }
            Point next = passage.next;
            double inX = passage.prev == null ? dirX : node.x() - passage.prev.x();
            double inZ = passage.prev == null ? dirZ : node.z() - passage.prev.z();
            double travel = node.distance(next) / SPEED + turnSeconds(inX, inZ, node, next);
            Edge routeEdge = network.links().get(node).stream().filter(link -> link.to().equals(next))
                    .findFirst().orElseThrow().edge();
            DirectedEdge edge = new DirectedEdge(routeEdge, node.distance(routeEdge.a()) < next.distance(routeEdge.a()));
            for (Passage successorPassage : passages(network, node, next)) {
                List<Interval> intervals = safe.computeIfAbsent(successorPassage, table::safeIntervals);
                for (int i = 0; i < intervals.size(); i++) {
                    Interval interval = intervals.get(i);
                    double earliestArrival = Math.max(interval.enter, earliestAtNode.getOrDefault(next, 0.0));
                    double enter = table.nextEntry(edge, Math.max(visit.arrival, earliestArrival - travel), travel);
                    double leave = enter + travel;
                    if (enter > current.leave + EPS || leave > interval.leave + EPS) continue;
                    State successor = new State(successorPassage, i);
                    if (leave + EPS >= arrivals.getOrDefault(successor, Double.POSITIVE_INFINITY)) continue;
                    arrivals.put(successor, leave);
                    parents.put(successor, new Parent(state, new Leg(edge, enter, leave)));
                    open.add(new Visit(successor, leave, leave + next.distance(target) / SPEED));
                }
            }
        }
        return null;
    }

    private static List<Passage> passages(TaxiwayGraph.RouteNetwork network, Point prev, Point node) {
        if (node.equals(network.goal())) return List.of(new Passage(prev, node, null));
        return network.links().getOrDefault(node, List.of()).stream()
                .filter(link -> !link.to().equals(prev) && !link.to().equals(network.start()))
                .map(link -> new Passage(prev, node, link.to())).toList();
    }

    /** Move avoidable waits to the parking position so a delayed jet does not occupy a live junction. */
    public static Plan waitAtStand(Plan plan, ReservationTable table, double earliestLaunch, double goalReadySec) {
        if (plan == null || plan.legs.isEmpty()) return plan;
        List<Interval> offsets = new ArrayList<>();
        List<Leg> legs = new ArrayList<>();
        double time = 0;
        for (int i = 0; i < plan.legs.size(); i++) {
            var leg = plan.legs.get(i);
            offsets.add(new Interval(time, time));
            double duration = leg.leave - leg.enter;
            legs.add(new Leg(leg.edge, time, time + duration));
            time += duration;
        }
        offsets.add(new Interval(time, time));
        double launch = Math.max(earliestLaunch, plan.arrivalSec - time);
        while (true) {
            double nextLaunch = launch;
            for (int i = 0; i < offsets.size(); i++) {
                var node = offsets.get(i);
                double start = launch + node.enter;
                double end = launch + node.leave;
                if (i == offsets.size() - 1) end = Math.max(end + MultiRunwayScheduler.T_ALIGN_SEC, goalReadySec);
                for (Interval interval : table.safeIntervals(Passage.at(plan.path, i))) {
                    double enter = Math.max(start, interval.enter);
                    double leave = Math.max(end, enter + node.leave - node.enter);
                    if (leave <= interval.leave + EPS) {
                        nextLaunch = Math.max(nextLaunch, enter - node.enter);
                        break;
                    }
                }
                if (i < legs.size()) {
                    Leg leg = legs.get(i);
                    double entry = table.nextEntry(leg.edge, launch + leg.enter, leg.leave - leg.enter);
                    nextLaunch = Math.max(nextLaunch, entry - leg.enter);
                }
            }
            if (nextLaunch <= launch + EPS) break;
            launch = nextLaunch;
        }
        List<Interval> timedNodes = new ArrayList<>();
        List<Leg> timedLegs = new ArrayList<>();
        for (Interval offset : offsets) timedNodes.add(new Interval(launch + offset.enter, launch + offset.leave));
        for (Leg leg : legs) timedLegs.add(new Leg(leg.edge, launch + leg.enter, launch + leg.leave));
        return new Plan(plan.path, List.copyOf(timedNodes), List.copyOf(timedLegs), launch, launch + time);
    }

    private static Plan reconstruct(State goal, Map<State, Double> arrivals, Map<State, Parent> parents) {
        List<Point> path = new ArrayList<>();
        List<Leg> legs = new ArrayList<>();
        List<Interval> nodes = new ArrayList<>();
        double depart = arrivals.get(goal);
        for (State s = goal; s != null;) {
            path.add(s.passage.node);
            nodes.add(new Interval(arrivals.get(s), depart));
            Parent parent = parents.get(s);
            if (parent == null) break;
            legs.add(parent.leg);
            depart = parent.leg.enter;
            s = parent.state;
        }
        Collections.reverse(path);
        Collections.reverse(nodes);
        Collections.reverse(legs);
        double pushback = nodes.get(0).leave;
        // Pre-pushback waiting at a private stand is not junction occupancy.
        nodes.set(0, new Interval(pushback, pushback));
        return new Plan(List.copyOf(path), List.copyOf(nodes), List.copyOf(legs), pushback, arrivals.get(goal));
    }
}

