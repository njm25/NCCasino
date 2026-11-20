package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.entities.Server;
import org.nc.nccasino.games.Baccarat.BaccaratClient.BetOption;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/** BA4: Rebet charges a player who is no longer seated. */
class BaccaratRebetProofTest {

    static void bankerLoses(BaccaratTable t) {
        List<Card> shoe = new ArrayList<>();
        shoe.add(new Card(Suit.SPADES, Rank.FOUR));
        shoe.add(new Card(Suit.SPADES, Rank.TWO));
        shoe.add(new Card(Suit.HEARTS, Rank.FIVE));
        shoe.add(new Card(Suit.HEARTS, Rank.THREE));
        for (int i = 0; i < 40; i++) {
            shoe.add(new Card(Suit.CLUBS, Rank.KING));
        }
        t.stackShoe(shoe);
    }

    @SuppressWarnings("unchecked")
    static boolean seated(BaccaratTable t, Player p) {
        return ((Map<Integer, UUID>) BjBaccaratProofEnv.get(t.server, "seatMap")).containsValue(p.getUniqueId());
    }

    /** The super-audit's path: stand up in the gap between the result and the next countdown. */
    @Test
    void ba4_standingUpBetweenResultAndNextCountdownStillGetsCharged() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BaccaratTable t = new BaccaratTable(env);
            Player p = env.player("P", 1000);
            t.open(p);
            t.sit(p);
            t.click(p, BaccaratTable.REBET);
            assertTrue(t.client(p).rebetEnabled, "precondition: Rebet on");
            t.bet(p, BetOption.BANKER, 10);
            bankerLoses(t);

            assertTrue(t.advanceUntil(() -> t.state() == Server.GameState.RUNNING && t.serverTotalOf(p) == 0
                && ((List<?>) BjBaccaratProofEnv.get(t.server, "bankerHand")).size() >= 2, 2000), "precondition: hand settled");
            assertEquals(990, env.wallet.of(p), 0.001, "precondition: the 10 on Banker lost");
            env.scheduler.advance(40); // two seconds after the result
            assertEquals(Server.GameState.RUNNING, t.state(), "precondition: still in the post-result gap");

            t.clickSeatOf(p, 37); // stand up
            assertFalse(seated(t, p), "precondition: the player is no longer seated");
            assertEquals(990, env.wallet.of(p), 0.001, "precondition: standing up took nothing");

            assertTrue(t.advanceUntil(() -> t.state() == Server.GameState.WAITING, 200), "precondition: next countdown started");
            env.scheduler.advance(1);
            double charged = 990 - env.wallet.of(p);
            assertEquals(0.0, charged, 0.001,
                "BUG BA4: Rebet charged " + charged + " to a player who had stood up (seated=" + seated(t, p)
                    + ", server now holds " + t.serverTotalOf(p) + " on " + t.serverBetsOf(p).keySet() + ")");
        }
    }

    /** Review 11's own steps: standing up during the countdown. The super-audit says this is harmless. */
    @Test
    void ba4_reviewStepsStandingUpDuringTheCountdownIsNotCharged() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BaccaratTable t = new BaccaratTable(env);
            Player p = env.player("P", 1000);
            t.open(p);
            t.sit(p);
            t.click(p, BaccaratTable.REBET);
            t.bet(p, BetOption.BANKER, 10);
            bankerLoses(t);
            env.scheduler.advance(100); // countdown running
            t.clickSeatOf(p, 37); // stand up during the countdown: refunded
            assertEquals(1000, env.wallet.of(p), 0.001, "precondition: standing up refunded the 10");

            // Let that (empty) hand finish and the next countdown begin.
            assertTrue(t.advanceUntil(() -> t.state() == Server.GameState.RUNNING, 2000), "precondition: hand dealt");
            assertTrue(t.advanceUntil(() -> t.state() == Server.GameState.WAITING, 400), "precondition: next countdown");
            env.scheduler.advance(1);
            assertEquals(1000, env.wallet.of(p), 0.001,
                "review 11's sequence charged " + (1000 - env.wallet.of(p)));
            assertFalse(t.client(p).rebetEnabled, "Rebet switched itself off (nothing to rebet)");
        }
    }
}
