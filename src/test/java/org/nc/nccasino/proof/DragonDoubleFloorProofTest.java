package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.DragonDescent.DragonClient;
import org.nc.nccasino.games.DragonDescent.DragonServer;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.proof.ProofKit.ItemLedger;
import org.nc.nccasino.proof.ProofKit.TickScheduler;
import org.nc.nccasino.session.SessionRegistry;

/**
 * Item 1 (D1/B1): Dragon Descent counts a floor twice.
 *
 * <p>Drives the real {@link DragonClient} on a 3-column, 2-vine board with
 * the real scheduler timings (tick by tick, no state forced): a cleared floor
 * pays stake x 0.99 / (2/3)^floors. Every click below lands at a tick where
 * the real code has the board unlocked, i.e. what a spam-clicking player
 * gets. Item currency, default UNLIMITED dealer (no budget object).
 */
class DragonDoubleFloorProofTest {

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
    private final List<Descent> started = new ArrayList<>();

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        javaPlugin = mockStatic(JavaPlugin.class);
        scheduler = new TickScheduler();
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler.asBukkit());
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("DragonProof"));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> ProofKit.inventory(call.getArgument(1)));
        var itemFactory = ProofKit.itemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(itemFactory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> ProofKit.registry(call.getArgument(0)));

        plugin = mock(Nccasino.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DragonProof"));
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
        for (Descent descent : started) {
            descent.abandon();
        }
        javaPlugin.close();
        bukkit.close();
    }

    /** Control: playing honestly pays exactly one floor. */
    @Test
    void controlHonestOneFloorPaysOneFloor() {
        floors = 1;
        Descent d = descentOnFirstFloorVine(); // clicked at tick 0
        scheduler.advance(100);
        assertPaid(d, 1);
    }

    /**
     * Last-floor form. Click at 0, counted at 10, the sweep's fixed unlock
     * fires at 29, auto cash-out at 50. A click on the other vine of the
     * same (already revealed) row at 30 is counted at 40, before the cash-out.
     */
    @Test
    void lastFloorSecondVineIsCountedAgain() {
        floors = 1;
        Descent d = descentOnFirstFloorVine();
        scheduler.advance(29); // now = 29: the sweep's numColumns*3 unlock has run
        assertFalse(d.<Boolean>field("moveLocked"), "precondition: the real sweep timer unlocked the board at tick 29");
        assertEquals(0, d.ledger.totalAdded(), "precondition: no cash-out yet");
        d.click(d.otherVineOn(FIRST_FLOOR));
        scheduler.advance(100);
        assertTrue(d.ledger.totalAdded() > 0, "precondition: the descent cashed out");
        assertPaid(d, 1);
    }

    /**
     * Any-floor form, 3 floors. After floor 1 is counted (tick 10) its sweep
     * starts at 20; the sweep's fixed timer unlocks at 29, the dragon tile's
     * restore unlocks again at 31-35. Click a safe tile on floor 2 at 29
     * (locks the board, counted at 39); the stale restore timer unlocks the
     * board before that; click the same tile again: counted at 40-46. Floor 2
     * is counted twice, floor 3 is skipped unplayed, and the descent
     * auto-cashes out at 3 floors.
     */
    @Test
    void middleFloorSameTileTwiceCountsTwoFloorsAndSkipsTheLast() {
        floors = 3;
        Descent d = descentOnFirstFloorVine();
        scheduler.advance(29);
        assertEquals(1, d.<Integer>field("floorsCleared"), "precondition: floor 1 counted");
        assertFalse(d.<Boolean>field("moveLocked"), "precondition: board unlocked at tick 29");
        int safe = d.safeTileOn(2);
        d.click(safe);
        assertTrue(d.<Boolean>field("moveLocked"), "precondition: the floor-2 click locked the board");
        // Advance one tick at a time until the stale restore timer unlocks the
        // board, still before the floor-2 click is counted at tick 39.
        while (d.<Boolean>field("moveLocked") && scheduler.now() < 38) {
            scheduler.advance(1);
        }
        assertFalse(d.<Boolean>field("moveLocked"), "precondition: a stale sweep timer unlocked the board at tick " + scheduler.now());
        assertEquals(1, d.<Integer>field("floorsCleared"), "precondition: floor 2 not yet counted at tick " + scheduler.now());
        long secondClickTick = scheduler.now();
        d.click(safe);
        int maxFloors = 0;
        for (int i = 0; i < 200; i++) { // nothing else is clicked
            scheduler.advance(1);
            maxFloors = Math.max(maxFloors, d.<Integer>field("floorsCleared"));
        }
        // With the bug the double count reaches the last floor and the descent cashes out by itself;
        // without it the player stands on floor 2 with floor 3 still to play.
        assertEquals(2, maxFloors,
            "BUG D1/B1 (any floor): one pick on floor 2 (second click at tick " + secondClickTick
                + "), floor 3 never played, yet the descent counted " + maxFloors
                + " floors; paid so far " + d.ledger.totalAdded() + " on 100 (fair for 2 floors: 222.75)");
    }

    private void assertPaid(Descent d, int floorsCleared) {
        double fair = STAKE * 0.99 * Math.pow(1.5, floorsCleared);
        int paid = d.ledger.totalAdded();
        assertTrue(paid >= Math.floor(fair) && paid <= Math.ceil(fair),
            "BUG D1/B1: paid " + paid + " on a stake of " + STAKE + " for " + floorsCleared
                + " floor(s) actually cleared; fair payout is " + fair);
    }

    private Descent descentOnFirstFloorVine() {
        for (int attempt = 0; attempt < 200; attempt++) {
            Descent d = new Descent();
            d.click(SMALLEST_CHIP);
            d.click(PLACE_BET);
            assertEquals(STAKE, d.ledger.totalRemoved(), "precondition: the stake is taken once");
            d.click(BEGIN);
            d.click(FIRST_FLOOR[0]);
            if (d.isVine(FIRST_FLOOR[0])) {
                return d;
            }
            d.abandon();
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
            PlayerInventory inventory = ProofKit.playerInventory(ledger);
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

        private int otherVineOn(int[] row) {
            for (int slot : row) {
                if (slot != row[0] && isVine(slot)) {
                    return slot;
                }
            }
            throw new AssertionError("a 2-vine row has a second vine");
        }

        private int safeTileOn(int floor) {
            int[][] grid = field("gameGrid");
            for (int column = 0; column < 3; column++) {
                if (grid[floor - 1][column] == 1) {
                    return floor * 9 + 3 + column;
                }
            }
            throw new AssertionError("every row has a vine");
        }

        private void abandon() {
            SessionRegistry.unregister(player.getUniqueId(), client);
        }

        @SuppressWarnings("unchecked")
        private <T> T field(String name) {
            try {
                Field f = DragonClient.class.getDeclaredField(name);
                f.setAccessible(true);
                return (T) f.get(client);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        }
    }
}
