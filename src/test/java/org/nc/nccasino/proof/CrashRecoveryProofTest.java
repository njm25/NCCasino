package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Tag;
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

    /**
     * BR2: the round settled with a 40 win; the intent write landed, the
     * process died before the removal write and before delivery. Startup
     * completes the 40 on the dealer's books but nothing is queued for the
     * player.
     */
    @Test
    @Tag("known-issue") // the file cannot tell "never paid" from "paid, removal not saved"; owing it could pay twice
    void anAwardedWinFoundAtStartupIsOwedToThePlayer() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            DealerBudgetStore store = new DealerBudgetStore(env.plugin);
            UUID player = UUID.randomUUID();
            Commitment c = limited(env, store).reserve("slots", player, "Slots", "s-spin-1", EMERALD, Exposure.of(10, 50));
            assertTrue(c.isAccepted(), "precondition: reserved");
            BigDecimal before = store.liveBalance("slots");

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
            List<String> lines = restarted.closeReservationsFromEarlierRuns();
            PendingPayoutStore pending = new PendingPayoutStore(env.plugin);
            BigDecimal after = restarted.liveBalance("slots");
            // 10c escrow model: of the awarded 40, the 10 stake comes back out of escrow and only the net 30 is the dealer's.
            assertEquals(0, Money.of(30).compareTo(Money.subtract(before, after)), "precondition: the dealer was debited the net 30 at startup");
            assertEquals(1, pending.getPending(player).size(),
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
    @Tag("known-issue") // the reservation is saved before the stake is taken; returning it could pay a stake never taken
    void aStakeTakenBeforeACrashIsReturnedOrOwed() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            DealerBudgetStore store = new DealerBudgetStore(env.plugin);
            UUID player = UUID.randomUUID();
            Commitment c = limited(env, store).reserve("slots", player, "Slots", "s-spin-1", EMERALD, Exposure.of(10, 50));
            assertTrue(c.isAccepted(), "precondition: reserved");
            // (the 10 is debited from the player right after, SlotsSpinController.java:311; then the crash)

            DealerBudgetStore restarted = new DealerBudgetStore(env.plugin);
            List<String> lines = restarted.closeReservationsFromEarlierRuns();
            PendingPayoutStore pending = new PendingPayoutStore(env.plugin);
            assertEquals(1, pending.getPending(player).size(),
                "BUG P3/B11: after a crash mid-spin the 10 stake stays with the LIMITED dealer (balance "
                    + Money.store(restarted.liveBalance("slots")) + ") and nothing is owed to the player; console: " + lines
                    + " (an UNLIMITED dealer keeps no record at all)");
        }
    }
}
