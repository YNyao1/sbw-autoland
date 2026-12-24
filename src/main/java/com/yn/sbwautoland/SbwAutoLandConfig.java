package com.yn.sbwautoland;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;

/**
 * Server-side Forge config. Stored per-world in serverconfig/sbw_autoland-server.toml.
 */
public final class SbwAutoLandConfig {
    public static final ForgeConfigSpec.IntValue MAX_FORCE_LOADED_CHUNKS;
    public static final ForgeConfigSpec.BooleanValue ENABLE_KUANGBIAO_NUKE;
    public static final ForgeConfigSpec.DoubleValue KUANGBIAO_DAMAGE_SCALE;
    public static final ForgeConfigSpec.BooleanValue ENABLE_INFINITE_AMMO_BOX;
    public static final ForgeConfigSpec.BooleanValue ENABLE_TESTFIELD_COMMANDS;
    public static final ForgeConfigSpec.BooleanValue REQUIRE_OP_TO_EDIT_AIRPORTS;
    public static final ForgeConfigSpec.IntValue MAX_ACTIVE_SORTIES;
    public static final ForgeConfigSpec SPEC;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.comment("SBW AutoLand server-side settings (per-world).").push("airport");
        MAX_FORCE_LOADED_CHUNKS = b
                .comment("Maximum number of chunks force-loaded by airport/taxi/approach leases.")
                .defineInRange("maxForceLoadedChunks", 640, 64, 4096);
        b.pop();
        b.push("weapons");
        ENABLE_KUANGBIAO_NUKE = b
                .comment("Enable the Qiang-5 Kuangbiao No.1 stand-off bomb.")
                .define("enableKuangbiaoNuke", true);
        KUANGBIAO_DAMAGE_SCALE = b
                .comment("Damage multiplier applied to Kuangbiao No.1 blast calculations.")
                .defineInRange("kuangbiaoDamageScale", 1.0, 0.0, 5.0);
        b.pop();
        b.push("items");
        ENABLE_INFINITE_AMMO_BOX = b
                .comment("Enable the SBW tactical infinite ammo box.")
                .define("enableInfiniteAmmoBox", true);
        b.pop();
        b.push("commands");
        ENABLE_TESTFIELD_COMMANDS = b
                .comment("Enable /autoland testfield* debug field building (OP level 2).")
                .define("enableTestFieldCommands", true);
        REQUIRE_OP_TO_EDIT_AIRPORTS = b
                .comment("Require OP level 2 to edit/save airports with the Airport Surveyor item.")
                .define("requireOpToEditAirports", true);
        b.pop();
        b.push("missions");
        MAX_ACTIVE_SORTIES = b
                .comment("Maximum concurrent unmanned sorties (CAS + airdrop) per server.")
                .defineInRange("maxActiveSorties", 32, 1, 256);
        b.pop();
        SPEC = b.build();
    }

    private SbwAutoLandConfig() {}

    public static void register(ModLoadingContext context) {
        context.registerConfig(ModConfig.Type.SERVER, SPEC);
    }

    private static boolean loaded() {
        return SPEC.isLoaded();
    }

    public static int maxForceLoadedChunks() {
        return loaded() ? MAX_FORCE_LOADED_CHUNKS.get() : 640;
    }

    public static boolean enableKuangbiaoNuke() {
        return !loaded() || ENABLE_KUANGBIAO_NUKE.get();
    }

    public static double kuangbiaoDamageScale() {
        return loaded() ? KUANGBIAO_DAMAGE_SCALE.get() : 1.0;
    }

    public static boolean enableInfiniteAmmoBox() {
        return !loaded() || ENABLE_INFINITE_AMMO_BOX.get();
    }

    public static boolean enableTestFieldCommands() {
        return !loaded() || ENABLE_TESTFIELD_COMMANDS.get();
    }

    public static boolean requireOpToEditAirports() {
        return !loaded() || REQUIRE_OP_TO_EDIT_AIRPORTS.get();
    }

    public static int maxActiveSorties() {
        return loaded() ? MAX_ACTIVE_SORTIES.get() : 32;
    }
}
