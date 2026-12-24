package com.yn.sbwautoland;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Comparator;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.world.phys.AABB;

public class AirportConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("sbw_autoland");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    static final String EAST_COAST_NAME = "东岸大型战略空军基地";

    private static final String WORLD_AIRPORTS_PATH = "data/sbw_autoland_airports.json";

    private static Path configFile() {
        return FMLPaths.CONFIGDIR.get().resolve("sbw_autoland_airports.json");
    }

    private static List<Airport> airports = new ArrayList<>();
    private static Path activeFile; // null until a world/server or explicit legacy load is bound

    public static Path worldAirportFile(MinecraftServer server) {
        return server.m_129843_(LevelResource.f_78182_).resolve(WORLD_AIRPORTS_PATH);
    }

    /** Bind airport storage to a world save and load it. New worlds start with an empty list. */
    public static synchronized void loadForServer(MinecraftServer server) {
        loadWorldFile(worldAirportFile(server));
    }

    /** Load (or initialize empty) a world's airport file. Exposed for tests and integrations. */
    static synchronized void loadWorldFile(Path path) {
        activeFile = path;
        airports = new ArrayList<>();
        if (!Files.exists(path)) {
            save(path, GSON.toJsonTree(airports));
            LOGGER.info("[SBW AutoLand] New world airport file created (empty): {}", path);
            return;
        }
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonElement document = JsonParser.parseReader(reader);
            Type listType = new TypeToken<List<Airport>>() {}.getType();
            List<Airport> loaded = GSON.fromJson(document, listType);
            if (loaded != null) {
                normalizeLoaded(loaded);
                airports = loaded;
            }
        } catch (Exception e) {
            LOGGER.error("[SBW AutoLand] Failed to load world airports from {}", path, e);
            airports = new ArrayList<>();
        }
        LOGGER.info("[SBW AutoLand] Loaded {} airports from {}", airports.size(), path);
    }

    public static synchronized void reloadForServer(MinecraftServer server) {
        loadForServer(server);
    }

    /** Clear in-memory airport state when the integrated/dedicated server stops. */
    public static synchronized void unloadWorld() {
        airports = new ArrayList<>();
        activeFile = null;
    }

    private static void normalizeLoaded(List<Airport> loaded) {
        for (Airport a : loaded) {
            if (a.turnSide == 0) a.turnSide = 1;
            if (a.straightLength < 100) a.straightLength = 300;
            if (a.patternWidth < 80) a.patternWidth = 180;
            if (a.runwayLength < 60) a.runwayLength = 240;
            if (a.holdAltitude <= a.touchdownY + 20) a.holdAltitude = a.touchdownY + 55;
            if (a.hangars != null) for (Airport.Hangar h : a.hangars) {
                if (h.size == null || h.size.isBlank()) h.size = "standard";
            }
        }
    }

    /** Explicitly import the legacy global airports.json into the active world save. */
    public static synchronized int importLegacyConfig() {
        Path legacy = configFile();
        if (activeFile == null || !Files.exists(legacy)) return 0;
        try (Reader reader = Files.newBufferedReader(legacy, StandardCharsets.UTF_8)) {
            Type listType = new TypeToken<List<Airport>>() {}.getType();
            List<Airport> loaded = GSON.fromJson(JsonParser.parseReader(reader), listType);
            if (loaded == null) return 0;
            normalizeLoaded(loaded);
            for (Airport a : loaded) {
                airports.removeIf(existing -> existing.name != null && existing.name.equals(a.name));
                airports.add(a);
            }
            save();
            return loaded.size();
        } catch (Exception e) {
            LOGGER.error("[SBW AutoLand] Failed to import legacy airports from {}", legacy, e);
            return 0;
        }
    }

    public static class Airport {
        public String name;
        public String type; // "runway" or "carrier"
        public double touchdownX;
        public double touchdownY;
        public double touchdownZ;
        /** Minecraft yaw in degrees along the landing direction: 0=+Z(S), -90=+X(E), 90=-X(W), 180=-Z(N) */
        public float headingYaw;
        public double runwayLength;
        public double holdAltitude;
        public double straightLength;
        public double patternWidth;
        /** +1 = turn to right side of heading, -1 = turn to left side of heading */
        public int turnSide;

        // Ground taxi & hangar layout (optional, populated for North Peninsula NAS)
        public double taxiwayZ = 1262.0;
        public double[] connectorXs = new double[]{10833.0, 10921.0, 10993.0, 11101.0};
        public double takeoffStartX = 11101.0;
        public double takeoffStartZ = 1222.5;
        /** Takeoff direction yaw (independent from landing headingYaw so e.g. land W->E, takeoff E->W) */
        public float takeoffYaw = 90.0f;
        public List<Hangar> hangars = new ArrayList<>();
        public List<Runway> runways;
        public double[][] customTaxiwaySegments;
        public double[][] returnLoopSegments;
        private transient TaxiwayGraph graph;
        private transient AirportTopology topology;

        public static class Runway {
            public String id;
            public boolean heavyAllowed = true;
            public boolean bidirectionalTakeoff = true;
            public double touchdownX, touchdownY, touchdownZ;
            public float headingYaw;
            public double runwayLength, holdAltitude, straightLength, patternWidth;
            public int turnSide = 1;
            public double takeoffStartX, takeoffStartZ;
            public float takeoffYaw;
            public double minX, maxX, minZ, maxZ;

            public double fwdX() { return -Math.sin(Math.toRadians(headingYaw)); }
            public double fwdZ() { return Math.cos(Math.toRadians(headingYaw)); }
            public double sideX() { return -fwdZ() * turnSide; }
            public double sideZ() { return fwdX() * turnSide; }
            public double distanceTo(double x, double z) {
                return Math.hypot(x - Math.max(minX, Math.min(maxX, x)),
                        z - Math.max(minZ, Math.min(maxZ, z)));
            }
        }

        public List<Runway> runways() {
            if (runways != null && !runways.isEmpty()) return runways;
            Runway r = new Runway();
            r.id = "RWY-01";
            r.touchdownX = touchdownX; r.touchdownY = touchdownY; r.touchdownZ = touchdownZ;
            r.headingYaw = headingYaw; r.runwayLength = runwayLength; r.holdAltitude = holdAltitude;
            r.straightLength = straightLength; r.patternWidth = patternWidth; r.turnSide = turnSide;
            r.takeoffStartX = takeoffStartX; r.takeoffStartZ = takeoffStartZ; r.takeoffYaw = takeoffYaw;
            double endX = touchdownX + fwdX() * runwayLength;
            double endZ = touchdownZ + fwdZ() * runwayLength;
            r.minX = Math.min(Math.min(touchdownX, endX), takeoffStartX) - 20;
            r.maxX = Math.max(Math.max(touchdownX, endX), takeoffStartX) + 20;
            r.minZ = Math.min(Math.min(touchdownZ, endZ), takeoffStartZ) - 20;
            r.maxZ = Math.max(Math.max(touchdownZ, endZ), takeoffStartZ) + 20;
            if ("北半岛机场 (西降/东起)".equals(name)) {
                r.minX = Math.min(r.minX, 10817); r.maxX = Math.max(r.maxX, 11117);
                r.minZ = Math.min(r.minZ, 1203); r.maxZ = Math.max(r.maxZ, 1241);
                r.bidirectionalTakeoff = false;
            }
            return List.of(r);
        }

        public TaxiwayGraph taxiwayGraph() {
            if (graph != null) return graph;
            if (EAST_COAST_NAME.equals(name)) {
                graph = TaxiwayGraph.eastCoast(this);
                return graph;
            }
            if (customTaxiwaySegments != null && customTaxiwaySegments.length > 0) {
                graph = TaxiwayGraph.fromAirportSegments(this, customTaxiwaySegments);
                return graph;
            }
            return null;
        }

        void setTaxiwayGraph(TaxiwayGraph customGraph) {
            this.graph = customGraph;
            this.topology = null;
        }

        public AirportTopology topology() {
            if (topology == null) {
                topology = AirportTopology.analyze(this);
            }
            return topology;
        }

        public void invalidateTopology() {
            this.topology = null;
        }

        public Runway selectRunway(boolean heavy, Hangar preferred, double x, double z,
                                   Predicate<Runway> busy, ToIntFunction<Runway> queued) {
            List<Runway> eligible = runways().stream().filter(r -> !heavy || r.heavyAllowed).toList();
            if (eligible.isEmpty()) return null;
            Runway primary = eligible.stream().filter(r -> preferred != null && r.id.equals(preferred.preferredRunway))
                    .findFirst().orElseGet(() -> eligible.stream()
                            .min(Comparator.comparingDouble(r -> r.distanceTo(x, z))).orElseThrow());
            return eligible.stream().filter(r -> r != primary && !busy.test(r))
                    .filter(r -> busy.test(primary) || queued.applyAsInt(primary) >= queued.applyAsInt(r) + 2)
                    .min(Comparator.comparingInt(queued)).orElse(primary);
        }

        public AABB bounds() {
            double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
            double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
            for (Runway r : runways()) {
                minX = Math.min(minX, r.minX); maxX = Math.max(maxX, r.maxX);
                minZ = Math.min(minZ, r.minZ); maxZ = Math.max(maxZ, r.maxZ);
                minY = Math.min(minY, r.touchdownY); maxY = Math.max(maxY, r.touchdownY);
            }
            TaxiwayGraph g = taxiwayGraph();
            if (g != null) {
                for (TaxiwayGraph.Point point : g.points()) {
                    minX = Math.min(minX, point.x()); maxX = Math.max(maxX, point.x());
                    minZ = Math.min(minZ, point.z()); maxZ = Math.max(maxZ, point.z());
                }
            } else if (connectorXs != null) {
                for (double x : connectorXs) { minX = Math.min(minX, x); maxX = Math.max(maxX, x); }
                minZ = Math.min(minZ, taxiwayZ); maxZ = Math.max(maxZ, taxiwayZ);
            }
            if (hangars != null) for (Hangar h : hangars) {
                minX = Math.min(minX, Math.min(h.parkX, h.entryX()));
                maxX = Math.max(maxX, Math.max(h.parkX, h.entryX()));
                minZ = Math.min(minZ, Math.min(h.parkZ, h.entryZ));
                maxZ = Math.max(maxZ, Math.max(h.parkZ, h.entryZ));
            }
            return new AABB(minX - 24, minY - 15, minZ - 24, maxX + 24, maxY + 35, maxZ + 24);
        }

        public static class Hangar {
            public String id;
            public double parkX;
            public double parkZ;
            public Double entryX; // optional: defaults to parkX for North/South stands
            public double entryZ; // point on apron/taxiway right outside hangar door
            public String size = "standard";
            public String preferredRunway;
            public float exitYaw; // heading facing OUT of hangar (e.g. 180 = North)

            public Hangar() {}

            public Hangar(String id, double parkX, double parkZ, double entryZ, float exitYaw) {
                this.id = id;
                this.parkX = parkX;
                this.parkZ = parkZ;
                this.entryZ = entryZ;
                this.exitYaw = exitYaw;
            }

            public Hangar(String id, double parkX, double parkZ, double entryX, double entryZ, float exitYaw) {
                this.id = id;
                this.parkX = parkX;
                this.parkZ = parkZ;
                this.entryX = entryX;
                this.entryZ = entryZ;
                this.exitYaw = exitYaw;
            }

            public double entryX() {
                return entryX != null ? entryX : parkX;
            }
        }

        public Airport() {}

        public Airport(String name, String type, double tx, double ty, double tz,
                       float headingYaw, double runwayLength, double holdAltitude,
                       double straightLength, double patternWidth, int turnSide) {
            this.name = name;
            this.type = type;
            this.touchdownX = tx;
            this.touchdownY = ty;
            this.touchdownZ = tz;
            this.headingYaw = headingYaw;
            this.runwayLength = runwayLength;
            this.holdAltitude = holdAltitude;
            this.straightLength = straightLength;
            this.patternWidth = patternWidth;
            this.turnSide = turnSide == 0 ? 1 : (turnSide > 0 ? 1 : -1);
        }

        public Hangar getHangar(int idx) {
            if (hangars == null || hangars.isEmpty()) return null;
            if(idx<0||idx>=hangars.size())return null;int safe=idx;
            return hangars.get(safe);
        }

        public double fwdX() {
            return -Math.sin(Math.toRadians(headingYaw));
        }

        public double fwdZ() {
            return Math.cos(Math.toRadians(headingYaw));
        }

        /** Unit vector pointing to the holding pattern side (perpendicular to runway) */
        public double sideX() {
            // Right of heading in MC (X east, Z south): (-fwdZ, fwdX)
            return -fwdZ() * turnSide;
        }

        public double sideZ() {
            return fwdX() * turnSide;
        }
    }

    public static synchronized void load() {
        load(configFile());
    }

    static synchronized void load(Path path) {
        activeFile = path;
        if (!Files.exists(path)) {
            airports = createDefaults();
            save(path, GSON.toJsonTree(airports));
            return;
        }
        try {
            JsonElement document;
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                document = JsonParser.parseReader(reader);
            }
            Type listType = new TypeToken<List<Airport>>() {}.getType();
            List<Airport> loaded = GSON.fromJson(document, listType);
            if (loaded == null || loaded.isEmpty()) {
                airports = createDefaults();
                save(path, GSON.toJsonTree(airports));
            } else {
                boolean migrated = false;
                for (Airport a : loaded) {
                    if (a.turnSide == 0) a.turnSide = 1;
                    if (a.straightLength < 100) a.straightLength = 300;
                    if (a.patternWidth < 80) a.patternWidth = 180;
                    if (a.runwayLength < 60) a.runwayLength = 240;
                    if (a.holdAltitude <= a.touchdownY + 20) a.holdAltitude = a.touchdownY + 55;
                    if (a.hangars != null) for (Airport.Hangar h : a.hangars) {
                        if (h.size == null || h.size.isBlank()) h.size = "standard";
                        // Pull-through heavy stands H-01..H-07 face North (180) toward TWY-Alpha (yellow T-bar at North end)
                        if (EAST_COAST_NAME.equals(a.name) && "heavy".equals(h.size) && h.exitYaw == 0f) {
                            h.exitYaw = 180.0f;
                            migrated = true;
                        }
                    }
                }
                airports = loaded;
                if (loaded.stream().noneMatch(a -> EAST_COAST_NAME.equals(a.name))) {
                    Airport east = createEastCoast();
                    airports.add(east);
                    // Append to the original JSON so custom/unknown fields and values are retained.
                    JsonArray original = document.getAsJsonArray();
                    original.add(GSON.toJsonTree(east));
                    save(path, original);
                } else if (migrated) {
                    save(path, GSON.toJsonTree(airports));
                }
            }
            LOGGER.info("[SBW AutoLand] Loaded {} airports from {}", airports.size(), path);
        } catch (Exception e) {
            LOGGER.error("[SBW AutoLand] Failed to load airports, using defaults", e);
            airports = createDefaults();
        }
    }

    public static synchronized void save() {
        Path target = activeFile != null ? activeFile : configFile();
        save(target, GSON.toJsonTree(airports));
    }

    private static void save(Path path, JsonElement document) {
        Path temporary = null;
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            temporary = Files.createTempFile(path.toAbsolutePath().getParent(), "sbw-airports-", ".json");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                GSON.toJson(document, writer);
            }
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("[SBW AutoLand] Failed to save airports config", e);
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); }
                catch (IOException e) { LOGGER.warn("[SBW AutoLand] Failed to remove temporary airport config", e); }
            }
        }
    }

    private static List<Airport.Hangar> createNorthPeninsulaHangars() {
        List<Airport.Hangar> h = new ArrayList<>();
        // 10 Hardened Aircraft Shelters (HAS-01..HAS-10), doors facing North (yaw = 180)
        // Exact yellow floor centerline block centers (e.g. HAS-02 yellow_concrete at X=10856 -> center 10856.5)
        double[] xs = {10828.5, 10856.5, 10884.5, 10912.5, 10940.5, 10992.5, 11020.5, 11048.5, 11076.5, 11104.5};
        for (int i = 0; i < xs.length; i++) {
            h.add(new Airport.Hangar(String.format("HAS-%02d", i + 1), xs[i], 1297.5, 1262.0, 180.0f));
        }
        return h;
    }

    private static List<Airport> createDefaults() {
        List<Airport> list = new ArrayList<>();
        // North Peninsula Naval Air Station RWY-01:
        // East side has forest -> Land West->East (yaw = -90), Takeoff East->West (yaw = +90) toward open bay!
        Airport nas = new Airport(
                "北半岛机场 (西降/东起)",
                "runway",
                10875.0, 71.0, 1222.5,
                -90.0f,
                225.0,
                125.0,
                380.0,
                220.0,
                1
        );
        nas.taxiwayZ = 1262.0;
        nas.connectorXs = new double[]{10833.0, 10921.0, 10993.0, 11101.0};
        nas.takeoffStartX = 11101.0;
        nas.takeoffStartZ = 1222.5;
        nas.takeoffYaw = 90.0f; // East -> West (-X) away from eastern forest!
        nas.hangars = createNorthPeninsulaHangars();
        list.add(nas);
        list.add(createEastCoast());
        return list;
    }

    static Airport createEastCoast() {
        Airport east = new Airport(EAST_COAST_NAME, "runway", 13685, 69, 411.5,
                90, 410, 125, 380, 220, 1);
        east.taxiwayZ = 473;
        east.connectorXs = new double[]{13260, 13710};
        east.takeoffStartX = 13260; east.takeoffStartZ = 411.5; east.takeoffYaw = -90;
        east.runways = List.of(eastRunway("RW-N", 13250, 13720, 411.5, 45, 13685, 13260, 410, 125, 1, true),
                eastRunway("RW-S", 13305, 13695, 750, 38, 13665, 13315, 340, 145, -1, false));
        addStands(east, "H", 1, "heavy", "RW-N", 511, 555, 180, 13306,13364,13422,13480,13538,13596,13654);
        addStands(east, "QRA", 1, "qra", "RW-N", 453, 478, 0, 13742,13770,13798,13826);
        addStands(east, "SQH", 1, "standard", "RW-S", 645, 669, 0, 13300,13336,13372,13408,13444,13508,13544,13580,13616,13652);
        addStands(east, "HAS", 1, "standard", "RW-N", 518, 549, 0, 13128,13160,13192,13224);
        addStands(east, "HAS", 5, "standard", "RW-S", 580, 549, 180, 13128,13160,13192,13224);
        addStands(east, "HAS", 9, "standard", "RW-N", 528, 559, 0, 13732,13764,13796,13828);
        addStands(east, "HAS", 13, "standard", "RW-S", 590, 559, 180, 13732,13764,13796,13828);
        addStands(east, "HAS", 17, "standard", "RW-S", 648, 690, 0, 13736,13770);
        return east;
    }

    private static Airport.Runway eastRunway(String id, double minX, double maxX, double z, double width,
                                             double touchdownX, double startX, double length, double hold,
                                             int turnSide, boolean heavy) {
        Airport.Runway r = new Airport.Runway();
        r.id = id; r.heavyAllowed = heavy; r.minX = minX; r.maxX = maxX;
        r.minZ = z - width / 2; r.maxZ = z + width / 2;
        r.touchdownX = touchdownX; r.touchdownY = 69; r.touchdownZ = z; r.headingYaw = 90;
        r.runwayLength = length; r.holdAltitude = hold; r.straightLength = 380; r.patternWidth = 220;
        r.turnSide = turnSide; r.takeoffStartX = startX; r.takeoffStartZ = z; r.takeoffYaw = -90;
        return r;
    }

    private static void addStands(Airport ap, String prefix, int first, String size, String runway,
                                  double parkZ, double entryZ, float yaw, double... xs) {
        for (double x : xs) {
            Airport.Hangar h = new Airport.Hangar(String.format(java.util.Locale.ROOT, "%s-%02d", prefix, first++),
                    x, parkZ, entryZ, yaw);
            h.size = size; h.preferredRunway = runway;
            ap.hangars.add(h);
        }
    }

    public static synchronized List<Airport> getAirports() {
        return Collections.unmodifiableList(airports);
    }

    public static synchronized Airport getAirport(int index) {
        List<Airport> list = getAirports();
        if (list.isEmpty()) return null;
        if(index<0||index>=list.size())return null;int safe=index;
        return list.get(safe);
    }

    public static synchronized void addAirport(Airport airport) {
        airports.add(airport);
        save();
    }

    public static synchronized void putOrReplaceAirport(Airport airport) {
        airports.removeIf(a -> a.name != null && a.name.equals(airport.name));
        airports.add(airport);
        save();
    }

    public static synchronized Airport removeAirport(int index) {
        if (index < 0 || index >= airports.size()) return null;
        Airport removed = airports.remove(index);
        save();
        return removed;
    }
}
