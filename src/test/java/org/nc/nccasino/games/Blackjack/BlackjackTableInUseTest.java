package org.nc.nccasino.games.Blackjack;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/**
 * Tearing a Blackjack table down refunds every hand on it in full. A table is
 * therefore reported as in use for as long as a player is seated at it, so a
 * dealer whose chunk merely reloaded is not rebuilt under a hand in play.
 */
class BlackjackTableInUseTest {

    @Test
    void anEmptyTableIsNotInUse() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            assertFalse(DealerInventory.hasPlayersMidGame(h.dealerId));
        }
    }

    @Test
    void aTableWithAHandInPlayIsInUse() {
        try (BlackjackControllerTestSupport.Harness h = BlackjackControllerTestSupport.newHarness()) {
            h.inventory.stackDeckForTest(sevens(40));
            h.currencyProvider.setBalance(1000);
            Player alice = h.seatOnlinePlayer(UUID.randomUUID(), "Alice");
            h.click(alice, BlackjackSlotLayout.SEAT_SLOTS[0]);
            h.inventory.commitWagerForTest(alice, 20.0);
            h.inventory.beginStartTransitionForTest();
            h.advanceToActionableTurn(20, 40);
            assertTrue(h.inventory.isGameActiveForTest());

            assertTrue(DealerInventory.hasPlayersMidGame(h.dealerId));
        }
    }

    private static List<Card> sevens(int count) {
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            cards.add(new Card(Suit.SPADES, Rank.SEVEN));
        }
        return cards;
    }
}
