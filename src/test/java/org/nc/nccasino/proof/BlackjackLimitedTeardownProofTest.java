package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/**
 * Item 4(a) on a LIMITED dealer: a table torn down after A's hand bust must
 * refund only B's live hand AND close A's budget commitment as a loss, so the
 * dealer keeps A's stake and no reservation for the round is left held.
 */
class BlackjackLimitedTeardownProofTest {

    @Test
    void teardownKeepsTheBustedStakeWithTheDealerAndReleasesEveryReservation() {
        try (BlackjackTable t = new BlackjackTable()) {
            t.limitedBudget(1000);
            BlackjackTeardownProofTest.bustAThenBToAct(t, 40);
            assertTrue(t.gameActive(), "precondition: round still live (B has not acted)");
            assertEquals(0, t.ledger().compareTo(new BigDecimal("1200")),
                "precondition: ledger 1000 funding + 2 x 100 staked, got " + t.ledger());
            assertTrue(t.reserved().signum() > 0, "precondition: the round's stakes are reserved, got " + t.reserved());
            assertTrue(t.deposits().isEmpty(), "precondition: nothing paid yet");

            t.inventory.delete(); // what /ncc reload, a dealer rebuild or a chunk-load reinit reaches
            t.advance(40);

            double paid = t.depositedTotal();
            assertEquals(100.0, paid, 0.001,
                "BUG B4(a) LIMITED: teardown paid " + paid + " (deposits " + t.deposits()
                    + "); only B's live 100 should come back");
            assertEquals(0, t.ledger().compareTo(new BigDecimal("1100")),
                "BUG B4(a) LIMITED: after the teardown the dealer ledger is " + t.ledger()
                    + "; it should be 1100 (funding + A's lost 100; B's 100 handed back)");
            assertEquals(0, t.reserved().signum(),
                "BUG B4(a) LIMITED: " + t.reserved() + " is still reserved after the round was torn down");
            assertTrue(t.budget.store().shortfalls(t.internalName).isEmpty(),
                "BUG B4(a) LIMITED: shortfalls recorded " + t.budget.store().shortfalls(t.internalName));
        }
    }
}
