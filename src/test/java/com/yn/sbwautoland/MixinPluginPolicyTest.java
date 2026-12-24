package com.yn.sbwautoland;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yn.sbwautoland.mixin.SbwAutoLandMixinPlugin;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies conditional Mixin loading policy in {@link SbwAutoLandMixinPlugin}
 * and safe unloaded defaults in {@link SbwAutoLandConfig}.
 */
public class MixinPluginPolicyTest {

    private static List<String> loadDeclaredMixins() throws Exception {
        try (InputStream in = MixinPluginPolicyTest.class.getResourceAsStream("/sbw_autoland.mixins.json")) {
            assertNotNull(in, "sbw_autoland.mixins.json must be on test classpath");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("com.yn.sbwautoland.mixin.SbwAutoLandMixinPlugin", root.get("plugin").getAsString(),
                    "sbw_autoland.mixins.json must register SbwAutoLandMixinPlugin");
            String pkg = root.get("package").getAsString();
            List<String> all = new ArrayList<>();
            for (String section : List.of("mixins", "client")) {
                JsonArray arr = root.getAsJsonArray(section);
                assertNotNull(arr, "Missing section: " + section);
                for (JsonElement e : arr) {
                    all.add(pkg + "." + e.getAsString());
                }
            }
            return all;
        }
    }

    @Test
    void sbwOnlyEnables16CoreAndSkips7DragonRiseMixins() throws Exception {
        List<String> allMixins = loadDeclaredMixins();
        assertEquals(23, allMixins.size(), "Expected 23 total declared mixins");

        Set<String> enabled = new HashSet<>();
        Set<String> skipped = new HashSet<>();
        for (String mixin : allMixins) {
            if (SbwAutoLandMixinPlugin.shouldApplyMixin(mixin, false)) {
                enabled.add(mixin);
            } else {
                skipped.add(mixin);
            }
        }

        assertEquals(16, enabled.size(), "SBW-only mode must enable exactly 16 core mixins");
        assertEquals(7, skipped.size(), "SBW-only mode must skip exactly 7 DragonRise/Kuangbiao mixins");
        assertEquals(SbwAutoLandMixinPlugin.DRAGONRISE_GATED_MIXINS, skipped,
                "Skipped set must match DRAGONRISE_GATED_MIXINS exactly");
    }

    @Test
    void sbwWithDragonRiseEnablesAll23Mixins() throws Exception {
        List<String> allMixins = loadDeclaredMixins();
        assertEquals(23, allMixins.size());

        int enabledCount = 0;
        for (String mixin : allMixins) {
            assertTrue(SbwAutoLandMixinPlugin.shouldApplyMixin(mixin, true),
                    "All mixins must be enabled when dragonrise_reforge is present: " + mixin);
            enabledCount++;
        }
        assertEquals(23, enabledCount);
    }

    @Test
    void configSplitSafeDefaultsWhenUnloaded() {
        assertNotNull(SbwAutoLandConfig.COMMON_SPEC);
        assertNotNull(SbwAutoLandConfig.SERVER_SPEC);
        assertTrue(SbwAutoLandConfig.enableDragonRiseFlightTuning());
        assertTrue(SbwAutoLandConfig.enableC130FlightTuning());
        assertTrue(SbwAutoLandConfig.enableKuangbiaoNuke());
        assertEquals(640, SbwAutoLandConfig.maxForceLoadedChunks());
        assertEquals(1.0, SbwAutoLandConfig.kuangbiaoDamageScale());
        assertTrue(SbwAutoLandConfig.enableInfiniteAmmoBox());
        assertTrue(SbwAutoLandConfig.enableTestFieldCommands());
        assertTrue(SbwAutoLandConfig.requireOpToEditAirports());
        assertEquals(32, SbwAutoLandConfig.maxActiveSorties());
    }
}
