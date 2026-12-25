package org.nc.nccasino.helpers;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The version strings are the ones real servers reported, plus the short forms. */
class MinecraftVersionTest {
    @Test
    void versionsBefore26_1AreOlder() {
        for (String version : new String[] {"1.21", "1.21-R0.1-SNAPSHOT", "1.21.11", "1.21.11-R0.1-SNAPSHOT"}) {
            assertFalse(MinecraftVersion.isAtLeast(version, 26, 1), version);
        }
    }

    @Test
    void versionsFrom26_1OnAreNot() {
        for (String version : new String[] {"26.1", "26.1.2", "26.1.2-R0.1-SNAPSHOT", "26.1.1.build.29-alpha",
            "26.1.2.build.74-stable", "26.2", "26.2-R0.1-SNAPSHOT", "26.2.build.135-stable", "26.3.build.277-stable",
            "26.4.1", "26.4.1-R0.1-SNAPSHOT", "26.4.1.build.85-alpha", "26.10", "27.1"}) {
            assertTrue(MinecraftVersion.isAtLeast(version, 26, 1), version);
        }
    }

    @Test
    void aVersionThatCannotBeReadCountsAsOlder() {
        assertFalse(MinecraftVersion.isAtLeast(null, 26, 1));
        assertFalse(MinecraftVersion.isAtLeast("unknown", 26, 1));
    }
}
