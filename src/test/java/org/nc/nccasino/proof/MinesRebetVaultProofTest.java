package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;

import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.session.SessionRegistry;

/**
 * B2: Mines Rebet charges at most Integer.MAX_VALUE on a Vault stake but records
 * the whole stake; the mirror, Undo All, refunds at most Integer.MAX_VALUE.
 * Drives the real MinesTable through its own click handler and scheduler tasks.
 */
class MinesRebetVaultProofTest {

    private static final double START = 3_000_000_000.0;
    private static final int ALL_IN = 52;
    private static final int REBET = 43;
    private static final int LEVER = 44;
    private static final int UNDO_ALL = 45;
    private static final int CASH_OUT = 49;

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private MinesTable table;

    @BeforeEach
    void setUp() throws Exception {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.VAULT, Material.EMERALD);
        p = env.new TestPlayer();
        env.economy.set(p.id, START);
        table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-vault", mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());
    }

    @AfterEach
    void tearDown() {
        SessionRegistry.unregister(p.id, table);
        env.close();
    }

    private void click(int slot) {
        table.handleClick(slot, p.player, p.click(slot));
    }

    private double balance() {
        return env.economy.balance(p.id);
    }

    private double stake() throws Exception {
        Field f = MinesTable.class.getDeclaredField("betStack");
        f.setAccessible(true);
        return ((java.util.Deque<?>) f.get(table)).stream().mapToDouble(o -> (Double) o).sum();
    }

    @Test
    void rebetLoopWithNoPicksCreatesMoney() throws Exception {
        click(ALL_IN);
        click(ALL_IN);
        // The fix caps the total stake at Integer.MAX_VALUE, so two All Ins no longer stake all 3,000,000,000.
        assertTrue(stake() > 0, "precondition: the All Ins staked something");
        assertEquals(START - balance(), stake(), "precondition: the table records exactly what the All Ins took");

        click(REBET);
        assertEquals(Material.GREEN_WOOL, table.getInventory().getItem(REBET).getType(), "precondition: Rebet is on");

        click(LEVER);
        assertEquals(MinesTable.GameState.PLAYING, table.gameState, "precondition: board started");
        click(CASH_OUT);
        env.scheduler.advance(10);
        assertEquals(START, balance(), "precondition: zero-pick cash-out returns the 3,000,000,000 stake");

        env.scheduler.advance(20); // resetGame with Rebet on
        double charged = START - balance();
        double recorded = stake();
        assertEquals(MinesTable.GameState.PLACING_WAGER, table.gameState, "precondition: the table reset for the next round");

        click(LEVER);
        click(CASH_OUT);
        env.scheduler.advance(10);
        double after = balance();

        System.out.printf("B2 loop: rebet charged %.0f, recorded stake %.0f, balance %.0f -> %.0f (gain %.0f)%n",
            charged, recorded, START, after, after - START);
        assertEquals(START, after,
            String.format("BUG B2: Rebet charged %.0f but recorded %.0f; one untouched loop turned %.0f into %.0f (+%.0f)",
                charged, recorded, START, after, after - START));
    }

    @Test
    void undoAllRefundsOnlyIntMaxOfALargerStake() throws Exception {
        click(ALL_IN);
        click(ALL_IN);
        // The fix caps the total stake at Integer.MAX_VALUE, so two All Ins no longer stake all 3,000,000,000.
        assertTrue(stake() > 0, "precondition: the All Ins staked something");
        assertEquals(START - balance(), stake(), "precondition: the table records exactly what the All Ins took");

        click(UNDO_ALL);
        assertEquals(0.0, stake(), "precondition: Undo All cleared the stake");

        System.out.printf("B2 mirror: staked %.0f, Undo All refunded %.0f%n", START, balance());
        assertEquals(START, balance(),
            String.format("BUG B2 (mirror): staked %.0f, Undo All refunded %.0f, lost %.0f",
                START, balance(), START - balance()));
    }
}
