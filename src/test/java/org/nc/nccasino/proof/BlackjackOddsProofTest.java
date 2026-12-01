package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackHandValue;
import org.nc.nccasino.games.Blackjack.BlackjackOutcome;
import org.nc.nccasino.games.Blackjack.BlackjackRules;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Deck;
import org.nc.nccasino.objects.Rank;

/**
 * B7 / item 11: the dealer's 17 rule. The old {@code stand-on-17} percentage
 * also made the dealer hit a hard 17 and, at low values, gave the player an
 * edge of about +6%. It is replaced by the per-dealer {@code hits-soft-17}
 * switch: the dealer always stands on a hard 17 and, with the switch on,
 * hits a soft 17 only.
 *
 * <p>Monte Carlo through the plugin's own classes: the real 6-deck
 * {@link Deck} with its cut card ({@code shouldReshuffleBeforeRound(2)},
 * as the controller calls it for one player), {@link BlackjackRules}
 * for hand values, naturals, the dealer's draw ({@code dealerShouldHit},
 * the same call BlackjackInventory makes) and {@code classify} with the
 * {@link BlackjackOutcome} multipliers.
 *
 * <p>What is modelled here, not run through the controller: the round's
 * sequencing (deal, US-style peek on Ace/ten up-card, splits by same rank,
 * resplits incl. aces up to 8 hands, split aces one card, double on any
 * two cards and after split, no insurance), mirroring the default
 * settings read in BlackjackInventory's constructor. The player uses a
 * fixed textbook 4-8 deck basic strategy (dealer stands soft 17, DAS).
 */
class BlackjackOddsProofTest {

    record Result(boolean hitsSoft17, long rounds, double mean, double ci95) {
    }

    @Test
    void b7_noSettingMakesTheDealerHitAHard17OrGivesThePlayerTheEdge() {
        List<Card> hard17 = List.of(new Card(org.nc.nccasino.objects.Suit.SPADES, Rank.TEN),
            new Card(org.nc.nccasino.objects.Suit.SPADES, Rank.SEVEN));
        for (boolean hitsSoft17 : new boolean[] {false, true}) {
            assertFalse(BlackjackRules.dealerShouldHit(hard17, hitsSoft17), "the dealer hits a hard 17 (10+7) with hits-soft-17=" + hitsSoft17);
        }

        List<Result> results = new ArrayList<>();
        for (boolean hitsSoft17 : new boolean[] {false, true}) {
            Result r = simulate(hitsSoft17, 10_000_000L);
            results.add(r);
            System.out.printf("B7: basic strategy, hits-soft-17=%-5s: player result per opening unit %+.3f%% +/- %.3f%% (95%%), %,d rounds%n",
                r.hitsSoft17(), r.mean() * 100, r.ci95() * 100, r.rounds());
        }
        for (Result r : results) {
            assertTrue(r.mean() + r.ci95() < 0,
                "B7: with hits-soft-17=" + r.hitsSoft17() + " the house must keep the edge, measured "
                    + String.format("%+.3f%% +/- %.3f%%", r.mean() * 100, r.ci95() * 100));
        }
    }

    static Result simulate(boolean hitsSoft17, long totalRounds) {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        long per = totalRounds / threads;
        double[][] parts = new double[threads][];
        IntStream.range(0, threads).parallel().forEach(i -> parts[i] = run(hitsSoft17, per));
        double sum = 0;
        double sumSq = 0;
        long n = 0;
        for (double[] p : parts) {
            sum += p[0];
            sumSq += p[1];
            n += (long) p[2];
        }
        double mean = sum / n;
        double var = sumSq / n - mean * mean;
        return new Result(hitsSoft17, n, mean, 1.96 * Math.sqrt(var / n));
    }

    private static final class Hand {
        final List<Card> cards = new ArrayList<>(6);
        double bet = 1.0;
        boolean fromSplit;
        boolean splitAces;
    }

    static double[] run(boolean hitsSoft17, long rounds) {
        Deck deck = new Deck(6);
        double sum = 0;
        double sumSq = 0;
        for (long r = 0; r < rounds; r++) {
            if (deck.shouldReshuffleBeforeRound(2)) {
                deck.resetDeck();
            }
            double result = round(deck, hitsSoft17);
            sum += result;
            sumSq += result * result;
        }
        return new double[] {sum, sumSq, rounds};
    }

    static double round(Deck deck, boolean hitsSoft17) {
        Hand first = new Hand();
        List<Card> dealer = new ArrayList<>(6);
        first.cards.add(deck.dealCard());
        dealer.add(deck.dealCard());
        first.cards.add(deck.dealCard());
        dealer.add(deck.dealCard()); // the hole card is drawn in the initial deal (BlackjackInventory:7412)
        int up = BlackjackRules.rankValue(dealer.get(0).getRank()); // ace = 1
        int upIdx = up == 1 ? 11 : up;

        boolean dealerNatural = BlackjackRules.isNaturalBlackjack(dealer);
        boolean playerNatural = BlackjackRules.isNaturalBlackjack(first.cards);
        if (dealerNatural) { // peek: only the opening bet is at stake
            return playerNatural ? 0.0 : -1.0;
        }
        if (playerNatural) {
            return BlackjackOutcome.BLACKJACK.getMultiplier() - 1.0;
        }

        List<Hand> hands = new ArrayList<>(4);
        hands.add(first);
        for (int h = 0; h < hands.size(); h++) {
            Hand hand = hands.get(h);
            while (true) {
                if (hand.cards.size() == 1) {
                    hand.cards.add(deck.dealCard());
                }
                BlackjackHandValue value = BlackjackRules.evaluate(hand.cards);
                int total = value.getBestTotal();
                if (total >= 21) {
                    break;
                }
                boolean two = hand.cards.size() == 2;
                boolean pair = two && hand.cards.get(0).getRank() == hand.cards.get(1).getRank();
                if (pair && hands.size() < 8 && shouldSplit(hand.cards.get(0).getRank(), upIdx)) {
                    Hand sibling = new Hand();
                    sibling.bet = hand.bet;
                    sibling.fromSplit = true;
                    sibling.splitAces = hand.cards.get(0).getRank() == Rank.ACE;
                    sibling.cards.add(hand.cards.remove(1));
                    hand.fromSplit = true;
                    hand.splitAces = sibling.splitAces;
                    hands.add(sibling);
                    continue;
                }
                if (hand.splitAces && two) {
                    break; // split aces: one card, no hit/double (resplit handled above)
                }
                boolean soft = value.getBestTotal() != value.getHardTotal();
                char move = soft ? soft(total, upIdx) : hard(total, upIdx);
                if (move == 'D' && !two) {
                    move = (soft && total == 18) ? 'S' : 'H';
                }
                if (move == 'S') {
                    break;
                }
                hand.cards.add(deck.dealCard());
                if (move == 'D') {
                    hand.bet *= 2;
                    break;
                }
            }
        }

        boolean anyLive = false;
        for (Hand hand : hands) {
            anyLive |= !BlackjackRules.isBust(hand.cards);
        }
        if (anyLive) {
            while (BlackjackRules.dealerShouldHit(dealer, hitsSoft17)) {
                dealer.add(deck.dealCard());
            }
        }
        double net = 0;
        for (Hand hand : hands) {
            BlackjackOutcome outcome = BlackjackRules.classify(hand.cards, dealer, !hand.fromSplit);
            net += hand.bet * (outcome.getMultiplier() - 1.0);
        }
        return net;
    }

    static boolean shouldSplit(Rank rank, int up) {
        int v = BlackjackRules.rankValue(rank);
        return switch (v) {
            case 1, 8 -> true;
            case 10, 5 -> false;
            case 9 -> up != 7 && up != 10 && up != 11;
            case 7, 2, 3 -> up >= 2 && up <= 7;
            case 6 -> up >= 2 && up <= 6;
            case 4 -> up == 5 || up == 6;
            default -> false;
        };
    }

    static char hard(int t, int up) {
        if (t <= 8) return 'H';
        if (t == 9) return (up >= 3 && up <= 6) ? 'D' : 'H';
        if (t == 10) return up <= 9 ? 'D' : 'H';
        if (t == 11) return up <= 10 ? 'D' : 'H';
        if (t == 12) return (up >= 4 && up <= 6) ? 'S' : 'H';
        if (t <= 16) return up <= 6 ? 'S' : 'H';
        return 'S';
    }

    static char soft(int t, int up) {
        switch (t) {
            case 13, 14:
                return (up == 5 || up == 6) ? 'D' : 'H';
            case 15, 16:
                return (up >= 4 && up <= 6) ? 'D' : 'H';
            case 17:
                return (up >= 3 && up <= 6) ? 'D' : 'H';
            case 18:
                if (up >= 3 && up <= 6) return 'D';
                return (up == 2 || up == 7 || up == 8) ? 'S' : 'H';
            default:
                return t <= 12 ? 'H' : 'S';
        }
    }
}
