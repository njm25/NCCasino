package org.nc.nccasino.games.Roulette;

import org.nc.nccasino.budget.Exposure;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.objects.Pair;

import java.util.ArrayList;
import java.util.List;

/**
 * What a Roulette table could owe one player, evaluated against every pocket
 * the wheel can land in.
 *
 * <h2>Why the whole portfolio, and why every result</h2>
 *
 * <p>Roulette bets are not independent. A player covering red, even, and the
 * first dozen wins all three at once on a 12, and the dealer owes the sum. Any
 * approximation -- the largest single bet, the sum of the best few, a
 * multiplier on the total stake -- is wrong in a way that is only discovered
 * when a real portfolio pays more than the dealer reserved.
 *
 * <p>So the worst case is computed the only way that is actually correct:
 * price the entire portfolio against all 37 results and take the maximum, using
 * the same {@link RoulettePayoutMath} a real spin settles with. 37 evaluations
 * of a handful of bets is trivial next to being wrong about money.
 *
 * <h2>What the dealer reserves (escrow model)</h2>
 *
 * <p>{@link #maxPossiblePayout} is the portfolio's real worst case, but it
 * nets hedges against each other: red and black cannot both win, so the
 * worst case of 100 on each is 200 gross on 200 staked, a net cost of 0. The
 * dealer's reservation must not lean on that, because an Undo of one leg
 * would otherwise leave the other leg uncovered. So the budget reserves each
 * bet's <em>own</em> largest net win, priced alone against all 37 pockets
 * with the same payout math, and adds them up ({@link #netWinReserve}): 35x
 * a straight-up bet, 2x a dozen or row bet, 1x an even-money bet. Undoing a
 * bet then always lowers the reservation by exactly that bet's own share.
 */
final class RouletteLiability {

    /** European single-zero wheel: pockets 0 through 36. */
    static final int POCKETS = 37;

    private RouletteLiability() {
    }

    /**
     * The largest total this portfolio could pay on any single spin.
     *
     * <p>Gross: it includes the returned stake, because that is what actually
     * has to leave the dealer at settlement.
     */
    static long maxPossiblePayout(List<Pair<String, Integer>> bets) {
        if (bets == null || bets.isEmpty()) {
            return 0L;
        }
        long worst = 0L;
        for (int result = 0; result < POCKETS; result++) {
            long payout = RoulettePayoutMath.evaluate(result, bets).totalPayout;
            if (payout > worst) {
                worst = payout;
            }
        }
        return worst;
    }

    /** Everything the player has staked on the table. */
    static long totalStake(List<Pair<String, Integer>> bets) {
        if (bets == null) {
            return 0L;
        }
        long total = 0L;
        for (Pair<String, Integer> bet : bets) {
            total += bet.getSecond();
        }
        return total;
    }

    /**
     * One bet's largest net win on any pocket, priced alone: its best gross
     * payout less its own stake, never below zero.
     */
    static long netWinOfBet(Pair<String, Integer> bet) {
        if (bet == null || bet.getSecond() == null) {
            return 0L;
        }
        long best = 0L;
        for (int result = 0; result < POCKETS; result++) {
            best = Math.max(best, RoulettePayoutMath.payoutFor(bet.getFirst(), bet.getSecond(), result));
        }
        return Math.max(0L, best - bet.getSecond());
    }

    /**
     * What the dealer reserves for this portfolio: the sum of every bet's own
     * largest net win, with no credit for hedges (see the class comment).
     */
    static long netWinReserve(List<Pair<String, Integer>> bets) {
        if (bets == null) {
            return 0L;
        }
        long total = 0L;
        for (Pair<String, Integer> bet : bets) {
            total += netWinOfBet(bet);
        }
        return total;
    }

    /**
     * This portfolio as the shared budget sees it: the whole stake, and a
     * gross ceiling of stake plus {@link #netWinReserve}, so the budget's net
     * figure ({@link Exposure#maxHouseLoss()}) is exactly the per-bet sum.
     */
    static Exposure exposureOf(List<Pair<String, Integer>> bets) {
        long stake = totalStake(bets);
        return Exposure.of(Money.of(stake), Money.of(stake + netWinReserve(bets)));
    }

    /**
     * The exposure the table would carry if {@code betType} were added at
     * {@code wagerAmount}.
     *
     * <p>Used to decide before taking the bet, so a bet that would push the
     * portfolio past what the dealer can cover is refused while the player
     * still has their money. The returned exposure is the whole updated
     * portfolio, not the increment; under the per-bet rule it is the old
     * reservation plus exactly the new bet's own net win.
     */
    static Exposure exposureAfterAdding(
        List<Pair<String, Integer>> currentBets, String betType, int wagerAmount) {

        List<Pair<String, Integer>> hypothetical =
            new ArrayList<>(currentBets == null ? List.of() : currentBets);
        hypothetical.add(new Pair<>(betType, wagerAmount));
        return exposureOf(hypothetical);
    }
}
