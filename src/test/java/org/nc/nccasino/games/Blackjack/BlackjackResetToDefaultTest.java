package org.nc.nccasino.games.Blackjack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.objects.Deck;

/**
 * Switching a dealer to Blackjack with "reset to default" built the table
 * before it wrote hits-soft-17: false and number-of-decks: 6, so the table
 * kept the old rule and deck count until the next reload. The table reads
 * both when it is built, so switchGame now resets them first.
 */
class BlackjackResetToDefaultTest {

    private static final String DEALER = "test-table";

    /** The dealer's settings after Dealer.resetTableRulesToDefault, as the harness's pre-seeded entries. */
    private static Map<String, Object> afterReset(Map<String, Object> before, String gameName) {
        YamlConfiguration config = new YamlConfiguration();
        before.forEach((key, value) -> config.set("dealers." + DEALER + "." + key, value));
        // Dealer's static keys need a providing plugin outside a real server.
        JavaPlugin providingPlugin = mock(JavaPlugin.class);
        when(providingPlugin.getName()).thenReturn("NCCasino");
        try (MockedStatic<JavaPlugin> javaPlugin = Mockito.mockStatic(JavaPlugin.class)) {
            javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenReturn(providingPlugin);
            Dealer.resetTableRulesToDefault(config, DEALER, gameName);
        }
        Map<String, Object> values = new HashMap<>();
        config.getConfigurationSection("dealers." + DEALER).getValues(true).forEach((key, value) -> {
            if (!(value instanceof ConfigurationSection)) {
                values.put(key, value);
            }
        });
        return values;
    }

    private static boolean tableHitsSoft17(BlackjackInventory table) throws ReflectiveOperationException {
        Field field = BlackjackInventory.class.getDeclaredField("hitsSoft17");
        field.setAccessible(true);
        return field.getBoolean(table);
    }

    private static int tableDecks(BlackjackInventory table) throws ReflectiveOperationException {
        Field deckField = BlackjackInventory.class.getDeclaredField("deck");
        deckField.setAccessible(true);
        Deck deck = (Deck) deckField.get(table);
        Field decks = Deck.class.getDeclaredField("numberOfDecks");
        decks.setAccessible(true);
        return decks.getInt(deck);
    }

    /** Control: the table takes both values when it is built, so the reset has to come first. */
    @Test
    void theTableReadsTheRuleAndDeckCountWhenItIsBuilt() throws Exception {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness(
                Map.of("hits-soft-17", true, "number-of-decks", 2))) {
            assertTrue(tableHitsSoft17(h.inventory));
            assertEquals(2, tableDecks(h.inventory));
        }
    }

    @Test
    void aTableBuiltAfterTheResetStandsOnSoft17WithSixDecks() throws Exception {
        Map<String, Object> reset = afterReset(Map.of("hits-soft-17", true, "number-of-decks", 2), "Blackjack");
        assertEquals(Boolean.FALSE, reset.get("hits-soft-17"));
        assertEquals(6, reset.get("number-of-decks"));

        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness(reset)) {
            assertFalse(tableHitsSoft17(h.inventory), "the reset rule is live at once, not after a reload");
            assertEquals(6, tableDecks(h.inventory));
            assertFalse(BlackjackSoft17Setting.read(h.plugin.getConfig(), DEALER));
        }
    }

    @Test
    void anOldStandOn17KeyIsReplacedByTheDefault() throws Exception {
        Map<String, Object> reset = afterReset(Map.of("stand-on-17", 30), "Blackjack");
        assertEquals(Boolean.FALSE, reset.get("hits-soft-17"));
        assertFalse(reset.containsKey("stand-on-17"));

        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness(reset)) {
            assertFalse(tableHitsSoft17(h.inventory));
        }
    }

    @Test
    void chipSizesAreResetAndAbsentKeysStayAbsent() {
        Map<String, Object> reset = afterReset(Map.of("chip-sizes.size1", 7), "Blackjack");
        assertEquals(1, reset.get("chip-sizes.size1"));
        assertEquals(5, reset.get("chip-sizes.size2"));
        assertEquals(10, reset.get("chip-sizes.size3"));
        assertEquals(25, reset.get("chip-sizes.size4"));
        assertEquals(50, reset.get("chip-sizes.size5"));
        assertFalse(reset.containsKey("hits-soft-17"), "no rule key is invented for a dealer that never had one");
        assertFalse(reset.containsKey("number-of-decks"));
    }

    @Test
    void baccaratGetsEightDecksAndOtherGamesKeepTheirDeckCount() {
        assertEquals(8, afterReset(Map.of("number-of-decks", 2), "Baccarat").get("number-of-decks"));
        assertEquals(2, afterReset(Map.of("number-of-decks", 2), "Roulette").get("number-of-decks"));
    }
}
