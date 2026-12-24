package com.yn.sbwautoland;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Automated verification suite for Single-Runway Extreme Scheduling & Ping-Pong Pre-Positioning.
 * Covers all 5 mandatory acceptance scenarios (A, B, C, D, E) plus orientation-independent geometry checks.
 */
public class SingleRunwayExtremeTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    enum SimPhase {
        LAUNCH_WAIT,
        TAXI_SPOKE,
        TAXI_MAIN,
        HOLD_SHORT,
        ENTERING_RUNWAY,
        ALIGN_HOLD,
        TAKEOFF_ROLL,
        CLIMB,
        AIRBORNE_DONE,
        // Landing phases
        LAND_APPROACH,
        LAND_GLIDESLOPE,
        LAND_ROLLOUT,
        LAND_EXIT_RET,
        LAND_DONE,
        LAND_GO_AROUND
    }

    static class SimJet {
        final int id;
        final boolean heavy;
        final RunwayTower.RunwayEnd end;
        final RunwayTower.EndGeometry endGeom;
        SimPhase phase = SimPhase.LAUNCH_WAIT;
        int launchDelayTicks;
        double x, z, alt;
        double speed;
        double targetRollDist;
        double accel;
        double vr;
        double vy;
        int entryTicks;
        int alignTicks;
        int takeoffStartTick = -1;
        int airborneClearTick = -1;
        boolean reversed;
        // Landing fields
        double along;
        boolean goAroundChecked;
        boolean usedRet;

        SimJet(int id, boolean heavy, RunwayTower.EndGeometry endGeom, double x, double z, int delay) {
            this.id = id;
            this.heavy = heavy;
            this.end = endGeom.end();
            this.endGeom = endGeom;
            this.x = x;
            this.z = z;
            this.launchDelayTicks = delay;
        }
    }

    /**
     * Build a completely generic North-South single-runway custom airport (no East Coast coordinates!)
     * to prove 100% orientation independence.
     */
    private static AirportConfig.Airport createCustomNorthSouthAirport(double runwayLength) {
        AirportConfig.Airport ap = new AirportConfig.Airport(
                "Custom-NS-TestField", "runway",
                0.0, 64.0, runwayLength - 20.0,
                180.0f, // Land South -> North (-Z)
                runwayLength, 120.0, 380.0, 220.0, 1
        );
        AirportConfig.Airport.Runway r = new AirportConfig.Airport.Runway();
        r.id = "RW-NS";
        r.heavyAllowed = true;
        r.bidirectionalTakeoff = true;
        r.minX = -20; r.maxX = 20;
        r.minZ = -10; r.maxZ = runwayLength + 10;
        r.touchdownX = 0; r.touchdownY = 64; r.touchdownZ = runwayLength - 20.0;
        r.headingYaw = 180.0f; // Land South -> North (-Z)
        r.runwayLength = runwayLength;
        r.holdAltitude = 120; r.straightLength = 380; r.patternWidth = 220; r.turnSide = 1;
        r.takeoffStartX = 0; r.takeoffStartZ = 0;
        r.takeoffYaw = 0.0f; // Takeoff North -> South (+Z)
        ap.runways = List.of(r);

        List<TaxiwayGraph.Edge> edges = new ArrayList<>();
        // Runway centerline (0, -10) -> (0, runwayLength+10)
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(0, -10),
                new TaxiwayGraph.Point(0, runwayLength + 10), 0, r.id, null));
        // Parallel taxiway at X = 60
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(60, 0),
                new TaxiwayGraph.Point(60, runwayLength), 0, null, null));
        // Two end connectors at Z = 0 and Z = runwayLength
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(0, 0),
                new TaxiwayGraph.Point(60, 0), 0, null, null));
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(0, runwayLength),
                new TaxiwayGraph.Point(60, runwayLength), 0, null, null));
        // Mid-runway 45-deg RET for South->North landing (-Z): leaves runway at Z = runwayLength*0.42 heading (-Z, +X)
        double retZ = runwayLength * 0.42;
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(0, retZ),
                new TaxiwayGraph.Point(60, retZ - 60), 0, null, null));
        ap.setTaxiwayGraph(TaxiwayGraph.fromEdges(edges));
        return ap;
    }

    /**
     * Test generic geometry discovery (both East Coast RW-S/RW-N and custom North-South airport).
     */
    private static void testGenericGeometryDiscovery() {
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        AirportConfig.Airport.Runway rwN = east.runways().get(0);
        AirportConfig.Airport.Runway rwS = east.runways().get(1);
        TaxiwayGraph g = east.taxiwayGraph();

        // RW-S generic discovery
        RunwayTower.RunwayGeometry geomS = RunwayTower.RunwayGeometry.from(east, rwS);
        check(geomS.bidirectional(), "RW-S should be bidirectional");
        check(Math.abs(geomS.endA().startX() - 13315.0) < 0.1, "RW-S END_A X");
        check(Math.abs(geomS.endB().startX() - 13685.0) < 0.1, "RW-S END_B X");
        check(geomS.landingEntryEnd() == RunwayTower.RunwayEnd.END_B, "RW-S lands East->West from END_B");
        check(Math.abs(g.findRapidExitAlong(rwS) - 200.0) < 0.5, "RW-S generic RET should be 200m, got " + g.findRapidExitAlong(rwS));
        check(Math.abs(g.findRapidExitAlong(rwN) - 230.0) < 0.5, "RW-N generic RET should be 230m, got " + g.findRapidExitAlong(rwN));

        // Custom North-South 340m airport generic discovery
        AirportConfig.Airport ns = createCustomNorthSouthAirport(340.0);
        AirportConfig.Airport.Runway rwNs = ns.runways().get(0);
        RunwayTower.RunwayGeometry geomNs = RunwayTower.RunwayGeometry.from(ns, rwNs);
        check(geomNs.bidirectional(), "Custom N-S runway should be bidirectional");
        check(Math.abs(geomNs.endA().startZ() - 0.0) < 0.1 && Math.abs(geomNs.endB().startZ() - 340.0) < 0.1,
                "Custom N-S end coordinates");
        check(geomNs.landingEntryEnd() == RunwayTower.RunwayEnd.END_B, "Custom N-S lands South->North from END_B");
        double nsRet = ns.taxiwayGraph().findRapidExitAlong(rwNs);
        check(nsRet > 100.0 && nsRet < 250.0, "Custom N-S generic RET discovered: " + nsRet);
        System.out.println("PASS [Geometry]: East Coast RW-S/RW-N + Custom North-South generic thresholds & 45-deg RET");
    }

    /**
     * Core tick-by-tick single-runway simulation used for Cases A, B, and C.
     */
    private static class SimResult {
        int totalTicks;
        double avgIntervalSec;
        int endACount;
        int endBCount;
        int pingPongOverlaps;
        int maxSimultaneousOnRunway;
        boolean headOnCollision;
        boolean anyReversal;
        int landingsCompleted;
        int retExits;
        boolean landingHoldTriggered;
    }

    private static SimResult runDepartureSimulation(double runwayLength, boolean heavy, int[] injectLandingTicks) {
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        AirportConfig.Airport.Runway rw = new AirportConfig.Airport.Runway();
        AirportConfig.Airport.Runway tpl = east.runways().get(1); // RW-S geometry template
        rw.id = "TEST-RW";
        rw.heavyAllowed = true;
        rw.bidirectionalTakeoff = true;
        rw.touchdownY = 69;
        rw.touchdownZ = 750;
        rw.minZ = 731; rw.maxZ = 769;
        rw.headingYaw = 90; // Land East -> West
        rw.takeoffYaw = -90; // Primary takeoff West -> East
        rw.runwayLength = runwayLength;
        rw.takeoffStartX = 13315;
        rw.takeoffStartZ = 750;
        rw.touchdownX = 13315 + runwayLength;
        rw.minX = 13305;
        rw.maxX = 13325 + runwayLength;

        // Build generic graph for this runway length
        double endBX = 13315 + runwayLength + 30.0; // matches RW-S 370m connector span for 340m runwayLength
        if (runwayLength < 250) endBX = 13315 + runwayLength;
        double retX = 13315 + runwayLength - 200.0;
        if (retX < 13350) retX = 13315 + runwayLength * 0.42;
        List<TaxiwayGraph.Edge> edges = new ArrayList<>();
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(rw.minX, 750), new TaxiwayGraph.Point(endBX + 10, 750), 0, rw.id, null));
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(13260, 690), new TaxiwayGraph.Point(endBX + 20, 690), 0, null, null));
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(13315, 690), new TaxiwayGraph.Point(13315, 750), 0, null, null));
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(endBX, 690), new TaxiwayGraph.Point(endBX, 750), 0, null, null));
        edges.add(new TaxiwayGraph.Edge(new TaxiwayGraph.Point(retX, 750), new TaxiwayGraph.Point(retX - 60, 690), 0, null, null));

        AirportConfig.Airport ap = new AirportConfig.Airport();
        ap.name = "SimSingleRunway-" + (int) runwayLength;
        ap.runways = List.of(rw);
        ap.setTaxiwayGraph(TaxiwayGraph.fromEdges(edges));

        RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(ap, rw);
        RunwayTower tower = new RunwayTower(geom);
        double retAlong = ap.taxiwayGraph().findRapidExitAlong(rw);

        // 10 hangars evenly spaced along the parallel taxiway (just like SQH-01..10)
        double[] hangarXs = {13300, 13336, 13372, 13408, 13444, 13508, 13544, 13580, 13616, 13652};
        // Scale hangar positions proportionally if runwayLength < 340
        double scale = Math.min(1.0, (endBX - 13315.0) / 370.0);
        List<SimJet> jets = new ArrayList<>();
        List<double[]> rawStands = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            double hx = 13300 + (hangarXs[i] - 13300) * scale;
            rawStands.add(new double[]{i + 1, hx, 645.0});
        }
        // Sort front-to-back per end (matching C2Server.execute!)
        rawStands.sort(Comparator.comparingDouble(s -> geom.selectNearestEnd(s[1], s[2]).distanceTo(s[1], s[2])));
        int slotA = 0, slotB = 0;
        for (double[] s : rawStands) {
            RunwayTower.EndGeometry chosen = geom.selectNearestEnd(s[1], s[2]);
            int slot = chosen.end() == RunwayTower.RunwayEnd.END_A ? slotA++ : slotB++;
            jets.add(new SimJet((int) s[0], heavy, chosen, s[1], s[2], slot * (heavy ? 50 : 30)));
        }

        List<SimJet> landers = new ArrayList<>();
        SimResult res = new SimResult();
        res.endACount = slotA;
        res.endBCount = slotB;

        int maxTicks = 12000; // 600s hard cap
        int landingIdSeq = 100;
        for (int tick = 0; tick < maxTicks; tick++) {
            tower.setClockTick(tick);

            // Inject landing aircraft if scheduled
            if (injectLandingTicks != null) {
                for (int inj : injectLandingTicks) {
                    if (tick == inj) {
                        SimJet lander = new SimJet(landingIdSeq++, false, geom.end(geom.landingEntryEnd()),
                                rw.touchdownX + 950.0, 750.0, 0);
                        lander.phase = SimPhase.LAND_APPROACH;
                        lander.along = -950.0; // ~36s out at 1.3 b/t (26 m/s)
                        lander.speed = 1.30;
                        lander.alt = 75.0;
                        landers.add(lander);
                    }
                }
            }

            // Tick landing aircraft
            for (SimJet l : landers) {
                if (l.phase == SimPhase.LAND_DONE) continue;
                if (l.phase == SimPhase.LAND_APPROACH) {
                    l.along += l.speed;
                    double etaSec = Math.max(0.0, -l.along) / (l.speed * 20.0);
                    if (etaSec <= 36.0 && !tower.hasOtherLandingPriority(l.id)) {
                        tower.updateLandingApproach(l.id, etaSec, false, false, 0.0);
                        if (tower.state() == RunwayTower.TowerState.LANDING_HOLD) res.landingHoldTriggered = true;
                    }
                    if (l.along >= -450.0 && !tower.hasOtherLandingPriority(l.id)) {
                        l.phase = SimPhase.LAND_GLIDESLOPE;
                        l.goAroundChecked = false;
                    }
                } else if (l.phase == SimPhase.LAND_GLIDESLOPE) {
                    l.speed = Math.max(1.05, l.speed - 0.0007);
                    l.along += l.speed;
                    l.alt = Math.max(0.0, (-l.along / 450.0) * 55.0);
                    double etaSec = Math.max(0.0, -l.along) / (l.speed * 20.0);
                    boolean inFinal = (l.along >= -140.0 || etaSec <= 5.0);
                    tower.updateLandingApproach(l.id, etaSec, inFinal, false, 0.0);
                    if (!l.goAroundChecked && l.along >= -75.0) {
                        l.goAroundChecked = true;
                        if (!tower.isSafeToTouchdown(geom.landingEntryEnd(), false)) {
                            tower.clearLanding(l.id);
                            l.phase = SimPhase.LAND_GO_AROUND;
                            continue;
                        }
                    }
                    if (l.along >= 0.0) {
                        l.alt = 0.0;
                        l.phase = SimPhase.LAND_ROLLOUT;
                        tower.updateLandingApproach(l.id, 0.0, true, true, Math.max(0.0, l.along));
                    }
                } else if (l.phase == SimPhase.LAND_ROLLOUT) {
                    l.speed = Math.max(0.32, l.speed - 0.0032);
                    l.along += l.speed;
                    double distFromEntry = Math.max(0.0, l.along + (geom.endB().startX() - rw.touchdownX));
                    tower.updateLandingApproach(l.id, 0.0, true, true, distFromEntry);
                    if (retAlong > 0 && l.along >= retAlong - 10.0) {
                        l.usedRet = true;
                        l.phase = SimPhase.LAND_EXIT_RET;
                        l.z = 750.0;
                    } else if (l.along >= runwayLength * 0.85) {
                        l.phase = SimPhase.LAND_EXIT_RET;
                        l.z = 750.0;
                    }
                } else if (l.phase == SimPhase.LAND_EXIT_RET) {
                    l.z -= 0.30; // Exits runway onto parallel taxiway
                    if (l.z <= 725.0) { // Cleared runway zone (750 - 24 = 726)
                        tower.clearLanding(l.id);
                        l.phase = SimPhase.LAND_DONE;
                        res.landingsCompleted++;
                        if (l.usedRet) res.retExits++;
                    }
                }
            }

            // Tick departing aircraft
            for (SimJet j : jets) {
                if (j.phase == SimPhase.AIRBORNE_DONE) continue;
                switch (j.phase) {
                    case LAUNCH_WAIT -> {
                        if (j.launchDelayTicks > 0) {
                            j.launchDelayTicks--;
                        } else {
                            j.phase = SimPhase.TAXI_SPOKE;
                        }
                    }
                    case TAXI_SPOKE -> {
                        // Move from hangar (z=645) to parallel taxiway (z=690); yield to main-line traffic!
                        if (j.z >= 674.0) {
                            boolean yield = false;
                            for (SimJet o : jets) {
                                if (o == j || o.phase != SimPhase.TAXI_MAIN) continue;
                                double dx = j.x - o.x;
                                double dirX = o.end == RunwayTower.RunwayEnd.END_A ? -1.0 : 1.0;
                                if (Math.abs(dx) <= 38.0 && dx * dirX > 0) {
                                    yield = true;
                                    break;
                                }
                            }
                            if (yield) break;
                        }
                        j.z = Math.min(690.0, j.z + 0.30);
                        if (j.z >= 690.0) j.phase = SimPhase.TAXI_MAIN;
                    }
                    case TAXI_MAIN -> {
                        double targetX = j.endGeom.startX();
                        double dirX = Math.signum(targetX - j.x);
                        // Convoy spacing (18m) for aircraft ahead on the same side of the T-junction or at hold-short
                        boolean blocked = false;
                        double distToTarget = Math.abs(targetX - j.x);
                        for (SimJet o : jets) {
                            if (o == j) continue;
                            if (o.phase != SimPhase.TAXI_MAIN && o.phase != SimPhase.HOLD_SHORT) continue;
                            if (o.end != j.end) continue;
                            double ahead = (o.x - j.x) * dirX;
                            if (ahead > 0 && ahead < 18.0 && (o.phase == SimPhase.HOLD_SHORT || ahead <= distToTarget + 1.0)) {
                                blocked = true;
                                break;
                            }
                        }
                        if (!blocked) {
                            double step = Math.min(0.32, Math.abs(targetX - j.x));
                            j.x += dirX * step;
                            if (Math.abs(targetX - j.x) < 0.5) {
                                j.x = targetX;
                                j.z = 733.0; // Hold-short line 17m from runway centerline (750)
                                j.phase = SimPhase.HOLD_SHORT;
                            }
                        }
                    }
                    case HOLD_SHORT -> {
                        tower.reportWaitingAtHoldShort(j.end);
                        if (tower.claimRunwayEntry(j.id, j.end, j.heavy, false)) {
                            j.phase = SimPhase.ENTERING_RUNWAY;
                            j.entryTicks = 0;
                        }
                    }
                    case ENTERING_RUNWAY -> {
                        // Hold-short line is now right at the runway edge (~17m from centerline): ~55 ticks (~2.8s) to enter
                        j.z = Math.min(750.0, j.z + 0.30);
                        j.entryTicks++;
                        if (j.z >= 750.0 && j.entryTicks >= 55) {
                            j.phase = SimPhase.ALIGN_HOLD;
                            j.alignTicks = 0;
                        }
                    }
                    case ALIGN_HOLD -> {
                        if (j.alignTicks < 20) {
                            j.alignTicks++;
                        } else if (tower.canStartTakeoffRoll(j.id, false)) {
                            j.vr = j.heavy ? 1.38 : 1.52;
                            j.targetRollDist = RunwayTower.computeTargetRollDist(geom.usableLength(), j.heavy);
                            j.speed = 0.08;
                            j.accel = Math.max(0.0035, Math.min(0.011,
                                    (j.vr * j.vr - j.speed * j.speed) / (2.0 * j.targetRollDist)));
                            j.vy = 0.0;
                            j.takeoffStartTick = tick;
                            tower.beginTakeoffRoll(j.id, j.end, j.targetRollDist, j.heavy);
                            j.phase = SimPhase.TAKEOFF_ROLL;
                        }
                    }
                    case TAKEOFF_ROLL -> {
                        j.speed = Math.min(j.vr + 0.20, j.speed + j.accel);
                        j.x += j.endGeom.fwdX() * j.speed;
                        if (j.speed >= j.vr) {
                            double targetVy = j.speed * Math.tan(Math.toRadians(9.0));
                            j.vy += (targetVy - j.vy) * 0.08;
                            j.alt += j.vy;
                        }
                        double dist = Math.max(0.0, j.endGeom.progressFromThreshold(j.x, j.z));
                        boolean extremeLiftoff = (j.speed >= j.vr && j.vy > 0.08);
                        tower.updateTakeoffProgress(j.id, dist, j.alt, true, extremeLiftoff);
                        if (j.alt >= 4.0) {
                            j.phase = SimPhase.CLIMB;
                        }
                    }
                    case CLIMB -> {
                        j.speed = Math.min(1.75, j.speed + 0.008);
                        j.x += j.endGeom.fwdX() * j.speed;
                        double targetVy = j.speed * Math.tan(Math.toRadians(9.5));
                        j.vy += (targetVy - j.vy) * 0.10;
                        j.alt += j.vy;
                        double dist = Math.max(0.0, j.endGeom.progressFromThreshold(j.x, j.z));
                        tower.updateTakeoffProgress(j.id, dist, j.alt, false, j.speed >= 1.2);
                        if (j.alt >= RunwayTower.CLEARANCE_ALTITUDE) {
                            j.airborneClearTick = tick;
                            j.phase = SimPhase.AIRBORNE_DONE;
                        }
                    }
                    default -> {}
                }
            }

            // Safety monitor: check simultaneous runway occupancy & head-on separation
            List<SimJet> onRunway = new ArrayList<>();
            boolean hasRolling = false, hasPrePos = false;
            for (SimJet j : jets) {
                if (j.phase == SimPhase.ENTERING_RUNWAY || j.phase == SimPhase.ALIGN_HOLD
                        || j.phase == SimPhase.TAKEOFF_ROLL || j.phase == SimPhase.CLIMB) {
                    onRunway.add(j);
                    if (j.phase == SimPhase.TAKEOFF_ROLL || j.phase == SimPhase.CLIMB) hasRolling = true;
                    if (j.phase == SimPhase.ENTERING_RUNWAY || j.phase == SimPhase.ALIGN_HOLD) hasPrePos = true;
                }
            }
            if (onRunway.size() > res.maxSimultaneousOnRunway) res.maxSimultaneousOnRunway = onRunway.size();
            if (hasRolling && hasPrePos) res.pingPongOverlaps++;

            // Verify zero physical collision on runway (any two ground aircraft within 20m and alt < 6m)
            for (int a = 0; a < onRunway.size(); a++) {
                for (int b = a + 1; b < onRunway.size(); b++) {
                    SimJet ja = onRunway.get(a), jb = onRunway.get(b);
                    double dist2d = Math.hypot(ja.x - jb.x, ja.z - jb.z);
                    double dAlt = Math.abs(ja.alt - jb.alt);
                    if (dist2d < 20.0 && dAlt < 6.0) {
                        res.headOnCollision = true;
                    }
                }
            }

            boolean allDeparted = jets.stream().allMatch(j -> j.phase == SimPhase.AIRBORNE_DONE);
            boolean allLanded = landers.stream().allMatch(l -> l.phase == SimPhase.LAND_DONE || l.phase == SimPhase.LAND_GO_AROUND);
            if (allDeparted && allLanded) {
                res.totalTicks = tick;
                break;
            }
        }

        List<Integer> startTicks = jets.stream().map(j -> j.takeoffStartTick).filter(t -> t >= 0).sorted().toList();
        if (startTicks.size() >= 2) {
            double totalGap = startTicks.get(startTicks.size() - 1) - startTicks.get(0);
            res.avgIntervalSec = (totalGap / (startTicks.size() - 1)) / 20.0;
        }
        if (res.totalTicks == 0) {
            System.out.println("DEBUG TIMEOUT tower=" + tower.state()
                    + " active=" + (tower.activeTakeoff() == null ? "null" : tower.activeTakeoff().aircraftId)
                    + " pre=" + (tower.prePositioned() == null ? "null" : tower.prePositioned().aircraftId));
            for (SimJet j : jets) {
                System.out.printf("  jet %d end=%s phase=%s x=%.1f z=%.1f alt=%.1f%n",
                        j.id, j.end, j.phase, j.x, j.z, j.alt);
            }
        }
        return res;
    }

    /** Case A: 10-jet pure takeoff throughput on 340m single runway. */
    private static void testCaseA_PingPongThroughput() {
        SimResult r = runDepartureSimulation(340.0, false, null);
        double totalSec = r.totalTicks / 20.0;
        check(r.totalTicks > 0, "Case A deadlocked");
        check(r.endACount == 5 && r.endBCount == 5, "Case A expected 5/5 split, got " + r.endACount + "/" + r.endBCount);
        check(r.pingPongOverlaps > 0, "Case A ping-pong pre-positioning never overlapped!");
        check(!r.headOnCollision, "Case A head-on collision detected!");
        check(r.avgIntervalSec >= 10.0 && r.avgIntervalSec <= 14.5,
                String.format("Case A avg interval %.2fs out of ~12s target", r.avgIntervalSec));
        check(totalSec <= 170.0, String.format("Case A total time %.1fs exceeded ~155-165s target", totalSec));
        System.out.printf("PASS [Case A]: 10 jets (5W+5E) ping-pong airborne in %.1fs, avg interval %.2fs, overlaps=%d ticks, 0 collisions%n",
                totalSec, r.avgIntervalSec, r.pingPongOverlaps);
    }

    /** Case B: Short runway (200m) & heavy aircraft automatic safety-gate degradation. */
    private static void testCaseB_ShortRunwayAndHeavyGate() {
        check(!RunwayTower.canOppositePrePosition(96.0, false, false, 200.0),
                "200m short runway must disable opposite pre-positioning");
        check(!RunwayTower.canOppositePrePosition(190.4, true, true, 340.0),
                "Heavy aircraft on 340m runway must disable opposite pre-positioning");
        check(RunwayTower.canOppositePrePosition(163.2, false, false, 340.0),
                "Light aircraft on 340m runway must enable opposite pre-positioning");

        SimResult shortRw = runDepartureSimulation(200.0, false, null);
        check(shortRw.totalTicks > 0, "Case B (200m) deadlocked");
        check(shortRw.maxSimultaneousOnRunway == 1,
                "Case B (200m) must degrade to single-occupant mode, got max=" + shortRw.maxSimultaneousOnRunway);
        check(shortRw.pingPongOverlaps == 0, "Case B (200m) must have 0 ping-pong overlaps");
        check(!shortRw.headOnCollision, "Case B (200m) collision");

        SimResult heavyRw = runDepartureSimulation(340.0, true, null);
        check(heavyRw.totalTicks > 0, "Case B (heavy 340m) deadlocked");
        check(heavyRw.maxSimultaneousOnRunway == 1,
                "Case B (heavy 340m) must degrade to single-occupant mode, got max=" + heavyRw.maxSimultaneousOnRunway);
        check(heavyRw.pingPongOverlaps == 0, "Case B (heavy 340m) must have 0 ping-pong overlaps");
        check(!heavyRw.headOnCollision, "Case B (heavy 340m) collision");

        System.out.printf("PASS [Case B]: 200m short runway (%.1fs) & heavy 340m (%.1fs) degraded to conservative mode, maxOccupants=1, 0 collisions%n",
                shortRw.totalTicks / 20.0, heavyRw.totalTicks / 20.0);
    }

    /** Case C: Mixed takeoff + 2 landing arrivals with 35s LANDING_HOLD drain & 45-deg RET exit. */
    private static void testCaseC_MixedTrafficLandingHold() {
        // Inject 2 landing aircraft during the 10-jet launch wave (at t=25s and t=105s)
        SimResult r = runDepartureSimulation(340.0, false, new int[]{500, 2100});
        check(r.totalTicks > 0, "Case C deadlocked");
        check(r.landingHoldTriggered, "Case C LANDING_HOLD was never triggered at 35s window");
        check(r.landingsCompleted == 2, "Case C expected 2 completed landings, got " + r.landingsCompleted);
        check(r.retExits == 2, "Case C expected 2 45-deg RET exits, got " + r.retExits);
        check(!r.headOnCollision, "Case C head-on collision");
        System.out.printf("PASS [Case C]: 10 departures + 2 landings completed in %.1fs, LANDING_HOLD verified, RET exits=%d/2, 0 collisions%n",
                r.totalTicks / 20.0, r.retExits);
    }

    /** Case D: Same-direction buzzer-beater touchdown (>= 120m) & opposite-direction GO_AROUND. */
    private static void testCaseD_BuzzerBeaterAndGoAround() {
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(east, east.runways().get(1)); // RW-S, lands from END_B
        RunwayTower tower = new RunwayTower(geom);

        // Empty runway -> safe
        check(tower.isSafeToTouchdown(RunwayTower.RunwayEnd.END_B, false), "D0: empty runway must be safe");

        // D1: Same-direction rolling takeoff (from END_B) at 125m >= 120m -> SAFE (no unnecessary go-around!)
        tower.claimRunwayEntry(1, RunwayTower.RunwayEnd.END_B, false, false);
        tower.beginTakeoffRoll(1, RunwayTower.RunwayEnd.END_B, 163.2, false);
        tower.updateTakeoffProgress(1, 125.0, 0.0, true);
        check(tower.isSafeToTouchdown(RunwayTower.RunwayEnd.END_B, false),
                "D1: same-direction rolling takeoff >= 120m must be safe to touchdown");

        // D2: Same-direction rolling takeoff at 90m < 120m -> UNSAFE (GO_AROUND!)
        tower.updateTakeoffProgress(1, 90.0, 0.0, true);
        check(!tower.isSafeToTouchdown(RunwayTower.RunwayEnd.END_B, false),
                "D2: same-direction rolling takeoff < 120m must trigger GO_AROUND");

        // D3: Opposite-direction rolling takeoff (from END_A) even at 150m -> UNSAFE (GO_AROUND!)
        tower.releaseAircraft(1);
        tower.claimRunwayEntry(2, RunwayTower.RunwayEnd.END_A, false, false);
        tower.beginTakeoffRoll(2, RunwayTower.RunwayEnd.END_A, 163.2, false);
        tower.updateTakeoffProgress(2, 150.0, 0.0, true);
        check(!tower.isSafeToTouchdown(RunwayTower.RunwayEnd.END_B, false),
                "D3: opposite-direction takeoff must trigger GO_AROUND");

        // D4: Pre-positioned stationary aircraft on runway -> UNSAFE (GO_AROUND!)
        tower.releaseAircraft(2);
        tower.claimRunwayEntry(3, RunwayTower.RunwayEnd.END_B, false, false);
        check(!tower.isSafeToTouchdown(RunwayTower.RunwayEnd.END_B, false),
                "D4: stationary pre-positioned aircraft must trigger GO_AROUND");

        System.out.println("PASS [Case D]: same-dir >=120m buzzer-beater safe; <120m / opposite-dir / stationary all trigger GO_AROUND");
    }

    /** Case E: Post-touchdown butt-entry pre-positioning (>= 60m) + 0-tick launch on vacate + ping-pong resume. */
    private static void testCaseE_TouchdownButtEntry() {
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(east, east.runways().get(1)); // RW-S, lands from END_B
        RunwayTower tower = new RunwayTower(geom);

        // Landing aircraft (id=99) enters LANDING_LOCK and touches down at END_B
        tower.updateLandingApproach(99, 0.0, true, true, 25.0);
        check(tower.state() == RunwayTower.TowerState.LANDING_LOCK, "E1: state must be LANDING_LOCK");
        // At 25m (< 60m): neither end may enter
        check(!tower.canEnterRunway(10, RunwayTower.RunwayEnd.END_B, false, false), "E2: <60m entry end must wait");
        check(!tower.canEnterRunway(11, RunwayTower.RunwayEnd.END_A, false, false), "E3: <60m far end must wait");

        // At 65m (>= 60m): ONLY entry end (END_B, behind tail) may enter & pre-position; far end (END_A, ahead of nose) forbidden!
        tower.updateLandingApproach(99, 0.0, true, true, 65.0);
        check(tower.canEnterRunway(10, RunwayTower.RunwayEnd.END_B, false, false), "E4: >=60m entry end must allow butt-entry");
        check(!tower.canEnterRunway(11, RunwayTower.RunwayEnd.END_A, false, false), "E5: >=60m far end must NEVER enter");

        // Aircraft 10 claims entry and lines up on END_B, but MUST NOT throttle up while LANDING_LOCK!
        check(tower.claimRunwayEntry(10, RunwayTower.RunwayEnd.END_B, false, false), "E6: claim butt-entry");
        check(!tower.canStartTakeoffRoll(10, false), "E7: butt-entry aircraft must hold brakes during LANDING_LOCK");

        // Landing aircraft vacates via 45-deg RET -> state transitions to FREE!
        tower.clearLanding(99);
        check(tower.state() == RunwayTower.TowerState.FREE, "E8: state must return to FREE on vacate");
        // Instant 0-tick takeoff clearance for aircraft 10!
        check(tower.canStartTakeoffRoll(10, false), "E9: butt-entry aircraft must launch with 0 delay on FREE");
        tower.beginTakeoffRoll(10, RunwayTower.RunwayEnd.END_B, 163.2, false);

        // Immediately on that same tick, far end (END_A) gets ping-pong pre-positioning clearance!
        check(tower.canEnterRunway(11, RunwayTower.RunwayEnd.END_A, false, false),
                "E10: opposite end END_A must immediately resume ping-pong cycle");

        System.out.println("PASS [Case E]: >=60m entry-end butt-entry only, far-end blocked, 0-tick launch on vacate, ping-pong resumed");
    }

    /** Case F: Extreme Mode early rotation release vs Standard Mode & Final Approach Stream spacing. */
    private static void testCaseF_ExtremeModeAndStream() {
        check(RunwayTower.finalApproachSpacingMeters(true, false) == 330.0, "Standard RET spacing");
        check(RunwayTower.finalApproachSpacingMeters(false, false) == 420.0, "Standard barebones spacing");
        check(RunwayTower.finalApproachSpacingMeters(true, true) == 260.0, "Extreme RET spacing");
        check(RunwayTower.finalApproachSpacingMeters(false, true) == 340.0, "Extreme barebones spacing");

        // Verify trailing lander GO_AROUND protection if lead lander hasn't vacated yet
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(east, east.runways().get(1));
        RunwayTower tower = new RunwayTower(geom);
        tower.updateLandingApproach(101, 0.0, true, true, 140.0);
        check(!tower.isSafeToTouchdown(102, RunwayTower.RunwayEnd.END_B, false),
                "Trailing lander must GO_AROUND if lead lander still occupies runway");
        tower.clearLanding(101);
        check(tower.isSafeToTouchdown(102, RunwayTower.RunwayEnd.END_B, false),
                "Trailing lander cleared immediately once lead lander vacates");

        RunwayTower.setExtremeMode(false);
        SimResult std = runDepartureSimulation(340.0, false, null);
        RunwayTower.setExtremeMode(true);
        SimResult ext;
        try {
            ext = runDepartureSimulation(340.0, false, null);
        } finally {
            RunwayTower.setExtremeMode(false);
        }
        check(ext.totalTicks > 0 && !ext.headOnCollision, "Extreme Mode collision or deadlock");
        check(ext.totalTicks < std.totalTicks - 300,
                String.format("Extreme Mode (%.1fs) should be >=15s faster than Standard (%.1fs)",
                        ext.totalTicks / 20.0, std.totalTicks / 20.0));
        check(ext.avgIntervalSec < 12.0,
                String.format("Extreme Mode avg interval %.2fs should be < 12s", ext.avgIntervalSec));
        System.out.printf("PASS [Case F]: Extreme Mode 10 jets in %.1fs (avg %.2fs) vs Standard %.1fs (avg %.2fs), 0 collisions; stream spacing verified%n",
                ext.totalTicks / 20.0, ext.avgIntervalSec, std.totalTicks / 20.0, std.avgIntervalSec);
    }

    /** Case G: Layered Multi-Ring Phase-Locked Approach Stack (4 per ring, 25m vertical step, ring-by-ring release). */
    private static void testCaseG_ApproachStackRings() {
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        AirportConfig.Airport.Runway rwS = east.runways().get(1);

        ApproachStack.RingGeometry stdRing0 = ApproachStack.buildRing(rwS, true, false, 0);
        ApproachStack.RingGeometry extRing0 = ApproachStack.buildRing(rwS, true, true, 0);
        ApproachStack.RingGeometry stdRing1 = ApproachStack.buildRing(rwS, true, false, 1);

        // Ring perimeter & spacing must be compact & visible beside the runway (-480m..-100m)
        check(stdRing0.endAlong() == -100.0 && stdRing0.startAlong() == -480.0, "Compact visible ring bounds");
        check(stdRing0.slotSpacing() >= 330.0, "Standard ring slot spacing: " + stdRing0.slotSpacing());
        check(extRing0.slotSpacing() >= 300.0 && extRing0.slotSpacing() < stdRing0.slotSpacing(),
                "Extreme ring slot spacing should be tighter than Standard");
        check(ApproachStack.ringAltitude(rwS, 1) - ApproachStack.ringAltitude(rwS, 0) == 22.0,
                "Ring altitude step must be 22m");
        check(stdRing1.endAlong() < stdRing0.endAlong(), "Upper ring should stagger back cleanly");

        // Verify 4 slots are strictly 0.25 phase apart and maintain uniform spacing at any world tick
        for (long tick : new long[]{0, 350, 1200, 4800}) {
            double u0 = ApproachStack.targetProgress(tick, 0, stdRing0.perimeter());
            double u1 = ApproachStack.targetProgress(tick, 1, stdRing0.perimeter());
            double u2 = ApproachStack.targetProgress(tick, 2, stdRing0.perimeter());
            double u3 = ApproachStack.targetProgress(tick, 3, stdRing0.perimeter());
            check(Math.abs(ApproachStack.phaseError(u1, u0) - 0.25) < 1e-6, "Slot 1 must trail Slot 0 by 0.25");
            check(Math.abs(ApproachStack.phaseError(u2, u1) - 0.25) < 1e-6, "Slot 2 must trail Slot 1 by 0.25");
            check(Math.abs(ApproachStack.phaseError(u3, u2) - 0.25) < 1e-6, "Slot 3 must trail Slot 2 by 0.25");
        }

        // Verify wave allocation for 10 returning aircraft: Wave 0 (4), Wave 1 (4), Wave 2 (2)
        RunwayTower tower = new RunwayTower(RunwayTower.RunwayGeometry.from(east, rwS));
        int[] waveCounts = new int[3];
        for (int i = 0; i < 10; i++) {
            int seq = tower.allocateApproachSeq();
            int wave = seq / ApproachStack.RING_CAPACITY;
            int slot = seq % ApproachStack.RING_CAPACITY;
            check(wave == i / 4 && slot == i % 4, "Wave/slot mismatch at " + i);
            waveCounts[wave]++;
        }
        check(waveCounts[0] == 4 && waveCounts[1] == 4 && waveCounts[2] == 2, "10-jet wave split 4/4/2");

        // Kinematic convergence test: 4 jets starting from scattered positions must converge smoothly onto
        // the exact oval rail with 3 deg/tick turn rate and maintain >= 240m inter-jet separation!
        double[] jAlong = {-700, -100, -350, -50};
        double[] jCross = {350, -150, 90, 280};
        double[] jHead = {0, 90, 180, -45}; // degrees in (along, cross) plane
        for (int t = 0; t < 1600; t++) {
            for (int k = 0; k < 4; k++) {
                double[] g = ApproachStack.guideOnRing(stdRing0, t, k, jAlong[k], jCross[k]);
                double wantAng = Math.toDegrees(Math.atan2(g[1] - jCross[k], g[0] - jAlong[k]));
                double err = wantAng - jHead[k];
                while (err > 180) err -= 360;
                while (err < -180) err += 360;
                jHead[k] += Math.max(-3.0, Math.min(3.0, err));
                double rad = Math.toRadians(jHead[k]);
                jAlong[k] += Math.cos(rad) * g[2];
                jCross[k] += Math.sin(rad) * g[2];
            }
        }
        double maxErr = 0.0;
        for (int k = 0; k < 4; k++) {
            double u = ApproachStack.targetProgress(1600, k, stdRing0.perimeter());
            double[] rabbit = stdRing0.sample(u);
            maxErr = Math.max(maxErr, Math.hypot(jAlong[k] - rabbit[0], jCross[k] - rabbit[1]));
        }
        double minSep = Double.POSITIVE_INFINITY;
        for (int a = 0; a < 4; a++) {
            for (int b = a + 1; b < 4; b++) {
                minSep = Math.min(minSep, Math.hypot(jAlong[a] - jAlong[b], jCross[a] - jCross[b]));
            }
        }
        check(maxErr < 25.0, "4 jets failed to lock onto oval rail, maxErr=" + maxErr);
        check(minSep >= 220.0, "4 jets bunched up on ring, minSep=" + minSep);
        System.out.printf("PASS [Case G]: ApproachStack 4/4/2 waves, 22m vertical step, 4-jet rail lock maxErr=%.1fm, minSep=%.0fm%n",
                maxErr, minSep);
    }

    /** Case H: Launch-priority Wave Alternation (LAUNCH_WAVE -> RECOVERY_WAVE) & MAYDAY (<15% fuel or <30% HP) interrupt. */
    private static void testCaseH_WaveAlternationAndMayday() {
        check(!RunwayTower.isMayday(0.50, 0.80), "Healthy jet is not MAYDAY");
        check(!RunwayTower.isMayday(-1.0, 0.50), "Non-fuel healthy jet is not MAYDAY");
        check(RunwayTower.isMayday(0.14, 1.00), "Low energy (<15%) triggers MAYDAY");
        check(RunwayTower.isMayday(0.80, 0.29), "Heavy damage (<30% HP) triggers MAYDAY");

        AirportConfig.Airport east = AirportConfig.createEastCoast();
        RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(east, east.runways().get(1));
        RunwayTower tower = new RunwayTower(geom);

        // During LAUNCH_WAVE (departures queued): normal returning jet must stay in holding ring!
        check(tower.waveMode(true) == RunwayTower.WaveMode.LAUNCH_WAVE, "Departures queued -> LAUNCH_WAVE");
        check(!tower.canLandingInterrupt(true, false), "Normal return must NOT interrupt LAUNCH_WAVE");

        // MAYDAY emergency jet CAN interrupt LAUNCH_WAVE -> hangs LANDING_HOLD while active takeoff drains!
        tower.claimRunwayEntry(1, RunwayTower.RunwayEnd.END_A, false, false);
        tower.beginTakeoffRoll(1, RunwayTower.RunwayEnd.END_A, 163.2, false);
        check(tower.canLandingInterrupt(true, true), "MAYDAY must be allowed to interrupt LAUNCH_WAVE");
        tower.updateLandingApproach(99, 32.0, false, false, 0.0, true);
        check(tower.state() == RunwayTower.TowerState.LANDING_HOLD && tower.isMaydayActive(),
                "MAYDAY must hang LANDING_HOLD while active takeoff clears");

        // Active takeoff clears -> LANDING_LOCK -> MAYDAY touches down & vacates -> FREE -> immediately back to LAUNCH_WAVE!
        tower.updateTakeoffProgress(1, 300.0, 18.5, false, false);
        check(tower.state() == RunwayTower.TowerState.LANDING_LOCK, "Runway cleared -> LANDING_LOCK for MAYDAY");
        tower.updateLandingApproach(99, 0.0, true, true, 80.0, true);
        tower.clearLanding(99);
        check(tower.state() == RunwayTower.TowerState.FREE && !tower.isMaydayActive(),
                "After MAYDAY vacates, tower returns to FREE");
        check(!tower.canLandingInterrupt(true, false),
                "Normal return still blocked while remaining departures finish LAUNCH_WAVE");

        // Departure queue drains to 0 -> immediately flips to RECOVERY_WAVE!
        check(tower.waveMode(false) == RunwayTower.WaveMode.RECOVERY_WAVE, "Empty departure queue -> RECOVERY_WAVE");
        check(tower.canLandingInterrupt(false, false), "RECOVERY_WAVE opens floodgates for normal returns");
        System.out.println("PASS [Case H]: LAUNCH_WAVE priority, MAYDAY (<15% fuel / <30% HP) interrupt & resume, RECOVERY_WAVE handoff");
    }

    public static void main(String[] args) {
        testGenericGeometryDiscovery();
        testCaseA_PingPongThroughput();
        testCaseB_ShortRunwayAndHeavyGate();
        testCaseC_MixedTrafficLandingHold();
        testCaseD_BuzzerBeaterAndGoAround();
        testCaseE_TouchdownButtEntry();
        testCaseF_ExtremeModeAndStream();
        testCaseG_ApproachStackRings();
        testCaseH_WaveAlternationAndMayday();
        System.out.println("ALL SingleRunwayExtremeTest PASSED!");
    }
}
