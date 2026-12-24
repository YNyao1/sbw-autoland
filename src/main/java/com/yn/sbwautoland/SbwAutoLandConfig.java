package com.yn.sbwautoland;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;

/**
 * Forge config split into COMMON (early datapack/mixin/compat gates, config/sbw_autoland-common.toml)
 * and SERVER (per-world gameplay/admin settings, serverconfig/sbw_autoland-server.toml).
 */
public final class SbwAutoLandConfig {
    // --- COMMON config (loaded early before world/datapack sync) ---
    public static final ForgeConfigSpec.BooleanValue ENABLE_DRAGONRISE_FLIGHT_TUNING;
    public static final ForgeConfigSpec.BooleanValue ENABLE_C130_FLIGHT_TUNING;
    public static final ForgeConfigSpec.BooleanValue ENABLE_KUANGBIAO_NUKE;
    public static final ForgeConfigSpec COMMON_SPEC;

    // --- SERVER config (per-world) ---
    public static final ForgeConfigSpec.IntValue MAX_FORCE_LOADED_CHUNKS;
    public static final ForgeConfigSpec.DoubleValue KUANGBIAO_DAMAGE_SCALE;
    public static final ForgeConfigSpec.BooleanValue ENABLE_INFINITE_AMMO_BOX;
    public static final ForgeConfigSpec.BooleanValue ENABLE_TESTFIELD_COMMANDS;
    public static final ForgeConfigSpec.BooleanValue REQUIRE_OP_TO_EDIT_AIRPORTS;
    public static final ForgeConfigSpec.IntValue MAX_ACTIVE_SORTIES;
    public static final ForgeConfigSpec SERVER_SPEC;
    /** Alias for SERVER_SPEC kept for compatibility. */
    public static final ForgeConfigSpec SPEC;

    static {
        ForgeConfigSpec.Builder cb = new ForgeConfigSpec.Builder();
        cb.comment("SBW AutoLand common settings (early compat & flight-tuning toggles).").push("compat");
        ENABLE_DRAGONRISE_FLIGHT_TUNING = cb
                .comment("Apply flight-envelope tuning patches to DragonRise F-14 and Q-5 aircraft.")
                .define("enableDragonRiseFlightTuning", true);
        ENABLE_C130_FLIGHT_TUNING = cb
                .comment("Apply flight-envelope and mouse-sensitivity tuning to AshVehicle C-130.")
                .define("enableC130FlightTuning", true);
        ENABLE_KUANGBIAO_NUKE = cb
                .comment("Enable the Qiang-5 Kuangbiao No.1 stand-off bomb weapon & cradle mechanics.")
                .define("enableKuangbiaoNuke", true);
        cb.pop();
        COMMON_SPEC = cb.build();

        ForgeConfigSpec.Builder sb = new ForgeConfigSpec.Builder();
        sb.comment("SBW AutoLand server-side settings (per-world).").push("airport");
        MAX_FORCE_LOADED_CHUNKS = sb
                .comment("Maximum number of chunks force-loaded by airport/taxi/approach leases.")
                .defineInRange("maxForceLoadedChunks", 640, 64, 4096);
        sb.pop();
        sb.push("weapons");
        KUANGBIAO_DAMAGE_SCALE = sb
                .comment("Damage multiplier applied to Kuangbiao No.1 blast calculations.")
                .defineInRange("kuangbiaoDamageScale", 1.0, 0.0, 5.0);
        sb.pop();
        sb.push("items");
        ENABLE_INFINITE_AMMO_BOX = sb
                .comment("Enable the SBW tactical infinite ammo box.")
                .define("enableInfiniteAmmoBox", true);
        sb.pop();
        sb.push("commands");
        ENABLE_TESTFIELD_COMMANDS = sb
                .comment("Enable /autoland testfield* debug field building (OP level 2).")
                .define("enableTestFieldCommands", true);
        REQUIRE_OP_TO_EDIT_AIRPORTS = sb
                .comment("Require OP level 2 to edit/save airports with the Airport Surveyor item.")
                .define("requireOpToEditAirports", true);
        sb.pop();
        sb.push("missions");
        MAX_ACTIVE_SORTIES = sb
                .comment("Maximum concurrent unmanned sorties (CAS + airdrop) per server.")
                .defineInRange("maxActiveSorties", 32, 1, 256);
        sb.pop();
        SERVER_SPEC = sb.build();
        SPEC = SERVER_SPEC;
    }

    private SbwAutoLandConfig() {}

    public static void register(ModLoadingContext context) {
        context.registerConfig(ModConfig.Type.COMMON, COMMON_SPEC);
        context.registerConfig(ModConfig.Type.SERVER, SERVER_SPEC);
    }

    private static boolean commonLoaded() {
        return COMMON_SPEC.isLoaded();
    }

    private static boolean serverLoaded() {
        return SERVER_SPEC.isLoaded();
    }

    public static boolean enableDragonRiseFlightTuning() {
        return !commonLoaded() || ENABLE_DRAGONRISE_FLIGHT_TUNING.get();
    }

    public static boolean enableC130FlightTuning() {
        return !commonLoaded() || ENABLE_C130_FLIGHT_TUNING.get();
    }

    public static boolean enableKuangbiaoNuke() {
        return !commonLoaded() || ENABLE_KUANGBIAO_NUKE.get();
    }

    public static int maxForceLoadedChunks() {
        return serverLoaded() ? MAX_FORCE_LOADED_CHUNKS.get() : 640;
    }

    public static double kuangbiaoDamageScale() {
        return serverLoaded() ? KUANGBIAO_DAMAGE_SCALE.get() : 1.0;
    }

    public static boolean enableInfiniteAmmoBox() {
        return !serverLoaded() || ENABLE_INFINITE_AMMO_BOX.get();
    }

    public static boolean enableTestFieldCommands() {
        return !serverLoaded() || ENABLE_TESTFIELD_COMMANDS.get();
    }

    public static boolean requireOpToEditAirports() {
        return !serverLoaded() || REQUIRE_OP_TO_EDIT_AIRPORTS.get();
    }

    public static int maxActiveSorties() {
        return serverLoaded() ? MAX_ACTIVE_SORTIES.get() : 32;
    }
}
