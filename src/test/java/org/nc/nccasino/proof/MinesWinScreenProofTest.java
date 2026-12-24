package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.session.SessionRegistry;

/**
 * B24 (Rebet + a win that overflows to the bank freezes the win screen) and
 * M1 (sniffer-egg currency: a click on slot 52 during the win animation takes
 * the whole balance, then the reset discards it). Real MinesTable, real
 * StandardItemCurrencyProvider, real overflow bank in BANK mode.
 */
class MinesWinScreenProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private CraftLikeInventory inv;
    private MinesTable table;

    private void start(Material currency) throws Exception {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, currency);
        env.enableOverflowBank("BANK");
        p = env.new TestPlayer();
        inv = new CraftLikeInventory();
        p.useInventory(inv.inventory);
    }

    private void openTable() throws Exception {
        table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-items", mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());
    }

    @AfterEach
    void tearDown() {
        if (table != null) {
            SessionRegistry.unregister(p.id, table);
        }
        if (env != null) {
            env.close();
        }
    }

    private void click(int slot) {
        table.handleClick(slot, p.player, p.click(slot));
    }

    private void forceMinesOnBottomRow() throws Exception {
        Field f = MinesTable.class.getDeclaredField("mineGrid");
        f.setAccessible(true);
        boolean[][] grid = new boolean[5][5];
        grid[0][4] = true;
        grid[1][4] = true;
        grid[2][4] = true; // 3 mines, none at (0,0)
        f.set(table, grid);
    }

    @Test
    void b24RebetAfterAnOverflowingWinFreezesTheWinScreen() throws Exception {
        start(Material.EMERALD);
        inv.fillStorage(Material.COBBLESTONE);
        inv.slots[0] = new ItemStack(Material.EMERALD, 64);
        openTable();

        click(52); // All In: 64
        assertEquals(0, inv.countAll(Material.EMERALD), "precondition: 64 staked");
        click(43); // Rebet on
        click(44); // Start
        forceMinesOnBottomRow();
        click(2);  // grid slot 2 = tile (0,0), safe
        click(49); // Cash Out: 64 * 0.99 / (22/25) = 72
        env.scheduler.advance(10);
        long banked = env.plugin.getOverflowBankService().bankedUnits(p.id);
        assertEquals(64, inv.countAll(Material.EMERALD), "precondition: 64 of the win fit in the inventory");
        assertTrue(banked >= 7, "precondition: the rest of the ~72 win went to the overflow bank, banked=" + banked);

        env.scheduler.advance(60); // reset (20 ticks after payout) and the whole animation
        ItemStack placeBet = table.getInventory().getItem(53);
        ItemStack lever = table.getInventory().getItem(44);
        System.out.println("B24: state=" + table.gameState + " slot53=" + (placeBet == null ? null : placeBet.getType())
            + " slot44=" + (lever == null ? null : lever.getType()) + " emeralds=" + inv.countAll(Material.EMERALD));
        assertEquals(MinesTable.GameState.PLACING_WAGER, table.gameState, "precondition: resetGame ran");
        assertEquals(64, inv.countAll(Material.EMERALD), "precondition: the refused Rebet took nothing");
        assertTrue(placeBet != null && placeBet.getType() == Material.PAPER,
            "BUG B24: after the refused Rebet the table still shows the win animation; slot 53 is "
                + (placeBet == null ? null : placeBet.getType()) + ", slot 44 is " + (lever == null ? null : lever.getType())
                + " (no Place Bet, no Start)");
    }

    @Test
    void m1AllInClickDuringTheWinAnimationTakesAndLosesTheWholeBalance() throws Exception {
        start(Material.SNIFFER_EGG);
        inv.slots[0] = new ItemStack(Material.SNIFFER_EGG, 10);
        openTable();

        click(47); // chip 1
        click(53); // Place Bet: 1
        assertEquals(9, inv.countAll(Material.SNIFFER_EGG), "precondition: bet 1");
        click(44); // Start
        click(49); // Cash Out with no pick: the 1 comes back
        env.scheduler.advance(10);
        assertEquals(10, inv.countAll(Material.SNIFFER_EGG), "precondition: the 1 came back");

        env.scheduler.advance(10); // tick 20: ring 3 of the animation has painted slot 52
        ItemStack at52 = table.getInventory().getItem(52);
        assertEquals(Material.SNIFFER_EGG, at52 == null ? null : at52.getType(), "precondition: slot 52 shows the currency item");
        assertEquals(MinesTable.GameState.GAME_OVER, table.gameState, "precondition: round is over, win animation running");
        click(52);
        int afterClick = inv.countAll(Material.SNIFFER_EGG);

        env.scheduler.advance(40); // reset
        int end = inv.countAll(Material.SNIFFER_EGG);
        System.out.println("M1: eggs 10 -> " + afterClick + " after the click -> " + end + " after reset");
        assertEquals(10, end, "BUG M1: a click on slot 52 during the win animation took " + (10 - afterClick)
            + " sniffer eggs; after the reset the player has " + end);
    }

    /** The payout runs half a second after Cash Out; leaving through the Exit door in between must not lose it. */
    @Test
    void exitRightAfterCashOutStillPaysTheWin() throws Exception {
        start(Material.EMERALD);
        inv.slots[0] = new ItemStack(Material.EMERALD, 10);
        openTable();

        click(47); // chip 1
        click(53); // Place Bet: 1
        click(44); // Start
        assertEquals(9, inv.countAll(Material.EMERALD), "precondition: 1 staked");
        click(49); // Cash Out with no pick: the 1 is on its way back
        assertEquals(9, inv.countAll(Material.EMERALD), "precondition: not paid yet");
        Method exit = MinesTable.class.getDeclaredMethod("endGame");
        exit.setAccessible(true);
        exit.invoke(table);
        env.scheduler.advance(40);
        assertEquals(10, inv.countAll(Material.EMERALD), "BUG: Exit during the cash-out delay lost the payout");
    }
}
