package org.nc.nccasino.games.DragonDescent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.session.SessionRegistry;
import org.nc.nccasino.testkit.WindowTestKit;
import org.nc.nccasino.testkit.WindowTestKit.ItemLedger;
import org.nc.nccasino.testkit.WindowTestKit.TickScheduler;

/**
 * A descent pays the stake times 0.99 / (vines / columns) for each floor
 * cleared. A floor's whole row is revealed by the move made on it, so a second
 * click on that floor is risk-free and must never count as another floor.
 *
 * <p>The board is 3 columns with 2 vines (slots 12, 13, 14 on the first
 * floor), so one cleared floor pays 1.485 times the stake.
 */
class DragonExtraFloorTest {

    private static final int STAKE = 100;
    private static final int[] FIRST_FLOOR = {12, 13, 14};
    private static final int BEGIN = 4;
    private static final int SMALLEST_CHIP = 47;
    private static final int PLACE_BET = 40;

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<JavaPlugin> javaPlugin;
    private TickScheduler scheduler;
    private Nccasino plugin;
    private int floors;
    private final java.util.List<Descent> started = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        javaPlugin = mockStatic(JavaPlugin.class);
        scheduler = new TickScheduler();
        BukkitScheduler bukkitScheduler = scheduler.asBukkit();
        bukkit.when(Bukkit::getScheduler).thenReturn(bukkitScheduler);
        PluginManager pluginManager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("DragonExtraFloorTest"));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> WindowTestKit.inventory(call.getArgument(1)));
        ItemFactory itemFactory = WindowTestKit.itemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(itemFactory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> WindowTestKit.registry(call.getArgument(0)));

        plugin = mock(Nccasino.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DragonExtraFloorTest"));
        when(plugin.getCurrencyMode(anyString())).thenReturn(CurrencyMode.STANDARD);
        when(plugin.getCurrencyName(anyString())).thenReturn("Emerald");
        when(plugin.getCurrency(anyString())).thenReturn(Material.EMERALD);
        when(plugin.getChipValue(anyString(), anyInt())).thenAnswer(call -> STAKE * (double) (int) call.getArgument(1));
        when(plugin.getDragonDescentColumns(anyString())).thenReturn(3);
        when(plugin.getDragonDescentVines(anyString())).thenReturn(2);
        when(plugin.getDragonDescentFloors(anyString())).thenAnswer(call -> floors);
        LocalizationService localization = mock(LocalizationService.class,
            call -> call.getMethod().getReturnType() == String.class ? "text" : Mockito.RETURNS_DEFAULTS.answer(call));
        when(plugin.getLocalization()).thenReturn(localization);
        Preferences preferences = mock(Preferences.class);
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.OFF);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenAnswer(call -> plugin);
    }

    @AfterEach
    void tearDown() {
        // The session registry is global: leave nothing of this test's in it.
        for (Descent descent : started) {
            descent.abandon();
        }
        javaPlugin.close();
        bukkit.close();
    }

    @Test
    void aSecondVineOnTheLastFloorIsNotAnotherFloor() {
        floors = 1;
        Descent descent = descentStandingOnTheFirstFloor();

        // The sweep is over and the board accepts clicks again, 20 ticks
        // before the automatic cash-out: click the other vine of the same row.
        scheduler.advance(20);
        descent.click(descent.otherVineOnFirstFloor());
        scheduler.advance(60);

        assertPaidForFloors(1, descent);
    }

    @Test
    void aSecondClickBeforeTheMoveIsCountedIsNotAnotherFloor() {
        floors = 3;
        Descent descent = descentStandingOnTheFirstFloor();
        scheduler.advance(40); // floor 1's sweep is done

        // Floor 2 is the row below: slots 21, 22, 23. Its row is revealed by
        // the first click; the same safe tile clicked again before that move
        // is counted (10 ticks later) used to be counted twice.
        int safe = descent.aSafeTileOn(2);
        descent.click(safe);
        descent.forceBoardUnlockedAsAStaleAnimationTimerDoes();
        descent.click(safe);
        scheduler.advance(60);

        descent.cashOutByClosing();
        assertPaidForFloors(2, descent);
    }

    @Test
    void theNextFloorCanStillBePlayed() {
        floors = 3;
        Descent descent = descentStandingOnTheFirstFloor();
        scheduler.advance(40);

        descent.click(descent.aSafeTileOn(2));
        scheduler.advance(60);
        descent.click(descent.aSafeTileOn(3));
        scheduler.advance(100); // the last floor cashes out by itself

        assertPaidForFloors(3, descent);
    }

    private void assertPaidForFloors(int floorsCleared, Descent descent) {
        double fair = STAKE * 0.99 * Math.pow(1.5, floorsCleared);
        int paid = descent.ledger.totalAdded();
        // A fractional payout is rounded up or down at random.
        assertTrue(paid >= Math.floor(fair) && paid <= Math.ceil(fair),
            "paid " + paid + " for " + floorsCleared + " cleared floor(s); the fair payout is " + fair);
    }

    /** Starts descents until the first click lands on a vine, and counts that move. */
    private Descent descentStandingOnTheFirstFloor() {
        for (int attempt = 0; attempt < 200; attempt++) {
            Descent descent = new Descent();
            descent.click(SMALLEST_CHIP);
            descent.click(PLACE_BET);
            assertEquals(STAKE, descent.ledger.totalRemoved(), "the stake is taken once");
            descent.click(BEGIN);
            descent.click(FIRST_FLOOR[0]);
            if (descent.isVine(FIRST_FLOOR[0])) {
                scheduler.advance(10); // the move is counted
                return descent;
            }
            descent.abandon();
        }
        throw new AssertionError("no descent started on a vine in 200 tries");
    }

    private final class Descent {
        private final ItemLedger ledger = new ItemLedger();
        private final Player player = mock(Player.class);
        private final DragonClient client;

        private Descent() {
            UUID id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            PlayerInventory inventory = WindowTestKit.playerInventory(ledger);
            when(player.getInventory()).thenReturn(inventory);
            bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
            client = new DragonClient(mock(DragonServer.class), player, plugin, "dragon");
            started.add(this);
        }

        private void click(int slot) {
            client.handleClick(slot, player, mock(InventoryClickEvent.class));
        }

        private boolean isVine(int slot) {
            ItemStack item = client.getInventory().getItem(slot);
            return item != null && item.getType() == Material.VINE;
        }

        private int otherVineOnFirstFloor() {
            for (int slot : FIRST_FLOOR) {
                if (slot != FIRST_FLOOR[0] && isVine(slot)) {
                    return slot;
                }
            }
            throw new AssertionError("a 2-vine row has a second vine");
        }

        /** A safe tile on {@code floor}, read from the grid the way the reveal shows it. */
        private int aSafeTileOn(int floor) {
            int[][] grid = field("gameGrid");
            assertNotNull(grid);
            for (int column = 0; column < 3; column++) {
                if (grid[floor - 1][column] == 1) {
                    return floor * 9 + 3 + column;
                }
            }
            throw new AssertionError("every row has a vine");
        }

        /** What the sweep's leftover timer does when it fires during the next move. */
        private void forceBoardUnlockedAsAStaleAnimationTimerDoes() {
            try {
                java.lang.reflect.Field lock = DragonClient.class.getDeclaredField("moveLocked");
                lock.setAccessible(true);
                assertTrue(lock.getBoolean(client), "a move in progress locks the board");
                lock.setBoolean(client, false);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }

        private void cashOutByClosing() {
            assertFalse(ledger.totalAdded() > 0, "nothing is paid before the cash-out");
            client.handleClientInventoryClose();
            scheduler.advance(1);
        }

        private void abandon() {
            SessionRegistry.unregister(player.getUniqueId(), client);
        }

        @SuppressWarnings("unchecked")
        private <T> T field(String name) {
            try {
                java.lang.reflect.Field field = DragonClient.class.getDeclaredField(name);
                field.setAccessible(true);
                return (T) field.get(client);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }
}
