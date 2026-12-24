package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.Commitment;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Exposure;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.payout.StakeLedger;

/**
 * Crash recovery (P3/B11, BR2), simulated: the budget file is left exactly as
 * a crash at the named point leaves it, then a fresh store is loaded the way
 * onEnable does (Nccasino.java:318-321). Nothing here can kill a real server;
 * the on-disk state is what a crash at that instant would leave, given the
 * code's write order (reserve = 1 save; settle = intent save, then removal save).
 */
class CrashRecoveryProofTest {

    @TempDir
    File dataFolder;

    private static final BankedCurrency EMERALD = new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald");

    private DealerBudgetService limited(MinesSlotsProofEnv env, DealerBudgetStore store) {
        env.config.set("dealers.slots.budget.mode", "LIMITED");
        env.config.set("dealers.slots.budget.underwriting-baseline", "1000");
        env.config.set("dealers.slots.budget.guaranteed-worst-case-rounds", "1");
        return new DealerBudgetService(env.plugin, store);
    }

    /** The player's own data as the server saved it with the inventory, plus the ledger the bets are written to. */
    private Player bettor(MinesSlotsProofEnv env, UUID id) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("bettor");
        org.bukkit.persistence.PersistentDataContainer data = AdminLifecycleProofTest.mapPdc();
        when(player.getPersistentDataContainer()).thenReturn(data);
        newLedger(env);
        return player;
    }

    private static void newLedger(MinesSlotsProofEnv env) {
        StakeLedger ledger = new StakeLedger(env.plugin);
        when(env.plugin.getStakeLedger()).thenReturn(ledger);
    }

    /** What onEnable and the next join do: close the old reservations, then settle what the player left open. */
    private PendingPayoutStore restart(MinesSlotsProofEnv env, DealerBudgetStore restarted, Player player, List<String> lines) {
        when(env.plugin.getDealerBudgetService()).thenReturn(new DealerBudgetService(env.plugin, restarted));
        env.plugin.getStakeLedger().close();
        newLedger(env);
        lines.addAll(restarted.closeReservationsFromEarlierRuns());
        PendingPayoutStore pending = new PendingPayoutStore(env.plugin);
        when(env.plugin.getPendingPayoutStore()).thenReturn(pending);
        env.plugin.getStakeLedger().playerPresent(player, true);
        return pending;
    }

    /**
     * BR2: the round settled with a 40 win; the intent write landed, the
     * process died before the removal write and before delivery. Startup
     * completes the 40 on the dealer's books but nothing is queued for the
     * player.
     */
    @Test
    void anAwardedWinFoundAtStartupIsOwedToThePlayer() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            DealerBudgetStore store = new DealerBudgetStore(env.plugin);
            UUID player = UUID.randomUUID();
            Player bettor = bettor(env, player);
            DealerBudgetService budget = limited(env, store);
            when(env.plugin.getDealerBudgetService()).thenReturn(budget);
            Commitment c = budget.reserve("slots", player, "Slots", "s-spin-1", EMERALD, Exposure.of(10, 50));
            assertTrue(c.isAccepted(), "precondition: reserved");
            BigDecimal before = store.liveBalance("slots");
            env.plugin.getStakeLedger().staked(bettor, "slots", 10);
            env.plugin.getStakeLedger().dealerBooked(player, "slots", c.reservation().id(), Money.of(-30)); // written just before settle()'s first write

            // Crash right after settle()'s first write (DealerBudgetStore.java:861-868): the reservation now carries its intent.
            File file = new File(dataFolder, "data/dealer-budgets.yml");
            YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
            List<Map<?, ?>> reservations = yaml.getMapList("dealers.slots.reservations");
            assertEquals(1, reservations.size(), "precondition: one reservation on disk");
            List<Map<String, Object>> edited = new ArrayList<>();
            for (Map<?, ?> r : reservations) {
                Map<String, Object> copy = new LinkedHashMap<>();
                r.forEach((k, v) -> copy.put(String.valueOf(k), v));
                copy.put("settlement-payout", Money.store(Money.of(40)));
                edited.add(copy);
            }
            yaml.set("dealers.slots.reservations", edited);
            yaml.save(file);

            DealerBudgetStore restarted = new DealerBudgetStore(env.plugin);
            List<String> lines = new ArrayList<>();
            PendingPayoutStore pending = restart(env, restarted, bettor, lines);
            BigDecimal after = restarted.liveBalance("slots");
            // 10c escrow model: of the awarded 40, the 10 stake comes back out of escrow and only the net 30 is the dealer's.
            assertEquals(0, Money.of(30).compareTo(Money.subtract(before, after)), "precondition: the dealer was debited the net 30 at startup");
            assertEquals(40.0, owed(pending, player),
                "BUG BR2: startup debited the dealer the awarded 40 (" + Money.store(before) + " -> " + Money.store(after)
                    + ") but queued nothing for the player; only a console line: " + lines);
        }
    }

    /**
     * P3/B11: the stake was taken and the reservation saved, then the process
     * died before any result was recorded. Startup releases the reservation
     * at 0, the dealer keeps the stake, and nothing is owed to the player.
     */
    @Test
    void aStakeTakenBeforeACrashIsReturnedOrOwed() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            DealerBudgetStore store = new DealerBudgetStore(env.plugin);
            UUID player = UUID.randomUUID();
            Player bettor = bettor(env, player);
            DealerBudgetService budget = limited(env, store);
            when(env.plugin.getDealerBudgetService()).thenReturn(budget);
            Commitment c = budget.reserve("slots", player, "Slots", "s-spin-1", EMERALD, Exposure.of(10, 50));
            assertTrue(c.isAccepted(), "precondition: reserved");
            env.plugin.getStakeLedger().staked(bettor, "slots", 10); // debited in the same tick, saved with the player; then the crash

            DealerBudgetStore restarted = new DealerBudgetStore(env.plugin);
            List<String> lines = new ArrayList<>();
            PendingPayoutStore pending = restart(env, restarted, bettor, lines);
            assertEquals(0, Money.of(1000).compareTo(restarted.liveBalance("slots")), "the dealer is back at the balance from before the bet");
            assertEquals(10.0, owed(pending, player),
                "BUG P3/B11: after a crash mid-spin the 10 stake stays with the LIMITED dealer (balance "
                    + Money.store(restarted.liveBalance("slots")) + ") and nothing is owed to the player; console: " + lines
                    + " (an UNLIMITED dealer keeps no record at all)");
        }
    }

    private static double owed(PendingPayoutStore pending, UUID player) {
        return pending.getPending(player).stream().mapToDouble(org.nc.nccasino.payout.PendingPayout::amount).sum();
    }
}
