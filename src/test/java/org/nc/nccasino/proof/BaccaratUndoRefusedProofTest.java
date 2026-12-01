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
 * Item 12, Baccarat variant of R1 (the final report's own worked example,
 * which it says was arithmetic, not a run): dealer funded 100, A bets 100
 * Player and 100 Banker, B bets 100 Player, A's Undo Last on Banker is
 * refused by the budget but refunded anyway.
 */
class BaccaratUndoRefusedProofTest {

    /**
     * 10c escrow model: the dealer funds 295, exactly the three bets' own net
     * wins (Player 100 + Banker 95 + Player 100), so all three are admitted as
     * in the original scenario. The undo of the Banker hedge leg is then
     * honoured without touching the dealer's money.
     */
    @Test
    void item12_baccaratUndoLastRefundsAStakeTheBudgetRefusedToRelease() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            BigDecimal funding = new BigDecimal("295");
            env.limitedBudget(BaccaratTable.NAME, 295);
            BaccaratTable t = new BaccaratTable(env);
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            t.open(a);
            t.open(b);
            t.sit(a);
            t.sit(b);

            t.bet(a, BetOption.PLAYER, 100);
            t.bet(a, BetOption.BANKER, 100);
            t.bet(b, BetOption.PLAYER, 100);
            assertEquals(300, t.serverTotalOf(a) + t.serverTotalOf(b), 0.001, "precondition: all three bets admitted");
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(funding), "precondition: stakes are escrowed, ledger 295");
            assertEquals(0, env.reserved(BaccaratTable.NAME).compareTo(new BigDecimal("295")), "precondition: reserved 100 + 95 + 100");
            assertEquals(0, env.escrowed(BaccaratTable.NAME).compareTo(new BigDecimal("300")), "precondition: 300 in escrow");

            t.click(a, BaccaratTable.UNDO_LAST); // takes back the 100 on Banker
            BigDecimal ledgerAfterUndo = env.ledger(BaccaratTable.NAME);
            double refunded = env.wallet.of(a) - 800;
            System.out.println("Baccarat undo: A refunded " + refunded + ", ledger after undo " + ledgerAfterUndo
                + ", reserved " + env.reserved(BaccaratTable.NAME) + ", escrowed " + env.escrowed(BaccaratTable.NAME));
            assertEquals(100.0, refunded, 0.001, "the undo is honoured");
            assertEquals(0, ledgerAfterUndo.compareTo(funding), "an undo never touches the dealer's own money");
            assertEquals(0, env.reserved(BaccaratTable.NAME).compareTo(new BigDecimal("200")), "the Banker leg's 95 is released");
            assertEquals(0, env.escrowed(BaccaratTable.NAME).compareTo(new BigDecimal("200")), "its 100 left escrow");

            // Player wins: natural 9 vs 5.
            List<Card> shoe = new ArrayList<>();
            shoe.add(new Card(Suit.SPADES, Rank.FOUR));
            shoe.add(new Card(Suit.SPADES, Rank.TWO));
            shoe.add(new Card(Suit.HEARTS, Rank.FIVE));
            shoe.add(new Card(Suit.HEARTS, Rank.THREE));
            for (int i = 0; i < 20; i++) {
                shoe.add(new Card(Suit.CLUBS, Rank.KING));
            }
            t.stackShoe(shoe);
            assertTrue(t.advanceUntil(() -> t.state() == Server.GameState.RUNNING && t.serverTotalOf(b) == 0, 2000),
                "precondition: hand dealt and paid");

            BigDecimal in = env.wallet.totalWithdrawn();
            BigDecimal out = env.wallet.totalDeposited();
            BigDecimal dealerReally = funding.add(in).subtract(out);
            System.out.println("Baccarat undo: players staked " + in + ", were paid/refunded " + out
                + "; dealer funded 295 really ends at " + dealerReally + " while its ledger shows "
                + env.ledger(BaccaratTable.NAME) + "; shortfalls " + env.budget.store().shortfalls(BaccaratTable.NAME));
            assertTrue(dealerReally.signum() >= 0,
                "BUG item-12 Baccarat: A's refused Undo Last was refunded " + refunded + " (ledger stayed " + ledgerAfterUndo
                    + "); after the Player win the dealer funded with 295 has paid out " + out + " against "
                    + in + " staked, i.e. " + dealerReally.negate() + " beyond its bankroll, ledger "
                    + env.ledger(BaccaratTable.NAME) + ", no shortfall recorded: " + env.budget.store().shortfalls(BaccaratTable.NAME));
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(dealerReally),
                "the dealer's books are exact: ledger " + env.ledger(BaccaratTable.NAME) + " vs real " + dealerReally);
            assertEquals(0, env.reserved(BaccaratTable.NAME).signum(), "nothing left reserved");
            assertEquals(0, env.escrowed(BaccaratTable.NAME).signum(), "nothing left in escrow");
            assertTrue(env.budget.store().shortfalls(BaccaratTable.NAME).isEmpty());
        }
    }

    /**
     * The original funding (100) under the escrow model: A's 100 on Player
     * uses all of the dealer's own money, so the Banker hedge and B's bet are
     * refused up front with nothing taken. A's Undo Last is honoured.
     */
    @Test
    void item12_escrow_originalFundingRefusesTheHedgeUpFrontAndTheUndoIsHonoured() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv()) {
            env.limitedBudget(BaccaratTable.NAME, 100);
            BaccaratTable t = new BaccaratTable(env);
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            t.open(a);
            t.open(b);
            t.sit(a);
            t.sit(b);

            t.bet(a, BetOption.PLAYER, 100);
            t.bet(a, BetOption.BANKER, 100);
            t.bet(b, BetOption.PLAYER, 100);
            assertEquals(100, t.serverTotalOf(a), 0.001, "only A's Player bet is covered");
            assertEquals(0, t.serverTotalOf(b), 0.001, "B's bet is refused up front");
            assertEquals(900, env.wallet.of(a), 0.001, "a refused bet takes nothing");
            assertEquals(1000, env.wallet.of(b), 0.001);

            t.click(a, BaccaratTable.UNDO_LAST);

            assertEquals(1000, env.wallet.of(a), 0.001, "the undo is honoured");
            assertEquals(0, env.ledger(BaccaratTable.NAME).compareTo(new BigDecimal("100")));
            assertEquals(0, env.reserved(BaccaratTable.NAME).signum());
            assertEquals(0, env.escrowed(BaccaratTable.NAME).signum());
        }
    }
}
