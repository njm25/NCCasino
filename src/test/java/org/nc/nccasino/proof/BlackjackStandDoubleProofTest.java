package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackHand;
import org.nc.nccasino.games.Blackjack.BlackjackSlotLayout;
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

    /** A at 20 (or the given cards) against a dealer six, or an Ace for insurance; the shoe then runs on tens. */
    private static void stack(BlackjackTable t, Rank first, Rank second, Rank dealerUp, Rank dealerHole) {
        List<Card> shoe = new ArrayList<>();
        shoe.add(new Card(Suit.SPADES, first));
        shoe.add(new Card(Suit.HEARTS, dealerUp));
        shoe.add(new Card(Suit.CLUBS, second));
        shoe.add(new Card(Suit.HEARTS, dealerHole));
        for (int i = 0; i < 30; i++) {
            shoe.add(new Card(Suit.DIAMONDS, Rank.TEN));
        }
        t.stack(shoe);
    }

    /** The turn opened with only Hit 48 / Stand 49 on screen; the other 10 is not available yet. */
    private static Player openWithoutDouble(BlackjackTable t) {
        stack(t, Rank.KING, Rank.QUEEN, Rank.SIX, Rank.TEN);
        t.setBalance(20);
        Player a = t.seat("A", 0);
        t.commit(a, 10);
        t.setBalance(0);
        t.start();
        t.toActionableTurn();
        t.advance(40);
        return a;
    }

    /** The click can also reach the server just after the repaint: Stand must not have moved. */
    @Test
    void standKeepsItsSlotAfterTheRowIsRepaintedWithDoubleDown() {
        try (BlackjackTable t = new BlackjackTable()) {
            Player a = openWithoutDouble(t);
            String stand = itemAt(t, a, 49);
            t.setBalance(10);
            t.advance(40); // the guidance repaint has now seen the new balance
            assertEquals(stand, itemAt(t, a, 49), "Stand stays where it was");

            t.click(a, 49);
            t.advance(3);
            assertEquals(10.0, t.hands(a).get(0).getWager(), 0.001, "a late click on Stand stands");
            assertEquals(2, t.hands(a).get(0).getCards().size(), "no card was drawn");
            assertEquals(10.0, t.balance(), 0.001, "no second stake was taken");
        }
    }

    @Test
    void doubleDownIsStillReachableInItsOwnSlotOnceTheBalanceAllowsIt() {
        try (BlackjackTable t = new BlackjackTable()) {
            Player a = openWithoutDouble(t);
            t.setBalance(10);
            t.click(a, 50); // still an empty pane on screen
            t.advance(3);
            assertEquals(10.0, t.hands(a).get(0).getWager(), 0.001, "an empty slot never takes money");
            assertEquals(10.0, t.balance(), 0.001, "an empty slot never takes money");

            t.advance(40);
            t.click(a, 50); // now painted as Double Down
            t.advance(3);
            assertEquals(20.0, t.hands(a).get(0).getWager(), 0.001, "the painted Double Down doubles");
            assertEquals(0.0, t.balance(), 0.001, "and takes exactly one more stake");
        }
    }

    /** The mirror image: the row opened Hit 47 / Stand 48 / Double 49, then the balance falls. */
    @Test
    void standDoesNotBecomeHitWhenTheBalanceFalls() {
        try (BlackjackTable t = new BlackjackTable()) {
            stack(t, Rank.KING, Rank.QUEEN, Rank.SIX, Rank.TEN);
            t.setBalance(20);
            Player a = t.seat("A", 0);
            t.commit(a, 10);
            t.start();
            t.toActionableTurn();
            t.advance(40);
            t.setBalance(0);
            assertEquals("SHIELD", itemAt(t, a, 48), "precondition: Stand is on 48 in the ordinary row");
            t.click(a, 48); // painted Stand
            t.advance(3);
            assertEquals(2, t.hands(a).get(0).getCards().size(), "clicking Stand on 20 must not draw a card");
        }
    }

    /** Insurance's Yes is on Double Down's slot, and the turn begins in the tick insurance ends. */
    @Test
    void aSecondClickOnInsuranceYesIsNotADoubleDown() {
        try (BlackjackTable t = new BlackjackTable()) {
            stack(t, Rank.KING, Rank.SIX, Rank.ACE, Rank.SIX);
            t.setBalance(100);
            Player a = t.seat("A", 0);
            t.commit(a, 10);
            t.start();
            for (int i = 0; i < 400 && !"TOTEM_OF_UNDYING".equals(itemAt(t, a, BlackjackSlotLayout.INSURANCE_YES_SLOT)); i++) {
                t.advance(5);
            }
            assertEquals("TOTEM_OF_UNDYING", itemAt(t, a, BlackjackSlotLayout.INSURANCE_YES_SLOT), "precondition: insurance is open");
            double before = t.balance();
            t.click(a, BlackjackSlotLayout.INSURANCE_YES_SLOT);
            t.advance(2);
            t.click(a, BlackjackSlotLayout.INSURANCE_YES_SLOT); // the second half of a double click
            t.advance(3);
            assertEquals(5.0, before - t.balance(), 0.001, "only the insurance stake was taken");
            assertEquals(10.0, t.hands(a).get(0).getWager(), 0.001, "the hand was not doubled");

            t.advance(20);
            t.click(a, BlackjackSlotLayout.ACTION_DOUBLE_SLOT); // a deliberate double, once the row has settled
            t.advance(3);
            assertEquals(20.0, t.hands(a).get(0).getWager(), 0.001, "Double Down works again right after");
        }
    }
}
