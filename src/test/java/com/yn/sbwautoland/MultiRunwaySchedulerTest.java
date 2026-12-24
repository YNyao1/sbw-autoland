package com.yn.sbwautoland;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Comprehensive verification suite for 交接17 Unified Multi-Runway Scheduling,
 * covering all 5 common airport presets, the 1 EXTREME ("地狱级") preset,
 * the East Coast 39-stand base, and both civil/edge-case patches (runway crossing guard,
 * close-runway approach stack vertical staggering, and island/disconnected stand detection).
 */
public class MultiRunwaySchedulerTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static List<MultiRunwayScheduler.DepartureRequest> requestsFromStands(List<TestFieldBuilder.StandSpec> specs) {
        List<MultiRunwayScheduler.DepartureRequest> list = new ArrayList<>(specs.size());
        for (int i = 0; i < specs.size(); i++) {
            TestFieldBuilder.StandSpec s = specs.get(i);
            AirportConfig.Airport.Hangar h = s.hangar();
            boolean heavy = s.role() == TestFieldBuilder.StandRole.HEAVY || "heavy".equals(h.size);
            list.add(new MultiRunwayScheduler.DepartureRequest(i, h.id, h.parkX, h.parkZ, heavy, h));
        }
        return list;
    }

    private static List<MultiRunwayScheduler.DepartureRequest> requestsFromHangars(List<AirportConfig.Airport.Hangar> hangars) {
        List<MultiRunwayScheduler.DepartureRequest> list = new ArrayList<>(hangars.size());
        for (int i = 0; i < hangars.size(); i++) {
            AirportConfig.Airport.Hangar h = hangars.get(i);
            boolean heavy = "heavy".equals(h.size);
            list.add(new MultiRunwayScheduler.DepartureRequest(i, h.id, h.parkX, h.parkZ, heavy, h));
        }
        return list;
    }

    // -------------------------------------------------------------------------
    // Test 1: Preset 1 (DUAL) - 1..3 near, 4..5 split, 10x balanced + far-first, heavy reservation
    // -------------------------------------------------------------------------
    private static void testDualPreset() {
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.DUAL, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();
        check(ap.topology().runwaySeparationSeconds("RW-N", "RW-S") == 0.0,
                "Independent parallel runways require no pair separation");
        check(ap.topology().runwaySeparationSeconds("RW-N", "RW-N") == 0.0,
                "Same-runway separation is managed by the tower");
        List<TestFieldBuilder.StandSpec> southStands = spec.stands().stream()
                .filter(s -> s.hangar().id.startsWith("S-")).toList();
        check(southStands.size() == 10, "DUAL should have 10 south stands");

        // 1..3 South jets: all must use near runway RW-S (no pointless detour to RW-N)
        for (int k = 1; k <= 3; k++) {
            MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                    ap, requestsFromStands(southStands.subList(0, k)), Map.of(), Map.of(), false);
            check(plan.unroutable().isEmpty(), "DUAL " + k + " jets must all be routable");
            long onS = plan.assignments().stream().filter(a -> "RW-S".equals(a.runway().id)).count();
            check(onS == k, "DUAL " + k + " south jets should all use RW-S, got RW-S=" + onS);
        }

        // 5 South jets: must automatically spill at least 1 jet to RW-N (4:1 or 3:2)
        MultiRunwayScheduler.WavePlan plan5 = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(southStands.subList(0, 5)), Map.of(), Map.of(), false);
        long onS5 = plan5.assignments().stream().filter(a -> "RW-S".equals(a.runway().id)).count();
        long onN5 = plan5.assignments().stream().filter(a -> "RW-N".equals(a.runway().id)).count();
        check(onS5 >= 3 && onN5 >= 1 && onS5 + onN5 == 5,
                "DUAL 5 south jets should split (e.g. 4:1 / 3:2), got S=" + onS5 + " N=" + onN5);

        // 10 South jets: balanced split in BOTH Standard and Extreme modes
        for (boolean extreme : new boolean[]{false, true}) {
            MultiRunwayScheduler.WavePlan plan10 = MultiRunwayScheduler.planDepartureWave(
                    ap, requestsFromStands(southStands), Map.of(), Map.of(), extreme);
            long onS10 = plan10.assignments().stream().filter(a -> "RW-S".equals(a.runway().id)).count();
            long onN10 = plan10.assignments().stream().filter(a -> "RW-N".equals(a.runway().id)).count();
            check(onS10 >= 5 && onS10 <= 7 && onN10 >= 3 && onN10 <= 5,
                    "DUAL 10 south jets (" + (extreme ? "extreme" : "std") + ") expected ~6:4 split, got S=" + onS10 + " N=" + onN10);
            // Same-zone far-end-first: S-01 or S-10 (outermost closest to trunk) must be among RW-N assignees!
            check(plan10.assignments().stream().filter(a -> "RW-S".equals(a.runway().id))
                    .map(MultiRunwayScheduler.DepartureAssignment::end).distinct().count() == 2,
                    "DUAL south runway must use both Ping-Pong ends");
            boolean outerTakesFar = plan10.assignments().stream()
                    .anyMatch(a -> "RW-N".equals(a.runway().id)
                            && ("S-01".equals(a.request().standId()) || "S-10".equals(a.request().standId())));
            check(outerTakesFar, "DUAL 10 jets far-end-first should assign outer edge stand to RW-N");
        }

        // Mixed wave: 3 Heavies + 10 South Lights -> all 3 heavies claim RW-N, lights bias toward RW-S
        List<TestFieldBuilder.StandSpec> mixed = new ArrayList<>();
        mixed.addAll(southStands);
        spec.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY).forEach(mixed::add);
        MultiRunwayScheduler.WavePlan mixedPlan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(mixed), Map.of(), Map.of(), false);
        long heavyOnN = mixedPlan.assignments().stream()
                .filter(a -> a.request().heavy() && "RW-N".equals(a.runway().id)).count();
        check(heavyOnN == 3, "DUAL all 3 heavy jets must be assigned to RW-N, got " + heavyOnN);
        long lightOnS = mixedPlan.assignments().stream()
                .filter(a -> !a.request().heavy() && "RW-S".equals(a.runway().id)).count();
        check(lightOnS >= 6, "DUAL lights should bias to RW-S when heavies occupy RW-N, got " + lightOnS);

        // Opportunistic shortcut diversion on DUAL: a jet near RW-S (X=40, Z=70) still assigned to far RW-N
        // immediately shortcuts to RW-S when RW-S is completely empty and >= 18s faster!
        Map<String, MultiRunwayScheduler.RunwayLedger> shortcutLedgers = Map.of(
                "RW-N", new MultiRunwayScheduler.RunwayLedger("RW-N", 0.0, null, false, 0),
                "RW-S", new MultiRunwayScheduler.RunwayLedger("RW-S", 0.0, null, false, 0)
        );
        MultiRunwayScheduler.JunctionRedirect shortcut = MultiRunwayScheduler.reevaluateAtJunction(
                ap, 40.5, 70.5, false, "RW-N", RunwayTower.RunwayEnd.END_A, shortcutLedgers, false);
        check(shortcut != null && "RW-S".equals(shortcut.runway().id),
                "DUAL jet at South taxiway should shortcut to empty RW-S instead of crawling 240m to RW-N");

        System.out.println("PASS [Test 1 - DUAL]: 1..3 near, 5 split (" + onS5 + ":" + onN5
                + "), 10 balanced + far-first, heavy reservation & shortcut divert verified");
    }

    // -------------------------------------------------------------------------
    // Test 2: Preset 2 (TRIPLE) - 3-runway (2 E-W + 1 N-S) star distribution
    // -------------------------------------------------------------------------
    private static void testTriplePreset() {
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.TRIPLE, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();
        MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(spec.stands()), Map.of(), Map.of(), false);
        check(plan.unroutable().isEmpty(), "TRIPLE all 15 stands must be routable");
        // Live 2D repro: MID-N2 is 16.6m behind NE-02 at the eastern RW-N threshold.
        var follower = new TaxiwayGraph.Point(500.49956, -134.97230);
        var threshold = new TaxiwayGraph.Point(500.5, -139.5);
        var crossing = new TaxiwayGraph.Point(500.49918, -151.55723);
        check(AirportTopology.GroundTraffic.blocksRunwayEntry(follower, threshold, 0, -1, crossing),
                "MID-N2 must never reserve RW-N while NE-02 blocks its threshold");
        check(!AirportTopology.GroundTraffic.blocksRunwayEntry(follower, threshold, 0, -1,
                new TaxiwayGraph.Point(500.5, -180)), "RW-N entry reopens after NE-02 clears radar");
        Map<String, Integer> counts = new HashMap<>();
        for (MultiRunwayScheduler.DepartureAssignment a : plan.assignments()) {
            counts.merge(a.runway().id, 1, Integer::sum);
            if (a.request().heavy()) {
                check("RW-N".equals(a.runway().id), "TRIPLE heavy jet must use RW-N, got " + a.runway().id);
            }
        }
        check(counts.size() == 3, "TRIPLE full wave must utilize all 3 runways, got " + counts);
        check(counts.getOrDefault("RW-E", 0) >= 3, "TRIPLE N-S runway RW-E must get >=3 jets, got " + counts);
        System.out.println("PASS [Test 2 - TRIPLE]: 15 jets distributed across 3 runways (E-W + N-S): " + counts);
    }

    // -------------------------------------------------------------------------
    // Test 3: Preset 3 (CROSS) - Crossing conflict mutex + Civilian Pier Corridor Tokens
    // -------------------------------------------------------------------------
    private static void testCrossPreset() {
        RunwayTower.clearAll();
        MultiRunwayScheduler.CorridorTokenManager.clearAll();
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CROSS, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();
        AirportTopology topo = ap.topology();

        // 1. Crossing conflict group detection
        check(topo.runwaySeparationSeconds("RW-EW", "RW-NS") == 10.0
                && topo.runwaySeparationSeconds("RW-NS", "RW-EW") == 10.0, "Crossing pair requires 10s separation");
        check(topo.isRunwayPairConflicting("RW-EW", "RW-NS"),
                "CROSS RW-EW and RW-NS must share conflictGroupId");

        // 2. Tower mutual exclusion across crossing runways
        AirportConfig.Airport.Runway rwEW = ap.runways().get(0);
        AirportConfig.Airport.Runway rwNS = ap.runways().get(1);
        RunwayTower tEW = RunwayTower.get("cross-sim", ap, rwEW);
        RunwayTower tNS = RunwayTower.get("cross-sim", ap, rwNS);
        check(tEW.claimRunwayEntry(101, RunwayTower.RunwayEnd.END_A, false, false), "EW entry should succeed");
        tEW.beginTakeoffRoll(101, RunwayTower.RunwayEnd.END_A, 150.0, false);
        check(!tNS.canEnterRunway(202, RunwayTower.RunwayEnd.END_A, false, false),
                "CROSS NS must be blocked from entering while EW is rolling!");
        check(!tNS.isSafeToTouchdown(303, tNS.geometry().landingEntryEnd(), false),
                "CROSS NS must trigger GO_AROUND while EW is rolling!");
        tEW.releaseAircraft(101);
        check(tNS.canEnterRunway(202, RunwayTower.RunwayEnd.END_A, false, false),
                "CROSS NS should open immediately after EW clears!");

        // 3. Narrow civilian pier corridor detection & token lock
        check(topo.corridors().size() >= 2, "CROSS must auto-detect >=2 narrow piers, got " + topo.corridors().size());
        AirportTopology.Corridor pierA = topo.corridorForStand("PA-N1");
        AirportTopology.Corridor pierB = topo.corridorForStand("PB-N1");
        check(pierA != null && pierB != null && !pierA.id().equals(pierB.id()),
                "CROSS PA and PB must be detected as distinct corridors");
        check(MultiRunwayScheduler.CorridorTokenManager.tryAcquire("cross-sim", ap, pierA.id(), 1,
                MultiRunwayScheduler.CorridorDirection.OUTBOUND), "Outbound jet 1 acquires pierA");
        check(MultiRunwayScheduler.CorridorTokenManager.tryAcquire("cross-sim", ap, pierA.id(), 2,
                MultiRunwayScheduler.CorridorDirection.OUTBOUND), "Outbound jet 2 shares pierA");
        check(!MultiRunwayScheduler.CorridorTokenManager.tryAcquire("cross-sim", ap, pierA.id(), 99,
                MultiRunwayScheduler.CorridorDirection.INBOUND), "Inbound jet must be blocked while pierA is OUTBOUND!");
        MultiRunwayScheduler.CorridorTokenManager.release("cross-sim", ap, pierA.id(), 1);
        MultiRunwayScheduler.CorridorTokenManager.release("cross-sim", ap, pierA.id(), 2);
        check(MultiRunwayScheduler.CorridorTokenManager.tryAcquire("cross-sim", ap, pierA.id(), 99,
                MultiRunwayScheduler.CorridorDirection.INBOUND), "Inbound jet allowed once pierA empties!");

        // 4. Wave dispatch orders pier stands outermost-first
        MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(spec.stands()), Map.of(), Map.of(), false);
        check(plan.unroutable().isEmpty(), "CROSS all 12 pier stands must be routable");
        Map<String, Integer> delayByStand = new HashMap<>();
        for (MultiRunwayScheduler.DepartureAssignment a : plan.assignments()) {
            delayByStand.put(a.request().standId(), a.launchDelayTicks());
        }
        // In Pier A, PA-N1 is closest to mouth (ewStart+35), PA-N3 is deepest (ewStart+111)
        check(delayByStand.get("PA-N1") < delayByStand.get("PA-N3"),
                "CROSS Pier A outermost PA-N1 must launch before deepest PA-N3");

        RunwayTower.clearAll();
        MultiRunwayScheduler.CorridorTokenManager.clearAll();
        System.out.println("PASS [Test 3 - CROSS]: crossing mutex, 2 civilian piers & corridor token verified");
    }

    // -------------------------------------------------------------------------
    // Test 4: Preset 4 (VEE) - V-converging (<30m) conflict group + blind-end backtrack lock
    // -------------------------------------------------------------------------
    private static void testVeePreset() {
        RunwayTower.clearAll();
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.VEE, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();
        AirportTopology topo = ap.topology();

        check(topo.runwaySeparationSeconds("RW-W", "RW-S") == 10.0, "V pair requires 10s separation");
        check(topo.isRunwayPairConflicting("RW-W", "RW-S"),
                "VEE RW-W and RW-S (<30m threshold gap) must share conflictGroupId");
        check(!topo.isRunwayPairConflicting("RW-W", "RW-BLIND"),
                "VEE RW-BLIND must be independent of V-pair");
        check(topo.isBacktrackOnly("RW-BLIND"), "VEE RW-BLIND must be detected as backtrackOnly");
        check(!topo.isBacktrackOnly("RW-W"), "VEE RW-W has parallel taxiway");

        AirportConfig.Airport.Runway rwBlind = ap.runways().get(2);
        RunwayTower tBlind = RunwayTower.get("vee-sim", ap, rwBlind);
        check(tBlind.isBacktrackOnly(), "RW-BLIND tower must be backtrackOnly");
        check(tBlind.claimRunwayEntry(1, RunwayTower.RunwayEnd.END_A, false, false), "First jet enters RW-BLIND");
        check(!tBlind.canEnterRunway(2, RunwayTower.RunwayEnd.END_B, false, false),
                "Backtrack-only RW-BLIND must reject any 2nd aircraft");

        RunwayTower.clearAll();
        System.out.println("PASS [Test 4 - VEE]: V-converging (<30m) mutex & blind-end backtrack lock verified");
    }

    // -------------------------------------------------------------------------
    // Test 5: Preset 5 (SCISSORS) + East Coast 39-stand Base
    // -------------------------------------------------------------------------
    private static void testScissorsAndEastCoast() {
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.SCISSORS, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();

        // 1. Return outer loop preference: inbound route from RW-N to South SQH-01 diverts onto West outer return loop (X = -70)
        // when the West trunk X=0 is busy with outbound traffic!
        TaxiwayGraph g = ap.taxiwayGraph();
        AirportConfig.Airport.Hangar sqh01 = spec.stands().stream()
                .filter(s -> "SQH-01".equals(s.hangar().id)).findFirst().orElseThrow().hangar();
        AirportConfig.Airport.Runway rwN = ap.runways().get(0);
        TaxiwayGraph.Point rwNExit = new TaxiwayGraph.Point(rwN.takeoffStartX, rwN.takeoffStartZ);
        TaxiwayGraph.Point sqh01Entry = new TaxiwayGraph.Point(sqh01.entryX(), sqh01.entryZ);
        List<TaxiwayGraph.Point> direct = g.route(rwNExit, sqh01Entry, rwN.id, Set.of(), Set.of(), 0, 0, false);
        Set<TaxiwayGraph.Edge> trunkBusy = new java.util.HashSet<>();
        for (int i = 1; i < direct.size(); i++) {
            TaxiwayGraph.Edge e = g.edgeBetween(direct.get(i - 1), direct.get(i));
            if (e != null && e.runway() == null) trunkBusy.add(e);
        }
        List<TaxiwayGraph.Point> outerReturn = g.route(rwNExit, sqh01Entry, rwN.id, trunkBusy, Set.of(), 0, 0, false);
        boolean usedOuterLoop = outerReturn.stream().anyMatch(p -> p.x() < -50.0);
        check(usedOuterLoop, "SCISSORS return route should divert onto West outer return loop when trunk is busy");

        // 2. Simultaneous West + South wave: +60s opposite-flow penalty prevents scissors deadlock on West trunk
        List<TestFieldBuilder.StandSpec> westAndSouth = spec.stands().stream()
                .filter(s -> s.hangar().id.startsWith("HAS-W") || s.hangar().id.startsWith("SQH-")).toList();
        MultiRunwayScheduler.WavePlan scissorsPlan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(westAndSouth), Map.of(), Map.of(), false);
        check(scissorsPlan.unroutable().isEmpty(), "SCISSORS West+South all routable");

        // 3. Real East Coast 39-stand base: all 39 stands routable, 7 heavies on RW-N, lights balanced
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        MultiRunwayScheduler.WavePlan eastPlan = MultiRunwayScheduler.planDepartureWave(
                east, requestsFromHangars(east.hangars), Map.of(), Map.of(), false);
        check(eastPlan.unroutable().isEmpty() && eastPlan.assignments().size() == 39,
                "East Coast all 39 stands must be routable, got " + eastPlan.assignments().size());
        long eastHeaviesOnN = eastPlan.assignments().stream()
                .filter(a -> a.request().heavy() && "RW-N".equals(a.runway().id)).count();
        check(eastHeaviesOnN == 7, "East Coast all 7 heavy jets H-01..07 must use RW-N");

        System.out.println("PASS [Test 5 - SCISSORS & East Coast 39]: outer return loop, scissors penalty & 39-stand wave verified");
    }

    // -------------------------------------------------------------------------
    // Test 6: Preset 6 (EXTREME / 地狱级) - 4-tier lengths, dead-end inversion, MAYDAY preemption
    // -------------------------------------------------------------------------
    private static void testExtremeHellPreset() {
        RunwayTower.clearAll();
        TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.EXTREME, 0, -60, 0);
        AirportConfig.Airport ap = spec.airport();
        AirportTopology topo = ap.topology();

        // 1. 4-tier runway length classification & clamping
        check(RunwayTower.classifyLengthTier(130.0, false) == RunwayTower.RunwayLengthTier.BANNED,
                "130m must be Tier-1 BANNED for light");
        check(RunwayTower.classifyLengthTier(185.0, false) == RunwayTower.RunwayLengthTier.SHORT_CONSERVATIVE,
                "185m must be Tier-2 SHORT_CONSERVATIVE for light");
        check(RunwayTower.classifyLengthTier(185.0, true) == RunwayTower.RunwayLengthTier.BANNED,
                "185m must be Tier-1 BANNED for heavy");
        check(RunwayTower.classifyLengthTier(340.0, false) == RunwayTower.RunwayLengthTier.STANDARD_PINGPONG,
                "340m must be Tier-3 STANDARD_PINGPONG for light");
        check(RunwayTower.classifyLengthTier(620.0, false) == RunwayTower.RunwayLengthTier.SUPER_LONG,
                "620m must be Tier-4 SUPER_LONG");
        check(Math.abs(RunwayTower.computeTargetRollDist(620.0, false) - 150.0) < 1e-6,
                "620m light roll must clamp to 150m comfortRoll");
        check(Math.abs(RunwayTower.computeTargetRollDist(800.0, false) - 150.0) < 1e-6,
                "800m light roll must clamp to 150m comfortRoll");
        check(Math.abs(RunwayTower.computeTargetRollDist(620.0, true) - 230.0) < 1e-6,
                "620m heavy roll must clamp to 230m comfortRoll");

        // 2. Short runway uniform landing braking: 185m runway must stop well before end (0% overrun!)
        double vTouch = 1.35; // blocks/tick (27 m/s)
        double vTaxi = 0.32;
        double decel185 = RunwayTower.computeLandingBrakeDecel(vTouch, vTaxi, 165.0);
        double stopDist = (vTouch * vTouch - vTaxi * vTaxi) / (2.0 * decel185);
        check(stopDist < 155.0, "185m short runway braking must stop within remaining length, got " + stopDist);

        // 3. Crossing pair mutex & blind-end short runway backtrack detection
        check(topo.isRunwayPairConflicting("RW-X-EW", "RW-X-NS"),
                "EXTREME RW-X-EW and RW-X-NS must share conflictGroupId");
        check(topo.isBacktrackOnly("RW-SHORT-185"), "EXTREME RW-SHORT-185 must be backtrackOnly");

        // 4. Full 12-jet wave: ZERO jets assigned to RW-BAN-130, 2 Heavies on RW-SUPER-620,
        //    AND dead-end corridor launches outer TRAP-N3/S3 BEFORE deep DEEP-H1/H2!
        MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromStands(spec.stands()), Map.of(), Map.of(), false);
        check(plan.unroutable().isEmpty() && plan.assignments().size() == 12,
                "EXTREME all 12 stands must be routable");

        Map<String, MultiRunwayScheduler.DepartureAssignment> byStand = new HashMap<>();
        for (MultiRunwayScheduler.DepartureAssignment a : plan.assignments()) {
            check(!"RW-BAN-130".equals(a.runway().id),
                    "EXTREME Tier-1 BANNED RW-BAN-130 must NEVER be assigned, got " + a.request().standId());
            byStand.put(a.request().standId(), a);
        }
        check("RW-SUPER-620".equals(byStand.get("DEEP-H1").runway().id)
                && "RW-SUPER-620".equals(byStand.get("DEEP-H2").runway().id),
                "EXTREME both deep heavy jets must claim RW-SUPER-620");
        check(plan.assignments().stream().mapToDouble(MultiRunwayScheduler.DepartureAssignment::estimatedFinishSec)
                .max().orElseThrow() < 220, "EXTREME projected makespan must improve from 259.2s");
        check(plan.assignments().stream().mapToInt(MultiRunwayScheduler.DepartureAssignment::launchDelayTicks)
                .max().orElseThrow() < 100 * 20, "EXTREME dead-end stand delay must stay well below the old 138s");
        check(byStand.get("TRAP-N3").launchDelayTicks() < byStand.get("DEEP-H2").launchDelayTicks()
                && byStand.get("DEEP-H2").launchDelayTicks() < byStand.get("DEEP-H1").launchDelayTicks(),
                "EXTREME dead-end corridor must release outer TRAP-N3 before DEEP-H2 before DEEP-H1!");

        // 5. MAYDAY landing runway selection: prefers idle runway over busy LAUNCH_WAVE runway!
        List<MultiRunwayScheduler.LandingRunwayStatus> mixedStatuses = List.of(
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(0), false, 0, 0, false, false), // RW-BAN-130 (banned!)
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(1), true, 0, 4, false, false),  // RW-SHORT-185 (busy)
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(2), true, 0, 5, false, false),  // RW-X-EW (busy)
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(3), true, 0, 3, false, false),  // RW-X-NS (busy)
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(4), false, 0, 0, false, false)  // RW-SUPER-620 (IDLE!)
        );
        AirportConfig.Airport.Hangar dmgStand = byStand.get("DMG-01").request().stand();
        AirportConfig.Airport.Runway maydayPick = MultiRunwayScheduler.selectLandingRunway(
                ap, mixedStatuses, false, true, dmgStand);
        check(maydayPick != null && "RW-SUPER-620".equals(maydayPick.id),
                "MAYDAY must pick idle RW-SUPER-620 instead of banned RW-BAN-130 or busy runways, got "
                        + (maydayPick != null ? maydayPick.id : "null"));

        // When ALL eligible runways are busy in LAUNCH_WAVE, MAYDAY picks the smallest takeoff queue (RW-X-NS: 3)
        List<MultiRunwayScheduler.LandingRunwayStatus> allBusyStatuses = List.of(
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(0), false, 0, 0, false, false), // banned
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(1), true, 0, 6, false, false),
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(2), true, 0, 5, false, false),
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(3), true, 0, 2, false, false), // smallest queue!
                new MultiRunwayScheduler.LandingRunwayStatus(ap.runways().get(4), true, 0, 4, false, false)
        );
        AirportConfig.Airport.Runway maydayBusyPick = MultiRunwayScheduler.selectLandingRunway(
                ap, allBusyStatuses, false, true, dmgStand);
        check(maydayBusyPick != null && "RW-X-NS".equals(maydayBusyPick.id),
                "MAYDAY when all busy must preempt smallest-queue RW-X-NS, got "
                        + (maydayBusyPick != null ? maydayBusyPick.id : "null"));

        // 6. Dynamic junction re-evaluation: if RW-X-EW suddenly has landingActive, divert to free RW-SUPER-620
        Map<String, MultiRunwayScheduler.RunwayLedger> junctionLedgers = Map.of(
                "RW-X-EW", new MultiRunwayScheduler.RunwayLedger("RW-X-EW", 120.0, RunwayTower.RunwayEnd.END_A, true, 2),
                "RW-X-NS", new MultiRunwayScheduler.RunwayLedger("RW-X-NS", 120.0, RunwayTower.RunwayEnd.END_A, true, 2),
                "RW-SHORT-185", new MultiRunwayScheduler.RunwayLedger("RW-SHORT-185", 80.0, RunwayTower.RunwayEnd.END_A, true, 1),
                "RW-SUPER-620", new MultiRunwayScheduler.RunwayLedger("RW-SUPER-620", 0.0, null, false, 0)
        );
        MultiRunwayScheduler.JunctionRedirect redirect = MultiRunwayScheduler.reevaluateAtJunction(
                ap, 40.5, -60.5, false, "RW-X-EW", RunwayTower.RunwayEnd.END_A, junctionLedgers, false);
        check(redirect != null && "RW-SUPER-620".equals(redirect.runway().id),
                "Dynamic junction re-evaluation should divert from landing-blocked RW-X-EW to free RW-SUPER-620");

        System.out.println("PASS [Test 6 - EXTREME HELL]: 4-tier gates, 0 banned, 185m brake=" + String.format("%.1fm", stopDist)
                + ", dead-end inversion resolved, MAYDAY & junction divert verified");
    }

    // -------------------------------------------------------------------------
    // Test 7: Hidden-Trap Patches 1 & 2 (Same-side dual parallel crossing, close rings, island stand)
    // -------------------------------------------------------------------------
    private static void testCivilianHiddenTrapPatches() {
        RunwayTower.clearAll();
        // Build a same-side dual-parallel civilian airport:
        // Terminal at Z = 100, Inner Runway at Z = 0, Outer Runway at Z = -150 (only 150m apart! < 320m!)
        // Taxiway at X = 0 goes from Z = 100 -> Z = -150, CROSSING Inner Runway at (0, 0)!
        // Plus an isolated island stand at (500, 500) with no taxiway connection!
        AirportConfig.Airport ap = new AirportConfig.Airport(
                "SameSide-Civilian-Test", "runway",
                320.0, 64.0, 0.0, 90.0f, 340.0, 120.0, 380.0, 200.0, 1);
        AirportConfig.Airport.Runway rwInner = new AirportConfig.Airport.Runway();
        rwInner.id = "RW-INNER"; rwInner.heavyAllowed = true; rwInner.bidirectionalTakeoff = true;
        rwInner.minX = -15; rwInner.maxX = 355; rwInner.minZ = -12; rwInner.maxZ = 12;
        rwInner.touchdownX = 320; rwInner.touchdownY = 64; rwInner.touchdownZ = 0; rwInner.headingYaw = 90;
        rwInner.runwayLength = 340; rwInner.holdAltitude = 120; rwInner.straightLength = 380; rwInner.patternWidth = 200;
        rwInner.turnSide = 1; rwInner.takeoffStartX = 0; rwInner.takeoffStartZ = 0; rwInner.takeoffYaw = -90;

        AirportConfig.Airport.Runway rwOuter = new AirportConfig.Airport.Runway();
        rwOuter.id = "RW-OUTER"; rwOuter.heavyAllowed = true; rwOuter.bidirectionalTakeoff = true;
        rwOuter.minX = -15; rwOuter.maxX = 355; rwOuter.minZ = -162; rwOuter.maxZ = -138;
        rwOuter.touchdownX = 320; rwOuter.touchdownY = 64; rwOuter.touchdownZ = -150; rwOuter.headingYaw = 90;
        rwOuter.runwayLength = 340; rwOuter.holdAltitude = 120; rwOuter.straightLength = 380; rwOuter.patternWidth = 200;
        rwOuter.turnSide = 1; rwOuter.takeoffStartX = 0; rwOuter.takeoffStartZ = -150; rwOuter.takeoffYaw = -90;

        ap.runways = List.of(rwInner, rwOuter);
        ap.customTaxiwaySegments = new double[][]{
                {0, 100, 340, 100},
                {0, 100, 0, -150},     // Crosses RW-INNER at (0, 0) to reach RW-OUTER!
                {340, 100, 340, -150}  // Crosses RW-INNER at (340, 0) to reach RW-OUTER!
        };
        AirportConfig.Airport.Hangar goodStand = new AirportConfig.Airport.Hangar("G-01", 80, 130, 80, 100, 180f);
        AirportConfig.Airport.Hangar islandStand = new AirportConfig.Airport.Hangar("ISLAND-01", 500, 500, 500, 470, 180f);
        ap.hangars = List.of(goodStand, islandStand);

        AirportTopology topo = ap.topology();
        check(topo.runwaySeparationSeconds("RW-INNER", "RW-OUTER") == 5.0
                && topo.runwaySeparationSeconds("RW-OUTER", "RW-INNER") == 5.0,
                "Close parallel pair requires 5s separation in both directions");

        // Patch 1: Taxiway edge crossing RW-INNER is auto-tagged!
        TaxiwayGraph g = ap.taxiwayGraph();
        TaxiwayGraph.Edge crossEdge = g.edgeBetween(new TaxiwayGraph.Point(0, 100), new TaxiwayGraph.Point(0, 0));
        check(crossEdge != null && "RW-INNER".equals(topo.crossesRunwayId(crossEdge)),
                "Patch 1: taxiway edge crossing RW-INNER must be tagged crossesRunwayId=RW-INNER");
        RunwayTower innerTower = RunwayTower.get("patch-sim", ap, rwInner);
        check(innerTower.canCrossRunway(false), "Patch 1: crossing allowed when RW-INNER is FREE");
        innerTower.claimRunwayEntry(77, RunwayTower.RunwayEnd.END_A, false, false);
        innerTower.beginTakeoffRoll(77, RunwayTower.RunwayEnd.END_A, 150.0, false);
        check(!innerTower.canCrossRunway(false), "Patch 1: crossing BLOCKED while RW-INNER has active takeoff roll!");
        innerTower.releaseAircraft(77);
        check(innerTower.canCrossRunway(false), "Patch 1: crossing re-opens once RW-INNER clears");

        // Patch 2a: Close parallel runways (150m apart, same base holdAltitude=120) get staggered approach altitudes!
        double altInner = ApproachStack.ringAltitude(rwInner, 0, topo.holdAltOffset("RW-INNER"));
        double altOuter = ApproachStack.ringAltitude(rwOuter, 0, topo.holdAltOffset("RW-OUTER"));
        check(Math.abs(altOuter - altInner) >= 15.0,
                "Patch 2a: close parallel runways must stagger approach ring altitude by >=15m, got "
                        + altInner + " vs " + altOuter);

        // Patch 2b: Disconnected island stand safely reported in unroutable without crashing!
        MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromHangars(ap.hangars), Map.of(), Map.of(), false);
        check(plan.assignments().size() == 1 && "G-01".equals(plan.assignments().get(0).request().standId()),
                "Patch 2b: connected stand G-01 must still be dispatched cleanly");
        check(plan.unroutable().size() == 1 && "ISLAND-01".equals(plan.unroutable().get(0).standId()),
                "Patch 2b: disconnected stand ISLAND-01 must be reported in unroutable");

        // Vacating-exit anti-false-go-around check:
        // Preceding jet rolling out (vacating=false) blocks touchdown; once it turns off the exit (vacating=true, >=130m),
        // trailing jet on short final is cleared to touch down without a false GO_AROUND!
        innerTower.updateLandingApproach(101, 0.0, true, true, 160.0, false, false);
        check(!innerTower.isSafeToTouchdown(102, innerTower.geometry().landingEntryEnd(), false),
                "Non-vacating rollout jet ahead must still trigger GO_AROUND");
        innerTower.updateLandingApproach(101, 0.0, true, true, 160.0, false, true);
        check(innerTower.isSafeToTouchdown(102, innerTower.geometry().landingEntryEnd(), false),
                "Actively vacating jet >=130m at exit must allow trailing jet to touch down cleanly!");
        innerTower.updateLandingApproach(102, 0.0, true, true, 5.0, false, false);
        check(innerTower.activeLanding() != null && innerTower.activeLanding().aircraftId == 102,
                "Trailing jet must smoothly take over activeLanding on touchdown");

        RunwayTower.clearAll();
        System.out.println("PASS [Test 7 - Hidden-Trap Patches]: runway crossing guard, close-ring +15m stagger, island stand & vacating-exit touch-down verified");
    }

    private static void testFullDualFlow() {
        var spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.DUAL, 0, -60, 0);
        var plan = MultiRunwayScheduler.planDepartureWave(spec.airport(), requestsFromStands(spec.stands()), Map.of(), Map.of(), false);
        check(plan.assignments().size() == 17, "DUAL full wave must dispatch all 17 aircraft");
        assertReservationSafety(plan);
        Map<String, Integer> delayByStand = new HashMap<>();
        for (var a : plan.assignments()) delayByStand.put(a.request().standId(), a.launchDelayTicks());
        check(delayByStand.get("S-10") < delayByStand.get("S-09")
                && delayByStand.get("S-09") < delayByStand.get("S-08"),
                "DUAL eastbound exit order must be S-10, S-09, S-08");
        int crossRunwayPrecedences = 0;
        for (var upstream : plan.assignments()) {
            for (var downstream : plan.assignments()) {
                if (upstream == downstream || upstream.runway().id.equals(downstream.runway().id)
                        || upstream.trunkEdges().isEmpty() || downstream.trunkEdges().isEmpty()) continue;
                var upstreamExit = upstream.trunkEdges().get(0);
                var downstreamExit = downstream.trunkEdges().get(0);
                if (upstreamExit.equals(downstreamExit) || !upstream.trunkEdges().contains(downstreamExit)
                        || downstream.trunkEdges().contains(upstreamExit)) continue;
                crossRunwayPrecedences++;
                var lead = downstream.trajectory().legs().stream().filter(l -> l.edge().equals(downstreamExit)).findFirst().orElseThrow();
                var following = upstream.trajectory().legs().stream().filter(l -> l.edge().equals(downstreamExit)).findFirst().orElseThrow();
                check(lead.enter() + SippTaxiPlanner.HEADWAY_SEC <= following.enter() + 1e-6,
                        "Physical front-to-back ordering must cross runway assignments: " + downstream.request().standId() + " before " + upstream.request().standId());
            }
        }
        check(crossRunwayPrecedences > 0, "DUAL regression must exercise shared exits assigned to different runways");
        var extremePlan = MultiRunwayScheduler.planDepartureWave(spec.airport(), requestsFromStands(spec.stands()),
                Map.of(), Map.of(), true);
        check(extremePlan.assignments().size() == 17, "DUAL extreme wave must dispatch all 17");
        assertReservationSafety(extremePlan, MultiRunwayScheduler.T_ROLL_EXTREME_SEC);

    }

    private static void testGroundInterlock() {
        var airport = new AirportConfig.Airport("synthetic interlock", "runway",
                1000, 64, 1000, 90, 340, 120, 380, 200, 1);
        var west = new TaxiwayGraph.Point(-100, 0);
        var bend = new TaxiwayGraph.Point(-50, 0);
        var junction = new TaxiwayGraph.Point(0, 0);
        var east = new TaxiwayGraph.Point(100, 0);
        var north = new TaxiwayGraph.Point(0, -100);
        var south = new TaxiwayGraph.Point(0, 100);
        var corner = new TaxiwayGraph.Point(-100, -100);
        var graph = TaxiwayGraph.fromEdges(List.of(
                new TaxiwayGraph.Edge(west, bend, 0, null),
                new TaxiwayGraph.Edge(bend, junction, 0, null),
                new TaxiwayGraph.Edge(junction, east, 0, null),
                new TaxiwayGraph.Edge(north, junction, 0, null),
                new TaxiwayGraph.Edge(junction, south, 0, null),
                new TaxiwayGraph.Edge(west, corner, 0, null),
                new TaxiwayGraph.Edge(corner, north, 0, null),
                new TaxiwayGraph.Edge(west, new TaxiwayGraph.Point(-130, 0), 0, null),
                new TaxiwayGraph.Edge(north, new TaxiwayGraph.Point(0, -130), 0, null)));
        airport.setTaxiwayGraph(graph);
        var traffic = new AirportTopology.GroundTraffic(new Object(), airport);
        var westbound = List.of(junction, bend, west);
        var eastbound = List.of(west, bend, junction, east);
        check(traffic.tryAdvance(1, eastbound, 1, new TaxiwayGraph.Point(-90, 0), true), "Initial eastbound entry");
        check(traffic.tryAdvance(2, eastbound, 1, new TaxiwayGraph.Point(-99, 0), true), "Same-direction never locks an edge");
        check(!traffic.tryAdvance(3, westbound, 1, junction, false),
                "Opposite traffic cannot enter through an intermediate degree-two node");
        traffic.release(1);
        check(!traffic.tryAdvance(3, westbound, 1, junction, false), "All convoy members hold the direction");
        traffic.release(2);
        check(traffic.tryAdvance(3, westbound, 1, junction, false), "Opposite flow opens upon clearance");
        traffic.release(3);

        var straight = List.of(bend, junction, east);
        var crossing = List.of(north, junction, south);
        check(traffic.tryAdvance(1, straight, 1, new TaxiwayGraph.Point(-15, 0), true), "First junction passage");
        check(traffic.tryAdvance(2, straight, 1, new TaxiwayGraph.Point(-40, 0), true),
                "Convoy shares the same junction passage");
        check(!traffic.tryAdvance(3, crossing, 1, new TaxiwayGraph.Point(0, -18), true),
                "Crossing passage waits inside the 20m admission boundary");
        check(traffic.tryAdvance(1, straight, 2, new TaxiwayGraph.Point(21, 0), true), "Lead clears the junction");
        check(traffic.tryAdvance(3, crossing, 1, new TaxiwayGraph.Point(0, -18), true),
                "Crossing opens as soon as the lead exits the radius");
        traffic.release(1);
        traffic.release(2);
        traffic.release(3);
        check(traffic.isEmpty(), "Stop releases all interlock claims");

        var direct = graph.edgeBetween(west, bend);
        var flow = Map.of(direct, -1);
        var routed = graph.route(west, east, null, Set.of(), Set.of(), 0, 0, false, flow);
        check(routed.contains(corner) && !routed.contains(bend), "Directed-flow route must take the bypass");
        check(!graph.route(west, east, null, Set.of(), Set.of(), 0, 0, false, Map.of(direct, 0)).contains(bend),
                "Mixed active direction is unavailable in both directions");
        System.out.println("PASS [Ground interlock]: same direction, opposite lane span, 20m crossing, release, flow bypass");
    }

    private static final class TaxiAircraft {
        final MultiRunwayScheduler.DepartureAssignment assignment;
        TaxiwayGraph.Point position;
        int step = 1;
        boolean arrived;
        boolean entryReserved;
        int clearAt = Integer.MAX_VALUE;
        boolean cleared;
        double yaw;
        double vx, vz;
        double centerlineTravel;
        final List<Integer> departureTicks;

        TaxiAircraft(MultiRunwayScheduler.DepartureAssignment assignment) {
            this.assignment = assignment;
            position = new TaxiwayGraph.Point(assignment.request().x(), assignment.request().z());
            yaw = assignment.request().stand().exitYaw;
            departureTicks = assignment.trajectory().departureTicks();
        }

        boolean tick(int tick, AirportTopology.GroundTraffic traffic, AirportConfig.Airport airport,
                     Map<String, RunwayTower> towers, List<TaxiAircraft> all) {
            var topology = airport.topology();
            var graph = airport.taxiwayGraph();
            RunwayTower tower = towers.get(assignment.runway().id);
            if (cleared || tick < assignment.launchDelayTicks()) return false;
            if (arrived) {
                if (tick < clearAt) return false;
                cleared = true;
                traffic.release(assignment.request().index());
                tower.releaseAircraft(assignment.request().index());
                return true;
            }
            var route = assignment.route();
            var target = route.get(step);
            if (tick < departureTicks.get(step - 1)) {
                vx = vz = 0;
                return false;
            }
            double distance = position.distance(target);
            var runway = assignment.runway();
            boolean runwayEntry = step == route.size() - 1
                    || topology.isBacktrackOnly(runway.id) && target.x() >= runway.minX - 4 && target.x() <= runway.maxX + 4
                    && target.z() >= runway.minZ - 4 && target.z() <= runway.maxZ + 4;
            if (!traffic.tryAdvance(assignment.request().index(), route, step, position, true)) {
                vx = vz = 0;
                return false;
            }
            var steering = AirportTopology.GroundTraffic.steer(yaw, position, target, assignment.request().heavy(),
                    0.32, step == route.size() - 1, 0.14);
            yaw = steering.yaw();
            double dx = steering.dirX(), dz = steering.dirZ();
            double nearest = Double.POSITIVE_INFINITY;
            boolean thresholdBlocked = false;
            for (TaxiAircraft other : all) {
                if (other == this || other.cleared) continue;
                if (AirportTopology.GroundTraffic.inCollisionRadar(position, dx, dz, other.position))
                    nearest = Math.min(nearest, position.distance(other.position));
                if (AirportTopology.GroundTraffic.blocksRunwayEntry(position, target, dx, dz, other.position))
                    thresholdBlocked = true;
            }
            if (distance <= (assignment.request().heavy() ? 23 : 19)) {
                var edge = graph.edgeBetween(route.get(step - 1), target);
                String crossed = topology.crossesRunwayId(edge);
                if (crossed != null && (!crossed.equals(runway.id) || !runwayEntry)
                        && !graph.isOnRunway(position, crossed) && !towers.get(crossed).canCrossRunway(false)) {
                    vx = vz = 0;
                    return false;
                }
                if (runwayEntry && !entryReserved) {
                    if (thresholdBlocked || nearest <= 35 || !tower.claimRunwayEntry(assignment.request().index(),
                            assignment.end(), assignment.request().heavy(), false)) {
                        vx = vz = 0;
                        return false;
                    }
                    entryReserved = true;
                }
            }
            double radius = AirportTopology.GroundTraffic.arrivalRadius(route, step, position,
                    assignment.request().heavy(), 1.2);
            if (distance <= radius) {
                if (step == route.size() - 1) {
                    arrived = true;
                    clearAt = tick + 40;
                    vx = vz = 0;
                    return true;
                }
                step++;
                // On an intermediate waypoint capture the runtime preserves the previous ground velocity for this tick.
                position = new TaxiwayGraph.Point(position.x() + vx, position.z() + vz);
                return true;
            }
            double speed = steering.speed() * AirportTopology.GroundTraffic.radarScale(nearest);
            vx = dx * speed;
            vz = dz * speed;
            position = new TaxiwayGraph.Point(position.x() + vx, position.z() + vz);
            return speed > 0.0001;
        }
    }

    private static void simulateTaxi(String name, AirportConfig.Airport ap,
                                     List<MultiRunwayScheduler.DepartureRequest> requests, int expectedCount) {
        var plan = MultiRunwayScheduler.planDepartureWave(ap, requests, Map.of(), Map.of(), false);
        check(plan.unroutable().isEmpty() && plan.assignments().size() == expectedCount, name + " full wave");
        List<TaxiAircraft> aircraft = new ArrayList<>(plan.assignments().stream().map(TaxiAircraft::new).toList());
        // Entity tick order is independent of assignment order in the game.
        java.util.Collections.reverse(aircraft);
        Object simulationKey = new Object();
        var traffic = new AirportTopology.GroundTraffic(simulationKey, ap);
        Map<String, RunwayTower> towers = new HashMap<>();
        for (var runway : ap.runways()) towers.put(runway.id, RunwayTower.get(simulationKey, ap, runway));
        int tick = 0, lastProgress = 0;
        double minimumSpacing = Double.POSITIVE_INFINITY;
        for (; tick < 12000 && aircraft.stream().anyMatch(a -> !a.cleared); tick++) {
            boolean moved = false;
            for (RunwayTower tower : towers.values()) tower.setClockTick(tick);
            for (TaxiAircraft a : aircraft) {
                TaxiwayGraph.Point before = a.position;
                moved |= a.tick(tick, traffic, ap, towers, aircraft);
                if (ap.topology().isBacktrackOnly(a.assignment.runway().id)) continue;
                var route = a.assignment.route();
                var current = ap.taxiwayGraph().edgeBetween(route.get(a.step - 1), route.get(a.step));
                check(current != null && current.runway() == null, "Unexpected runway edge during taxi");
                // With a tower clearance, taxiing the final meters onto the threshold is legal.
                if (a.entryReserved && a.step == route.size() - 1) continue;
                double distance = before.distance(a.position);
                if (distance <= 1e-6) continue;
                boolean onCenterline = ap.taxiwayGraph().edges().stream().anyMatch(edge -> edge.runway() != null
                        && edge.project(before).distance(before) < 0.7 && edge.project(a.position).distance(a.position) < 0.7
                        && edge.project(before).distance(edge.project(a.position)) > distance * 0.9);
                // A permitted crossing moves across the line. Traveling longitudinally on it is an intrusion.
                a.centerlineTravel = onCenterline ? a.centerlineTravel + distance : 0;
                check(a.centerlineTravel < 3.0, name + " centerline intrusion: " + a.assignment.request().standId());
            }
            if (moved) lastProgress = tick;
            // Include parked and hold-short aircraft in the minimum physical separation.
            for (int i = 0; i < aircraft.size(); i++) {
                for (int j = 0; j < i; j++) {
                    TaxiAircraft a = aircraft.get(i), b = aircraft.get(j);
                    if (a.cleared || b.cleared) continue;
                    double gap = a.position.distance(b.position);
                    minimumSpacing = Math.min(minimumSpacing, gap);
                    check(gap >= 14.5 - 1e-5, name + " collision at tick " + tick + ": " + a.assignment.request().standId()
                            + " " + b.assignment.request().standId() + " gap=" + gap);
                }
            }
            int nextLaunch = Integer.MAX_VALUE;
            for (TaxiAircraft a : aircraft) if (!a.arrived && a.assignment.launchDelayTicks() > tick)
                nextLaunch = Math.min(nextLaunch, a.assignment.launchDelayTicks());
            if (tick - lastProgress > 600 && nextLaunch == Integer.MAX_VALUE) {
                for (TaxiAircraft a : aircraft) if (!a.arrived)
                    System.out.println("STALLED " + a.assignment.request().standId() + " at " + a.position
                            + " -> " + a.assignment.route().get(a.step) + " delay=" + a.assignment.launchDelayTicks());
                throw new AssertionError(name + " deadlock at tick " + tick);
            }
        }
        long arrived = aircraft.stream().filter(a -> a.cleared).count();
        check(arrived == expectedCount, name + " only " + arrived + "/" + expectedCount + " reached hold-short");
        if (name.equals("EXTREME")) check(tick < 200 * 20, "EXTREME 20Hz taxi wave regressed to prolonged stand waits");
        check(traffic.isEmpty(), name + " leaked ground locks");
        check(towers.values().stream().allMatch(RunwayTower::isRunwayEmptyOfTakeoffs), name + " leaked runway entry");
        if (name.equals("TRIPLE")) {
            for (String id : List.of("NE-02", "MID-N2"))
                check(aircraft.stream().anyMatch(a -> a.assignment.request().standId().equals(id) && a.cleared),
                        "TRIPLE " + id + " must clear the runway-entry deadlock");
        }
        assertReservationSafety(plan);
        assertNoRunwayShortcuts(ap, plan);
        System.out.printf(java.util.Locale.ROOT,
                "PASS [2D ground taxi %s]: %d/%d hold-short, 0 runway-edge intrusions, 0 deadlocks, 0 timeouts, 0 collisions, min %.2fm, %.1fs%n",
                name, arrived, expectedCount, minimumSpacing, tick / 20.0);
    }

    private static void testRemainingPresetFlow() {
        for (var preset : List.of(TestFieldBuilder.Preset.TRIPLE, TestFieldBuilder.Preset.VEE,
                TestFieldBuilder.Preset.CROSSING)) {
            var spec = TestFieldBuilder.createPresetSpec(preset, 0, -60, 0);
            var plan = MultiRunwayScheduler.planDepartureWave(spec.airport(), requestsFromStands(spec.stands()),
                    Map.of(), Map.of(), false);
            check(plan.unroutable().isEmpty() && plan.assignments().size() == spec.stands().size(),
                    preset + " full wave must be routable");
            assertReservationSafety(plan);
            System.out.println("PASS [Full wave flow " + preset + "]: " + plan.assignments().size()
                    + " assigned, no overlapping opposite traversals");
        }
    }

    private static void testGroundTaxiPhysics() {
        for (var preset : List.of(TestFieldBuilder.Preset.TRIPLE, TestFieldBuilder.Preset.DUAL, TestFieldBuilder.Preset.SCISSORS,
                TestFieldBuilder.Preset.CROSS, TestFieldBuilder.Preset.EXTREME,
                TestFieldBuilder.Preset.CIRCUS, TestFieldBuilder.Preset.LADDER, TestFieldBuilder.Preset.RAZOR)) {
            var spec = TestFieldBuilder.createPresetSpec(preset, 0, -60, 0);
            int expected = switch (preset) {
                case TRIPLE -> 15;
                case DUAL -> 17;
                case SCISSORS -> 18;
                case CIRCUS -> 16;
                case LADDER -> 15;
                case RAZOR -> 24;
                default -> 12;
            };
            simulateTaxi(preset.name(), spec.airport(), requestsFromStands(spec.stands()), expected);
        }
        var east = AirportConfig.createEastCoast();
        simulateTaxi("East Coast", east, requestsFromHangars(east.hangars), 39);
    }

    private static void assertReservationSafety(MultiRunwayScheduler.WavePlan plan) {
        assertReservationSafety(plan, MultiRunwayScheduler.T_ROLL_STANDARD_SEC);
    }

    private static void assertReservationSafety(MultiRunwayScheduler.WavePlan plan, double rollSec) {
        var all = plan.assignments();
        for (int i = 0; i < all.size(); i++) {
            var a = all.get(i).trajectory();
            check(a != null, "Missing SIPP trajectory");
            for (int k = 1; k < a.nodes().size(); k++) {
                var visit = a.nodes().get(k);
                check((a.departureTicks().get(k) > 0) == (visit.leave() - visit.enter() > 0.15),
                        "Only genuine SIPP waits may gate an intermediate waypoint");
            }
            for (int j = 0; j < i; j++) {
                var b = all.get(j).trajectory();
                for (var x : a.legs()) for (var y : b.legs()) {
                    if (!x.edge().edge().equals(y.edge().edge())) continue;
                    if (x.edge().forward() != y.edge().forward()) {
                        check(x.enter() >= y.leave() + SippTaxiPlanner.CLEARANCE_SEC - 1e-6
                                || y.enter() >= x.leave() + SippTaxiPlanner.CLEARANCE_SEC - 1e-6,
                                "Opposite traversals overlap: " + x + " / " + y);
                    } else {
                        var lead = x.enter() < y.enter() ? x : y;
                        var tail = lead == x ? y : x;
                        check(tail.enter() >= lead.enter() + SippTaxiPlanner.HEADWAY_SEC - 1e-6
                                && tail.leave() >= lead.leave() + SippTaxiPlanner.HEADWAY_SEC - 1e-6,
                                "Same-direction convoy violates headway");
                    }
                }
                for (int ai = 0; ai < a.path().size(); ai++) for (int bi = 0; bi < b.path().size(); bi++) {
                    if (a.path().get(ai).distance(b.path().get(bi)) >= 14.5) continue;
                    var x = a.nodes().get(ai); var y = b.nodes().get(bi);
                    double xLeave = ai == a.path().size() - 1 ? all.get(i).estimatedFinishSec() - rollSec : x.leave();
                    double yLeave = bi == b.path().size() - 1 ? all.get(j).estimatedFinishSec() - rollSec : y.leave();
                    double clearance = SippTaxiPlanner.nodeClearance(a.path(), ai, b.path(), bi);
                    check(x.enter() >= yLeave + clearance - 1e-6
                            || y.enter() >= xLeave + clearance - 1e-6,
                            "Overlapping node occupancy: " + a.path().get(ai) + " " + x + " / " + y);
                }
            }
        }
    }

    private static void assertNoRunwayShortcuts(AirportConfig.Airport airport,
                                                MultiRunwayScheduler.WavePlan plan) {
        check(plan.unroutable().isEmpty(), "Full wave must be routable: " + plan.unroutable());
        for (var assignment : plan.assignments()) {
            if (airport.topology().isBacktrackOnly(assignment.runway().id)) continue;
            var route = assignment.route();
            for (int i = 1; i < route.size(); i++) {
                var edge = airport.taxiwayGraph().edgeBetween(route.get(i - 1), route.get(i));
                check(edge != null && edge.runway() == null,
                        assignment.request().standId() + " -> " + assignment.runway().id + ":" + assignment.end()
                                + " entered runway edge " + edge);
            }
        }
    }

    private static void testNoRunwayShortcuts() {
        int checked = 0;
        for (var preset : TestFieldBuilder.Preset.values()) {
            var spec = TestFieldBuilder.createPresetSpec(preset, 0, -60, 0);
            var requests = requestsFromStands(spec.stands());
            var plan = MultiRunwayScheduler.planDepartureWave(spec.airport(), requests, Map.of(), Map.of(), false);
            check(plan.assignments().size() == requests.size(), preset + " missing departures");
            if (preset == TestFieldBuilder.Preset.DUAL) {
                var w04 = plan.assignments().stream().filter(a -> "W-04".equals(a.request().standId())).findFirst().orElseThrow();
                check(w04.trajectory().legs().stream().noneMatch(leg -> leg.edge().edge().runway() != null),
                        "DUAL W-04 must never taxi along the RW-S centerline");
            }
            assertNoRunwayShortcuts(spec.airport(), plan);
            assertReservationSafety(plan);
            assertCorridorMouthOrder(spec.airport().topology(), plan);
            checked += plan.assignments().size();
            System.out.println("PASS [No runway shortcuts " + preset + "]: " + plan.assignments().size());
        }
        var east = AirportConfig.createEastCoast();
        var eastPlan = MultiRunwayScheduler.planDepartureWave(east, requestsFromHangars(east.hangars), Map.of(), Map.of(), false);
        assertNoRunwayShortcuts(east, eastPlan);
        assertReservationSafety(eastPlan);
        checked += eastPlan.assignments().size();
        check(checked == 268, "Expected 268 departure routes, got " + checked);
        System.out.println("PASS [No runway shortcuts East Coast]: 39, total " + checked);
    }

    private static void assertCorridorMouthOrder(AirportTopology topology, MultiRunwayScheduler.WavePlan wave) {
        for (var a : wave.assignments()) for (var b : wave.assignments()) {
            var corridor = topology.corridorForStand(a.request().standId());
            if (corridor == null || corridor != topology.corridorForStand(b.request().standId())
                    || corridor.depthOfStand(a.request().standId()) >= corridor.depthOfStand(b.request().standId())) continue;
            int ai = a.route().indexOf(corridor.mouth()), bi = b.route().indexOf(corridor.mouth());
            if (ai < 0 || bi < 0) continue;
            check(a.trajectory().nodes().get(ai).leave() + SippTaxiPlanner.HEADWAY_SEC
                    <= b.trajectory().nodes().get(bi).enter() + 1e-6,
                    "Outer stand must physically clear corridor mouth before deeper stand");
        }
    }

    private static void testSippIntervals() {
        var a = new TaxiwayGraph.Point(0, 0);
        var b = new TaxiwayGraph.Point(60, 0);
        var c = new TaxiwayGraph.Point(120, 0);
        var graph = TaxiwayGraph.fromEdges(List.of(new TaxiwayGraph.Edge(a, b, 0, null),
                new TaxiwayGraph.Edge(b, c, 0, null)));
        var table = new SippTaxiPlanner.ReservationTable();
        var first = SippTaxiPlanner.plan(graph, a, c, null, true, 1, 0, table, 0, 0);
        check(first != null && first.path().equals(List.of(a, b, c)) && first.pushbackDelaySec() == 0,
                "Empty SIPP must take shortest route without delay");
        check(first.departureTicks().equals(List.of(0, 0, 0)), "Straight pass-through must have no departure gate");
        check(Math.abs(first.arrivalSec() - 120 / 6.4) < 1e-6, "SIPP must match the runtime taxi speed");
        var corner = new TaxiwayGraph.Point(60, 60);
        var bent = TaxiwayGraph.fromEdges(List.of(new TaxiwayGraph.Edge(a, b, 0, null),
                new TaxiwayGraph.Edge(b, corner, 0, null)));
        var turning = SippTaxiPlanner.plan(bent, a, corner, null, true, 1, 0,
                new SippTaxiPlanner.ReservationTable(), 0, 0);
        check(turning != null && turning.departureTicks().equals(List.of(0, 0, 0))
                && Math.abs(turning.arrivalSec() - (120 / 6.4 + 2.0)) < 1e-6,
                "A 90-degree turn costs traversal time without a full-stop waypoint gate");
        table.commit(first, first.arrivalSec() + MultiRunwayScheduler.T_ALIGN_SEC);
        var forward = first.legs().get(0).edge();
        check(Math.abs(table.nextEntry(forward, 0, 60 / 6.4) - SippTaxiPlanner.HEADWAY_SEC) < 1e-6,
                "Same-direction convoy must allow overlapping edge occupancy");
        check(Math.abs(table.nextEntry(forward, 0, 4) - (60 / 6.4 + SippTaxiPlanner.HEADWAY_SEC - 4)) < 1e-6,
                "Faster trailing aircraft must not overtake");
        check(Math.abs(table.nextEntry(forward.opposite(), 0, 10) - (60 / 6.4 + SippTaxiPlanner.CLEARANCE_SEC)) < 1e-6,
                "Opposite edge direction must wait until clear");
        var reverse = SippTaxiPlanner.plan(graph, c, a, null, true, -1, 0, table, 0, 0);
        check(reverse != null && reverse.path().equals(List.of(c, b, a)) && reverse.pushbackDelaySec() > 0,
                "A reserved opposite path must reopen with a finite delay");
        var active = new SippTaxiPlanner.ReservationTable();
        active.reserveActiveFlow(Map.of(graph.edgeBetween(b, c), -1));
        var waiting = SippTaxiPlanner.plan(graph, a, c, null, true, 1, 0, active, 0, 0);
        check(waiting != null && waiting.pushbackDelaySec() == 0
                && waiting.nodes().get(1).leave() > waiting.nodes().get(1).enter()
                && waiting.departureTicks().get(1) > 0, "A genuine SIPP junction wait must retain its departure gate");
        var compact = SippTaxiPlanner.waitAtStand(waiting, active, 0, 0);
        check(compact.pushbackDelaySec() > 0 && Math.abs(compact.arrivalSec() - waiting.arrivalSec()) < 1e-6,
                "Safe junction wait can be moved to the stand without changing arrival");
        var live = new SippTaxiPlanner.ReservationTable();
        live.reserveActivePath(graph, first.path(), first.path().size(), c, 0, List.of(), 0, 10);
        check(live.safeIntervals(c).get(0).enter() >= 10 + SippTaxiPlanner.JUNCTION_CLEARANCE_SEC - 1e-6,
                "An active aircraft waiting at the threshold must reserve it");
        System.out.println("PASS [SIPP]: empty graph, convoy headway, overtaking, opposed flow, junction wait, pushback and live goal");
    }

    private static void testRecoveryTimerAndGateHolding() {
        var spec = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.DUAL, 0, -60, 0);
        var ap = spec.airport();
        for (boolean extreme : new boolean[]{false, true}) for (boolean hasRet : new boolean[]{false, true}) {
            var tower = new RunwayTower(RunwayTower.RunwayGeometry.from(ap, ap.runways().get(0)));
            long interval = (extreme ? 18 : 22) * 20L + (hasRet ? 0 : 80);
            check(tower.canPushNextRecovery(100, hasRet, extreme), "First marshal push is immediate");
            tower.markRecoveryPushed(100);
            var otherTower = new RunwayTower(RunwayTower.RunwayGeometry.from(ap, ap.runways().get(1)));
            check(otherTower.canPushNextRecovery(100, hasRet, extreme), "Marshal clock is per runway");
            check(!tower.canPushNextRecovery(100 + interval - 1, hasRet, extreme)
                    && tower.canPushNextRecovery(100 + interval, hasRet, extreme), "Marshal push timer interval");
        }
        var heavy = spec.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY)
                .findFirst().orElseThrow();
        var requests = requestsFromStands(List.of(heavy));
        var immediate = MultiRunwayScheduler.planDepartureWave(ap, requests, Map.of(), Map.of(), false)
                .assignments().get(0);
        check(immediate.launchDelayTicks() == 0, "A free runway must permit immediate pushback");
        double ready = 160.0 + MultiRunwayScheduler.T_ALIGN_SEC;
        var busy = new MultiRunwayScheduler.RunwayLedger(immediate.runway().id, 160, null, false, 1);
        var held = MultiRunwayScheduler.planDepartureWave(ap, requests, Map.of(busy.runwayId(), busy), Map.of(), false)
                .assignments().get(0);
        check(held.launchDelayTicks() > 0 && Math.abs(held.trajectory().arrivalSec() - (ready - 15)) < 0.06,
                "MIT holds at the stand and replans arrival 15s before its slot");
        var independentBusy = new MultiRunwayScheduler.RunwayLedger("RW-S", 160, null, false, 1);
        var independent = MultiRunwayScheduler.planDepartureWave(ap, requests,
                Map.of(independentBusy.runwayId(), independentBusy), Map.of(), false).assignments().get(0);
        check(independent.launchDelayTicks() == 0, "An occupied independent runway must not gate a free runway");
        var close = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CROSSING, 0, -60, 0);
        var closeHeavy = close.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY)
                .findFirst().orElseThrow();
        var innerBusy = new MultiRunwayScheduler.RunwayLedger("RW-IN", 200, null, false, 1);
        var separated = MultiRunwayScheduler.planDepartureWave(close.airport(), requestsFromStands(List.of(closeHeavy)),
                Map.of(innerBusy.runwayId(), innerBusy), Map.of(), false).assignments().get(0);
        check(separated.runway().id.equals("RW-OUT") && Math.abs(separated.trajectory().arrivalSec()
                - (200 + 5 + MultiRunwayScheduler.T_ALIGN_SEC - 15)) < 0.06,
                "Close parallel release ledger must contribute its 5s pair separation to the MIT slot");
        var passing = new TaxiwayGraph.Point(13842.4, 581.756);
        var parked = new TaxiwayGraph.Point(13828, 590);
        check(!AirportTopology.GroundTraffic.inCollisionRadar(passing, 0.033, Math.sqrt(1 - 0.033 * 0.033), parked),
                "A safely offset parked aircraft must not freeze a passing taxiway convoy");
        var a = new TaxiwayGraph.Point(0, 0);
        var b = new TaxiwayGraph.Point(38, 0);
        var c = new TaxiwayGraph.Point(76, 0);
        var d = new TaxiwayGraph.Point(114, 0);
        var graph = TaxiwayGraph.fromEdges(List.of(new TaxiwayGraph.Edge(a, b, 0, null),
                new TaxiwayGraph.Edge(b, c, 0, null), new TaxiwayGraph.Edge(c, d, 0, null)));
        var table = new SippTaxiPlanner.ReservationTable();
        var lead = SippTaxiPlanner.plan(graph, a, d, null, true, 1, 0, table, 0, 0);
        check(lead != null, "Lead convoy path");
        table.commit(lead, lead.arrivalSec() + 3.5);
        check(SippTaxiPlanner.nodeClearance(lead.path(), 1, lead.path(), 1) == SippTaxiPlanner.HEADWAY_SEC,
                "Identical pass-through node movements use convoy headway");
        var follower = SippTaxiPlanner.plan(graph, a, c, null, true, 1, 0, table, 0, 0);
        check(follower != null && follower.nodes().get(1).enter() >= lead.nodes().get(1).leave()
                + SippTaxiPlanner.HEADWAY_SEC - 1e-6, "Pass-through convoy reserves physical headway");
        System.out.println("PASS [Marshal timer and MIT]: all 4 pacing intervals, immediate and delayed pushback");
    }

    private static void testSingleConnectorEndBNoBacktrack() {
        AirportConfig.Airport ap = new AirportConfig.Airport();
        ap.name = "SingleConnectorEndBTest";
        ap.type = "runway";
        ap.runways = new ArrayList<>();
        ap.hangars = new ArrayList<>();
        AirportConfig.Airport.Runway r = new AirportConfig.Airport.Runway();
        r.id = "RWY-01";
        // Matches AirportSurveyorItem / PlannerSavePacket: 1st click = touchdown (END_B), 2nd click = takeoffStart (END_A)
        r.touchdownX = 0.0; r.touchdownY = -60.0; r.touchdownZ = 0.0;
        r.headingYaw = -90.0f; r.runwayLength = 200.0; r.holdAltitude = -5.0;
        r.takeoffStartX = 200.0; r.takeoffStartZ = 0.0; r.takeoffYaw = 90.0f;
        r.minX = -20.0; r.maxX = 220.0; r.minZ = -20.0; r.maxZ = 20.0;
        ap.runways.add(r);
        ap.customTaxiwaySegments = new double[][]{
                {0.0, -30.0, 0.0, 0.0}
        };
        AirportConfig.Airport.Hangar h = new AirportConfig.Airport.Hangar();
        h.id = "S-01";
        h.parkX = 0.0; h.parkZ = -30.0;
        h.entryX = 0.0; h.entryZ = -30.0;
        h.exitYaw = 0.0f;
        h.size = "standard";
        ap.hangars.add(h);

        AirportTopology topo = ap.topology();
        check(topo.isBacktrackOnly("RWY-01"), "Single-connector runway must stay backtrackOnly for tower safety");

        MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWave(
                ap, requestsFromHangars(ap.hangars), Map.of(), Map.of(), false);
        check(plan.unroutable().isEmpty() && plan.assignments().size() == 1,
                "Single-connector END_B stand must be routable");
        MultiRunwayScheduler.DepartureAssignment a = plan.assignments().get(0);
        check(a.end() == RunwayTower.RunwayEnd.END_B,
                "Stand connected to touchdown/END_B threshold must depart from END_B without backtracking to END_A, got " + a.end());
        double dist = ap.taxiwayGraph().pathLength(a.route());
        check(dist < 50.0, "Direct END_B departure should not backtrack down the 200m runway, got taxi dist=" + dist);
        System.out.println("PASS [Single-connector END_B no backtrack]: end=" + a.end() + " taxiDist=" + String.format("%.1f", dist) + "m");
    }

    public static void main(String[] args) {
        testSippIntervals();
        testRecoveryTimerAndGateHolding();
        testNoRunwayShortcuts();
        testFullDualFlow();
        testGroundInterlock();
        testRemainingPresetFlow();
        testDualPreset();
        testTriplePreset();
        testCrossPreset();
        testVeePreset();
        testScissorsAndEastCoast();
        testExtremeHellPreset();
        testCivilianHiddenTrapPatches();
        testGroundTaxiPhysics();
        testSingleConnectorEndBNoBacktrack();
        System.out.println("ALL MultiRunwaySchedulerTest PASSED!");
    }
}
