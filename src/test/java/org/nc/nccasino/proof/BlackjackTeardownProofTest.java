package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackHand;
import org.nc.nccasino.games.Blackjack.BlackjackRoundAbortRefund;
import org.nc.nccasino.games.Blackjack.BlackjackRules;
import org.nc.nccasino.games.Blackjack.BlackjackSlotLayout;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/**
 * B4 / E1 (final report item 4), Blackjack side: a round torn down or
 * aborted after a hand has already bust refunds that hand.
 */
class BlackjackTeardownProofTest {

    /** Two players, every card a ten: A 10+10 hits to 30 (bust), B on 20 still to act. */
    static Player[] bustAThenBToAct(BlackjackTable t, int shoeSize) {
        return bustAThenBToAct(t, BlackjackTable.flat(Rank.TEN, shoeSize));
    }

    /** Deal order: A, B, dealer up, A, B, dealer hole, then hits. */
    static Player[] bustAThenBToAct(BlackjackTable t, List<Card> shoe) {
        t.stack(shoe);
        t.setBalance(1000);
        Player a = t.seat("A", 0);
        Player b = t.seat("B", 1);
        t.commit(a, 100);
        t.commit(b, 100);
        t.start();
        t.toActionableTurn();
        assertTrue(t.gameActive(), "precondition: round is live");
        assertEquals(a.getUniqueId(), t.currentPlayer(), "precondition: A acts first");
        t.click(a, BlackjackSlotLayout.ACTION_HIT_SLOT);
        t.advance(60);
        BlackjackHand aHand = t.hands(a).get(0);
        assertTrue(BlackjackRules.isBust(aHand.getCards()),
            "precondition: A's hand is bust, cards " + aHand.getCards().size() + " value " + BlackjackTable.value(aHand));
        return new Player[] {a, b};
    }

    @Test
    void b4_sharedAbortRefundSumIncludesABustedHand() {
        try (BlackjackTable t = new BlackjackTable()) {
            Player[] ab = bustAThenBToAct(t, 40);
            Player a = ab[0];
            List<BlackjackHand> hands = t.hands(a);
            double refund = BlackjackRoundAbortRefund.totalRefundForPlayer(hands, 0.0);
            assertEquals(0.0, refund,
                "BUG B4: BlackjackRoundAbortRefund.totalRefundForPlayer returns " + refund
                    + " for a single hand that is already bust at " + BlackjackTable.value(hands.get(0))
                    + " (controller's own figure: " + t.roundRefund(a) + ")");
        }
    }

    @Test
    void b4_tableTornDownMidRoundRefundsTheBustedHand() {
        try (BlackjackTable t = new BlackjackTable()) {
            Player[] ab = bustAThenBToAct(t, 40);
            assertTrue(t.gameActive(), "precondition: round still live (B has not acted)");
            assertTrue(t.deposits().isEmpty(), "precondition: nothing paid yet");

            t.inventory.delete(); // what /ncc reload, a dealer rebuild or a chunk-load reinit reaches

            double paid = t.depositedTotal();
            assertEquals(100.0, paid, 0.001,
                "BUG B4: teardown returned " + paid + " (deposits " + t.deposits()
                    + "); only B's live 100 should come back, A's 100 had already bust");
        }
    }

    @Test
    void e1_shoeRunningOutRefundsTheBustedHand() {
        try (BlackjackTable t = new BlackjackTable()) {
            // 7 cards: A 10, B 10, dealer up 6, A 10, B 10, dealer hole 10, A's hit 10.
            // B stands on 20, the dealer on 16 must draw from an empty shoe.
            List<Card> shoe = new java.util.ArrayList<>(BlackjackTable.flat(Rank.TEN, 7));
            shoe.set(2, new Card(Suit.HEARTS, Rank.SIX));
            Player[] ab = bustAThenBToAct(t, shoe);
            Player b = ab[1];
            t.advance(40);
            assertEquals(b.getUniqueId(), t.currentPlayer(), "precondition: B to act");
            t.click(b, BlackjackSlotLayout.ACTION_STAND_SLOT);
            t.advance(400);

            double paid = t.depositedTotal();
            assertTrue(paid > 0, "precondition: the empty shoe aborted the round with a refund (deposits " + t.deposits() + ")");
            assertEquals(100.0, paid, 0.001,
                "BUG E1: the empty-shoe abort returned " + paid + " (deposits " + t.deposits()
                    + "); A's busted 100 was refunded along with B's live 100");
        }
    }
}
