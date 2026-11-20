package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.session.SessionRegistry;

/**
 * P4/B12 (a debt is forgotten when the pending save fails), P1/B6 (a delivered
 * payout whose removal cannot be saved is paid again after a restart) and the
 * memory-only branch for an unreadable file. Disk failure is injected by putting
 * a directory where StoreFile writes its temp file (data/pending-payouts.yml.tmp):
 * the write fails, the existing file stays intact and readable.
 */
class PendingPayoutLossProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private MinesTable table;

    @BeforeEach
    void setUp() {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.VAULT, Material.EMERALD);
        when(env.plugin.getVaultHook().isEconomyAvailable()).thenReturn(true);
        p = env.new TestPlayer();
    }

    @AfterEach
    void tearDown() {
        if (table != null) {
            SessionRegistry.unregister(p.id, table);
        }
        env.close();
    }

    private File tempTarget() {
        return new File(dir.toFile(), "data/pending-payouts.yml.tmp");
    }

    private void breakDisk() {
        assertTrue(tempTarget().mkdirs() || tempTarget().isDirectory(), "fixture: could not block the temp file");
        try {
            // non-empty, so StoreFile's temp.delete() in its catch cannot remove the block
            Files.writeString(new File(tempTarget(), "keep").toPath(), "x");
        } catch (java.io.IOException e) {
            throw new AssertionError("fixture", e);
        }
    }

    private void repairDisk() {
        assertTrue(new File(tempTarget(), "keep").delete() && tempTarget().delete(), "fixture: could not unblock the temp file");
    }

    private PendingPayout vaultPayout(double amount) {
        return PendingPayout.create(p.id, "Mines", "mines-a", CurrencyMode.VAULT, null, "Dollar", amount, "won");
    }

    @Test
    void p4MinesUndoAllRefundIsLostWhenDepositAndPendingSaveBothFail() throws Exception {
        PendingPayoutStore store = new PendingPayoutStore(env.plugin);
        when(env.plugin.getPendingPayoutStore()).thenReturn(store);
        env.economy.set(p.id, 500);
        table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-a", mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());
        table.handleClick(52, p.player, p.click(52)); // All In 500
        assertEquals(0.0, env.economy.balance(p.id), "precondition: 500 staked");

        env.economy.failDeposits = true; // economy plugin refuses the refund
        breakDisk();                     // and the pending file cannot be written
        table.handleClick(45, p.player, p.click(45)); // Undo All

        double owed = store.getPending(p.id).stream().mapToDouble(PendingPayout::amount).sum();
        double reloadedOwed = new PendingPayoutStore(env.plugin).getPending(p.id).stream()
            .mapToDouble(PendingPayout::amount).sum();
        System.out.println("P4: balance " + env.economy.balance(p.id) + ", owed in memory " + owed
            + ", owed after reload " + reloadedOwed + ", log " + env.severeLogs);
        assertEquals(500.0, env.economy.balance(p.id) + owed,
            "BUG P4/B12/M3: Undo All of 500 with a refused deposit and a failed save: paid "
                + env.economy.balance(p.id) + ", owed in memory " + owed + ", on disk " + reloadedOwed
                + "; only a log line remains: " + env.severeLogs);
    }

    @Test
    void p1DeliveredPayoutIsPaidAgainAfterRestartWhenTheRemovalCannotBeSaved() {
        PendingPayoutStore store = new PendingPayoutStore(env.plugin);
        assertTrue(store.addPendingPayout(vaultPayout(50)), "precondition: payout saved");

        breakDisk();
        store.attemptDeliver(p.player); // join: pays 50, removal save fails
        repairDisk();
        assertEquals(50.0, env.economy.balance(p.id), "precondition: first delivery paid 50");

        PendingPayoutStore afterRestart = new PendingPayoutStore(env.plugin);
        afterRestart.attemptDeliver(p.player); // next join after a restart
        double paid = env.economy.balance(p.id);
        System.out.println("P1: owed 50, paid " + paid + ", log " + env.severeLogs);
        assertEquals(50.0, paid, "BUG P1/B6: 50 owed, " + paid + " paid across a restart after one failed removal save");
    }

    @Test
    void memoryOnlyPayoutForAnUnreadableFileDoesNotSurviveARestart() throws Exception {
        File file = new File(dir.toFile(), "data/pending-payouts.yml");
        file.getParentFile().mkdirs();
        Files.writeString(file.toPath(), "payouts: [unclosed\n");
        PendingPayoutStore store = new PendingPayoutStore(env.plugin);
        assertTrue(store.addPendingPayout(vaultPayout(25)), "precondition: the add reports success (memory only)");

        // The admin repairs the file the way the SEVERE log tells him to, then restarts.
        Files.writeString(file.toPath(), "payouts: {}\n");
        boolean survives = new PendingPayoutStore(env.plugin).hasPending(p.id);
        assertFalse(store.getPending(p.id).isEmpty(), "precondition: it was held in memory");
        assertTrue(survives, "BUG P4 (:173-180): a 25 payout accepted as 'saved' while the file was unreadable is gone after a restart");
    }
}
