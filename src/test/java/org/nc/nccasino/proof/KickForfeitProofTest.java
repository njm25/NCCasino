package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.games.Slots.SlotsInventory;
import org.nc.nccasino.games.Slots.SlotsMachine;
import org.nc.nccasino.games.Slots.SlotsPaytable;
import org.nc.nccasino.games.Slots.SlotsRandomSource;
import org.nc.nccasino.games.Slots.SlotsSpinController;
import org.nc.nccasino.listeners.PlayerSessionListener;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.session.SessionRegistry;

/**
 * V3: a kick by another plugin forfeits a live stake or a decided win. The
 * kick and the quit go through the real PlayerSessionListener handlers, so
 * KickClassifier and SessionRegistry decide, and the real game's
 * onSessionTerminated settles.
 */
public class KickForfeitProofTest {

    /**
     * Stand-in for Paper's PlayerKickEvent: the same public getCause() Paper adds
     * (paper-api 1.21.11: {@code public PlayerKickEvent.Cause getCause()}), read by
     * PlayerSessionListener through reflection. Paper's CraftPlayer.kickPlayer(String)
     * and Player.kick(Component) pass Cause.PLUGIN (checked in the Paper 1.21.11 jar).
     */
    public static class PaperKickEvent extends PlayerKickEvent {
        public enum Cause { PLUGIN, KICK_COMMAND, TIMEOUT, IDLING, UNKNOWN }

        private final Cause cause;

        public PaperKickEvent(Player player, String reason, Cause cause) {
            super(player, reason, "left");
            this.cause = cause;
        }

        public Cause getCause() {
            return cause;
        }
    }

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private PlayerSessionListener listener;
    private Object game;

    @BeforeEach
    void setUp() {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.VAULT, Material.EMERALD);
        PendingPayoutStore store = new PendingPayoutStore(env.plugin);
        when(env.plugin.getPendingPayoutStore()).thenReturn(store);
        p = env.new TestPlayer();
        listener = new PlayerSessionListener(env.plugin);
    }

    @AfterEach
    void tearDown() {
        SessionRegistry.clearKickMarker(p.id);
        env.close();
    }

    private void kickThenQuit(PlayerKickEvent kick) {
        listener.onPlayerKick(kick);
        when(p.player.isOnline()).thenReturn(false);
        listener.onPlayerQuit(new PlayerQuitEvent(p.player, "left"));
    }

    private void plainQuit() {
        when(p.player.isOnline()).thenReturn(false);
        listener.onPlayerQuit(new PlayerQuitEvent(p.player, "left"));
    }

    // ---- Mines: an untouched pregame stake -------------------------------

    private MinesTable minesWithStake(double stake) throws Exception {
        env.economy.set(p.id, stake);
        MinesTable table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-kick", mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());
        table.handleClick(52, p.player, p.click(52)); // All In
        game = table;
        return table;
    }

    @Test
    void controlPlainDisconnectRefundsTheMinesStake() throws Exception {
        minesWithStake(100);
        assertEquals(0.0, env.economy.balance(p.id), "precondition: All In staked 100");
        plainQuit();
        assertEquals(100.0, env.economy.balance(p.id), "a plain disconnect refunds the untouched stake");
    }

    @Test
    void paperPluginKickForfeitsTheMinesStake() throws Exception {
        minesWithStake(100);
        assertEquals(0.0, env.economy.balance(p.id), "precondition: All In staked 100");

        kickThenQuit(new PaperKickEvent(p.player, "Restarting for an update", PaperKickEvent.Cause.PLUGIN));

        assertTrue(!SessionRegistry.isRegistered(p.id, (MinesTable) game), "precondition: the table was terminated");
        assertEquals(100.0, env.economy.balance(p.id),
            "BUG V3: a plugin kick (Paper cause PLUGIN) forfeited the untouched 100 Mines stake; refunded "
                + env.economy.balance(p.id));
    }

    @Test
    void spigotAfkPluginKickForfeitsTheMinesStake() throws Exception {
        minesWithStake(100);
        // Spigot's PlayerKickEvent has no getCause(); only vanilla's exact English texts are excused.
        kickThenQuit(new PlayerKickEvent(p.player, "You have been kicked for idling (AFK)", "left"));
        assertEquals(100.0, env.economy.balance(p.id),
            "BUG V3: on Spigot an AFK plugin's kick text forfeited the untouched 100 Mines stake; refunded "
                + env.economy.balance(p.id));
    }

    // ---- Slots: a decided win during the reel/win display ----------------

    private SlotsMachine slotsWithDecidedWin() throws Exception {
        env.config.set("dealers.slots-kick.slots-columns", 3);
        env.config.set("dealers.slots-kick.slots-lines", 5);
        SlotsMachine machine = new SlotsMachine(UUID.randomUUID(), p.player, env.plugin, "slots-kick", mock(SlotsInventory.class));
        Field f = SlotsMachine.class.getDeclaredField("controller");
        f.setAccessible(true);
        SlotsSpinController controller = (SlotsSpinController) f.get(machine);
        java.util.Deque<Integer> rolls = new java.util.ArrayDeque<>(java.util.List.of(42, 42, 43, 0));
        SlotsRandomSource rng = bound -> rolls.poll(); // fixture from OverflowBankFailureInjectionTest: a committed win
        controller.trySpin(10, 3, 5, false,
            SlotsPaytable.forConfig(3, SlotsPaytable.DEFAULT_HOUSE_EDGE), rng, amount -> true);
        controller.beginAnimating();
        game = machine;
        return machine;
    }

    private long decidedWin(SlotsMachine machine) throws Exception {
        Field f = SlotsMachine.class.getDeclaredField("controller");
        f.setAccessible(true);
        return ((SlotsSpinController) f.get(machine)).pendingPayoutAmount();
    }

    private double owed() {
        return env.plugin.getPendingPayoutStore().getPending(p.id).stream().mapToDouble(x -> x.amount()).sum();
    }

    @Test
    void controlPlainDisconnectQueuesTheSlotsWin() throws Exception {
        SlotsMachine machine = slotsWithDecidedWin();
        long win = decidedWin(machine);
        assertTrue(win > 0, "precondition: the fixture spin decided a win");
        plainQuit();
        assertEquals((double) win, owed(), "a plain disconnect queues the decided win for next login");
    }

    @Test
    void paperPluginKickForfeitsTheDecidedSlotsWin() throws Exception {
        SlotsMachine machine = slotsWithDecidedWin();
        long win = decidedWin(machine);
        assertTrue(win > 0, "precondition: the fixture spin decided a win");

        kickThenQuit(new PaperKickEvent(p.player, "You were idle for 15 minutes", PaperKickEvent.Cause.PLUGIN));

        assertTrue(!SessionRegistry.isRegistered(p.id, machine), "precondition: the machine was terminated");
        System.out.println("V3 Slots: decided win " + win + ", owed after plugin kick " + owed());
        assertEquals((double) win, owed(),
            "BUG V3: decided Slots win of " + win + " forfeited by a plugin kick (Paper cause PLUGIN); owed " + owed());
    }

    @Test
    void controlKickCommandStillForfeits() throws Exception {
        // /kick by a moderator is meant to forfeit; this pins that the plugin path above is not just broken plumbing.
        minesWithStake(100);
        kickThenQuit(new PaperKickEvent(p.player, "Kicked by an operator", PaperKickEvent.Cause.KICK_COMMAND));
        assertEquals(0.0, env.economy.balance(p.id), "a /kick forfeits by design");
    }
}
