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

/**
 * B9 and BA2 (final report item 3). Two real Baccarat clients at one real
 * server; every action is a click on the client's own window.
 */
class BaccaratUndoAllProofTest {

    @Test
    void b9_anotherPlayersUndoAllMakesYourUndoAllDeleteYourBetWithoutRefund() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BaccaratTable t = new BaccaratTable(env);
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            t.open(a);
            t.open(b);
            t.sit(a);
            t.sit(b);

            t.bet(b, BetOption.PLAYER, 100);
            assertEquals(900, env.wallet.of(b), 0.001, "precondition: B paid 100 for the Player bet");
            assertEquals(100, t.serverTotalOf(b), 0.001, "precondition: the server holds B's 100");

            t.bet(a, BetOption.BANKER, 10);
            t.click(a, BaccaratTable.UNDO_ALL);
            assertEquals(1000, env.wallet.of(a), 0.001, "precondition: A's own Undo All refunded A");
            assertEquals(100, t.serverTotalOf(b), 0.001, "precondition: B's bet is still live on the server");
            assertEquals(Server.GameState.WAITING, t.state(), "precondition: still in the betting phase");

            t.click(b, BaccaratTable.UNDO_ALL);

            double refunded = env.wallet.of(b) - 900;
            assertEquals(0, t.serverTotalOf(b), 0.001, "B's Undo All did remove the bet on the server");
            assertEquals(100, refunded, 0.001,
                "BUG B9: B refunded " + refunded + " of 100 staked; the server dropped the bet (B's wallet "
                    + env.wallet.of(b) + ", was 1000 before betting)");
        }
    }

    @Test
    void b9_anotherPlayerStandingUpDoesTheSame() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BaccaratTable t = new BaccaratTable(env);
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            t.open(a);
            t.open(b);
            t.sit(a);
            t.sit(b);

            t.bet(b, BetOption.PLAYER, 100);
            t.bet(a, BetOption.BANKER, 10);
            t.clickSeatOf(a, 37); // A clicks their own chair: stands up, refunded
            assertEquals(1000, env.wallet.of(a), 0.001, "precondition: standing up refunded A");
            assertEquals(100, t.serverTotalOf(b), 0.001, "precondition: B's bet is still live");

            t.click(b, BaccaratTable.UNDO_ALL);

            double refunded = env.wallet.of(b) - 900;
            assertEquals(100, refunded, 0.001,
                "BUG B9 (chair-leave route): B refunded " + refunded + " of 100 staked; server now holds "
                    + t.serverTotalOf(b) + " for B");
        }
    }

    /**
     * BA2: after the zero broadcast, B's next bet rebuilds the LIMITED
     * reservation from the zeroed local totals and shrinks it below what the
     * server still holds for B. Then a third player is admitted against the
     * freed backing and a Player win pays more than the dealer holds.
     */
    @Test
    void ba2_zeroedTotalsShrinkALimitedDealersReservationUnderLiveBets() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            env.limitedBudget(BaccaratTable.NAME, 200);
            BaccaratTable t = new BaccaratTable(env);
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            Player c = env.player("C", 1000);
            t.open(a);
            t.open(b);
            t.open(c);
            t.sit(a);
            t.sit(b);
            t.sit(c);

            t.bet(b, BetOption.PLAYER, 100);
            // Escrow model (10c): the 100 stake is held aside and only the bet's
            // own net win (1x on Player) is reserved from the dealer's money.
            assertEquals(0, env.reserved(BaccaratTable.NAME).compareTo(new BigDecimal("100")),
                "precondition: 100 on Player reserves its 100 net win, got " + env.reserved(BaccaratTable.NAME));
            t.bet(a, BetOption.BANKER, 10);
            t.click(a, BaccaratTable.UNDO_ALL);
            assertEquals(1000, env.wallet.of(a), 0.001, "precondition: A refunded");

            t.bet(b, BetOption.PLAYER, 1);
            assertEquals(101, t.serverTotalOf(b), 0.001, "precondition: the server holds 101 on Player for B");
            BigDecimal reservedForB = env.reserved(BaccaratTable.NAME);

            // C is admitted against the backing B's reservation no longer claims.
            t.bet(c, BetOption.PLAYER, 100);
            boolean cAdmitted = t.serverTotalOf(c) == 100;

            // Player wins with a natural 9 against 5: P 4,5  B 2,3.
            List<Card> shoe = new ArrayList<>();
            shoe.add(new Card(Suit.SPADES, Rank.FOUR));
            shoe.add(new Card(Suit.SPADES, Rank.TWO));
            shoe.add(new Card(Suit.HEARTS, Rank.FIVE));
            shoe.add(new Card(Suit.HEARTS, Rank.THREE));
            for (int i = 0; i < 20; i++) {
                shoe.add(new Card(Suit.CLUBS, Rank.KING));
            }
            t.stackShoe(shoe);
            BigDecimal paidBefore = env.wallet.totalDeposited();
            BigDecimal stakesIn = env.wallet.totalWithdrawn();
            assertTrue(t.advanceUntil(() -> t.serverTotalOf(b) == 0 && t.state() == Server.GameState.RUNNING, 2000),
                "precondition: the hand was dealt and paid");
            BigDecimal paidOut = env.wallet.totalDeposited().subtract(paidBefore);
            BigDecimal dealerHeld = new BigDecimal("200").add(stakesIn).subtract(paidBefore);
            System.out.println("BA2: reservation after B's extra 1 = " + reservedForB
                + "; C admitted = " + cAdmitted + "; Player won, paid " + paidOut
                + " from a dealer that held " + dealerHeld + "; ledger now " + env.ledger(BaccaratTable.NAME)
                + "; shortfalls " + env.budget.store().shortfalls(BaccaratTable.NAME));

            assertTrue(reservedForB.compareTo(new BigDecimal("101")) >= 0,
                "BUG BA2: B's live bets (101 on Player, net win 101) are backed by a reservation of only "
                    + reservedForB + "; C was then admitted (" + cAdmitted + ") and the win paid " + paidOut
                    + " from a dealer holding " + dealerHeld + ", shortfalls recorded: "
                    + env.budget.store().shortfalls(BaccaratTable.NAME));
        }
    }
}
