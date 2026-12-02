package org.nc.nccasino.games.Blackjack;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * The dealer-budget wiring exercised through the real production path --
 * {@link BlackjackInventory#commitWagerForTest} -- rather than by calling the
 * private helpers directly. This is the property the design actually cares
 * about: a wager the dealer cannot cover never becomes a hand and never
 * touches the player's balance, checked before any card is dealt.
 */
class BlackjackDealerBudgetIntegrationTest {

    @TempDir
    Path tempDir;

    /**
     * @param dealerFunding the dealer's own live balance, deposited before
     *     any player action -- separate from the player's own stake, which
     *     is held in escrow (never in the live balance) while the bet is open
     */
    private DealerBudgetService attachLimitedBudget(
        BlackjackControllerTestSupport.Harness h, String baseline, int guaranteedRounds, long dealerFunding) {

        when(h.plugin.getDataFolder()).thenReturn(tempDir.toFile());
        DealerBudgetStore store = new DealerBudgetStore(h.plugin);
        DealerBudgetService service = new DealerBudgetService(h.plugin, store);
        when(h.plugin.getDealerBudgetService()).thenReturn(service);

        h.plugin.getConfig().set("dealers." + h.internalName + ".budget.mode", "LIMITED");
        h.plugin.getConfig().set("dealers." + h.internalName + ".budget.underwriting-baseline", baseline);
        h.plugin.getConfig().set(
            "dealers." + h.internalName + ".budget.guaranteed-worst-case-rounds", String.valueOf(guaranteedRounds));
        // This fixture controls dealerFunding explicitly; one-time baseline
        // seeding is covered by the budget-store/service tests.
        store.ensureInitialFunding(h.internalName, Money.of(1L), 1L);
        store.setBalance(h.internalName, Money.ZERO);
        if (dealerFunding > 0) {
            store.deposit(h.internalName, Money.of(dealerFunding));
        }
        return service;
    }

    @Test
    void aWagerBeyondTheDealersRiskTierIsRefusedBeforeAnyCardIsDealt() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            // Ample funding (10,000), but a tiny risk tier (50 / 1 round) --
            // this isolates a permanent tier refusal from a funding shortage.
            attachLimitedBudget(h, "50", 1, 10_000L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            int withdrawAttemptsBefore = h.currencyProvider.withdrawAttempts.size();
            // 100 staked could pay a 250 blackjack -- far past the 50 tier.
            h.inventory.commitWagerForTest(alice, 100.0);

            assertEquals(withdrawAttemptsBefore, h.currencyProvider.withdrawAttempts.size(),
                "a denied wager must never even attempt the debit");
            assertEquals(1000, h.currencyProvider.getBalance(alice, h.internalName),
                "the player's balance must be completely untouched");
        }
    }

    @Test
    void aWagerWithinTheDealersTierIsAcceptedAndReservesTheBlackjackCeiling() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            h.inventory.commitWagerForTest(alice, 10.0);

            // 10 staked and held in escrow; the blackjack net win (1.5x = 15)
            // reserved -- only possible if the commit actually went through.
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)));
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(10L)));
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)));
        }
    }

    @Test
    void forfeitingAfterAWagerReleasesTheReservationWithNothingPaid() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0);
            assertTrue(service.store().reservedTotal(h.internalName).compareTo(Money.ZERO) > 0,
                "the opening wager must reserve something before the leave");

            // Undoing the bet before the deal releases it -- exactly the
            // pregame refund path, not a hand-based one.
            h.click(alice, BlackjackSlotLayout.UNDO_ALL_SLOT);

            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.ZERO),
                "the reservation must be released once the wager is undone");
            // The dealer's starting 100 plus nothing further -- the stake was
            // only ever in escrow and went straight back to the player.
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)),
                "an undone wager must leave the dealer exactly where it started");
        }
    }

    // ---- stable opening-wager action identity ----------------------------

    @Test
    void replayingTheSameOpeningWagerActionIdAppliesExactlyOnce() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-1");
            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-1");

            assertEquals(1, h.currencyProvider.withdrawAttempts.size(),
                "a replayed action id must attempt the debit exactly once");
            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName),
                "the player must be debited exactly once");
            assertEquals(10.0, h.inventory.totalRoundRefundForPlayerForTest(alice.getUniqueId()),
                "the wager ledger must record exactly one 10-stake increment");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)),
                "the reservation must reflect one 10 stake (1.5x net win), not two");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(10L)),
                "the 10 stake must be escrowed exactly once");
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)));
        }
    }

    @Test
    void twoDistinctOpeningWagerActionIdsOfTheSameDenominationBothApply() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-a");
            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-b");

            assertEquals(2, h.currencyProvider.withdrawAttempts.size(),
                "two distinct real chips of the same denomination must both debit");
            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName));
            assertEquals(20.0, h.inventory.totalRoundRefundForPlayerForTest(alice.getUniqueId()),
                "both chips must be recorded in the wager ledger");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(30L)),
                "the reservation must cover the combined 20 stake (1.5x net win)");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(20L)));
        }
    }

    @Test
    void aFailedSecondChipDebitRollsBackOnlyThatGrowthAndPreservesTheFirstWager() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-first");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)));

            h.currencyProvider.setNextWithdrawSucceeds(false);
            h.inventory.commitWagerForTest(alice, 5.0, "explicit-open-action-second");

            assertEquals(10.0, h.inventory.totalRoundRefundForPlayerForTest(alice.getUniqueId()),
                "the failed second chip must never join the wager ledger");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)),
                "the reservation must be rolled back to exactly the first, legitimate wager");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(10L)),
                "escrow must hold only the first wager's real stake");
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)));
        }
    }

    @Test
    void undoAfterMultipleChipsReconcilesTheDealerBalanceAndReservation() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);

            h.inventory.commitWagerForTest(alice, 10.0, "explicit-open-action-undo-1");
            h.inventory.commitWagerForTest(alice, 5.0, "explicit-open-action-undo-2");
            assertTrue(service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)) > 0,
                "sanity: the second chip must have grown the reservation beyond the first chip alone");

            h.click(alice, BlackjackSlotLayout.UNDO_ALL_SLOT);

            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.ZERO),
                "undo-all must release the entire pending opening reservation");
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)),
                "undo-all must leave the dealer exactly where it started");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.ZERO), "and nothing left in escrow");
            assertEquals(1000, h.currencyProvider.getBalance(alice, h.internalName),
                "undo-all must return every committed chip to the player");
        }
    }

    // ---- consecutive rounds -------------------------------------------------

    @Test
    void aSecondRoundAfterASettledOneIsStillAccepted() {
        // The first round's reservation stayed behind as the "pending opening"
        // commitment after it moved onto the hand. Once that round settled, the
        // next wager tried to grow the settled reservation and was refused as
        // "the dealer cannot cover", so a LIMITED Blackjack dealer played one
        // round per player and then refused every bet.
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            List<Card> sevens = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                sevens.add(new Card(Suit.SPADES, Rank.SEVEN));
            }
            h.inventory.stackDeckForTest(sevens);

            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "round-one");
            h.inventory.beginStartTransitionForTest();
            playOutRound(h);

            // Seven-seven stands on 14 (the turn timer), the dealer draws to 21.
            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName), "round one is lost");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.ZERO),
                "round one's reservation is settled");
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(110L)),
                "the dealer keeps the lost stake");

            int attempts = h.currencyProvider.withdrawAttempts.size();
            assertTrue(h.inventory.isSeatedForTest(alice.getUniqueId()), "test setup: still seated for round two");
            h.inventory.commitWagerForTest(alice, 10.0, "round-two");

            assertEquals(attempts + 1, h.currencyProvider.withdrawAttempts.size(), "round two's wager is debited");
            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName));
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)),
                "round two reserves its own 10 stake (1.5x net win)");
        }
    }

    // ---- split, double and insurance keep the dealer's books exact ----------

    @Test
    void aFailedDoubleDownDebitRollsTheReservationBack() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(flat(Rank.FIVE));
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-fail-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            BigDecimal reservedBefore = service.store().reservedTotal(h.internalName);

            h.currencyProvider.setNextWithdrawSucceeds(false);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);

            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName), "the failed debit took nothing");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(reservedBefore),
                "the double's own reservation is released: back to the undoubled hand's net win");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(10L)),
                "escrow holds only the stake really taken");
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)),
                "the dealer's own money is untouched");
            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void aDoubledHandTornDownMidRoundRefundsWithExactBooks() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(flat(Rank.FIVE));
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-teardown-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);
            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the double was paid");

            // /reload or a stop before the doubled hand resolves.
            when(h.plugin.isEnabled()).thenReturn(false);
            h.scheduler.refuseNewTasks = true;
            h.inventory.onSessionTerminated(alice.getUniqueId(), ExitReason.PLUGIN_DISABLE);

            double owed = h.pendingPayoutStore.getPending(alice.getUniqueId()).stream()
                .mapToDouble(org.nc.nccasino.payout.PendingPayout::amount).sum();
            assertEquals(20.0, owed, "both stakes are owed back");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.ZERO));
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L)),
                "the dealer's own money never moved: both 10s go back out of escrow");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.ZERO));
        }
    }

    @Test
    void aSplitRoundLeavesTheBooksExact() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(flat(Rank.EIGHT));
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "split-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            h.click(alice, BlackjackSlotLayout.ACTION_SPLIT_SLOT);
            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the split was paid");

            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void anInsuredRoundLeavesTheBooksExact() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            List<Card> deck = new ArrayList<>(List.of(
                new Card(Suit.SPADES, Rank.SEVEN), new Card(Suit.HEARTS, Rank.ACE),
                new Card(Suit.CLUBS, Rank.SEVEN), new Card(Suit.HEARTS, Rank.SEVEN)));
            deck.addAll(flat(Rank.SEVEN));
            h.inventory.stackDeckForTest(deck);
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "insurance-open");
            h.inventory.beginStartTransitionForTest();
            for (int i = 0; i < 40 && h.inventory.capturePhaseForTest() != BlackjackFrame.Phase.INSURANCE; i++) {
                h.scheduler.advance(20);
            }
            assertEquals(BlackjackFrame.Phase.INSURANCE, h.inventory.capturePhaseForTest(), "test setup: insurance offered");
            h.click(alice, BlackjackSlotLayout.INSURANCE_YES_SLOT);
            assertEquals(985, h.currencyProvider.getBalance(alice, h.internalName), "test setup: insurance of 5 bought");

            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    // ---- 10c escrow model: doubles and insurance have their own reservations ----

    /** Player 5+6, dealer 10+7 (stands); the double draws a 10 for 21 and wins 2x the doubled 20. */
    private static List<Card> elevenAgainstSeventeen() {
        List<Card> deck = new ArrayList<>(List.of(
            new Card(Suit.SPADES, Rank.FIVE), new Card(Suit.HEARTS, Rank.TEN),
            new Card(Suit.CLUBS, Rank.SIX), new Card(Suit.HEARTS, Rank.SEVEN)));
        deck.addAll(flat(Rank.TEN));
        return deck;
    }

    @Test
    void aWonDoubleSettlesTheHandAndTheDoubleEachForItsOwnShare() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-win-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);

            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the double was paid");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(25L)),
                "the hand keeps its 1.5 x 10 and the double reserves its own 1 x 10");
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(20L)));
            assertEquals(2, service.store().state(h.internalName).reservations().size(), "two reservations, not one grown");

            playOutRound(h);
            assertEquals(1020, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the doubled 20 won 40");
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void aDoubleWhoseDebitFailedCanBeRetried() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-retry-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);

            h.currencyProvider.setNextWithdrawSucceeds(false);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);
            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the first double's debit failed");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)),
                "the failed double's reservation is released");

            h.currencyProvider.setNextWithdrawSucceeds(true);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);

            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName),
                "the retried double is accepted under a new reservation id (not the tombstoned one)");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(25L)));
            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void insuranceWhoseDebitFailedCanBeRetried() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            h.currencyProvider.setBalance(1000);
            List<Card> deck = new ArrayList<>(List.of(
                new Card(Suit.SPADES, Rank.SEVEN), new Card(Suit.HEARTS, Rank.ACE),
                new Card(Suit.CLUBS, Rank.SEVEN), new Card(Suit.HEARTS, Rank.SEVEN)));
            deck.addAll(flat(Rank.SEVEN));
            h.inventory.stackDeckForTest(deck);
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "insurance-retry-open");
            h.inventory.beginStartTransitionForTest();
            for (int i = 0; i < 40 && h.inventory.capturePhaseForTest() != BlackjackFrame.Phase.INSURANCE; i++) {
                h.scheduler.advance(20);
            }
            assertEquals(BlackjackFrame.Phase.INSURANCE, h.inventory.capturePhaseForTest(), "test setup: insurance offered");

            h.currencyProvider.setNextWithdrawSucceeds(false);
            h.click(alice, BlackjackSlotLayout.INSURANCE_YES_SLOT);
            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the first insurance debit failed");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)),
                "the failed insurance reservation is released");

            h.currencyProvider.setNextWithdrawSucceeds(true);
            h.click(alice, BlackjackSlotLayout.INSURANCE_YES_SLOT);
            assertEquals(985, h.currencyProvider.getBalance(alice, h.internalName),
                "the retried insurance is accepted under a new reservation id");
            // Everyone has decided, so the dealer peeks at once: a 7 in the hole,
            // the insurance loses and its 5 moves from escrow to the dealer.
            assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(105L)),
                "the retried insurance was reserved and settled as a loss: " + service.store().state(h.internalName));
            assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.of(10L)),
                "only the hand's 10 is still in escrow");

            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    // ---- 10c review: the doubled hand is one bet for the tier, and one settlement ----

    @Test
    void aDoubleIsJudgedOnTheWholeDoubledHandForTheMaxLossPerRound() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            // Tier 15 (baseline 15 / 1 round), ample funding. The 10 hand's own
            // net win (15) fits; the doubled hand (20 staked, net 20) does not,
            // even though the double's own reservation (net 10) alone would.
            DealerBudgetService service = attachLimitedBudget(h, "15", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-tier-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            int withdrawAttemptsBefore = h.currencyProvider.withdrawAttempts.size();

            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);

            assertEquals(withdrawAttemptsBefore, h.currencyProvider.withdrawAttempts.size(),
                "the double is refused before its debit is even attempted");
            assertEquals(990, h.currencyProvider.getBalance(alice, h.internalName), "only the hand's 10 was taken");
            assertEquals(1, service.store().state(h.internalName).reservations().size(), "no double reservation");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(15L)));
            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void aDoubleWithinTheMaxLossPerRoundIsStillAccepted() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            // Tier 20: exactly the doubled hand's net win, as before 10c.
            DealerBudgetService service = attachLimitedBudget(h, "20", 1, 100L);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-tier-ok-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);

            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);

            assertEquals(980, h.currencyProvider.getBalance(alice, h.internalName), "the double was taken");
            assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.of(25L)));
            playOutRound(h);
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void aDoubledHandSettlesWithItsDoubleInOneStoreTransaction() throws Exception {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            java.util.concurrent.atomic.AtomicInteger saves = new java.util.concurrent.atomic.AtomicInteger();
            countSaves(service.store(), saves, new java.util.concurrent.atomic.AtomicInteger());
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-one-tx-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);
            assertEquals(2, service.store().state(h.internalName).reservations().size(), "test setup: hand + double");
            saves.set(0);

            playOutRound(h);

            assertEquals(1020, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the doubled 20 won 40");
            assertEquals(2, saves.get(),
                "one write records both results and one moves the money for both (it was four writes, two per reservation)");
            assertBooksBalanced(h, service, alice);
        }
    }

    @Test
    void aCrashMidSettlementOfADoubledHandIsCompletedForBothAtRestart() throws Exception {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            DealerBudgetService service = attachLimitedBudget(h, "1000", 1, 100L);
            java.util.concurrent.atomic.AtomicInteger saves = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger failFrom = new java.util.concurrent.atomic.AtomicInteger();
            countSaves(service.store(), saves, failFrom);
            h.currencyProvider.setBalance(1000);
            h.inventory.stackDeckForTest(elevenAgainstSeventeen());
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 10.0, "double-crash-open");
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            h.click(alice, BlackjackSlotLayout.ACTION_DOUBLE_SLOT);
            saves.set(0);
            failFrom.set(2); // the results reach the disk; the server dies before the money write

            playOutRound(h);
            assertEquals(1020, h.currencyProvider.getBalance(alice, h.internalName), "test setup: the player was paid 40");

            // Restart: a fresh store reads the file the crash left behind.
            failFrom.set(0);
            DealerBudgetStore restarted = new DealerBudgetStore(h.plugin);
            java.util.Map<String, BigDecimal> intents = restarted.settlementIntents(h.internalName);
            assertEquals(2, intents.size(), "the hand and the double both have their recorded result: " + intents);
            assertEquals(0, restarted.liveBalance(h.internalName).compareTo(Money.of(100L)), "no money moved before the crash");

            restarted.closeReservationsFromEarlierRuns();
            assertEquals(0, restarted.liveBalance(h.internalName).compareTo(Money.of(80L)),
                "both completed: the dealer paid exactly the net win of 20");
            assertEquals(0, restarted.reservedTotal(h.internalName).compareTo(Money.ZERO));
            assertEquals(0, restarted.escrowedTotal(h.internalName).compareTo(Money.ZERO));
            assertTrue(restarted.shortfalls(h.internalName).isEmpty());
        }
    }

    /** Counts the budget file's saves, and refuses them from save number {@code failFrom} on (0 = never). */
    private static void countSaves(
        DealerBudgetStore store,
        java.util.concurrent.atomic.AtomicInteger saves,
        java.util.concurrent.atomic.AtomicInteger failFrom) throws Exception {

        java.lang.reflect.Method storeFile = DealerBudgetStore.class.getDeclaredMethod("storeFile");
        storeFile.setAccessible(true);
        org.nc.nccasino.helpers.StoreFile counting =
            org.mockito.Mockito.spy((org.nc.nccasino.helpers.StoreFile) storeFile.invoke(store));
        org.mockito.Mockito.doAnswer(call -> {
            int n = saves.incrementAndGet();
            if (failFrom.get() > 0 && n >= failFrom.get()) {
                throw new java.io.IOException("injected: the server died before this write");
            }
            return call.callRealMethod();
        }).when(counting).save(org.mockito.ArgumentMatchers.any());
        java.lang.reflect.Field field = DealerBudgetStore.class.getDeclaredField("storeFile");
        field.setAccessible(true);
        field.set(store, counting);
    }

    @Test
    void aDoubledHandsPayoutIsSharedByStake() {
        assertEquals(0, BlackjackInventory.doublePayoutShare(Money.of(40L), 10.0, 20.0).compareTo(Money.of(20L)));
        assertEquals(0, BlackjackInventory.doublePayoutShare(Money.of(20L), 10.0, 20.0).compareTo(Money.of(10L)), "a push");
        assertEquals(0, BlackjackInventory.doublePayoutShare(Money.ZERO, 10.0, 20.0).compareTo(Money.ZERO), "a loss");
        assertEquals(0, BlackjackInventory.doublePayoutShare(Money.of(30L), 5.0, 15.0).compareTo(Money.of(10L)),
            "an unequal double takes its stake's share");
        assertEquals(0, BlackjackInventory.doublePayoutShare(Money.of(40L), 10.0, 0.0).compareTo(Money.ZERO),
            "no wager: nothing to share");
        assertTrue(BlackjackInventory.doublePayoutShare(Money.of(7L), 1.0, 3.0).compareTo(Money.of(7L)) <= 0,
            "the share never exceeds the payout");
    }

    /** After a settled round: nothing reserved, and the dealer moved by exactly what the player lost or won. */
    private static void assertBooksBalanced(BlackjackControllerTestSupport.Harness h, DealerBudgetService service, Player player) {
        assertEquals(0, service.store().reservedTotal(h.internalName).compareTo(Money.ZERO), "no reservation left");
        assertEquals(0, service.store().escrowedTotal(h.internalName).compareTo(Money.ZERO), "nothing left in escrow");
        assertTrue(service.store().shortfalls(h.internalName).isEmpty(),
            "no shortfall: " + service.store().shortfalls(h.internalName));
        BigDecimal playerLoss = BigDecimal.valueOf(1000 - h.currencyProvider.getBalance(player, h.internalName));
        assertEquals(0, service.store().liveBalance(h.internalName).compareTo(Money.of(100L).add(playerLoss)),
            "dealer " + service.store().liveBalance(h.internalName) + " = 100 + the player's net loss " + playerLoss);
    }

    private static List<Card> flat(Rank rank) {
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            cards.add(new Card(Suit.SPADES, rank));
        }
        return cards;
    }

    /** Runs the timers until the round has settled and the board is back in the lobby. */
    private static void playOutRound(BlackjackControllerTestSupport.Harness h) {
        for (int i = 0; i < 400 && h.inventory.capturePhaseForTest() != BlackjackFrame.Phase.LOBBY; i++) {
            h.scheduler.advance(20);
        }
        assertEquals(BlackjackFrame.Phase.LOBBY, h.inventory.capturePhaseForTest(),
            "test setup: the round must finish and return to the lobby");
    }
}
