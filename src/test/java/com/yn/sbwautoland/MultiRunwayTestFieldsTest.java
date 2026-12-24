package com.yn.sbwautoland;

import java.util.List;
import java.util.Set;

/**
 * Verifies all 6 barebones multi-runway & extreme testfield presets from TestFieldBuilder:
 * - Graph construction & 100% stand-to-runway-threshold connectivity
 * - Multi-orientation (E-W & N-S) geometry & 45-deg RET discovery
 * - Crossing conflict geometry, V-converging (<30m) threshold gap, blind-end degradation
 * - Extreme field 4-tier runway lengths, heavy/light dead-end inversion, and MAYDAY damaged/low-fuel roles
 */
public class MultiRunwayTestFieldsTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        int totalRunways = 0;
        int totalStands = 0;

        for (TestFieldBuilder.Preset preset : TestFieldBuilder.Preset.values()) {
            TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(preset, 1000, -60, 2000);
            AirportConfig.Airport ap = spec.airport();
            TaxiwayGraph graph = ap.taxiwayGraph();
            check(graph != null, preset.key + ": TaxiwayGraph must not be null");
            check(ap.runways().size() >= 2, preset.key + ": expected multi-runway (>=2), got " + ap.runways().size());
            check(spec.stands().size() >= 12, preset.key + ": expected >=12 stands, got " + spec.stands().size());

            totalRunways += ap.runways().size();
            totalStands += spec.stands().size();

            // Every stand must be able to route to every runway's primary takeoff threshold (and opposite if bidirectional)
            for (TestFieldBuilder.StandSpec st : spec.stands()) {
                AirportConfig.Airport.Hangar h = st.hangar();
                TaxiwayGraph.Point start = new TaxiwayGraph.Point(h.parkX, h.parkZ);
                for (AirportConfig.Airport.Runway rw : ap.runways()) {
                    RunwayTower.RunwayGeometry geom = RunwayTower.RunwayGeometry.from(ap, rw);
                    TaxiwayGraph.Point endA = new TaxiwayGraph.Point(geom.endA().startX(), geom.endA().startZ());
                    List<TaxiwayGraph.Point> pathA = graph.route(start, endA, rw.id, Set.of(), Set.of(), 0, 0, true);
                    check(!pathA.isEmpty(), preset.key + ": stand " + h.id + " cannot reach " + rw.id + " END_A");

                    if (geom.bidirectional()) {
                        TaxiwayGraph.Point endB = new TaxiwayGraph.Point(geom.endB().startX(), geom.endB().startZ());
                        List<TaxiwayGraph.Point> pathB = graph.route(start, endB, rw.id, Set.of(), Set.of(), 0, 0, true);
                        check(!pathB.isEmpty(), preset.key + ": stand " + h.id + " cannot reach " + rw.id + " END_B");
                    }
                }
            }
            System.out.println("PASS [" + preset.key + "]: " + ap.runways().size() + " runways, "
                    + spec.stands().size() + " stands, 100% graph-connected");
        }

        // Preset-specific structural assertions
        // 1. DUAL: 45-deg RETs discovered on both runways
        TestFieldBuilder.PresetSpec dual = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.DUAL, 0, -60, 0);
        for (AirportConfig.Airport.Runway rw : dual.airport().runways()) {
            double ret = dual.airport().taxiwayGraph().findRapidExitAlong(rw);
            check(ret > 80.0, "dual " + rw.id + " should discover 45-deg RET, got " + ret);
        }

        // 2. TRIPLE: includes N-S runway RW-E with bidirectional thresholds & RET
        TestFieldBuilder.PresetSpec triple = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.TRIPLE, 0, -60, 0);
        check(triple.airport().runways().size() == 3, "triple must have 3 runways");
        AirportConfig.Airport.Runway rwE = triple.airport().runways().get(2);
        RunwayTower.RunwayGeometry geomE = RunwayTower.RunwayGeometry.from(triple.airport(), rwE);
        check(geomE.bidirectional(), "triple N-S RW-E should be bidirectional");
        check(triple.airport().taxiwayGraph().findRapidExitAlong(rwE) > 80.0, "triple N-S RW-E RET discovered");

        // 3. CROSS: orthogonal crossing centerlines intersect at (ox, oz)
        TestFieldBuilder.PresetSpec cross = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CROSS, 0, -60, 0);
        AirportConfig.Airport.Runway rwEW = cross.airport().runways().get(0);
        AirportConfig.Airport.Runway rwNS = cross.airport().runways().get(1);
        check(rwEW.minX < rwNS.touchdownX && rwNS.touchdownX < rwEW.maxX
                && rwNS.minZ < rwEW.touchdownZ && rwEW.touchdownZ < rwNS.maxZ,
                "cross runways must orthogonally intersect");

        // 4. VEE: converging threshold gap < 30m + blind-end runway non-bidirectional
        TestFieldBuilder.PresetSpec vee = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.VEE, 0, -60, 0);
        AirportConfig.Airport.Runway rwW = vee.airport().runways().get(0);
        AirportConfig.Airport.Runway rwS = vee.airport().runways().get(1);
        AirportConfig.Airport.Runway rwBlind = vee.airport().runways().get(2);
        double gap = Math.hypot(rwW.takeoffStartX - rwS.takeoffStartX, rwW.takeoffStartZ - rwS.takeoffStartZ);
        check(gap < 30.0, "vee converging gap must be < 30m, got " + gap);
        check(!RunwayTower.RunwayGeometry.from(vee.airport(), rwBlind).bidirectional(),
                "vee RW-BLIND must degrade to single-end non-bidirectional");

        // 5. EXTREME: 5 runways covering all 4 length tiers + 2 damaged + 2 low-fuel + 2 trapped heavy stands
        TestFieldBuilder.PresetSpec ext = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.EXTREME, 0, -60, 0);
        check(ext.airport().runways().size() == 5, "extreme must have 5 runways");
        check(ext.airport().runways().get(0).runwayLength < 150.0, "extreme RW-BAN-130 must be < 150m Tier-1 banned");
        double shortLen = ext.airport().runways().get(1).runwayLength;
        check(shortLen >= 150.0 && shortLen < 260.0, "extreme RW-SHORT-185 must be Tier-2 conservative");
        check(!RunwayTower.canOppositePrePosition(RunwayTower.computeTargetRollDist(shortLen, false), false, false, shortLen),
                "extreme 185m runway must disable ping-pong pre-positioning");
        check(ext.airport().runways().get(4).runwayLength >= 550.0, "extreme RW-SUPER-620 must be Tier-4 super-long");
        long dmgCount = ext.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_DAMAGED).count();
        long lowCount = ext.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_LOW_FUEL).count();
        long heavyCount = ext.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY).count();
        check(dmgCount == 2 && lowCount == 2 && heavyCount == 2, "extreme must have 2 damaged, 2 low-fuel, 2 heavy stands");
        check(RunwayTower.isMayday(1.0, 0.22), "22% HP must trigger MAYDAY");
        check(RunwayTower.isMayday(0.08, 1.0), "8% energy must trigger MAYDAY");

        // 6. CROSSING: one-sided closely-spaced (<200m) parallel runways + active mid-runway crossing + 45-deg RETs
        TestFieldBuilder.PresetSpec crossing = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CROSSING, 0, -60, 0);
        check(crossing.airport().runways().size() == 2, "crossing must have 2 runways");
        AirportConfig.Airport.Runway rwIn = crossing.airport().runways().get(0);
        AirportConfig.Airport.Runway rwOut = crossing.airport().runways().get(1);
        double parallelGap = Math.abs(rwIn.touchdownZ - rwOut.touchdownZ);
        check(parallelGap > 0.0 && parallelGap < 200.0, "crossing parallel runway gap must be < 200m, got " + parallelGap);
        check(rwIn.turnSide != rwOut.turnSide, "closely-spaced parallel runways should have opposite turnSides");
        for (TestFieldBuilder.StandSpec st : crossing.stands()) {
            check(st.hangar().parkZ > rwIn.touchdownZ, "all crossing stands must be strictly on the South side");
        }
        check(crossing.airport().taxiwayGraph().points().stream()
                .anyMatch(p -> Math.abs(p.x() - 210.5) < 0.1 && Math.abs(p.z() - 0.5) < 0.1),
                "crossing must have an active mid-runway crossing node on RW-IN at (210.5, 0.5)");
        for (AirportConfig.Airport.Runway rw : crossing.airport().runways()) {
            check(crossing.airport().taxiwayGraph().findRapidExitAlong(rw) > 80.0,
                    "crossing " + rw.id + " should discover 45-deg RET");
        }

        // 7. Hell 8-12 adversarial structural assertions
        TestFieldBuilder.PresetSpec bowtie = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.BOWTIE, 0, -60, 0);
        check(Math.abs(bowtie.airport().runways().get(0).touchdownZ - bowtie.airport().runways().get(2).touchdownZ) < 30.0,
                "bowtie RW-A & RW-C must be < 30m apart");

        TestFieldBuilder.PresetSpec lab = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.LABYRINTH, 0, -60, 0);
        AirportConfig.Airport.Hangar mz1 = lab.stands().get(0).hangar();
        double trapDist = Math.abs(mz1.parkZ - lab.airport().runways().get(0).touchdownZ);
        check(trapDist < 40.0, "labyrinth RW-TRAP must be < 40m Euclidean distance from stand");

        TestFieldBuilder.PresetSpec chaos = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CHAOS, 0, -60, 0);
        long chaosMayday = chaos.stands().stream()
                .filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_DAMAGED
                        || s.role() == TestFieldBuilder.StandRole.MAYDAY_LOW_FUEL).count();
        check(chaosMayday == 6, "chaos must have 6 concurrent MAYDAY aircraft, got " + chaosMayday);
        check(chaos.airport().runways().get(0).runwayLength == 145.0
                && chaos.airport().runways().get(1).runwayLength == 259.0
                && chaos.airport().runways().get(3).runwayLength == 555.0,
                "chaos must contain 145m / 259m / 555m razor-thin boundary runways");

        TestFieldBuilder.PresetSpec comb = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.COMB, 0, -60, 0);
        check(comb.stands().size() == 16, "comb must have 16 tightly-packed stands");
        check(!RunwayTower.RunwayGeometry.from(comb.airport(), comb.airport().runways().get(1)).bidirectional(),
                "comb RW-B-BLIND must be single-end blind");

        TestFieldBuilder.PresetSpec phantom = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.PHANTOM, 0, -60, 0);
        check(phantom.airport().runways().size() == 4, "phantom must have 4 perimeter runways");
        // Fake reverse-angled 135-deg connector on RW-N must NOT be misidentified as a forward RET!
        check(phantom.airport().taxiwayGraph().findRapidExitAlong(phantom.airport().runways().get(0)) < 0.0,
                "phantom RW-N reverse-angled fake RET must NOT be detected as valid RET");

        // 8. Hell 13-16 adversarial structural assertions (CIRCUS / LADDER / RAZOR)
        TestFieldBuilder.PresetSpec circus = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.CIRCUS, 0, -60, 0);
        check(circus.airport().runways().size() == 3, "circus must have 3 runways");
        check(circus.stands().size() == 16, "circus must have 16 stands");
        check(circus.airport().runways().get(2).heavyAllowed
                        && circus.airport().runways().get(2).runwayLength == 560.0,
                "circus RW-SOUTH must be the only heavy-capable super-long runway");
        long circusHeavy = circus.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY).count();
        long circusMayday = circus.stands().stream()
                .filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_DAMAGED
                        || s.role() == TestFieldBuilder.StandRole.MAYDAY_LOW_FUEL).count();
        check(circusHeavy == 6 && circusMayday == 2, "circus must have 6 heavy + 2 MAYDAY stands");
        // The dead-end comb must be detected as a corridor whose deep end holds the heavy jets
        var circusTopo = circus.airport().topology();
        check(circusTopo.corridorForStand("CB-H1") != null, "circus CB-H1 must belong to a dead-end corridor");
        check(circusTopo.corridorForStand("CB-H1").depthOfStand("CB-H1")
                        > circusTopo.corridorForStand("CB-H1").depthOfStand("CB-N1"),
                "circus comb must rank the deep heavy jets deeper than the mouth light jets");

        TestFieldBuilder.PresetSpec ladder = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.LADDER, 0, -60, 0);
        check(ladder.airport().runways().size() == 5, "ladder must have 5 runways");
        check(ladder.stands().size() == 15, "ladder must have 15 stands");
        var ladderTopo = ladder.airport().topology();
        // K4 clique: every pair of the four inner runways must share one conflict group
        String[] clique = {"RW-N1", "RW-N2", "RW-S1", "RW-S2"};
        for (int i = 0; i < clique.length; i++) for (int j = i + 1; j < clique.length; j++) {
            check(ladderTopo.isRunwayPairConflicting(clique[i], clique[j]),
                    "ladder " + clique[i] + " and " + clique[j] + " must share a conflict group");
            check(ladderTopo.conflictGroupId(clique[i]) == ladderTopo.conflictGroupId(clique[j]),
                    "ladder " + clique[i] + " and " + clique[j] + " must be in the SAME conflict group");
        }
        check(ladderTopo.conflictGroupId("RW-E") != ladderTopo.conflictGroupId("RW-N1"),
                "ladder RW-E must stay outside the K4 conflict group");
        check(ladderTopo.runwaySeparationSeconds("RW-E", "RW-N1") == 0.0,
                "ladder RW-E must be geometrically independent of the clique");
        check(ladder.airport().runways().get(2).heavyAllowed
                        && !ladder.airport().runways().get(4).heavyAllowed,
                "ladder RW-S1 must be the ONLY heavy-capable runway");
        long ladderHeavy = ladder.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY).count();
        long ladderMayday = ladder.stands().stream()
                .filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_DAMAGED
                        || s.role() == TestFieldBuilder.StandRole.MAYDAY_LOW_FUEL).count();
        check(ladderHeavy == 4 && ladderMayday == 2, "ladder must have 4 heavy + 2 MAYDAY stands");

        TestFieldBuilder.PresetSpec razor = TestFieldBuilder.createPresetSpec(TestFieldBuilder.Preset.RAZOR, 0, -60, 0);
        check(razor.airport().runways().size() == 7, "razor must have 7 runways");
        check(razor.stands().size() == 24, "razor must have 24 stands");
        // Every length gate must sit exactly on its threshold
        check(RunwayTower.classifyLengthTier(150.0, false) == RunwayTower.RunwayLengthTier.SHORT_CONSERVATIVE,
                "150.0m must be Tier-2 conservative (1cm above the light ban line)");
        check(RunwayTower.classifyLengthTier(220.0, false) == RunwayTower.RunwayLengthTier.STANDARD_PINGPONG,
                "220.0m must be exactly at the light tier-2/3 boundary");
        check(RunwayTower.classifyLengthTier(230.0, true) == RunwayTower.RunwayLengthTier.SHORT_CONSERVATIVE,
                "230.0m must be Tier-2 conservative (exactly on the heavy ban line)");
        check(RunwayTower.classifyLengthTier(340.0, true) == RunwayTower.RunwayLengthTier.STANDARD_PINGPONG,
                "340.0m must be exactly at the heavy tier-2/3 boundary");
        check(RunwayTower.classifyLengthTier(550.0, true) == RunwayTower.RunwayLengthTier.SUPER_LONG,
                "550.0m must be Tier-4 super long");
        check(RunwayTower.classifyLengthTier(549.9, true) == RunwayTower.RunwayLengthTier.STANDARD_PINGPONG,
                "549.9m must stay one tier below the super-long line");
        var razorTopo = razor.airport().topology();
        check(razorTopo.runwaySeparationSeconds("RW-R150", "RW-R220") == 0.0,
                "razor 200m runway spacing must require zero separation");
        check(razorTopo.runwaySeparationSeconds("RW-R220", "RW-H230") == 5.0,
                "razor 199m runway spacing must require 5s separation");
        check(razorTopo.isBacktrackOnly("RW-BLIND-180"),
                "razor RW-BLIND-180 must degrade to a backtrack-only blind-end runway");
        long razorHeavy = razor.stands().stream().filter(s -> s.role() == TestFieldBuilder.StandRole.HEAVY).count();
        long razorMayday = razor.stands().stream()
                .filter(s -> s.role() == TestFieldBuilder.StandRole.MAYDAY_DAMAGED
                        || s.role() == TestFieldBuilder.StandRole.MAYDAY_LOW_FUEL).count();
        check(razorHeavy == 4 && razorMayday == 5, "razor must have 4 heavy + 5 MAYDAY stands");

        System.out.println("PASS [MultiRunwayTestFieldsTest]: all " + TestFieldBuilder.Preset.values().length
                + " presets verified (" + totalRunways + " runways, " + totalStands + " stands)");
    }
}
