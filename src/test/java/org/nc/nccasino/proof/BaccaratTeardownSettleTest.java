package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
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
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.SessionRegistry;

/**
 * The rest of the BA1 fix: a Baccarat table torn down mid-hand refunds only
 * before the fourth card, plays the hand out after it, and moves each bet and
 * each LIMITED reservation exactly once.
 */
class BaccaratTeardownSettleTest {

    private static final BigDecimal FUNDING = new BigDecimal("1000");

    @Test
    void teardownBeforeTheFourthCardRefundsTheStake() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            env.limitedBudget(BaccaratTable.NAME, 1000);
            BaccaratTable t = new BaccaratTable(env);
            Player p = env.player("P", 1000);
            t.open(p);
            t.sit(p);
            t.bet(p, BetOption.BANKER, 100);
            t.stackShoe(shoe(Rank.FOUR, Rank.TWO, Rank.FIVE, Rank.THREE));

            List<?> playerHand = (List<?>) BjBaccaratProofEnv.get(t.server, "playerHand");
            List<?> bankerHand = (List<?>) BjBaccaratProofEnv.get(t.server, "bankerHand");
            assertTrue(t.advanceUntil(() -> playerHand.size() == 2, 2000), "precondition: three cards dealt");
            assertEquals(1, bankerHand.size(), "precondition: the fourth card is not out yet");

            t.server.delete();
            env.scheduler.advance(400);

            assertEquals(100, queued(env, p), 0.001, "the undecided stake is refunded");
            assertEquals(0, env.wallet.totalDeposited().doubleValue(), 0.001, "and only through the pending store");
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(FUNDING), "the dealer gave the stake back");
            assertEquals(0, env.reserved(BaccaratTable.NAME).signum(), "the reservation is released");
        }
    }

    @Test
    void teardownAfterTheFourthCardPaysAWinExactlyOnce() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            env.limitedBudget(BaccaratTable.NAME, 1000);
            BaccaratTable t = new BaccaratTable(env);
            Player p = env.player("P", 1000);
            t.open(p);
            t.sit(p);
            t.bet(p, BetOption.PLAYER, 100);
            // Player 4+5 = natural 9, Banker 2+3 = 5.
            t.stackShoe(shoe(Rank.FOUR, Rank.TWO, Rank.FIVE, Rank.THREE));

            List<?> bankerHand = (List<?>) BjBaccaratProofEnv.get(t.server, "bankerHand");
            assertTrue(t.advanceUntil(() -> bankerHand.size() == 2, 2000), "precondition: all four cards dealt");
            assertEquals(100, t.serverTotalOf(p), 0.001, "precondition: not yet settled");

            t.server.delete();
            env.scheduler.advance(400);

            assertEquals(200, queued(env, p), 0.001, "the won bet is paid, not merely refunded, and once");
            assertEquals(1, env.pending.getPending(p.getUniqueId()).size(), "one pending record");
            assertEquals(0, env.wallet.totalDeposited().doubleValue(), 0.001, "nothing is paid a second way");
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(new BigDecimal("900")),
                "the dealer took 100 and paid 200 once, ledger " + env.ledger(BaccaratTable.NAME));
            assertEquals(0, env.reserved(BaccaratTable.NAME).signum(), "the reservation is settled");
        }
    }

    /**
     * Player 2+3 = 5 against Banker 2+4 = 6: the Banker leads on the four
     * cards shown, but the Player must draw. The teardown draws that card (a
     * 4, making 9) before paying, on the server-stop route, where the round's
     * own timers are not cancelled by the table.
     */
    @Test
    void teardownAfterTheFourthCardDrawsTheThirdCardBeforePaying() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            env.limitedBudget(BaccaratTable.NAME, 1000);
            BaccaratTable t = new BaccaratTable(env);
            Player onBanker = env.player("X", 1000);
            Player onPlayer = env.player("Y", 1000);
            t.open(onBanker);
            t.open(onPlayer);
            t.sit(onBanker);
            t.sit(onPlayer);
            t.bet(onBanker, BetOption.BANKER, 100);
            t.bet(onPlayer, BetOption.PLAYER, 100);
            t.stackShoe(shoe(Rank.TWO, Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FOUR));

            List<?> playerHand = (List<?>) BjBaccaratProofEnv.get(t.server, "playerHand");
            List<?> bankerHand = (List<?>) BjBaccaratProofEnv.get(t.server, "bankerHand");
            assertTrue(t.advanceUntil(() -> bankerHand.size() == 2, 2000), "precondition: all four cards dealt");
            assertEquals(Server.GameState.RUNNING, t.state(), "precondition: hand still running");

            SessionRegistry.terminatePlayerSession(onBanker.getUniqueId(), ExitReason.PLUGIN_DISABLE);
            assertEquals(3, playerHand.size(), "the Player hand drew its third card");
            assertEquals(2, bankerHand.size(), "a Banker 6 stands on a Player third card of 4");
            SessionRegistry.terminatePlayerSession(onPlayer.getUniqueId(), ExitReason.PLUGIN_DISABLE);
            env.scheduler.advance(400); // the round's own timers still run here

            assertEquals(0, queued(env, onBanker), 0.001, "Banker lost 6 to 9: nothing comes back");
            assertEquals(200, queued(env, onPlayer), 0.001, "Player won 9 to 6: paid once");
            assertEquals(0, env.wallet.totalDeposited().doubleValue(), 0.001, "the timers paid nothing on top");
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(FUNDING),
                "the dealer took 200 and paid 200, ledger " + env.ledger(BaccaratTable.NAME));
            assertEquals(0, env.reserved(BaccaratTable.NAME).signum(), "both reservations are settled");
        }
    }

    private static double queued(BjBaccaratProofEnv env, Player player) {
        return env.pending.getPending(player.getUniqueId()).stream().mapToDouble(PendingPayout::amount).sum();
    }

    /** {@code ranks} in deal order (Player, Banker, Player, Banker, third cards), then kings. */
    private static List<Card> shoe(Rank... ranks) {
        List<Card> shoe = new ArrayList<>();
        Suit[] suits = Suit.values();
        for (int i = 0; i < ranks.length; i++) {
            shoe.add(new Card(suits[i % suits.length], ranks[i]));
        }
        for (int i = 0; i < 20; i++) {
            shoe.add(new Card(Suit.CLUBS, Rank.KING));
        }
        return shoe;
    }
}
