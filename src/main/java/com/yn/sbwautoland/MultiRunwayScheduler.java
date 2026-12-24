package com.yn.sbwautoland;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 100% generic Unified Multi-Runway Scheduler (交接17 Sections II, III.3, IV.A, IV.B, IV.C).
 *
 * <p>Works identically on 1-runway, 2-runway, 3..N-runway, crossing, V-converging, blind-end,
 * civilian pier, and extreme adversarial airports with ZERO hardcoded airport names or coordinates.
 */
public final class MultiRunwayScheduler {
    public static final double TAXI_SPEED_MPS = 6.4;
    public static final double T_ALIGN_SEC = 3.5;
    public static final double T_ROLL_STANDARD_SEC = 14.0;
    public static final double T_ROLL_EXTREME_SEC = 11.1;

    private MultiRunwayScheduler() {}

    public record DepartureRequest(int index, String standId, double x, double z, boolean heavy,
                                   AirportConfig.Airport.Hangar stand) {}

    public record RunwayLedger(String runwayId, double freeAtSec, RunwayTower.RunwayEnd lastEnd,
                               boolean landingActive, int queuedDepartures) {}

    public record DepartureAssignment(DepartureRequest request,
                                      AirportConfig.Airport.Runway runway,
                                      RunwayTower.RunwayEnd end,
                                      RunwayTower.EndGeometry endGeom,
                                      double taxiTimeSec,
                                      double estimatedFinishSec,
                                      List<TaxiwayGraph.DirectedEdge> trunkEdges,
                                      List<TaxiwayGraph.Point> route,
                                      int launchDelayTicks,
                                      SippTaxiPlanner.Plan trajectory) {}

    public record WavePlan(List<DepartureAssignment> assignments, List<DepartureRequest> unroutable) {}

    public record LandingRunwayStatus(AirportConfig.Airport.Runway runway, boolean inLaunchWave,
                                      int holdingStackCount, int takeoffQueueCount,
                                      boolean landingActive, boolean conflictGroupBusy) {}

    public record JunctionRedirect(AirportConfig.Airport.Runway runway, RunwayTower.RunwayEnd end,
                                   RunwayTower.EndGeometry endGeom, double estimatedFinishSec) {}

    // =========================================================================
    // 1. Unified Min-Makespan Marginal ETA Departure Wave Planner
    // =========================================================================

    public static WavePlan planDepartureWave(AirportConfig.Airport airport,
                                             List<DepartureRequest> requests,
                                             Map<String, RunwayLedger> initialLedgers,
                                             Map<TaxiwayGraph.Edge, Integer> existingDirectedFlow,
                                             boolean extremeMode) {
        SippTaxiPlanner.ReservationTable reservations = new SippTaxiPlanner.ReservationTable();
        reservations.reserveActiveFlow(existingDirectedFlow);
        return planDepartureWaveWithReservations(airport, requests, initialLedgers, reservations, extremeMode);
    }

    public static WavePlan planDepartureWaveWithReservations(AirportConfig.Airport airport,
                                             List<DepartureRequest> requests,
                                             Map<String, RunwayLedger> initialLedgers,
                                             SippTaxiPlanner.ReservationTable initialReservations,
                                             boolean extremeMode) {
        if (airport == null || requests == null || requests.isEmpty()) {
            return new WavePlan(List.of(), List.of());
        }
        AirportTopology topo = airport.topology();
        TaxiwayGraph graph = airport.taxiwayGraph();
        List<AirportConfig.Airport.Runway> allRunways = airport.runways();

        Map<String, RunwayTower.RunwayGeometry> geomMap = new HashMap<>();
        for (AirportConfig.Airport.Runway rw : allRunways) {
            geomMap.put(rw.id, RunwayTower.RunwayGeometry.from(airport, rw));
        }

        // Only reachable, length-eligible runway ends participate in priority and assignment.
        Map<Integer, List<RunwayOption>> options = new HashMap<>();
        Map<Integer, Map<RunwayOption, Double>> taxiTimes = new HashMap<>();
        Map<Integer, Double> nearestTaxiSec = new HashMap<>();
        List<DepartureRequest> pending = new ArrayList<>();
        List<DepartureRequest> unroutable = new ArrayList<>();
        for (DepartureRequest req : requests) {
            List<RunwayOption> reachable = new ArrayList<>();
            for (var rw : allRunways) {
                if (!RunwayTower.isRunwayEligible(rw, req.heavy())) continue;
                var geom = geomMap.get(rw.id);
                boolean backtrack = topo.isBacktrackOnly(rw.id);
                for (var end : departureEnds(geom, req.heavy())) {
                    var option = new RunwayOption(rw, geom, end, backtrack);
                    double time = estimateDeparture(graph, req, option);
                    if (!Double.isFinite(time)) continue;
                    reachable.add(option);
                    taxiTimes.computeIfAbsent(req.index(), ignored -> new HashMap<>()).put(option, time);
                    nearestTaxiSec.merge(req.index(), time, Math::min);
                }
            }
            if (reachable.isEmpty()) unroutable.add(req);
            else {
                options.put(req.index(), reachable);
                pending.add(req);
            }
        }
        Comparator<DepartureRequest> priority = Comparator
                .comparingLong((DepartureRequest req) -> options.get(req.index()).stream()
                        .map(o -> o.runway.id).distinct().count())
                .thenComparingDouble(req -> nearestTaxiSec.get(req.index()))
                .thenComparingInt(DepartureRequest::index);
        pending.sort(priority);

        WavePlan best = schedule(graph, topo, allRunways, pending, options, taxiTimes, initialLedgers,
                initialReservations, extremeMode, unroutable, Map.of(), false);
        // Preserve same-apron far-end-first by testing alternative orders among equally
        // constrained requests. Each trial recomputes the entire greedy allocation; if its
        // physical exit order requires correction, replay its selected ends with SIPP in the
        // original order. Direct exchanges can spend up to two alignment cycles when their
        // free-flow taxi saving covers that cost.
        List<DepartureRequest> order = new ArrayList<>(pending);
        double baseMakespan = makespan(best);
        int maxPasses = pending.size() > 30 ? 1 : (pending.size() > 24 ? 2 : 3);
        int pairLimit = pending.size() > 30 ? 3 : (pending.size() > 20 ? 6 : Integer.MAX_VALUE);
        record SwapPair(DepartureAssignment a, DepartureAssignment b, double aa, double gain) {}
        for (int pass = 0; pass < maxPasses; pass++) {
            WavePlan improved = best;
            List<DepartureRequest> improvedOrder = order;
            double bestGain = 0;
            List<SwapPair> pairs = new ArrayList<>();
            for (var a : best.assignments()) for (var b : best.assignments()) {
                if (a == b || a.runway().id.equals(b.runway().id) || !sameApron(a.request(), b.request())
                        || topo.corridorForStand(a.request().standId()) != null
                        || topo.corridorForStand(b.request().standId()) != null
                        || priorityCount(options, a.request()) != priorityCount(options, b.request())) continue;
                double aa = optionTime(taxiTimes, a.request(), a), bb = optionTime(taxiTimes, b.request(), b);
                double ab = optionTime(taxiTimes, a.request(), b), ba = optionTime(taxiTimes, b.request(), a);
                double gain = aa - Math.max(ab, ba);
                if (aa <= bb || gain <= 1.5 || ab + ba > aa + bb + 2.0) continue;
                if (order.indexOf(b.request()) >= order.indexOf(a.request())) continue;
                pairs.add(new SwapPair(a, b, aa, gain));
            }
            if (pairs.size() > pairLimit) {
                pairs.sort(Comparator.comparingDouble(SwapPair::gain).reversed());
                pairs = pairs.subList(0, pairLimit);
            }
            for (var pair : pairs) {
                var a = pair.a();
                var b = pair.b();
                double aa = pair.aa();
                double gain = pair.gain();
                List<DepartureRequest> swapped = new ArrayList<>(order);
                java.util.Collections.swap(swapped, order.indexOf(a.request()), order.indexOf(b.request()));
                List<DepartureRequest> deferred = new ArrayList<>(order);
                deferred.remove(b.request());
                deferred.add(deferred.indexOf(a.request()) + 1, b.request());
                List<DepartureRequest> last = new ArrayList<>(order);
                last.remove(b.request());
                int end = last.size();
                while (end > 0 && priorityCount(options, last.get(end - 1)) > priorityCount(options, b.request())) end--;
                last.add(end, b.request());
                for (var trialOrder : new java.util.LinkedHashSet<>(List.of(swapped, deferred, last))) {
                    WavePlan trial = schedule(graph, topo, allRunways, trialOrder, options, taxiTimes, initialLedgers,
                            initialReservations, extremeMode, unroutable, Map.of(), false);
                    if (trial.unroutable().size() != best.unroutable().size()) continue;
                    var newA = trial.assignments().stream().filter(x -> x.request().equals(a.request())).findFirst().orElseThrow();
                    var newB = trial.assignments().stream().filter(x -> x.request().equals(b.request())).findFirst().orElseThrow();
                    double actualGain = newB.runway().id.equals(a.runway().id)
                            ? Math.max(0, aa - Math.max(optionTime(taxiTimes, a.request(), newA),
                                    optionTime(taxiTimes, b.request(), newB))) : 0;
                    if (!frontToBack(trial)) {
                        if (actualGain <= 0) continue;
                        Map<Integer, RunwayOption> destinations = new HashMap<>();
                        for (var x : trial.assignments()) destinations.put(x.request().index(), options.get(x.request().index()).stream()
                                .filter(o -> o.runway.id.equals(x.runway().id) && o.end == x.end()).findFirst().orElseThrow());
                        trial = schedule(graph, topo, allRunways, pending, options, taxiTimes, initialLedgers,
                                initialReservations, extremeMode, unroutable, destinations, true);
                        if (!frontToBack(trial)) continue;
                    }
                    if (makespan(trial) <= baseMakespan + T_ALIGN_SEC + 1e-6
                            && (actualGain > bestGain || actualGain >= bestGain && makespan(trial) < makespan(improved) - 1e-6)) {
                        improved = trial;
                        improvedOrder = trialOrder;
                        bestGain = actualGain;
                    }
                }
                Map<Integer, RunwayOption> exchanged = new HashMap<>();
                for (var x : best.assignments()) {
                    var target = x == a ? b : x == b ? a : x;
                    RunwayOption destination = options.get(x.request().index()).stream()
                            .filter(o -> o.runway.id.equals(target.runway().id) && o.end == target.end())
                            .findFirst().orElse(null);
                    if (destination != null) exchanged.put(x.request().index(), destination);
                }
                if (exchanged.size() != best.assignments().size()) continue;
                WavePlan exchange = schedule(graph, topo, allRunways, pending, options, taxiTimes, initialLedgers,
                        initialReservations, extremeMode, unroutable, exchanged, false);
                if (!frontToBack(exchange)) exchange = schedule(graph, topo, allRunways, exitOrder(pending, exchange),
                        options, taxiTimes, initialLedgers, initialReservations, extremeMode, unroutable, exchanged, true);
                if (exchange.unroutable().size() == best.unroutable().size() && frontToBack(exchange)
                        && makespan(exchange) <= baseMakespan + Math.min(2 * T_ALIGN_SEC, gain) + 1e-6
                        && (gain > bestGain || gain >= bestGain && makespan(exchange) < makespan(improved) - 1e-6)) {
                    improved = exchange;
                    improvedOrder = pending;
                    bestGain = gain;
                }
            }
            if (improved == best) break;
            best = improved;
            order = improvedOrder;
        }
        if (!frontToBack(best)) {
            // Gate holding may put a downstream stand's slot later than a jet behind it.
            // Replay the selected ends in physical exit order, then enforce the shared-edge headway.
            Map<Integer, RunwayOption> destinations = new HashMap<>();
            for (var x : best.assignments()) destinations.put(x.request().index(), options.get(x.request().index()).stream()
                    .filter(o -> o.runway.id.equals(x.runway().id) && o.end == x.end()).findFirst().orElseThrow());
            List<DepartureRequest> ordered = exitOrder(pending, best);
            WavePlan repaired = schedule(graph, topo, allRunways, ordered, options, taxiTimes, initialLedgers,
                    initialReservations, extremeMode, unroutable, destinations, true);
            WavePlan flexible = schedule(graph, topo, allRunways, ordered, options, taxiTimes, initialLedgers,
                    initialReservations, extremeMode, unroutable, Map.of(), true);
            boolean repairedValid = repaired.unroutable().size() == best.unroutable().size() && frontToBack(repaired);
            boolean flexibleValid = flexible.unroutable().size() == best.unroutable().size() && frontToBack(flexible);
            if (flexibleValid && (!repairedValid || makespan(flexible) < makespan(repaired) - 1e-6)) best = flexible;
            else if (repairedValid) best = repaired;
        }
        return best;
    }

    private static List<DepartureRequest> exitOrder(List<DepartureRequest> original, WavePlan wave) {
        List<DepartureRequest> remaining = new ArrayList<>(original);
        List<DepartureRequest> ordered = new ArrayList<>();
        Map<DepartureRequest, DepartureAssignment> assignments = new HashMap<>();
        for (var assignment : wave.assignments()) assignments.put(assignment.request(), assignment);
        while (!remaining.isEmpty()) {
            var next = remaining.stream().filter(request -> remaining.stream().noneMatch(other ->
                    leads(assignments.get(other), assignments.get(request)))).findFirst().orElse(remaining.get(0));
            ordered.add(next);
            remaining.remove(next);
        }
        return ordered;
    }

    private static long priorityCount(Map<Integer, List<RunwayOption>> options, DepartureRequest req) {
        return options.get(req.index()).stream().map(o -> o.runway.id).distinct().count();
    }

    private static boolean frontToBack(WavePlan wave) {
        for (var a : wave.assignments()) for (var b : wave.assignments()) {
            if (!frontToBack(a, b)) return false;
        }
        return true;
    }

    private static boolean leads(DepartureAssignment a, DepartureAssignment b) {
        if (a == null || b == null || a == b || a.runway().id.equals(b.runway().id)
                || a.trunkEdges().isEmpty() || b.trunkEdges().isEmpty()) return false;
        var lead = a.trunkEdges().get(0);
        var follow = b.trunkEdges().get(0);
        return !lead.equals(follow) && b.trunkEdges().contains(lead) && !a.trunkEdges().contains(follow);
    }

    private static double leadTime(DepartureAssignment a, DepartureAssignment b) {
        var edge = a.trunkEdges().get(0);
        double first = a.trajectory().legs().stream().filter(l -> l.edge().equals(edge)).findFirst().orElseThrow().enter();
        double second = b.trajectory().legs().stream().filter(l -> l.edge().equals(edge)).findFirst().orElseThrow().enter();
        return first + SippTaxiPlanner.HEADWAY_SEC - second;
    }

    private static boolean frontToBack(DepartureAssignment a, DepartureAssignment b) {
        return !leads(a, b) || leadTime(a, b) <= 1e-6;
    }

    private static double makespan(WavePlan wave) {
        return wave.assignments().stream().mapToDouble(DepartureAssignment::estimatedFinishSec).max().orElse(0);
    }

    private static double optionTime(Map<Integer, Map<RunwayOption, Double>> times, DepartureRequest request,
                                     DepartureAssignment target) {
        return times.get(request.index()).entrySet().stream().filter(e -> e.getKey().runway.id.equals(target.runway().id)
                && e.getKey().end == target.end()).mapToDouble(Map.Entry::getValue).findFirst().orElse(Double.POSITIVE_INFINITY);
    }

    private static boolean sameApron(DepartureRequest a, DepartureRequest b) {
        if (a.stand() == null || b.stand() == null) return false;
        return Math.abs(a.stand().entryZ - b.stand().entryZ) <= 2.0
                    && Math.abs(a.stand().parkX - b.stand().parkX) <= 420.0
                || Math.abs(a.stand().entryX() - b.stand().entryX()) <= 2.0
                    && Math.abs(a.stand().parkZ - b.stand().parkZ) <= 420.0;
    }

    private static WavePlan schedule(TaxiwayGraph graph, AirportTopology topo, List<AirportConfig.Airport.Runway> allRunways,
                                     List<DepartureRequest> order, Map<Integer, List<RunwayOption>> options,
                                     Map<Integer, Map<RunwayOption, Double>> taxiTimes, Map<String, RunwayLedger> initialLedgers, SippTaxiPlanner.ReservationTable initialReservations,
                                     boolean extremeMode, List<DepartureRequest> disconnected,
                                     Map<Integer, RunwayOption> fixed, boolean enforcePrecedence) {
        List<DepartureRequest> pending = new ArrayList<>(order);
        List<DepartureRequest> unroutable = new ArrayList<>(disconnected);
        Map<String, Double> freeAt = new HashMap<>();
        Map<String, Double> lastRelease = new HashMap<>();
        Map<String, RunwayTower.RunwayEnd> lastEnd = new HashMap<>();
        Map<String, Boolean> lastHeavy = new HashMap<>();
        for (var rw : allRunways) {
            RunwayLedger ledger = initialLedgers == null ? null : initialLedgers.get(rw.id);
            double available = ledger == null ? 0 : ledger.freeAtSec();
            if (ledger != null) {
                if (ledger.landingActive()) available = Math.max(available, 45.0);
                if (ledger.lastEnd() != null) lastEnd.put(rw.id, ledger.lastEnd());
            }
            freeAt.put(rw.id, available);
            // An existing ledger does not carry the release timestamp. Treat its remaining
            // occupancy conservatively until we schedule a known departure release.
            if (available > 0) lastRelease.put(rw.id, available);
        }
        SippTaxiPlanner.ReservationTable reservations = initialReservations == null
                ? new SippTaxiPlanner.ReservationTable() : initialReservations.copy();
        Map<RunwayOption, Double> legacyLaneReady = new HashMap<>();
        double tRoll = extremeMode ? T_ROLL_EXTREME_SEC : T_ROLL_STANDARD_SEC;
        List<DepartureAssignment> assigned = new ArrayList<>();
        while (!pending.isEmpty()) {
            // A corridor is a physical precedence constraint, even when the deeper jet is heavier.
            DepartureRequest req = pending.stream().filter(r -> pending.stream().noneMatch(other ->
                    nearerCorridorMouth(topo, other, r))).findFirst().orElseThrow();
            pending.remove(req);
            double earliestLaunch = 0;
            Map<TaxiwayGraph.Point, Double> earliestAtNode = new HashMap<>();
            var corridor = topo.corridorForStand(req.standId());
            for (var previous : assigned) {
                if (nearerCorridorMouth(topo, previous.request(), req)) {
                    earliestLaunch = Math.max(earliestLaunch,
                            previous.launchDelayTicks() / 20.0 + SippTaxiPlanner.HEADWAY_SEC);
                    if (previous.trajectory() != null) {
                        int mouthIndex = previous.route().indexOf(corridor.mouth());
                        if (mouthIndex >= 0) earliestAtNode.merge(corridor.mouth(),
                                previous.trajectory().nodes().get(mouthIndex).leave() + SippTaxiPlanner.HEADWAY_SEC, Math::max);
                    }
                }
            }
            // Include the downstream tail when a stand's pushback controls a dead-end corridor.
            double corridorTail = pending.stream().filter(other -> nearerCorridorMouth(topo, req, other))
                    .mapToDouble(other -> taxiTimes.get(other.index()).values().stream()
                            .mapToDouble(Double::doubleValue).min().orElse(0)).max().orElse(0);
            RunwayOption best = null;
            SippTaxiPlanner.Plan bestPlan = null;
            int bestPrecedenceViolations = Integer.MAX_VALUE;
            double bestScore = Double.POSITIVE_INFINITY;
            double bestArrival = Double.POSITIVE_INFINITY;
            double bestFinish = Double.POSITIVE_INFINITY;
            double bestAvailable = Double.POSITIVE_INFINITY;
            double bestLaunch = 0;
            for (var option : fixed.containsKey(req.index()) ? List.of(fixed.get(req.index())) : options.get(req.index())) {
                var rw = option.runway;
                var geom = option.geometry;
                double available = freeAt.get(rw.id);
                for (var release : lastRelease.entrySet()) {
                    double separation = topo.runwaySeparationSeconds(release.getKey(), rw.id);
                    if (separation > 0)
                        available = Math.max(available, release.getValue() + separation);
                }
                var prevEnd = lastEnd.get(rw.id);
                boolean prevHeavy = lastHeavy.getOrDefault(rw.id, rw.heavyAllowed);
                boolean pingPong = !option.backtrack && geom.bidirectional() && prevEnd != null
                        && option.end != prevEnd && RunwayTower.canOppositePrePosition(
                        RunwayTower.computeTargetRollDist(geom.usableLength(), prevHeavy),
                        prevHeavy, req.heavy(), geom.usableLength());
                double deltaGap = pingPong ? 0 : T_ALIGN_SEC;
                double ready = available + deltaGap;
                double freeFlowTaxi = taxiTimes.get(req.index()).get(option);
                double pushback = Math.max(earliestLaunch, ready - freeFlowTaxi - 15.0);
                SippTaxiPlanner.Plan path = graph == null ? null : planTaxi(graph, req, option,
                        reservations, pushback, ready, earliestAtNode);
                if (graph != null && path == null) continue;
                double launch = 0;
                double arrival = 0;
                double finish = 0;
                DepartureAssignment candidate = null;
                for (int attempt = 0; attempt <= assigned.size(); attempt++) {
                    launch = path == null ? Math.max(pushback, legacyLaneReady.getOrDefault(option, 0.0))
                            : path.pushbackDelaySec();
                    arrival = path == null ? launch + freeFlowTaxi : path.arrivalSec();
                    finish = Math.max(arrival + T_ALIGN_SEC, ready) + tRoll;
                    candidate = new DepartureAssignment(req, rw, option.end, geom.end(option.end), arrival - launch,
                            finish, path == null ? List.of() : graph.directedTrunkEdges(path.path()),
                            path == null ? List.of() : path.path(), (int)Math.round(launch * 20), path);
                    if (!enforcePrecedence || path == null || attempt == assigned.size()) break;
                    double delay = 0;
                    for (var previous : assigned) {
                        if (leads(previous, candidate)) delay = Math.max(delay, leadTime(previous, candidate));
                    }
                    if (delay <= 1e-6) break;
                    var later = planTaxi(graph, req, option, reservations, launch + delay, ready, earliestAtNode);
                    if (later == null) break;
                    path = later;
                }
                double score = corridorTail > 0 ? Math.max(finish,
                        launch + SippTaxiPlanner.HEADWAY_SEC + corridorTail + T_ALIGN_SEC + tRoll) : finish;
                int violations = 0;
                if (enforcePrecedence) for (var previous : assigned) {
                    if (!frontToBack(previous, candidate) || !frontToBack(candidate, previous)) violations++;
                }
                if (violations < bestPrecedenceViolations || violations == bestPrecedenceViolations
                        && (score < bestScore - 1e-6 || Math.abs(score - bestScore) <= 1e-6
                        && (finish < bestFinish - 1e-6 || Math.abs(finish - bestFinish) <= 1e-6
                        && (available < bestAvailable - 1e-6 || Math.abs(available - bestAvailable) <= 1e-6 && arrival < bestArrival)))) {
                    bestPrecedenceViolations = violations;
                    bestScore = score;
                    best = option;
                    bestPlan = path;
                    bestArrival = arrival;
                    bestFinish = finish;
                    bestAvailable = available;
                    bestLaunch = launch;
                }
            }
            if (best == null) {
                unroutable.add(req);
                continue;
            }
            freeAt.put(best.runway.id, bestFinish);
            lastRelease.put(best.runway.id, bestFinish - tRoll);
            lastEnd.put(best.runway.id, best.end);
            lastHeavy.put(best.runway.id, req.heavy());
            if (bestPlan != null) reservations.commit(bestPlan, bestFinish - tRoll);
            else legacyLaneReady.put(best, bestLaunch + (req.heavy() ? 2.5 : 1.5));
            List<TaxiwayGraph.Point> route = bestPlan == null ? List.of() : bestPlan.path();
            double delay = bestLaunch;
            assigned.add(new DepartureAssignment(req, best.runway, best.end, best.geometry.end(best.end),
                    bestArrival - delay, bestFinish, graph == null ? List.of() : graph.directedTrunkEdges(route),
                    route, (int)Math.round(delay * 20), bestPlan));
        }
        assigned.sort(Comparator.comparingInt(DepartureAssignment::launchDelayTicks)
                .thenComparingDouble(DepartureAssignment::taxiTimeSec));
        return new WavePlan(List.copyOf(assigned), List.copyOf(unroutable));
    }

    private record RunwayOption(AirportConfig.Airport.Runway runway, RunwayTower.RunwayGeometry geometry,
                                RunwayTower.RunwayEnd end, boolean backtrack) {}

    private static List<RunwayTower.RunwayEnd> departureEnds(RunwayTower.RunwayGeometry geom, boolean heavy) {
        if (!geom.bidirectional()) {
            return List.of(RunwayTower.RunwayEnd.END_A);
        }
        double endBLen = geom.endA().distanceTo(geom.endB().startX(), geom.endB().startZ());
        if (RunwayTower.classifyLengthTier(endBLen, heavy) == RunwayTower.RunwayLengthTier.BANNED) {
            return List.of(RunwayTower.RunwayEnd.END_A);
        }
        return List.of(RunwayTower.RunwayEnd.END_A, RunwayTower.RunwayEnd.END_B);
    }

    private static boolean nearerCorridorMouth(AirportTopology topo, DepartureRequest first, DepartureRequest second) {
        var corridor = topo.corridorForStand(second.standId());
        return corridor != null && corridor == topo.corridorForStand(first.standId())
                && corridor.depthOfStand(first.standId()) < corridor.depthOfStand(second.standId());
    }

    private static SippTaxiPlanner.Plan planTaxi(TaxiwayGraph graph, DepartureRequest req, RunwayOption option,
                                                SippTaxiPlanner.ReservationTable table, double launch, double ready,
                                                Map<TaxiwayGraph.Point, Double> earliestAtNode) {
        var end = option.geometry.end(option.end);
        double yaw = req.stand() == null ? 0 : Math.toRadians(req.stand().exitYaw);
        var plan = SippTaxiPlanner.plan(graph, new TaxiwayGraph.Point(req.x(), req.z()),
                new TaxiwayGraph.Point(end.startX(), end.startZ()), option.runway.id, !option.backtrack,
                req.stand() == null ? 0 : -Math.sin(yaw), req.stand() == null ? 0 : Math.cos(yaw),
                table, launch, ready, earliestAtNode);
        return SippTaxiPlanner.waitAtStand(plan, table, launch, ready);
    }

    private static double estimateDeparture(TaxiwayGraph graph, DepartureRequest req, RunwayOption option) {
        if (graph == null) return option.geometry.end(option.end).distanceTo(req.x(), req.z()) / TAXI_SPEED_MPS;
        var plan = planTaxi(graph, req, option, new SippTaxiPlanner.ReservationTable(), 0, 0, Map.of());
        return plan == null ? Double.POSITIVE_INFINITY : plan.arrivalSec();
    }

    // =========================================================================
    // 2. Dynamic Junction Re-evaluation (分流路口二次动态纠偏)
    // =========================================================================

    public static JunctionRedirect reevaluateAtJunction(AirportConfig.Airport airport,
                                                        double x, double z, boolean heavy,
                                                        String currentRunwayId,
                                                        RunwayTower.RunwayEnd currentEnd,
                                                        Map<String, RunwayLedger> ledgers,
                                                        boolean extremeMode) {
        if (airport == null || airport.runways().size() < 2) return null;
        RunwayLedger curLedger = ledgers != null ? ledgers.get(currentRunwayId) : null;
        boolean curInterrupted = curLedger != null && (curLedger.landingActive() || curLedger.queuedDepartures() >= 3);
        AirportTopology topo = airport.topology();
        TaxiwayGraph graph = airport.taxiwayGraph();
        double tRoll = extremeMode ? T_ROLL_EXTREME_SEC : T_ROLL_STANDARD_SEC;

        double currentEst = Double.POSITIVE_INFINITY;
        AirportConfig.Airport.Runway bestRw = null;
        RunwayTower.RunwayEnd bestEnd = null;
        RunwayTower.EndGeometry bestGeom = null;
        double bestEst = Double.POSITIVE_INFINITY;

        for (AirportConfig.Airport.Runway rw : airport.runways()) {
            if (!RunwayTower.isRunwayEligible(rw, heavy)) continue;
            RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(airport, rw);
            RunwayLedger ledger = ledgers != null ? ledgers.get(rw.id) : null;
            double availAt = ledger != null ? ledger.freeAtSec() : 0.0;
            if (ledger != null && ledger.landingActive()) availAt = Math.max(availAt, 120.0);

            for (RunwayTower.RunwayEnd end : departureEnds(geom, heavy)) {
                double taxi = estimateDeparture(graph, new DepartureRequest(0, null, x, z, heavy, null),
                        new RunwayOption(rw, geom, end, topo.isBacktrackOnly(rw.id)));
                if (!Double.isFinite(taxi)) continue;
                double est = Math.max(taxi + T_ALIGN_SEC, availAt) + tRoll;
                if (rw.id.equals(currentRunwayId) && end == currentEnd) {
                    currentEst = est;
                }
                if (est < bestEst) {
                    bestEst = est;
                    bestRw = rw;
                    bestEnd = end;
                    bestGeom = geom.end(end);
                }
            }
        }

        double requiredGain = curInterrupted ? 12.0 : 18.0;
        if (bestRw != null && !bestRw.id.equals(currentRunwayId) && bestEst + requiredGain < currentEst) {
            return new JunctionRedirect(bestRw, bestEnd, bestGeom, bestEst);
        }
        return null;
    }

    // =========================================================================
    // 3. Multi-Runway Landing Selection Formula (交接17 Section III.3)
    // =========================================================================

    /**
     * Selects the optimal landing runway for a returning aircraft:
     * cost(R) = (inLaunchWave ? 200 : 0) + (holdingStackCount * 100) + (taxiReturnSec * 0.1)
     *
     * <p>For MAYDAY (<15% fuel/energy or <30% HP):
     * strongly prefers any idle/free runway (no launch wave, no active landing) to avoid interrupting launches;
     * if all eligible runways are busy, picks the one with the smallest departure queue for single-plane preemption.
     */
    public static AirportConfig.Airport.Runway selectLandingRunway(AirportConfig.Airport airport,
                                                                   List<LandingRunwayStatus> statuses,
                                                                   boolean heavy,
                                                                   boolean isMayday,
                                                                   AirportConfig.Airport.Hangar targetHangar) {
        if (airport == null || statuses == null || statuses.isEmpty()) return null;
        TaxiwayGraph graph = airport.taxiwayGraph();
        AirportConfig.Airport.Runway best = null;
        double bestCost = Double.POSITIVE_INFINITY;

        for (LandingRunwayStatus st : statuses) {
            AirportConfig.Airport.Runway rw = st.runway();
            if (!RunwayTower.isRunwayEligible(rw, heavy)) continue;

            double taxiReturnSec = estimateReturnTaxiSeconds(graph, rw, targetHangar);
            if (!Double.isFinite(taxiReturnSec)) continue;

            double cost;
            if (isMayday) {
                // MAYDAY priority: free runway first (0 launch-wave interruption!), then smallest queue
                double busyPenalty = (st.landingActive() || st.conflictGroupBusy()) ? 800.0 : 0.0;
                double launchPenalty = st.inLaunchWave() ? (400.0 + st.takeoffQueueCount() * 40.0) : 0.0;
                cost = busyPenalty + launchPenalty + st.holdingStackCount() * 20.0 + taxiReturnSec * 0.1;
            } else {
                // Exact formula from 交接17 Section III.3:
                // cost(R) = (inLaunchWave ? 200 : 0) + (holdingStackCount * 100) + (taxiReturnSec * 0.1)
                cost = (st.inLaunchWave() ? 200.0 : 0.0)
                        + (st.holdingStackCount() * 100.0)
                        + (taxiReturnSec * 0.1);
            }

            if (cost < bestCost) {
                bestCost = cost;
                best = rw;
            }
        }
        return best;
    }

    public static double estimateReturnTaxiSeconds(TaxiwayGraph graph, AirportConfig.Airport.Runway rw,
                                                   AirportConfig.Airport.Hangar targetHangar) {
        if (rw == null) return Double.POSITIVE_INFINITY;
        if (targetHangar == null) return 0.0;
        double exitAlong = rw.runwayLength * 0.65;
        if (graph != null) {
            double ret = graph.findRapidExitAlong(rw);
            if (ret > 0) exitAlong = ret;
        }
        double exitX = rw.touchdownX + rw.fwdX() * exitAlong;
        double exitZ = rw.touchdownZ + rw.fwdZ() * exitAlong;
        if (graph == null) {
            return Math.hypot(targetHangar.entryX() - exitX, targetHangar.entryZ - exitZ) / TAXI_SPEED_MPS;
        }
        TaxiwayGraph.Point from = new TaxiwayGraph.Point(exitX, exitZ);
        TaxiwayGraph.Point to = new TaxiwayGraph.Point(targetHangar.entryX(), targetHangar.entryZ);
        List<TaxiwayGraph.Point> path = graph.route(from, to, rw.id, Set.of(), Set.of(), 0.0, 0.0, false);
        if (path.isEmpty()) return Double.POSITIVE_INFINITY;
        return graph.pathLength(path) / TAXI_SPEED_MPS;
    }

    // =========================================================================
    // 4. Single-Lane Dead-End Corridor Token (防民航指廊/死胡同一进一出顶死)
    // =========================================================================

    public enum CorridorDirection {
        NONE,
        OUTBOUND,
        INBOUND
    }

    public static final class CorridorTokenManager {
        private record CorridorKey(Object level, AirportConfig.Airport airport, String id) {}
        private static final Map<CorridorKey, CorridorState> STATES = new ConcurrentHashMap<>();

        private static final class CorridorState {
            volatile CorridorDirection direction = CorridorDirection.NONE;
            final Set<Integer> holders = ConcurrentHashMap.newKeySet();
        }

        private static CorridorKey key(Object levelKey, AirportConfig.Airport ap, String corridorId) {
            return new CorridorKey(levelKey, ap, corridorId);
        }

        public static boolean tryAcquire(Object levelKey, AirportConfig.Airport ap, String corridorId,
                                         int aircraftId, CorridorDirection desiredDir) {
            if (corridorId == null || desiredDir == CorridorDirection.NONE) return true;
            CorridorState state = STATES.compute(key(levelKey, ap, corridorId), (k, old) -> {
                CorridorState st = old != null ? old : new CorridorState();
                if (st.direction == CorridorDirection.NONE || st.direction == desiredDir) {
                    st.direction = desiredDir;
                    st.holders.add(aircraftId);
                }
                return st;
            });
            return state.direction == desiredDir && state.holders.contains(aircraftId);
        }

        public static void release(Object levelKey, AirportConfig.Airport ap, String corridorId, int aircraftId) {
            if (corridorId != null) release(key(levelKey, ap, corridorId), aircraftId);
        }

        private static void release(CorridorKey key, int aircraftId) {
            STATES.computeIfPresent(key, (k, state) -> {
                state.holders.remove(aircraftId);
                return state.holders.isEmpty() ? null : state;
            });
        }

        public static void releaseAll(int aircraftId) {
            for (CorridorKey key : STATES.keySet()) release(key, aircraftId);
        }

        public static CorridorDirection directionOf(Object levelKey, AirportConfig.Airport ap, String corridorId) {
            CorridorState st = STATES.get(key(levelKey, ap, corridorId));
            return st != null ? st.direction : CorridorDirection.NONE;
        }

        public static void clearAll() {
            STATES.clear();
        }
    }

}
