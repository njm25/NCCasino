package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackHand;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/**
 * BJ2: review 16's steps. Wager 10 of 20; the other 10 is "on the cursor"
 * (not counted) during the deal, so the row is painted Hit 48 / Stand 49;
 * the player puts it back and clicks the Stand at 49.
 */
class BlackjackStandDoubleProofTest {

    static String itemAt(BlackjackTable t, Player p, int slot) {
        try {
            Object view = BjBaccaratProofEnv.call(t.inventory, "viewForTest", p.getUniqueId());
            Inventory inv = (Inventory) BjBaccaratProofEnv.call(view, "getInventory");
            ItemStack item = inv.getItem(slot);
            return item == null ? "empty" : item.getType().name();
        } catch (RuntimeException e) {
            return "unreadable (" + e.getClass().getSimpleName() + ")";
        }
    }

    @Test
    void bj2_clickingThePaintedStandRunsDoubleDownAfterTheBalanceRises() {
        try (BlackjackTable t = new BlackjackTable()) {
            List<Card> shoe = new ArrayList<>();
            shoe.add(new Card(Suit.SPADES, Rank.KING));  // A
            shoe.add(new Card(Suit.HEARTS, Rank.SIX));   // dealer up
            shoe.add(new Card(Suit.CLUBS, Rank.QUEEN));  // A: 20
            shoe.add(new Card(Suit.HEARTS, Rank.TEN));   // dealer hole
            for (int i = 0; i < 30; i++) {
                shoe.add(new Card(Suit.DIAMONDS, Rank.TEN));
            }
            t.stack(shoe);
            t.setBalance(20);
            Player a = t.seat("A", 0);
            t.commit(a, 10);
            t.setBalance(0); // the other 10 held on the cursor: cannot afford a double
            t.start();
            t.toActionableTurn();
            t.advance(40); // the guidance repaint has run with the Hit/Stand-only layout
            String painted48 = itemAt(t, a, 48);
            String painted49 = itemAt(t, a, 49);

            t.setBalance(10); // currency put back into the inventory
            t.click(a, 49);   // the player clicks what is painted as Stand
            t.advance(3);

            BlackjackHand hand = t.hands(a).get(0);
            System.out.println("BJ2: painted 48=" + painted48 + " 49=" + painted49 + "; after click wager "
                + hand.getWager() + ", cards " + hand.getCards().size() + ", value " + BlackjackTable.value(hand)
                + ", balance " + t.balance());
            assertEquals(10.0, hand.getWager(), 0.001,
                "BUG BJ2: clicking slot 49 (painted " + painted49 + ", with 48 painted " + painted48
                    + ") on a King+Queen 20 ran Double Down: wager " + hand.getWager() + ", "
                    + hand.getCards().size() + " cards, value " + BlackjackTable.value(hand));
        }
    }
}
