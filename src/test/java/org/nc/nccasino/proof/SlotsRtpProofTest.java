package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Slots.SlotsMath;
import org.nc.nccasino.games.Slots.SlotsOutcome;
import org.nc.nccasino.games.Slots.SlotsPaylineCatalog;
import org.nc.nccasino.games.Slots.SlotsPaytable;
import org.nc.nccasino.games.Slots.SlotsRandomSource;
import org.nc.nccasino.games.Slots.SlotsReelStrip;
import org.nc.nccasino.games.Slots.SlotsSpinGenerator;
import org.nc.nccasino.games.Slots.SlotsSymbol;
import org.nc.nccasino.games.Slots.SlotsVariance;

/**
 * Slots RTP re-derived from the real reel strips (SlotsReelStrip.forReel), the
 * real payline catalog, the real line evaluator (SlotsMath.evaluateLine) and the
 * real paytable. Reels stop independently and uniformly over 100 stops
 * (SlotsSpinGenerator), so each line's expected multiplier is an exact sum over
 * every symbol sequence on that line weighted by the per-reel cell
 * probabilities. Return per unit staked = mean over active lines. A Monte
 * Carlo run of the real spin generator plus the real probabilistic-rounding
 * payout cross-checks it.
 */
class SlotsRtpProofTest {

    private static double exactReturn(int columns, int rows, int lines, double edge, SlotsVariance variance) {
        SlotsPaytable paytable = SlotsPaytable.forConfig(columns, edge, variance);
        SlotsSymbol[] symbols = SlotsSymbol.values();
        List<SlotsPaylineCatalog.Line> active = SlotsPaylineCatalog.active(columns, rows, lines);
        double total = 0.0;
        for (SlotsPaylineCatalog.Line line : active) {
            int[] lineRows = line.rows();
            double[][] p = new double[columns][symbols.length];
            for (int c = 0; c < columns; c++) {
                SlotsReelStrip strip = SlotsReelStrip.forReel(variance, c);
                for (int s = 0; s < SlotsReelStrip.SIZE; s++) {
                    p[c][strip.window(s, rows)[lineRows[c]].ordinal()] += 1.0 / SlotsReelStrip.SIZE;
                }
            }
            int combos = (int) Math.pow(symbols.length, columns);
            double expected = 0.0;
            for (int code = 0; code < combos; code++) {
                SlotsSymbol[][] grid = new SlotsSymbol[rows][columns];
                for (SlotsSymbol[] row : grid) {
                    java.util.Arrays.fill(row, SlotsSymbol.SEEDS);
                }
                double prob = 1.0;
                int rest = code;
                for (int c = 0; c < columns; c++) {
                    int sym = rest % symbols.length;
                    rest /= symbols.length;
                    prob *= p[c][sym];
                    grid[lineRows[c]][c] = symbols[sym];
                }
                if (prob == 0.0) {
                    continue;
                }
                SlotsMath.CatalogLineResult r = SlotsMath.evaluateLine(new SlotsOutcome(grid), line, paytable);
                if (r.winning()) {
                    expected += prob * r.multiplier();
                }
            }
            total += expected;
        }
        return total / active.size();
    }

    @Test
    void exactLineReturnEqualsOneMinusEdgeForTheDefaultLayoutAndEveryVariance() {
        StringBuilder out = new StringBuilder("RTP exact (5 reels x 3 rows x 5 lines):\n");
        double worst = 0.0;
        for (double edge : new double[] {0.01, 0.03, 0.06}) {
            for (SlotsVariance v : SlotsVariance.values()) {
                double rtp = exactReturn(5, 3, 5, edge, v);
                worst = Math.max(worst, Math.abs(rtp - (1.0 - edge)));
                out.append(String.format("  edge %.2f %-11s %.15f%n", edge, v, rtp));
            }
        }
        double big = exactReturn(7, 5, 9, 0.03, SlotsVariance.BALANCED);
        out.append(String.format("  7r x 5 rows x 9 lines BALANCED edge 0.03: %.15f%n", big));
        worst = Math.max(worst, Math.abs(big - 0.97));
        double small = exactReturn(3, 1, 1, 0.03, SlotsVariance.HIGH_ROLLER);
        out.append(String.format("  3r x 1 row x 1 line HIGH_ROLLER edge 0.03: %.15f%n", small));
        worst = Math.max(worst, Math.abs(small - 0.97));
        System.out.print(out);
        System.out.println("  largest |return - (1-edge)| = " + worst);
        assertTrue(worst < 1e-12, "line-level return differs from 1-edge by " + worst + "\n" + out);
    }

    @Test
    void monteCarloOfTheRealSpinPathAgreesWithinItsConfidenceInterval() {
        int columns = 5, rows = 3, lines = 5;
        SlotsPaytable paytable = SlotsPaytable.forConfig(columns, SlotsPaytable.DEFAULT_HOUSE_EDGE, SlotsVariance.BALANCED);
        SplittableRandom random = new SplittableRandom(20261120L);
        SlotsRandomSource rng = random::nextInt;
        int spins = 4_000_000;
        long stakePerSpin = SlotsMath.totalBetForGeometry(1, rows, lines);
        double sum = 0, sumSq = 0;
        for (int i = 0; i < spins; i++) {
            SlotsOutcome outcome = SlotsSpinGenerator.generateFromStrips(columns, rows, rng, SlotsVariance.BALANCED).outcome();
            double ret = (double) SlotsMath.totalPayoutForGeometry(outcome, lines, 1, paytable, rng) / stakePerSpin;
            sum += ret;
            sumSq += ret * ret;
        }
        double mean = sum / spins;
        double sd = Math.sqrt(sumSq / spins - mean * mean);
        double half = 1.96 * sd / Math.sqrt(spins);
        System.out.printf("RTP Monte Carlo (5x3x5 BALANCED, 3%% edge, wager 1/line, %d spins, real generator + rounding):"
            + " %.6f +/- %.6f (95%%), sd/spin %.3f%n", spins, mean, half, sd);
        assertEquals(0.97, mean, half, "Monte Carlo RTP outside its 95% interval around 0.97");
    }
}
