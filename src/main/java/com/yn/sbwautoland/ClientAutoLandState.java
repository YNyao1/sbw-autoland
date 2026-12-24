package com.yn.sbwautoland;

import java.util.ArrayList;
import java.util.List;

public class ClientAutoLandState {
    public static int vehicleId = -1;
    public static int mode = AutoLandController.MODE_OFF;
    public static int phase = AutoLandController.PHASE_NONE;
    public static String airportName = "";
    public static float distToRunway = 0f;
    public static float crossErr = 0f;
    public static float altAboveRunway = 0f;
    public static long lastUpdateMs = 0L;

    public static int selectedAirportIndex = 0;
    public static int selectedHangarIndex = 0;

    // Live C2 tactical map telemetry
    public static class LiveJetInfo {
        public final int vehicleId;
        public final double x, y, z;
        public final float yaw;
        public final int phase;
        public final boolean hasTarget;
        public final double targetX, targetZ, runwayX, runwayZ;

        public LiveJetInfo(int vehicleId, double x, double y, double z, float yaw,
                           int phase, boolean hasTarget, double targetX, double targetZ, double runwayX, double runwayZ) {
            this.vehicleId = vehicleId;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.phase = phase;
            this.hasTarget = hasTarget;
            this.targetX = targetX;
            this.targetZ = targetZ;
            this.runwayX = runwayX;
            this.runwayZ = runwayZ;
        }
    }

    public static List<LiveJetInfo> liveJets = new ArrayList<>();
    /** 0 = empty, 1 = parked & ready (green), 2 = active mission (orange) */
    public static int[] hangarStates = new int[10];
    public static String[] hangarAircraftNames = new String[0];
    public static int[] hangarAircraftClasses = new int[0];
    public static String[] hangarAircraftKeys = new String[0];
    public static boolean hasActiveOrbitFormation;


    public static void clearAirportTelemetry() {
        liveJets = new ArrayList<>();
        hangarStates = new int[0];
        hangarAircraftNames = new String[0];
        hangarAircraftClasses = new int[0];
        hangarAircraftKeys = new String[0];
    }

    public static void update(int vId, int m, int p, String name, float dist, float cross, float alt) {
        vehicleId = vId;
        mode = m;
        phase = p;
        airportName = name != null ? name : "";
        distToRunway = dist;
        crossErr = cross;
        altAboveRunway = alt;
        lastUpdateMs = System.currentTimeMillis();
    }

    public static void clear() {
        vehicleId = -1;
        mode = AutoLandController.MODE_OFF;
        phase = AutoLandController.PHASE_NONE;
        airportName = "";
        lastUpdateMs = 0L;
    }

    public static boolean isActiveFor(int currentVehicleId) {
        if (mode == AutoLandController.MODE_OFF) return false;
        if (vehicleId != currentVehicleId) return false;
        return (System.currentTimeMillis() - lastUpdateMs) < 3000L;
    }
}
