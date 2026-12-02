package org.nc.nccasino.budget;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesLiability;
import org.nc.nccasino.payout.BankedCurrency;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The escrow model of a LIMITED dealer's budget (schema version 3 of
 * {@code data/dealer-budgets.yml}).
 *
 * <p>An open bet's stake sits in escrow, outside the dealer's live balance,
 * and the reservation is that bet's own largest <em>net</em> win, backed only
 * by the dealer's own money. The consequences checked here: an undo or refund
 * can never be refused for funding, no stake (or hedge) ever counts as cover
 * for another bet, settlement moves exactly {@code stake - payout} or
 * {@code payout - stake}, a version 1/2 file keeps its old meaning until its
 * reservations settle, and a failed write changes nothing.
 */
class DealerBudgetEscrowTest {

    private static final String DEALER = "vault";
    private static final UUID PLAYER = UUID.nameUUIDFromBytes("escrow-player".getBytes(StandardCharsets.UTF_8));
    private static final BankedCurrency EMERALDS =
        new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Casino Token");

    @TempDir
    Path tempDir;

    private Nccasino plugin;
    private FileConfiguration config;

    @BeforeEach
    void setUp() {
        plugin = mock(Nccasino.class);
        config = new YamlConfiguration();
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DealerBudgetEscrowTest"));
        when(plugin.getConfig()).thenReturn(config);
    }

    // ---- fixtures ----------------------------------------------------------

    private DealerBudgetStore store() {
        return new DealerBudgetStore(plugin);
    }

    private Path budgetFile() {
        return tempDir.resolve("data").resolve("dealer-budgets.yml");
    }

    private static BigDecimal money(String value) {
        return Money.of(new BigDecimal(value));
    }

    private static BigDecimal cents(long cents) {
        return Money.of(BigDecimal.valueOf(cents, 2));
    }

    private static String id(String key) {
        return Reservation.forCommitment(DEALER, PLAYER, key);
    }

    private static Reservation reservation(String key, BigDecimal net) {
        return new Reservation(id(key), DEALER, PLAYER, "Slots", EMERALDS, net, 1_700_000_000L);
    }

    private static Reservation reservation(String key, String net) {
        return reservation(key, money(net));
    }

    /** Opens an escrow bet and fails the test if the store refuses it. */
    private static Reservation open(DealerBudgetStore store, String key, String net, String stake) {
        Reservation opened = store.escrowAndReserve(reservation(key, net), money(stake));
        assertNotNull(opened, "test setup: bet " + key + " (net " + net + ", stake " + stake + ") must be admitted");
        return opened;
    }

    private void makeLimited(DealerBudgetStore store, String baseline, int rounds) {
        config.set("dealers." + DEALER + ".budget.mode", "LIMITED");
        config.set("dealers." + DEALER + ".budget.underwriting-baseline", baseline);
        config.set("dealers." + DEALER + ".budget.guaranteed-worst-case-rounds", String.valueOf(rounds));
        // Same fixture as DealerBudgetServiceTest: mark the one-time seed as
        // done, then start from zero so each test's deposit is its whole balance.
        store.ensureInitialFunding(DEALER, money("1"), java.time.Instant.now().getEpochSecond());
        store.setBalance(DEALER, Money.ZERO);
    }

    private void writeBudgetFile(String yaml) throws IOException {
        Files.createDirectories(budgetFile().getParent());
        Files.writeString(budgetFile(), yaml);
    }

    /** One reservation row in the stored YAML layout, with any extra keys appended. */
    private static String row(String id, String amount, String... extraLines) {
        StringBuilder yaml = new StringBuilder();
        yaml.append("    - id: \"").append(id).append("\"\n");
        yaml.append("      player: \"").append(PLAYER).append("\"\n");
        yaml.append("      game: \"Slots\"\n");
        yaml.append("      amount: \"").append(amount).append("\"\n");
        yaml.append("      created: 1700000000\n");
        yaml.append("      currency-mode: STANDARD\n");
        yaml.append("      currency-material: EMERALD\n");
        yaml.append("      currency-name: \"Casino Token\"\n");
        for (String line : extraLines) {
            yaml.append("      ").append(line).append("\n");
        }
        return yaml.toString();
    }

    /** A whole budget file for {@link #DEALER}; {@code versionLine} may be null (a version 1 file). */
    private static String budgetYaml(String versionLine, String liveBalance, String... rows) {
        StringBuilder yaml = new StringBuilder();
        if (versionLine != null) {
            yaml.append(versionLine).append("\n");
        }
        yaml.append("dealers:\n");
        yaml.append("  ").append(DEALER).append(":\n");
        yaml.append("    live-balance: \"").append(liveBalance).append("\"\n");
        yaml.append("    refill-boundary: 0\n");
        yaml.append("    baseline-initialized: 1700000000\n");
        if (rows.length == 0) {
            yaml.append("    reservations: []\n");
        } else {
            yaml.append("    reservations:\n");
            for (String row : rows) {
                yaml.append(row);
            }
        }
        return yaml.toString();
    }

    private YamlConfiguration savedFile() {
        return YamlConfiguration.loadConfiguration(budgetFile().toFile());
    }

    private Map<?, ?> savedRow(String reservationId) {
        for (Map<?, ?> raw : savedFile().getMapList("dealers." + DEALER + ".reservations")) {
            if (reservationId.equals(String.valueOf(raw.get("id")))) {
                return raw;
            }
        }
        throw new AssertionError("no saved row for " + reservationId);
    }

    /** Makes every later write fail: the budget file's path becomes a non-empty directory. */
    private void blockBudgetFile() throws IOException {
        File file = budgetFile().toFile();
        assertTrue(!file.exists() || file.delete(), "test setup: removed the budget file");
        assertTrue(file.mkdirs() && new File(file, "block").createNewFile(), "test setup: blocked the budget file path");
    }

    private void unblockBudgetFile() {
        File file = budgetFile().toFile();
        assertTrue(new File(file, "block").delete() && file.delete(), "test setup: unblocked the budget file path");
    }

    private static void assertMoney(BigDecimal expected, BigDecimal actual, String message) {
        assertNotNull(actual, message + " (was null)");
        assertEquals(0, expected.compareTo(actual),
            message + " (expected " + Money.store(expected) + ", was " + Money.store(actual) + ")");
    }

    private static void assertMoney(String expected, BigDecimal actual, String message) {
        assertMoney(money(expected), actual, message);
    }

    private static void assertMoney(String expected, BigDecimal actual) {
        assertMoney(money(expected), actual, "amount");
    }

    private static void assertInvariant(DealerBudgetStore store) {
        DealerBudgetState state = store.state(DEALER);
        assertTrue(state.isConsistent(), "reserved must never exceed the live balance: " + state);
        assertFalse(Money.isNegative(state.liveBalance()), "a dealer must never go negative: " + state);
        assertFalse(Money.isNegative(state.escrowTotal()), "escrow must never go negative: " + state);
    }

    /** Everything a refused or failed operation must leave exactly as it was. */
    private record Snapshot(
        BigDecimal live,
        BigDecimal reserved,
        BigDecimal escrowed,
        Map<String, BigDecimal> amounts,
        Map<String, BigDecimal> escrows,
        Map<String, BigDecimal> intents,
        int shortfalls
    ) {
    }

    private static Snapshot snapshot(DealerBudgetStore store) {
        DealerBudgetState state = store.state(DEALER);
        Map<String, BigDecimal> amounts = new LinkedHashMap<>();
        Map<String, BigDecimal> escrows = new LinkedHashMap<>();
        for (Reservation reservation : state.reservations()) {
            amounts.put(reservation.id(), reservation.amount());
            BigDecimal escrowed = state.escrowedStake(reservation.id());
            escrows.put(reservation.id(), escrowed == null ? Money.ZERO : escrowed);
        }
        return new Snapshot(
            store.liveBalance(DEALER),
            store.reservedTotal(DEALER),
            store.escrowedTotal(DEALER),
            amounts,
            escrows,
            store.settlementIntents(DEALER),
            state.shortfalls().size());
    }

    private static void assertUnchanged(Snapshot before, DealerBudgetStore store, String context) {
        Snapshot after = snapshot(store);
        assertMoney(before.live(), after.live(), context + ": live balance");
        assertMoney(before.reserved(), after.reserved(), context + ": reserved total");
        assertMoney(before.escrowed(), after.escrowed(), context + ": escrowed total");
        assertEquals(before.amounts().keySet(), after.amounts().keySet(), context + ": open reservations");
        for (String key : before.amounts().keySet()) {
            assertMoney(before.amounts().get(key), after.amounts().get(key), context + ": amount of " + key);
            assertMoney(before.escrows().get(key), after.escrows().get(key), context + ": escrow of " + key);
        }
        assertEquals(before.intents().keySet(), after.intents().keySet(), context + ": settlement intents");
        for (String key : before.intents().keySet()) {
            assertMoney(before.intents().get(key), after.intents().get(key), context + ": intent of " + key);
        }
        assertEquals(before.shortfalls(), after.shortfalls(), context + ": shortfall records");
    }

    // ---- 1. an undo is never refused ---------------------------------------

    @Test
    void undoAndRefundOnAFullyReservedDealerAreNeverRefusedAndMoveNoDealerMoney() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("300")));
        Reservation a = open(store, "a", "100", "10");
        Reservation b = open(store, "b", "100", "20");
        Reservation c = open(store, "c", "100", "30");
        assertMoney("0", store.available(DEALER), "test setup: the dealer is fully reserved");
        assertNull(store.escrowAndReserve(reservation("d", "0.000001"), money("1")),
            "test setup: not even the smallest new net win fits");

        ReservationAdjustment partial = store.reduceReservation(DEALER, b.id(), "undo-b-1", money("50"), money("10"));
        assertTrue(partial.success(), "a partial undo is never refused for funding");
        assertMoney("50", partial.reservation().amount(), "b now reserves the net win of what is still staked");
        assertMoney("300", store.liveBalance(DEALER), "the dealer's own money did not move");
        assertMoney("50", store.escrowedTotal(DEALER), "escrow dropped by exactly the returned 10");
        assertMoney("250", store.reservedTotal(DEALER), "b's reservation dropped to 50");
        assertInvariant(store);

        Settlement refunded = store.refund(DEALER, c.id(), money("30"));
        assertEquals(Settlement.Status.SETTLED, refunded.status(), "a full refund is never refused for funding");
        assertMoney("30", refunded.paid(), "the whole stake goes back");
        assertMoney("300", store.liveBalance(DEALER), "a refund moves none of the dealer's money");
        assertMoney("20", store.escrowedTotal(DEALER), "escrow dropped by exactly the refunded 30");
        assertMoney("150", store.reservedTotal(DEALER));
        assertInvariant(store);

        ReservationAdjustment undoAll = store.reduceReservation(DEALER, a.id(), "undo-a", Money.ZERO, money("10"));
        assertTrue(undoAll.success());
        assertNull(undoAll.reservation(), "nothing reserved and nothing escrowed: the bet closes");
        assertFalse(store.state(DEALER).hasReservation(a.id()));
        assertMoney("300", store.liveBalance(DEALER));
        assertMoney("10", store.escrowedTotal(DEALER), "only b's remaining 10 is still in escrow");
        assertMoney("50", store.reservedTotal(DEALER));
        assertInvariant(store);

        ReservationAdjustment replay = store.reduceReservation(DEALER, b.id(), "undo-b-1", money("50"), money("10"));
        assertTrue(replay.success(), "a replayed undo reports success");
        assertMoney("10", store.escrowedTotal(DEALER), "but hands nothing back a second time");

        DealerBudgetStore reloaded = store();
        assertMoney("300", reloaded.liveBalance(DEALER), "the books survive a restart");
        assertMoney("10", reloaded.escrowedTotal(DEALER));
        assertMoney("50", reloaded.reservedTotal(DEALER));
        assertInvariant(reloaded);
    }

    @Test
    void serviceReduceAndRefundOnAFullyReservedDealerAreNeverRefused() {
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        makeLimited(store, "100000", 1);
        assertTrue(store.deposit(DEALER, money("300")));

        Commitment a = service.reserve(DEALER, PLAYER, "Slots", "a", EMERALDS, Exposure.of(money("10"), money("110")));
        Commitment b = service.reserve(DEALER, PLAYER, "Slots", "b", EMERALDS, Exposure.of(money("20"), money("120")));
        Commitment c = service.reserve(DEALER, PLAYER, "Slots", "c", EMERALDS, Exposure.of(money("30"), money("130")));
        assertTrue(a.isAccepted() && b.isAccepted() && c.isAccepted(), "test setup: three bets of net 100 each");
        assertMoney("0", store.available(DEALER), "test setup: the dealer is fully reserved");
        assertMoney("60", store.escrowedTotal(DEALER));

        Commitment reduced = service.reduce(DEALER, b, Exposure.of(money("10"), money("60")), money("10"), "undo-b");
        assertTrue(reduced.isAccepted(), "a partial undo through the service is never refused");
        assertMoney("50", reduced.reservedAmount(), "the remaining exposure's net win (60 - 10)");
        assertMoney("300", store.liveBalance(DEALER));
        assertMoney("50", store.escrowedTotal(DEALER));
        assertInvariant(store);

        Settlement refunded = service.refund(DEALER, c, money("30"));
        assertEquals(Settlement.Status.SETTLED, refunded.status());
        assertMoney("300", store.liveBalance(DEALER), "a refund moves none of the dealer's money");
        assertMoney("20", store.escrowedTotal(DEALER));
        assertInvariant(store);

        Commitment closed = service.reduce(DEALER, a, Exposure.none(), money("10"), "undo-a");
        assertTrue(closed.isAccepted(), "undoing a whole bet is never refused");
        assertFalse(closed.requiresSettlement(), "the commitment closed");
        assertMoney("300", store.liveBalance(DEALER));
        assertMoney("10", store.escrowedTotal(DEALER), "only b's remaining stake is escrowed");
        assertMoney("50", store.reservedTotal(DEALER));
        assertInvariant(store);
    }

    // ---- 2. no credit for other stakes or hedges ----------------------------

    @Test
    void otherBetsStakesNeverCoverANewNetWin() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("100")));
        // Two large stakes -- say red and black, a perfect hedge -- that
        // together would "cover" anything. They are the players' money.
        open(store, "red", "50", "200");
        open(store, "black", "40", "300");
        assertMoney("500", store.escrowedTotal(DEALER));
        assertMoney("10", store.available(DEALER), "test setup: 100 - 90 of the dealer's own money is free");

        Snapshot before = snapshot(store);
        assertNull(store.escrowAndReserve(reservation("third", "20"), money("5")),
            "a net win of 20 does not fit in the dealer's own free 10, whatever is in escrow");
        assertUnchanged(before, store, "refused third bet");
        assertNull(store.escrowAndReserve(reservation("third", "10.000001"), money("5")),
            "not even by a millionth");
        assertUnchanged(before, store, "refused third bet");

        Reservation third = store.escrowAndReserve(reservation("third", "10"), money("5"));
        assertNotNull(third, "exactly the free 10 is admissible -- the refused attempts left no tombstone");
        assertMoney("0", store.available(DEALER));

        Snapshot full = snapshot(store);
        assertNull(store.adjustReservation(DEALER, third.id(), "grow-1", money("10.000001"), money("1000")),
            "a growth is not covered by the stake posted with it either");
        assertUnchanged(full, store, "refused growth");
        assertInvariant(store);
    }

    @Test
    void serviceRefusesANetWinThatOnlyOtherStakesCouldCover() {
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        makeLimited(store, "100000", 1);
        assertTrue(store.deposit(DEALER, money("100")));
        assertTrue(service.reserve(DEALER, PLAYER, "Roulette", "red", EMERALDS,
            Exposure.of(money("200"), money("250"))).isAccepted());
        assertTrue(service.reserve(DEALER, PLAYER, "Roulette", "black", EMERALDS,
            Exposure.of(money("300"), money("340"))).isAccepted());
        assertMoney("10", store.available(DEALER), "test setup");

        Snapshot before = snapshot(store);
        Commitment refused = service.reserve(DEALER, PLAYER, "Roulette", "green", EMERALDS,
            Exposure.of(money("5"), money("25")));
        assertFalse(refused.isAccepted());
        assertEquals(AdmissionDecision.INSUFFICIENT_FUNDS, refused.decision());
        assertUnchanged(before, store, "refused bet");
    }

    // ---- 3. settlement arithmetic --------------------------------------------

    /** A dealer holding 1000 with one bet of stake 100 reserving a net win of 300. */
    private DealerBudgetStore dealerWithOneBet() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        open(store, "bet", "300", "100");
        assertMoney("1000", store.liveBalance(DEALER), "test setup: the stake is not the dealer's");
        assertMoney("100", store.escrowedTotal(DEALER), "test setup");
        return store;
    }

    private static void assertClosedCleanly(DealerBudgetStore store) {
        assertFalse(store.state(DEALER).hasReservation(id("bet")), "the bet is closed");
        assertMoney("0", store.reservedTotal(DEALER), "its reservation is released");
        assertMoney("0", store.escrowedTotal(DEALER), "its escrow is released");
        assertInvariant(store);
    }

    @Test
    void aLossMovesTheEscrowedStakeIntoTheDealersBalance() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.release(DEALER, id("bet"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("0", settlement.paid(), "the player gets nothing");
        assertMoney("1100", store.liveBalance(DEALER), "the lost stake becomes the dealer's");
        assertTrue(store.shortfalls(DEALER).isEmpty());
        assertClosedCleanly(store);
    }

    @Test
    void aWinDebitsOnlyTheNetWinAndReturnsTheStakeFromEscrow() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.settle(DEALER, id("bet"), money("250"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("250", settlement.paid(), "the player's figure is the full gross payout");
        assertFalse(settlement.exposureViolation());
        assertFalse(settlement.insolvent());
        assertMoney("850", store.liveBalance(DEALER), "only the net 150 left the dealer");
        assertClosedCleanly(store);
    }

    @Test
    void aWinOfExactlyTheReservationIsFullyBacked() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.settle(DEALER, id("bet"), money("400"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("400", settlement.paid());
        assertFalse(settlement.exposureViolation(), "a net win of exactly R is within the reservation");
        assertFalse(settlement.insolvent());
        assertTrue(store.shortfalls(DEALER).isEmpty());
        assertMoney("700", store.liveBalance(DEALER), "exactly R = 300 left the dealer");
        assertClosedCleanly(store);
    }

    @Test
    void aPushMovesNothing() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.settle(DEALER, id("bet"), money("100"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("100", settlement.paid());
        assertMoney("1000", store.liveBalance(DEALER), "the stake went back, the dealer neither won nor lost");
        assertClosedCleanly(store);
    }

    @Test
    void aPartialReturnGivesTheDealerTheRestOfTheStake() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.settle(DEALER, id("bet"), money("50"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("50", settlement.paid(), "half the stake back to the player");
        assertMoney("1050", store.liveBalance(DEALER), "the other half becomes the dealer's");
        assertClosedCleanly(store);
    }

    @Test
    void aWinLargerThanTheReservationTakesTheExcessFromFreeMoneyWithoutAShortfall() {
        DealerBudgetStore store = dealerWithOneBet();
        Settlement settlement = store.settle(DEALER, id("bet"), money("500"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("500", settlement.paid(), "the player's awarded figure is never reduced");
        assertTrue(settlement.exposureViolation(), "a net win of 400 exceeds the reserved 300");
        assertFalse(settlement.insolvent(), "the 100 beyond R came from the dealer's free 700");
        assertMoney("600", store.liveBalance(DEALER), "the dealer pays the whole net win of 400: exact books");
        assertTrue(store.shortfalls(DEALER).isEmpty(), "free money covered it, so nothing is recorded");
        assertClosedCleanly(store);
        assertMoney("600", store().liveBalance(DEALER), "durable");
    }

    @Test
    void aWinBeyondTheReservationAndAllFreeMoneyRecordsOnlyTheUncoveredPartAsAShortfall() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        open(store, "bet", "300", "100");
        open(store, "other", "500", "50");
        // Free for "bet": 1000 - 500 (the other bet's reservation) = 500, of which 300 is its own R.
        Settlement settlement = store.settle(DEALER, id("bet"), money("800"));

        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertMoney("800", settlement.paid());
        assertTrue(settlement.insolvent(), "a net win of 700 exceeds the 500 not promised to anyone else");
        assertMoney("500", store.liveBalance(DEALER), "debited 500: R plus all free money, never the other bet's backing");
        assertMoney("500", store.reservedTotal(DEALER), "the other bet is still fully backed");
        List<DealerBudgetState.Shortfall> shortfalls = store.shortfalls(DEALER);
        assertEquals(1, shortfalls.size());
        assertEquals(id("bet"), shortfalls.get(0).reservationId());
        assertMoney("200", shortfalls.get(0).amount(), "only the part free money could not cover");

        DealerBudgetStore reloaded = store();
        assertEquals(1, reloaded.shortfalls(DEALER).size(), "the shortfall is durable");
        assertMoney("500", reloaded.liveBalance(DEALER));
    }

    @Test
    void aReplayedSettlementIsAlreadySettledAndMovesNothing() {
        DealerBudgetStore store = dealerWithOneBet();
        assertEquals(Settlement.Status.SETTLED, store.settle(DEALER, id("bet"), money("250")).status());
        assertMoney("850", store.liveBalance(DEALER), "test setup");

        for (BigDecimal payout : List.of(money("250"), money("0"), money("400"))) {
            Settlement replay = store.settle(DEALER, id("bet"), payout);
            assertEquals(Settlement.Status.ALREADY_SETTLED, replay.status());
            assertMoney("0", replay.paid(), "a replay pays nothing");
        }
        assertEquals(Settlement.Status.ALREADY_SETTLED, store.refund(DEALER, id("bet"), money("100")).status());
        assertEquals(Settlement.Status.ALREADY_SETTLED, store.release(DEALER, id("bet")).status());
        assertMoney("850", store.liveBalance(DEALER), "no replay moved money");
        assertNull(store.escrowAndReserve(reservation("bet", "300"), money("100")),
            "a settled commitment can never be reopened");
        assertClosedCleanly(store);
    }

    // ---- 4. a multi-step portfolio -------------------------------------------

    @Test
    void aMultiStepPortfolioSettlesToFundingPlusStakesMinusPayout() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        Reservation portfolio = open(store, "portfolio", "50", "10");

        assertNotNull(store.adjustReservation(DEALER, portfolio.id(), "bet-2", money("150"), money("20")));
        assertMoney("30", store.escrowedTotal(DEALER), "second stake escrowed");
        assertMoney("150", store.reservedTotal(DEALER));

        assertNotNull(store.adjustReservation(DEALER, portfolio.id(), "bet-3", money("300"), money("30")));
        assertMoney("60", store.escrowedTotal(DEALER), "third stake escrowed");
        assertMoney("300", store.reservedTotal(DEALER));
        assertNotNull(store.adjustReservation(DEALER, portfolio.id(), "bet-3", money("300"), money("30")));
        assertMoney("60", store.escrowedTotal(DEALER), "a replayed increase escrows nothing twice");

        ReservationAdjustment undo = store.reduceReservation(DEALER, portfolio.id(), "undo-1", money("200"), money("15"));
        assertTrue(undo.success());
        assertMoney("45", store.escrowedTotal(DEALER), "15 handed back");
        assertMoney("200", store.reservedTotal(DEALER));
        assertMoney("1000", store.liveBalance(DEALER), "nothing has touched the dealer's own money yet");

        Settlement settlement = store.settle(DEALER, portfolio.id(), money("145.5"));
        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertFalse(settlement.insolvent());
        // funding 1000 + stakes still in play 45 - gross payout 145.5
        assertMoney("899.5", store.liveBalance(DEALER), "final balance = funding + stakes - payout");
        assertMoney("0", store.escrowedTotal(DEALER));
        assertMoney("0", store.reservedTotal(DEALER));
        assertInvariant(store);
    }

    // ---- 5. migration from version 1/2 ---------------------------------------

    @Test
    void aVersion2ReservationLoadsAsLegacyAndSettlesUnderTheOldRule() throws Exception {
        writeBudgetFile("""
            version: 2
            dealers:
              vault:
                live-balance: "1000.000000"
                refill-boundary: 0
                baseline-initialized: 1700000000
                reservations:
                - id: "legacy-1"
                  player: "00000000-0000-0000-0000-000000000001"
                  game: "Slots"
                  amount: "600.000000"
                  credited-stake: "100.000000"
                  created: 1700000000
                  currency-mode: STANDARD
                  currency-material: EMERALD
                  currency-name: "Casino Token"
                settled: []
                shortfalls: []
            """);

        DealerBudgetStore store = store();
        assertTrue(store.isLegacy(DEALER, "legacy-1"), "a version 2 reservation keeps its old meaning");
        assertMoney("0", store.escrowedTotal(DEALER), "a legacy reservation holds nothing in escrow");
        assertMoney("600", store.reservedTotal(DEALER), "its amount is still the gross ceiling");
        assertMoney("1000", store.liveBalance(DEALER), "its stake is already inside the balance");
        assertInvariant(store);

        // A new bet on the same dealer at the same time is an escrow bet.
        Reservation fresh = open(store, "new-1", "200", "50");
        assertFalse(store.isLegacy(DEALER, fresh.id()));
        assertMoney("50", store.escrowedTotal(DEALER));
        assertMoney("800", store.reservedTotal(DEALER));
        assertMoney("1000", store.liveBalance(DEALER));
        assertNull(store.escrowAndReserve(reservation("new-2", "200.000001"), money("1")),
            "the legacy promise still counts against the dealer's free money");

        YamlConfiguration saved = savedFile();
        assertEquals(3, saved.getInt("version"), "the first write upgrades the file to version 3");
        Map<?, ?> legacyRow = savedRow("legacy-1");
        assertEquals(Boolean.TRUE, legacyRow.get("legacy"), "the legacy row is marked as such");
        assertEquals("100.000000", String.valueOf(legacyRow.get("credited-stake")));
        assertFalse(legacyRow.containsKey("escrowed-stake"), "a legacy row has no escrow");
        Map<?, ?> escrowRow = savedRow(fresh.id());
        assertEquals("50.000000", String.valueOf(escrowRow.get("escrowed-stake")));
        assertFalse(escrowRow.containsKey("legacy"));

        DealerBudgetStore reloaded = store();
        assertTrue(reloaded.isLegacy(DEALER, "legacy-1"), "the marker survives a version 3 reload");
        assertMoney("100", reloaded.state(DEALER).creditedStake("legacy-1"), "and so does its credited stake");
        assertFalse(reloaded.isLegacy(DEALER, fresh.id()));
        assertMoney("50", reloaded.escrowedTotal(DEALER));

        Settlement legacySettled = reloaded.settle(DEALER, "legacy-1", money("600"));
        assertEquals(Settlement.Status.SETTLED, legacySettled.status());
        assertFalse(legacySettled.exposureViolation());
        assertFalse(legacySettled.insolvent());
        assertMoney("400", reloaded.liveBalance(DEALER), "old rule: the whole gross payout is debited");
        assertMoney("50", reloaded.escrowedTotal(DEALER), "the escrow bet is untouched");
        assertMoney("200", reloaded.reservedTotal(DEALER));
        assertInvariant(reloaded);

        Settlement escrowSettled = reloaded.settle(DEALER, fresh.id(), money("250"));
        assertEquals(Settlement.Status.SETTLED, escrowSettled.status());
        assertMoney("200", reloaded.liveBalance(DEALER), "new rule: only the net 200 is debited");
        assertMoney("0", reloaded.escrowedTotal(DEALER));
        assertMoney("0", reloaded.reservedTotal(DEALER));
        assertInvariant(reloaded);
    }

    @Test
    void aLegacyReduceTakesTheStakeBackOutOfTheLiveBalance() throws Exception {
        writeBudgetFile(budgetYaml("version: 2", "1000.000000",
            row("legacy-1", "600.000000", "credited-stake: \"100.000000\"")));
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        Commitment legacy = Commitment.accepted(store.state(DEALER).reservation("legacy-1"));

        Commitment reduced = service.reduce(DEALER, legacy, Exposure.of(money("60"), money("300")), money("40"), "undo-1");
        assertTrue(reduced.isAccepted());
        assertMoney("300", reduced.reservedAmount(), "a legacy reservation still measures its exposure gross");
        assertMoney("960", store.liveBalance(DEALER), "the returned stake leaves the live balance");
        assertMoney("60", store.state(DEALER).creditedStake("legacy-1"));
        assertMoney("0", store.escrowedTotal(DEALER), "no escrow is involved");
        assertTrue(store.isLegacy(DEALER, "legacy-1"));
        assertInvariant(store);

        Snapshot before = snapshot(store);
        assertFalse(store.reduceReservation(DEALER, "legacy-1", "undo-2", money("100"), money("60.000001")).success(),
            "a legacy reduce can never hand back more than was credited");
        assertUnchanged(before, store, "refused legacy reduce");

        ReservationAdjustment closed = store.reduceReservation(DEALER, "legacy-1", "undo-3", Money.ZERO, money("60"));
        assertTrue(closed.success());
        assertNull(closed.reservation(), "the legacy reservation closes");
        assertMoney("900", store.liveBalance(DEALER), "all 100 of credited stake has gone back out");
        assertMoney("0", store.reservedTotal(DEALER));
        assertInvariant(store);
    }

    @Test
    void aPreEscrowFileWithNoOpenReservationsLoadsUnchangedAndIsRewrittenAsVersion3() throws Exception {
        for (String versionLine : new String[] {null, "version: 1", "version: 2"}) {
            Files.deleteIfExists(budgetFile());
            writeBudgetFile(budgetYaml(versionLine, "1234.500000"));

            DealerBudgetStore store = store();
            assertMoney("1234.5", store.liveBalance(DEALER), versionLine + ": the balance loads unchanged");
            assertMoney("0", store.reservedTotal(DEALER), versionLine);
            assertMoney("0", store.escrowedTotal(DEALER), versionLine);

            assertTrue(store.deposit("another-dealer", money("1")), versionLine + ": any write");
            assertEquals(3, savedFile().getInt("version"), versionLine + ": the next write is version 3");

            DealerBudgetStore reloaded = store();
            assertMoney("1234.5", reloaded.liveBalance(DEALER), versionLine + ": the balance survives the upgrade");
            assertTrue(reloaded.state(DEALER).isBaselineInitialized(), versionLine + ": and so does the seed marker");
            assertMoney("0", reloaded.reservedTotal(DEALER), versionLine);
        }
    }

    @Test
    void aVersion3EscrowRowWithoutEscrowedStakeLoadsWithZeroEscrow() throws Exception {
        writeBudgetFile(budgetYaml("version: 3", "1000.000000", row("escrow-1", "200.000000")));

        DealerBudgetStore store = store();
        assertTrue(store.state(DEALER).hasReservation("escrow-1"), "the promise is still honored");
        assertFalse(store.isLegacy(DEALER, "escrow-1"), "a version 3 row is an escrow row");
        assertMoney("0", store.escrowedTotal(DEALER), "its unreadable escrow is treated as 0");
        assertMoney("200", store.reservedTotal(DEALER));

        Settlement settlement = store.settle(DEALER, "escrow-1", money("150"));
        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertFalse(settlement.insolvent());
        assertMoney("850", store.liveBalance(DEALER), "with no escrow the whole payout is net");
        assertInvariant(store);
    }

    @Test
    void aMixedFileStillReconcilesOnLoadByRaisingTheBalance() throws Exception {
        writeBudgetFile(budgetYaml("version: 3", "500.000000",
            row("legacy-1", "600.000000", "legacy: true", "credited-stake: \"100.000000\""),
            row("escrow-1", "300.000000", "escrowed-stake: \"50.000000\"")));

        DealerBudgetStore store = store();
        assertTrue(store.isLegacy(DEALER, "legacy-1"));
        assertFalse(store.isLegacy(DEALER, "escrow-1"));
        assertMoney("900", store.reservedTotal(DEALER), "both promises are honored");
        assertMoney("900", store.liveBalance(DEALER), "the balance is raised to cover them");
        assertMoney("50", store.escrowedTotal(DEALER), "the escrow is not used as cover");
        assertInvariant(store);
    }

    @Test
    void startupClosesALegacyRowTheOldWayAndAnEscrowRowTheNewWay() throws Exception {
        writeBudgetFile(budgetYaml("version: 3", "1000.000000",
            row("legacy-1", "600.000000", "legacy: true", "credited-stake: \"100.000000\""),
            row("escrow-1", "200.000000", "escrowed-stake: \"50.000000\"")));

        DealerBudgetStore store = store();
        List<String> closed = store.closeReservationsFromEarlierRuns();

        assertEquals(2, closed.size());
        assertMoney("1050", store.liveBalance(DEALER),
            "legacy: its stake already sits in the balance and nothing is debited;"
                + " escrow: its 50 moves into the balance");
        assertMoney("0", store.reservedTotal(DEALER));
        assertMoney("0", store.escrowedTotal(DEALER));
        assertTrue(store.shortfalls(DEALER).isEmpty());
        assertTrue(store.closeReservationsFromEarlierRuns().isEmpty(), "nothing is left to close");

        DealerBudgetStore reloaded = store();
        assertTrue(reloaded.state(DEALER).reservations().isEmpty());
        assertMoney("1050", reloaded.liveBalance(DEALER));
        assertInvariant(reloaded);
    }

    // ---- 6. restarts and failed writes ----------------------------------------

    @Test
    void anEscrowSettlementIntentSurvivesARestartAndCompletesWithEscrowArithmeticOnce() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        Reservation bet = open(store, "spin-1", "500", "100");
        // The durable midpoint between settle's intent write and its money write.
        store.state(DEALER).recordSettlementIntent(bet.id(), money("600"));
        assertTrue(store.deposit(DEALER, money("1")), "test setup: force the intent to disk");

        DealerBudgetStore reloaded = store();
        assertMoney("100", reloaded.escrowedTotal(DEALER), "the escrow survives the restart");
        assertMoney("600", reloaded.settlementIntents(DEALER).get(bet.id()), "so does the intent");
        assertFalse(reloaded.isLegacy(DEALER, bet.id()));

        Settlement settlement = reloaded.settle(DEALER, bet.id(), money("600"));
        assertEquals(Settlement.Status.SETTLED, settlement.status());
        assertFalse(settlement.insolvent());
        assertMoney("501", reloaded.liveBalance(DEALER), "1001 - net 500: the stake came from escrow");
        assertMoney("0", reloaded.escrowedTotal(DEALER));
        assertTrue(reloaded.settlementIntents(DEALER).isEmpty());
        assertEquals(Settlement.Status.ALREADY_SETTLED, reloaded.settle(DEALER, bet.id(), money("600")).status());
        assertMoney("501", reloaded.liveBalance(DEALER), "exactly once");
        assertInvariant(reloaded);
    }

    @Test
    void startupCompletesEscrowIntentsAndReleasesTheRest() {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        Reservation partial = open(store, "partial", "500", "100");
        Reservation win = open(store, "win", "90", "10");
        open(store, "abandoned", "70", "30");
        store.state(DEALER).recordSettlementIntent(partial.id(), money("40"));
        store.state(DEALER).recordSettlementIntent(win.id(), money("100"));
        assertTrue(store.deposit(DEALER, money("1")), "test setup: force the intents to disk");

        DealerBudgetStore reloaded = store();
        assertMoney("140", reloaded.escrowedTotal(DEALER), "test setup: every escrow survived");
        List<String> closed = reloaded.closeReservationsFromEarlierRuns();

        assertEquals(3, closed.size());
        // 1001 + (100 - 40) kept on the partial - 90 net paid on the win + 30 abandoned stake
        assertMoney("1001", reloaded.liveBalance(DEALER), "each closed with escrow arithmetic");
        assertMoney("0", reloaded.escrowedTotal(DEALER));
        assertMoney("0", reloaded.reservedTotal(DEALER));
        assertTrue(reloaded.settlementIntents(DEALER).isEmpty());
        assertTrue(reloaded.shortfalls(DEALER).isEmpty());
        assertTrue(reloaded.closeReservationsFromEarlierRuns().isEmpty(), "exactly once");
        assertMoney("1001", store().liveBalance(DEALER));
    }

    @Test
    void aFailedWriteLeavesEscrowReservationsAndBalanceExactlyAsBefore() throws Exception {
        DealerBudgetStore store = store();
        assertTrue(store.deposit(DEALER, money("1000")));
        Reservation a = open(store, "a", "300", "100");
        Reservation b = open(store, "b", "200", "50");
        store.state(DEALER).recordSettlementIntent(b.id(), money("120"));
        assertTrue(store.deposit(DEALER, money("1")), "test setup: force b's intent to disk");

        blockBudgetFile();
        Snapshot before = snapshot(store);

        assertNull(store.escrowAndReserve(reservation("c", "10"), money("5")), "a new bet cannot be saved");
        assertUnchanged(before, store, "failed escrowAndReserve");
        assertFalse(store.state(DEALER).hasReservation(id("c")));

        assertNull(store.adjustReservation(DEALER, a.id(), "grow-a", money("350"), money("20")));
        assertUnchanged(before, store, "failed adjustReservation");

        assertFalse(store.reduceReservation(DEALER, a.id(), "undo-a", money("100"), money("40")).success());
        assertUnchanged(before, store, "failed reduceReservation");

        assertEquals(Settlement.Status.FAILED, store.settle(DEALER, a.id(), Money.ZERO).status(),
            "the intent write fails");
        assertUnchanged(before, store, "failed settle (first write)");

        assertEquals(Settlement.Status.FAILED, store.settle(DEALER, b.id(), money("120")).status(),
            "the money write fails");
        assertUnchanged(before, store, "failed settle (second write)");

        assertEquals(Settlement.Status.FAILED, store.refund(DEALER, a.id(), money("100")).status());
        assertUnchanged(before, store, "failed refund");

        assertFalse(store.deposit(DEALER, money("5")));
        assertUnchanged(before, store, "failed deposit");
        assertInvariant(store);

        unblockBudgetFile();
        assertTrue(store.reduceReservation(DEALER, a.id(), "undo-a", money("100"), money("40")).success(),
            "the same undo goes through once the file can be written");
        assertMoney("110", store.escrowedTotal(DEALER), "60 + 50 still escrowed");
        assertEquals(Settlement.Status.SETTLED, store.settle(DEALER, b.id(), money("120")).status());
        assertMoney("931", store.liveBalance(DEALER), "1001 - b's net 70, exactly once");
        assertEquals(Settlement.Status.SETTLED, store.release(DEALER, a.id()).status());
        assertMoney("991", store.liveBalance(DEALER), "a's remaining 60 stake becomes the dealer's");
        assertMoney("0", store.escrowedTotal(DEALER));
        assertMoney("0", store.reservedTotal(DEALER));

        DealerBudgetStore reloaded = store();
        assertMoney("991", reloaded.liveBalance(DEALER));
        assertTrue(reloaded.state(DEALER).reservations().isEmpty());
        assertInvariant(reloaded);
    }

    // ---- 7. randomized invariant -------------------------------------------------

    /** One open bet in the in-test model, in cents. */
    private static final class ModelBet {
        final String key;
        long stake;
        long net;

        ModelBet(String key, long stake, long net) {
            this.key = key;
            this.stake = stake;
            this.net = net;
        }
    }

    @Test
    void randomEscrowWorkloadsKeepTheBooksExact() throws Exception {
        for (long seed = 1; seed <= 20; seed++) {
            Files.deleteIfExists(budgetFile());
            runRandomWorkload(seed, 400);
        }
    }

    private void runRandomWorkload(long seed, int operations) {
        Random random = new Random(seed);
        DealerBudgetStore store = store();
        long funding = 500_000L; // 5000.00
        assertTrue(store.deposit(DEALER, cents(funding)));

        long live = funding;
        long deposits = 0L;
        long keptFromStakes = 0L;
        long netWinsPaid = 0L;
        long shortfallTotal = 0L;
        Map<String, ModelBet> open = new LinkedHashMap<>();
        int nextBet = 0;
        int nextOperation = 0;

        for (int step = 0; step < operations; step++) {
            String context = "seed " + seed + " step " + step;
            List<ModelBet> bets = new ArrayList<>(open.values());
            ModelBet bet = bets.isEmpty() ? null : bets.get(random.nextInt(bets.size()));
            long reserved = open.values().stream().mapToLong(m -> m.net).sum();
            int roll = random.nextInt(100);

            if (bet == null || roll < 25) {
                long stake = random.nextInt(20_001);
                long net = random.nextInt(50_001);
                String key = "bet-" + nextBet++;
                Snapshot before = snapshot(store);
                Reservation result = store.escrowAndReserve(reservation(key, cents(net)), cents(stake));
                if (live - reserved >= net) {
                    assertNotNull(result, context + ": reserve of net " + net + " fits " + (live - reserved));
                    open.put(id(key), new ModelBet(key, stake, net));
                } else {
                    assertNull(result, context + ": reserve of net " + net + " exceeds " + (live - reserved));
                    assertUnchanged(before, store, context + ": refused reserve");
                }
            } else if (roll < 40) {
                long extraStake = random.nextInt(10_001);
                long newNet = bet.net + random.nextInt(30_001);
                Snapshot before = snapshot(store);
                Reservation result = store.adjustReservation(
                    DEALER, id(bet.key), "op-" + nextOperation++, cents(newNet), cents(extraStake));
                if (live - (reserved - bet.net) >= newNet) {
                    assertNotNull(result, context + ": increase to " + newNet + " fits");
                    assertMoney(cents(newNet), result.amount(), context + ": increased amount");
                    bet.stake += extraStake;
                    bet.net = newNet;
                } else {
                    assertNull(result, context + ": increase to " + newNet + " does not fit");
                    assertUnchanged(before, store, context + ": refused increase");
                }
            } else if (roll < 55) {
                long removed = random.nextLong(bet.stake + 1);
                long newNet = random.nextLong(bet.net + 1);
                ReservationAdjustment result = store.reduceReservation(
                    DEALER, id(bet.key), "op-" + nextOperation++, cents(newNet), cents(removed));
                assertTrue(result.success(), context + ": a reduce is never refused");
                bet.stake -= removed;
                bet.net = newNet;
                if (bet.stake == 0 && bet.net == 0) {
                    assertNull(result.reservation(), context + ": nothing left, so it closes");
                    open.remove(id(bet.key));
                } else {
                    assertNotNull(result.reservation(), context + ": something left, so it stays open");
                }
            } else if (roll < 80) {
                long payout;
                int kind = random.nextInt(6);
                boolean beyondReservation = false;
                if (kind == 0) {
                    payout = 0L;
                } else if (kind == 1) {
                    payout = bet.stake;
                } else if (kind == 2 || (kind == 3 && bet.net == 0)) {
                    payout = random.nextLong(bet.stake + 1);
                } else if (kind == 3) {
                    payout = bet.stake + 1 + random.nextLong(bet.net);
                } else {
                    // A win beyond the bet's own reservation (an under-priced
                    // exposure): the excess comes from the dealer's free
                    // money, and only what that cannot cover is a shortfall.
                    beyondReservation = true;
                    payout = bet.stake + bet.net + 1 + random.nextLong(kind == 4 ? 1_000 : 600_000);
                }
                long freeForThis = live - (reserved - bet.net);
                Settlement result = store.settle(DEALER, id(bet.key), cents(payout));
                assertEquals(Settlement.Status.SETTLED, result.status(), context);
                assertMoney(cents(payout), result.paid(), context + ": paid");
                assertEquals(beyondReservation, result.exposureViolation(), context + ": exposure violation");
                if (payout <= bet.stake) {
                    assertFalse(result.insolvent(), context);
                    keptFromStakes += bet.stake - payout;
                    live += bet.stake - payout;
                } else {
                    long netWin = payout - bet.stake;
                    long debit = Math.min(netWin, freeForThis);
                    assertEquals(debit < netWin, result.insolvent(),
                        context + ": insolvent only when free money cannot cover the net win");
                    netWinsPaid += debit;
                    live -= debit;
                    shortfallTotal += netWin - debit;
                }
                open.remove(id(bet.key));
                if (random.nextBoolean()) {
                    BigDecimal liveBefore = store.liveBalance(DEALER);
                    assertEquals(Settlement.Status.ALREADY_SETTLED,
                        store.settle(DEALER, id(bet.key), cents(payout)).status(), context + ": replay");
                    assertMoney(liveBefore, store.liveBalance(DEALER), context + ": a replay moves nothing");
                }
            } else if (roll < 88) {
                Settlement result = store.refund(DEALER, id(bet.key), cents(bet.stake));
                assertEquals(Settlement.Status.SETTLED, result.status(), context + ": a refund is never refused");
                open.remove(id(bet.key));
            } else if (roll < 92) {
                Snapshot before = snapshot(store);
                long tooMuch = bet.stake + 1 + random.nextInt(1_000);
                ReservationAdjustment result = store.reduceReservation(
                    DEALER, id(bet.key), "op-" + nextOperation++, cents(bet.net), cents(tooMuch));
                assertFalse(result.success(), context + ": cannot hand back more than is escrowed");
                assertUnchanged(before, store, context + ": refused over-reduce");
            } else if (roll < 96) {
                long amount = 1 + random.nextInt(100_000);
                assertTrue(store.deposit(DEALER, cents(amount)), context + ": deposit");
                deposits += amount;
                live += amount;
            } else {
                store = store();
            }

            assertModel(store, open, live, shortfallTotal, context);
            assertEquals(funding + deposits + keptFromStakes - netWinsPaid, live,
                context + ": the model's own books balance");
        }
        assertMoney(cents(funding + deposits + keptFromStakes - netWinsPaid), store().liveBalance(DEALER),
            "seed " + seed + ": the final balance survives a reload");
    }

    private static void assertModel(
        DealerBudgetStore store, Map<String, ModelBet> open, long live, long shortfallTotal, String context) {
        long stakes = open.values().stream().mapToLong(m -> m.stake).sum();
        long nets = open.values().stream().mapToLong(m -> m.net).sum();
        BigDecimal liveBalance = store.liveBalance(DEALER);
        BigDecimal reservedTotal = store.reservedTotal(DEALER);

        assertTrue(reservedTotal.compareTo(liveBalance) <= 0, context + ": reserved <= live");
        assertFalse(Money.isNegative(liveBalance), context + ": live >= 0");
        assertMoney(cents(live), liveBalance, context + ": live balance");
        assertMoney(cents(stakes), store.escrowedTotal(DEALER), context + ": escrow = open stakes");
        assertMoney(cents(nets), reservedTotal, context + ": reserved = open nets");
        DealerBudgetState state = store.state(DEALER);
        assertEquals(open.size(), state.reservations().size(), context + ": open bet count");
        for (Map.Entry<String, ModelBet> entry : open.entrySet()) {
            Reservation reservation = state.reservation(entry.getKey());
            assertNotNull(reservation, context + ": " + entry.getKey() + " is open");
            assertMoney(cents(entry.getValue().net), reservation.amount(), context + ": net of " + entry.getKey());
            assertMoney(cents(entry.getValue().stake), state.escrowedStake(entry.getKey()),
                context + ": escrow of " + entry.getKey());
        }
        BigDecimal recorded = Money.ZERO;
        for (DealerBudgetState.Shortfall shortfall : state.shortfalls()) {
            recorded = Money.add(recorded, shortfall.amount());
        }
        assertMoney(cents(shortfallTotal), recorded,
            context + ": shortfalls record exactly what free money could not cover");
    }

    // ---- 8. the service reserves the net win -------------------------------------

    @Test
    void theServiceReservesTheNetWinAndEscrowsTheStake() {
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        makeLimited(store, "100000", 1);
        assertTrue(store.deposit(DEALER, money("10000")));

        Commitment commitment = service.reserve(DEALER, PLAYER, "Slots", "spin-1", EMERALDS,
            Exposure.of(money("12.5"), money("40.25")));

        assertTrue(commitment.isAccepted());
        assertMoney("27.75", commitment.reservedAmount(), "gross 40.25 - stake 12.5");
        assertMoney("27.75", store.reservedTotal(DEALER));
        assertMoney("12.5", store.escrowedTotal(DEALER));
        assertMoney("10000", store.liveBalance(DEALER), "the stake is not credited to the dealer");
    }

    @Test
    void minesAndProgressiveExposuresReserveExactlyTheirNetWin() {
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        makeLimited(store, "100000", 1);
        assertTrue(store.deposit(DEALER, money("10000")));

        Exposure firstTile = MinesLiability.exposureAfterNextSafePick(10.0, 25, 3, 0);
        Commitment mines = service.reserve(DEALER, PLAYER, "Mines", "board-1", EMERALDS, firstTile);
        assertTrue(mines.isAccepted());
        assertMoney(Money.subtract(firstTile.maxGrossPayout(), firstTile.stake()), mines.reservedAmount(),
            "Mines, first tile");

        Exposure secondTile = MinesLiability.exposureAfterNextSafePick(10.0, 25, 3, 1);
        Commitment grown = service.increase(DEALER, mines, secondTile, Money.ZERO);
        assertTrue(grown.isAccepted());
        assertMoney(Money.subtract(secondTile.maxGrossPayout(), secondTile.stake()), grown.reservedAmount(),
            "Mines, second tile: the reservation is replaced by the new net win");
        assertMoney("10", store.escrowedTotal(DEALER), "a Mines pick posts no new stake");

        Exposure floor = ProgressiveLiability.dragonExposureAfterNextFloor(10.0, 2, 3, 0);
        Commitment dragon = service.reserve(DEALER, PLAYER, "Dragon", "descent-1", EMERALDS, floor);
        assertTrue(dragon.isAccepted());
        assertMoney(Money.subtract(floor.maxGrossPayout(), floor.stake()), dragon.reservedAmount(),
            "Dragon Descent, next floor");

        Exposure round = ProgressiveLiability.chainExposureAfterNextRound(10.0, 20L, 1.98);
        Commitment chain = service.reserve(DEALER, PLAYER, "CoinFlip", "chain-1", EMERALDS, round);
        assertTrue(chain.isAccepted());
        assertMoney("30", chain.reservedAmount(), "a 20 pot compounded by 1.98 is 40 gross on a 10 stake");
        assertMoney(Money.subtract(round.maxGrossPayout(), round.stake()), chain.reservedAmount(), "chain, next round");

        assertMoney(Money.add(Money.add(grown.reservedAmount(), dragon.reservedAmount()), chain.reservedAmount()),
            store.reservedTotal(DEALER), "the dealer's reserved total is the sum of the net wins");
        assertMoney("30", store.escrowedTotal(DEALER), "three stakes of 10 in escrow");
        assertMoney("10000", store.liveBalance(DEALER));
        assertInvariant(store);
    }

    @Test
    void increasingALegacyReservationIsRefusedAndChangesNothing() throws Exception {
        writeBudgetFile(budgetYaml("version: 2", "1000.000000",
            row("legacy-1", "600.000000", "credited-stake: \"100.000000\"")));
        config.set("dealers." + DEALER + ".budget.mode", "LIMITED");
        config.set("dealers." + DEALER + ".budget.underwriting-baseline", "100000");
        config.set("dealers." + DEALER + ".budget.guaranteed-worst-case-rounds", "1");
        DealerBudgetStore store = store();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        Commitment legacy = Commitment.accepted(store.state(DEALER).reservation("legacy-1"));
        Snapshot before = snapshot(store);

        Commitment increased = service.increase(DEALER, legacy, Exposure.of(money("110"), money("700")), money("10"));
        assertFalse(increased.isAccepted());
        assertEquals(AdmissionDecision.CONFIGURATION_INVALID, increased.decision());
        assertUnchanged(before, store, "refused legacy increase");

        Commitment withOperation = service.increase(
            DEALER, legacy, Exposure.of(money("110"), money("700")), money("10"), "op-1");
        assertEquals(AdmissionDecision.CONFIGURATION_INVALID, withOperation.decision());
        assertUnchanged(before, store, "refused legacy increase with an operation id");
        assertTrue(store.isLegacy(DEALER, "legacy-1"));
    }

    // ---- 9. forgetting a dealer ----------------------------------------------------

    @Test
    void aLedgerWhoseOnlyReservationReservesZeroButHoldsEscrowIsNeverForgotten() {
        DealerBudgetStore store = store();
        Reservation zero = store.escrowAndReserve(reservation("push-only", "0"), money("25"));
        assertNotNull(zero, "a bet that can cost the dealer nothing fits even an unfunded dealer");
        assertMoney("0", store.reservedTotal(DEALER));
        assertMoney("25", store.escrowedTotal(DEALER));

        assertFalse(store.forgetDealer(DEALER), "the escrowed 25 is a player's money and must not vanish");
        DealerBudgetStore reloaded = store();
        assertTrue(reloaded.state(DEALER).hasReservation(zero.id()));
        assertMoney("25", reloaded.escrowedTotal(DEALER));

        // A bet lowered to a zero net win but with stake still in escrow stays open too.
        assertTrue(reloaded.deposit(DEALER, money("100")));
        Reservation lowered = open(reloaded, "lowered", "100", "20");
        ReservationAdjustment result = reloaded.reduceReservation(DEALER, lowered.id(), "undo-1", Money.ZERO, money("10"));
        assertTrue(result.success());
        assertNotNull(result.reservation(), "amount 0 with 10 still escrowed stays open");
        assertMoney("0", result.reservation().amount());
        assertEquals(Settlement.Status.SETTLED, reloaded.refund(DEALER, zero.id(), money("25")).status());

        assertFalse(reloaded.forgetDealer(DEALER), "the lowered bet still holds 10 of escrow");
        assertMoney("10", store().escrowedTotal(DEALER));

        assertEquals(Settlement.Status.SETTLED, reloaded.refund(DEALER, lowered.id(), money("10")).status());
        assertTrue(reloaded.forgetDealer(DEALER), "nothing open: the ledger can go");
    }
}
