package org.nc.nccasino.games.Blackjack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

class BlackjackRulesTest {

    private static Card card(Rank rank) {
        return new Card(Suit.SPADES, rank);
    }

    // --- rankValue: value of every Rank ---

    @Test
    void rankValuesMatchTraditionalBlackjackValues() {
        assertEquals(2, BlackjackRules.rankValue(Rank.TWO));
        assertEquals(3, BlackjackRules.rankValue(Rank.THREE));
        assertEquals(4, BlackjackRules.rankValue(Rank.FOUR));
        assertEquals(5, BlackjackRules.rankValue(Rank.FIVE));
        assertEquals(6, BlackjackRules.rankValue(Rank.SIX));
        assertEquals(7, BlackjackRules.rankValue(Rank.SEVEN));
        assertEquals(8, BlackjackRules.rankValue(Rank.EIGHT));
        assertEquals(9, BlackjackRules.rankValue(Rank.NINE));
        assertEquals(10, BlackjackRules.rankValue(Rank.TEN));
        assertEquals(10, BlackjackRules.rankValue(Rank.JACK));
        assertEquals(10, BlackjackRules.rankValue(Rank.QUEEN));
        assertEquals(10, BlackjackRules.rankValue(Rank.KING));
        assertEquals(1, BlackjackRules.rankValue(Rank.ACE));
    }

    @Test
    void cardStackSizeMatchesRankValueForEveryRank() {
        for (Rank rank : Rank.values()) {
            assertEquals(BlackjackRules.rankValue(rank), BlackjackRules.cardStackSize(card(rank)));
        }
    }

    // --- rankAbbreviation / formatHandCardsAndTotal ---

    @Test
    void rankAbbreviationsMatchStandardCardShorthand() {
        assertEquals("2", BlackjackRules.rankAbbreviation(Rank.TWO));
        assertEquals("9", BlackjackRules.rankAbbreviation(Rank.NINE));
        assertEquals("10", BlackjackRules.rankAbbreviation(Rank.TEN));
        assertEquals("J", BlackjackRules.rankAbbreviation(Rank.JACK));
        assertEquals("Q", BlackjackRules.rankAbbreviation(Rank.QUEEN));
        assertEquals("K", BlackjackRules.rankAbbreviation(Rank.KING));
        assertEquals("A", BlackjackRules.rankAbbreviation(Rank.ACE));
    }

    @Test
    void formatHandCardsAndTotalJoinsRanksWithSlashesAndAppendsTheHardTotal() {
        List<Card> hand = List.of(card(Rank.KING), card(Rank.ACE));
        assertEquals("K/A -> 21", BlackjackRules.formatHandCardsAndTotal(hand));
    }

    @Test
    void formatHandCardsAndTotalHandlesMoreThanTwoCardsInOrder() {
        List<Card> hand = List.of(card(Rank.TWO), card(Rank.TWO), card(Rank.THREE), card(Rank.TEN));
        assertEquals("2/2/3/10 -> 17", BlackjackRules.formatHandCardsAndTotal(hand));
    }

    @Test
    void formatHandCardsAndTotalShowsOnlyTheSingleBestTotalForASoftHand() {
        // A + 6: best (Ace-optimized) total is 17 -- no separate hard total shown,
        // since the cards themselves already show the Ace is in play.
        List<Card> hand = List.of(card(Rank.ACE), card(Rank.SIX));
        assertEquals("A/6 -> 17", BlackjackRules.formatHandCardsAndTotal(hand));
    }

    @Test
    void formatHandCardsAndTotalIsNullForAnEmptyOrNullHand() {
        assertNull(BlackjackRules.formatHandCardsAndTotal(List.of()));
        assertNull(BlackjackRules.formatHandCardsAndTotal(null));
    }

    // --- hard hand totals ---

    @Test
    void hardTotalsSumFaceAndPipCardsWithoutAces() {
        List<Card> hand = List.of(card(Rank.KING), card(Rank.SEVEN));
        BlackjackHandValue value = BlackjackRules.evaluate(hand);
        assertEquals(17, value.getHardTotal());
        assertEquals(17, value.getBestTotal());
        assertFalse(value.isSoft());
    }

    @Test
    void emptyOrNullHandIsZero() {
        assertEquals(0, BlackjackRules.handValue(List.of()));
        assertEquals(0, BlackjackRules.handValue(null));
        assertEquals(0, BlackjackRules.evaluate(null).getHardTotal());
    }

    // --- soft Ace totals ---

    @Test
    void singleAceIsPromotedToElevenWhenItDoesNotBust() {
        List<Card> hand = List.of(card(Rank.ACE), card(Rank.SEVEN));
        BlackjackHandValue value = BlackjackRules.evaluate(hand);
        assertEquals(8, value.getHardTotal());
        assertEquals(18, value.getBestTotal());
        assertTrue(value.isSoft());
    }

    @Test
    void aceIsNotPromotedWhenPromotingWouldBust() {
        List<Card> hand = List.of(card(Rank.ACE), card(Rank.NINE), card(Rank.FIVE));
        BlackjackHandValue value = BlackjackRules.evaluate(hand);
        assertEquals(15, value.getHardTotal());
        assertEquals(15, value.getBestTotal());
        assertFalse(value.isSoft());
    }

    // --- multiple-Ace totals ---

    @Test
    void twoAcesPromoteOnlyOneToEleven() {
        // Ace + Ace = hard 2, best is 12 (one Ace as 11, one as 1) not 22.
        List<Card> hand = List.of(card(Rank.ACE), card(Rank.ACE));
        BlackjackHandValue value = BlackjackRules.evaluate(hand);
        assertEquals(2, value.getHardTotal());
        assertEquals(12, value.getBestTotal());
    }

    @Test
    void fourAcesTotalFourteen() {
        List<Card> hand = List.of(card(Rank.ACE), card(Rank.ACE), card(Rank.ACE), card(Rank.ACE));
        BlackjackHandValue value = BlackjackRules.evaluate(hand);
        assertEquals(4, value.getHardTotal());
        assertEquals(14, value.getBestTotal()); // one Ace as 11, three as 1
    }

    // --- bust detection ---

    @Test
    void bustDetectionTriggersOnlyAboveTwentyOne() {
        assertFalse(BlackjackRules.isBust(List.of(card(Rank.KING), card(Rank.QUEEN), card(Rank.ACE)))); // 21, not bust
        assertTrue(BlackjackRules.isBust(List.of(card(Rank.KING), card(Rank.QUEEN), card(Rank.TWO)))); // 22, bust
        assertFalse(BlackjackRules.isBust(List.of(card(Rank.KING), card(Rank.QUEEN)))); // 20
    }

    // --- natural blackjack detection ---

    @Test
    void aceAndTenValueCardWithExactlyTwoCardsIsNaturalBlackjack() {
        assertTrue(BlackjackRules.isNaturalBlackjack(List.of(card(Rank.ACE), card(Rank.KING))));
        assertTrue(BlackjackRules.isNaturalBlackjack(List.of(card(Rank.QUEEN), card(Rank.ACE))));
        assertTrue(BlackjackRules.isNaturalBlackjack(List.of(card(Rank.ACE), card(Rank.TEN))));
    }

    @Test
    void naturalBlackjackRequiresExactlyTwoCards() {
        // 7 + 7 + 7 = 21 with three cards is not a natural blackjack.
        List<Card> threeCardTwentyOne = List.of(card(Rank.SEVEN), card(Rank.SEVEN), card(Rank.SEVEN));
        assertEquals(21, BlackjackRules.handValue(threeCardTwentyOne));
        assertFalse(BlackjackRules.isNaturalBlackjack(threeCardTwentyOne));

        // Ace + 6 + 4 = 21 across three cards is also not a natural blackjack.
        List<Card> threeCardAceHand = List.of(card(Rank.ACE), card(Rank.SIX), card(Rank.FOUR));
        assertEquals(21, BlackjackRules.handValue(threeCardAceHand));
        assertFalse(BlackjackRules.isNaturalBlackjack(threeCardAceHand));
    }

    @Test
    void twentyOneWithoutAceIsNotNaturalBlackjack() {
        assertFalse(BlackjackRules.isNaturalBlackjack(List.of(card(Rank.TEN), card(Rank.JACK))));
    }

    @Test
    void naturalBlackjackRejectsNullOrWrongSizedHands() {
        assertFalse(BlackjackRules.isNaturalBlackjack(null));
        assertFalse(BlackjackRules.isNaturalBlackjack(List.of(card(Rank.ACE))));
    }

    // --- dealer hit/stand decisions: hard 17 always stands, soft 17 per the hits-soft-17 setting ---

    private static List<Card> hand(Rank... ranks) {
        List<Card> cards = new java.util.ArrayList<>();
        for (Rank rank : ranks) {
            cards.add(card(rank));
        }
        return cards;
    }

    @Test
    void hardSeventeenAlwaysStandsWhicheverTheSetting() {
        for (boolean hitsSoft17 : new boolean[] {false, true}) {
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.TEN, Rank.SEVEN), hitsSoft17));
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.NINE, Rank.EIGHT), hitsSoft17));
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.FIVE, Rank.FIVE, Rank.SEVEN), hitsSoft17));
            // an Ace that has to count as 1 makes the 17 hard: A + 6 + K
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.SIX, Rank.KING), hitsSoft17));
        }
    }

    @Test
    void softSeventeenStandsWhenTheSettingIsOff() {
        assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.SIX), false));
        assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.TWO, Rank.FOUR), false));
    }

    @Test
    void softSeventeenHitsWhenTheSettingIsOn() {
        assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.SIX), true));
        assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.SIX, Rank.ACE), true));
        assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.TWO, Rank.FOUR), true));
    }

    @Test
    void sixteenAndBelowAlwaysHit() {
        for (boolean hitsSoft17 : new boolean[] {false, true}) {
            assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.TEN, Rank.SIX), hitsSoft17));
            assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.FIVE), hitsSoft17), "soft 16");
            assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.TWO, Rank.TWO), hitsSoft17));
            assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE), hitsSoft17), "two Aces are a soft 12");
            assertTrue(BlackjackRules.dealerShouldHit(hand(), hitsSoft17), "an empty hand counts 0");
        }
    }

    @Test
    void eighteenAndAboveAlwaysStand() {
        for (boolean hitsSoft17 : new boolean[] {false, true}) {
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.TEN, Rank.EIGHT), hitsSoft17));
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.SEVEN), hitsSoft17), "soft 18");
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.KING), hitsSoft17), "blackjack");
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.TEN, Rank.FIVE, Rank.SIX), hitsSoft17), "hard 21");
            assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.TEN, Rank.SIX, Rank.NINE), hitsSoft17), "bust");
        }
    }

    @Test
    void multiAceHandsAreSoftOnlyWhileAnAceStillCountsEleven() {
        // A + A + 5: one Ace as 11, the other as 1 -> soft 17
        assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE, Rank.FIVE), false));
        assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE, Rank.FIVE), true));
        // A + A + A + 4: soft 17 again
        assertTrue(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE, Rank.ACE, Rank.FOUR), true));
        // A + A + 5 + K: every Ace has to count 1 -> hard 17, stands even when on
        assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE, Rank.FIVE, Rank.KING), true));
        // A + A + 6: soft 18 stands either way
        assertFalse(BlackjackRules.dealerShouldHit(hand(Rank.ACE, Rank.ACE, Rank.SIX), true));
    }

    // --- payout outcome classification / multipliers ---

    @Test
    void naturalBlackjackPaysTwoAndAHalfTimes() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)),
            List.of(card(Rank.NINE), card(Rank.EIGHT))
        );
        assertEquals(BlackjackOutcome.BLACKJACK, outcome);
        assertEquals(2.5, outcome.getMultiplier());
    }

    @Test
    void regularWinPaysTwoTimes() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.TEN), card(Rank.NINE)), // 19
            List.of(card(Rank.TEN), card(Rank.EIGHT)) // 18
        );
        assertEquals(BlackjackOutcome.WIN, outcome);
        assertEquals(2.0, outcome.getMultiplier());
    }

    @Test
    void winByDealerBustPaysTwoTimesEvenWithLowerPlayerTotal() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.TEN), card(Rank.TWO)), // 12
            List.of(card(Rank.TEN), card(Rank.QUEEN), card(Rank.TWO)) // 22, bust
        );
        assertEquals(BlackjackOutcome.WIN, outcome);
    }

    @Test
    void bothPlayerAndDealerNaturalBlackjackPushes() {
        // Standard blackjack rules: when both the player and dealer have a
        // natural blackjack, neither beats the other -- the main wager
        // pushes (refunded, not paid 3:2). This is also what makes
        // insurance/even-money settlement coherent: even-money is a
        // substitute for the push you'd otherwise get here.
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)), // player natural
            List.of(card(Rank.ACE), card(Rank.QUEEN)) // dealer also natural
        );
        assertEquals(BlackjackOutcome.PUSH, outcome);
        assertEquals(1.0, outcome.getMultiplier());
    }

    @Test
    void playerNaturalBeatsNonNaturalDealerHandStillPaysBlackjack() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)), // player natural
            List.of(card(Rank.TEN), card(Rank.NINE)) // dealer 19, not natural
        );
        assertEquals(BlackjackOutcome.BLACKJACK, outcome);
        assertEquals(2.5, outcome.getMultiplier());
    }

    @Test
    void pushRefundsWithMultiplierOfOne() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.TEN), card(Rank.NINE)), // 19
            List.of(card(Rank.TEN), card(Rank.NINE)) // 19
        );
        assertEquals(BlackjackOutcome.PUSH, outcome);
        assertEquals(1.0, outcome.getMultiplier());
    }

    @Test
    void lossPaysNothing() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.TEN), card(Rank.EIGHT)), // 18
            List.of(card(Rank.TEN), card(Rank.NINE)) // 19
        );
        assertEquals(BlackjackOutcome.LOSS, outcome);
        assertEquals(0.0, outcome.getMultiplier());
    }

    @Test
    void playerBustLosesEvenIfDealerAlsoBusts() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.TEN), card(Rank.QUEEN), card(Rank.TWO)), // 22, bust
            List.of(card(Rank.TEN), card(Rank.QUEEN), card(Rank.THREE)) // 23, bust
        );
        assertEquals(BlackjackOutcome.BUST, outcome);
        assertEquals(0.0, outcome.getMultiplier());
    }

    // --- localized card names can never affect hand totals ---

    @Test
    void handValueDependsOnlyOnRankNeverOnSuitOrCardIdentity() {
        // Same ranks, different suits (a stand-in for "different locale
        // rendering") must produce identical totals -- the domain model
        // carries no display strings for rules to accidentally read.
        List<Card> hearts = List.of(new Card(Suit.HEARTS, Rank.KING), new Card(Suit.HEARTS, Rank.ACE));
        List<Card> spades = List.of(new Card(Suit.SPADES, Rank.KING), new Card(Suit.SPADES, Rank.ACE));
        assertEquals(BlackjackRules.handValue(hearts), BlackjackRules.handValue(spades));
        assertEquals(BlackjackRules.isNaturalBlackjack(hearts), BlackjackRules.isNaturalBlackjack(spades));
    }

    // --- 3-arg classify: split-21-is-blackjack scoping (eligibleForNaturalBlackjack) ---

    @Test
    void twoArgClassifyIsAThinWrapperAlwaysEligible() {
        List<Card> playerNatural = List.of(card(Rank.ACE), card(Rank.KING));
        List<Card> dealerHand = List.of(card(Rank.TEN), card(Rank.NINE));
        assertEquals(BlackjackRules.classify(playerNatural, dealerHand), BlackjackRules.classify(playerNatural, dealerHand, true));
    }

    @Test
    void ineligibleTwoCard21PaysOrdinaryWinNotBlackjack() {
        // A split hand's two-card 21 with split-21-is-blackjack disabled
        // (eligibleForNaturalBlackjack=false) must never pay 3:2.
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)),
            List.of(card(Rank.TEN), card(Rank.NINE)), // dealer 19, not natural
            false
        );
        assertEquals(BlackjackOutcome.WIN, outcome);
    }

    @Test
    void eligibleTwoCard21PaysBlackjack() {
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)),
            List.of(card(Rank.TEN), card(Rank.NINE)),
            true
        );
        assertEquals(BlackjackOutcome.BLACKJACK, outcome);
    }

    @Test
    void threeCard21NeverPaysBlackjackEvenWhenEligible() {
        // isNaturalBlackjack itself requires exactly two cards -- classify's
        // eligibleForNaturalBlackjack flag can never make a 3+-card 21 pay
        // BLACKJACK, since it never even qualifies as a natural in the
        // first place.
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.SEVEN), card(Rank.FOUR), card(Rank.TEN)), // 21 via a Hit
            List.of(card(Rank.TEN), card(Rank.NINE)),
            true
        );
        assertEquals(BlackjackOutcome.WIN, outcome);
    }

    @Test
    void ineligibleNaturalAgainstDealerNaturalStillPushes() {
        // Even when the player's own 21 isn't eligible for BLACKJACK, a
        // dealer natural blackjack still pushes against theirs by ordinary
        // 21-vs-21 comparison (WIN branch's tie -> PUSH), not a loss.
        BlackjackOutcome outcome = BlackjackRules.classify(
            List.of(card(Rank.ACE), card(Rank.KING)),
            List.of(card(Rank.ACE), card(Rank.QUEEN)),
            false
        );
        assertEquals(BlackjackOutcome.PUSH, outcome);
    }
}
