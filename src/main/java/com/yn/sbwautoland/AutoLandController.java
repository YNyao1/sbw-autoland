package com.yn.sbwautoland;

import com.atsuishio.superbwarfare.entity.projectile.FlareDecoyEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.init.ModEntities;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class AutoLandController {
    public static final int MODE_OFF = 0;
    public static final int MODE_RACETRACK = 1;
    public static final int MODE_AUTOLAND = 2;
    public static final int MODE_TAXI_HANGAR = 3;
    public static final int MODE_TAKEOFF = 4;
    public static final int MODE_CAS_STRIKE = 5;
    public static final int MODE_AIRDROP_SORTIE = 6;

    public static final int PHASE_NONE = 0;
    public static final int PHASE_ENROUTE = 1;
    public static final int PHASE_TURNING = 2;
    public static final int PHASE_ALIGNED = 3;        // Green pulsing: straight final ready for manual takeover
    public static final int PHASE_GLIDESLOPE = 4;     // Blue: full autoland glideslope
    public static final int PHASE_ROLLOUT = 5;        // White: runway deceleration rollout
    public static final int PHASE_TAXI_TO_HANGAR = 6; // Orange: taxiing on runway/taxiway to hangar door
    public static final int PHASE_BACK_IN_HANGAR = 7; // Purple: turning nose-out and backing into hangar
    public static final int PHASE_TAXI_TO_RUNWAY = 8; // Cyan: exiting hangar & taxiing to takeoff point
    public static final int PHASE_TAKEOFF_ROLL = 9;   // Bright yellow: full throttle takeoff roll
    public static final int PHASE_CLIMB = 10;         // Sky blue: airborne climb & retract gear
    public static final int PHASE_STRIKE_ENROUTE = 11; // Red-orange: flying to airstrike target
    public static final int PHASE_STRIKE_ATTACK = 12;  // Red: dropping bombs & launching flares
    public static final int PHASE_STRIKE_EGRESS = 13;  // Magenta: pulling up & egressing to RTB

    public static final int PHASE_ORBIT = 14;
    public static final int PHASE_LAUNCH_WAIT = 15;
    public static final int PHASE_STRIKE_LOOP = 16;
    public static final int PHASE_RTB_HOLD = 17;
    public static final int PHASE_AIRDROP_ENROUTE = 18;
    public static final int PHASE_AIRDROP_DROP = 19;
    public static final int PHASE_AIRDROP_EGRESS = 20;
    public static final int PHASE_FORMATION_RENDEZVOUS = 21; // Post-takeoff offset orbit rendezvous
    public static final int PHASE_FORMATION_INGRESS = 22;    // Leader-follower formation flight to target perimeter
    public static final int PHASE_TACTICAL_EXEC = 23;        // Post-ingress tactical mission (CAP/S&D/A->B/Split/ISR)

    private static final Map<Integer, Task> ACTIVE_TASKS = new ConcurrentHashMap<>();

    private record TaxiNetwork(ServerLevel level, double airportX, double airportZ) {}
    private static final Map<TaxiNetwork, AirportTopology.GroundTraffic> GROUND_TRAFFIC = new HashMap<>();

    static class Task {
        int mode;
        int phase;
        AirportConfig.Airport airport;
        AirportConfig.Airport.Runway activeRunway;
        AirportConfig.Airport.Hangar departureHangar;
        boolean heavyRunwayRequired;
        int vehicleId;
        boolean runwayEntryReserved;
        boolean runwayEntryCrossed;
        AirportTopology.GroundTraffic groundTraffic;
        List<TaxiwayGraph.Point> plannedDepartureRoute = List.of();
        List<Integer> taxiDepartureTicks = List.of();
        long taxiScheduleEpoch;
        long taxiGoalClearTick;

        int radarBlocker = -1;
        int mutualStallTicks;
        int returnHoldSlot = -1;
        int lastRunwaySelectionTick = -100;
        AirportConfig.Airport.Hangar hangar;
        int tickCounter;
        int graceTicks;

        // Racetrack waypoints
        double[][] waypoints;
        boolean[] isStraight;
        double holdStartAlong;
        double holdEndAlong;

        // Glideslope & rollout
        double glideEntryAlong;
        double glideEntrySpeed;
        double glideEntryAlt;
        double glideHSpeed;
        double rolloutSpeed;
        double rolloutDecel;

        // Ground taxi path: list of [x, z] waypoints
        List<double[]> taxiPath = new ArrayList<>();
        int taxiStep = 0;

        // Takeoff
        double takeoffSpeed = 0.0;
        double takeoffAccel = 0.0055;
        double takeoffVr = 1.48;
        double takeoffLiftoffVy = 0.0;
        int takeoffAlignHoldTicks = 0;
        boolean takeoffAligned = false;
        RunwayTower.RunwayEnd departureEnd = RunwayTower.RunwayEnd.END_A;
        RunwayTower.EndGeometry departureEndGeom;
        double takeoffTargetRollDist = 0.0;
        boolean landingGoAroundChecked = false;
        int approachWave = -1;
        int approachSlot = -1;

        // Final authoritative velocity applied at aircraftEngine TAIL
        Vec3 pendingPostVel;
        boolean forceZeroPowerPost;

        // Unmanned CAS Strike mission state
        boolean isUnmannedCas = false;
        UUID commanderUuid = null;
        Vec3 strikeTarget = null;
        AircraftCatalog.Aircraft aircraft;
        AircraftCatalog.Loadout loadout;
        UUID formationId, aircraftId;
        final UUID missionId=UUID.randomUUID();
        UUID packageId, corridor;
        long center=Long.MIN_VALUE;
        int stalled;
        UUID approachLease;
        long nextProbe;
        Vec3 progress;
        AirdropManager.Manifest manifest;
        boolean standby;
        boolean hasNativeFuel;
        final C2Policy.Quota quota=new C2Policy.Quota();
        ServerLevel missionLevel;
        int formationSlot;
        int launchDelayTicks;
        long launchOrder;
        long recallAt;
        boolean recallRequested;
        boolean returnToBase;
        int attackStage;
        int stageTicks;
        int shots;
        int bombCooldown;
        int egressTicks;
        boolean airdropQrf;
        boolean airdropWarped;
        boolean airdropDropTriggered;
        Vec3 attackDirection;
        boolean approachAligned;
        int approachTicks;
        Vec3 flybyPlayer;
        Vec3 loopStart;
        double loopReturnAlong;
        Vec3 orbitCenter;
        int orbitShots;
        long returnOrder;
        TacticalAttackEngine.TacticMode tacticalMode = TacticalAttackEngine.TacticMode.NONE;
        double tacticalRadius = 180.0;
        Vec3 tacticalEndTarget;

        Task(int mode, AirportConfig.Airport airport, AirportConfig.Airport.Hangar hangar) {
            this.mode = mode;
            this.airport = airport;
            this.hangar = hangar;
            this.tickCounter = 0;
            this.graceTicks = 25;
            this.glideEntryAlong = -520.0;
            this.glideEntrySpeed = 1.1;
            this.activeRunway = airport.runways().get(0);
            this.glideEntryAlt = activeRunway.holdAltitude;
            buildRacetrackWaypoints(activeRunway);
        }

        private void buildRacetrackWaypoints(AirportConfig.Airport.Runway ap) {
            double L = Math.max(260.0, ap.straightLength);
            double W = Math.max(180.0, ap.patternWidth);
            double b = W * 0.5;
            double a = Math.min(100.0, Math.max(85.0, b * 0.90));
            double endAlong = -180.0;
            double startAlong = endAlong - L;

            this.holdStartAlong = startAlong;
            this.holdEndAlong = endAlong;

            int nFinal = 55;
            int nTurn1 = 40;
            int nDown = 55;
            int nTurn2 = 40;
            int total = nFinal + nTurn1 + nDown + nTurn2;

            waypoints = new double[total][2];
            isStraight = new boolean[total];
            int idx = 0;

            for (int i = 0; i < nFinal; i++) {
                double t = (double) i / nFinal;
                waypoints[idx][0] = startAlong + t * (endAlong - startAlong);
                waypoints[idx][1] = 0.0;
                isStraight[idx] = true;
                idx++;
            }
            for (int i = 0; i < nTurn1; i++) {
                double t = (double) i / nTurn1;
                double ang = -Math.PI * 0.5 + t * Math.PI;
                waypoints[idx][0] = endAlong + a * Math.cos(ang);
                waypoints[idx][1] = b + b * Math.sin(ang);
                isStraight[idx] = false;
                idx++;
            }
            for (int i = 0; i < nDown; i++) {
                double t = (double) i / nDown;
                waypoints[idx][0] = endAlong + t * (startAlong - endAlong);
                waypoints[idx][1] = W;
                isStraight[idx] = false;
                idx++;
            }
            for (int i = 0; i < nTurn2; i++) {
                double t = (double) i / nTurn2;
                double ang = Math.PI * 0.5 + t * Math.PI;
                waypoints[idx][0] = startAlong + a * Math.cos(ang);
                waypoints[idx][1] = b + b * Math.sin(ang);
                isStraight[idx] = false;
                idx++;
            }
        }
    }

    public static boolean hasActiveTask(int vehicleId) {
        return ACTIVE_TASKS.containsKey(vehicleId);
    }

    public static NetworkHandler.MapTelemetryPacket buildMapTelemetry(ServerPlayer requester, int airportIndex) {
        List<ClientAutoLandState.LiveJetInfo> jets = new ArrayList<>();
        AirportConfig.Airport ap = AirportConfig.getAirport(airportIndex);
        int hangarCount = (ap != null && ap.hangars != null) ? ap.hangars.size() : 0;
        int[] hangarStates = new int[hangarCount];
        String[] hangarAircraftNames = new String[hangarCount];
        String[] hangarAircraftKeys = new String[hangarCount];
        int[] hangarAircraftClasses = new int[hangarCount];
        java.util.Arrays.fill(hangarAircraftNames, "");
        java.util.Arrays.fill(hangarAircraftKeys, "");
        boolean hasActiveOrbitFormation = false;

        if (requester != null && requester.m_9236_() instanceof ServerLevel level) {
            hasActiveOrbitFormation = hasOrbitMission(level,requester.m_20148_());
            // 1. Collect all active tasks (flying / taxiing jets)
            for (Map.Entry<Integer, Task> entry : ACTIVE_TASKS.entrySet()) {
                Entity e = level.m_6815_(entry.getKey());
                if (e instanceof VehicleEntity v) {
                    Task t = entry.getValue();
                    if (t.missionLevel != null && t.missionLevel != level) continue;
                    if (ap != null && !sameAirport(ap, t.airport)) continue;
                    boolean hasTgt = (t.strikeTarget != null && !t.returnToBase);
                    jets.add(new ClientAutoLandState.LiveJetInfo(
                            v.m_19879_(),
                            v.m_20185_(), v.m_20186_(), v.m_20189_(),
                            v.m_146908_(), t.phase,
                            hasTgt,
                            hasTgt ? t.strikeTarget.f_82479_ : 0.0,
                            hasTgt ? t.strikeTarget.f_82481_ : 0.0, t.activeRunway.touchdownX, t.activeRunway.touchdownZ
                    ));
                    // Mark its home hangar as active mission (2)
                    if (ap != null && sameAirport(ap, t.airport) && t.hangar != null && ap.hangars != null) {
                        for (int i = 0; i < ap.hangars.size(); i++) {
                            if (ap.hangars.get(i).id.equals(t.hangar.id)) {
                                hangarStates[i] = 2;
                                AircraftCatalog.Aircraft aircraft = AircraftCatalog.identify(v);
                                if (aircraft != null) {
                                    hangarAircraftNames[i] = aircraft.displayName();
                                    hangarAircraftKeys[i] = aircraft.key();
                                    hangarAircraftClasses[i] = aircraft.aircraftClass();
                                }
                            }
                        }
                    }
                }
            }

            // 2. Scan the awake airport for eligible parked aircraft.
            if (ap != null && ap.hangars != null) {
                for (VehicleEntity v : CasMissionManager.airportVehicles(level, ap)) {
                    if (!CasMissionManager.isReady(v)) continue;
                    AirportConfig.Airport.Hangar h = CasMissionManager.parkedHangar(ap, v);
                    int i = ap.hangars.indexOf(h);
                    if (i < 0 || hangarStates[i] != 0) continue;
                    AircraftCatalog.Aircraft aircraft = AircraftCatalog.identify(v);
                    hangarStates[i] = 1;
                    hangarAircraftNames[i] = aircraft.displayName();
                    hangarAircraftKeys[i] = aircraft.key();
                    hangarAircraftClasses[i] = aircraft.aircraftClass();
                }
            }
        }
        return new NetworkHandler.MapTelemetryPacket(airportIndex, jets, hangarStates, hangarAircraftNames,
                hangarAircraftClasses, hangarAircraftKeys, hasActiveOrbitFormation);
    }

    public static void start(VehicleEntity vehicle, ServerPlayer player, int mode, int airportIndex, int hangarIndex) {
        if(!(vehicle.m_9236_() instanceof ServerLevel) || player==null || UnitRegistry.busy(vehicle)
                || mode<MODE_RACETRACK || mode>MODE_TAKEOFF)return;
        AirportConfig.Airport ap = AirportConfig.getAirport(airportIndex);
        if (ap == null || hangarIndex< -1 || hangarIndex>=0 && ap.getHangar(hangarIndex)==null) return;
        AirportConfig.Airport.Hangar hangar = ap.getHangar(hangarIndex);

        Task prior=task(vehicle);
        if(hangar!=null && (prior==null || prior.hangar!=hangar)
                && isHangarReserved((ServerLevel)vehicle.m_9236_(),ap,hangar))return;
        Task task = new Task(mode,ap,hangar);
        task.commanderUuid=player.m_20148_();
        if (vehicle.m_9236_() instanceof ServerLevel level) task.missionLevel = level;
        if (!initializeRunway(vehicle, task, mode == MODE_TAKEOFF)) {
            if (player != null) player.m_5661_(Component.m_237113_("§c[飞控系统] 没有适用跑道"), true);
            return;
        }
        if (mode == MODE_TAXI_HANGAR) {
            if (hangar == null) {
                if (player != null) {
                    player.m_5661_(Component.m_237113_("§c[地面滑行] 该机场未配置机库坐标"), true);
                }
                return;
            }
            buildTaxiToHangarPath(vehicle, task);
            task.phase = PHASE_TAXI_TO_HANGAR;
        } else if (mode == MODE_TAKEOFF) {
            buildTaxiToRunwayPath(vehicle, task);
            task.phase = ap.taxiwayGraph() != null && (task.departureHangar != null || task.launchDelayTicks > 0)
                    ? PHASE_LAUNCH_WAIT : PHASE_TAXI_TO_RUNWAY;
        } else {
            task.phase = PHASE_ENROUTE;
        }

        if (ap.taxiwayGraph() != null && (mode == MODE_TAKEOFF || mode == MODE_TAXI_HANGAR) && task.taxiPath.isEmpty()) {
            if (player != null) player.m_5661_(Component.m_237113_("§c[地面滑行] 飞机不在已配置黄线附近，无法安全规划滑行"), true);
            return;
        }
        registerTask(task);
        if(!vehicle.m_20096_()) C2WorldState.track(vehicle,task);
        vehicle.setLoiterActive(true);
        if (player != null) {
            String desc;
            if (mode == MODE_AUTOLAND) {
                desc = "§b全自动降落" + (hangar != null ? " (+自动入库 " + hangar.id + ")" : "");
            } else if (mode == MODE_TAXI_HANGAR) {
                desc = "§6自动滑回机库 " + hangar.id + " (机头朝外)";
            } else if (mode == MODE_TAKEOFF) {
                desc = "§e出库滑行并自动起飞";
            } else {
                desc = "§a五边等待盘旋";
            }
            player.m_5661_(Component.m_237113_("§7[飞控系统] " + desc + " §f-> §e" + ap.name), true);
            NetworkHandler.sendStatusToClient(player, vehicle.m_19879_(), mode, task.phase, ap.name, 0f, 0f, 0f);
        }
    }

    private static long nextLaunchOrder;
    private static long nextReturnOrder;

    public static void startCasStrike(VehicleEntity vehicle, UUID commanderUuid, AirportConfig.Airport ap,
                                      AirportConfig.Airport.Hangar hangar, Vec3 targetPos,
                                      AircraftCatalog.Aircraft aircraft, AircraftCatalog.Loadout loadout,
                                      UUID formationId, int slot, int launchDelayTicks) {
        Task task = new Task(MODE_CAS_STRIKE, ap, hangar);
        task.isUnmannedCas = true;
        task.commanderUuid = commanderUuid;
        task.missionLevel = (ServerLevel) vehicle.m_9236_();
        task.strikeTarget = targetPos;
        task.aircraft = aircraft;
        task.hasNativeFuel = vehicle.hasEnergyStorage() && vehicle.getEnergy() > vehicle.getMaxEnergy() / 10;
        task.quota.configure(aircraft.aircraftClass(),aircraft.drone());
        task.packageId=formationId;
        task.loadout = loadout;
        task.formationId = formationId;
        task.formationSlot = slot;
        task.launchDelayTicks = launchDelayTicks;
        task.launchOrder = ++nextLaunchOrder;
        task.orbitCenter = targetPos;
        if (!initializeRunway(vehicle, task, true)) throw new IllegalStateException("没有适用跑道");

        buildTaxiToRunwayPath(vehicle, task);
        if (ap.taxiwayGraph() != null && task.taxiPath.isEmpty())
            throw new IllegalStateException("飞机不在已配置黄线附近，无法安全规划滑行");
        task.phase = PHASE_LAUNCH_WAIT;
        registerTask(task);
        C2WorldState.track(vehicle,task);
        vehicle.setLoiterActive(true);
    }

    public static void startAirdropSortie(VehicleEntity vehicle, UUID commanderUuid, AirportConfig.Airport ap,
                                          AirportConfig.Airport.Hangar hangar, Vec3 targetPos, boolean qrf) {
        Task task = new Task(MODE_AIRDROP_SORTIE, ap, hangar);
        task.isUnmannedCas = true;
        task.airdropQrf = qrf;
        task.hasNativeFuel = vehicle.hasEnergyStorage() && vehicle.getEnergy() > vehicle.getMaxEnergy() / 10;
        task.quota.configure(0,false);
        task.commanderUuid = commanderUuid;
        task.missionLevel = (ServerLevel) vehicle.m_9236_();
        task.strikeTarget = targetPos;
        task.launchOrder = ++nextLaunchOrder;
        task.heavyRunwayRequired = true;
        if (!initializeRunway(vehicle, task, true)) throw new IllegalStateException("没有适用重型跑道");

        buildTaxiToRunwayPath(vehicle, task);
        if (ap.taxiwayGraph() != null && task.taxiPath.isEmpty()) {
            throw new IllegalStateException("C-130 不在机场滑行道或停机坪范围内，无法安全规划滑行");
        }
        task.phase = PHASE_LAUNCH_WAIT;
        task.formationId=UUID.randomUUID();
        registerTask(task);
        C2WorldState.track(vehicle,task);
        vehicle.setLoiterActive(true);
    }

    private static boolean initializeRunway(VehicleEntity vehicle, Task task, boolean departure) {
        task.aircraftId=vehicle.m_20148_();
        task.vehicleId = vehicle.m_19879_();
        task.departureHangar = CasMissionManager.parkedHangar(task.airport, vehicle);
        task.heavyRunwayRequired = AircraftCatalog.requiresHeavyRunway(vehicle)
                || (task.departureHangar != null && "heavy".equals(task.departureHangar.size));
        return assignRunway(vehicle, task, departure);
    }

    static void applyPresetDeparture(VehicleEntity vehicle, MultiRunwayScheduler.DepartureAssignment assignment) {
        if (vehicle == null || assignment == null) return;
        var runway = assignment.runway();
        var end = assignment.end();
        var endGeom = assignment.endGeom();
        Task task = ACTIVE_TASKS.get(vehicle.m_19879_());
        if (task == null) return;
        if (!runway.id.equals(task.activeRunway.id)) {
            RunwayTower.releaseFromAll(task.vehicleId);
            task.activeRunway = runway;
            task.buildRacetrackWaypoints(runway);
            task.glideEntryAlt = runway.holdAltitude;
            task.runwayEntryReserved = false;
            task.runwayEntryCrossed = false;
        }
        task.departureEnd = end != null ? end : RunwayTower.RunwayEnd.END_A;
        task.departureEndGeom = endGeom != null ? endGeom : towerFor(task).geometry().end(task.departureEnd);
        installDepartureSchedule(vehicle, task, assignment, assignment.launchDelayTicks());
        buildTaxiToRunwayPath(vehicle, task);
    }

    private static void installDepartureSchedule(VehicleEntity vehicle, Task task,
                                                 MultiRunwayScheduler.DepartureAssignment assignment, int delay) {
        task.plannedDepartureRoute = assignment.route();
        task.taxiDepartureTicks = assignment.trajectory() == null ? List.of() : assignment.trajectory().departureTicks();
        task.launchDelayTicks = delay;
        task.taxiScheduleEpoch = vehicle.m_9236_().m_46467_() + delay - assignment.launchDelayTicks();
        double roll = RunwayTower.isExtremeMode() ? MultiRunwayScheduler.T_ROLL_EXTREME_SEC
                : MultiRunwayScheduler.T_ROLL_STANDARD_SEC;
        task.taxiGoalClearTick = task.taxiScheduleEpoch + Math.round((assignment.estimatedFinishSec() - roll) * 20.0);
    }

    static Map<String, MultiRunwayScheduler.RunwayLedger> snapshotRunwayLedgers(ServerLevel level, AirportConfig.Airport airport) {
        Map<String, MultiRunwayScheduler.RunwayLedger> ledgers = new HashMap<>();
        boolean extreme = RunwayTower.isExtremeMode();
        double cycleSec = extreme ? MultiRunwayScheduler.T_ROLL_EXTREME_SEC : MultiRunwayScheduler.T_ROLL_STANDARD_SEC;
        for (AirportConfig.Airport.Runway rw : airport.runways()) {
            RunwayTower tower = RunwayTower.get(level, airport, rw);
            int queued = 0;
            RunwayTower.RunwayEnd latestEnd = tower.lastTakeoffEnd();
            long latestGoalTick = Long.MIN_VALUE;
            for (Task t : ACTIVE_TASKS.values()) {
                if (t.missionLevel == level && sameAirport(t.airport, airport)
                        && rw.id.equals(t.activeRunway.id)
                        && (t.phase == PHASE_LAUNCH_WAIT || t.phase == PHASE_TAXI_TO_RUNWAY
                        || t.phase == PHASE_TAKEOFF_ROLL)) {
                    queued++;
                    if (t.departureEnd != null && t.taxiGoalClearTick >= latestGoalTick) {
                        latestGoalTick = t.taxiGoalClearTick;
                        latestEnd = t.departureEnd;
                    }
                }
            }
            boolean landingActive = tower.activeLanding() != null || tower.state() != RunwayTower.TowerState.FREE;
            double freeAt = queued * cycleSec;
            if (tower.activeTakeoff() != null) freeAt = Math.max(freeAt, cycleSec * 0.5);
            ledgers.put(rw.id, new MultiRunwayScheduler.RunwayLedger(rw.id, freeAt, latestEnd, landingActive, queued));
        }
        return ledgers;
    }

    static SippTaxiPlanner.ReservationTable snapshotTaxiReservations(ServerLevel level, AirportConfig.Airport airport) {
        return snapshotTaxiReservations(level, airport, null);
    }

    private static SippTaxiPlanner.ReservationTable snapshotTaxiReservations(ServerLevel level,
                                                                             AirportConfig.Airport airport, Task except) {
        var table = new SippTaxiPlanner.ReservationTable();
        TaxiwayGraph graph = airport.taxiwayGraph();
        if (graph == null || level == null) return table;
        long now = level.m_46467_();
        for (Task t : ACTIVE_TASKS.values()) {
            if ((except != null && t.vehicleId == except.vehicleId) || t.missionLevel != level || !sameAirport(t.airport, airport)) continue;
            if (t.phase != PHASE_LAUNCH_WAIT && t.phase != PHASE_TAXI_TO_RUNWAY && t.phase != PHASE_TAXI_TO_HANGAR) continue;
            VehicleEntity plane = findTaskVehicle(t, t.vehicleId);
            if (plane == null) continue;
            table.reserveActivePath(graph, taxiPoints(t), t.taxiStep,
                    new TaxiwayGraph.Point(plane.m_20185_(), plane.m_20189_()),
                    t.phase == PHASE_LAUNCH_WAIT ? t.launchDelayTicks / 20.0 : 0,
                    t.phase == PHASE_TAXI_TO_HANGAR ? List.of() : t.taxiDepartureTicks,
                    now - t.taxiScheduleEpoch, (t.taxiGoalClearTick - now) / 20.0);
        }
        return table;
    }

    private static Map<TaxiwayGraph.Edge, Integer> snapshotDirectedFlow(ServerLevel level,
                                                                      AirportConfig.Airport airport, Task except) {
        Map<TaxiwayGraph.Edge, Integer> flow = new HashMap<>();
        TaxiwayGraph graph = airport.taxiwayGraph();
        if (graph == null) return flow;
        for (Task t : ACTIVE_TASKS.values()) {
            if ((except != null && t.vehicleId == except.vehicleId) || t.missionLevel != level || !sameAirport(t.airport, airport)) continue;
            if (t.phase != PHASE_LAUNCH_WAIT && t.phase != PHASE_TAXI_TO_RUNWAY && t.phase != PHASE_TAXI_TO_HANGAR) continue;
            List<TaxiwayGraph.Point> path = taxiPoints(t);
            for (var edge : graph.directedTrunkEdges(path.subList(Math.min(path.size(), Math.max(0, t.taxiStep - 1)), path.size()))) {
                flow.merge(edge.edge(), edge.forward() ? 1 : -1, (first, second) -> first.equals(second) ? first : 0);
            }
        }
        return flow;
    }

    private static List<MultiRunwayScheduler.LandingRunwayStatus> buildLandingStatuses(Task task) {
        List<MultiRunwayScheduler.LandingRunwayStatus> statuses = new ArrayList<>();
        for (AirportConfig.Airport.Runway rw : task.airport.runways()) {
            RunwayTower tower = towerFor(task, rw);
            int takeoffQ = 0;
            int stackCount = 0;
            for (Task other : ACTIVE_TASKS.values()) {
                if (!sameRunway(task, rw, other)) continue;
                if (other.phase == PHASE_LAUNCH_WAIT || other.phase == PHASE_TAXI_TO_RUNWAY
                        || other.phase == PHASE_TAKEOFF_ROLL) {
                    takeoffQ++;
                } else if (isInApproachRing(other) || other.phase == PHASE_GLIDESLOPE) {
                    stackCount++;
                }
            }
            boolean inLaunch = tower.waveMode(takeoffQ > 0) == RunwayTower.WaveMode.LAUNCH_WAVE;
            boolean landingActive = tower.activeLanding() != null;
            boolean groupBusy = tower.isConflictGroupOccupiedByOther();
            statuses.add(new MultiRunwayScheduler.LandingRunwayStatus(
                    rw, inLaunch, stackCount, takeoffQ, landingActive, groupBusy));
        }
        return statuses;
    }

    private static boolean assignRunway(VehicleEntity vehicle, Task task, boolean departure) {
        AirportConfig.Airport.Runway selected = null;
        RunwayTower.RunwayEnd chosenEnd = null;
        RunwayTower.EndGeometry chosenEndGeom = null;

        if (departure) {
            double refX = vehicle.m_20185_();
            double refZ = vehicle.m_20189_();
            String sid = task.departureHangar != null ? task.departureHangar.id : ("AC-" + task.vehicleId);
            MultiRunwayScheduler.DepartureRequest req = new MultiRunwayScheduler.DepartureRequest(
                    0, sid, refX, refZ, task.heavyRunwayRequired, task.departureHangar);
            TaxiwayGraph graph = task.airport.taxiwayGraph();
            TaxiwayGraph.Point position = new TaxiwayGraph.Point(refX, refZ);
            if (graph != null && graph.isOnRunway(position) && task.departureHangar == null) {
                // Aircraft physically on a runway may taxi along it to their selected takeoff threshold.
                selected = task.airport.runways().stream().filter(r -> graph.isOnRunway(position, r.id)
                        && RunwayTower.isRunwayEligible(r, task.heavyRunwayRequired)).findFirst().orElse(null);
            }
            if (selected == null) {
                MultiRunwayScheduler.WavePlan plan = MultiRunwayScheduler.planDepartureWaveWithReservations(
                        task.airport, List.of(req),
                        snapshotRunwayLedgers(task.missionLevel, task.airport),
                        snapshotTaxiReservations(task.missionLevel, task.airport, task),
                        RunwayTower.isExtremeMode());
                if (!plan.assignments().isEmpty()) {
                    MultiRunwayScheduler.DepartureAssignment a = plan.assignments().get(0);
                    selected = a.runway();
                    chosenEnd = a.end();
                    chosenEndGeom = a.endGeom();
                    installDepartureSchedule(vehicle, task, a, Math.max(task.launchDelayTicks, a.launchDelayTicks()));
                }
            }
        } else {
            boolean mayday = isMaydayAircraft(vehicle, task);
            selected = MultiRunwayScheduler.selectLandingRunway(
                    task.airport, buildLandingStatuses(task), task.heavyRunwayRequired, mayday, task.hangar);
        }

        if (selected == null) return false;
        if (!selected.id.equals(task.activeRunway.id)) {
            RunwayTower.releaseFromAll(task.vehicleId);
            task.activeRunway = selected;
            task.buildRacetrackWaypoints(selected);
            task.glideEntryAlt = selected.holdAltitude;
            task.runwayEntryReserved = false;
            task.runwayEntryCrossed = false;
            task.returnHoldSlot = -1;
            task.departureEndGeom = null;
            task.approachWave = -1;
            task.approachSlot = -1;
        }
        if (departure) {
            if (chosenEnd != null && chosenEndGeom != null) {
                task.departureEnd = chosenEnd;
                task.departureEndGeom = chosenEndGeom;
            } else {
                selectDepartureEnd(vehicle, task);
            }
        }
        task.lastRunwaySelectionTick = task.tickCounter;
        return true;
    }

    private static RunwayTower towerFor(Task task) {
        return towerFor(task, task.activeRunway);
    }

    private static RunwayTower towerFor(Task task, AirportConfig.Airport.Runway runway) {
        RunwayTower tower = RunwayTower.get(task.missionLevel, task.airport, runway);
        if (task.missionLevel != null) {
            tower.setClockTick(task.missionLevel.m_46467_());
        }
        return tower;
    }

    private static void selectDepartureEnd(VehicleEntity vehicle, Task task) {
        RunwayTower.RunwayGeometry geom = towerFor(task).geometry();
        double refX = task.departureHangar != null ? task.departureHangar.parkX : vehicle.m_20185_();
        double refZ = task.departureHangar != null ? task.departureHangar.parkZ : vehicle.m_20189_();
        RunwayTower.EndGeometry chosen = geom.selectNearestEnd(refX, refZ);
        task.departureEnd = chosen.end();
        task.departureEndGeom = chosen;
    }

    private static double departureStartX(Task task) {
        return task.departureEndGeom != null ? task.departureEndGeom.startX() : task.activeRunway.takeoffStartX;
    }

    private static double departureStartZ(Task task) {
        return task.departureEndGeom != null ? task.departureEndGeom.startZ() : task.activeRunway.takeoffStartZ;
    }

    private static float departureYaw(Task task) {
        return task.departureEndGeom != null ? task.departureEndGeom.takeoffYaw() : task.activeRunway.takeoffYaw;
    }

    private static boolean sameRunway(Task task, Task other) {
        return sameRunway(task, task.activeRunway, other);
    }

    private static boolean sameRunway(Task task, AirportConfig.Airport.Runway runway, Task other) {
        return other != task && other.missionLevel == task.missionLevel
                && sameAirport(task.airport, other.airport) && runway.id.equals(other.activeRunway.id);
    }

    private static int launchQueue(Task task, AirportConfig.Airport.Runway runway) {
        return (int) ACTIVE_TASKS.values().stream().filter(other -> sameRunway(task, runway, other)
                && (other.phase == PHASE_LAUNCH_WAIT || other.phase == PHASE_TAXI_TO_RUNWAY)).count();
    }

    public static void forgetTask(int vehicleId) {
        RunwayTower.releaseFromAll(vehicleId);
        MultiRunwayScheduler.CorridorTokenManager.releaseAll(vehicleId);
        Task t=ACTIVE_TASKS.remove(vehicleId);
        if(t!=null){
            releaseGroundTraffic(t);
            ChunkForceLoadManager.release(t.missionLevel,t.corridor);
            ChunkForceLoadManager.release(t.missionLevel,t.approachLease);
            C2Server.revoke(t.aircraftId);
            UnitRegistry.release(t.missionLevel,t.aircraftId);
            C2WorldState.get(t.missionLevel).joined(t.missionLevel,t.aircraftId);
        }
    }

    private static boolean sameAirport(AirportConfig.Airport a, AirportConfig.Airport b) {
        return a.touchdownX == b.touchdownX && a.touchdownZ == b.touchdownZ;
    }

    static boolean isHangarReserved(ServerLevel level, AirportConfig.Airport ap, AirportConfig.Airport.Hangar h) {
        return UnitRegistry.reserved(level,ap,h) || ACTIVE_TASKS.values().stream().anyMatch(t -> t.missionLevel == level
                && sameAirport(t.airport, ap) && t.hangar != null && t.hangar.id.equals(h.id));
    }

    static boolean hasRunwayOnlyMission(ServerLevel level, AirportConfig.Airport ap) {
        return ACTIVE_TASKS.values().stream().anyMatch(t -> t.missionLevel == level
                && t.isUnmannedCas && sameAirport(t.airport, ap) && t.hangar == null);
    }

    private static boolean isOrbitTask(Task t, ServerLevel level) {
        return t.missionLevel == level && t.aircraft != null
                && t.aircraft.aircraftClass() == AircraftCatalog.CLASS_GUNSHIP_ORBIT
                && !t.recallRequested && !t.returnToBase;
    }

    public static boolean hasOrbitMission(ServerLevel level, UUID actor) {
        return ACTIVE_TASKS.values().stream().anyMatch(t -> actor.equals(t.commanderUuid) && isOrbitTask(t, level));
    }

    static Task task(VehicleEntity v){
        Task t=ACTIVE_TASKS.get(v.m_19879_());
        return t!=null && t.missionLevel==v.m_9236_() && v.m_20148_().equals(t.aircraftId)?t:null;
    }
    static List<Task> formationTasks(ServerLevel level, UUID formationId) {
        if (level == null || formationId == null) return List.of();
        List<Task> result = new ArrayList<>();
        for (Task t : ACTIVE_TASKS.values()) {
            if (t.missionLevel == level && formationId.equals(t.formationId)) {
                result.add(t);
            }
        }
        return result;
    }

    static UUID uniqueOrbit(ServerLevel level,UUID actor){
        var groups=ACTIVE_TASKS.values().stream().filter(t->isOrbitTask(t,level) && actor.equals(t.commanderUuid))
                .map(t->t.formationId).distinct().toList();
        return groups.size()==1?groups.get(0):null;
    }
    static int route(ServerLevel l,UUID actor,UUID group,Set<UUID> selection,Vec3 target,boolean hold){
        int count=0;
        for(Task t:List.copyOf(ACTIVE_TASKS.values())){
            if(t.missionLevel!=l || !t.isUnmannedCas || t.recallRequested || t.returnToBase ||
                    !C2Policy.route(actor,t.commanderUuid,t.formationId,group,t.aircraftId,selection)
                    || !(l.m_8791_(t.aircraftId) instanceof VehicleEntity v) || task(v)!=t)continue;
            if(group!=null && !isOrbitTask(t,l))continue;
            if(target==null){
                C2Server.revoke(t.aircraftId);
                if(t.phase==PHASE_LAUNCH_WAIT)stop(v,null,true);
                else {
                    if(t.mode==MODE_AIRDROP_SORTIE)AirdropManager.cancelDrop(v);
                    t.recallRequested=true;
                    t.recallAt=l.m_46467_()+t.formationSlot*40L;
                    t.returnOrder=++nextReturnOrder;
                    if(t.phase>=PHASE_STRIKE_ENROUTE)t.phase=PHASE_RTB_HOLD;
                }
            } else {
                if(t.mode!=MODE_CAS_STRIKE || t.loadout.mode()==AircraftCatalog.Q5_NUKE ||
                        !CasMissionManager.moveTargetChunks(v.m_19879_(),target))continue;
                t.standby=hold;
                t.strikeTarget=t.orbitCenter=target;
                t.attackDirection=null;
                t.approachAligned=false;
                t.stageTicks=t.approachTicks=t.shots=t.attackStage=0;
                if (t.phase == PHASE_FORMATION_RENDEZVOUS || t.phase == PHASE_FORMATION_INGRESS) {
                    AerialFormationManager.retarget(t.formationId, target, hold);
                } else if(t.phase>=PHASE_STRIKE_ENROUTE && t.phase!=PHASE_LAUNCH_WAIT) {
                    t.phase=PHASE_STRIKE_ENROUTE;
                }
            }
            count++;
        }
        return count;
    }
    static void clearTasks(){ACTIVE_TASKS.clear();GROUND_TRAFFIC.clear();RunwayTower.clearAll();MultiRunwayScheduler.CorridorTokenManager.clearAll();AerialFormationManager.clearAll();TacticalAttackManager.clearAll();}
    static boolean recover(VehicleEntity v,UUID commander,AirportConfig.Airport ap,AirportConfig.Airport.Hangar h){
        boolean aboard=v.getNthEntity(0) instanceof ServerPlayer p && commander.equals(p.m_20148_());
        Task t=new Task(aboard?MODE_AUTOLAND:MODE_CAS_STRIKE,ap,h);
        t.isUnmannedCas=!aboard;
        t.commanderUuid=commander;
        t.formationId=UUID.randomUUID();
        t.missionLevel=(ServerLevel)v.m_9236_();
        t.aircraft=AircraftCatalog.identify(v);
        if(t.aircraft!=null)t.loadout=t.aircraft.loadout(AircraftCatalog.AUTO);
        if(!initializeRunway(v,t,false))return false;
        t.recallRequested=true;
        beginReturn(t);
        if(v.m_20096_() && h!=null){
            buildTaxiToHangarPath(v,t);
            t.phase=PHASE_TAXI_TO_HANGAR;
        }
        registerTask(t);
        v.setLoiterActive(true);
        v.setForwardInputDown(false);
        v.setSprintInputDown(false);
        return true;
    }

    static void beginReturn(Task task) {
        releaseGroundTraffic(task);
        if(task.aircraftId!=null)C2Server.revoke(task.aircraftId);
        if(task.mode==MODE_AIRDROP_SORTIE && task.missionLevel.m_8791_(task.aircraftId) instanceof VehicleEntity plane)
            AirdropManager.cancelDrop(plane);
        task.returnToBase = true;
        if (task.returnOrder == 0) task.returnOrder = ++nextReturnOrder;
        task.phase = PHASE_RTB_HOLD;
    }

    private static VehicleEntity findTaskVehicle(Task task, int vehicleId) {
        if (task.missionLevel == null) return null;
        Entity e = task.missionLevel.m_6815_(vehicleId);
        return e instanceof VehicleEntity v ? v : null;
    }

    private static boolean isOnRunwayZone(AirportConfig.Airport.Runway ap, VehicleEntity v) {
        if (v == null || ap == null) return false;
        if (v.m_20185_() < ap.minX - 4 || v.m_20185_() > ap.maxX + 4
                || v.m_20189_() < ap.minZ - 4 || v.m_20189_() > ap.maxZ + 4) {
            return false;
        }
        // Tight orientation-independent lateral strip (~15.5m from centerline) so aircraft turning off
        // a 45-deg RET vacate the runway lock promptly instead of lingering for 5+ seconds!
        double dx = v.m_20185_() - ap.touchdownX;
        double dz = v.m_20189_() - ap.touchdownZ;
        double lateral = Math.abs(dx * ap.sideX() + dz * ap.sideZ());
        return lateral <= 15.5;
    }

    /**
     * Checks for untracked/external vehicles (e.g. player-driven or parked obstacles) on the runway.
     * Tracked ACTIVE_TASKS aircraft are managed directly by the per-runway RunwayTower state machine.
     */
    private static boolean hasExternalRunwayObstacle(Task task, AirportConfig.Airport.Runway runway) {
        if (task.missionLevel == null) return false;
        AABB zone = new AABB(runway.minX - 4, runway.touchdownY - 8, runway.minZ - 4,
                runway.maxX + 4, runway.touchdownY + 18, runway.maxZ + 4);
        return task.missionLevel.m_45976_(VehicleEntity.class, zone).stream()
                .anyMatch(v -> v.m_19879_() != task.vehicleId && v.m_6084_()
                        && !ACTIVE_TASKS.containsKey(v.m_19879_())
                        && !AirdropManager.isCargoTethered(v)
                        && (v.m_20202_() == null || v.m_20202_().m_19879_() != task.vehicleId)
                        && isOnRunwayZone(runway, v) && v.m_20186_() <= runway.touchdownY + 18);
    }

    private static boolean runwayOccupied(Task task, AirportConfig.Airport.Runway runway) {
        if (task.missionLevel == null) return false;
        AABB zone = new AABB(runway.minX - 4, runway.touchdownY - 8, runway.minZ - 4,
                runway.maxX + 4, runway.touchdownY + 18, runway.maxZ + 4);
        return task.missionLevel.m_45976_(VehicleEntity.class, zone).stream()
                .anyMatch(v -> v.m_19879_() != task.vehicleId && v.m_6084_()
                        && !AirdropManager.isCargoTethered(v)
                        && (v.m_20202_() == null || v.m_20202_().m_19879_() != task.vehicleId)
                        && isOnRunwayZone(runway, v) && v.m_20186_() <= runway.touchdownY + 18);
    }

    /**
     * Taxiway clearance for leaving the hangar (PHASE_LAUNCH_WAIT -> PHASE_TAXI_TO_RUNWAY).
     * Planes no longer wait for a previous jet to finish climbing, attacking, landing, or backing into a hangar;
     * they only wait while TWY-01 itself is occupied or a landing jet is rolling out to exit onto TWY-01.
     */
    private static boolean taxiwayTrafficAhead(Task task) {
        for (Map.Entry<Integer, Task> entry : ACTIVE_TASKS.entrySet()) {
            Task other = entry.getValue();
            if (other == task || other.missionLevel != task.missionLevel || !sameAirport(task.airport, other.airport)) continue;
            if (other.phase == PHASE_LAUNCH_WAIT && other.launchOrder < task.launchOrder) return true;
            if (other.phase == PHASE_ROLLOUT || other.phase == PHASE_TAXI_TO_HANGAR) return true;
            if (other.phase == PHASE_TAXI_TO_RUNWAY) {
                VehicleEntity ov = findTaskVehicle(other, entry.getKey());
                if (ov == null || !isOnRunwayZone(task.activeRunway, ov)) return true;
            }
        }
        return false;
    }

    /**
     * Runway entry clearance checked at the hold-short point before turning onto RWY-01.
     */
    private static boolean runwayBusyForTakeoff(Task task) {
        return runwayBusyForTakeoff(task, task.activeRunway);
    }

    private static boolean runwayBusyForTakeoff(Task task, AirportConfig.Airport.Runway runway) {
        for (Map.Entry<Integer, Task> entry : ACTIVE_TASKS.entrySet()) {
            Task other = entry.getValue();
            if (!sameRunway(task, runway, other)) continue;
            if (other.phase == PHASE_TAKEOFF_ROLL || other.phase == PHASE_GLIDESLOPE
                    || other.phase == PHASE_ROLLOUT || other.runwayEntryReserved) return true;
            if (other.phase == PHASE_CLIMB) {
                VehicleEntity ov = findTaskVehicle(other, entry.getKey());
                if (ov != null && ov.m_20186_() - runway.touchdownY < 18.0) return true;
            }
        }
        return runwayOccupied(task, runway);
    }

    private static boolean runwayBusyForLanding(Task task) {
        return runwayBusyForLanding(task, task.activeRunway);
    }

    private static boolean runwayBusyForLanding(Task task, AirportConfig.Airport.Runway runway) {
        return runwayBusyForTakeoff(task, runway);
    }

    private static boolean landingTrafficAhead(Task task) {
        return landingTrafficAhead(task, task.activeRunway);
    }

    private static boolean landingTrafficAhead(Task task, AirportConfig.Airport.Runway runway) {
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, runway, other)) continue;
            if (other.returnOrder > 0 && (task.returnOrder == 0 || other.returnOrder < task.returnOrder)
                    && other.phase != PHASE_TAXI_TO_HANGAR && other.phase != PHASE_BACK_IN_HANGAR) return true;
            if (other.phase == PHASE_GLIDESLOPE || other.phase == PHASE_ROLLOUT) return true;
        }
        return false;
    }

    private static void waitForLaunch(VehicleEntity vehicle, Task task) {
        if (task.launchDelayTicks > 0) task.launchDelayTicks--;
        vehicle.setPower(0f);
        vehicle.setGearUp(false);
        task.pendingPostVel = new Vec3(0, -0.04, 0);
        vehicle.m_20256_(task.pendingPostVel);
        task.forceZeroPowerPost = true;
        if (task.launchDelayTicks == 0 && (task.airport.taxiwayGraph() != null || !taxiwayTrafficAhead(task))) {
            if (task.airport.taxiwayGraph() == null || !task.taxiPath.isEmpty())
                task.phase = PHASE_TAXI_TO_RUNWAY;
        }
    }

    private static double landingSpacing(Task task, AirportConfig.Airport.Runway runway) {
        boolean hasRet = rapidExitAlong(task.airport, runway) > 0;
        return RunwayTower.finalApproachSpacingMeters(hasRet, RunwayTower.isExtremeMode());
    }

    private static double alongTrack(AirportConfig.Airport.Runway runway, VehicleEntity v) {
        return (v.m_20185_() - runway.touchdownX) * runway.fwdX()
                + (v.m_20189_() - runway.touchdownZ) * runway.fwdZ();
    }

    /**
     * Final Approach Stream (五边糖葫芦流水线): releases the next RTB aircraft from holding
     * as soon as the preceding aircraft has progressed enough along the approach pipeline.
     */
    private static boolean canLeaveRtbHold(Task task) {
        AirportConfig.Airport.Runway r = task.activeRunway;
        double spacing = landingSpacing(task, r);
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, r, other)) continue;
            if (other.phase == PHASE_TAXI_TO_HANGAR || other.phase == PHASE_BACK_IN_HANGAR) continue;
            if (other.returnOrder > 0 && (task.returnOrder == 0 || other.returnOrder < task.returnOrder)) {
                if (other.phase == PHASE_RTB_HOLD) return false; // Strict FIFO out of hold
                if (other.phase == PHASE_ENROUTE || other.phase == PHASE_TURNING || other.phase == PHASE_ALIGNED) {
                    VehicleEntity ov = findTaskVehicle(other, other.vehicleId);
                    if (ov == null || alongTrack(r, ov) < task.holdStartAlong + spacing * 0.45) return false;
                } else if (other.phase == PHASE_GLIDESLOPE) {
                    VehicleEntity ov = findTaskVehicle(other, other.vehicleId);
                    if (ov != null && alongTrack(r, ov) < -spacing * 0.55) return false;
                }
            }
        }
        return true;
    }

    /**
     * Final Approach Stream spacing gate for entering glideslope behind a preceding landing aircraft.
     */
    private static boolean canEnterGlideslopeStream(Task task, double myAlong) {
        AirportConfig.Airport.Runway r = task.activeRunway;
        double baseSpacing = landingSpacing(task, r);
        double minStreamGap = RunwayTower.isExtremeMode() ? Math.max(baseSpacing, 310.0) : Math.max(baseSpacing, 385.0);
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, r, other)) continue;
            if (other.phase == PHASE_GLIDESLOPE) {
                VehicleEntity ov = findTaskVehicle(other, other.vehicleId);
                if (ov == null) return false;
                double otherAlong = alongTrack(r, ov);
                if (otherAlong >= myAlong && (otherAlong - myAlong) < minStreamGap) return false;
            } else if (other.phase == PHASE_ROLLOUT) {
                // Ensure lead jet has enough time to finish rollout & enter the 45-deg RET before we reach -75m
                if (myAlong > -245.0) return false;
            }
        }
        return true;
    }

    private static boolean isTargetCorridorOutbound(Task task) {
        if (task == null || task.hangar == null || task.airport == null) return false;
        AirportTopology.Corridor c = task.airport.topology().corridorForStand(task.hangar.id);
        if (c == null) return false;
        if (MultiRunwayScheduler.CorridorTokenManager.directionOf(task.missionLevel, task.airport, c.id())
                == MultiRunwayScheduler.CorridorDirection.OUTBOUND) {
            return true;
        }
        for (Task other : ACTIVE_TASKS.values()) {
            if (other == task || other.missionLevel != task.missionLevel || !sameAirport(task.airport, other.airport)) continue;
            if (other.phase != PHASE_LAUNCH_WAIT && other.phase != PHASE_TAXI_TO_RUNWAY) continue;
            if (other.departureHangar != null && c.containsStand(other.departureHangar.id)) return true;
        }
        return false;
    }

    private static boolean hasTakeoffQueueOnRunway(Task task, AirportConfig.Airport.Runway runway) {
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, runway, other)) continue;
            if (other.phase == PHASE_LAUNCH_WAIT || other.phase == PHASE_TAXI_TO_RUNWAY
                    || other.phase == PHASE_TAKEOFF_ROLL) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMaydayAircraft(VehicleEntity vehicle, Task task) {
        double energyFrac = -1.0;
        if (task.hasNativeFuel && vehicle.hasEnergyStorage() && vehicle.getMaxEnergy() > 0) {
            energyFrac = (double) vehicle.getEnergy() / (double) vehicle.getMaxEnergy();
        }
        double healthFrac = -1.0;
        float maxHp = vehicle.getMaxHealth();
        if (maxHp > 0f) {
            healthFrac = (double) vehicle.getHealth() / (double) maxHp;
        }
        return RunwayTower.isMayday(energyFrac, healthFrac);
    }

    private static boolean isInApproachRing(Task t) {
        return t.phase == PHASE_RTB_HOLD || t.phase == PHASE_ENROUTE
                || t.phase == PHASE_TURNING || t.phase == PHASE_ALIGNED;
    }

    private static void ensureApproachStackSlot(Task task) {
        if (task.approachWave >= 0 && task.approachSlot >= 0) return;
        RunwayTower tower = towerFor(task);
        boolean anyOtherApproaching = ACTIVE_TASKS.values().stream()
                .anyMatch(o -> sameRunway(task, o)
                        && (isInApproachRing(o) || o.phase == PHASE_GLIDESLOPE || o.phase == PHASE_ROLLOUT)
                        && o.approachWave >= 0);
        if (!anyOtherApproaching) {
            tower.resetApproachSeq();
        }
        int seq = tower.allocateApproachSeq();
        task.approachWave = seq / ApproachStack.RING_CAPACITY;
        task.approachSlot = seq % ApproachStack.RING_CAPACITY;
    }

    private static int computeRingLayer(Task task) {
        if (task.approachWave < 0) return 0;
        int minActiveWave = task.approachWave;
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, other)) continue;
            if (isInApproachRing(other) && other.approachWave >= 0 && other.approachWave < minActiveWave) {
                minActiveWave = other.approachWave;
            }
        }
        return Math.max(0, task.approachWave - minActiveWave);
    }

    private static boolean isNextInApproachOrder(Task task) {
        if (task.approachWave < 0) return true;
        for (Task other : ACTIVE_TASKS.values()) {
            if (!sameRunway(task, other)) continue;
            if (!isInApproachRing(other) || other.approachWave < 0) continue;
            if (other.approachWave < task.approachWave) return false;
            if (other.approachWave == task.approachWave && other.approachSlot < task.approachSlot) return false;
        }
        return true;
    }

    private static void waitForReturn(VehicleEntity vehicle, Task task) {
        if (task.recallRequested && !task.returnToBase && task.missionLevel.m_46467_() >= task.recallAt) {
            task.returnToBase = true;
        }
        if (task.returnToBase && task.tickCounter - task.lastRunwaySelectionTick >= 40)
            assignRunway(vehicle, task, false);
        if (task.returnToBase) {
            // Immediately fly toward the airport's layered approach stack (slots assigned on arrival within 750m!)
            task.returnHoldSlot = -1;
            task.phase = PHASE_ENROUTE;
            return;
        }
        if (task.returnHoldSlot < 0) {
            Set<Integer> slots = new HashSet<>();
            for (Task other : ACTIVE_TASKS.values())
                if (sameRunway(task, other) && other.phase == PHASE_RTB_HOLD && other.returnHoldSlot >= 0) slots.add(other.returnHoldSlot);
            task.returnHoldSlot = 0;
            while (slots.contains(task.returnHoldSlot)) task.returnHoldSlot++;
        }
        CasFlightDirector.holdForReturn(vehicle, task);
    }

    public static void stop(VehicleEntity vehicle, ServerPlayer player, boolean silent) {
        RunwayTower.releaseFromAll(vehicle.m_19879_());
        Task removed = ACTIVE_TASKS.remove(vehicle.m_19879_());
        AirdropManager.cancelDrop(vehicle);
        if(removed!=null){
            releaseGroundTraffic(removed);
            ChunkForceLoadManager.release(removed.missionLevel,removed.corridor);
            ChunkForceLoadManager.release(removed.missionLevel,removed.approachLease);
            C2Server.revoke(removed.aircraftId);
            C2WorldState.done(removed.missionLevel,removed.aircraftId);
        }
        if(removed!=null && removed.isUnmannedCas){
            UnitRegistry.release(removed.missionLevel,removed.aircraftId);
            AirdropSortieManager.cleanupPilot(vehicle.m_19879_(),"Flight ended");
        }
        vehicle.setLoiterActive(false);
        if (removed != null && removed.loadout != null && removed.loadout.mode() == AircraftCatalog.Q5_NUKE) {
            vehicle.setForwardInputDown(false);
            vehicle.setSprintInputDown(false);
        }
        if (removed != null && removed.isUnmannedCas) {
            CasMissionManager.cleanupPilot(vehicle.m_19879_(), "CAS task ended");
        }
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setDownInputDown(false);
        if (player != null) {
            NetworkHandler.sendStatusToClient(player, vehicle.m_19879_(), MODE_OFF, PHASE_NONE, "", 0f, 0f, 0f);
            if (!silent && removed != null) {
                player.m_5661_(Component.m_237113_("§e[飞控系统] 已解除托管，移交手动控制"), true);
            }
        }
    }

    private static double findNearestConnectorX(AirportConfig.Airport ap, double curX) {
        if (ap.connectorXs == null || ap.connectorXs.length == 0) {
            return curX;
        }
        double best = ap.connectorXs[0];
        double bestD = Math.abs(curX - best);
        for (double cx : ap.connectorXs) {
            double d = Math.abs(curX - cx);
            if (d < bestD) {
                bestD = d;
                best = cx;
            }
        }
        return best;
    }

    private static boolean isOpenApronStand(AirportConfig.Airport.Hangar h) {
        return h != null && ("heavy".equals(h.size) || "qra".equals(h.size));
    }

    private static void buildTaxiToHangarPath(VehicleEntity vehicle, Task task) {
        AirportConfig.Airport ap = task.airport;
        AirportConfig.Airport.Hangar h = task.hangar;
        double px = vehicle.m_20185_();
        double pz = vehicle.m_20189_();
        task.taxiPath.clear();
        task.taxiStep = 0;
        if (ap.taxiwayGraph() != null) {
            planGraphTaxi(vehicle, task, new TaxiwayGraph.Point(h.entryX(), h.entryZ), Set.of(), true, false);
            if ("heavy".equals(h.size) && !task.taxiPath.isEmpty()) {
                // Pull-through heavy stands H-01..H-07: enter straight North from AMC (Z=555) into parkZ (511) nose-North!
                task.taxiPath.add(new double[]{h.parkX, h.parkZ});
            } else if ("qra".equals(h.size) && !task.taxiPath.isEmpty()) {
                appendOpenApronParkingArc(task, h);
            }
            return;
        }

        // If on/near runway (Z < 1246), exit via nearest connector to parallel taxiway Z=1262
        if (pz < ap.taxiwayZ - 16.0) {
            double connX = findNearestConnectorX(ap, px);
            task.taxiPath.add(new double[]{connX, ap.touchdownZ});
            task.taxiPath.add(new double[]{connX, ap.taxiwayZ});
        } else if (pz > ap.taxiwayZ + 10.0) {
            // If currently inside another hangar/apron, pull straight out to taxiway first
            task.taxiPath.add(new double[]{px, ap.taxiwayZ});
        }
        // Taxi along parallel taxiway directly in front of target hangar door
        task.taxiPath.add(new double[]{h.parkX, h.entryZ});
    }

    /**
     * Option B: Wide forward U-turn arc on open aprons (AMC-RAMP / QRA-APRON) so aircraft
     * roll smoothly into their stand nose-out (exitYaw) without stopping to spin in place or reverse.
     */
    private static void appendOpenApronParkingArc(Task task, AirportConfig.Airport.Hangar h) {
        boolean heavy = "heavy".equals(h.size);
        double sideMag = heavy ? 20.0 : 12.0;
        double minX = h.parkX - sideMag;
        double maxX = h.parkX + sideMag;
        // Swing past the stand in the direction we arrived from so the U-turn has a natural radius.
        double swingSign = 1.0;
        if (task.taxiPath.size() >= 2) {
            double[] prev = task.taxiPath.get(task.taxiPath.size() - 2);
            double[] last = task.taxiPath.get(task.taxiPath.size() - 1);
            if (last[0] - prev[0] < -1.0) swingSign = -1.0;
        }
        double swingX = Mth.m_14008_(h.parkX + swingSign * sideMag, minX, maxX);
        if (Math.abs(swingX - h.parkX) < 8.0) {
            swingSign = -swingSign;
            swingX = Mth.m_14008_(h.parkX + swingSign * sideMag, minX, maxX);
        }
        double midZ = (h.parkZ + h.entryZ) * 0.5;
        double backZ = h.parkZ - (heavy ? 18.0 : 11.0);
        // Replace the final sharp point at (parkX, entryZ) with a smooth wide apron loop into (parkX, parkZ).
        task.taxiPath.remove(task.taxiPath.size() - 1);
        task.taxiPath.add(new double[]{swingX, h.entryZ});
        task.taxiPath.add(new double[]{swingX, midZ});
        task.taxiPath.add(new double[]{Mth.m_14008_(h.parkX + swingSign * (sideMag * 0.45), minX, maxX), backZ});
        task.taxiPath.add(new double[]{h.parkX, backZ + 2.0});
        task.taxiPath.add(new double[]{h.parkX, h.parkZ});
    }

    private static void buildTaxiToRunwayPath(VehicleEntity vehicle, Task task) {
        AirportConfig.Airport ap = task.airport;
        double px = vehicle.m_20185_();
        double pz = vehicle.m_20189_();
        task.taxiPath.clear();
        task.taxiStep = 0;
        task.takeoffAligned = false;
        task.takeoffSpeed = 0.0;
        if (ap.taxiwayGraph() != null) {
            if (!task.plannedDepartureRoute.isEmpty()) {
                installGraphRoute(vehicle, task, task.plannedDepartureRoute);
            } else {
                planGraphTaxi(vehicle, task, departureThreshold(task), Set.of(), true, true);
            }
            return;
        }

        // If inside a hangar or on apron (Z > taxiwayZ + 6), pull straight out North to taxiway first
        if (pz > ap.taxiwayZ + 6.0) {
            task.taxiPath.add(new double[]{px, ap.taxiwayZ});
        }
        double startX = departureStartX(task);
        double startZ = departureStartZ(task);
        // If not already on the runway, route along taxiway to takeoff connector, then onto runway start
        if (pz > ap.touchdownZ + 12.0) {
            task.taxiPath.add(new double[]{startX, ap.taxiwayZ});
            task.taxiPath.add(new double[]{startX, startZ});
        } else {
            // Already on runway: just taxi to takeoff start point if far from it
            if (Math.hypot(px - startX, pz - startZ) > 15.0) {
                task.taxiPath.add(new double[]{startX, startZ});
            }
        }
    }

    private static void registerTask(Task task) {
        Task previous = ACTIVE_TASKS.put(task.vehicleId, task);
        if (previous != null) releaseGroundTraffic(previous);
    }

    private static void releaseGroundTraffic(Task task) {
        if (task.groundTraffic != null) {
            var traffic = task.groundTraffic;
            traffic.release(task.vehicleId);
            if (traffic.isEmpty()) GROUND_TRAFFIC.remove(taxiNetwork(task), traffic);
            task.groundTraffic = null;
        }
        task.radarBlocker = -1;
        task.mutualStallTicks = 0;
    }

    private static TaxiNetwork taxiNetwork(Task task) {
        return new TaxiNetwork(task.missionLevel, task.airport.touchdownX, task.airport.touchdownZ);
    }

    private static AirportTopology.GroundTraffic groundTraffic(Task task) {
        if (task.groundTraffic == null) {
            task.groundTraffic = GROUND_TRAFFIC.computeIfAbsent(taxiNetwork(task),
                    key -> new AirportTopology.GroundTraffic(key.level(), task.airport));
        }
        return task.groundTraffic;
    }

    private static TaxiwayGraph.Point departureThreshold(Task task) {
        return new TaxiwayGraph.Point(departureStartX(task), departureStartZ(task));
    }

    private static double departureRunwayLength(Task task) {
        return towerFor(task).geometry().usableLength();
    }

    private static double rapidExitAlong(AirportConfig.Airport ap, AirportConfig.Airport.Runway r) {
        TaxiwayGraph graph = ap.taxiwayGraph();
        if (graph == null || r == null) return -1.0;
        return graph.findRapidExitAlong(r);
    }

    private static TaxiwayGraph.Point taxiDestination(Task task, boolean departure) {
        return departure ? departureThreshold(task)
                : new TaxiwayGraph.Point(task.hangar.entryX(), task.hangar.entryZ);
    }

    private static boolean planGraphTaxi(VehicleEntity vehicle, Task task, TaxiwayGraph.Point destination,
                                         Set<TaxiwayGraph.Edge> excluded, boolean allowOppositeFallback, boolean isDeparture) {
        TaxiwayGraph graph = task.airport.taxiwayGraph();
        TaxiwayGraph.Point from = new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_());
        double yaw = Math.toRadians(vehicle.m_146908_());
        double dx = -Math.sin(yaw), dz = Math.cos(yaw);
        Map<TaxiwayGraph.Edge, Integer> flow = isDeparture && allowOppositeFallback ? Map.of()
                : snapshotDirectedFlow(task.missionLevel, task.airport, task);
        if (!allowOppositeFallback && task.taxiStep > 0 && task.taxiStep < task.taxiPath.size()) {
            var current = graph.edgeBetween(taxiPoint(task, task.taxiStep - 1), taxiPoint(task, task.taxiStep));
            // The aircraft owns its current physical lane. A reciprocal wait may put
            // a reverse *future* route on this edge, but it must be able to leave it.
            if (current != null && current.project(from).distance(from) <= 5.0) flow.remove(current);
        }
        boolean forbidRunwayEdges = isDeparture && !task.airport.topology().isBacktrackOnly(task.activeRunway.id)
                && !graph.isOnRunway(from, task.activeRunway.id);
        // Routine departures use the reserved path or a taxiway-only fallback. The active
        // direction snapshot is useful only for an immediate reciprocal-lock reroute or landing taxi.
        // When physically on a different runway, only its exit segment may use runway edges.
        // Passing null as the destination runway keeps the post-exit route taxiway-only.
        boolean exitOtherRunway = forbidRunwayEdges && graph.isOnRunway(from);
        String allowedRunway = exitOtherRunway ? null : task.activeRunway.id;
        List<TaxiwayGraph.Point> route = forbidRunwayEdges && !exitOtherRunway
                ? graph.routeTaxiOnly(from, destination, excluded, dx, dz, flow)
                : graph.route(from, destination, allowedRunway, Set.of(), excluded, dx, dz, false, flow);
        if (route.isEmpty() && allowOppositeFallback && !flow.isEmpty()) {
            route = forbidRunwayEdges && !exitOtherRunway
                    ? graph.routeTaxiOnly(from, destination, excluded, dx, dz, Map.of())
                    : graph.route(from, destination, allowedRunway, Set.of(), excluded, dx, dz, false);
        }
        if (route.isEmpty()) return false;
        if (!allowOppositeFallback) {
            if (route.get(0).distance(from) > 5.0 || route.size() < 2) return false;
            var first = route.get(0);
            var next = route.get(1);
            if ((next.x() - first.x()) * dx + (next.z() - first.z()) * dz < -0.1) return false;
            if (task.groundTraffic != null) task.groundTraffic.clearOppositeWait(task.vehicleId);
            task.radarBlocker = -1;
        }
        task.plannedDepartureRoute = List.of();
        task.taxiDepartureTicks = List.of();
        task.taxiGoalClearTick = 0;
        installGraphRoute(vehicle, task, route, allowOppositeFallback);
        return true;
    }

    private static void installGraphRoute(VehicleEntity vehicle, Task task, List<TaxiwayGraph.Point> route) {
        installGraphRoute(vehicle, task, route, true);
    }

    private static void installGraphRoute(VehicleEntity vehicle, Task task, List<TaxiwayGraph.Point> route, boolean releaseClaims) {
        if (releaseClaims) releaseGroundTraffic(task);
        task.taxiPath.clear();
        for (var point : route) task.taxiPath.add(new double[]{point.x(), point.z()});
        TaxiwayGraph.Point position = new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_());
        task.taxiStep = route.size() > 1 && position.distance(route.get(0)) <= 5.0 ? 1 : 0;
    }

    private static TaxiwayGraph.Point taxiPoint(Task task, int index) {
        double[] point = task.taxiPath.get(index);
        return new TaxiwayGraph.Point(point[0], point[1]);
    }

    private static List<TaxiwayGraph.Point> taxiPoints(Task task) {
        return task.taxiPath.stream().map(p -> new TaxiwayGraph.Point(p[0], p[1])).toList();
    }

    // Only a reciprocal head-on stop permits reconsidering the route. The alternative
    // must lead forward to a free junction exit; never creep into the opposing aircraft.
    private static void resolveMutualHeadOn(VehicleEntity vehicle, Task task, boolean departure,
                                           TaxiwayGraph.Point position, TaxiwayGraph.Edge edge) {
        var wait = task.groundTraffic != null ? task.groundTraffic.oppositeWait(task.vehicleId) : null;
        int blockerId = wait != null ? wait.aircraft() : task.radarBlocker;
        Task other = ACTIVE_TASKS.get(blockerId);
        var reciprocal = other != null && other.groundTraffic != null
                ? other.groundTraffic.oppositeWait(other.vehicleId) : null;
        boolean mutual = other != null && (other.radarBlocker == task.vehicleId
                || reciprocal != null && reciprocal.aircraft() == task.vehicleId);
        if (!mutual) {
            task.mutualStallTicks = 0;
            return;
        }
        VehicleEntity blocker = findTaskVehicle(other, other.vehicleId);
        if (blocker == null) return;
        double dot = Math.cos(Math.toRadians(vehicle.m_146908_() - blocker.m_146908_()));
        if (dot > -0.5) {
            task.mutualStallTicks = 0;
            return;
        }
        int threshold = task.vehicleId < other.vehicleId ? 100 : 130;
        if (++task.mutualStallTicks < threshold) return;
        task.mutualStallTicks = 0;
        if (wait != null) edge = wait.edge();
        if (edge == null) return;
        var graph = task.airport.taxiwayGraph();
        boolean atJunction = graph.points().stream().anyMatch(p -> p.distance(position) <= 3.0
                && graph.taxiwayDegree(p) >= 3);
        // Opposite-edge admission can stop both jets well before the junction.
        // Avoid the contested outgoing edge while following the currently occupied edge to an alternate exit.
        if (atJunction || wait != null && reciprocal != null)
            planGraphTaxi(vehicle, task, taxiDestination(task, departure), Set.of(edge), false, departure);
    }

    private static boolean isPointOnRunwayZone(AirportConfig.Airport.Runway r, TaxiwayGraph.Point p) {
        return p != null && p.x() >= r.minX - 4 && p.x() <= r.maxX + 4
                && p.z() >= r.minZ - 4 && p.z() <= r.maxZ + 4;
    }

    private static AirportConfig.Airport.Runway findRunwayById(AirportConfig.Airport airport, String id) {
        if (airport == null || id == null) return null;
        for (AirportConfig.Airport.Runway r : airport.runways()) {
            if (id.equals(r.id)) return r;
        }
        return null;
    }

    private static boolean advanceGraphTaxi(VehicleEntity vehicle, Task task, boolean departure) {
        TaxiwayGraph graph = task.airport.taxiwayGraph();
        if (task.taxiPath.isEmpty()) {
            holdGround(vehicle, task);
            return false;
        }
        if (task.taxiStep >= task.taxiPath.size()) {
            if (departure) releaseGroundTraffic(task);
            return true;
        }
        // A SIPP wait is an earliest-departure time at the previous waypoint. The live
        // radar and lane/junction/corridor claims still protect against actual late arrivals.
        if (departure && task.taxiStep > 0 && task.taxiStep <= task.taxiDepartureTicks.size()
                && task.taxiDepartureTicks.get(task.taxiStep - 1) > 0
                && vehicle.m_9236_().m_46467_() - task.taxiScheduleEpoch < task.taxiDepartureTicks.get(task.taxiStep - 1)) {
            releaseUnenteredRunway(task);
            holdGround(vehicle, task);
            return false;
        }
        TaxiwayGraph.Point to = taxiPoint(task, task.taxiStep);
        TaxiwayGraph.Point position = new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_());
        TaxiwayGraph.Point from = task.taxiStep > 0 ? taxiPoint(task, task.taxiStep - 1) : position;
        TaxiwayGraph.Edge edge = graph.edgeBetween(from, to);
        AirportTopology topo = task.airport.topology();
        List<TaxiwayGraph.Point> path = taxiPoints(task);
        boolean runwayEntry = departure && isPointOnRunwayZone(task.activeRunway, to)
                && (task.taxiStep == task.taxiPath.size() - 1 || topo.isBacktrackOnly(task.activeRunway.id));
        double holdDist = task.heavyRunwayRequired ? 21.0 : 17.0;
        if (task.runwayEntryReserved && runwayEntry && position.distance(to) <= holdDist)
            task.runwayEntryCrossed = true;
        if (!groundTraffic(task).tryAdvance(task.vehicleId, path, task.taxiStep, position, departure)) {
            releaseUnenteredRunway(task);
            task.radarBlocker = -1;
            holdGround(vehicle, task);
            resolveMutualHeadOn(vehicle, task, departure, position, edge);
            return false;
        }

        // Patch 1 (Runway Crossing Guard): taxiway edge crossing ANOTHER runway must stop at ~16m
        // hold-short and confirm with that runway's tower that no takeoff roll or landing is active!
        String crossedRwId = topo.crossesRunwayId(edge);
        if (crossedRwId != null && (!crossedRwId.equals(task.activeRunway.id) || departure && !runwayEntry)) {
            AirportConfig.Airport.Runway crossedRw = findRunwayById(task.airport, crossedRwId);
            if (crossedRw != null) {
                if (position.distance(to) <= holdDist + 2.0 && !isPointOnRunwayZone(crossedRw, position)) {
                    RunwayTower crossedTower = towerFor(task, crossedRw);
                    if (!crossedTower.canCrossRunway(hasExternalRunwayObstacle(task, crossedRw))) {
                        task.radarBlocker = -1;
                        holdGround(vehicle, task);
                        return false;
                    }
                }
            }
        }

        // Hold-short line right at the runway edge (~17m from centerline, instead of 50m back on parallel taxiway!)
        if (runwayEntry && !task.runwayEntryReserved) {
            if (position.distance(to) <= holdDist + 2.0) {
                RunwayTower tower = towerFor(task);
                if (!clearRunwayEntryPath(vehicle, task, to.x(), to.z())) {
                    holdGround(vehicle, task);
                    return false;
                }
                tower.reportWaitingAtHoldShort(task.departureEnd);
                if (!tower.claimRunwayEntry(task.vehicleId, task.departureEnd, task.heavyRunwayRequired,
                        hasExternalRunwayObstacle(task, task.activeRunway))) {
                    task.radarBlocker = -1;
                    holdGround(vehicle, task);
                    return false;
                }
                task.runwayEntryReserved = true;
                task.runwayEntryCrossed = position.distance(to) <= holdDist;
            }
        }
        // Smooth arcing corner capture: never come to a dead stop and spin in place at intermediate junctions!
        boolean isLast = (task.taxiStep == task.taxiPath.size() - 1);
        boolean brakeAtEnd = isLast;
        double arriveDist = AirportTopology.GroundTraffic.arrivalRadius(path, task.taxiStep, position,
                task.heavyRunwayRequired, departure || isOpenApronStand(task.hangar) ? 1.2 : 0.85);
        if (driveGroundToPoint(vehicle, task, to.x(), to.z(), 0.32, arriveDist, brakeAtEnd)) {
            task.taxiStep++;
            task.radarBlocker = -1;
            task.mutualStallTicks = 0;
            if (departure && task.taxiStep >= task.taxiPath.size()) releaseGroundTraffic(task);
        } else if (task.radarBlocker != -1) {
            releaseUnenteredRunway(task);
            resolveMutualHeadOn(vehicle, task, departure, position, edge);
        } else {
            task.mutualStallTicks = 0;
        }
        return false;
    }

    public static boolean tick(VehicleEntity vehicle) {
        Task task = ACTIVE_TASKS.get(vehicle.m_19879_());
        if (task == null) {
            return false;
        }
        if (vehicle.m_9236_().f_46443_) {
            return true;
        }

        if(task.isUnmannedCas || !vehicle.m_20096_())C2WorldState.track(vehicle,task);
        if(task.isUnmannedCas){
            boolean valid=task.mode==MODE_AIRDROP_SORTIE?AirdropSortieManager.validPilot(vehicle):CasMissionManager.validPilot(vehicle);
            if(!valid){releaseGroundTraffic(task);AirdropManager.cancelDrop(vehicle);C2Server.revoke(task.aircraftId);return true;}
            if(task.progress==null || task.progress.m_82557_(vehicle.m_20182_())>=4){
                task.stalled=0;task.progress=vehicle.m_20182_();
            }else if(++task.stalled>4800 || task.tickCounter>72000){
                AirdropManager.cancelDrop(vehicle);
                if(vehicle.m_20096_() && task.phase==PHASE_LAUNCH_WAIT)stop(vehicle,null,true);
                else {
                    forgetTask(task.vehicleId);
                    CasMissionManager.cleanupPilot(task.vehicleId,"RTB recovery");
                    AirdropSortieManager.cleanupPilot(task.vehicleId,"RTB recovery");
                }
                return true;
            }
            double distance=Math.hypot(vehicle.m_20185_()-task.airport.touchdownX,vehicle.m_20189_()-task.airport.touchdownZ);
            boolean depleted=task.quota.bingo(vehicle.getEnergy(),task.hasNativeFuel?vehicle.getMaxEnergy():0,distance);
            boolean unsafe=task.mode==MODE_AIRDROP_SORTIE && task.phase!=PHASE_AIRDROP_DROP && task.phase!=PHASE_AIRDROP_EGRESS
                && (task.manifest==null || !task.manifest.equals(AirdropManager.manifest(vehicle)));
            if(!task.recallRequested && !task.returnToBase && (depleted || unsafe)){
                if(task.phase==PHASE_LAUNCH_WAIT || vehicle.m_20096_() &&
                        (task.phase==PHASE_TAXI_TO_RUNWAY || task.phase==PHASE_TAKEOFF_ROLL)){
                    vehicle.setPower(0);
                    vehicle.m_20256_(Vec3.f_82478_);
                    stop(vehicle,null,true);
                    return true;
                }
                if(task.phase>=PHASE_STRIKE_ENROUTE)beginReturn(task);
                else task.recallRequested=true;
            }
            if(!ChunkForceLoadManager.follow(vehicle,task)){
                vehicle.setPower(0);vehicle.m_20256_(Vec3.f_82478_);
                task.pendingPostVel=Vec3.f_82478_;return true;
            }
        }
        task.tickCounter++;
        if (task.graceTicks > 0) task.graceTicks--;
        task.pendingPostVel = null;
        task.forceZeroPowerPost = false;

        ServerPlayer driver = null;
        Entity passenger = vehicle.m_146895_();
        if (passenger instanceof ServerPlayer sp) {
            driver = sp;
        }

        if (task.airport.runways().size() > 1 && (task.phase == PHASE_ENROUTE || task.phase == PHASE_TURNING || task.phase == PHASE_ALIGNED)
                && (task.mode == MODE_AUTOLAND || task.returnToBase)
                && task.tickCounter - task.lastRunwaySelectionTick >= 80
                && (runwayBusyForLanding(task) || landingTrafficAhead(task))) {
            assignRunway(vehicle, task, false);
        }
        AirportConfig.Airport.Runway ap = task.activeRunway;
        double px = vehicle.m_20185_();
        double py = vehicle.m_20186_();
        double pz = vehicle.m_20189_();

        double dx = px - ap.touchdownX;
        double dz = pz - ap.touchdownZ;
        double fwdX = ap.fwdX();
        double fwdZ = ap.fwdZ();
        double sideX = ap.sideX();
        double sideZ = ap.sideZ();

        double along = dx * fwdX + dz * fwdZ;
        double cross = dx * sideX + dz * sideZ;
        double altAbove = py - ap.touchdownY;
        float headingErr = Mth.m_14177_(ap.headingYaw - vehicle.m_146908_());

        // Manual takeover checks (disabled for unmanned Carpet fake-player CAS missions!)
        if (!task.isUnmannedCas && task.graceTicks <= 0) {
            if (task.mode == MODE_RACETRACK && task.phase == PHASE_ALIGNED) {
                if (vehicle.downInputDown() || vehicle.backInputDown()) {
                    stop(vehicle, driver, true);
                    if (driver != null) {
                        driver.m_5661_(Component.m_237113_("§a[进近系统] 直线对准接管成功！请按 Shift 减速接地"), true);
                    }
                    return true;
                }
            } else if (task.phase == PHASE_GLIDESLOPE || task.phase == PHASE_ROLLOUT) {
                if (vehicle.forwardInputDown()) {
                    stop(vehicle, driver, true);
                    if (driver != null) {
                        driver.m_5661_(Component.m_237113_("§e[进近系统] 检测到加油门，已中断自动降落（复飞）"), true);
                    }
                    return true;
                }
            } else if (task.phase == PHASE_TAXI_TO_HANGAR || task.phase == PHASE_BACK_IN_HANGAR || task.phase == PHASE_TAXI_TO_RUNWAY) {
                // Any manual driving key (W/S/A/D) immediately cancels ground taxi so plane is NEVER glued to ground!
                if (vehicle.forwardInputDown() || vehicle.backInputDown() || vehicle.leftInputDown() || vehicle.rightInputDown()) {
                    stop(vehicle, driver, true);
                    if (driver != null) {
                        driver.m_5661_(Component.m_237113_("§e[地面滑行] 检测到手动操作，已立即解除滑行托管"), true);
                    }
                    return true;
                }
            } else if (task.phase == PHASE_TAKEOFF_ROLL || task.phase == PHASE_CLIMB) {
                if (vehicle.backInputDown() || vehicle.downInputDown()) {
                    stop(vehicle, driver, true);
                    if (driver != null) {
                        driver.m_5661_(Component.m_237113_("§e[自动起飞] 检测到减速/刹车，已中断自动起飞"), true);
                    }
                    return true;
                }
            }
        }

        switch (task.phase) {
            case PHASE_ROLLOUT:
                runRollout(vehicle, task, driver, along, cross, fwdX, fwdZ);
                break;
            case PHASE_GLIDESLOPE:
                runGlideslope(vehicle, task, driver, along, cross, altAbove, fwdX, fwdZ, sideX, sideZ);
                break;
            case PHASE_TAXI_TO_HANGAR:
                runTaxiToHangar(vehicle, task, driver);
                break;
            case PHASE_BACK_IN_HANGAR:
                runBackInHangar(vehicle, task, driver);
                break;
            case PHASE_TAXI_TO_RUNWAY:
                runTaxiToRunway(vehicle, task, driver);
                break;
            case PHASE_TAKEOFF_ROLL:
                runTakeoffRoll(vehicle, task, driver, altAbove, fwdX, fwdZ);
                break;
            case PHASE_CLIMB:
                runClimb(vehicle, task, driver, altAbove, fwdX, fwdZ);
                break;
            case PHASE_LAUNCH_WAIT:
                waitForLaunch(vehicle, task);
                break;
            case PHASE_RTB_HOLD:
                waitForReturn(vehicle, task);
                break;
            case PHASE_STRIKE_ENROUTE:
            case PHASE_STRIKE_ATTACK:
            case PHASE_STRIKE_EGRESS:
            case PHASE_STRIKE_LOOP:
            case PHASE_ORBIT:
                CasFlightDirector.tick(vehicle, task);
                break;
            case PHASE_AIRDROP_ENROUTE:
            case PHASE_AIRDROP_DROP:
            case PHASE_AIRDROP_EGRESS:
                AirdropSortieManager.tickFlight(vehicle, task);
                break;
            case PHASE_FORMATION_RENDEZVOUS:
            case PHASE_FORMATION_INGRESS:
                AerialFormationManager.tick(vehicle, task);
                break;
            case PHASE_TACTICAL_EXEC:
                TacticalAttackManager.tick(vehicle, task);
                break;
            default:
                runRacetrackOrEnroute(vehicle, task, driver, along, cross, altAbove, headingErr, fwdX, fwdZ, sideX, sideZ);
                break;
        }

        // Sync telemetry to driver HUD every 3 ticks
        if (driver != null && (task.tickCounter % 3 == 0)) {
            float distInfo = (float) Math.hypot(along, cross);
            if (task.phase == PHASE_TAXI_TO_HANGAR || task.phase == PHASE_BACK_IN_HANGAR) {
                if (task.hangar != null) {
                    distInfo = (float) Math.hypot(px - task.hangar.parkX, pz - task.hangar.parkZ);
                }
            } else if (task.phase == PHASE_TAXI_TO_RUNWAY) {
                distInfo = (float) Math.hypot(px - departureStartX(task), pz - departureStartZ(task));
            }
            String label = task.airport.name + (task.airport.runways().size() > 1 ? " [" + ap.id + "]" : "");
            if ((task.phase == PHASE_TAXI_TO_HANGAR || task.phase == PHASE_BACK_IN_HANGAR) && task.hangar != null) {
                label = task.airport.name + " [" + task.hangar.id + "]";
            }
            NetworkHandler.sendStatusToClient(
                    driver, vehicle.m_19879_(), task.mode, task.phase,
                    label, distInfo, (float) cross, (float) altAbove
            );
        }
        return true;
    }

    private static void runRacetrackOrEnroute(VehicleEntity vehicle, Task task, ServerPlayer driver,
                                              double along, double cross, double altAbove, float headingErr,
                                              double fwdX, double fwdZ, double sideX, double sideZ) {
        AirportConfig.Airport.Runway ap = task.activeRunway;

        boolean onFinalStraight = (along >= task.holdStartAlong - 20.0 && along <= task.holdEndAlong - 10.0)
                && Math.abs(cross) < 22.0
                && Math.abs(headingErr) < 18.0;

        boolean isLandingIntent = (task.mode == MODE_AUTOLAND
                || ((task.mode == MODE_CAS_STRIKE || task.mode == MODE_AIRDROP_SORTIE) && task.returnToBase));
        RunwayTower tower = towerFor(task);

        if (isLandingIntent) {
            double distToAirport = Math.hypot(along, cross);
            boolean mayday = isMaydayAircraft(vehicle, task);
            // Multi-runway landing selection ~40-50s out (before locking into a holding ring!)
            if (task.airport.runways().size() >= 2 && task.approachWave < 0
                    && (distToAirport <= 1100.0 || mayday)
                    && task.tickCounter - task.lastRunwaySelectionTick >= 30) {
                if (assignRunway(vehicle, task, false)) {
                    ap = task.activeRunway;
                    tower = towerFor(task);
                }
            }
            // Only assign a ring wave/slot once the aircraft reaches the airport approach zone (<= 750m),
            // so distant aircraft still returning from a strike never block closer aircraft from landing!
            if (distToAirport <= 750.0 || mayday) {
                ensureApproachStackSlot(task);
            } else {
                // Fast transit straight toward the visible approach stack beside the runway
                task.phase = PHASE_ENROUTE;
                double joinAlong = -340.0;
                double joinCross = 100.0;
                double tx = ap.touchdownX + joinAlong * fwdX + joinCross * sideX;
                double tz = ap.touchdownZ + joinAlong * fwdZ + joinCross * sideZ;
                Vec3 velocity = vehicle.m_20184_();
                double horizontalSpeed = Math.hypot(velocity.f_82479_, velocity.f_82481_);
                double yaw = Math.toRadians(vehicle.m_146908_());
                double dirX = horizontalSpeed > 0.1 ? velocity.f_82479_ / horizontalSpeed : -Math.sin(yaw);
                double dirZ = horizontalSpeed > 0.1 ? velocity.f_82481_ / horizontalSpeed : Math.cos(yaw);
                double maxGroundAhead = sampleGroundAhead(task.missionLevel, vehicle.m_20182_(), dirX, dirZ, 160, 12);
                double ty = Math.max(ap.holdAltitude + 44.0, maxGroundAhead + 35.0);
                if (task.isUnmannedCas) {
                    CasFlightDirector.fly(vehicle, task, new Vec3(tx, ty, tz), 1.95, 16);
                } else {
                    steerAircraftToPoint(vehicle, tx, ty, tz, 0.95f, false);
                }
                return;
            }
            boolean departuresActive = hasTakeoffQueueOnRunway(task, ap) || isTargetCorridorOutbound(task);
            boolean clearedForRecovery = tower.canLandingInterrupt(departuresActive, mayday);

            // MAYDAY emergency aircraft drops immediately to Ring 0 ahead of normal waiting rings!
            int ringLayer = mayday ? 0 : computeRingLayer(task);
            boolean hasRet = rapidExitAlong(task.airport, ap) > 0;
            long worldTick = task.missionLevel != null ? task.missionLevel.m_46467_() : task.tickCounter;
            boolean pushReady = mayday || tower.canPushNextRecovery(worldTick, hasRet, RunwayTower.isExtremeMode());
            ApproachStack.RingGeometry ring = ApproachStack.buildRing(ap, hasRet, RunwayTower.isExtremeMode(), ringLayer);
            double holdAltOffset = task.airport.topology().holdAltOffset(ap.id);
            // Any aircraft in Ring 0 (or MAYDAY) aligned on the final straight may peel off smoothly
            // once stream spacing is satisfied — never let a lagging/go-around slot freeze the entire ring!
            boolean isEligibleOnFinal = mayday || (ringLayer == 0);

            // MAYDAY may reserve an early landing slot. A normal Ring-0 aircraft acquires
            // landing priority when it actually peels off, so an aircraft waiting for the
            // marshal timer cannot leave a stale landing lock while it circles again.
            if (mayday && clearedForRecovery && along >= ring.startAlong() - 120.0 && along <= -120.0
                    && Math.abs(cross) < 45.0 && Math.abs(headingErr) < 35.0) {
                Vec3 curV = vehicle.m_20184_();
                double speedBps = Math.max(20.0, Math.hypot(curV.f_82479_, curV.f_82481_) * 20.0);
                double etaSec = Math.max(0.0, -along) / speedBps;
                if (etaSec <= RunwayTower.LANDING_HOLD_WINDOW_SEC + 3.0 || -along <= 920.0) {
                    tower.updateLandingApproach(task.vehicleId, etaSec, false, false, 0.0, mayday);
                }
            }

            // Ring-0 aircraft (or MAYDAY) peels off the final straight into glideslope!
            // Include holdAltOffset + generous 26m tolerance so Ring-1->Ring-0 transitions & close-runway
            // staggered rings (like DUAL RW-S +15m) NEVER get locked out of glideslope!
            if (clearedForRecovery && pushReady && isEligibleOnFinal
                    && along >= ring.startAlong() - 30.0 && along <= -175.0
                    && Math.abs(cross) < 38.0 && Math.abs(headingErr) < 28.0
                    && (!task.isUnmannedCas || vehicle.m_20186_() <= ap.holdAltitude + holdAltOffset + 26.0)
                    && canEnterGlideslopeStream(task, along)) {
                tower.markRecoveryPushed(worldTick);
                task.phase = PHASE_GLIDESLOPE;
                task.landingGoAroundChecked = false;
                task.glideEntryAlong = Math.min(-260.0, along);
                Vec3 curV = vehicle.m_20184_();
                task.glideHSpeed = Math.hypot(curV.f_82479_, curV.f_82481_);
                task.glideEntrySpeed = Mth.m_14008_(task.glideHSpeed, 1.05, 1.85);
                task.glideEntryAlt = Math.max(ap.touchdownY + 25.0, vehicle.m_20186_());
                double etaSec = Math.max(0.0, -along) / Math.max(20.0, task.glideEntrySpeed * 20.0);
                if (mayday || !tower.hasOtherLandingPriority(task.vehicleId)) {
                    tower.updateLandingApproach(task.vehicleId, etaSec, false, false, 0.0, mayday);
                }
                vehicle.setGearUp(false);
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_(mayday
                            ? "§c[MAYDAY 紧急迫降] 塔台已清空跑道，优先切入五边下滑道！"
                            : "§b[自动降落] 已切入长五边缓下滑道，自动放下起落架..."), true);
                }
                return;
            }

            // Fly the phase-locked layered approach ring via smooth rabbit-chasing guidance (no progressAt jumps!)
            double[] guide = ApproachStack.guideOnRing(ring, worldTick, task.approachSlot, along, cross);
            double targetAlong = guide[0];
            double targetCross = guide[1];
            double lockedSpeed = guide[2];
            double ringAlt = ApproachStack.ringAltitude(ap, ringLayer, holdAltOffset);
            if (clearedForRecovery && ringLayer == 1) {
                long ringZeroCount = ACTIVE_TASKS.values().stream().filter(other -> sameRunway(task, other)
                        && isInApproachRing(other) && other.approachWave == task.approachWave - 1).count();
                if (ringZeroCount < 2) ringAlt -= 11.0;
            }

            boolean onRingFinal = (ringLayer == 0)
                    && (along >= ring.startAlong() - 20.0 && along <= ring.endAlong() - 10.0)
                    && Math.abs(cross) < 28.0 && Math.abs(headingErr) < 20.0;
            if (Math.hypot(targetAlong - along, targetCross - cross) > 180.0) {
                task.phase = PHASE_ENROUTE;
            } else if (onRingFinal) {
                task.phase = PHASE_ALIGNED;
            } else {
                task.phase = PHASE_TURNING;
            }

            double tx = ap.touchdownX + targetAlong * fwdX + targetCross * sideX;
            double tz = ap.touchdownZ + targetAlong * fwdZ + targetCross * sideZ;
            Vec3 velocity = vehicle.m_20184_();
            double horizontalSpeed = Math.hypot(velocity.f_82479_, velocity.f_82481_);
            double yaw = Math.toRadians(vehicle.m_146908_());
            double dirX = horizontalSpeed > 0.1 ? velocity.f_82479_ / horizontalSpeed : -Math.sin(yaw);
            double dirZ = horizontalSpeed > 0.1 ? velocity.f_82481_ / horizontalSpeed : Math.cos(yaw);
            double maxGroundAhead = sampleGroundAhead(task.missionLevel, vehicle.m_20182_(), dirX, dirZ, 160, 12);
            double terrainFloor = maxGroundAhead + 28.0;
            double ty = Math.max(ringAlt, terrainFloor);

            if (task.isUnmannedCas) {
                CasFlightDirector.fly(vehicle, task, new Vec3(tx, ty, tz), lockedSpeed, 16);
            } else {
                boolean aligned = (task.phase == PHASE_ALIGNED);
                steerAircraftToPoint(vehicle, tx, ty, tz, aligned ? 0.86f : 0.95f, aligned);
            }
            return;
        }

        int nearest = 0;
        double minDistSq = Double.MAX_VALUE;
        for (int i = 0; i < task.waypoints.length; i++) {
            double da = task.waypoints[i][0] - along;
            double dc = task.waypoints[i][1] - cross;
            double d2 = da * da + dc * dc;
            if (d2 < minDistSq) {
                minDistSq = d2;
                nearest = i;
            }
        }

        double distToTrack = Math.sqrt(minDistSq);
        double targetAlong;
        double targetCross;

        if (distToTrack > 120.0) {
            task.phase = PHASE_ENROUTE;
            targetAlong = task.holdStartAlong - 30.0;
            targetCross = 0.0;
        } else {
            int lookSteps = 10;
            int targetIdx = (nearest + lookSteps) % task.waypoints.length;
            targetAlong = task.waypoints[targetIdx][0];
            targetCross = task.waypoints[targetIdx][1];

            if (onFinalStraight) {
                task.phase = PHASE_ALIGNED;
                targetAlong = Math.min(task.holdEndAlong + 15.0, along + 90.0);
                targetCross = 0.0;
            } else {
                task.phase = PHASE_TURNING;
            }
        }

        double tx = ap.touchdownX + targetAlong * fwdX + targetCross * sideX;
        double tz = ap.touchdownZ + targetAlong * fwdZ + targetCross * sideZ;
        Vec3 velocity = vehicle.m_20184_();
        double horizontalSpeed = Math.hypot(velocity.f_82479_, velocity.f_82481_);
        double yaw = Math.toRadians(vehicle.m_146908_());
        double dirX = horizontalSpeed > 0.1 ? velocity.f_82479_ / horizontalSpeed : -Math.sin(yaw);
        double dirZ = horizontalSpeed > 0.1 ? velocity.f_82481_ / horizontalSpeed : Math.cos(yaw);
        double maxGroundAhead = sampleGroundAhead(task.missionLevel, vehicle.m_20182_(), dirX, dirZ, 160, 12);
        double terrainFloor = maxGroundAhead + 28.0;
        boolean transit = distToTrack > 180.0 || (task.isUnmannedCas && distToTrack > 160.0);
        double ty = transit ? Math.max(ap.holdAltitude + 45.0, maxGroundAhead + 35.0) : ap.holdAltitude;
        boolean terrainGuard = task.phase == PHASE_ENROUTE || task.phase == PHASE_TURNING;
        if (terrainGuard) ty = Math.max(ty, terrainFloor);

        boolean aligned = (task.phase == PHASE_ALIGNED);
        float desiredPower = aligned ? 0.86f : 0.95f;
        if (altAbove < 28.0) {
            ty = Math.max(ty, ap.holdAltitude + 10.0);
            desiredPower = 1.45f;
        }
        // Keep the authoritative flight director during transit and the descent into the circuit.
        if (task.isUnmannedCas && (distToTrack > 120.0 || vehicle.m_20186_() > ap.holdAltitude + 8.0)) {
            double speed = distToTrack > 160.0 ? 1.8 : 1.65;
            CasFlightDirector.fly(vehicle, task, new Vec3(tx, ty, tz), speed, 16);
        } else {
            steerAircraftToPoint(vehicle, tx, ty, tz, desiredPower, aligned);
        }
        if (terrainGuard && task.missionLevel != null) {
            Vec3 next = vehicle.m_20184_();
            double vy = next.f_82480_;
            if (vehicle.m_20186_() < terrainFloor) {
                vy = Math.max(vy, terrainClimbRate(terrainFloor - vehicle.m_20186_()));
                vehicle.m_146926_(Math.min(vehicle.m_146909_(), -14.0f));
                vehicle.setPower(Math.max(vehicle.getPower(), 1.45f));
            }
            // fly() already checks the same swept bounds when it owns the velocity.
            if (task.pendingPostVel == null) {
                vy = terrainSafeVertical(vehicle, task.missionLevel, next.f_82479_, vy, next.f_82481_);
            }
            if (vy > next.f_82480_) {
                task.pendingPostVel = new Vec3(next.f_82479_, vy, next.f_82481_);
                vehicle.m_20256_(task.pendingPostVel);
            }
        }
    }

    /** Sample a corridor using loaded chunks only, including the centre and both wings. */
    static double sampleGroundAhead(ServerLevel level, Vec3 from, double dirX, double dirZ,
                                    int lookDistance, int halfWidth) {
        double ground = Double.NEGATIVE_INFINITY;
        if (level == null) return ground;
        for (int look = 0; look <= lookDistance; look += 8) {
            for (int wing = -2; wing <= 2; wing++) {
                double side = halfWidth * wing * 0.5;
                int x = (int) Math.floor(from.f_82479_ + dirX * look - dirZ * side);
                int z = (int) Math.floor(from.f_82481_ + dirZ * look + dirX * side);
                if (ChunkForceLoadManager.loaded(level,x,z)) {
                    ground = Math.max(ground, level.m_6924_(Heightmap.Types.MOTION_BLOCKING, x, z));
                }
            }
        }
        return ground;
    }

    static double terrainClimbRate(double deficit) {
        return Mth.m_14008_(deficit * 0.09, 0.65, 2.0);
    }

    /** Last-resort clearance across the swept aircraft bounds for the very next tick. */
    static double terrainSafeVertical(VehicleEntity vehicle, ServerLevel level, double vx, double vy, double vz) {
        if (level == null) return vy;
        AABB bounds = vehicle.m_20191_();
        int minX = (int) Math.floor(bounds.f_82288_ + Math.min(0, vx));
        int maxX = (int) Math.floor(bounds.f_82291_ + Math.max(0, vx));
        int minZ = (int) Math.floor(bounds.f_82290_ + Math.min(0, vz));
        int maxZ = (int) Math.floor(bounds.f_82293_ + Math.max(0, vz));
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (ChunkForceLoadManager.loaded(level,x,z)) {
                    double floor = level.m_6924_(Heightmap.Types.MOTION_BLOCKING, x, z) + 2.0;
                    vy = Math.max(vy, floor - bounds.f_82289_);
                }
            }
        }
        return vy;
    }

    private static void runGlideslope(VehicleEntity vehicle, Task task, ServerPlayer driver,
                                      double along, double cross, double altAbove,
                                      double fwdX, double fwdZ, double sideX, double sideZ) {
        AirportConfig.Airport.Runway ap = task.activeRunway;
        RunwayTower tower = towerFor(task);
        vehicle.setGearUp(false);

        double speedBps = Math.max(18.0, Math.max(1.05, task.glideHSpeed) * 20.0);
        double etaSec = Math.max(0.0, -along) / speedBps;
        boolean inFinalWindow = (along >= -140.0 || etaSec <= 5.0);
        boolean mayday = isMaydayAircraft(vehicle, task);
        tower.updateLandingApproach(task.vehicleId, etaSec, inFinalWindow, false, 0.0, mayday);

        // Iron Law 4: Final go-around decision point (~2-3s before touchdown)
        if (!task.landingGoAroundChecked && (along >= -75.0 || altAbove <= 9.0)) {
            task.landingGoAroundChecked = true;
            boolean unknownObs = hasExternalRunwayObstacle(task, ap);
            if (!tower.isSafeToTouchdown(task.vehicleId, tower.geometry().landingEntryEnd(), unknownObs)) {
                tower.clearLanding(task.vehicleId);
                // Re-queue go-around aircraft to the back of the approach sequence so it never blocks Ring 0!
                int newSeq = tower.allocateApproachSeq();
                task.approachWave = newSeq / ApproachStack.RING_CAPACITY;
                task.approachSlot = newSeq % ApproachStack.RING_CAPACITY;
                task.phase = PHASE_TURNING;
                vehicle.setGearUp(true);
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_("§e[塔台复飞] 跑道未净空，执行 GO_AROUND 复飞一圈！"), true);
                }
                return;
            }
        }

        boolean touchedRunway = (along >= -15.0 && (vehicle.m_20096_() || altAbove <= 1.6))
                || (along >= 0.0 && altAbove <= 2.4);
        if (touchedRunway) {
            double distFromEntry = Math.max(0.0, tower.geometry().end(tower.geometry().landingEntryEnd())
                    .progressFromThreshold(vehicle.m_20185_(), vehicle.m_20189_()));
            tower.updateLandingApproach(task.vehicleId, 0.0, true, true, distFromEntry, mayday);
            task.phase = PHASE_ROLLOUT;
            Vec3 v = vehicle.m_20184_();
            // SBW may already have applied ground friction on this tick; retain the last commanded airspeed.
            double entryH = task.glideHSpeed > 0 ? task.glideHSpeed : Math.hypot(v.f_82479_, v.f_82481_);
            task.rolloutSpeed = Math.max(0.35, entryH);
            double rapidExit = task.hangar != null ? rapidExitAlong(task.airport, ap) : -1.0;
            if (rapidExit > 0 && along < rapidExit - 25.0) {
                // Decelerate smoothly to taxi speed (0.32) right before the 45-deg obtuse rapid exit!
                double distToExit = Math.max(45.0, rapidExit - 8.0 - along);
                double v2Diff = Math.max(0.05, task.rolloutSpeed * task.rolloutSpeed - 0.32 * 0.32);
                task.rolloutDecel = Mth.m_14008_(v2Diff / (2.0 * distToExit), 0.0020, 0.018);
            } else {
                // Constant uniform deceleration formula (交接17 Section IV.C): 0% overrun on short 185m runways!
                double remainingRunway = Math.max(40.0, ap.runwayLength - Math.max(0.0, along));
                task.rolloutDecel = RunwayTower.computeLandingBrakeDecel(task.rolloutSpeed, 0.32, remainingRunway);
            }
            if (driver != null) {
                driver.m_5661_(Component.m_237113_("§f[自动降落] 主轮接地！平稳滑行减速中..."), true);
            }
            runRollout(vehicle, task, driver, along, cross, fwdX, fwdZ);
            return;
        }

        if (along > ap.runwayLength * 0.65 && altAbove > 14.0) {
            tower.clearLanding(task.vehicleId);
            task.phase = PHASE_TURNING;
            if (driver != null) {
                driver.m_5661_(Component.m_237113_("§e[自动降落] 高度偏高，自动复飞重新切入五边..."), true);
            }
            return;
        }

        double totalDist = Math.max(240.0, 10.0 - task.glideEntryAlong);
        double remainingDist = Math.max(0.0, 10.0 - along);
        double frac = Mth.m_14008_(remainingDist / totalDist, 0.0, 1.0);

        double entryAltAbove = Math.max(20.0, task.glideEntryAlt - ap.touchdownY);
        double targetAltAbove = entryAltAbove * Math.pow(frac, 0.94);
        if (along < -25.0) {
            targetAltAbove = Math.max(targetAltAbove, 6.5);
        }
        double targetY = ap.touchdownY + targetAltAbove;

        double lookAhead = Mth.m_14008_(Math.max(55.0, remainingDist * 0.25), 55.0, 110.0);
        double aimAlong = along + lookAhead;
        double tx = ap.touchdownX + aimAlong * fwdX;
        double tz = ap.touchdownZ + aimAlong * fwdZ;

        double vxToTarget = tx - vehicle.m_20185_();
        double vzToTarget = tz - vehicle.m_20189_();
        float desiredYaw = (float) Math.toDegrees(Math.atan2(-vxToTarget, vzToTarget));
        float yawErr = Mth.m_14177_(desiredYaw - vehicle.m_146908_());

        vehicle.setMouseMoveSpeedX(Mth.m_14036_(yawErr * 0.7f, -9f, 9f));
        vehicle.m_146922_(vehicle.m_146908_() + Mth.m_14036_(yawErr * 0.12f, -2.0f, 2.0f));
        vehicle.setRoll(Mth.m_14179_(0.20f, vehicle.getRoll(), 0f));
        vehicle.setDeltaRot(vehicle.getDeltaRot() * 0.75f);

        double altErr = targetY - vehicle.m_20186_();
        float targetPitch;
        if (altAbove < 6.5 && along > -65.0) {
            targetPitch = -2.5f;
        } else {
            targetPitch = Mth.m_14036_((float) (-altErr * 0.40 + 2.5), -5.0f, 7.5f);
        }
        vehicle.m_146926_(Mth.m_14179_(0.08f, vehicle.m_146909_(), targetPitch));
        vehicle.setMouseMoveSpeedY(Mth.m_14036_((float) (-altErr * 0.025), -0.6f, 0.6f));

        float targetPower = (float) (0.24 + 0.60 * frac);
        vehicle.setPower(Mth.m_14179_(0.03f, vehicle.getPower(), targetPower));

        double touchdownSpeed = 1.05;
        double targetHSpeed = touchdownSpeed + (task.glideEntrySpeed - touchdownSpeed) * frac;

        // Feed forward the descent rate needed to follow the same path at the higher approach speed.
        double pathVy = -entryAltAbove * 0.94 * targetHSpeed / totalDist;
        double targetVy = Mth.m_14008_(altErr * 0.08 + pathVy, -0.35, 0.12);
        if (altAbove < 5.5 && along > -55.0) {
            targetVy = Mth.m_14008_(targetVy, -0.075, 0.01);
        }

        double rad = Math.toRadians(desiredYaw);
        double wantVx = -Math.sin(rad) * targetHSpeed;
        double wantVz = Math.cos(rad) * targetHSpeed;

        Vec3 curVel = vehicle.m_20184_();
        double blend = 0.045;
        double newVx = curVel.f_82479_ + (wantVx - curVel.f_82479_) * blend;
        double newVy = curVel.f_82480_ + (targetVy - curVel.f_82480_) * 0.14;
        double newVz = curVel.f_82481_ + (wantVz - curVel.f_82481_) * blend;
        Vec3 nextVel = new Vec3(newVx, newVy, newVz);
        task.glideHSpeed = Math.hypot(newVx, newVz);
        vehicle.m_20256_(nextVel);
        task.pendingPostVel = nextVel;
    }

    private static void runRollout(VehicleEntity vehicle, Task task, ServerPlayer driver,
                                   double along, double cross, double fwdX, double fwdZ) {
        AirportConfig.Airport.Runway ap = task.activeRunway;
        RunwayTower tower = towerFor(task);
        double distFromEntry = Math.max(0.0, tower.geometry().end(tower.geometry().landingEntryEnd())
                .progressFromThreshold(vehicle.m_20185_(), vehicle.m_20189_()));
        tower.updateLandingApproach(task.vehicleId, 0.0, true, true, distFromEntry, isMaydayAircraft(vehicle, task));

        vehicle.setPower(0f);
        vehicle.setDownInputDown(false);
        vehicle.setGearUp(false);
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setDeltaRot(0f);
        vehicle.setRoll(Mth.m_14179_(0.25f, vehicle.getRoll(), 0f));
        float rolloutPitch = task.rolloutSpeed > 0.65 ? -5.0f : 0.0f;
        vehicle.m_146926_(Mth.m_14179_(0.18f, vehicle.m_146909_(), rolloutPitch));

        float yawErr = Mth.m_14177_(ap.headingYaw - vehicle.m_146908_());
        float nextRollYaw = vehicle.m_146908_() + Mth.m_14036_(yawErr * 0.22f, -2.5f, 2.5f);
        vehicle.m_146922_(nextRollYaw);
        vehicle.setServerYaw(nextRollYaw);

        // Nominal braking is calculated from the actual touchdown point and speed.
        double decel = task.rolloutDecel;
        if (along > ap.runwayLength * 0.85) {
            decel = Math.max(decel * 1.8, 0.018);
        }
        task.rolloutSpeed = Math.max(0.0, task.rolloutSpeed - decel);

        // Rolling rapid-exit transition on East Airbase: smoothly turn onto the 45-deg obtuse exit without stopping dead!
        double rapidExit = task.hangar != null ? rapidExitAlong(task.airport, ap) : -1.0;
        if (rapidExit > 0 && task.rolloutSpeed <= 0.35 && along >= rapidExit - 22.0 && along <= rapidExit + 8.0) {
            buildTaxiToHangarPath(vehicle, task);
            task.phase = PHASE_TAXI_TO_HANGAR;
            if (driver != null) {
                driver.m_5661_(Component.m_237113_("§6[快速脱离] 减速到位，顺滑切入 45° 快速脱离道滑回 " + task.hangar.id + "..."), true);
            }
            return;
        }

        if (task.rolloutSpeed < 0.02 || along > ap.runwayLength * 0.90) {
            Vec3 zero = new Vec3(0.0, -0.04, 0.0);
            vehicle.setPower(0f);
            vehicle.m_20256_(zero);
            task.pendingPostVel = zero;
            task.forceZeroPowerPost = true;

            // If this airport has a configured hangar, automatically chain into Taxi-to-Hangar!
            if (task.hangar != null) {
                buildTaxiToHangarPath(vehicle, task);
                task.phase = PHASE_TAXI_TO_HANGAR;
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_("§6[自动滑行] 跑道刹停完成！正在自动滑回机库 " + task.hangar.id + "..."), true);
                }
            } else {
                stop(vehicle, driver, true);
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_("§a[自动降落] ✅ 已稳稳停靠于 " + task.airport.name), true);
                }
            }
            return;
        }

        double vx = fwdX * task.rolloutSpeed;
        double vz = fwdZ * task.rolloutSpeed;
        if (Math.abs(cross) > 0.4) {
            double corr = Mth.m_14008_(-cross * 0.018, -0.06, 0.06);
            vx += ap.sideX() * corr;
            vz += ap.sideZ() * corr;
        }
        double vy = Math.min(vehicle.m_20184_().f_82480_, -0.04);
        Vec3 nextVel = new Vec3(vx, vy, vz);
        vehicle.m_20256_(nextVel);
        task.pendingPostVel = nextVel;
        task.forceZeroPowerPost = true;
    }

    // ==================== GROUND TAXI TO HANGAR & NOSE-OUT BACK-IN ====================

    private static void runTaxiToHangar(VehicleEntity vehicle, Task task, ServerPlayer driver) {
        RunwayTower tower = towerFor(task);
        if (!isOnRunwayZone(task.activeRunway, vehicle)) {
            tower.clearLanding(task.vehicleId);
        } else if (tower.activeLanding() != null && tower.activeLanding().aircraftId == task.vehicleId) {
            double distFromEntry = Math.max(0.0, tower.geometry().end(tower.geometry().landingEntryEnd())
                    .progressFromThreshold(vehicle.m_20185_(), vehicle.m_20189_()));
            // Mark vacating=true so trailing aircraft on short final don't trigger a false GO_AROUND
            // when we are already >= 130m down-runway and turning onto the exit taxiway!
            tower.updateLandingApproach(task.vehicleId, 0.0, true, true, distFromEntry,
                    isMaydayAircraft(vehicle, task), true);
        }
        if (task.airport.taxiwayGraph() != null && !advanceGraphTaxi(vehicle, task, false)) return;
        if (task.taxiStep >= task.taxiPath.size()) {
            task.runwayEntryReserved = false;
            task.runwayEntryCrossed = false;
            task.phase = PHASE_BACK_IN_HANGAR;
            if (driver != null && task.hangar != null) {
                String msg = isOpenApronStand(task.hangar)
                        ? "§d[机位停泊] 抵达 " + task.hangar.id + "，正在顺滑对中停稳..."
                        : "§d[机库停泊] 抵达 " + task.hangar.id + " 门口，正在调头机头朝外并精确对中倒车入库...";
                driver.m_5661_(Component.m_237113_(msg), true);
            }
            return;
        }
        double[] wp = task.taxiPath.get(task.taxiStep);
        boolean isLast = (task.taxiStep == task.taxiPath.size() - 1);
        // Smooth arcing corner on intermediate waypoints (4.2m); exact alignment on final hangar door waypoint (0.6m)
        boolean reached = driveGroundToPoint(vehicle, task, wp[0], wp[1], 0.30, isLast ? 0.65 : 4.2, isLast);
        if (reached) {
            task.taxiStep++;
        }
    }

    private static void runBackInHangar(VehicleEntity vehicle, Task task, ServerPlayer driver) {
        AirportConfig.Airport.Hangar h = task.hangar;
        if (h == null) {
            stop(vehicle, driver, true);
            return;
        }

        if (task.groundTraffic != null && !task.taxiPath.isEmpty()) {
            var position = new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_());
            if (position.distance(taxiPoint(task, task.taxiPath.size() - 1)) > AirportTopology.GroundTraffic.JUNCTION_RADIUS)
                releaseGroundTraffic(task);
        }

        vehicle.setGearUp(false);
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setDeltaRot(0f);
        vehicle.setRoll(Mth.m_14179_(0.3f, vehicle.getRoll(), 0f));
        vehicle.m_146926_(Mth.m_14179_(0.3f, vehicle.m_146909_(), 0f));
        vehicle.setPower(0.04f);

        // Step 1: Turn nose cleanly to face OUT of the hangar (exitYaw) while nudging X onto yellow centerline
        float yawErr = Mth.m_14177_(h.exitYaw - vehicle.m_146908_());
        float alignedYaw = vehicle.m_146908_() + Mth.m_14036_(yawErr * 0.25f, -4.5f, 4.5f);
        vehicle.m_146922_(alignedYaw);
        vehicle.setServerYaw(alignedYaw);

        double dx = h.parkX - vehicle.m_20185_();
        double dz = h.parkZ - vehicle.m_20189_();

        boolean openApron = isOpenApronStand(h);
        if (!openApron && Math.abs(yawErr) > 2.5f) {
            double nudgeX = Mth.m_14008_(dx * 0.12, -0.08, 0.08);
            Vec3 hold = new Vec3(nudgeX, -0.04, 0.0);
            vehicle.m_20256_(hold);
            task.pendingPostVel = hold;
            task.forceZeroPowerPost = true;
            return;
        }

        // Step 2: Settle into stand (open apron already arrived forward nose-out; closed shelter backs in)
        boolean parked = openApron
                ? (Math.hypot(dx, dz) < 1.5 && Math.abs(yawErr) < 6.0f)
                : (Math.abs(dz) < 0.35 && Math.abs(dx) < 0.15);
        if (parked) {
            float finalYaw = vehicle.m_146908_() + Mth.m_14177_(h.exitYaw - vehicle.m_146908_());
            vehicle.m_146922_(finalYaw);
            vehicle.f_19859_ = finalYaw;
            vehicle.setServerYaw(finalYaw);
            Vec3 zero = new Vec3(0.0, 0.0, 0.0);
            vehicle.setPower(0f);
            vehicle.m_20256_(zero);
            task.pendingPostVel = zero;
            task.forceZeroPowerPost = true;
            boolean wasCas = task.isUnmannedCas;
            boolean wasAirdrop = task.mode == MODE_AIRDROP_SORTIE;
            int vid = vehicle.m_19879_();
            ServerPlayer commander = wasAirdrop ? AirdropSortieManager.getCommander(vid)
                    : (wasCas ? CasMissionManager.getCommander(vid) : null);
            stop(vehicle, driver, true);
            if (wasAirdrop) {
                AirdropSortieManager.cleanupPilot(vid, "Airdrop RTB Complete");
                if (commander != null) {
                    commander.m_5661_(Component.m_237113_("§a[C-130空投] ✅ 运输机已安全返航并停泊回 " + h.id + "，待命下一次空投！"), false);
                }
            } else if (wasCas) {
                CasMissionManager.cleanupPilot(vid, "CAS RTB Complete");
                if (commander != null) {
                    commander.m_5661_(Component.m_237113_("§a[CAS 空中支援] ✅ 战机已安全返航并精准倒车入库 " + h.id + "，假人飞行员已撤离！"), false);
                }
            } else if (driver != null) {
                driver.m_5661_(Component.m_237113_("§a[机库停泊] ✅ 已精准居中倒车入库 " + h.id + "（机头朝外待命）"), true);
            }
            return;
        }

        double vx = Mth.m_14008_(dx * 0.22, -0.10, 0.10);
        double vz = Mth.m_14008_(dz * 0.08, -0.18, 0.18);
        if (Math.abs(dz) > 0.5 && Math.abs(vz) < 0.06) {
            vz = Math.signum(dz) * 0.06;
        }
        double radarScale = groundRadar(vehicle, task, dx / Math.max(0.01, Math.hypot(dx, dz)),
                dz / Math.max(0.01, Math.hypot(dx, dz)));
        vx *= radarScale; vz *= radarScale;
        Vec3 backVel = new Vec3(vx, -0.04, vz);
        vehicle.m_20256_(backVel);
        task.pendingPostVel = backVel;
        task.forceZeroPowerPost = true;
    }

    // ==================== GROUND TAXI TO RUNWAY & AUTO TAKEOFF ====================

    private static void runTaxiToRunway(VehicleEntity vehicle, Task task, ServerPlayer driver) {
        AirportConfig.Airport.Runway ap = task.activeRunway;
        RunwayTower tower = towerFor(task);

        if (task.airport.taxiwayGraph() != null && !advanceGraphTaxi(vehicle, task, true)) return;
        if (task.taxiStep < task.taxiPath.size()) {
            double[] wp = task.taxiPath.get(task.taxiStep);
            boolean isLast = (task.taxiStep == task.taxiPath.size() - 1);
            // Hold short right at the runway edge (~17m from centerline) until the tower clears entry
            double holdDist = task.heavyRunwayRequired ? 21.0 : 17.0;
            double distToEnd = Math.hypot(vehicle.m_20185_() - wp[0], vehicle.m_20189_() - wp[1]);
            if (isLast && task.runwayEntryReserved && distToEnd <= holdDist) task.runwayEntryCrossed = true;
            if (isLast && !task.runwayEntryReserved) {
                if (distToEnd <= holdDist + 2.0) {
                    if (!clearRunwayEntryPath(vehicle, task, wp[0], wp[1])) {
                        holdGround(vehicle, task);
                        return;
                    }
                    tower.reportWaitingAtHoldShort(task.departureEnd);
                    if (!tower.claimRunwayEntry(task.vehicleId, task.departureEnd, task.heavyRunwayRequired,
                            hasExternalRunwayObstacle(task, ap))) {
                        vehicle.setGearUp(false);
                        vehicle.setPower(0f);
                        Vec3 hold = new Vec3(0.0, -0.04, 0.0);
                        vehicle.m_20256_(hold);
                        task.pendingPostVel = hold;
                        task.forceZeroPowerPost = true;
                        return;
                    }
                    task.runwayEntryReserved = true;
                    task.runwayEntryCrossed = distToEnd <= holdDist;
                }
            }
            boolean reached = driveGroundToPoint(vehicle, task, wp[0], wp[1], 0.30, isLast ? 1.2 : 4.2, isLast);
            if (reached) {
                task.taxiStep++;
            } else if (task.radarBlocker != -1) {
                releaseUnenteredRunway(task);
            }
            return;
        }

        if (!task.runwayEntryReserved) {
            double yaw = Math.toRadians(departureYaw(task));
            if (!clearRunwayEntryPath(vehicle, task, vehicle.m_20185_() - Math.sin(yaw),
                    vehicle.m_20189_() + Math.cos(yaw))) {
                holdGround(vehicle, task);
                return;
            }
            tower.reportWaitingAtHoldShort(task.departureEnd);
            if (!tower.claimRunwayEntry(task.vehicleId, task.departureEnd, task.heavyRunwayRequired,
                    hasExternalRunwayObstacle(task, ap))) {
                holdGround(vehicle, task);
                return;
            }
            task.runwayEntryReserved = true;
            task.runwayEntryCrossed = true;
        }
        // At runway takeoff start point: align nose precisely down departureYaw (supports both END_A & END_B!)
        vehicle.setGearUp(false);
        vehicle.setPower(0f);
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setDeltaRot(0f);
        vehicle.setLeftInputDown(false);
        vehicle.setRightInputDown(false);
        vehicle.setRoll(Mth.m_14179_(0.3f, vehicle.getRoll(), 0f));
        vehicle.m_146926_(Mth.m_14179_(0.3f, vehicle.m_146909_(), 0f));

        float depYaw = departureYaw(task);
        double tFwdX = -Math.sin(Math.toRadians(depYaw));
        double tFwdZ = Math.cos(Math.toRadians(depYaw));
        double crossTakeoff = takeoffCrossTrack(vehicle, task, tFwdX, tFwdZ);
        double correction = Mth.m_14008_(-crossTakeoff * 0.3, -0.18, 0.18);
        Vec3 hold = new Vec3(-tFwdZ * correction, -0.04, tFwdX * correction);
        vehicle.m_20256_(hold);
        task.pendingPostVel = hold;
        task.forceZeroPowerPost = true;

        float yawErr = Mth.m_14177_(depYaw - vehicle.m_146908_());
        float nextYaw = vehicle.m_146908_() + Mth.m_14036_(yawErr * 0.25f, -4.5f, 4.5f);
        vehicle.m_146922_(nextYaw);
        vehicle.setServerYaw(nextYaw);

        if (Math.abs(yawErr) > 0.8f || Math.abs(crossTakeoff) > 0.25) {
            task.takeoffAlignHoldTicks = 0;
            return;
        }

        // Hold dead-straight at the takeoff threshold for 1 second (20 ticks) even while pre-positioned (Iron Laws 1 & 5)
        lockTakeoffHeading(vehicle, task);
        if (task.takeoffAlignHoldTicks < 20) {
            task.takeoffAlignHoldTicks++;
            return;
        }

        // Already aligned & held 1s! Wait with brakes locked until tower clears takeoff roll (0-tick launch!)
        if (!tower.canStartTakeoffRoll(task.vehicleId, hasExternalRunwayObstacle(task, ap))) {
            return;
        }

        // Aligned & cleared! Compute realistic runway-scaled takeoff roll acceleration & rotation speed.
        double vr = task.heavyRunwayRequired ? 1.38 : 1.52;
        double availRunway = departureRunwayLength(task);
        double targetRollDist = RunwayTower.computeTargetRollDist(availRunway, task.heavyRunwayRequired);
        double startSpeed = 0.08;
        task.takeoffSpeed = startSpeed;
        task.takeoffVr = vr;
        task.takeoffTargetRollDist = targetRollDist;
        task.takeoffAccel = Mth.m_14008_((vr * vr - startSpeed * startSpeed) / (2.0 * targetRollDist), 0.0035, 0.011);
        task.takeoffLiftoffVy = 0.0;
        task.takeoffAlignHoldTicks = 0;
        task.runwayEntryReserved = false;
        task.runwayEntryCrossed = false;
        releaseGroundTraffic(task);
        tower.beginTakeoffRoll(task.vehicleId, task.departureEnd, targetRollDist, task.heavyRunwayRequired);
        task.phase = PHASE_TAKEOFF_ROLL;
        if (driver != null) {
            driver.m_5661_(Component.m_237113_("§e[自动起飞] 已对准跑道中线，推满油门滑跑起飞！"), true);
        }
    }

    private static void runTakeoffRoll(VehicleEntity vehicle, Task task, ServerPlayer driver,
                                       double altAbove, double ignoredFwdX, double ignoredFwdZ) {
        AirportConfig.Airport.Runway ap = task.activeRunway;
        float depYaw = departureYaw(task);
        double tFwdX = -Math.sin(Math.toRadians(depYaw));
        double tFwdZ = Math.cos(Math.toRadians(depYaw));

        RunwayTower tower = towerFor(task);
        double distFromStart = (vehicle.m_20185_() - departureStartX(task)) * tFwdX
                + (vehicle.m_20189_() - departureStartZ(task)) * tFwdZ;
        double vrCheck = task.takeoffVr > 0.5 ? task.takeoffVr : 1.48;
        boolean extremeLiftoffReady = task.takeoffSpeed >= vrCheck && task.takeoffLiftoffVy > 0.08 && task.stalled < 10;
        tower.updateTakeoffProgress(task.vehicleId, Math.max(0.0, distFromStart), altAbove, true, extremeLiftoffReady);

        vehicle.setGearUp(false);
        vehicle.setDownInputDown(false);
        lockTakeoffHeading(vehicle, task);

        boolean q5 = task.loadout != null && task.loadout.mode() == AircraftCatalog.Q5_NUKE;
        if (q5) {
            vehicle.setSprintInputDown(true);
            vehicle.setForwardInputDown(true);
        }
        vehicle.setPower(Mth.m_14179_(0.08f, vehicle.getPower(), q5 ? 3.0f : 1.85f));
        double vr = task.takeoffVr > 0.5 ? task.takeoffVr : 1.48;
        double accel = task.takeoffAccel > 0.001 ? task.takeoffAccel : 0.0055;
        task.takeoffSpeed = Math.min(vr + 0.20, task.takeoffSpeed + accel);

        double vy = -0.04;
        if (task.takeoffSpeed >= vr) {
            // Smooth gentle liftoff (~9 deg climb) instead of instant vertical pop
            float pitch = Mth.m_14179_(0.10f, vehicle.m_146909_(), -9.5f);
            vehicle.m_146926_(pitch);
            vehicle.setServerPitch(pitch);
            double targetVy = task.takeoffSpeed * Math.tan(Math.toRadians(9.0));
            task.takeoffLiftoffVy = Mth.m_14139_(0.08, task.takeoffLiftoffVy, targetVy);
            vy = task.takeoffLiftoffVy;
            if (altAbove >= 4.0) {
                task.phase = PHASE_CLIMB;
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_("§b[自动起飞] 离地升空！自动收起起落架爬升至巡航高度..."), true);
                }
            }
        } else if (task.takeoffSpeed >= vr * 0.86) {
            // Nose-gear rotation while main wheels stay on runway
            float pitch = Mth.m_14179_(0.08f, vehicle.m_146909_(), -7.5f);
            vehicle.m_146926_(pitch);
            vehicle.setServerPitch(pitch);
        } else {
            float pitch = Mth.m_14179_(0.2f, vehicle.m_146909_(), 0.0f);
            vehicle.m_146926_(pitch);
            vehicle.setServerPitch(pitch);
        }

        double crossTakeoff = takeoffCrossTrack(vehicle, task, tFwdX, tFwdZ);
        double correction = Mth.m_14008_(-crossTakeoff * 0.14, -0.10, 0.10);
        Vec3 rollVel = new Vec3(tFwdX * task.takeoffSpeed - tFwdZ * correction, vy,
                tFwdZ * task.takeoffSpeed + tFwdX * correction);
        vehicle.m_20256_(rollVel);
        task.pendingPostVel = rollVel;
    }

    private static void runClimb(VehicleEntity vehicle, Task task, ServerPlayer driver,
                                 double altAbove, double ignoredFwdX, double ignoredFwdZ) {
        AirportConfig.Airport.Runway ap = task.activeRunway;
        float depYaw = departureYaw(task);
        double tFwdX = -Math.sin(Math.toRadians(depYaw));
        double tFwdZ = Math.cos(Math.toRadians(depYaw));

        RunwayTower tower = towerFor(task);
        double distFromStart = (vehicle.m_20185_() - departureStartX(task)) * tFwdX
                + (vehicle.m_20189_() - departureStartZ(task)) * tFwdZ;
        boolean extremeLiftoffReady = task.takeoffSpeed >= 1.2 && task.stalled < 10;
        tower.updateTakeoffProgress(task.vehicleId, Math.max(0.0, distFromStart), altAbove, false, extremeLiftoffReady);

        if (altAbove > 6.0) {
            vehicle.setGearUp(true);
        }

        lockTakeoffHeading(vehicle, task);
        float pitch = Mth.m_14179_(0.08f, vehicle.m_146909_(), -9.5f);
        vehicle.m_146926_(pitch);
        vehicle.setServerPitch(pitch);
        boolean q5 = task.loadout != null && task.loadout.mode() == AircraftCatalog.Q5_NUKE;
        if (q5) {
            vehicle.setSprintInputDown(true);
            vehicle.setForwardInputDown(true);
        }
        vehicle.setPower(Mth.m_14179_(0.06f, vehicle.getPower(), q5 ? 3.0f : 1.50f));

        task.takeoffSpeed = Math.min(1.75, task.takeoffSpeed + 0.008);
        double vx = tFwdX * task.takeoffSpeed;
        double vz = tFwdZ * task.takeoffSpeed;
        double targetVy = task.takeoffSpeed * Math.tan(Math.toRadians(9.5));
        task.takeoffLiftoffVy = Mth.m_14139_(0.10, Math.max(task.takeoffLiftoffVy, vehicle.m_20184_().f_82480_), targetVy);
        double vy = task.takeoffLiftoffVy;
        double terrain = sampleGroundAhead(task.missionLevel, vehicle.m_20182_(), tFwdX, tFwdZ, 112, 10);
        double climbGoal = Math.max(ap.holdAltitude - 4.0, terrain + 28.0);
        if (terrain > ap.touchdownY + 6 && vehicle.m_20186_() < terrain + 28.0) {
            vy = Math.max(vy, terrainClimbRate(terrain + 28.0 - vehicle.m_20186_()));
        }
        vy = terrainSafeVertical(vehicle, task.missionLevel, vx, vy, vz);
        task.pendingPostVel = new Vec3(vx, vy, vz);
        vehicle.m_20256_(task.pendingPostVel);

        if (vehicle.m_20186_() >= climbGoal) {
            if(task.recallRequested){beginReturn(task);return;}
            if (AerialFormationManager.onClimbComplete(vehicle, task)) {
                return;
            }
            if (task.mode == MODE_AIRDROP_SORTIE && !task.returnToBase) {
                task.phase = PHASE_AIRDROP_ENROUTE;
                task.stageTicks = 0;
                ServerPlayer cmd = AirdropSortieManager.getCommander(vehicle.m_19879_());
                if (cmd != null) {
                    cmd.m_5661_(Component.m_237113_(task.airdropQrf
                            ? "§b[C-130快反空投] ✈ 正在飞往战区"
                            : "§a[C-130常规空投] ✈ 已离地爬升完毕，正全速飞往空投落点！"), false);
                }
            } else if (task.mode == MODE_CAS_STRIKE && !task.returnToBase) {
                task.phase = task.recallRequested ? PHASE_RTB_HOLD : PHASE_STRIKE_ENROUTE;
                if (task.recallRequested) spawnDecoyFlares(vehicle, 12);
                ServerPlayer cmd = CasMissionManager.getCommander(vehicle.m_19879_());
                if (cmd != null) {
                    cmd.m_5661_(Component.m_237113_("§6[CAS 空中支援] ✈ 战机已起飞爬升完毕，正高速奔袭目标坐标！"), false);
                }
            } else {
                vehicle.m_146926_(0f);
                vehicle.setPower(0.95f);
                stop(vehicle, driver, true);
                if (driver != null) {
                    driver.m_5661_(Component.m_237113_("§a[自动起飞] ✅ 已爬升至巡航高度 Y=" + (int) ap.holdAltitude + "，移交手动控制！"), true);
                }
            }
        }
    }

    private static double takeoffCrossTrack(VehicleEntity vehicle, Task task, double fwdX, double fwdZ) {
        return -(vehicle.m_20185_() - departureStartX(task)) * fwdZ + (vehicle.m_20189_() - departureStartZ(task)) * fwdX;
    }

    private static void lockTakeoffHeading(VehicleEntity vehicle, Task task) {
        // Keep angle continuous with current yRot (avoid +/-360 deg jump that breaks SBW client tickLerp!)
        float curYaw = vehicle.m_146908_();
        float alignedYaw = curYaw + Mth.m_14177_(departureYaw(task) - curYaw);
        vehicle.m_146922_(alignedYaw);
        vehicle.f_19859_ = alignedYaw;
        vehicle.setServerYaw(alignedYaw);
        vehicle.setRoll(0f);
        vehicle.setDeltaRot(0f);
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setLeftInputDown(false);
        vehicle.setRightInputDown(false);
    }

    // ==================== UNMANNED CAS AIRSTRIKE PHASES ====================

    static void spawnDecoyFlares(VehicleEntity vehicle, int count) {
        if (!(vehicle.m_9236_() instanceof ServerLevel level)) return;
        double rad = Math.toRadians(vehicle.m_146908_());
        double backX = Math.sin(rad);
        double backZ = -Math.cos(rad);
        for (int i = 0; i < count; i++) {
            FlareDecoyEntity flare = new FlareDecoyEntity(ModEntities.FLARE_DECOY.get(), level);
            flare.m_6034_(vehicle.m_20185_(), vehicle.m_20186_() - 0.5, vehicle.m_20189_());
            double spread = (i % 2 == 0 ? 1.0 : -1.0) * (0.35 + 0.12 * i);
            Vec3 dir = new Vec3(backX + Math.cos(rad) * spread, -0.45, backZ + Math.sin(rad) * spread);
            flare.decoyShoot(vehicle, dir, 0.9f, 8.0f);
            level.m_7967_(flare);
        }
    }

    /**
     * Smooth arcing ground taxi helper: rolls continuously through corners instead of abrupt stop-and-pivot.
     */
    private static boolean driveGroundToPoint(VehicleEntity vehicle, Task task,
                                              double tx, double tz, double maxSpeed, double arriveDist, boolean brakeAtEnd) {
        vehicle.setGearUp(false);
        vehicle.setDownInputDown(false);
        vehicle.setMouseMoveSpeedX(0f);
        vehicle.setMouseMoveSpeedY(0f);
        vehicle.setDeltaRot(0f);
        vehicle.setRoll(Mth.m_14179_(0.3f, vehicle.getRoll(), 0f));
        vehicle.m_146926_(Mth.m_14179_(0.3f, vehicle.m_146909_(), 0f));
        vehicle.setPower(0.06f);

        double dx = tx - vehicle.m_20185_();
        double dz = tz - vehicle.m_20189_();
        double dist = Math.hypot(dx, dz);
        if (dist <= arriveDist) {
            if (brakeAtEnd) {
                Vec3 stopV = new Vec3(0.0, -0.04, 0.0);
                vehicle.m_20256_(stopV);
                task.pendingPostVel = stopV;
                task.forceZeroPowerPost = true;
            }
            return true;
        }

        var steering = AirportTopology.GroundTraffic.steer(vehicle.m_146908_(),
                new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_()), new TaxiwayGraph.Point(tx, tz),
                task.heavyRunwayRequired, maxSpeed, brakeAtEnd, task.phase == PHASE_TAXI_TO_RUNWAY ? 0.14 : 0.04);
        vehicle.m_146922_((float)steering.yaw());
        vehicle.setServerYaw((float)steering.yaw());
        double dirX = steering.dirX(), dirZ = steering.dirZ();
        double speed = steering.speed();
        speed *= groundRadar(vehicle, task, dirX, dirZ);
        if (speed == 0) {
            holdGround(vehicle, task);
            return false;
        }
        double vx = dirX * speed;
        double vz = dirZ * speed;
        Vec3 taxiVel = new Vec3(vx, -0.04, vz);
        vehicle.m_20256_(taxiVel);
        task.pendingPostVel = taxiVel;
        task.forceZeroPowerPost = true;
        return false;
    }

    private static void releaseUnenteredRunway(Task task) {
        if (task.runwayEntryReserved && !task.runwayEntryCrossed) {
            towerFor(task).releaseAircraft(task.vehicleId);
            task.runwayEntryReserved = false;
        }
    }

    private static boolean clearRunwayEntryPath(VehicleEntity vehicle, Task task, double tx, double tz) {
        var position = new TaxiwayGraph.Point(vehicle.m_20185_(), vehicle.m_20189_());
        var target = new TaxiwayGraph.Point(tx, tz);
        var steering = AirportTopology.GroundTraffic.steer(vehicle.m_146908_(), position,
                target, task.heavyRunwayRequired, 0.32, true, 0.14);
        return nearestGroundRadar(vehicle, task, steering.dirX(), steering.dirZ(), target) > 35.0;
    }

    private static double groundRadar(VehicleEntity vehicle, Task task, double dirX, double dirZ) {
        return AirportTopology.GroundTraffic.radarScale(nearestGroundRadar(vehicle, task, dirX, dirZ, null));
    }

    private static double nearestGroundRadar(VehicleEntity vehicle, Task task, double dirX, double dirZ,
                                             TaxiwayGraph.Point runwayTarget) {
        if (task.missionLevel == null) return Double.POSITIVE_INFINITY;
        double px = vehicle.m_20185_(), py = vehicle.m_20186_(), pz = vehicle.m_20189_();
        var position = new TaxiwayGraph.Point(px, pz);
        double nearest = Double.POSITIVE_INFINITY;
        VehicleEntity blocker = null;
        AABB sector = new AABB(px - 35, py - 5, pz - 35, px + 35, py + 5, pz + 35);
        for (VehicleEntity other : task.missionLevel.m_45976_(VehicleEntity.class, sector)) {
            if (other == vehicle || !other.m_6084_() || Math.abs(other.m_20186_() - py) > 5) continue;
            if (AirdropManager.isCargoTethered(other) || other.m_20202_() == vehicle) continue;
            var otherPosition = new TaxiwayGraph.Point(other.m_20185_(), other.m_20189_());
            boolean blocked = runwayTarget == null
                    ? AirportTopology.GroundTraffic.inCollisionRadar(position, dirX, dirZ, otherPosition)
                    : AirportTopology.GroundTraffic.blocksRunwayEntry(position, runwayTarget, dirX, dirZ, otherPosition);
            if (blocked) {
                double distance = position.distance(otherPosition);
                if (distance < nearest) {
                    nearest = distance;
                    blocker = other;
                }
            }
        }
        double scale = AirportTopology.GroundTraffic.radarScale(nearest);
        task.radarBlocker = scale == 0 && blocker != null ? blocker.m_19879_() : -1;
        return nearest;
    }

    private static void holdGround(VehicleEntity vehicle, Task task) {
        vehicle.setGearUp(false);
        vehicle.setPower(0);
        Vec3 hold = new Vec3(0, -0.04, 0);
        vehicle.m_20256_(hold);
        task.pendingPostVel = hold;
        task.forceZeroPowerPost = true;
    }

    /**
     * Runs at TAIL of VehicleEngineUtils.aircraftEngine so our smooth glideslope/rollout/taxi/takeoff
     * velocity is never overwritten by Superb Warfare's ground idle thrust or sudden friction!
     */
    public static void postEngineTick(VehicleEntity vehicle) {
        Task task = ACTIVE_TASKS.get(vehicle.m_19879_());
        if (task == null || vehicle.m_9236_().f_46443_) {
            return;
        }
        if (task.forceZeroPowerPost) {
            vehicle.setPower(0f);
        }
        if (task.pendingPostVel != null) {
            Vec3 planned = task.pendingPostVel;
            // The native base tick subtracts gravity after travel/aircraftEngine and before move.
            // Keep commanded Q-5 airborne velocity exact, including the clearance guard.
            if (task.loadout != null && task.loadout.mode() == AircraftCatalog.Q5_NUKE
                    && (!vehicle.m_20096_() || (task.phase == PHASE_TAKEOFF_ROLL && planned.f_82480_ > 0))
                    && (task.phase == PHASE_TAKEOFF_ROLL || task.phase == PHASE_CLIMB || task.phase == PHASE_STRIKE_ENROUTE
                    || task.phase == PHASE_STRIKE_ATTACK || task.phase == PHASE_STRIKE_EGRESS
                    || task.phase == PHASE_FORMATION_RENDEZVOUS || task.phase == PHASE_FORMATION_INGRESS)) {
                planned = planned.m_82520_(0, vehicle.computed().getGravity(), 0);
            }
            vehicle.m_20256_(planned);
        }
    }

    private static void steerAircraftToPoint(VehicleEntity vehicle, double tx, double ty, double tz,
                                             float basePower, boolean keepWingsLevel) {
        double dx = tx - vehicle.m_20185_();
        double dz = tz - vehicle.m_20189_();
        float targetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float yawErr = Mth.m_14177_(targetYaw - vehicle.m_146908_());

        float mouseX = Mth.m_14036_(yawErr * 0.7f, -18f, 18f);
        vehicle.setMouseMoveSpeedX(mouseX);

        if (keepWingsLevel) {
            vehicle.setRoll(Mth.m_14179_(0.18f, vehicle.getRoll(), 0f));
            vehicle.setDeltaRot(vehicle.getDeltaRot() * 0.8f);
            vehicle.m_146922_(vehicle.m_146908_() + Mth.m_14036_(yawErr * 0.10f, -1.8f, 1.8f));
        } else {
            float rollFactor = Mth.m_14036_(1.0f - Math.abs(vehicle.getRoll()) / 32.0f, 0f, 1f);
            vehicle.setDeltaRot(vehicle.getDeltaRot() + yawErr * -0.01f * rollFactor);
        }

        double dy = ty - vehicle.m_20186_();
        float targetPitch = Mth.m_14036_((float) (dy * -0.22), -14f, 10f);
        vehicle.m_146926_(Mth.m_14179_(0.06f, vehicle.m_146909_(), targetPitch));
        vehicle.setMouseMoveSpeedY(Mth.m_14036_((float) (dy * -0.03), -1.2f, 1.0f));

        float targetPower;
        if (dy > 0) {
            targetPower = Mth.m_14036_(basePower + (float) (dy * 0.012), basePower, 1.95f);
        } else {
            targetPower = Mth.m_14036_(basePower + (float) (dy * 0.003), 0.68f, basePower);
        }
        vehicle.setPower(Mth.m_14179_(0.08f, vehicle.getPower(), targetPower));
    }
}
