package com.yn.sbwautoland;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * JUnit 5 adapter suite bridging all existing standalone main()-based test suites
 * into standard Gradle {@code ./gradlew test} execution without altering test logic.
 */
public class SbwAutoLandJUnitSuite {

    @Test
    void eastAirportTest() throws Exception {
        EastAirportTest.main(new String[0]);
    }

    @Test
    void singleRunwayExtremeTest() {
        SingleRunwayExtremeTest.main(new String[0]);
    }

    @Test
    void multiRunwayTestFieldsTest() {
        MultiRunwayTestFieldsTest.main(new String[0]);
    }

    @Test
    void multiRunwaySchedulerTest() {
        MultiRunwaySchedulerTest.main(new String[0]);
    }

    @Test
    void aerialFormationTest() throws Exception {
        AerialFormationTest.main(new String[0]);
    }

    @Test
    void tacticalAttackTest() throws Exception {
        TacticalAttackTest.main(new String[0]);
    }

    @Test
    void c2MilestoneTest() throws Exception {
        C2MilestoneTest.main(new String[0]);
        String reobfJar = System.getProperty("sbw.reobfJar");
        if (reobfJar != null && !reobfJar.isBlank()) {
            C2MilestoneTest.verifyReobfJar(reobfJar, System.getProperty("sbw.srgSbwJar"));
        }
    }

    @Test
    void aircraftRuntimeContractTest() throws Exception {
        String jarPath = System.getProperty("sbw.dragonriseJar", System.getenv("SBW_DRAGONRISE_JAR"));
        Assumptions.assumeTrue(
                jarPath != null && !jarPath.isBlank() && Files.isRegularFile(Path.of(jarPath)),
                "Skipping AircraftRuntimeContractTest: external dragonrise_reforge jar not provided via -PdragonriseJar or SBW_DRAGONRISE_JAR"
        );
        AircraftRuntimeContractTest.main(new String[]{jarPath});
    }
}
