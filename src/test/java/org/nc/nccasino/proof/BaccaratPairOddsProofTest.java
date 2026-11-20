package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Baccarat.BaccaratServer;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Deck;
import org.nc.nccasino.objects.Rank;

/**
 * B8: how often a card counter can bet the 12x pair bets with an edge.
 * Uses the real {@link Deck} and its cut card exactly as BaccaratServer
 * calls it ({@code shouldReshuffleBeforeRound(2)} before every hand), and
 * the real {@code BaccaratServer.shouldBankerDraw} third-card rule. The
 * card values (A=1, 2-9 face, tens/faces 0) are re-typed from the private
 * BaccaratServer.getCardValue. Before each hand the exact pair probability
 * is computed from the cards left in the real shoe: a side's two first
 * cards are exchangeable, so P(pair) = sum_r c_r(c_r - 1) / (N(N - 1)).
 */
class BaccaratPairOddsProofTest {

    static final Method BANKER_DRAW;

    static {
        try {
            BANKER_DRAW = BaccaratServer.class.getDeclaredMethod("shouldBankerDraw", int.class, int.class, Integer.class);
            BANKER_DRAW.setAccessible(true);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    static int value(Card c) {
        return switch (c.getRank()) {
            case ACE -> 1;
            case TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE -> c.getRank().ordinal() + 2;
            default -> 0;
        };
    }

    static boolean bankerDraws(int p, int b, Integer third) {
        try {
            return (Boolean) BANKER_DRAW.invoke(null, p, b, third);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** {hands, hands with an edge on at least one pair bet, sum of edges taken, units bet, profit} */
    static double[] shoes(int decks, int shoes) {
        Deck deck = new Deck(decks);
        @SuppressWarnings("unchecked")
        List<Card> cards = (List<Card>) BjBaccaratProofEnv.get(deck, "cards");
        double hands = 0, edgeHands = 0, edgeSum = 0, units = 0, profit = 0, firstHandReturn = 0;
        int[] count = new int[Rank.values().length];
        for (int s = 0; s < shoes; s++) {
            deck.resetDeck();
            boolean first = true;
            while (!deck.shouldReshuffleBeforeRound(2)) {
                java.util.Arrays.fill(count, 0);
                for (Card c : cards) {
                    count[c.getRank().ordinal()]++;
                }
                double n = cards.size();
                double pairs = 0;
                for (int k : count) {
                    pairs += (double) k * (k - 1);
                }
                double pPair = pairs / (n * (n - 1));
                double ev = 12 * pPair - 1; // per unit on one pair bet; Player and Banker pair are identical before the deal
                if (first) {
                    firstHandReturn += 12 * pPair;
                    first = false;
                }
                hands++;
                if (ev > 0) {
                    edgeHands++;
                    edgeSum += ev;
                    units += 2;
                    profit += 2 * ev;
                }
                // Deal the hand with the server's own order and rules.
                Card p1 = deck.dealCard(), b1 = deck.dealCard(), p2 = deck.dealCard(), b2 = deck.dealCard();
                int p = (value(p1) + value(p2)) % 10;
                int b = (value(b1) + value(b2)) % 10;
                if (p < 8 && b < 8) {
                    Integer third = null;
                    if (p <= 5) {
                        third = value(deck.dealCard());
                        p = (p + third) % 10;
                    }
                    if (bankerDraws(p, b, third)) {
                        deck.dealCard();
                    }
                }
            }
        }
        return new double[] {hands, edgeHands, edgeSum, units, profit, firstHandReturn / shoes};
    }

    static double[] parallel(int decks, int totalShoes) {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
        double[][] parts = new double[threads][];
        IntStream.range(0, threads).parallel().forEach(i -> parts[i] = shoes(decks, totalShoes / threads));
        double[] total = new double[6];
        for (double[] p : parts) {
            for (int i = 0; i < 5; i++) {
                total[i] += p[i];
            }
            total[5] += p[5] / threads;
        }
        return total;
    }

    @Test
    void b8_pairCountingEdgeIsRare() {
        double share8 = 0;
        for (int decks : new int[] {8, 6, 2}) {
            int shoes = decks == 8 ? 100_000 : 50_000;
            double[] t = parallel(decks, shoes);
            double share = t[1] / t[0];
            double se = Math.sqrt(share * (1 - share) / t[0]);
            if (decks == 8) {
                share8 = share;
            }
            System.out.printf("B8: %d decks, %,.0f hands in %,d shoes: fresh-shoe pair return %.2f%%; hands with an edge %.4f%% "
                    + "(95%% CI %.4f-%.4f%%, about 1 in %,.0f); average edge on those %.2f%%; profit per 100 hands watched "
                    + "betting 1 unit on each pair bet when positive: %.4f units%n",
                decks, t[0], shoes, t[5] * 100, share * 100, (share - 1.96 * se) * 100, (share + 1.96 * se) * 100,
                1 / share, t[1] == 0 ? 0 : t[2] / t[1] * 100, t[4] / t[0] * 100);
        }
        assertTrue(share8 > 0 && share8 < 0.001,
            "B8 claim: at the default 8 decks an edge exists on only ~0.026% of hands; measured " + share8 * 100 + "%");
    }
}
