package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackSlotLayout;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/** Item 12, Blackjack side: CW1, BJ1, BJ4 (= E3's Blackjack form), on a real LIMITED dealer budget. */
class BlackjackBudgetProofTest {

    /** A 8, dealer up 6, A 8, dealer hole 10, then nothing but eights: every split hand is a pair again. */
    static List<Card> eights() {
        List<Card> shoe = new ArrayList<>();
        shoe.add(new Card(Suit.SPADES, Rank.EIGHT));
        shoe.add(new Card(Suit.HEARTS, Rank.SIX));
        shoe.add(new Card(Suit.CLUBS, Rank.EIGHT));
        shoe.add(new Card(Suit.HEARTS, Rank.TEN));
        for (int i = 0; i < 40; i++) {
            shoe.add(new Card(Suit.DIAMONDS, Rank.EIGHT));
        }
        return shoe;
    }

    static double sum(List<BigDecimal> values) {
        return values.stream().mapToDouble(BigDecimal::doubleValue).sum();
    }

    @Test
    void cw1_undoLastIsRefundedWhenTheBudgetReductionFailsToSave() throws Exception {
        try (BlackjackTable t = new BlackjackTable()) {
            t.limitedBudget(100);
            t.setBalance(1000);
            Player a = t.seat("A", 0);
            t.commit(a, 10);
            t.commit(a, 10);
            assertEquals(0, t.ledger().compareTo(new BigDecimal("120")), "precondition: ledger 100 + 20 staked, got " + t.ledger());
            assertEquals(0, t.reserved().compareTo(new BigDecimal("50")), "precondition: 2.5 x 20 reserved, got " + t.reserved());

            // A real write failure: the budget file's path becomes a non-empty directory,
            // so the store's temp-file-then-replace save cannot complete.
            File file = t.budgetFile();
            assertTrue(!file.exists() || file.delete(), "precondition: removed budget file");
            assertTrue(file.mkdirs() && new File(file, "block").createNewFile(), "precondition: blocked budget file path");

            t.click(a, BlackjackSlotLayout.UNDO_LAST_SLOT);

            assertEquals(0, t.reserved().compareTo(new BigDecimal("50")),
                "precondition: the reduction really failed to save (reserved still 50), got " + t.reserved());
            double refunded = sum(t.deposits());
            BigDecimal stakesCounted = t.ledger().subtract(new BigDecimal("100"));
            double stillStaked = 20 - refunded;
            assertEquals(stillStaked, stakesCounted.doubleValue(), 0.001,
                "BUG CW1: the failed budget reduction was only logged and the undo refunded " + refunded
                    + "; the ledger still counts " + stakesCounted + " of player stakes while " + stillStaked
                    + " is actually staked (ledger " + t.ledger() + ")");
        }
    }

    @Test
    void bj1_secondSplitOfTheSameHandIsNotCreditedOrReserved() {
        try (BlackjackTable t = new BlackjackTable()) {
            t.limitedBudget(200);
            t.setBalance(1000);
            t.stack(eights());
            Player a = t.seat("A", 0);
            t.commit(a, 50);
            t.start();
            t.toActionableTurn();
            assertEquals(1, t.hands(a).size(), "precondition: one hand of 8,8");
            BigDecimal ledger0 = t.ledger();
            BigDecimal reserved0 = t.reserved();

            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT);
            t.advance(200);
            t.toActionableTurn();
            assertEquals(2, t.hands(a).size(), "precondition: first split made two hands");
            BigDecimal ledger1 = t.ledger();
            BigDecimal reserved1 = t.reserved();
            long firstId = t.hands(a).get(0).getHandId();

            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT); // the original hand is 8,8 again
            t.advance(200);
            assertEquals(3, t.hands(a).size(), "precondition: second split of hand " + firstId + " made three hands");
            assertEquals(150.0, sum(t.withdrawals()), 0.001, "precondition: the player paid 3 x 50");
            BigDecimal ledger2 = t.ledger();
            BigDecimal reserved2 = t.reserved();
            System.out.println("BJ1: ledger " + ledger0 + " -> " + ledger1 + " -> " + ledger2 + "; reserved " + reserved0
                + " -> " + reserved1 + " -> " + reserved2 + "; hand ids " + t.hands(a).stream().map(h -> h.getHandId()).toList());
            assertEquals(0, ledger2.subtract(ledger1).compareTo(new BigDecimal("50")),
                "BUG BJ1: the second split of the same hand took the player's 50 but the dealer ledger moved by "
                    + ledger2.subtract(ledger1) + " (" + ledger1 + " -> " + ledger2 + ") and the reservation by "
                    + reserved2.subtract(reserved1) + " (" + reserved1 + " -> " + reserved2 + "): the third hand has no backing");
        }
    }

    @Test
    void bj4_aSplitWhoseDebitFailedCannotBeRetriedOnThatHand() {
        try (BlackjackTable t = new BlackjackTable()) {
            t.limitedBudget(1000);
            t.setBalance(1000);
            t.stack(eights());
            Player a = t.seat("A", 0);
            t.commit(a, 50);
            t.start();
            t.toActionableTurn();

            t.setNextWithdrawSucceeds(false); // e.g. a Vault error after the affordability pre-check passed
            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT);
            t.advance(5);
            assertEquals(1, t.hands(a).size(), "precondition: the failed debit made no split");
            assertEquals(0, t.reserved().compareTo(new BigDecimal("125")),
                "precondition: the split's reservation was refunded, only the opening 125 remains, got " + t.reserved());

            t.setNextWithdrawSucceeds(true);
            int attemptsBefore = t.withdrawals().size();
            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT); // the economy works again; the player retries
            t.advance(200);

            assertEquals(2, t.hands(a).size(),
                "BUG BJ4/E3: the retried split was refused (hands " + t.hands(a).size() + ", debit attempts on retry "
                    + (t.withdrawals().size() - attemptsBefore) + ", balance " + t.balance()
                    + ", reserved " + t.reserved() + "): the refunded reservation id was tombstoned and reused");
        }
    }
}
