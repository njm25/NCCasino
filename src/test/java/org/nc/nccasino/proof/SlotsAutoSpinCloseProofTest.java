package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Slots.SlotsInventory;
import org.nc.nccasino.games.Slots.SlotsMachine;
import org.nc.nccasino.games.Slots.SlotsSpinController;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.session.SessionRegistry;

/**
 * SA1: the next Auto Spin is a runTaskLater(10) that checks only closeFlag; the
 * window close only schedules its cleanup with runTask. The tick scheduler runs
 * tasks by due tick, then creation order, and picks up tasks added during a tick
 * in the same tick -- Paper's CraftScheduler order (due tick, then creation; the
 * pending queue is re-parsed after each task).
 */
class SlotsAutoSpinCloseProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private CraftLikeInventory inv;
    private SlotsMachine machine;

    @BeforeEach
    void setUp() throws Exception {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, Material.EMERALD);
        env.config.set("dealers.slots-auto.slots-rows", 1);
        when(env.plugin.getChipValue(anyString(), anyInt())).thenReturn(5.0);
        PendingPayoutStore pending = new PendingPayoutStore(env.plugin);
        when(env.plugin.getPendingPayoutStore()).thenReturn(pending);
        p = env.new TestPlayer();
        inv = new CraftLikeInventory();
        inv.slots[0] = new ItemStack(Material.EMERALD, 64);
        p.useInventory(inv.inventory);
        machine = new SlotsMachine(UUID.randomUUID(), p.player, env.plugin, "slots-auto", mock(SlotsInventory.class));
        p.top.set(machine.getInventory());
        Field active = SlotsMachine.class.getDeclaredField("autoSpinActive");
        active.setAccessible(true);
        active.setBoolean(machine, true);
    }

    @AfterEach
    void tearDown() {
        try {
            if (p != null && machine != null) {
                SessionRegistry.unregister(p.id, machine);
            }
        } finally {
            if (env != null) {
                env.close();
            }
        }
    }

    private void scheduleNextAutoSpin() throws Exception {
        Method m = SlotsMachine.class.getDeclaredMethod("scheduleNextAutoSpin");
        m.setAccessible(true);
        m.invoke(machine);
    }

    private long spins() throws Exception {
        Field f = SlotsMachine.class.getDeclaredField("controller");
        f.setAccessible(true);
        return ((SlotsSpinController) f.get(machine)).generation();
    }

    private void closeWindow() {
        InventoryCloseEvent close = mock(InventoryCloseEvent.class);
        when(close.getInventory()).thenReturn(machine.getInventory());
        when(close.getPlayer()).thenReturn(p.player);
        p.top.set(null);
        machine.onInventoryClose(close);
    }

    private String advanceTolerant(long ticks) {
        try {
            env.scheduler.advance(ticks);
            return null;
        } catch (RuntimeException e) {
            return e.toString(); // presentation code after an accepted spin may not run on the stand-in
        }
    }

    @Test
    void controlEscapeOnTheTickBeforeCannotTriggerIt() throws Exception {
        scheduleNextAutoSpin(); // due at tick 10
        env.scheduler.advance(9);
        closeWindow(); // a client packet: handled outside the scheduler heartbeat, at tick 9
        advanceTolerant(5);
        assertFalse(SessionRegistry.isRegistered(p.id, machine), "precondition: the close cleanup ran");
        assertEquals(0L, spins(), "an Escape close stops the auto spin before it is due");
        assertEquals(64, inv.countAll(Material.EMERALD), "nothing charged");
    }

    @Test
    void aCloseFromAnotherPluginsTaskOnTheDueTickStillChargesOneSpin() throws Exception {
        // Another plugin's timer, created before the auto task, due the same tick, that closes the window.
        env.scheduler.asBukkit().runTaskLater(env.plugin, this::closeWindow, 10L);
        scheduleNextAutoSpin(); // due at tick 10, created after
        String afterAccept = advanceTolerant(5 + 5);
        String rest = advanceTolerant(5);

        assertFalse(SessionRegistry.isRegistered(p.id, machine), "precondition: the close cleanup ran");
        long spun = spins();
        int left = inv.countAll(Material.EMERALD);
        System.out.println("SA1: spins after close=" + spun + ", emeralds 64 -> " + left + " (+ any queued win "
            + env.plugin.getPendingPayoutStore().getPending(p.id) + "), exceptions: " + afterAccept + " / " + rest);
        assertEquals(0L, spun,
            "BUG SA1: the window was closed on tick 10 by a task that ran before the auto spin; the auto spin still ran ("
                + spun + " spin, emeralds 64 -> " + left + ")");
    }
}
