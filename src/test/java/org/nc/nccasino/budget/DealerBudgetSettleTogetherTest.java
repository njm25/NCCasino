package org.nc.nccasino.budget;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.payout.BankedCurrency;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

/**
 * 10c review item 3: a Blackjack hand and its Double Down settle in one store
 * transaction ({@link DealerBudgetStore#settleTogether}), so a crash can never
 * leave one with a recorded result and the other without.
 */
class DealerBudgetSettleTogetherTest {

    private static final String DEALER = "bj";
    private static final UUID PLAYER = UUID.nameUUIDFromBytes("together-player".getBytes(StandardCharsets.UTF_8));
    private static final BankedCurrency VAULT = new BankedCurrency(CurrencyMode.VAULT, null, "Dollars");

    @TempDir
    Path tempDir;

    private Nccasino plugin;
    private final AtomicInteger saves = new AtomicInteger();
    /** Saves are refused from this save number on (1-based); 0 = never. */
    private final AtomicInteger failFromSave = new AtomicInteger();

    @BeforeEach
    void setUp() {
        plugin = mock(Nccasino.class);
        YamlConfiguration config = new YamlConfiguration();
        config.set("dealers." + DEALER + ".budget.mode", "LIMITED");
        config.set("dealers." + DEALER + ".budget.underwriting-baseline", "100000");
        config.set("dealers." + DEALER + ".budget.guaranteed-worst-case-rounds", "1");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("DealerBudgetSettleTogetherTest"));
        when(plugin.getConfig()).thenReturn(config);
    }

    private static String id(String key) {
        return Reservation.forCommitment(DEALER, PLAYER, key);
    }

    private static BigDecimal money(String value) {
        return Money.of(new BigDecimal(value));
    }

    /** A store whose saves are counted and can be made to fail, like a crash or a full disk. */
    private DealerBudgetStore countingStore() throws Exception {
        DealerBudgetStore store = new DealerBudgetStore(plugin);
        Method storeFile = DealerBudgetStore.class.getDeclaredMethod("storeFile");
        storeFile.setAccessible(true);
        StoreFile counting = spy((StoreFile) storeFile.invoke(store));
        doAnswer(call -> {
            int n = saves.incrementAndGet();
            if (failFromSave.get() > 0 && n >= failFromSave.get()) {
                throw new java.io.IOException("injected: the server died before this write");
            }
            return call.callRealMethod();
        }).when(counting).save(org.mockito.ArgumentMatchers.any());
        Field field = DealerBudgetStore.class.getDeclaredField("storeFile");
        field.setAccessible(true);
        field.set(store, counting);
        return store;
    }

    /** Dealer 100; a hand of 10 (net 15 reserved) doubled with 10 more (net 10 reserved). */
    private static void openDoubledHand(DealerBudgetStore store) {
        assertTrue(store.deposit(DEALER, money("100")));
        assertNotNull(store.escrowAndReserve(reservation("hand", "15"), money("10")));
        assertNotNull(store.escrowAndReserve(reservation("double", "10"), money("10")));
    }

    private static Reservation reservation(String key, String net) {
        return new Reservation(id(key), DEALER, PLAYER, "Blackjack", VAULT, money(net), 1_700_000_000L);
    }

    private static Map<String, BigDecimal> wonDoubledHand() {
        // The doubled 20 wins 40: 20 for the hand's share, 20 for the double's.
        Map<String, BigDecimal> payouts = new LinkedHashMap<>();
        payouts.put(id("hand"), money("20"));
        payouts.put(id("double"), money("20"));
        return payouts;
    }

    @Test
    void aHandAndItsDoubleSettleInTwoWritesInsteadOfFour() throws Exception {
        DealerBudgetStore store = countingStore();
        openDoubledHand(store);
        saves.set(0);

        Map<String, Settlement> results = store.settleTogether(DEALER, wonDoubledHand());

        assertEquals(2, saves.get(), "one write records both results, one moves the money for both");
        assertEquals(Settlement.Status.SETTLED, results.get(id("hand")).status());
        assertEquals(Settlement.Status.SETTLED, results.get(id("double")).status());
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("80")), "the dealer paid the net win of 20");
        assertEquals(0, store.reservedTotal(DEALER).compareTo(Money.ZERO));
        assertEquals(0, store.escrowedTotal(DEALER).compareTo(Money.ZERO));
        assertTrue(store.shortfalls(DEALER).isEmpty());

        Map<String, Settlement> replay = store.settleTogether(DEALER, wonDoubledHand());
        assertEquals(Settlement.Status.ALREADY_SETTLED, replay.get(id("hand")).status());
        assertEquals(Settlement.Status.ALREADY_SETTLED, replay.get(id("double")).status());
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("80")), "a replay moves nothing");
    }

    @Test
    void aCrashBetweenTheTwoWritesLeavesBothResultsRecordedAndTheRestartCompletesBoth() throws Exception {
        DealerBudgetStore store = countingStore();
        openDoubledHand(store);
        saves.set(0);
        failFromSave.set(2); // the intent write lands, the money write does not

        Map<String, Settlement> results = store.settleTogether(DEALER, wonDoubledHand());
        assertEquals(Settlement.Status.FAILED, results.get(id("hand")).status());
        assertEquals(Settlement.Status.FAILED, results.get(id("double")).status());

        // Restart: a new store reads what reached the disk.
        failFromSave.set(0);
        DealerBudgetStore restarted = new DealerBudgetStore(plugin);
        Map<String, BigDecimal> intents = restarted.settlementIntents(DEALER);
        assertEquals(2, intents.size(), "both results are on disk, not just one: " + intents);
        assertEquals(0, intents.get(id("hand")).compareTo(money("20")));
        assertEquals(0, intents.get(id("double")).compareTo(money("20")));
        assertEquals(0, restarted.liveBalance(DEALER).compareTo(money("100")), "no money moved yet");

        List<String> closed = restarted.closeReservationsFromEarlierRuns();
        assertEquals(2, closed.size(), String.join("\n", closed));
        assertEquals(0, restarted.liveBalance(DEALER).compareTo(money("80")),
            "both completed at their recorded results: exactly the net win of 20 paid");
        assertEquals(0, restarted.reservedTotal(DEALER).compareTo(Money.ZERO));
        assertEquals(0, restarted.escrowedTotal(DEALER).compareTo(Money.ZERO));
        assertTrue(restarted.shortfalls(DEALER).isEmpty());
    }

    @Test
    void aCrashBeforeTheFirstWriteRecordsNeitherResult() throws Exception {
        DealerBudgetStore store = countingStore();
        openDoubledHand(store);
        saves.set(0);
        failFromSave.set(1);

        Map<String, Settlement> results = store.settleTogether(DEALER, wonDoubledHand());
        assertEquals(Settlement.Status.FAILED, results.get(id("hand")).status());
        assertEquals(Settlement.Status.FAILED, results.get(id("double")).status());
        assertTrue(store.settlementIntents(DEALER).isEmpty(), "memory rolled back: " + store.settlementIntents(DEALER));

        failFromSave.set(0);
        DealerBudgetStore restarted = new DealerBudgetStore(plugin);
        assertTrue(restarted.settlementIntents(DEALER).isEmpty(), "neither result reached the disk");
        assertEquals(2, restarted.state(DEALER).reservations().size(), "both still open, treated alike");
    }

    @Test
    void aMismatchedRetryOfEitherRefusesThePairAndMovesNothing() throws Exception {
        DealerBudgetStore store = countingStore();
        openDoubledHand(store);
        saves.set(0);
        failFromSave.set(2);
        store.settleTogether(DEALER, wonDoubledHand()); // intents 20 / 20 recorded
        failFromSave.set(0);

        Map<String, BigDecimal> different = new LinkedHashMap<>();
        different.put(id("hand"), money("20"));
        different.put(id("double"), money("0"));
        Map<String, Settlement> results = store.settleTogether(DEALER, different);
        assertEquals(Settlement.Status.FAILED, results.get(id("hand")).status());
        assertEquals(Settlement.Status.FAILED, results.get(id("double")).status());
        assertEquals(2, store.state(DEALER).reservations().size(), "both still open");
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("100")));

        Map<String, Settlement> retried = store.settleTogether(DEALER, wonDoubledHand());
        assertEquals(Settlement.Status.SETTLED, retried.get(id("hand")).status());
        assertEquals(Settlement.Status.SETTLED, retried.get(id("double")).status());
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("80")));
    }

    @Test
    void theServiceRetriesAFailedPairTogetherBeforeTheNextAdmission() throws Exception {
        DealerBudgetStore store = countingStore();
        DealerBudgetService service = new DealerBudgetService(plugin, store);
        Exposure hand = Exposure.of(money("10"), money("25"));
        Exposure doubled = Exposure.of(money("10"), money("20"));
        assertTrue(store.deposit(DEALER, money("100")));
        store.ensureInitialFunding(DEALER, money("100"), 1L);
        Commitment handCommitment = service.reserve(DEALER, PLAYER, "Blackjack", "hand", VAULT, hand);
        Commitment doubleCommitment = service.reserve(DEALER, PLAYER, "Blackjack", "double", VAULT, doubled);
        assertTrue(handCommitment.isAccepted() && doubleCommitment.isAccepted());

        failFromSave.set(saves.get() + 1); // a full disk at settlement time
        List<Settlement> results = service.settleTogether(DEALER,
            List.of(handCommitment, doubleCommitment), List.of(money("20"), money("20")));
        assertEquals(Settlement.Status.FAILED, results.get(0).status());
        assertEquals(Settlement.Status.FAILED, results.get(1).status());
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("100")));

        failFromSave.set(0);
        saves.set(0);
        assertTrue(service.admit(DEALER, Exposure.of(money("1"), money("2"))).isAdmitted(),
            "the disk is back: the held results are completed first, then the new bet is judged");
        assertEquals(2, saves.get(), "the pair was retried together: one intent write, one money write");
        assertEquals(0, store.liveBalance(DEALER).compareTo(money("80")));
        assertEquals(0, store.reservedTotal(DEALER).compareTo(Money.ZERO));
        assertEquals(0, store.escrowedTotal(DEALER).compareTo(Money.ZERO));
    }
}
