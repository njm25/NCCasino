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
            // 10c escrow model: stakes are held in escrow, the ledger is the dealer's own money.
            assertEquals(0, t.ledger().compareTo(new BigDecimal("100")), "precondition: ledger 100 (stakes escrowed), got " + t.ledger());
            assertEquals(0, t.escrowed().compareTo(new BigDecimal("20")), "precondition: 20 in escrow, got " + t.escrowed());
            assertEquals(0, t.reserved().compareTo(new BigDecimal("30")), "precondition: 1.5 x 20 net win reserved, got " + t.reserved());

            // A real write failure: the budget file's path becomes a non-empty directory,
            // so the store's temp-file-then-replace save cannot complete.
            File file = t.budgetFile();
            assertTrue(!file.exists() || file.delete(), "precondition: removed budget file");
            assertTrue(file.mkdirs() && new File(file, "block").createNewFile(), "precondition: blocked budget file path");

            t.click(a, BlackjackSlotLayout.UNDO_LAST_SLOT);

            assertEquals(0, t.reserved().compareTo(new BigDecimal("30")),
                "precondition: the reduction really failed to save (reserved still 30), got " + t.reserved());
            double refunded = sum(t.deposits());
            BigDecimal stakesCounted = t.escrowed();
            double stillStaked = 20 - refunded;
            assertEquals(stillStaked, stakesCounted.doubleValue(), 0.001,
                "BUG CW1: the failed budget reduction was only logged and the undo refunded " + refunded
                    + "; the budget still holds " + stakesCounted + " of player stakes while " + stillStaked
                    + " is actually staked (ledger " + t.ledger() + ")");
            assertEquals(0, t.ledger().compareTo(new BigDecimal("100")), "the dealer's own money never moved");

            // Once the file can be written again, the same undo goes through.
            File block = new File(file, "block");
            assertTrue(block.delete() && file.delete(), "unblocked the budget file path");
            t.click(a, BlackjackSlotLayout.UNDO_LAST_SLOT);
            assertEquals(10.0, sum(t.deposits()), 0.001, "the retried undo refunds the last 10");
            assertEquals(0, t.escrowed().compareTo(new BigDecimal("10")), "10 still staked and escrowed");
            assertEquals(0, t.reserved().compareTo(new BigDecimal("15")), "1.5 x 10 still reserved");
            assertEquals(0, t.ledger().compareTo(new BigDecimal("100")));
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
            BigDecimal escrow1 = t.escrowed();
            long firstId = t.hands(a).get(0).getHandId();

            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT); // the original hand is 8,8 again
            t.advance(200);
            assertEquals(3, t.hands(a).size(), "precondition: second split of hand " + firstId + " made three hands");
            assertEquals(150.0, sum(t.withdrawals()), 0.001, "precondition: the player paid 3 x 50");
            BigDecimal ledger2 = t.ledger();
            BigDecimal reserved2 = t.reserved();
            BigDecimal escrow2 = t.escrowed();
            System.out.println("BJ1: ledger " + ledger0 + " -> " + ledger1 + " -> " + ledger2 + "; reserved " + reserved0
                + " -> " + reserved1 + " -> " + reserved2 + "; escrowed " + escrow1 + " -> " + escrow2
                + "; hand ids " + t.hands(a).stream().map(h -> h.getHandId()).toList());
            // 10c escrow model: the stake goes to escrow (not the ledger), and
            // the new hand reserves its own net win from the dealer's money.
            assertEquals(0, escrow2.subtract(escrow1).compareTo(new BigDecimal("50")),
                "BUG BJ1: the second split of the same hand took the player's 50 but escrow moved by "
                    + escrow2.subtract(escrow1) + " (" + escrow1 + " -> " + escrow2 + ") and the reservation by "
                    + reserved2.subtract(reserved1) + " (" + reserved1 + " -> " + reserved2 + "): the third hand has no backing");
            assertTrue(reserved2.subtract(reserved1).compareTo(new BigDecimal("50")) >= 0,
                "BUG BJ1: the third hand's own net win (at least 1 x 50) is not reserved: " + reserved1 + " -> " + reserved2);
            assertEquals(0, ledger2.compareTo(ledger1), "the dealer's own money does not move on a split");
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
            assertEquals(0, t.reserved().compareTo(new BigDecimal("75")),
                "precondition: the split's reservation was refunded, only the opening 1.5 x 50 = 75 remains, got " + t.reserved());
            assertEquals(0, t.escrowed().compareTo(new BigDecimal("50")), "precondition: only the opening 50 in escrow");

            t.setNextWithdrawSucceeds(true);
            int attemptsBefore = t.withdrawals().size();
            t.click(a, BlackjackSlotLayout.ACTION_SPLIT_SLOT); // the economy works again; the player retries
            t.advance(200);

            assertEquals(2, t.hands(a).size(),
                "BUG BJ4/E3: the retried split was refused (hands " + t.hands(a).size() + ", debit attempts on retry "
                    + (t.withdrawals().size() - attemptsBefore) + ", balance " + t.balance()
                    + ", reserved " + t.reserved() + "): the refunded reservation id was tombstoned and reused");
            assertEquals(0, t.escrowed().compareTo(new BigDecimal("100")), "both hands' stakes in escrow, got " + t.escrowed());
        }
    }
}
