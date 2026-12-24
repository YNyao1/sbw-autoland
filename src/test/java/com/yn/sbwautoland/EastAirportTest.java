package com.yn.sbwautoland;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Set;
import java.util.List;
import com.google.gson.JsonParser;
import com.yn.sbwautoland.AirportConfig.Airport;
import com.yn.sbwautoland.TaxiwayGraph.Point;
import com.yn.sbwautoland.TaxiwayGraph.Edge;

public class EastAirportTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    // Independent blueprint segments. Do not derive the expected pavement from the production graph.
    private static final double[][] PAVEMENT = {
        {13102,473,13715,473}, {13715,473,13725,478}, {13725,478,13843,478},
        {13109,690,13846,690}, {13260,411.5,13260,690}, {13705,473,13705,690},
        {13710,411.5,13710,473}, {13315,690,13315,750}, {13685,690,13685,750},
        {13355,411.5,13416.5,473}, {13455,411.5,13393.5,473},
        {13515,411.5,13576.5,473}, {13615,411.5,13553.5,473},
        {13375,750,13435,690}, {13465,750,13405,690}, {13530,750,13590,690}, {13620,750,13560,690},
        {13260,555,13705,555}, {13260,669,13705,669}, {13260,549,13112,549},
        {13112,549,13102,539}, {13102,539,13102,484}, {13102,484,13102,473},
        {13705,559,13846,559}, {13846,559,13846,684}, {13846,684,13846,690},
        {13250,411.5,13720,411.5}, {13305,750,13695,750}
    };

    private static boolean onSegment(Point p, double[] line) {
        double dx = line[2] - line[0], dz = line[3] - line[1];
        double t = ((p.x() - line[0]) * dx + (p.z() - line[1]) * dz) / (dx * dx + dz * dz);
        return t >= -1e-8 && t <= 1 + 1e-8
                && Math.hypot(p.x() - line[0] - t * dx, p.z() - line[1] - t * dz) < 1e-6;
    }

    private static void checkRoute(List<Point> path, Point from, Point to, List<double[]> pavement) {
        check(!path.isEmpty() && path.get(0).distance(from) < 1e-6
                && path.get(path.size() - 1).distance(to) < 1e-6, "Disconnected " + from + " -> " + to);
        for (int i = 1; i < path.size(); i++) {
            Point a = path.get(i - 1), b = path.get(i);
            check(pavement.stream().anyMatch(line -> onSegment(a, line) && onSegment(b, line)),
                    "Segment off blueprint centerline: " + a + " -> " + b);
        }
    }

    private static void stands(Airport ap, List<double[]> pavement, String prefix, int first, String size,
                               String preferred, double parkZ, double entryZ, float yaw, double... xs) {
        for (double x : xs) {
            String id = String.format(java.util.Locale.ROOT, "%s-%02d", prefix, first++);
            Airport.Hangar h = ap.hangars.stream().filter(stand -> id.equals(stand.id)).findFirst().orElseThrow();
            check(h.parkX == x && h.parkZ == parkZ && h.entryZ == entryZ && h.exitYaw == yaw
                    && size.equals(h.size) && preferred.equals(h.preferredRunway), "Wrong stand geometry " + id);
            // Heavy stands enter from the south apron but depart north on the pull-through lane.
            double exitZ = size.equals("heavy") ? 473 : h.entryZ;
            check(Math.signum(exitZ - h.parkZ) == Math.signum(Math.cos(Math.toRadians(h.exitYaw))),
                    "Nose-out direction " + id);
            pavement.add(new double[]{x, parkZ, x, entryZ});
            if (size.equals("heavy")) pavement.add(new double[]{x, parkZ, x, exitZ});
        }
    }

    private static void migration() throws Exception {
        Path dir = Files.createTempDirectory("sbw-airport-migration-");
        Path config = dir.resolve("airports.json");
        try {
            String legacy = """
                    [{"name":"北半岛机场 (西降/东起)","type":"runway","touchdownX":10875,"touchdownY":71,
                    "touchdownZ":1222.5,"headingYaw":-90,"runwayLength":225,"holdAltitude":125,
                    "straightLength":380,"patternWidth":220,"turnSide":1,"taxiwayZ":1262,
                    "connectorXs":[10833,10921,10993,11101],"takeoffStartX":11101,"takeoffStartZ":1222.5,
                    "takeoffYaw":90,"customField":"keep","hangars":[{"id":"HAS-01","parkX":10828.5,
                    "parkZ":1297.5,"entryZ":1262,"exitYaw":180}]}]
                    """;
            Files.writeString(config, legacy);
            AirportConfig.load(config);
            check(AirportConfig.getAirports().size() == 2, "Legacy airport migration");
            Airport north = AirportConfig.getAirport(0);
            Airport.Runway runway = north.runways().get(0);
            check(north.runways == null && north.taxiwayGraph() == null && runway.heavyAllowed
                    && runway.headingYaw == -90 && runway.takeoffYaw == 90 && runway.touchdownX == 10875
                    && runway.takeoffStartX == 11101 && runway.runwayLength == 225
                    && "standard".equals(north.hangars.get(0).size), "North backward compatibility");
            String migrated = Files.readString(config);
            check(JsonParser.parseString(legacy).getAsJsonArray().get(0).equals(
                    JsonParser.parseString(migrated).getAsJsonArray().get(0)), "Legacy JSON changed");
            AirportConfig.load(config);
            check(Files.readString(config).equals(migrated) && AirportConfig.getAirports().size() == 2,
                    "Migration is not idempotent");
            check(AirportConfig.getAirport(1).hangars.size() == 39, "Reloaded east airport stands");
        } finally {
            Files.deleteIfExists(config);
            Files.deleteIfExists(dir);
        }
        System.out.println("PASS: legacy JSON append, unknown field preservation, reload and single runway wrapper");
    }

    private static void worldDefaults() throws Exception {
        Path dir = Files.createTempDirectory("sbw-world-airports-");
        Path file = dir.resolve("data/sbw_autoland_airports.json");
        try {
            AirportConfig.loadWorldFile(file);
            check(AirportConfig.getAirports().isEmpty(), "New world must start with zero airports");
            check(Files.exists(file) && Files.readString(file).trim().equals("[]"), "New world airport file must be empty JSON");
            AirportConfig.addAirport(AirportConfig.createEastCoast());
            AirportConfig.loadWorldFile(file);
            check(AirportConfig.getAirports().size() == 1
                    && AirportConfig.getAirport(0).hangars.size() == 39, "World airport reload");
            System.out.println("PASS: per-world airport isolation and clean empty default");
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir.resolve("data"));
            Files.deleteIfExists(dir);
        }
    }

    public static void main(String[] args) throws Exception {
        migration();
        worldDefaults();
        Airport ap = AirportConfig.createEastCoast();
        check(ap.hangars.size() == 39, "39 stands");
        check(ap.runways().size() == 2, "dual runway");
        Airport.Runway north = ap.runways().get(0), south = ap.runways().get(1);
        check(north.id.equals("RW-N") && north.heavyAllowed && north.minX == 13250 && north.maxX == 13720
                && north.touchdownX == 13685 && north.touchdownY == 69 && north.touchdownZ == 411.5
                && north.takeoffStartX == 13260 && north.takeoffStartZ == 411.5 && north.holdAltitude == 125
                && north.runwayLength == 410 && north.maxZ - north.minZ == 45 && north.sideZ() < -.99,
                "North runway geometry");
        check(south.id.equals("RW-S") && !south.heavyAllowed && south.minX == 13305 && south.maxX == 13695
                && south.touchdownX == 13665 && south.touchdownY == 69 && south.touchdownZ == 750
                && south.takeoffStartX == 13315 && south.takeoffStartZ == 750 && south.holdAltitude == 145
                && south.runwayLength == 340 && south.maxZ - south.minZ == 38 && south.sideZ() > .99,
                "South runway geometry");
        List<double[]> pavement = new ArrayList<>(List.of(PAVEMENT));
        stands(ap, pavement, "H", 1, "heavy", "RW-N", 511, 555, 180, 13306,13364,13422,13480,13538,13596,13654);
        stands(ap, pavement, "QRA", 1, "qra", "RW-N", 453, 478, 0, 13742,13770,13798,13826);
        stands(ap, pavement, "SQH", 1, "standard", "RW-S", 645, 669, 0, 13300,13336,13372,13408,13444,13508,13544,13580,13616,13652);
        stands(ap, pavement, "HAS", 1, "standard", "RW-N", 518, 549, 0, 13128,13160,13192,13224);
        stands(ap, pavement, "HAS", 5, "standard", "RW-S", 580, 549, 180, 13128,13160,13192,13224);
        stands(ap, pavement, "HAS", 9, "standard", "RW-N", 528, 559, 0, 13732,13764,13796,13828);
        stands(ap, pavement, "HAS", 13, "standard", "RW-S", 590, 559, 180, 13732,13764,13796,13828);
        stands(ap, pavement, "HAS", 17, "standard", "RW-S", 648, 690, 0, 13736,13770);
        TaxiwayGraph graph = ap.taxiwayGraph();
        int count = 0, rolloutCount = 0;
        for (Airport.Hangar h : ap.hangars) {
            Point door = new Point(h.parkX, h.entryZ);
            Point park = new Point(h.parkX, h.parkZ);
            for (Airport.Runway r : ap.runways()) {
                Point start = new Point(r.takeoffStartX, r.takeoffStartZ);
                Point stop = new Point(r.touchdownX + r.fwdX() * r.runwayLength * .9, r.touchdownZ);
                checkRoute(graph.route(door, start, r.id, Set.of(), Set.of()), door, start, pavement);
                checkRoute(graph.route(stop, door, r.id, Set.of(), Set.of()), stop, door, pavement);
                count += 2;
                checkRoute(graph.route(park, start, r.id, Set.of(), Set.of()), park, start, pavement);
                for (int i = 0; i <= 10; i++) {
                    Point touchdown = new Point(r.touchdownX + r.fwdX() * r.runwayLength * i / 10.0, r.touchdownZ);
                    checkRoute(graph.route(touchdown, door, r.id, Set.of(), Set.of()), touchdown, door, pavement);
                    rolloutCount++;
                }
            }
        }
        Point west = new Point(13260,473), east = new Point(13705,473);
        List<Point> normal = graph.route(west, east, "RW-N", Set.of(), Set.of());
        Set<Edge> alpha = new java.util.HashSet<>();
        for (int i = 1; i < normal.size(); i++) alpha.add(graph.edgeBetween(normal.get(i - 1), normal.get(i)));
        List<Point> diverted = graph.route(west, east, "RW-N", alpha, Set.of());
        check(!diverted.equals(normal), "Occupied edges did not divert taxi route");
        checkRoute(diverted, west, east, pavement);
        checkRoute(graph.route(west, east, "RW-N", Set.of(), alpha), west, east, pavement);
        Point wrongRunway = new Point(13500,750), rwNStart = new Point(13260,411.5);
        checkRoute(graph.route(wrongRunway, rwNStart, "RW-N", Set.of(), Set.of()), wrongRunway, rwNStart, pavement);
        // The existing recovery rule may snap a displaced aircraft to a centerline within 45m.
        checkRoute(graph.route(new Point(13470,600), west, "RW-N", Set.of(), Set.of()),
                new Point(13470,555), west, pavement);
        check(graph.route(new Point(13000,600), west, "RW-N", Set.of(), Set.of()).isEmpty(), "Off-pavement shortcuts accepted beyond recovery range");
        Airport.Hangar qra = ap.hangars.get(7), sqh = ap.hangars.get(11);
        for (String type : List.of("b52", "b-2", "f-117", "ac_130h", "ac130", "ac130u", "ashvehicle:c130"))
            check(AircraftCatalog.requiresHeavyRunway(type), "Heavy classification " + type);
        for (String type : List.of("j20", "a_10a", "mq9_reaper", "x-47b"))
            check(!AircraftCatalog.requiresHeavyRunway(type), "Light classification " + type);
        check(AircraftCatalog.lookup("ashvehicle:c130") == null, "Airdrop-only C-130 added to CAS");
        check(ap.selectRunway(true, sqh, sqh.parkX, sqh.parkZ, r -> r.id.equals("RW-N"), r -> 5).id.equals("RW-N"), "heavy hard lock");
        check(ap.selectRunway(false, qra, qra.parkX, qra.parkZ, r -> r.id.equals("RW-N"), r -> 0).id.equals("RW-S"), "fighter diversion");
        check(ap.selectRunway(false, sqh, sqh.parkX, sqh.parkZ, r -> r.id.equals("RW-S"), r -> 0).id.equals("RW-N"), "reverse fighter diversion");
        check(ap.selectRunway(false, qra, qra.parkX, qra.parkZ, r -> false, r -> 0).id.equals("RW-N"), "preferred runway");
        check(ap.selectRunway(false, sqh, sqh.parkX, sqh.parkZ, r -> false, r -> 0).id.equals("RW-S"), "south preferred");
        check(ap.selectRunway(false, qra, qra.parkX, qra.parkZ, r -> false, r -> r.id.equals("RW-N") ? 4 : 0).id.equals("RW-S"), "queue balancing");
        check(ap.selectRunway(false, qra, qra.parkX, qra.parkZ, r -> true, r -> 0).id.equals("RW-N"), "both busy");
        check(ap.bounds().f_82288_ < 13102 && ap.bounds().f_82291_ > 13846
                && ap.bounds().f_82290_ < 389 && ap.bounds().f_82293_ > 769, "Airport bounds");
        System.out.println("PASS: " + count + " stand/runway paths, 78 parking departures, " + rolloutCount
                + " sampled rollout routes, independent blueprint, congestion bypass and heavy/light runway selection");
    }
}
