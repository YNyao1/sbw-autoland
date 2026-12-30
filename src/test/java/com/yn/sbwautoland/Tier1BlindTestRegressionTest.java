package com.yn.sbwautoland;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Regression tests for Tier-1 blind-test fixes.
 */
public class Tier1BlindTestRegressionTest {

    @Test
    void bombingRunWithoutClass5BomberDropsBombsAndIsNotOverwrittenByEscorts() {
        TacticalAttackEngine eng = new TacticalAttackEngine();
        UUID mid = UUID.randomUUID();
        eng.register(mid, TacticalAttackEngine.TacticMode.BOMBING_RUN_AB,
                0, -500, 0, 150, 0, 120, 0, 200, 2);

        UUID f1 = UUID.randomUUID();
        // Start behind Point A aligned along +Z (heading 0 deg) so bomber enters aligned bombing pass
        List<TacticalAttackEngine.AircraftState> alignState = List.of(
                new TacticalAttackEngine.AircraftState(f1, 0, AerialFormationEngine.Role.STRIKE,
                        0, 195, -270, 0, 1.8, 0, 10, 0.9, false)
        );
        Map<UUID, TacticalAttackEngine.ActionCommand> cmd1 = eng.step(mid, 1, alignState, List.of());
        assertEquals(TacticalAttackEngine.SubRole.BOMBER, cmd1.get(f1).subRole(),
                "Fallback STRIKE aircraft must keep BOMBER subRole instead of being overwritten by escort loop");

        // Now over the bombing line [0, 200] -> should fire weapon
        List<TacticalAttackEngine.AircraftState> dropState = List.of(
                new TacticalAttackEngine.AircraftState(f1, 0, AerialFormationEngine.Role.STRIKE,
                        0, 195, 10, 0, 1.8, 0, 10, 0.9, false)
        );
        Map<UUID, TacticalAttackEngine.ActionCommand> cmd2 = eng.step(mid, 2, dropState, List.of());
        assertEquals(TacticalAttackEngine.SubRole.BOMBER, cmd2.get(f1).subRole());
        assertTrue(cmd2.get(f1).fireWeapon(), "Fallback STRIKE bomber must release bombs on the A->B line");
    }

    @Test
    void bombingRunShortLineUsesUnitDirectionVector() {
        TacticalAttackEngine eng = new TacticalAttackEngine();
        UUID mid = UUID.randomUUID();
        // 30m short line along +X (allowed by C2Server down to 20m)
        eng.register(mid, TacticalAttackEngine.TacticMode.BOMBING_RUN_AB,
                -500, 0, 100, 150, 0, 120, 130, 0, 2);

        UUID b1 = UUID.randomUUID();
        // Start offset laterally (z = 120) so bomber is not pre-aligned and must fly to the A-extension lead gate
        List<TacticalAttackEngine.AircraftState> far = List.of(
                new TacticalAttackEngine.AircraftState(b1, 0, AerialFormationEngine.Role.BOMBER,
                        -500, 195, 120, 1.8, 0, -90, 8, 0.9, false)
        );
        TacticalAttackEngine.ActionCommand cmd = eng.step(mid, 1, far, List.of()).get(b1);
        // Align point must be exactly AB_ALIGN_LEAD_DIST (270m) behind Point A (100, 0) along +X => x = -170
        assertEquals(100.0 - TacticalAttackEngine.AB_ALIGN_LEAD_DIST, cmd.aimX(), 1e-3,
                "Short 30m bombing line must still compute exact 270m unit-vector lead point");
        assertEquals(0.0, cmd.aimZ(), 1e-3);
    }

    @Test
    void searchDestroyAndCasArmorWaitForAircraftOnStationBeforeAreaClear() {
        for (TacticalAttackEngine.TacticMode mode : List.of(
                TacticalAttackEngine.TacticMode.SEARCH_DESTROY_ZONE,
                TacticalAttackEngine.TacticMode.CAS_ARMOR_PRIORITY)) {
            TacticalAttackEngine eng = new TacticalAttackEngine();
            UUID mid = UUID.randomUUID();
            eng.register(mid, mode, 0, 0, 1000, 70, 1000, 150, 1000, 1000, 0);

            UUID jet = UUID.randomUUID();
            List<TacticalAttackEngine.AircraftState> enroute = List.of(
                    new TacticalAttackEngine.AircraftState(jet, 0, AerialFormationEngine.Role.STRIKE,
                            0, 150, 0, 1.5, 1.5, -45, 20, 0.9, false)
            );
            Map<UUID, TacticalAttackEngine.ActionCommand> out = null;
            for (int t = 0; t < 120; t++) {
                out = eng.step(mid, t, enroute, List.of());
            }
            assertFalse(eng.get(mid).areaCleared, mode + " must NOT declare areaCleared while aircraft are still en route");
            assertFalse(out.get(jet).rtbNow(), mode + " must NOT abort to RTB before arriving on station");

            // Once on station with no threats for AREA_CLEAR_CONFIRM_TICKS, it must clear and RTB
            List<TacticalAttackEngine.AircraftState> onStation = List.of(
                    new TacticalAttackEngine.AircraftState(jet, 0, AerialFormationEngine.Role.STRIKE,
                            1050, 150, 1050, 1.5, 0, -90, 20, 0.9, false)
            );
            for (int t = 120; t < 230; t++) {
                out = eng.step(mid, t, onStation, List.of());
            }
            assertTrue(eng.get(mid).areaCleared, mode + " should declare areaCleared after on-station rescan");
            assertTrue(out.get(jet).rtbNow(), mode + " should RTB after confirmed areaCleared");
        }
    }

    @Test
    void hangarRowStaysSingleLaneProtectedAndIgnoresStandSpursInDegree() {
        TaxiwayGraph.Point p0 = new TaxiwayGraph.Point(0, 100);
        TaxiwayGraph.Point p1 = new TaxiwayGraph.Point(36, 100);
        TaxiwayGraph.Point p2 = new TaxiwayGraph.Point(72, 100);
        TaxiwayGraph.Point p3 = new TaxiwayGraph.Point(108, 100);
        TaxiwayGraph.Point s1 = new TaxiwayGraph.Point(36, 130);
        TaxiwayGraph.Point s2 = new TaxiwayGraph.Point(72, 130);

        TaxiwayGraph g = TaxiwayGraph.fromEdges(List.of(
                new TaxiwayGraph.Edge(p0, p1, 0, null, null),
                new TaxiwayGraph.Edge(p1, p2, 0, null, null),
                new TaxiwayGraph.Edge(p2, p3, 0, null, null),
                new TaxiwayGraph.Edge(p1, s1, 0, null, "S1"),
                new TaxiwayGraph.Edge(p2, s2, 0, null, "S2")
        ));
        assertEquals(3, g.taxiwayDegree(p1), "Stand merge junctions must retain degree >= 3 for junction collision mutex");
        assertEquals(3, g.taxiwayDegree(p2));

        AirportConfig.Airport ap = new AirportConfig.Airport();
        ap.name = "HangarRowTest";
        ap.runways = List.of();
        ap.setTaxiwayGraph(g);
        AirportTopology.GroundTraffic gt = new AirportTopology.GroundTraffic("lvl", ap);

        List<TaxiwayGraph.Point> eastbound = List.of(p0, p1, p2, p3);
        List<TaxiwayGraph.Point> westbound = List.of(p3, p2, p1, p0);
        assertTrue(gt.tryAdvance(1, eastbound, 1, p0, false));
        assertFalse(gt.tryAdvance(2, westbound, 1, p3, false),
                "Opposite aircraft must not be admitted head-on into the same hangar-row single lane");
    }

    @Test
    void taxiwayConnectorNearOtherRunwayDoesNotSnapBackOntoRunwayCenterline() {
        AirportConfig.Airport ap = new AirportConfig.Airport();
        ap.name = "ParallelConnectorTest";
        AirportConfig.Airport.Runway rwn = new AirportConfig.Airport.Runway();
        rwn.id = "RW-N";
        rwn.touchdownX = 0; rwn.touchdownY = 64; rwn.touchdownZ = 0;
        rwn.headingYaw = -90f; rwn.takeoffStartX = 0; rwn.takeoffStartZ = 0; rwn.takeoffYaw = -90f;
        rwn.runwayLength = 400; rwn.minX = -10; rwn.maxX = 410; rwn.minZ = -22.5; rwn.maxZ = 22.5;

        AirportConfig.Airport.Runway rws = new AirportConfig.Airport.Runway();
        rws.id = "RW-S";
        rws.touchdownX = 0; rws.touchdownY = 64; rws.touchdownZ = 200;
        rws.headingYaw = -90f; rws.takeoffStartX = 0; rws.takeoffStartZ = 200; rws.takeoffYaw = -90f;
        rws.runwayLength = 400; rws.minX = -10; rws.maxX = 410; rws.minZ = 180; rws.maxZ = 220;

        ap.runways = List.of(rwn, rws);
        ap.customTaxiwaySegments = new double[][]{
                {0, 0, 0, 200},
                {400, 0, 400, 200},
                {0, 100, 400, 100}
        };
        TaxiwayGraph g = ap.taxiwayGraph();
        List<TaxiwayGraph.Point> route = g.route(
                new TaxiwayGraph.Point(0, 18),
                new TaxiwayGraph.Point(0, 200),
                "RW-S", Set.of(), Set.of());
        assertFalse(route.isEmpty());
        assertEquals(18.0, route.get(0).z(), 0.5,
                "Aircraft on connector at z=18 must route directly south without snapping back to RW-N centerline (z=0)");
    }

    @Test
    void wideRunwayCrossingDistanceIsPositiveOutsideProtectedZone() {
        AirportConfig.Airport.Runway wideRw = new AirportConfig.Airport.Runway();
        wideRw.id = "RW-N";
        wideRw.minX = 0; wideRw.maxX = 470;
        wideRw.minZ = -22.5; wideRw.maxZ = 22.5; // 45m wide (zone edge at z = +-26.5)

        // 5m outside protected zone -> distance is 5.0 (triggers crossHoldDist <= 8.0 / 12.0!)
        assertEquals(5.0, AutoLandController.distanceToRunwayZone(wideRw, new TaxiwayGraph.Point(200, 31.5)), 1e-6);
        // Inside protected zone -> 0.0
        assertEquals(0.0, AutoLandController.distanceToRunwayZone(wideRw, new TaxiwayGraph.Point(200, 24.0)), 1e-6);
    }

    @Test
    void airportConstructorDoesNotInheritLegacyNorthPeninsulaCoordinates() {
        AirportConfig.Airport ap = new AirportConfig.Airport(
                "CustomBase", "runway", 0, 64, 0, 0f, 250, 119, 380, 220, 1);
        AirportConfig.Airport.Runway rw = ap.runways().get(0);
        assertEquals(0.0, rw.takeoffStartX, 1e-6);
        assertEquals(0.0, rw.takeoffStartZ, 1e-6);
        assertEquals(0.0, ap.taxiwayZ, 1e-6);
        assertEquals(0, ap.connectorXs.length);
        assertTrue(rw.maxX < 100.0 && rw.minX > -100.0,
                "Custom airport runway bounds must stay local, got [" + rw.minX + ", " + rw.maxX + "]");
    }
}
