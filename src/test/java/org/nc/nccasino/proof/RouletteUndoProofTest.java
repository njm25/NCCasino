package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Stack;
import java.util.UUID;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.nc.nccasino.games.Roulette.BettingTable;
import org.nc.nccasino.games.Roulette.RouletteInventory;
import org.nc.nccasino.objects.Pair;

/**
 * R1 (final report item 12): review 25's worked example run through real
 * Roulette BettingTables (one per player, as in production) on a real
 * LIMITED dealer budget. Bets and undos are clicks on each table.
 */
class RouletteUndoProofTest {
    static final String NAME = "roul";
    static final int RED = 41;
    static final int BLACK = 43;
    static final int ZERO = 9;
    static final int UNDO_LAST = 46;

    final Map<Player, BettingTable> tables = new HashMap<>();

    static LivingEntity dealer(UUID id) {
        Villager mob = mock(Villager.class);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.get(any(NamespacedKey.class), any(PersistentDataType.class))).thenAnswer(call -> {
            String key = ((NamespacedKey) call.getArgument(0)).getKey();
            return switch (key) {
                case "dealer_unique_id" -> id.toString();
                case "internal_name" -> NAME;
                default -> null;
            };
        });
        when(mob.getPersistentDataContainer()).thenReturn(data);
        return mob;
    }

    BettingTable open(BjBaccaratProofEnv env, Player p, LivingEntity dealer, RouletteInventory wheel) {
        BettingTable table = new BettingTable(p, dealer, env.plugin, new Stack<>(), NAME, wheel, 30);
        tables.put(p, table);
        return table;
    }

    void click(Player p, int slot) {
        BettingTable table = tables.get(p);
        table.handleClick(slot, p, BjBaccaratProofEnv.click(table, table.getInventory(), slot));
    }

    @SuppressWarnings("unchecked")
    Map<Integer, Double> chips(Player p) {
        return (Map<Integer, Double>) BjBaccaratProofEnv.get(tables.get(p), "chipValues");
    }

    void bet(Player p, int slot, double chip) {
        for (Map.Entry<Integer, Double> c : chips(p).entrySet()) {
            if (c.getValue() == chip) {
                click(p, c.getKey());
                click(p, slot);
                return;
            }
        }
        throw new IllegalArgumentException("no chip " + chip);
    }

    @SuppressWarnings("unchecked")
    Stack<Pair<String, Integer>> stack(Player p) {
        return (Stack<Pair<String, Integer>>) BjBaccaratProofEnv.get(tables.get(p), "betStack");
    }

    @Test
    void r1_review25_refusedUndosAreRefundedAndTheDealerPaysBeyondItsBankroll() {
        try (BjBaccaratProofEnv env = new BjBaccaratProofEnv(1, 18, 25, 50, 100)) {
            env.limitedBudget(NAME, 18);
            LivingEntity dealer = dealer(UUID.randomUUID());
            // The wheel only hands each table its claim to deliver the win (package-private claimOnlineDeposit).
            RouletteInventory wheel = mock(RouletteInventory.class, call ->
                call.getMethod().getName().equals("claimOnlineDeposit") ? Boolean.TRUE
                    : org.mockito.Mockito.RETURNS_DEFAULTS.answer(call));
            Player a = env.player("A", 1000);
            Player b = env.player("B", 1000);
            Player c = env.player("C", 1000);
            open(env, a, dealer, wheel);
            open(env, b, dealer, wheel);
            open(env, c, dealer, wheel);

            bet(a, RED, 18);
            bet(a, BLACK, 18);
            bet(a, ZERO, 1);
            bet(b, RED, 18);
            bet(c, RED, 1);
            assertEquals(37, stack(a).stream().mapToInt(Pair::getSecond).sum(), "precondition: A has 18 Red, 18 Black, 1 on 0: " + stack(a));
            assertEquals(18, stack(b).stream().mapToInt(Pair::getSecond).sum(), "precondition: B 18 Red");
            assertEquals(1, stack(c).stream().mapToInt(Pair::getSecond).sum(), "precondition: C 1 Red");
            assertEquals(0, env.ledger(NAME).compareTo(new BigDecimal("74")), "precondition: ledger 74, got " + env.ledger(NAME));
            assertEquals(0, env.reserved(NAME).compareTo(new BigDecimal("74")), "precondition: reserved 74, got " + env.reserved(NAME));

            click(a, UNDO_LAST); // the 1 on zero
            click(a, UNDO_LAST); // the 18 on Black
            BigDecimal ledgerAfterUndos = env.ledger(NAME);
            double refunded = env.wallet.of(a) - (1000 - 37);
            System.out.println("R1: A's two undos refunded " + refunded + "; ledger after them " + ledgerAfterUndos
                + " (accepted reductions would show 55); A's stack " + stack(a));

            // Red wins (1 is red). Each table settles its own copy, as the wheel does.
            for (Player p : new Player[] {a, b, c}) {
                tables.get(p).processSpinResult(1, stack(p));
            }
            env.scheduler.advance(30); // the win is delivered 20 ticks after the result
            assertEquals(1018, env.wallet.of(b), 0.001, "precondition: B's 18 on Red was paid 36");

            BigDecimal in = env.wallet.totalWithdrawn();
            BigDecimal out = env.wallet.totalDeposited();
            System.out.println("R1: players staked " + in + "; dealer paid out (refunds + wins) " + out
                + "; dealer received 18 + " + in + " = " + in.add(new BigDecimal("18")) + "; ledger " + env.ledger(NAME)
                + "; shortfalls " + env.budget.store().shortfalls(NAME));
            assertTrue(out.compareTo(in.add(new BigDecimal("18"))) <= 0,
                "BUG R1: A's two Undo Last clicks were refused by the budget (ledger stayed " + ledgerAfterUndos
                    + ") but refunded " + refunded + "; Red wins and " + out + " left a dealer that only ever received "
                    + in.add(new BigDecimal("18")) + " (18 funding + " + in + " stakes); ledger now " + env.ledger(NAME)
                    + ", shortfalls recorded " + env.budget.store().shortfalls(NAME));
        }
    }
}
