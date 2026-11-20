package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.entities.Server;
import org.nc.nccasino.games.Baccarat.BaccaratClient.BetOption;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;
import org.nc.nccasino.payout.PendingPayout;

/** BA1 (final report item 4, Baccarat side). */
class BaccaratTeardownProofTest {

    @Test
    void ba1_teardownAfterTheCardsShowALossRefundsTheLostBets() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BaccaratTable t = new BaccaratTable(env);
            Player p = env.player("P", 1000);
            t.open(p);
            t.sit(p);
            t.bet(p, BetOption.BANKER, 100);
            t.bet(p, BetOption.PLAYERPAIR, 100);
            assertEquals(800, env.wallet.of(p), 0.001, "precondition: 200 staked");

            // Player 4+5 = natural 9, Banker 2+3 = 5; no pair. Both bets lose
            // the moment the fourth card is shown.
            List<Card> shoe = new ArrayList<>();
            shoe.add(new Card(Suit.SPADES, Rank.FOUR));
            shoe.add(new Card(Suit.SPADES, Rank.TWO));
            shoe.add(new Card(Suit.HEARTS, Rank.FIVE));
            shoe.add(new Card(Suit.HEARTS, Rank.THREE));
            for (int i = 0; i < 20; i++) {
                shoe.add(new Card(Suit.CLUBS, Rank.KING));
            }
            t.stackShoe(shoe);

            @SuppressWarnings("unchecked")
            List<Card> bankerHand = (List<Card>) BjBaccaratProofEnv.get(t.server, "bankerHand");
            assertTrue(t.advanceUntil(() -> bankerHand.size() == 2, 2000), "precondition: all four cards dealt");
            long shownAt = env.scheduler.now();
            env.scheduler.advance(10); // half a second with the natural on screen
            assertEquals(Server.GameState.RUNNING, t.state(), "precondition: hand still running");
            assertEquals(200, t.serverTotalOf(p), 0.001, "precondition: not yet settled");

            t.server.delete(); // /ncc reload, dealer rebuild, Citizens death...

            double queued = env.pending.getPending(p.getUniqueId()).stream().mapToDouble(PendingPayout::amount).sum();
            double returned = queued + env.wallet.totalDeposited().doubleValue();
            System.out.println("BA1: teardown " + (env.scheduler.now() - shownAt) + " ticks after the natural 9 was shown; returned "
                + returned + " (queued " + queued + ")");
            assertEquals(0.0, returned, 0.001,
                "BUG BA1: teardown after a visible Player natural 9 vs 5 returned " + returned
                    + " for 100 Banker + 100 Player Pair, both already lost on screen");
        }
    }
}
