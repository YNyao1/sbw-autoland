package com.yn.sbwautoland;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/**
 * Standalone local HTTP server exposing the REAL Java pathfinding, topology,
 * multi-runway scheduler, and 20Hz GroundTraffic simulation for browser visualization.
 */
public final class PathfindingWebServer {
    private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();

    private record AirportEntry(String id, String source, String description,
                                AirportConfig.Airport airport,
                                Map<String, String> standRoles) {}

    private static final Map<String, AirportEntry> CATALOG = new LinkedHashMap<>();
    private static Path webDir;
    private static Path mcConfigFile;

    public static void main(String[] args) throws Exception {
        int port = 8765;
        webDir = Path.of("d:/Gemini/sbw-autoland/tools/pathfinding-web");
        mcConfigFile = Path.of("F:/MC/.minecraft/versions/1.20.1-Forge_47.4.20/config/sbw_autoland_airports.json");
        for (int i = 0; i < args.length; i++) {
            if ("--port".equals(args[i]) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            } else if ("--web-dir".equals(args[i]) && i + 1 < args.length) {
                webDir = Path.of(args[++i]);
            } else if ("--config".equals(args[i]) && i + 1 < args.length) {
                mcConfigFile = Path.of(args[++i]);
            }
        }

        reloadCatalog();

        HttpServer server = null;
        int boundPort = port;
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", port + attempt), 0);
                boundPort = port + attempt;
                break;
            } catch (IOException ignored) {
            }
        }
        if (server == null) {
            throw new IOException("Unable to bind any port starting from " + port);
        }

        server.createContext("/", wrap(PathfindingWebServer::handleStatic));
        server.createContext("/api/airports", wrap(PathfindingWebServer::handleAirports));
        server.createContext("/api/airport", wrap(PathfindingWebServer::handleAirportDetail));
        server.createContext("/api/route", wrap(PathfindingWebServer::handleRoute));
        server.createContext("/api/simulate", wrap(PathfindingWebServer::handleSimulate));
        server.createContext("/api/reload", wrap(PathfindingWebServer::handleReload));
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("PATHFINDING_WEB_READY http://127.0.0.1:" + boundPort);
        System.out.flush();
    }

    private static synchronized void reloadCatalog() {
        CATALOG.clear();
        // 1. All 7 official testfield presets from TestFieldBuilder
        for (TestFieldBuilder.Preset preset : TestFieldBuilder.Preset.values()) {
            TestFieldBuilder.PresetSpec spec = TestFieldBuilder.createPresetSpec(preset, 0, -60, 0);
            Map<String, String> roles = new HashMap<>();
            if (spec.stands() != null) {
                for (TestFieldBuilder.StandSpec st : spec.stands()) {
                    if (st.hangar() != null && st.role() != null) {
                        roles.put(st.hangar().id, st.role().name());
                    }
                }
            }
            String id = "preset_" + preset.key;
            CATALOG.put(id, new AirportEntry(id, "测试场预设", preset.summary, spec.airport(), roles));
        }

        // 2. East Coast 39-stand strategic base
        AirportConfig.Airport east = AirportConfig.createEastCoast();
        CATALOG.put("builtin_east_coast", new AirportEntry(
                "builtin_east_coast",
                "内置基准基地",
                "东岸39机位战略空军基地（双跑道 + 多机区 + 西侧外绕环路 + 7重型位）",
                east,
                Map.of()));

        // 3. Real MC config airports (if present)
        if (mcConfigFile != null && Files.exists(mcConfigFile)) {
            try {
                String json = Files.readString(mcConfigFile, StandardCharsets.UTF_8);
                Type listType = new TypeToken<List<AirportConfig.Airport>>() {}.getType();
                List<AirportConfig.Airport> list = GSON.fromJson(json, listType);
                if (list != null) {
                    int idx = 0;
                    for (AirportConfig.Airport ap : list) {
                        idx++;
                        if (ap == null || ap.name == null) continue;
                        if (ap.taxiwayGraph() == null) continue;
                        String id = "mc_cfg_" + idx;
                        CATALOG.put(id, new AirportEntry(
                                id,
                                "MC存档配置",
                                "来自 sbw_autoland_airports.json",
                                ap,
                                Map.of()));
                    }
                }
            } catch (Exception e) {
                System.err.println("Failed to read MC config JSON: " + e.getMessage());
            }
        }
    }

    private static void handleStatic(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            sendEmpty(ex, 204);
            return;
        }
        String rawPath = ex.getRequestURI().getPath();
        if (rawPath == null || "/".equals(rawPath)) rawPath = "/index.html";
        if (rawPath.contains("..")) {
            sendJson(ex, 400, Map.of("error", "Invalid path"));
            return;
        }
        Path file = webDir.resolve(rawPath.substring(1)).normalize();
        if (!file.startsWith(webDir.normalize()) || !Files.exists(file) || Files.isDirectory(file)) {
            sendJson(ex, 404, Map.of("error", "Not found: " + rawPath));
            return;
        }
        String contentType = "application/octet-stream";
        String fn = file.getFileName().toString().toLowerCase();
        if (fn.endsWith(".html")) contentType = "text/html; charset=utf-8";
        else if (fn.endsWith(".js")) contentType = "application/javascript; charset=utf-8";
        else if (fn.endsWith(".css")) contentType = "text/css; charset=utf-8";
        else if (fn.endsWith(".json")) contentType = "application/json; charset=utf-8";
        byte[] bytes = Files.readAllBytes(file);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", contentType);
        h.set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void handleReload(HttpExchange ex) throws IOException {
        reloadCatalog();
        sendJson(ex, 200, Map.of("ok", true, "count", CATALOG.size()));
    }

    private static void handleAirports(HttpExchange ex) throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AirportEntry entry : CATALOG.values()) {
            AirportConfig.Airport ap = entry.airport();
            TaxiwayGraph graph = ap.taxiwayGraph();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", entry.id());
            m.put("name", ap.name);
            m.put("source", entry.source());
            m.put("description", entry.description());
            m.put("runwayCount", ap.runways().size());
            m.put("hangarCount", ap.hangars != null ? ap.hangars.size() : 0);
            m.put("edgeCount", graph != null ? graph.edges().size() : 0);
            out.add(m);
        }
        sendJson(ex, 200, Map.of("airports", out));
    }

    private static void handleAirportDetail(HttpExchange ex) throws IOException {
        Map<String, String> q = parseQuery(ex.getRequestURI());
        String id = q.get("id");
        AirportEntry entry = id != null ? CATALOG.get(id) : null;
        if (entry == null) {
            sendJson(ex, 404, Map.of("error", "Unknown airport id: " + id));
            return;
        }
        AirportConfig.Airport ap = entry.airport();
        TaxiwayGraph graph = ap.taxiwayGraph();
        AirportTopology topo = ap.topology();

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("id", entry.id());
        resp.put("name", ap.name);
        resp.put("source", entry.source());
        resp.put("description", entry.description());

        // Runways
        List<Map<String, Object>> runwaysOut = new ArrayList<>();
        List<RunwayTower.RunwayGeometry> geoms = new ArrayList<>();
        for (AirportConfig.Airport.Runway r : ap.runways()) {
            RunwayTower.RunwayGeometry g = RunwayTower.RunwayGeometry.from(ap, r);
            geoms.add(g);
            AirportTopology.RunwayInfo info = topo.runwayInfo(r.id);
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("id", r.id);
            rm.put("heavyAllowed", r.heavyAllowed);
            rm.put("bidirectional", g.bidirectional());
            rm.put("runwayLength", r.runwayLength);
            rm.put("usableLength", g.usableLength());
            rm.put("takeoffYaw", r.takeoffYaw);
            rm.put("headingYaw", r.headingYaw);
            rm.put("minX", r.minX);
            rm.put("maxX", r.maxX);
            rm.put("minZ", r.minZ);
            rm.put("maxZ", r.maxZ);
            rm.put("touchdownX", r.touchdownX);
            rm.put("touchdownZ", r.touchdownZ);
            rm.put("endA", Map.of("x", g.endA().startX(), "z", g.endA().startZ(), "yaw", g.endA().takeoffYaw(), "fwdX", g.endA().fwdX(), "fwdZ", g.endA().fwdZ()));
            rm.put("endB", Map.of("x", g.endB().startX(), "z", g.endB().startZ(), "yaw", g.endB().takeoffYaw(), "fwdX", g.endB().fwdX(), "fwdZ", g.endB().fwdZ()));
            if (info != null) {
                rm.put("conflictGroupId", info.conflictGroupId());
                rm.put("endAReachable", info.endAReachable());
                rm.put("endBReachable", info.endBReachable());
                rm.put("hasParallelTaxiway", info.hasParallelTaxiway());
                rm.put("backtrackOnly", info.backtrackOnly());
                rm.put("holdAltOffset", info.holdAltOffset());
            }
            if (graph != null) {
                try {
                    rm.put("rapidExitAlong", graph.findRapidExitAlong(r));
                } catch (Throwable ignored) {}
                try {
                    TaxiwayGraph.IntersectionTakeoff it = graph.findIntersectionTakeoff(r);
                    if (it != null) {
                        rm.put("intersectionTakeoff", Map.of("x", it.point().x(), "z", it.point().z(), "remainingLength", it.remainingLength()));
                    }
                } catch (Throwable ignored) {}
            }
            runwaysOut.add(rm);
        }
        resp.put("runways", runwaysOut);

        // Edges
        List<Map<String, Object>> edgesOut = new ArrayList<>();
        if (graph != null) {
            List<TaxiwayGraph.Edge> edges = graph.edges();
            for (int i = 0; i < edges.size(); i++) {
                TaxiwayGraph.Edge e = edges.get(i);
                AirportTopology.Corridor cor = topo.corridorForEdge(e);
                String crosses = topo.crossesRunwayId(e);
                Map<String, Object> em = new LinkedHashMap<>();
                em.put("index", i);
                em.put("ax", e.a().x());
                em.put("az", e.a().z());
                em.put("bx", e.b().x());
                em.put("bz", e.b().z());
                em.put("length", Math.hypot(e.b().x() - e.a().x(), e.b().z() - e.a().z()));
                em.put("preferredDirection", e.preferredDirection());
                em.put("runway", e.runway());
                em.put("standId", e.standId());
                em.put("returnWeight", e.returnWeight());
                em.put("corridorId", cor != null ? cor.id() : null);
                em.put("crossesRunwayId", crosses);
                edgesOut.add(em);
            }
        }
        resp.put("edges", edgesOut);

        // Nodes
        List<Map<String, Object>> nodesOut = new ArrayList<>();
        if (graph != null) {
            for (TaxiwayGraph.Point p : graph.points()) {
                int deg = graph.taxiwayDegree(p);
                Map<String, Object> nm = new LinkedHashMap<>();
                nm.put("x", p.x());
                nm.put("z", p.z());
                nm.put("degree", deg);
                nm.put("junction", deg >= 3);
                nodesOut.add(nm);
            }
        }
        resp.put("nodes", nodesOut);

        // Corridors
        List<Map<String, Object>> corridorsOut = new ArrayList<>();
        for (AirportTopology.Corridor c : topo.corridors()) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("id", c.id());
            cm.put("mouthX", c.mouth().x());
            cm.put("mouthZ", c.mouth().z());
            cm.put("edgeCount", c.edges().size());
            cm.put("stands", c.standDepthFromMouth());
            corridorsOut.add(cm);
        }
        resp.put("corridors", corridorsOut);

        // Hangars + connectivity probe
        List<Map<String, Object>> hangarsOut = new ArrayList<>();
        List<String> disconnected = new ArrayList<>();
        if (ap.hangars != null) {
            for (AirportConfig.Airport.Hangar h : ap.hangars) {
                AirportTopology.Corridor cor = topo.corridorForStand(h.id);
                boolean reachable = false;
                if (graph != null) {
                    TaxiwayGraph.Point start = new TaxiwayGraph.Point(h.parkX, h.parkZ);
                    for (int ri = 0; ri < ap.runways().size(); ri++) {
                        AirportConfig.Airport.Runway rw = ap.runways().get(ri);
                        RunwayTower.RunwayGeometry g = geoms.get(ri);
                        boolean heavy = "heavy".equalsIgnoreCase(h.size);
                        if (heavy && !rw.heavyAllowed) continue;
                        List<TaxiwayGraph.Point> pA = graph.route(start, new TaxiwayGraph.Point(g.endA().startX(), g.endA().startZ()), rw.id, Set.of(), Set.of());
                        if (!pA.isEmpty()) { reachable = true; break; }
                        if (g.bidirectional()) {
                            List<TaxiwayGraph.Point> pB = graph.route(start, new TaxiwayGraph.Point(g.endB().startX(), g.endB().startZ()), rw.id, Set.of(), Set.of());
                            if (!pB.isEmpty()) { reachable = true; break; }
                        }
                    }
                }
                if (!reachable) disconnected.add(h.id);
                Map<String, Object> hm = new LinkedHashMap<>();
                hm.put("id", h.id);
                hm.put("parkX", h.parkX);
                hm.put("parkZ", h.parkZ);
                hm.put("entryX", h.entryX());
                hm.put("entryZ", h.entryZ);
                hm.put("size", h.size);
                hm.put("exitYaw", h.exitYaw);
                hm.put("role", entry.standRoles().getOrDefault(h.id, "heavy".equalsIgnoreCase(h.size) ? "HEAVY" : "LIGHT"));
                hm.put("corridorId", cor != null ? cor.id() : null);
                hm.put("corridorDepth", cor != null ? cor.depthOfStand(h.id) : null);
                hm.put("reachable", reachable);
                hangarsOut.add(hm);
            }
        }
        resp.put("hangars", hangarsOut);
        resp.put("disconnectedStands", disconnected);

        sendJson(ex, 200, resp);
    }

    private static void handleRoute(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            sendEmpty(ex, 204);
            return;
        }
        JsonObject body = readJsonBody(ex);
        String airportId = body.get("airportId").getAsString();
        AirportEntry entry = CATALOG.get(airportId);
        if (entry == null) {
            sendJson(ex, 404, Map.of("error", "Unknown airport: " + airportId));
            return;
        }
        AirportConfig.Airport ap = entry.airport();
        TaxiwayGraph graph = ap.taxiwayGraph();
        AirportTopology topo = ap.topology();
        if (graph == null) {
            sendJson(ex, 400, Map.of("error", "Airport has no TaxiwayGraph"));
            return;
        }

        double fromX = body.get("fromX").getAsDouble();
        double fromZ = body.get("fromZ").getAsDouble();
        double toX = body.get("toX").getAsDouble();
        double toZ = body.get("toZ").getAsDouble();
        String targetRunway = body.has("targetRunway") && !body.get("targetRunway").isJsonNull()
                ? body.get("targetRunway").getAsString() : null;
        if (targetRunway != null && targetRunway.isBlank()) targetRunway = null;
        double initDirX = body.has("initDirX") ? body.get("initDirX").getAsDouble() : 0.0;
        double initDirZ = body.has("initDirZ") ? body.get("initDirZ").getAsDouble() : 0.0;
        boolean ignoreDirection = body.has("ignoreDirection") && body.get("ignoreDirection").getAsBoolean();

        List<TaxiwayGraph.Edge> allEdges = graph.edges();
        Set<TaxiwayGraph.Edge> occupied = new HashSet<>();
        if (body.has("occupiedEdgeIndices")) {
            for (JsonElement el : body.getAsJsonArray("occupiedEdgeIndices")) {
                int idx = el.getAsInt();
                if (idx >= 0 && idx < allEdges.size()) occupied.add(allEdges.get(idx));
            }
        }
        Set<TaxiwayGraph.Edge> excluded = new HashSet<>();
        if (body.has("excludedEdgeIndices")) {
            for (JsonElement el : body.getAsJsonArray("excludedEdgeIndices")) {
                int idx = el.getAsInt();
                if (idx >= 0 && idx < allEdges.size()) excluded.add(allEdges.get(idx));
            }
        }

        var from = new TaxiwayGraph.Point(fromX, fromZ);
        var to = new TaxiwayGraph.Point(toX, toZ);
        boolean taxiOnly = targetRunway != null && !topo.isBacktrackOnly(targetRunway) && !graph.isOnRunway(from);
        List<TaxiwayGraph.Point> path = taxiOnly
                ? graph.routeTaxiOnly(from, to, occupied, excluded, initDirX, initDirZ, ignoreDirection, Map.of())
                : graph.route(from, to, targetRunway, occupied, excluded, initDirX, initDirZ, ignoreDirection, Map.of());

        List<Map<String, Object>> pts = new ArrayList<>();
        for (TaxiwayGraph.Point p : path) {
            pts.add(Map.of("x", p.x(), "z", p.z()));
        }

        List<Map<String, Object>> segs = new ArrayList<>();
        int sharpTurns = 0;
        int rightAngleTurns = 0;
        Set<String> crossedRunways = new HashSet<>();
        Set<String> usedCorridors = new HashSet<>();
        for (int i = 1; i < path.size(); i++) {
            TaxiwayGraph.Point a = path.get(i - 1);
            TaxiwayGraph.Point b = path.get(i);
            TaxiwayGraph.Edge e = graph.edgeBetween(a, b);
            int edgeIdx = e != null ? allEdges.indexOf(e) : -1;
            String cross = e != null ? topo.crossesRunwayId(e) : null;
            AirportTopology.Corridor cor = e != null ? topo.corridorForEdge(e) : null;
            if (cross != null) crossedRunways.add(cross);
            if (cor != null) usedCorridors.add(cor.id());
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("edgeIndex", edgeIdx);
            sm.put("length", a.distance(b));
            sm.put("runway", e != null ? e.runway() : null);
            sm.put("standId", e != null ? e.standId() : null);
            sm.put("corridorId", cor != null ? cor.id() : null);
            sm.put("crossesRunwayId", cross);
            sm.put("returnWeight", e != null ? e.returnWeight() : 1.0);
            segs.add(sm);
            if (i >= 2) {
                TaxiwayGraph.Point p0 = path.get(i - 2);
                double vx1 = a.x() - p0.x(), vz1 = a.z() - p0.z();
                double vx2 = b.x() - a.x(), vz2 = b.z() - a.z();
                double l1 = Math.hypot(vx1, vz1), l2 = Math.hypot(vx2, vz2);
                if (l1 > 1e-6 && l2 > 1e-6) {
                    double dot = (vx1 * vx2 + vz1 * vz2) / (l1 * l2);
                    if (dot < -0.25) sharpTurns++;
                    else if (dot < 0.35) rightAngleTurns++;
                }
            }
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("found", !path.isEmpty());
        resp.put("path", pts);
        resp.put("totalLength", graph.pathLength(path));
        resp.put("estimatedTaxiSec", graph.pathLength(path) / MultiRunwayScheduler.TAXI_SPEED_MPS);
        resp.put("segments", segs);
        resp.put("rightAngleTurns", rightAngleTurns);
        resp.put("sharpTurns", sharpTurns);
        resp.put("crossedRunways", new ArrayList<>(crossedRunways));
        resp.put("usedCorridors", new ArrayList<>(usedCorridors));
        sendJson(ex, 200, resp);
    }

    private static final class SimPlane {
        final int id;
        final String kind; // "DEPARTURE" | "LANDING"
        final String standId; // display label (stand id for departure, L-01 -> standId for landing)
        String targetStandId;
        final boolean heavy;
        final boolean mayday;
        final String runwayId;
        final RunwayTower.RunwayEnd end;
        final String endName;
        List<TaxiwayGraph.Point> path;
        double goalX, goalZ;
        final int launchDelayTicks;
        List<Integer> departureTicks;
        final double targetYawAtEnd;
        final double endFwdX, endFwdZ;
        final double estFinishSec;
        final double plannedTaxiSec;

        // Landing-specific geometry
        final AirportConfig.Airport.Runway landingRunway;
        final ApproachStack.RingGeometry ring;
        final int ringLayer;
        final int ringSlot;
        final double exitAlong;
        double along = 0.0;
        double rolloutSpeedMpt = 1.1;

        double x, z, yaw;
        int step = 1;
        String state = "QUEUED"; // Departure: QUEUED, TAXI, WAIT_LOCK, WAIT_RADAR, WAIT_RUNWAY, PRE_POSITION, TAKEOFF, DONE, DEADLOCK
                                 // Landing: HOLDING, FINAL, ROLLOUT, TAXI_IN, WAIT_LOCK, WAIT_RADAR, DONE, DEADLOCK
        String waitReason = "";
        int waitTicks = 0;
        int totalWaitTicks = 0;
        int takeoffTicks = 0;
        int alignTicks = 0;
        double rollSpeedMpt = 0.08;
        double rollDist = 0.0;
        double altAbove = 0.0;
        double targetRollDist = 150.0;
        double rollAccel = 0.008;
        double vr = 1.52;
        double climbVy = 0.0;
        boolean runwayEntryReserved;
        boolean runwayEntryCrossed;
        boolean landingCleared = true;
        double finishSec = -1;

        SimPlane(int id, MultiRunwayScheduler.DepartureAssignment a) {
            this.id = id;
            this.kind = "DEPARTURE";
            this.standId = a.request().standId();
            this.targetStandId = a.request().standId();
            this.heavy = a.request().heavy();
            this.mayday = false;
            this.runwayId = a.runway().id;
            this.end = a.end();
            this.endName = a.end().name();
            this.path = a.route() != null ? new ArrayList<>(a.route()) : List.of();
            this.goalX = a.endGeom().startX();
            this.goalZ = a.endGeom().startZ();
            this.launchDelayTicks = Math.max(0, a.launchDelayTicks());
            this.departureTicks = a.trajectory() == null ? List.of() : a.trajectory().departureTicks();
            this.targetYawAtEnd = a.endGeom().takeoffYaw();
            this.endFwdX = a.endGeom().fwdX();
            this.endFwdZ = a.endGeom().fwdZ();
            this.estFinishSec = a.estimatedFinishSec();
            this.plannedTaxiSec = a.taxiTimeSec();
            this.landingRunway = null;
            this.ring = null;
            this.ringLayer = 0;
            this.ringSlot = 0;
            this.exitAlong = 0;
            this.x = a.request().x();
            this.z = a.request().z();
            this.yaw = a.request().stand() != null ? a.request().stand().exitYaw : 0.0;
        }

        SimPlane(int id, String callsign, AirportConfig.Airport.Hangar targetHangar, boolean heavy, boolean mayday,
                 AirportConfig.Airport.Runway rw, ApproachStack.RingGeometry ring, int ringLayer, int ringSlot,
                 double exitAlong, List<TaxiwayGraph.Point> returnPath, double plannedReturnTaxiSec) {
            this.id = id;
            this.kind = "LANDING";
            this.standId = callsign;
            this.targetStandId = targetHangar != null ? targetHangar.id : "";
            this.heavy = heavy;
            this.mayday = mayday;
            this.runwayId = rw.id;
            this.end = null;
            this.endName = "LAND→" + (targetHangar != null ? targetHangar.id : "APRON");
            this.path = returnPath != null ? new ArrayList<>(returnPath) : List.of();
            this.goalX = targetHangar != null ? targetHangar.parkX : rw.touchdownX;
            this.goalZ = targetHangar != null ? targetHangar.parkZ : rw.touchdownZ;
            this.launchDelayTicks = 0;
            this.departureTicks = List.of();
            this.targetYawAtEnd = rw.headingYaw;
            this.endFwdX = rw.fwdX();
            this.endFwdZ = rw.fwdZ();
            this.estFinishSec = plannedReturnTaxiSec;
            this.plannedTaxiSec = plannedReturnTaxiSec;
            this.landingRunway = rw;
            this.ring = ring;
            this.ringLayer = ringLayer;
            this.ringSlot = ringSlot;
            this.exitAlong = exitAlong;
            this.state = "HOLDING";
            double u = ApproachStack.targetProgress(0, ringSlot, ring.perimeter());
            double[] ac = ring.sample(u);
            double[] tan = ring.tangent(u);
            this.x = rw.touchdownX + rw.fwdX() * ac[0] + rw.sideX() * ac[1];
            this.z = rw.touchdownZ + rw.fwdZ() * ac[0] + rw.sideZ() * ac[1];
            double vx = rw.fwdX() * tan[0] + rw.sideX() * tan[1];
            double vz = rw.fwdZ() * tan[0] + rw.sideZ() * tan[1];
            this.yaw = Math.toDegrees(Math.atan2(-vx, vz));
        }

        boolean isAirborne() {
            return "HOLDING".equals(state) || "FINAL".equals(state) || "ROLLOUT".equals(state);
        }

        boolean isGroundActive() {
            return "TAXI".equals(state) || "TAXI_IN".equals(state)
                    || "WAIT_LOCK".equals(state) || "WAIT_RADAR".equals(state) || "WAIT_RUNWAY".equals(state)
                    || "WAIT_SIPP".equals(state) || "QUEUED".equals(state) || "PRE_POSITION".equals(state);
        }

        /** True whenever this aircraft is physically on the ground surface (< 6m AGL), including takeoff roll and landing rollout. */
        boolean isOnSurface() {
            return isGroundActive()
                    || "ROLLOUT".equals(state)
                    || ("TAKEOFF".equals(state) && altAbove < 6.0);
        }
    }

    private static final Object SIM_LOCK = new Object();

    private static void handleSimulate(HttpExchange ex) throws IOException {
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            sendEmpty(ex, 204);
            return;
        }
        JsonObject body = readJsonBody(ex);
        String airportId = body.get("airportId").getAsString();
        AirportEntry entry = CATALOG.get(airportId);
        if (entry == null) {
            sendJson(ex, 404, Map.of("error", "Unknown airport: " + airportId));
            return;
        }
        AirportConfig.Airport ap = entry.airport();
        TaxiwayGraph graph = ap.taxiwayGraph();
        AirportTopology topo = ap.topology();
        boolean extremeMode = body.has("extremeMode") && body.get("extremeMode").getAsBoolean();
        int maxSimSeconds = body.has("maxSimSeconds") ? Math.min(1200, Math.max(30, body.get("maxSimSeconds").getAsInt())) : 600;
        int landingCount = body.has("landingCount") ? Math.min(30, Math.max(0, body.get("landingCount").getAsInt())) : 0;
        int landingMaydayCount = body.has("landingMaydayCount")
                ? Math.min(landingCount, Math.max(0, body.get("landingMaydayCount").getAsInt())) : 0;

        boolean hasExplicitStandIds = body.has("standIds") && body.get("standIds").isJsonArray();
        Set<String> selectedStands = new HashSet<>();
        if (hasExplicitStandIds) {
            for (JsonElement el : body.getAsJsonArray("standIds")) {
                selectedStands.add(el.getAsString());
            }
        }

        List<MultiRunwayScheduler.DepartureRequest> reqs = new ArrayList<>();
        if (ap.hangars != null) {
            int idx = 0;
            for (AirportConfig.Airport.Hangar h : ap.hangars) {
                if (hasExplicitStandIds && !selectedStands.contains(h.id)) continue;
                boolean heavy = "heavy".equalsIgnoreCase(h.size)
                        || "HEAVY".equals(entry.standRoles().get(h.id));
                reqs.add(new MultiRunwayScheduler.DepartureRequest(idx++, h.id, h.parkX, h.parkZ, heavy, h));
            }
        }

        MultiRunwayScheduler.WavePlan plan = reqs.isEmpty()
                ? new MultiRunwayScheduler.WavePlan(List.of(), List.of())
                : MultiRunwayScheduler.planDepartureWave(ap, reqs, Map.of(), Map.of(), extremeMode);

        // Prepare departure planes
        List<Map<String, Object>> assignmentsOut = new ArrayList<>();
        List<SimPlane> planes = new ArrayList<>();
        Map<String, Integer> depCountByRunway = new HashMap<>();
        int nextId = 1;
        for (MultiRunwayScheduler.DepartureAssignment a : plan.assignments()) {
            SimPlane sp = new SimPlane(nextId++, a);
            planes.add(sp);
            depCountByRunway.merge(sp.runwayId, 1, Integer::sum);
            List<Map<String, Object>> rpts = new ArrayList<>();
            if (a.route() != null) {
                for (TaxiwayGraph.Point p : a.route()) rpts.add(Map.of("x", p.x(), "z", p.z()));
            }
            Map<String, Object> am = new LinkedHashMap<>();
            am.put("planeId", sp.id);
            am.put("kind", sp.kind);
            am.put("standId", sp.standId);
            am.put("targetStandId", sp.targetStandId);
            am.put("heavy", sp.heavy);
            am.put("mayday", false);
            am.put("runwayId", sp.runwayId);
            am.put("end", sp.endName);
            am.put("plannedTaxiSec", sp.plannedTaxiSec);
            am.put("estFinishSec", sp.estFinishSec);
            am.put("launchDelayTicks", sp.launchDelayTicks);
            am.put("departureTicks", sp.departureTicks);
            am.put("route", rpts);
            assignmentsOut.add(am);
        }

        List<String> unroutableIds = new ArrayList<>();
        for (MultiRunwayScheduler.DepartureRequest u : plan.unroutable()) {
            unroutableIds.add(u.standId());
        }

        // Prepare landing planes using REAL MultiRunwayScheduler.selectLandingRunway + ApproachStack + TaxiwayGraph
        List<Map<String, Object>> approachRingsOut = new ArrayList<>();
        Map<String, Integer> holdingStackByRunway = new HashMap<>();
        if (landingCount > 0 && ap.hangars != null && !ap.hangars.isEmpty()) {
            // Prefer idle stands first, then cycle through all stands
            List<AirportConfig.Airport.Hangar> standPool = new ArrayList<>();
            for (AirportConfig.Airport.Hangar h : ap.hangars) {
                if (!selectedStands.contains(h.id)) standPool.add(h);
            }
            for (AirportConfig.Airport.Hangar h : ap.hangars) {
                if (selectedStands.contains(h.id)) standPool.add(h);
            }

            Set<String> emittedRingKeys = new HashSet<>();
            for (int li = 0; li < landingCount; li++) {
                AirportConfig.Airport.Hangar targetHangar = standPool.get(li % standPool.size());
                boolean heavy = "heavy".equalsIgnoreCase(targetHangar.size)
                        || "HEAVY".equals(entry.standRoles().get(targetHangar.id));
                boolean isMayday = li < landingMaydayCount;
                String callsign = (isMayday ? "MD-" : "L-") + String.format("%02d", li + 1);

                List<MultiRunwayScheduler.LandingRunwayStatus> statuses = new ArrayList<>();
                for (AirportConfig.Airport.Runway rw : ap.runways()) {
                    int depQ = depCountByRunway.getOrDefault(rw.id, 0);
                    int holdQ = holdingStackByRunway.getOrDefault(rw.id, 0);
                    statuses.add(new MultiRunwayScheduler.LandingRunwayStatus(
                            rw, depQ > 0, holdQ, depQ, false, false));
                }
                AirportConfig.Airport.Runway chosenRw = MultiRunwayScheduler.selectLandingRunway(
                        ap, statuses, heavy, isMayday, targetHangar);
                if (chosenRw == null) {
                    unroutableIds.add(callsign + "→" + targetHangar.id);
                    continue;
                }

                int stackIdx = holdingStackByRunway.getOrDefault(chosenRw.id, 0);
                holdingStackByRunway.put(chosenRw.id, stackIdx + 1);
                int ringLayer = stackIdx / ApproachStack.RING_CAPACITY;
                int ringSlot = stackIdx % ApproachStack.RING_CAPACITY;

                double retAlong = graph != null ? graph.findRapidExitAlong(chosenRw) : -1.0;
                boolean hasRet = retAlong > 0;
                double exitAlong = graph != null ? graph.findBestExitAlong(chosenRw) : chosenRw.runwayLength * 0.72;
                ApproachStack.RingGeometry ring = ApproachStack.buildRing(chosenRw, hasRet, extremeMode, ringLayer);

                String ringKey = chosenRw.id + "#" + ringLayer;
                if (emittedRingKeys.add(ringKey)) {
                    List<Map<String, Object>> ringPts = new ArrayList<>();
                    int samples = 64;
                    for (int s = 0; s < samples; s++) {
                        double[] ac = ring.sample((double) s / samples);
                        double wx = chosenRw.touchdownX + chosenRw.fwdX() * ac[0] + chosenRw.sideX() * ac[1];
                        double wz = chosenRw.touchdownZ + chosenRw.fwdZ() * ac[0] + chosenRw.sideZ() * ac[1];
                        ringPts.add(Map.of("x", Math.round(wx * 10.0) / 10.0, "z", Math.round(wz * 10.0) / 10.0));
                    }
                    approachRingsOut.add(Map.of(
                            "runwayId", chosenRw.id,
                            "layer", ringLayer,
                            "points", ringPts));
                }

                // Compute real return taxi path from runway exit to target hangar park position (taxiway-only unless backtrack)
                double exitX = chosenRw.touchdownX + chosenRw.fwdX() * exitAlong;
                double exitZ = chosenRw.touchdownZ + chosenRw.fwdZ() * exitAlong;
                List<TaxiwayGraph.Point> returnPath = List.of();
                if (graph != null) {
                    TaxiwayGraph.Point fromPt = new TaxiwayGraph.Point(exitX, exitZ);
                    TaxiwayGraph.Point toPt = new TaxiwayGraph.Point(targetHangar.parkX, targetHangar.parkZ);
                    if (!topo.isBacktrackOnly(chosenRw.id)) {
                        returnPath = graph.routeTaxiOnly(fromPt, toPt, Set.of(), Set.of(),
                                chosenRw.fwdX(), chosenRw.fwdZ(), false, Map.of());
                    }
                    if (returnPath.size() < 2) {
                        returnPath = graph.route(fromPt, toPt, chosenRw.id, Set.of(), Set.of(),
                                chosenRw.fwdX(), chosenRw.fwdZ(), false, Map.of());
                    }
                }
                double returnTaxiSec = graph != null ? graph.pathLength(returnPath) / MultiRunwayScheduler.TAXI_SPEED_MPS : 0.0;
                if (returnPath.size() < 2) {
                    unroutableIds.add(callsign + "→" + targetHangar.id);
                    continue;
                }

                SimPlane lp = new SimPlane(nextId++, callsign, targetHangar, heavy, isMayday,
                        chosenRw, ring, ringLayer, ringSlot, exitAlong, returnPath, returnTaxiSec);
                planes.add(lp);

                List<Map<String, Object>> rpts = new ArrayList<>();
                for (TaxiwayGraph.Point p : returnPath) rpts.add(Map.of("x", p.x(), "z", p.z()));
                Map<String, Object> am = new LinkedHashMap<>();
                am.put("planeId", lp.id);
                am.put("kind", lp.kind);
                am.put("standId", lp.standId);
                am.put("targetStandId", lp.targetStandId);
                am.put("heavy", lp.heavy);
                am.put("mayday", lp.mayday);
                am.put("runwayId", lp.runwayId);
                am.put("end", lp.endName);
                am.put("ringLayer", ringLayer);
                am.put("ringSlot", ringSlot);
                am.put("plannedTaxiSec", lp.plannedTaxiSec);
                am.put("estFinishSec", lp.estFinishSec);
                am.put("launchDelayTicks", 0);
                am.put("route", rpts);
                assignmentsOut.add(am);
            }
        }

        // Run 20Hz deterministic simulation using REAL AirportTopology.GroundTraffic + REAL RunwayTower
        List<Map<String, Object>> frames = new ArrayList<>();
        List<Map<String, Object>> events = new ArrayList<>();
        Set<String> reportedClosePairs = new HashSet<>();
        Set<String> reportedIncursions = new HashSet<>();

        int maxTicks = maxSimSeconds * 20;
        int sampleEveryTicks = 4; // 5Hz snapshots for smooth playback
        int doneCount = 0;
        double actualMakespanSec = 0.0;
        double minSeparation = Double.POSITIVE_INFINITY;

        synchronized (SIM_LOCK) {
        boolean prevExtreme = RunwayTower.isExtremeMode();
        RunwayTower.setExtremeMode(extremeMode);
        RunwayTower.clearAll();
        Object simLevelKey = new Object();
        AirportTopology.GroundTraffic traffic = new AirportTopology.GroundTraffic(simLevelKey, ap);
        Map<String, RunwayTower> towers = new HashMap<>();
        for (var runway : ap.runways()) {
            towers.put(runway.id, RunwayTower.get(simLevelKey, ap, runway));
        }

        try {
        for (int tick = 0; tick <= maxTicks; tick++) {
            double simSec = tick / 20.0;
            doneCount = 0;
            for (RunwayTower t : towers.values()) {
                t.setClockTick(tick);
            }

            // Count remaining departures, active landings, surface return congestion (Arrival Metering), and MAYDAY flow
            Map<String, Integer> activeDepsByRunway = new HashMap<>();
            Map<String, Boolean> landingActiveByRunway = new HashMap<>();
            Set<String> outboundCorridors = new HashSet<>();
            Map<String, Integer> inboundCountByCorridor = new HashMap<>();
            int congestedReturnCount = 0;
            Map<TaxiwayGraph.Edge, Integer> liveGroundFlow = new HashMap<>();
            Map<TaxiwayGraph.Edge, Integer> activeDepTaxiFlow = new HashMap<>();
            Map<TaxiwayGraph.Edge, Integer> maydayReturnFlow = new HashMap<>();
            for (SimPlane p : planes) {
                if ("DEPARTURE".equals(p.kind) && !"DONE".equals(p.state)) {
                    activeDepsByRunway.merge(p.runwayId, 1, Integer::sum);
                    AirportTopology.Corridor sc = topo.corridorForStand(p.standId);
                    if (sc != null && !"TAKEOFF".equals(p.state)) outboundCorridors.add(sc.id());
                    if (graph != null && p.isGroundActive() && !"QUEUED".equals(p.state) && p.step < p.path.size()) {
                        for (var de : graph.directedTrunkEdges(p.path.subList(Math.max(0, p.step - 1), p.path.size()))) {
                            activeDepTaxiFlow.merge(de.edge(), de.forward() ? 1 : -1, (a, b) -> a.equals(b) ? a : 0);
                        }
                    }
                } else if ("LANDING".equals(p.kind)) {
                    if ("FINAL".equals(p.state) || "ROLLOUT".equals(p.state)) {
                        landingActiveByRunway.put(p.runwayId, true);
                    }
                    if (!"HOLDING".equals(p.state) && !"DONE".equals(p.state)) {
                        AirportTopology.Corridor tc = topo.corridorForStand(p.targetStandId);
                        if (tc != null) inboundCountByCorridor.merge(tc.id(), 1, Integer::sum);
                        if ("WAIT_LOCK".equals(p.state) || "WAIT_RADAR".equals(p.state)) {
                            congestedReturnCount++;
                        }
                    }
                    if (p.mayday && graph != null && p.path.size() >= 2
                            && ("FINAL".equals(p.state) || "ROLLOUT".equals(p.state) || "TAXI_IN".equals(p.state)
                            || "WAIT_LOCK".equals(p.state) || "WAIT_RADAR".equals(p.state) || "WAIT_RUNWAY".equals(p.state))) {
                        int fromIdx = ("FINAL".equals(p.state) || "ROLLOUT".equals(p.state)) ? 0 : Math.max(0, p.step - 1);
                        for (var de : graph.directedTrunkEdges(p.path.subList(fromIdx, p.path.size()))) {
                            maydayReturnFlow.merge(de.edge(), de.forward() ? 1 : -1, (a, b) -> a.equals(b) ? a : 0);
                        }
                    }
                }
                if (graph != null && p.path.size() >= 2
                        && ((p.isGroundActive() && !"QUEUED".equals(p.state) && p.step < p.path.size())
                            || "FINAL".equals(p.state) || "ROLLOUT".equals(p.state))) {
                    int fromIdx = ("FINAL".equals(p.state) || "ROLLOUT".equals(p.state)) ? 0 : Math.max(0, p.step - 1);
                    for (var de : graph.directedTrunkEdges(p.path.subList(fromIdx, p.path.size()))) {
                        liveGroundFlow.merge(de.edge(), de.forward() ? 1 : -1, (a, b) -> a.equals(b) ? a : 0);
                    }
                }
            }

            // Track physically occupied/claimed stands so no landing jet EVER taxis into an occupied stand!
            Set<String> occupiedStands = new HashSet<>();
            for (SimPlane p : planes) {
                if ("DEPARTURE".equals(p.kind) && !"DONE".equals(p.state) && !"TAKEOFF".equals(p.state)) {
                    if ("QUEUED".equals(p.state)) {
                        occupiedStands.add(p.standId);
                    } else if (ap.hangars != null) {
                        for (AirportConfig.Airport.Hangar h : ap.hangars) {
                            if (p.standId.equals(h.id) && Math.hypot(p.x - h.parkX, p.z - h.parkZ) < 22.0) {
                                occupiedStands.add(h.id);
                                break;
                            }
                        }
                    }
                } else if ("LANDING".equals(p.kind) && !"HOLDING".equals(p.state) && !"DONE".equals(p.state)
                        && p.targetStandId != null && !p.targetStandId.isEmpty()) {
                    occupiedStands.add(p.targetStandId);
                }
            }
            boolean hasAnyVacantStand = ap.hangars != null && ap.hangars.stream().anyMatch(h -> !occupiedStands.contains(h.id));

            // Release holding landing planes when runway & target corridor are in RECOVERY_WAVE (or MAYDAY preemption)
            for (AirportConfig.Airport.Runway rw : ap.runways()) {
                RunwayTower tower = towers.get(rw.id);
                boolean hasRet = graph != null && graph.findRapidExitAlong(rw) > 0;
                if (Boolean.TRUE.equals(landingActiveByRunway.get(rw.id))) continue;

                boolean hasDepQueue = activeDepsByRunway.getOrDefault(rw.id, 0) > 0;
                SimPlane candidate = null;
                for (SimPlane p : planes) {
                    if (!"LANDING".equals(p.kind) || !"HOLDING".equals(p.state)) continue;
                    if (!rw.id.equals(p.runwayId)) continue;
                    if (!p.mayday) {
                        if (hasDepQueue) continue; // LAUNCH_WAVE priority on this runway
                        if (congestedReturnCount > 0) continue; // NASA ATD-2 Surface Congestion Metering: pause new landings while return taxiways are queued
                        if (!hasAnyVacantStand && ap.hangars != null && ap.hangars.size() >= landingCount) continue;
                        AirportTopology.Corridor targetCor = topo.corridorForStand(p.targetStandId);
                        if (targetCor != null && outboundCorridors.contains(targetCor.id())) continue;
                        if (targetCor != null && inboundCountByCorridor.getOrDefault(targetCor.id(), 0) >= 2) continue;
                        // Avoid releasing non-MAYDAY return traffic head-on into an active opposite-direction flow
                        boolean opposesActiveFlow = false;
                        if (graph != null && !liveGroundFlow.isEmpty() && p.path.size() >= 2) {
                            for (var de : graph.directedTrunkEdges(p.path)) {
                                Integer f = liveGroundFlow.get(de.edge());
                                if (f != null && f != 0 && f == (de.forward() ? -1 : 1)) {
                                    opposesActiveFlow = true;
                                    break;
                                }
                            }
                        }
                        if (opposesActiveFlow) continue;
                        // Corridor inbound ordering (deepest stand first so shallow stand never blocks deeper inbound jet)
                        if (targetCor != null) {
                            double myDepth = targetCor.depthOfStand(p.targetStandId);
                            boolean deeperWaiting = false;
                            for (SimPlane other : planes) {
                                if (other == p || !"LANDING".equals(other.kind) || !"HOLDING".equals(other.state)) continue;
                                AirportTopology.Corridor oc = topo.corridorForStand(other.targetStandId);
                                if (oc == targetCor && targetCor.depthOfStand(other.targetStandId) > myDepth + 1.0) {
                                    deeperWaiting = true;
                                    break;
                                }
                            }
                            if (deeperWaiting) continue;
                        }
                    }
                    if (candidate == null
                            || (p.mayday && !candidate.mayday)
                            || (p.mayday == candidate.mayday && (p.ringLayer < candidate.ringLayer
                                || (p.ringLayer == candidate.ringLayer && p.ringSlot < candidate.ringSlot)))) {
                        candidate = p;
                    }
                }
                if (candidate != null && (candidate.mayday || tower.canPushNextRecovery(tick, hasRet, extremeMode))
                        && tower.activeLanding() == null && !tower.isConflictGroupOccupiedByOther()
                        && (candidate.mayday || tower.isRunwayEmptyOfTakeoffs())) {
                    candidate.state = "FINAL";
                    candidate.along = -240.0;
                    candidate.waitReason = "";
                    candidate.waitTicks = 0;
                    tower.markRecoveryPushed(tick);
                    double etaSec = Math.abs(candidate.along) / (1.25 * 20.0);
                    tower.updateLandingApproach(candidate.id, etaSec, true, false, 0.0, candidate.mayday, false);
                    landingActiveByRunway.put(rw.id, true);
                }
            }

            for (SimPlane p : planes) {
                if ("DONE".equals(p.state)) {
                    doneCount++;
                    continue;
                }

                // ----- LANDING AIRBORNE PHASES -----
                if ("LANDING".equals(p.kind) && p.isAirborne()) {
                    AirportConfig.Airport.Runway rw = p.landingRunway;
                    RunwayTower landTower = towers.get(rw.id);
                    if ("HOLDING".equals(p.state)) {
                        double u = ApproachStack.targetProgress(tick, p.ringSlot, p.ring.perimeter());
                        double[] ac = p.ring.sample(u);
                        double[] tan = p.ring.tangent(u);
                        p.x = rw.touchdownX + rw.fwdX() * ac[0] + rw.sideX() * ac[1];
                        p.z = rw.touchdownZ + rw.fwdZ() * ac[0] + rw.sideZ() * ac[1];
                        double vx = rw.fwdX() * tan[0] + rw.sideX() * tan[1];
                        double vz = rw.fwdZ() * tan[0] + rw.sideZ() * tan[1];
                        p.yaw = Math.toDegrees(Math.atan2(-vx, vz));
                        p.waitReason = "五边环 R" + p.ringLayer + " 盘旋待命";
                        continue;
                    }
                    if ("FINAL".equals(p.state)) {
                        p.along += 1.25; // ~25 m/s approach speed
                        p.x = rw.touchdownX + rw.fwdX() * p.along;
                        p.z = rw.touchdownZ + rw.fwdZ() * p.along;
                        p.yaw = rw.headingYaw;
                        double etaSec = Math.max(0.0, -p.along) / (1.25 * 20.0);
                        landTower.updateLandingApproach(p.id, etaSec, true, false, 0.0, p.mayday, false);
                        if (p.along >= 0.0) {
                            p.state = "ROLLOUT";
                            p.rolloutSpeedMpt = 1.15;
                            landTower.updateLandingApproach(p.id, 0.0, true, true, 0.0, p.mayday, false);
                        }
                        continue;
                    }
                    if ("ROLLOUT".equals(p.state)) {
                        // Constant deceleration to taxi speed right at exitAlong (交接17 IV.C.3)
                        double rem = Math.max(5.0, p.exitAlong - p.along);
                        double vTaxi = MultiRunwayScheduler.TAXI_SPEED_MPS / 20.0;
                        double decel = Math.max(0.002, (p.rolloutSpeedMpt * p.rolloutSpeedMpt - vTaxi * vTaxi) / (2.0 * rem));
                        p.rolloutSpeedMpt = Math.max(vTaxi, p.rolloutSpeedMpt - decel);
                        p.along += p.rolloutSpeedMpt;
                        p.x = rw.touchdownX + rw.fwdX() * p.along;
                        p.z = rw.touchdownZ + rw.fwdZ() * p.along;
                        p.yaw = rw.headingYaw;
                        landTower.updateLandingApproach(p.id, 0.0, true, true, p.along, p.mayday, false);
                        if (p.along >= p.exitAlong) {
                            p.state = "TAXI_IN";
                            p.landingCleared = false;
                            // RHCR Rolling-Horizon return routing: build live SIPP reservation table + MAYDAY conflict-free stand diversion
                            if (graph != null) {
                                double exX = rw.touchdownX + rw.fwdX() * p.exitAlong;
                                double exZ = rw.touchdownZ + rw.fwdZ() * p.exitAlong;
                                TaxiwayGraph.Point exPt = new TaxiwayGraph.Point(exX, exZ);
                                // Dynamically reassign target stand whenever the statically assigned stand is physically
                                // occupied by a still-parked departure / another landed jet, OR (for MAYDAY) conflicts
                                // with active/queued outbound departure flow!
                                if (ap.hangars != null) {
                                    Map<TaxiwayGraph.Edge, Integer> fullOutboundFlow = new HashMap<>(liveGroundFlow);
                                    for (SimPlane other : planes) {
                                        if ("DEPARTURE".equals(other.kind) && !"DONE".equals(other.state) && !"TAKEOFF".equals(other.state)
                                                && other.path.size() >= 2) {
                                            int fromIdx = "QUEUED".equals(other.state) ? 0 : Math.max(0, other.step - 1);
                                            for (var de : graph.directedTrunkEdges(other.path.subList(fromIdx, other.path.size()))) {
                                                fullOutboundFlow.merge(de.edge(), de.forward() ? 1 : -1, (a, b) -> a.equals(b) ? a : 0);
                                            }
                                        }
                                    }
                                    boolean origOccupied = false;
                                    for (SimPlane other : planes) {
                                        if (other == p) continue;
                                        if ("DEPARTURE".equals(other.kind) && !"DONE".equals(other.state) && !"TAKEOFF".equals(other.state)
                                                && p.targetStandId.equals(other.standId)) {
                                            if ("QUEUED".equals(other.state) || Math.hypot(other.x - p.goalX, other.z - p.goalZ) < 25.0) {
                                                origOccupied = true;
                                                break;
                                            }
                                        }
                                        if ("LANDING".equals(other.kind) && !"HOLDING".equals(other.state) && !"DONE".equals(other.state)
                                                && p.targetStandId.equals(other.targetStandId)) {
                                            origOccupied = true;
                                            break;
                                        }
                                    }
                                    AirportTopology.Corridor origCor = topo.corridorForStand(p.targetStandId);
                                    boolean origConflicted = origOccupied || (origCor != null && outboundCorridors.contains(origCor.id()));
                                    if (!origConflicted && p.mayday && !fullOutboundFlow.isEmpty() && p.path.size() >= 2) {
                                        for (var de : graph.directedTrunkEdges(p.path)) {
                                            Integer f = fullOutboundFlow.get(de.edge());
                                            if (f != null && f != 0 && f == (de.forward() ? -1 : 1)) {
                                                origConflicted = true;
                                                break;
                                            }
                                        }
                                    }
                                    if (origConflicted) {
                                        AirportConfig.Airport.Hangar bestSafe = null;
                                        double bestScore = Double.POSITIVE_INFINITY;
                                        for (AirportConfig.Airport.Hangar cand : ap.hangars) {
                                            if (p.heavy && !"heavy".equalsIgnoreCase(cand.size)) continue;
                                            AirportTopology.Corridor cc = topo.corridorForStand(cand.id);
                                            if (cc != null && outboundCorridors.contains(cc.id())) continue;
                                            boolean standBusy = false;
                                            for (SimPlane other : planes) {
                                                if (other == p) continue;
                                                if ("DEPARTURE".equals(other.kind) && !"DONE".equals(other.state) && !"TAKEOFF".equals(other.state)
                                                        && cand.id.equals(other.standId)) {
                                                    if ("QUEUED".equals(other.state) || Math.hypot(other.x - cand.parkX, other.z - cand.parkZ) < 25.0) {
                                                        standBusy = true; break;
                                                    }
                                                }
                                                if ("LANDING".equals(other.kind) && !"HOLDING".equals(other.state) && !"DONE".equals(other.state)
                                                        && cand.id.equals(other.targetStandId)) {
                                                    standBusy = true; break;
                                                }
                                            }
                                            if (standBusy) continue;
                                            List<TaxiwayGraph.Point> testPath = !topo.isBacktrackOnly(rw.id)
                                                    ? graph.routeTaxiOnly(exPt, new TaxiwayGraph.Point(cand.parkX, cand.parkZ),
                                                            Set.of(), Set.of(), rw.fwdX(), rw.fwdZ(), false, fullOutboundFlow)
                                                    : graph.route(exPt, new TaxiwayGraph.Point(cand.parkX, cand.parkZ),
                                                            rw.id, Set.of(), Set.of(), rw.fwdX(), rw.fwdZ(), false, fullOutboundFlow);
                                            if (testPath.size() < 2) continue;
                                            boolean opp = false;
                                            for (var de : graph.directedTrunkEdges(testPath)) {
                                                Integer f = fullOutboundFlow.get(de.edge());
                                                if (f != null && f != 0 && f == (de.forward() ? -1 : 1)) { opp = true; break; }
                                            }
                                            // Strongly prefer flow-compatible vacant stand, otherwise take nearest vacant stand
                                            double score = graph.pathLength(testPath) + (opp ? 5000.0 : 0.0);
                                            if (score < bestScore) {
                                                bestScore = score;
                                                bestSafe = cand;
                                            }
                                        }
                                        if (bestSafe != null) {
                                            p.targetStandId = bestSafe.id;
                                            p.goalX = bestSafe.parkX;
                                            p.goalZ = bestSafe.parkZ;
                                            occupiedStands.add(bestSafe.id);
                                        }
                                    }
                                }
                                // Build live ReservationTable from all active ground traffic (RHCR)
                                SippTaxiPlanner.ReservationTable liveTable = new SippTaxiPlanner.ReservationTable();
                                for (SimPlane other : planes) {
                                    if (other == p || !other.isGroundActive() || "QUEUED".equals(other.state)) continue;
                                    if (other.path.size() < 2) continue;
                                    liveTable.reserveActivePath(graph, other.path, other.step,
                                            new TaxiwayGraph.Point(other.x, other.z), 0.0,
                                            other.departureTicks, tick, 0.0);
                                }
                                TaxiwayGraph.Point goalPt = new TaxiwayGraph.Point(p.goalX, p.goalZ);
                                SippTaxiPlanner.Plan sippReturn = SippTaxiPlanner.plan(graph, exPt, goalPt,
                                        rw.id, !topo.isBacktrackOnly(rw.id), rw.fwdX(), rw.fwdZ(),
                                        liveTable, 0.0, 0.0, Map.of());
                                if (sippReturn != null && sippReturn.path().size() >= 2) {
                                    p.path = new ArrayList<>(sippReturn.path());
                                } else {
                                    List<TaxiwayGraph.Point> dyn = !topo.isBacktrackOnly(rw.id)
                                            ? graph.routeTaxiOnly(exPt, goalPt, Set.of(), Set.of(),
                                                    rw.fwdX(), rw.fwdZ(), false, liveGroundFlow)
                                            : List.of();
                                    if (dyn.size() < 2) {
                                        dyn = graph.route(exPt, goalPt, rw.id, Set.of(), Set.of(),
                                                rw.fwdX(), rw.fwdZ(), false, liveGroundFlow);
                                    }
                                    if (dyn.size() >= 2) {
                                        p.path = new ArrayList<>(dyn);
                                    }
                                }
                            }
                            p.step = 1;
                            if (!p.path.isEmpty()) {
                                p.x = p.path.get(0).x();
                                p.z = p.path.get(0).z();
                            }
                            // NASA IADS ROT redline: keep landing lock active (vacating=true) until aircraft physically clears runway!
                            landTower.updateLandingApproach(p.id, 0.0, true, true, p.along, p.mayday, true);
                        }
                        continue;
                    }
                }

                // ----- GROUND PHASES (DEPARTURE & LANDING TAXI_IN) -----
                if (p.path.size() < 2) {
                    p.state = "DEADLOCK";
                    p.waitReason = "空路径";
                    continue;
                }
                if ("DEPARTURE".equals(p.kind) && (tick < p.launchDelayTicks || "QUEUED".equals(p.state))) {
                    boolean holdForMayday = false;
                    if (tick >= p.launchDelayTicks && !maydayReturnFlow.isEmpty() && graph != null && p.path.size() >= 2) {
                        for (var de : graph.directedTrunkEdges(p.path)) {
                            Integer mf = maydayReturnFlow.get(de.edge());
                            if (mf != null && mf != 0 && mf == (de.forward() ? -1 : 1)) {
                                holdForMayday = true;
                                break;
                            }
                        }
                    }
                    if (tick < p.launchDelayTicks || holdForMayday) {
                        p.state = "QUEUED";
                        p.waitReason = holdForMayday ? "机位暂缓推出（让行 MAYDAY 回库）" : "发车延迟";
                        continue;
                    }
                }
                if ("TAKEOFF".equals(p.state)) {
                    p.takeoffTicks++;
                    if (p.rollDist < p.targetRollDist && p.rollSpeedMpt < p.vr) {
                        p.rollSpeedMpt = Math.min(p.vr, p.rollSpeedMpt + p.rollAccel);
                    } else {
                        p.climbVy = Math.min(0.26, p.climbVy + 0.015);
                        p.altAbove += p.climbVy;
                    }
                    p.rollDist += p.rollSpeedMpt;
                    p.x += p.endFwdX * p.rollSpeedMpt;
                    p.z += p.endFwdZ * p.rollSpeedMpt;
                    p.yaw = p.targetYawAtEnd;
                    boolean extremeLiftoffReady = p.rollSpeedMpt >= p.vr && p.climbVy > 0.08;
                    RunwayTower depTower = towers.get(p.runwayId);
                    depTower.updateTakeoffProgress(p.id, p.rollDist, p.altAbove, true, extremeLiftoffReady);
                    if (p.altAbove >= RunwayTower.CLEARANCE_ALTITUDE) {
                        depTower.releaseAircraft(p.id);
                        p.state = "DONE";
                        p.finishSec = simSec;
                        actualMakespanSec = Math.max(actualMakespanSec, simSec);
                        traffic.release(p.id);
                    }
                    continue;
                }

                // Check if reached destination of ground path
                if (p.step >= p.path.size()) {
                    if ("LANDING".equals(p.kind)) {
                        if (!p.landingCleared && p.landingRunway != null) {
                            towers.get(p.landingRunway.id).clearLanding(p.id);
                            p.landingCleared = true;
                        }
                        p.state = "DONE";
                        p.finishSec = simSec;
                        actualMakespanSec = Math.max(actualMakespanSec, simSec);
                        traffic.release(p.id);
                        continue;
                    }
                    RunwayTower depTower = towers.get(p.runwayId);
                    if (!p.runwayEntryReserved) {
                        depTower.reportWaitingAtHoldShort(p.end);
                        if (!depTower.claimRunwayEntry(p.id, p.end, p.heavy, false)) {
                            p.state = "WAIT_RUNWAY";
                            p.waitReason = "等待塔台许可进跑道 (" + p.runwayId + ")";
                            p.waitTicks++;
                            p.totalWaitTicks++;
                            continue;
                        }
                        p.runwayEntryReserved = true;
                        p.runwayEntryCrossed = true;
                    }
                    p.yaw = p.targetYawAtEnd;
                    if (p.alignTicks < 20) {
                        p.alignTicks++;
                        p.state = "PRE_POSITION";
                        p.waitReason = "跑道预落位对齐 (" + p.runwayId + " " + p.endName + ")";
                        continue;
                    }
                    if (depTower.canStartTakeoffRoll(p.id, false)) {
                        p.state = "TAKEOFF";
                        p.waitReason = "";
                        p.waitTicks = 0;
                        p.takeoffTicks = 0;
                        p.rollDist = 0.0;
                        p.altAbove = 0.0;
                        p.climbVy = 0.0;
                        p.vr = p.heavy ? 1.38 : 1.52;
                        p.targetRollDist = RunwayTower.computeTargetRollDist(depTower.geometry().usableLength(), p.heavy);
                        p.rollSpeedMpt = 0.08;
                        p.rollAccel = Math.max(0.0035, Math.min(0.011, (p.vr * p.vr - 0.08 * 0.08) / (2.0 * p.targetRollDist)));
                        traffic.release(p.id);
                        p.runwayEntryReserved = false;
                        p.runwayEntryCrossed = false;
                        depTower.beginTakeoffRoll(p.id, p.end, p.targetRollDist, p.heavy);
                    } else {
                        p.state = "PRE_POSITION";
                        p.waitReason = "跑道预落位待命 (" + p.runwayId + " " + p.endName + ")";
                    }
                    continue;
                }

                TaxiwayGraph.Point pos = new TaxiwayGraph.Point(p.x, p.z);
                boolean isDep = "DEPARTURE".equals(p.kind);
                RunwayTower depTower = isDep ? towers.get(p.runwayId) : null;
                if (isDep && p.step > 0 && p.step <= p.departureTicks.size()
                        && p.departureTicks.get(p.step - 1) > 0 && tick < p.departureTicks.get(p.step - 1)) {
                    if (p.runwayEntryReserved && !p.runwayEntryCrossed && depTower != null) {
                        depTower.releaseAircraft(p.id);
                        p.runwayEntryReserved = false;
                    }
                    p.state = "WAIT_SIPP";
                    p.waitReason = "SIPP 预约时窗";
                    p.totalWaitTicks++;
                    p.waitTicks = 0;
                    continue;
                }
                TaxiwayGraph.Point target = p.path.get(p.step);
                boolean isLast = (p.step == p.path.size() - 1);
                // Confirm crossing/entry before driving onto a live runway centerline.
                var taxiEdge = graph.edgeBetween(p.path.get(p.step - 1), target);
                String crossed = topo.crossesRunwayId(taxiEdge);
                boolean isBacktrackEntry = isDep && topo.isBacktrackOnly(p.runwayId)
                        && graph.isOnRunway(target, p.runwayId);
                boolean runwayEntry = isDep && (isLast || isBacktrackEntry);
                double holdDistance = p.heavy ? 21 : 17;
                boolean nearEntry = runwayEntry && pos.distance(target) <= holdDistance + 2;
                if (p.runwayEntryReserved && runwayEntry && pos.distance(target) <= holdDistance) {
                    p.runwayEntryCrossed = true;
                }
                // Crossing another runway requires tower crossing guard
                if (crossed != null && (!crossed.equals(p.runwayId) || (isDep && !runwayEntry))
                        && pos.distance(target) <= holdDistance + 2 && !graph.isOnRunway(pos, crossed)) {
                    RunwayTower crossedTower = towers.get(crossed);
                    if (crossedTower != null && !crossedTower.canCrossRunway(false)) {
                        p.state = "WAIT_RUNWAY";
                        p.waitReason = "等待横穿跑道 (" + crossed + ")";
                        p.totalWaitTicks++;
                        continue;
                    }
                }
                // Never allow a TAXI_IN aircraft to turn into a stand spoke that is STILL physically occupied!
                if (!isDep && graph != null && isLast && ap.hangars != null) {
                    boolean standStillOccupied = false;
                    for (SimPlane other : planes) {
                        if (other == p) continue;
                        if ("DEPARTURE".equals(other.kind) && !"DONE".equals(other.state) && !"TAKEOFF".equals(other.state)
                                && p.targetStandId.equals(other.standId)
                                && ("QUEUED".equals(other.state) || Math.hypot(other.x - p.goalX, other.z - p.goalZ) < 25.0)) {
                            standStillOccupied = true;
                            break;
                        }
                        if ("LANDING".equals(other.kind) && !"HOLDING".equals(other.state) && !"DONE".equals(other.state)
                                && p.targetStandId.equals(other.targetStandId)) {
                            standStillOccupied = true;
                            break;
                        }
                    }
                    if (standStillOccupied) {
                        // Reassign to the nearest currently vacant stand!
                        AirportConfig.Airport.Hangar vacant = null;
                        double bestD = Double.POSITIVE_INFINITY;
                        for (AirportConfig.Airport.Hangar cand : ap.hangars) {
                            if (p.heavy && !"heavy".equalsIgnoreCase(cand.size)) continue;
                            if (occupiedStands.contains(cand.id)) continue;
                            double d = Math.hypot(pos.x() - cand.parkX, pos.z() - cand.parkZ);
                            if (d < bestD) { bestD = d; vacant = cand; }
                        }
                        if (vacant != null) {
                            List<TaxiwayGraph.Point> alt = !topo.isBacktrackOnly(p.runwayId)
                                    ? graph.routeTaxiOnly(pos, new TaxiwayGraph.Point(vacant.parkX, vacant.parkZ),
                                            Set.of(), Set.of(), 0.0, 0.0, false, liveGroundFlow)
                                    : graph.route(pos, new TaxiwayGraph.Point(vacant.parkX, vacant.parkZ),
                                            p.runwayId, Set.of(), Set.of(), 0.0, 0.0, false, liveGroundFlow);
                            if (alt.size() >= 2) {
                                p.targetStandId = vacant.id;
                                p.goalX = vacant.parkX;
                                p.goalZ = vacant.parkZ;
                                occupiedStands.add(vacant.id);
                                p.path = new ArrayList<>(alt);
                                p.step = 1;
                                p.waitTicks = 0;
                                continue;
                            }
                        }
                    }
                }
                // Bridge-edge yield for MAYDAY/TAXI_IN after safely vacating runway: if our upcoming path opposes
                // an ALREADY-TAXIING departure on a single-lane bridge, release lock & hold clear until it passes!
                if (!isDep && p.landingCleared && graph != null && !activeDepTaxiFlow.isEmpty()
                        && p.step <= 2 && p.step < p.path.size()) {
                    boolean opposesLiveDep = false;
                    for (var de : graph.directedTrunkEdges(p.path.subList(Math.max(0, p.step - 1), p.path.size()))) {
                        Integer df = activeDepTaxiFlow.get(de.edge());
                        if (df != null && df != 0 && df == (de.forward() ? -1 : 1)) {
                            opposesLiveDep = true;
                            break;
                        }
                    }
                    if (opposesLiveDep) {
                        traffic.release(p.id);
                        p.state = "WAIT_RUNWAY";
                        p.waitReason = "脱离口暂避（让行独木桥在途出库机）";
                        p.totalWaitTicks++;
                        continue;
                    }
                }
                boolean granted = traffic.tryAdvance(p.id, p.path, p.step, pos, isDep);
                if (!granted) {
                    if (p.runwayEntryReserved && !p.runwayEntryCrossed && depTower != null) {
                        depTower.releaseAircraft(p.id);
                        p.runwayEntryReserved = false;
                    }
                    p.state = "WAIT_LOCK";
                    p.waitReason = "GroundTraffic 锁/走廊令牌等待";
                    p.waitTicks++;
                    p.totalWaitTicks++;
                    if (!isDep && !p.landingCleared && p.landingRunway != null && p.waitTicks >= 40) {
                        // Break runway-vacate <-> hold-short AB-BA lock if stuck outside the runway centerline
                        TaxiwayGraph.Edge curE = (p.step > 0 && p.step < p.path.size())
                                ? graph.edgeBetween(p.path.get(p.step - 1), p.path.get(p.step)) : null;
                        if (curE == null || !p.landingRunway.id.equals(curE.runway())) {
                            towers.get(p.landingRunway.id).clearLanding(p.id);
                            p.landingCleared = true;
                        }
                    }
                    // Dynamic head-on deadlock breaker: strictly taxiway-only for non-backtrack runways!
                    if (graph != null && p.waitTicks >= 50 && p.waitTicks % 50 == 0) {
                        AirportTopology.GroundTraffic.OppositeWait ow = traffic.oppositeWait(p.id);
                        TaxiwayGraph.Edge blockedEdge = ow != null ? ow.edge() : taxiEdge;
                        if (blockedEdge != null) {
                            List<TaxiwayGraph.Point> alt = !topo.isBacktrackOnly(p.runwayId)
                                    ? graph.routeTaxiOnly(pos, new TaxiwayGraph.Point(p.goalX, p.goalZ),
                                            Set.of(), Set.of(blockedEdge), 0.0, 0.0, isDep, liveGroundFlow)
                                    : graph.route(pos, new TaxiwayGraph.Point(p.goalX, p.goalZ),
                                            p.runwayId, Set.of(), Set.of(blockedEdge), 0.0, 0.0, isDep, liveGroundFlow);
                            if (alt.size() >= 2) {
                                p.path = new ArrayList<>(alt);
                                p.departureTicks = List.of();
                                p.step = 1;
                                p.waitTicks = 0;
                            }
                        }
                    }
                    continue;
                }

                double maxSpeedMpt = 0.32;
                AirportTopology.GroundTraffic.Steering st = AirportTopology.GroundTraffic.steer(
                        p.yaw, pos, target, p.heavy, maxSpeedMpt, isLast, 0.14);

                // Forward physical radar check against other active ground aircraft
                double nearest = Double.POSITIVE_INFINITY;
                String blockingStand = null;
                double nearestEntry = Double.POSITIVE_INFINITY;
                String entryBlocker = null;
                for (SimPlane other : planes) {
                    if (other == p || !other.isGroundActive()) continue;
                    TaxiwayGraph.Point op = new TaxiwayGraph.Point(other.x, other.z);
                    if (nearEntry && AirportTopology.GroundTraffic.blocksRunwayEntry(pos, target, st.dirX(), st.dirZ(), op)
                            && pos.distance(op) < nearestEntry) {
                        nearestEntry = pos.distance(op);
                        entryBlocker = other.standId;
                    }
                    if (AirportTopology.GroundTraffic.inCollisionRadar(pos, st.dirX(), st.dirZ(), op)) {
                        double d = pos.distance(op);
                        if (d < nearest) {
                            nearest = d;
                            blockingStand = other.standId;
                        }
                    }
                }
                double rScale = AirportTopology.GroundTraffic.radarScale(nearest);
                double actualSpeed = st.speed() * rScale;
                p.yaw = st.yaw();

                if (rScale < 0.05 || nearEntry && !p.runwayEntryCrossed && nearestEntry <= 35) {
                    if (p.runwayEntryReserved && !p.runwayEntryCrossed && depTower != null) {
                        depTower.releaseAircraft(p.id);
                        p.runwayEntryReserved = false;
                    }
                    if (nearEntry && !p.runwayEntryCrossed && nearestEntry <= 35) {
                        // Do not hold lookahead taxiway locks while waiting outside a runway exit for a vacating jet!
                        traffic.release(p.id);
                    }
                    if (nearestEntry < nearest) {
                        nearest = nearestEntry;
                        blockingStand = entryBlocker;
                    }
                    p.state = "WAIT_RADAR";
                    p.waitReason = "前向雷达避让 " + blockingStand + String.format(" (%.1fm)", nearest);
                    p.waitTicks++;
                    p.totalWaitTicks++;
                    if (!isDep && !p.landingCleared && p.landingRunway != null && p.waitTicks >= 40) {
                        TaxiwayGraph.Edge curE = (p.step > 0 && p.step < p.path.size())
                                ? graph.edgeBetween(p.path.get(p.step - 1), p.path.get(p.step)) : null;
                        if (curE == null || !p.landingRunway.id.equals(curE.runway())) {
                            towers.get(p.landingRunway.id).clearLanding(p.id);
                            p.landingCleared = true;
                        }
                    }
                } else {
                    // A runway entry is committed via real RunwayTower only after lane/junction clearance & forward radar.
                    if (nearEntry && !p.runwayEntryReserved && depTower != null) {
                        depTower.reportWaitingAtHoldShort(p.end);
                        if (!depTower.claimRunwayEntry(p.id, p.end, p.heavy, false)) {
                            p.state = "WAIT_RUNWAY";
                            p.waitReason = "等待塔台许可进跑道 (" + p.runwayId + " " + p.endName + ")";
                            p.totalWaitTicks++;
                            continue;
                        }
                        p.runwayEntryReserved = true;
                        p.runwayEntryCrossed = pos.distance(target) <= holdDistance;
                    }
                    p.state = isDep ? (p.runwayEntryReserved && nearEntry ? "PRE_POSITION" : "TAXI") : "TAXI_IN";
                    p.waitReason = p.state.equals("PRE_POSITION") ? ("进入跑道预落位 (" + p.runwayId + " " + p.endName + ")") : "";
                    p.waitTicks = 0;
                    p.x += st.dirX() * actualSpeed;
                    p.z += st.dirZ() * actualSpeed;
                    TaxiwayGraph.Point newPos = new TaxiwayGraph.Point(p.x, p.z);
                    if (nearEntry && p.runwayEntryReserved && newPos.distance(target) <= holdDistance) {
                        p.runwayEntryCrossed = true;
                    }
                    double arrR = AirportTopology.GroundTraffic.arrivalRadius(p.path, p.step, newPos, p.heavy, 1.2);
                    if (newPos.distance(target) <= arrR) {
                        p.step++;
                    }
                    // Release landing tower lock ONLY after TAXI_IN aircraft physically clears the runway safety strip (> 16m)!
                    if (!isDep && !p.landingCleared && p.landingRunway != null) {
                        RunwayTower lt = towers.get(p.landingRunway.id);
                        RunwayTower.RunwayGeometry lg = lt.geometry();
                        double ax = lg.endA().startX(), az = lg.endA().startZ();
                        double bx = lg.endB().startX(), bz = lg.endB().startZ();
                        double dx = bx - ax, dz = bz - az;
                        double len2 = Math.max(1e-6, dx * dx + dz * dz);
                        double tProj = Math.max(0.0, Math.min(1.0, ((p.x - ax) * dx + (p.z - az) * dz) / len2));
                        double distToRw = Math.hypot(p.x - (ax + tProj * dx), p.z - (az + tProj * dz));
                        TaxiwayGraph.Edge nextE = (p.step > 0 && p.step < p.path.size())
                                ? graph.edgeBetween(p.path.get(p.step - 1), p.path.get(p.step)) : null;
                        if (distToRw >= 10.0 && (nextE == null || !p.landingRunway.id.equals(nextE.runway()))) {
                            lt.clearLanding(p.id);
                            p.landingCleared = true;
                        }
                    }
                }
            }

            // Pairwise proximity / collision detection among ALL surface aircraft (including ROLLOUT & TAKEOFF < 6m AGL!)
            for (int i = 0; i < planes.size(); i++) {
                SimPlane a = planes.get(i);
                if (!a.isOnSurface()) continue;
                for (int j = i + 1; j < planes.size(); j++) {
                    SimPlane b = planes.get(j);
                    if (!b.isOnSurface()) continue;
                    if ("QUEUED".equals(a.state) && "QUEUED".equals(b.state)) continue;
                    double dist = Math.hypot(a.x - b.x, a.z - b.z);
                    minSeparation = Math.min(minSeparation, dist);
                    if (dist < 14.5) {
                        String key = a.standId + "|" + b.standId;
                        if (reportedClosePairs.add(key)) {
                            events.add(Map.of(
                                    "type", "COLLISION",
                                    "time", simSec,
                                    "x", 0.5 * (a.x + b.x),
                                    "z", 0.5 * (a.z + b.z),
                                    "planeA", a.standId,
                                    "planeB", b.standId,
                                    "distance", Math.round(dist * 10.0) / 10.0,
                                    "message", String.format("%s(%s) 与 %s(%s) 碰撞/过近 (%.1fm < 14.5m)",
                                            a.standId, a.state, b.standId, b.state, dist)));
                        }
                    }
                }
            }

            // Runway incursion detection: taxiing on a runway centerline while another plane is rolling on it,
            // or a TAXI_IN aircraft re-entering a runway centerline after vacating!
            if (graph != null) {
                Map<String, String> activeRollingByRunway = new HashMap<>();
                for (SimPlane p : planes) {
                    if ("ROLLOUT".equals(p.state) || ("TAKEOFF".equals(p.state) && p.altAbove < 6.0)) {
                        activeRollingByRunway.put(p.runwayId, p.standId + "(" + p.state + ")");
                    }
                }
                for (SimPlane p : planes) {
                    if (!("TAXI".equals(p.state) || "TAXI_IN".equals(p.state)
                            || "WAIT_LOCK".equals(p.state) || "WAIT_RADAR".equals(p.state))) continue;
                    if (p.step <= 0 || p.step >= p.path.size()) continue;
                    var curEdge = graph.edgeBetween(p.path.get(p.step - 1), p.path.get(p.step));
                    if (curEdge == null || curEdge.runway() == null) continue;
                    String rwId = curEdge.runway();
                    String roller = activeRollingByRunway.get(rwId);
                    boolean reenteredAfterVacate = "TAXI_IN".equals(p.state) && p.step >= 2;
                    if (roller != null || reenteredAfterVacate) {
                        String key = p.standId + "|" + rwId + "|" + (roller != null ? "LIVE" : "REENTER");
                        if (reportedIncursions.add(key)) {
                            String reason = roller != null
                                    ? String.format("%s(%s) 侵入活跃跑道 %s（%s 正在滑跑）", p.standId, p.state, rwId, roller)
                                    : String.format("%s(%s) 脱离后非法重返跑道 %s 本体滑行", p.standId, p.state, rwId);
                            events.add(Map.of(
                                    "type", "RUNWAY_INCURSION",
                                    "time", simSec,
                                    "x", p.x,
                                    "z", p.z,
                                    "planeA", p.standId,
                                    "message", reason));
                        }
                    }
                }
            }

            if (tick % sampleEveryTicks == 0 || doneCount == planes.size()) {
                List<Map<String, Object>> snap = new ArrayList<>(planes.size());
                for (SimPlane p : planes) {
                    Map<String, Object> pm = new LinkedHashMap<>();
                    pm.put("id", p.id);
                    pm.put("kind", p.kind);
                    pm.put("standId", p.standId);
                    pm.put("mayday", p.mayday);
                    pm.put("x", Math.round(p.x * 100.0) / 100.0);
                    pm.put("z", Math.round(p.z * 100.0) / 100.0);
                    pm.put("yaw", Math.round(p.yaw * 10.0) / 10.0);
                    pm.put("state", p.state);
                    pm.put("waitReason", p.waitReason);
                    pm.put("step", p.step);
                    snap.add(pm);
                }
                frames.add(Map.of("t", simSec, "planes", snap));
            }

            if (doneCount == planes.size()) break;
        }

        // Clean up corridor tokens and RunwayTower registry for this simulation
        for (SimPlane p : planes) {
            traffic.release(p.id);
        }
        } finally {
            RunwayTower.clearAll();
            RunwayTower.setExtremeMode(prevExtreme);
        }
        }

        // Report unfinished planes at timeout
        for (SimPlane p : planes) {
            if (!"DONE".equals(p.state)) {
                events.add(Map.of(
                        "type", p.waitTicks >= 500 && ("WAIT_LOCK".equals(p.state) || "WAIT_RADAR".equals(p.state))
                                ? "DEADLOCK" : "TIMEOUT",
                        "time", frames.isEmpty() ? 0.0 : ((Number) frames.get(frames.size() - 1).get("t")).doubleValue(),
                        "x", p.x,
                        "z", p.z,
                        "planeA", p.standId,
                        "message", p.standId + " 超时未完工（状态: " + p.state + (p.waitReason.isEmpty() ? "" : " / " + p.waitReason) + "）"));
            }
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("airportId", airportId);
        resp.put("extremeMode", extremeMode);
        resp.put("totalRequested", reqs.size() + landingCount);
        resp.put("departureRequested", reqs.size());
        resp.put("landingRequested", landingCount);
        resp.put("completedCount", doneCount);
        resp.put("unroutable", unroutableIds);
        resp.put("actualMakespanSec", Math.round(actualMakespanSec * 10.0) / 10.0);
        resp.put("minSeparationMeters", Double.isFinite(minSeparation) ? minSeparation : null);
        resp.put("approachRings", approachRingsOut);
        resp.put("assignments", assignmentsOut);
        resp.put("events", events);
        resp.put("frames", frames);
        sendJson(ex, 200, resp);
    }

    private static JsonObject readJsonBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            String raw = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return new JsonObject();
            return JsonParser.parseString(raw).getAsJsonObject();
        }
    }

    private static Map<String, String> parseQuery(URI uri) {
        Map<String, String> map = new HashMap<>();
        String q = uri.getRawQuery();
        if (q == null || q.isBlank()) return map;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static void sendEmpty(HttpExchange ex, int status) throws IOException {
        Headers h = ex.getResponseHeaders();
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        h.set("Access-Control-Allow-Headers", "Content-Type");
        ex.sendResponseHeaders(status, -1);
        ex.close();
    }

    private static com.sun.net.httpserver.HttpHandler wrap(com.sun.net.httpserver.HttpHandler h) {
        return ex -> {
            try {
                h.handle(ex);
            } catch (Throwable t) {
                t.printStackTrace();
                try {
                    sendJson(ex, 500, Map.of("error", t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage())));
                } catch (Throwable ignored) {
                    ex.close();
                }
            }
        };
    }

    private static void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        byte[] bytes = GSON.toJson(obj).getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", "application/json; charset=utf-8");
        h.set("Access-Control-Allow-Origin", "*");
        h.set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
