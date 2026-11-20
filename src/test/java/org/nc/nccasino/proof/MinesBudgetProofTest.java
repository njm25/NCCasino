package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.budget.ProgressiveLiability;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesLiability;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.session.SessionRegistry;

/**
 * D5 (a failed budget save at settlement blocks every later Start at that table)
 * and D2/M2 (the reservation is computed with a multiplier floored to 6
 * decimals, the payout with the full double).
 */
class MinesBudgetProofTest {

    private static final String DEALER = "mines-limited";

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private MinesTable table;
    private final AtomicBoolean failSaves = new AtomicBoolean();

    @BeforeEach
    void setUp() throws Exception {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.VAULT, Material.EMERALD);
        p = env.new TestPlayer();
        table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, DEALER, mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());
    }

    @AfterEach
    void tearDown() {
        try {
            SessionRegistry.unregister(p.id, table);
        } finally {
            env.close();
        }
    }

    private void limitedDealer() throws Exception {
        env.config.set("dealers." + DEALER + ".budget.mode", "LIMITED");
        env.config.set("dealers." + DEALER + ".budget.underwriting-baseline", "100000");
        env.config.set("dealers." + DEALER + ".budget.guaranteed-worst-case-rounds", "1");
        DealerBudgetStore store = new DealerBudgetStore(env.plugin);
        store.ensureInitialFunding(DEALER, Money.of(new BigDecimal("100000")), java.time.Instant.now().getEpochSecond());
        store.setBalance(DEALER, Money.of(new BigDecimal("100000")));
        DealerBudgetService service = new DealerBudgetService(env.plugin, store);
        when(env.plugin.getDealerBudgetService()).thenReturn(service);
        Method sf = DealerBudgetStore.class.getDeclaredMethod("storeFile");
        sf.setAccessible(true);
        StoreFile counting = spy((StoreFile) sf.invoke(store));
        org.mockito.Mockito.doAnswer(call -> {
            if (failSaves.get()) {
                throw new java.io.IOException("injected: disk full");
            }
            return call.callRealMethod();
        }).when(counting).save(org.mockito.ArgumentMatchers.any());
        Field f = DealerBudgetStore.class.getDeclaredField("storeFile");
        f.setAccessible(true);
        f.set(store, counting);
    }

    private void click(int slot) {
        table.handleClick(slot, p.player, p.click(slot));
    }

    @Test
    void d5FailedSettlementSaveBlocksTheNextStart() throws Exception {
        limitedDealer();
        env.economy.set(p.id, 10);
        click(52);   // All In 10
        click(44);   // Start: reserves
        assertEquals(MinesTable.GameState.PLAYING, table.gameState, "precondition: round 1 started on a funded LIMITED dealer");
        click(49);   // Cash Out, no pick
        failSaves.set(true);
        env.scheduler.advance(10); // payout + settlement while the budget file cannot be written
        failSaves.set(false);
        assertEquals(10.0, env.economy.balance(p.id), "precondition: the stake came back to the player");
        env.scheduler.advance(30); // reset
        assertEquals(MinesTable.GameState.PLACING_WAGER, table.gameState, "precondition: the table reset");

        when(env.preferences.getMessageSetting()).thenReturn(org.nc.nccasino.helpers.Preferences.MessageSetting.STANDARD);
        p.messages.clear();
        click(52);   // All In 10 again
        assertEquals(0.0, env.economy.balance(p.id), "precondition: round 2 stake of 10 placed");
        click(44);   // Start round 2, disk healthy again
        assertTrue(p.messages.contains("mines.dealer-cannot-cover") || table.gameState == MinesTable.GameState.PLAYING,
            "precondition: if Start was refused, it was the dealer-budget check; messages=" + p.messages);
        System.out.println("D5: round 2 state=" + table.gameState + " messages=" + p.messages + " log=" + env.severeLogs);
        assertEquals(MinesTable.GameState.PLAYING, table.gameState,
            "BUG D5: after one failed settlement save the next Start is refused (" + p.messages + ") although the disk works again");
    }

    @Test
    void m2ReservationIsShortOfTheRealMinesPayout() throws Exception {
        double stake = 3_500_000;
        BigDecimal reserved = MinesLiability.currentExposure(stake, 25, 3, 2).maxGrossPayout();
        Field picks = MinesTable.class.getDeclaredField("safePicks");
        picks.setAccessible(true);
        Method mult = MinesTable.class.getDeclaredMethod("calculatePayoutMultiplier", int.class);
        mult.setAccessible(true);
        double winnings = stake * (double) mult.invoke(table, 2); // MinesTable.cashOut: totalBet * calculatePayoutMultiplier(safePicks)
        BigDecimal paid = MoneyHelper.clampNonNegative(MoneyHelper.bd(winnings)); // the Vault deposit amount
        System.out.println("M2: reserved " + reserved + " paid " + paid);
        assertTrue(reserved.compareTo(paid) >= 0,
            "BUG M2: Mines 3 mines/2 picks, stake 3,500,000 (Vault): reserved " + reserved.toPlainString()
                + ", pays " + paid.toPlainString() + ", short " + paid.subtract(reserved).toPlainString());
    }

    @Test
    void d2ReservationIsShortOfTheRealDragonPayout() {
        double stake = 1_000_000_000;
        BigDecimal reserved = ProgressiveLiability.dragonCurrentExposure(stake, 7, 8, 1).maxGrossPayout();
        // DragonClient Vault cash-out: bd(totalBet) * bd(calculatePayoutMultiplier()), same 0.99/probability formula
        BigDecimal paid = MoneyHelper.bd(stake).multiply(MoneyHelper.bd(ProgressiveLiability.dragonMultiplier(7, 8, 1)));
        System.out.println("D2: reserved " + reserved + " paid " + paid);
        assertTrue(reserved.compareTo(paid) >= 0,
            "BUG D2: Dragon 8 columns/7 safe, 1 floor, stake 1,000,000,000 (Vault): reserved " + reserved.toPlainString()
                + ", pays " + paid.toPlainString() + ", short " + paid.subtract(reserved).toPlainString());
    }
}
