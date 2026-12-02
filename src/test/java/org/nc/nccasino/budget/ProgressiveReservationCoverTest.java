package org.nc.nccasino.budget;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.games.Mines.MinesLiability;
import org.nc.nccasino.payout.BankedCurrency;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 10c review item 1 (M2/D2 on Vault): a Mines or Dragon Descent cash-out must
 * never pay more than its reservation, and the dealer's books must stay exact.
 *
 * <p>Built like the reviewer's probe: the real {@link DealerBudgetStore}, the
 * real {@link MinesLiability} / {@link ProgressiveLiability} reservation, and
 * the payout computed exactly as the game computes it:
 *
 * <ul>
 *   <li>Mines (Vault and item): {@code totalBet * multiplier} as a double
 *       ({@code MinesTable.cashOut}), settled as {@code Money.of(winnings)},
 *       deposited as {@code bd(winnings)}.
 *   <li>Dragon Descent Vault: {@code bd(totalBet).multiply(bd(multiplier))}
 *       ({@code DragonClient}), settled as {@code Money.of} of that.
 *   <li>Dragon Descent item / teardown: {@code totalBet * multiplier} as a double.
 * </ul>
 *
 * <p>Each ledger cash-out is funded with exactly its own reservation and
 * nothing else, so any reservation short of the payout shows up as a
 * shortfall rather than being quietly absorbed by free money.
 */
class ProgressiveReservationCoverTest {

    private static final UUID PLAYER = UUID.nameUUIDFromBytes("cover-player".getBytes(StandardCharsets.UTF_8));
    private static final BankedCurrency VAULT = new BankedCurrency(CurrencyMode.VAULT, null, "Dollars");

    /** The probe's stakes plus awkward fractional ones and large round ones. */
    private static final double[] STAKES = {
        1, 7, 10, 0.1, 0.3, 1.2345678, 3.14159265, 12.345678901, 99.99, 777.777777,
        12_345.678901, 999_999.999999, 3_500_000, 123_456_789.123, 1_000_000_000,
    };

    @TempDir
    Path tempDir;

    private Nccasino plugin;

    @BeforeEach
    void setUp() {
        plugin = mock(Nccasino.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("ProgressiveReservationCoverTest"));
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
    }

    // ---- the arithmetic, over the whole matrix ---------------------------------

    @Test
    void everyMinesCashOutIsCoveredByItsReservation() {
        List<Double> stakes = stakesWithRandomOnes(1);
        int cases = 0;
        for (int tiles : new int[] {25, 16, 9}) {
            for (int mines = 1; mines < tiles; mines++) {
                for (int picks = 1; picks <= tiles - mines; picks++) {
                    for (double stake : stakes) {
                        double multiplier = MinesLiability.payoutMultiplier(tiles, mines, picks);
                        BigDecimal reservedGross = MinesLiability.currentExposure(stake, tiles, mines, picks).maxGrossPayout();
                        double winnings = stake * multiplier; // MinesTable.cashOut
                        String what = "Mines " + tiles + "/" + mines + " picks " + picks + " stake " + stake;
                        if (reservedGross.compareTo(Money.MAX) > 0) {
                            continue; // refused up front as NUMERIC_LIMIT, never reserved
                        }
                        assertCovers(reservedGross, MoneyHelper.clampNonNegative(MoneyHelper.bd(winnings)),
                            what + " (Vault deposit)");
                        assertCovers(reservedGross, Money.of(winnings), what + " (settled figure)");
                        // Never more than a few millionths over, plus the doubles' own
                        // relative error (~1e-16 per factor) on a very large payout.
                        BigDecimal slack = new BigDecimal("0.000002").add(BigDecimal.valueOf(winnings * 1e-15));
                        assertTrue(reservedGross.subtract(Money.of(winnings)).compareTo(slack) <= 0,
                            what + ": rounded up by at most one millionth, got " + reservedGross + " for " + Money.of(winnings));
                        // Item mode: the gross is rounded up to a whole item; the
                        // cash-out rounds the double probabilistically, at most up.
                        if (stake == Math.rint(stake)) {
                            BigDecimal itemCeiling = MoneyHelper.reservationCeilingForMode(reservedGross, CurrencyMode.STANDARD);
                            assertCovers(itemCeiling, BigDecimal.valueOf(Math.ceil(winnings)), what + " (item mode)");
                        }
                        cases++;
                    }
                }
            }
        }
        assertTrue(cases > 10_000, "the matrix ran: " + cases);
    }

    @Test
    void everyDragonCashOutIsCoveredByItsReservation() {
        List<Double> stakes = stakesWithRandomOnes(2);
        int cases = 0;
        for (int columns = 2; columns <= 9; columns++) {
            for (int safe = 1; safe < columns; safe++) {
                for (int floors = 1; floors <= 10; floors++) {
                    for (double stake : stakes) {
                        double multiplier = ProgressiveLiability.dragonMultiplier(safe, columns, floors);
                        BigDecimal reservedGross =
                            ProgressiveLiability.dragonCurrentExposure(stake, safe, columns, floors).maxGrossPayout();
                        BigDecimal next =
                            ProgressiveLiability.dragonExposureAfterNextFloor(stake, safe, columns, floors - 1).maxGrossPayout();
                        String what = "Dragon " + safe + " safe of " + columns + ", floor " + floors + ", stake " + stake;
                        assertEquals(0, next.compareTo(reservedGross),
                            what + ": the check before a floor reserves what that floor pays");
                        if (reservedGross.compareTo(Money.MAX) > 0) {
                            continue;
                        }
                        BigDecimal vaultPaid = MoneyHelper.clampNonNegative(MoneyHelper.bd(stake))
                            .multiply(MoneyHelper.bd(multiplier)); // DragonClient Vault cash-out
                        assertCovers(reservedGross, vaultPaid, what + " (Vault deposit)");
                        assertCovers(reservedGross, Money.of(vaultPaid), what + " (Vault settled figure)");
                        double asDouble = stake * multiplier; // item cash-out and teardown
                        assertCovers(reservedGross, Money.of(asDouble), what + " (double settled figure)");
                        if (stake == Math.rint(stake)) {
                            BigDecimal itemCeiling = MoneyHelper.reservationCeilingForMode(reservedGross, CurrencyMode.STANDARD);
                            assertCovers(itemCeiling, BigDecimal.valueOf(Math.ceil(asDouble)), what + " (item mode)");
                        }
                        cases++;
                    }
                }
            }
        }
        assertTrue(cases > 5_000, "the matrix ran: " + cases);
    }

    @Test
    void theReviewersProbeFiguresAreNowCovered() {
        // Mines 3 mines / 2 picks, stake 3,500,000: was short 1.000000 per cash-out.
        double minesWinnings = 3_500_000 * MinesLiability.payoutMultiplier(25, 3, 2);
        assertCovers(MinesLiability.currentExposure(3_500_000, 25, 3, 2).maxGrossPayout(),
            MoneyHelper.bd(minesWinnings), "Mines probe");
        // Dragon 7 safe of 8, 1 floor, stake 1,000,000,000 (D2).
        BigDecimal dragonPaid = MoneyHelper.bd(1_000_000_000d).multiply(MoneyHelper.bd(ProgressiveLiability.dragonMultiplier(7, 8, 1)));
        assertCovers(ProgressiveLiability.dragonCurrentExposure(1_000_000_000d, 7, 8, 1).maxGrossPayout(),
            dragonPaid, "Dragon probe");
        // Nothing cleared / no pick: exactly the stake, as before.
        assertEquals(0, MinesLiability.currentExposure(1.2345678, 25, 3, 0).maxGrossPayout().compareTo(Money.of(1.2345678)));
        assertEquals(0, ProgressiveLiability.dragonCurrentExposure(1.2345678, 7, 8, 0).maxGrossPayout().compareTo(Money.of(1.2345678)));
    }

    // ---- through the real store: no shortfall, exact books ---------------------

    @Test
    void minesCashOutsOnAVaultLedgerFundedWithOnlyTheirReservationLeaveExactBooks() {
        DealerBudgetStore store = new DealerBudgetStore(plugin);
        int[] mineCounts = {1, 3, 5, 12, 24};
        int cashOuts = 0;
        for (int mines : mineCounts) {
            for (int picks = 1; picks <= 25 - mines; picks += (mines < 5 ? 3 : 1)) {
                for (double stake : new double[] {1.2345678, 99.99, 12_345.678901, 3_500_000, 1_000_000_000}) {
                    Exposure exposure = MinesLiability.currentExposure(stake, 25, mines, picks);
                    if (exposure.maxGrossPayout().compareTo(Money.MAX) > 0) {
                        continue; // refused up front as NUMERIC_LIMIT, never reserved
                    }
                    BigDecimal winnings = Money.of(stake * MinesLiability.payoutMultiplier(25, mines, picks));
                    settleOnALedgerHoldingOnlyItsReservation(store, "mines-" + mines + "-" + picks + "-" + cashOuts,
                        exposure, winnings);
                    cashOuts++;
                }
            }
        }
        assertTrue(cashOuts > 100, "cash-outs run: " + cashOuts);
    }

    @Test
    void dragonCashOutsOnAVaultLedgerFundedWithOnlyTheirReservationLeaveExactBooks() {
        DealerBudgetStore store = new DealerBudgetStore(plugin);
        int cashOuts = 0;
        for (int[] board : new int[][] {{7, 8}, {1, 2}, {2, 3}, {4, 5}, {3, 9}}) {
            for (int floors = 1; floors <= 9; floors++) {
                for (double stake : new double[] {1.2345678, 99.99, 12_345.678901, 3_500_000, 1_000_000_000}) {
                    Exposure exposure = ProgressiveLiability.dragonCurrentExposure(stake, board[0], board[1], floors);
                    if (exposure.maxGrossPayout().compareTo(Money.MAX) > 0) {
                        continue;
                    }
                    double multiplier = ProgressiveLiability.dragonMultiplier(board[0], board[1], floors);
                    BigDecimal paid = Money.of(MoneyHelper.bd(stake).multiply(MoneyHelper.bd(multiplier)));
                    settleOnALedgerHoldingOnlyItsReservation(store,
                        "dragon-" + board[0] + "-" + board[1] + "-" + floors + "-" + cashOuts, exposure, paid);
                    cashOuts++;
                }
            }
        }
        assertTrue(cashOuts > 150, "cash-outs run: " + cashOuts);
    }

    /**
     * Funds a fresh dealer with exactly the bet's reservation R, reserves it,
     * escrows the stake and settles {@code payout}. With R covering the
     * payout, nothing is short and the ledger ends at exactly {@code R - (payout - stake)}.
     */
    private static void settleOnALedgerHoldingOnlyItsReservation(
        DealerBudgetStore store, String dealer, Exposure exposure, BigDecimal payout) {

        BigDecimal reserve = exposure.maxHouseLoss();
        assertTrue(store.setBalance(dealer, reserve), dealer + ": funding");
        Reservation reservation = new Reservation(
            Reservation.forCommitment(dealer, PLAYER, "round-1"), dealer, PLAYER, "Mines", VAULT,
            reserve, 1_700_000_000L);
        assertNotNull(store.escrowAndReserve(reservation, exposure.stake()), dealer + ": reserve");
        Settlement settlement = store.settle(dealer, reservation.id(), payout);

        assertEquals(Settlement.Status.SETTLED, settlement.status(), dealer);
        assertFalse(settlement.exposureViolation(),
            dealer + ": paid " + payout + " against a reservation of " + reserve + " net (stake " + exposure.stake() + ")");
        assertFalse(settlement.insolvent(), dealer);
        assertTrue(store.shortfalls(dealer).isEmpty(), dealer + ": no shortfall " + store.shortfalls(dealer));
        BigDecimal netPaid = Money.subtract(payout, exposure.stake());
        assertEquals(0, store.liveBalance(dealer).compareTo(Money.subtract(reserve, netPaid)),
            dealer + ": exact books, ledger " + store.liveBalance(dealer) + " = " + reserve + " - " + netPaid);
        assertEquals(0, store.reservedTotal(dealer).compareTo(Money.ZERO), dealer);
        assertEquals(0, store.escrowedTotal(dealer).compareTo(Money.ZERO), dealer);
        assertTrue(store.forgetDealer(dealer), dealer + ": keep the file small");
    }

    private static void assertCovers(BigDecimal reserved, BigDecimal paid, String what) {
        assertTrue(reserved.compareTo(paid) >= 0,
            what + ": reserved " + reserved.toPlainString() + " but pays " + paid.toPlainString()
                + ", short " + paid.subtract(reserved).toPlainString());
    }

    private static List<Double> stakesWithRandomOnes(long seed) {
        List<Double> stakes = new ArrayList<>();
        for (double stake : STAKES) {
            stakes.add(stake);
        }
        Random random = new Random(seed);
        for (int i = 0; i < 25; i++) {
            stakes.add(random.nextDouble() * Math.pow(10, random.nextInt(10)));
        }
        return stakes;
    }
}
