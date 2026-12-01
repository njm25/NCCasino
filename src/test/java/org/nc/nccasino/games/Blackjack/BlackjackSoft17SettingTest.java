package org.nc.nccasino.games.Blackjack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The hits-soft-17 setting and the conversion of the old stand-on-17 percentage. */
class BlackjackSoft17SettingTest {

    private static final String DEALER = "bj1";
    private static final String NEW_PATH = "dealers.bj1.hits-soft-17";
    private static final String OLD_PATH = "dealers.bj1.stand-on-17";

    private final List<LogRecord> logged = new ArrayList<>();
    private final Logger logger = capturingLogger();

    private Logger capturingLogger() {
        Logger l = Logger.getAnonymousLogger();
        l.setUseParentHandlers(false);
        l.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return l;
    }

    private static YamlConfiguration dealerWith(String key, Object value) {
        YamlConfiguration config = new YamlConfiguration();
        config.set("dealers.bj1.game", "Blackjack");
        config.set("dealers.bj1.timer", 10);
        config.set("dealers.bj1.number-of-decks", 6);
        if (key != null) {
            config.set("dealers.bj1." + key, value);
        }
        return config;
    }

    private static void assertOtherKeysUntouched(YamlConfiguration config) {
        assertEquals("Blackjack", config.getString("dealers.bj1.game"));
        assertEquals(10, config.getInt("dealers.bj1.timer"));
        assertEquals(6, config.getInt("dealers.bj1.number-of-decks"));
        assertEquals(java.util.Set.of("game", "timer", "number-of-decks", "hits-soft-17"),
            config.getConfigurationSection("dealers.bj1").getKeys(false));
    }

    /** Every old value, including the old default 100, the extremes and out-of-range values, becomes OFF. */
    @ParameterizedTest
    @ValueSource(ints = {100, 99, 50, 1, 0, -5, 250})
    void everyOldPercentageBecomesOffAndTheOldKeyIsRemoved(int oldValue) {
        YamlConfiguration config = dealerWith("stand-on-17", oldValue);

        assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger), "changed, so the caller saves");

        assertEquals(Boolean.FALSE, config.get(NEW_PATH));
        assertFalse(config.contains(OLD_PATH), "old key removed");
        assertFalse(BlackjackSoft17Setting.read(config, DEALER));
        assertOtherKeysUntouched(config);
        assertEquals(1, logged.size(), "one line per migrated dealer");
        assertEquals(Level.INFO, logged.get(0).getLevel());
        assertTrue(logged.get(0).getMessage().contains("bj1") && logged.get(0).getMessage().contains("'" + oldValue + "'"),
            logged.get(0).getMessage());
    }

    @Test
    void anOldStringPercentageAndGarbageBecomeOffToo() {
        for (Object old : new Object[] {"100", " 30 ", "abc", "", true, 17.5}) {
            logged.clear();
            YamlConfiguration config = dealerWith("stand-on-17", old);
            assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger));
            assertEquals(Boolean.FALSE, config.get(NEW_PATH), "old value " + old);
            assertFalse(config.contains(OLD_PATH));
            assertOtherKeysUntouched(config);
            assertEquals(1, logged.size());
        }
    }

    @Test
    void aDealerWithNeitherKeyGetsOffWithoutALogLine() {
        YamlConfiguration config = dealerWith(null, null);
        assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger));
        assertEquals(Boolean.FALSE, config.get(NEW_PATH));
        assertOtherKeysUntouched(config);
        assertTrue(logged.isEmpty(), "nothing was migrated");
    }

    @Test
    void anUpToDateDealerIsLeftAlone() {
        for (boolean value : new boolean[] {false, true}) {
            logged.clear();
            YamlConfiguration config = dealerWith("hits-soft-17", value);
            assertFalse(BlackjackSoft17Setting.migrate(config, DEALER, logger), "nothing to save");
            assertEquals(value, config.get(NEW_PATH));
            assertEquals(value, BlackjackSoft17Setting.read(config, DEALER));
            assertTrue(logged.isEmpty());
        }
    }

    @Test
    void anOldKeyNextToTheNewOneIsRemovedAndTheNewValueKept() {
        YamlConfiguration config = dealerWith("hits-soft-17", true);
        config.set(OLD_PATH, 0);
        assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger));
        assertEquals(Boolean.TRUE, config.get(NEW_PATH));
        assertFalse(config.contains(OLD_PATH));
        assertOtherKeysUntouched(config);
        assertEquals(1, logged.size());
    }

    @Test
    void aGarbageNewValueIsResetToOffWithAWarning() {
        for (Object garbage : new Object[] {"yes", 1, "abc"}) {
            logged.clear();
            YamlConfiguration config = dealerWith("hits-soft-17", garbage);
            assertFalse(BlackjackSoft17Setting.read(config, DEALER), "read treats garbage as off");
            assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger));
            assertEquals(Boolean.FALSE, config.get(NEW_PATH));
            assertOtherKeysUntouched(config);
            assertEquals(1, logged.size());
            assertEquals(Level.WARNING, logged.get(0).getLevel());
        }
    }

    @Test
    void migratingTwiceChangesNothingTheSecondTime() {
        YamlConfiguration config = dealerWith("stand-on-17", 40);
        assertTrue(BlackjackSoft17Setting.migrate(config, DEALER, logger));
        logged.clear();
        assertFalse(BlackjackSoft17Setting.migrate(config, DEALER, logger));
        assertTrue(logged.isEmpty());
    }

    @Test
    void anOldPercentageSurvivesASaveAndReloadAsOff() throws Exception {
        YamlConfiguration onDisk = new YamlConfiguration();
        onDisk.loadFromString("dealers:\n  bj1:\n    game: Blackjack\n    timer: 10\n    number-of-decks: 6\n    stand-on-17: 75\n");
        assertTrue(BlackjackSoft17Setting.migrate(onDisk, DEALER, logger));
        String saved = onDisk.saveToString();
        assertFalse(saved.contains("stand-on-17"), saved);
        assertTrue(saved.contains("hits-soft-17: false"), saved);
    }
}
