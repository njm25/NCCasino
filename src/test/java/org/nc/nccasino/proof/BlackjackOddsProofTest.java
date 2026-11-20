package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Blackjack.BlackjackHandValue;
import org.nc.nccasino.games.Blackjack.BlackjackOutcome;
import org.nc.nccasino.games.Blackjack.BlackjackRules;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Deck;
import org.nc.nccasino.objects.Rank;

/**
 * B7 / item 11: the player's edge at several {@code stand-on-17} values,
 * by Monte Carlo through the plugin's own classes: the real 6-deck
 * {@link Deck} with its cut card ({@code shouldReshuffleBeforeRound(2)},
 * as the controller calls it for one player), {@link BlackjackRules}
 * for hand values, naturals, the dealer's draw ({@code dealerShouldHit},
 * rolled at every 17 exactly as BlackjackInventory does) and
 * {@code classify} with the {@link BlackjackOutcome} multipliers.
 *
 * <p>What is modelled here, not run through the controller: the round's
 * sequencing (deal, US-style peek on Ace/ten up-card, splits by same rank,
 * resplits incl. aces up to 8 hands, split aces one card, double on any
 * two cards and after split, no insurance), mirroring the default
 * settings read in BlackjackInventory's constructor. Two players are run:
 * a fixed textbook 4-8 deck basic strategy (dealer stands soft 17, DAS),
 * and a setting-aware strategy (see {@link Strategy}) written in this test,
 * which re-derives hit/stand/double/split from infinite-deck expected value
 * for each stand-on-17 value. The setting-aware player is what an informed
 * player would use and is what the audit's figures assume.
 */
class BlackjackOddsProofTest {

    record Result(int setting, long rounds, double mean, double ci95) {
    }

    @Test
    void b7_standOn17AppliesToHard17AndGivesThePlayerTheEdge() {
        int[] settings = {100, 95, 90, 87, 85, 80, 50, 0};
        long[] rounds = {40_000_000L, 20_000_000L, 20_000_000L, 20_000_000L, 20_000_000L, 20_000_000L, 20_000_000L, 40_000_000L};
        // The hard-17 point itself, from the real rule: a hard 17 (10+7) is hit when the roll fails.
        List<Card> hard17 = List.of(new Card(org.nc.nccasino.objects.Suit.SPADES, Rank.TEN),
            new Card(org.nc.nccasino.objects.Suit.SPADES, Rank.SEVEN));
        boolean hitsHard17AtZero = BlackjackRules.dealerShouldHit(BlackjackRules.handValue(hard17), 0, 50.0);
        System.out.println("B7: dealerShouldHit(hard 17 = 10+7, stand-on-17=0) = " + hitsHard17AtZero
            + "; the method only receives the total, so soft and hard 17 are treated alike");

        for (int setting : new int[] {100, 0}) {
            Result r = simulate(setting, 20_000_000L, false);
            System.out.printf("B7: fixed S17 basic strategy, stand-on-17=%3d: %+.3f%% +/- %.3f%% (95%%), %,d rounds%n",
                r.setting(), r.mean() * 100, r.ci95() * 100, r.rounds());
        }
        List<Result> results = new ArrayList<>();
        for (int i = 0; i < settings.length; i++) {
            results.add(simulate(settings[i], rounds[i], true));
        }
        for (Result r : results) {
            System.out.printf("B7: setting-aware strategy, stand-on-17=%3d: player result per opening unit %+.3f%% +/- %.3f%% (95%%), %,d rounds%n",
                r.setting(), r.mean() * 100, r.ci95() * 100, r.rounds());
        }
        Result at100 = results.get(0);
        Result at0 = results.get(results.size() - 1);
        assertTrue(hitsHard17AtZero, "the dealer hits a hard 17 at stand-on-17=0");
        assertTrue(at100.mean() < 0, "precondition: the default (100) favours the house, got " + at100.mean());
        assertTrue(at0.mean() - at0.ci95() > 0.05,
            "B7 claim: at stand-on-17=0 the player has an edge of about +6.4%, measured "
                + String.format("%+.3f%% +/- %.3f%%", at0.mean() * 100, at0.ci95() * 100));
    }

    static Result simulate(int standOn17, long totalRounds, boolean adaptive) {
        Strategy strategy = adaptive ? new Strategy(standOn17) : null;
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        long per = totalRounds / threads;
        double[][] parts = new double[threads][];
        IntStream.range(0, threads).parallel().forEach(i -> parts[i] = run(standOn17, per, strategy));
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
        return new Result(standOn17, n, mean, 1.96 * Math.sqrt(var / n));
    }

    private static final class Hand {
        final List<Card> cards = new ArrayList<>(6);
        double bet = 1.0;
        boolean fromSplit;
        boolean splitAces;
    }

    static double[] run(int standOn17, long rounds, Strategy strategy) {
        Deck deck = new Deck(6);
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double sum = 0;
        double sumSq = 0;
        for (long r = 0; r < rounds; r++) {
            if (deck.shouldReshuffleBeforeRound(2)) {
                deck.resetDeck();
            }
            double result = round(deck, standOn17, rnd, strategy);
            sum += result;
            sumSq += result * result;
        }
        return new double[] {sum, sumSq, rounds};
    }

    static double round(Deck deck, int standOn17, ThreadLocalRandom rnd, Strategy strategy) {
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
                if (pair && hands.size() < 8 && (strategy == null ? shouldSplit(hand.cards.get(0).getRank(), upIdx)
                    : strategy.split(BlackjackRules.rankValue(hand.cards.get(0).getRank()), up))) {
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
                boolean hasAce = false;
                for (Card c : hand.cards) {
                    hasAce |= c.getRank() == Rank.ACE;
                }
                char move = strategy != null ? strategy.move(value.getHardTotal(), hasAce, two, up)
                    : soft ? soft(total, upIdx) : hard(total, upIdx);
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
            while (BlackjackRules.dealerShouldHit(BlackjackRules.handValue(dealer), standOn17, rnd.nextDouble() * 100)) {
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

    /**
     * A setting-aware player: for each dealer up-card it picks stand / hit /
     * double / split by infinite-deck expected value against the dealer's
     * final-total distribution under THIS stand-on-17 value (the dealer hits
     * any 17, hard or soft, with probability 1 - setting/100, as
     * dealerShouldHit does), conditioned on the dealer not holding a natural
     * (peek). Splits compare against two one-card hands (no resplit value).
     */
    static final class Strategy {
        final double hit17;
        final double[] p = new double[11];
        final double[][] dealer = new double[11][]; // [up] -> P(17,18,19,20,21,bust)
        final java.util.Map<Long, Double> memo = new java.util.HashMap<>();
        final char[][][][] moves = new char[11][32][2][2];
        final boolean[][] splits = new boolean[11][11];

        Strategy(int standOn17) {
            hit17 = 1.0 - standOn17 / 100.0;
            for (int v = 1; v <= 9; v++) {
                p[v] = 1.0 / 13;
            }
            p[10] = 4.0 / 13;
            for (int up = 1; up <= 10; up++) {
                double[] dist = new double[6];
                double norm = 0;
                for (int hole = 1; hole <= 10; hole++) {
                    if (!((up == 1 && hole == 10) || (up == 10 && hole == 1))) {
                        norm += p[hole];
                    }
                }
                for (int hole = 1; hole <= 10; hole++) {
                    if (!((up == 1 && hole == 10) || (up == 10 && hole == 1))) {
                        dealerFrom(up + hole, up == 1 || hole == 1, p[hole] / norm, dist);
                    }
                }
                dealer[up] = dist;
            }
            for (int up = 1; up <= 10; up++) {
                for (int hard = 2; hard <= 31; hard++) {
                    for (int ace = 0; ace < 2; ace++) {
                        for (int two = 0; two < 2; two++) {
                            moves[up][hard][ace][two] = best(hard, ace == 1, two == 1, up);
                        }
                    }
                }
                for (int r = 1; r <= 10; r++) {
                    double noSplit = Math.max(Math.max(stand(r + r, r == 1, up), hit(r + r, r == 1, up)), dbl(r + r, r == 1, up));
                    double one = 0;
                    for (int c = 1; c <= 10; c++) {
                        boolean ace = r == 1 || c == 1;
                        one += p[c] * (r == 1 ? stand(r + c, ace, up)
                            : Math.max(Math.max(stand(r + c, ace, up), hit(r + c, ace, up)), dbl(r + c, ace, up)));
                    }
                    splits[up][r] = 2 * one > noSplit;
                }
            }
        }

        private void dealerFrom(int hard, boolean ace, double prob, double[] dist) {
            int best = bestTotal(hard, ace);
            if (best > 21) {
                dist[5] += prob;
                return;
            }
            double hitProb = best < 17 ? 1.0 : best == 17 ? hit17 : 0.0;
            if (hitProb < 1.0) {
                dist[best - 17] += prob * (1.0 - hitProb);
            }
            if (hitProb > 0.0) {
                for (int c = 1; c <= 10; c++) {
                    dealerFrom(hard + c, ace || c == 1, prob * hitProb * p[c], dist);
                }
            }
        }

        static int bestTotal(int hard, boolean ace) {
            return ace && hard + 10 <= 21 ? hard + 10 : hard;
        }

        double stand(int hard, boolean ace, int up) {
            int t = bestTotal(hard, ace);
            if (t > 21) {
                return -1;
            }
            double[] d = dealer[up];
            double ev = d[5];
            for (int i = 0; i < 5; i++) {
                int dt = 17 + i;
                ev += t > dt ? d[i] : t < dt ? -d[i] : 0;
            }
            return ev;
        }

        double hit(int hard, boolean ace, int up) {
            long key = ((long) up * 64 + hard) * 2 + (ace ? 1 : 0);
            Double cached = memo.get(key);
            if (cached != null) {
                return cached;
            }
            double ev = 0;
            for (int c = 1; c <= 10; c++) {
                int h = hard + c;
                boolean a = ace || c == 1;
                ev += p[c] * (h > 21 ? -1 : Math.max(stand(h, a, up), hit(h, a, up)));
            }
            memo.put(key, ev);
            return ev;
        }

        double dbl(int hard, boolean ace, int up) {
            double ev = 0;
            for (int c = 1; c <= 10; c++) {
                ev += p[c] * stand(hard + c, ace || c == 1, up);
            }
            return 2 * ev;
        }

        char best(int hard, boolean ace, boolean two, int up) {
            if (hard > 21) {
                return 'S';
            }
            double s = stand(hard, ace, up);
            double h = hit(hard, ace, up);
            double d = two ? dbl(hard, ace, up) : Double.NEGATIVE_INFINITY;
            if (d > s && d > h) {
                return 'D';
            }
            return h > s ? 'H' : 'S';
        }

        char move(int hard, boolean ace, boolean two, int up) {
            return moves[up][Math.min(hard, 31)][ace ? 1 : 0][two ? 1 : 0];
        }

        boolean split(int rankValue, int up) {
            return splits[up][rankValue];
        }
    }
}
