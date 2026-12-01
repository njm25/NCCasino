package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackSlotLayout;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/**
 * The real Blackjack table follows the dealer's hits-soft-17 setting: one
 * player stands on 19 against a dealer holding 6 + Ace (soft 17), with a 4
 * next in the shoe. Standing, the dealer loses to 19 and the player is paid
 * 200; hitting, the dealer makes 21 and the player is paid nothing.
 */
class BlackjackSoft17TableTest {

    /** Deal order: player, dealer up, player, dealer hole, then draws. */
    private static List<Card> shoe(Rank dealerUp, Rank dealerHole) {
        List<Card> cards = new ArrayList<>();
        cards.add(new Card(Suit.SPADES, Rank.TEN));
        cards.add(new Card(Suit.HEARTS, dealerUp));
        cards.add(new Card(Suit.SPADES, Rank.NINE));
        cards.add(new Card(Suit.HEARTS, dealerHole));
        cards.add(new Card(Suit.CLUBS, Rank.FOUR));
        cards.addAll(BlackjackTable.flat(Rank.TWO, 30));
        return cards;
    }

    private static BigDecimal playOneRound(BlackjackTable t, List<Card> shoe) {
        t.stack(shoe);
        t.setBalance(1000);
        Player p = t.seat("P", 0);
        t.commit(p, 100);
        t.start();
        t.toActionableTurn();
        assertTrue(t.gameActive(), "precondition: round is live");
        assertEquals(p.getUniqueId(), t.currentPlayer(), "precondition: P acts");
        assertEquals(19, BlackjackTable.value(t.hands(p).get(0)), "precondition: P holds 19");
        t.click(p, BlackjackSlotLayout.ACTION_STAND_SLOT);
        for (int i = 0; i < 40 && t.deposits().isEmpty(); i++) {
            t.advance(20);
        }
        t.advance(200);
        assertFalse(t.gameActive(), "the round was settled");
        BigDecimal paid = BigDecimal.ZERO;
        for (BigDecimal d : t.deposits()) {
            paid = paid.add(d);
        }
        return paid;
    }

    @Test
    void offTheDealerStandsOnSoft17() {
        try (BlackjackTable t = new BlackjackTable(Map.of("hits-soft-17", false))) {
            assertEquals(0, new BigDecimal("200").compareTo(playOneRound(t, shoe(Rank.SIX, Rank.ACE))),
                "the dealer stood on 6 + Ace and lost to 19: " + t.deposits());
        }
    }

    @Test
    void onTheDealerHitsSoft17() {
        try (BlackjackTable t = new BlackjackTable(Map.of("hits-soft-17", true))) {
            assertEquals(0, BigDecimal.ZERO.compareTo(playOneRound(t, shoe(Rank.SIX, Rank.ACE))),
                "the dealer hit 6 + Ace, drew the 4 to 21 and beat 19: " + t.deposits());
        }
    }

    @Test
    void onTheDealerStillStandsOnHard17() {
        try (BlackjackTable t = new BlackjackTable(Map.of("hits-soft-17", true))) {
            assertEquals(0, new BigDecimal("200").compareTo(playOneRound(t, shoe(Rank.TEN, Rank.SEVEN))),
                "the dealer stood on 10 + 7 and lost to 19: " + t.deposits());
        }
    }

    @Test
    void anOldStandOn17ValueOfZeroNowStandsOnEvery17() {
        // stand-on-17: 0 used to make the dealer hit every 17; it converts to OFF.
        try (BlackjackTable t = new BlackjackTable(Map.of("stand-on-17", 0))) {
            assertFalse(t.plugin.getConfig().contains("dealers." + t.internalName + ".stand-on-17"), "old key removed");
            assertEquals(Boolean.FALSE, t.plugin.getConfig().get("dealers." + t.internalName + ".hits-soft-17"));
            assertEquals(0, new BigDecimal("200").compareTo(playOneRound(t, shoe(Rank.SIX, Rank.ACE))),
                "the converted dealer stood on soft 17: " + t.deposits());
        }
    }

    @Test
    void theAdminToggleReachesTheLiveTable() {
        try (BlackjackTable t = new BlackjackTable(Map.of("hits-soft-17", false))) {
            t.inventory.setHitsSoft17Live(true); // what the settings menu's toggle calls on the running table
            assertEquals(0, BigDecimal.ZERO.compareTo(playOneRound(t, shoe(Rank.SIX, Rank.ACE))),
                "after the toggle the dealer hit soft 17: " + t.deposits());
        }
    }
}
