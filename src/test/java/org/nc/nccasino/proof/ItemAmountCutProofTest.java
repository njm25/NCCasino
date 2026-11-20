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
import org.nc.nccasino.games.Slots.SlotsMath;
import org.nc.nccasino.games.Slots.SlotsPaytable;
import org.nc.nccasino.games.Slots.SlotsVariance;
import org.nc.nccasino.payout.OverflowBankService;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.session.SessionRegistry;

/**
 * B10/S1: item payouts above Integer.MAX_VALUE are cut to it. Mines end to end
 * (12 mines, all 13 safe tiles, stake 500), and the pending-payout store's item
 * delivery for the Slots HIGH_ROLLER 7-reel jackpot amount.
 */
class ItemAmountCutProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private CraftLikeInventory inv;
    private MinesTable table;

    @AfterEach
    void tearDown() {
        try {
            if (table != null) {
                SessionRegistry.unregister(p.id, table);
            }
        } finally {
            if (env != null) {
                env.close();
            }
        }
    }

    private OverflowBankService start() {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, Material.EMERALD);
        OverflowBankService bank = env.enableOverflowBank("BANK");
        p = env.new TestPlayer();
        inv = new CraftLikeInventory();
        p.useInventory(inv.inventory);
        return bank;
    }

    @Test
    void b10MinesClearedBoardAboveIntMaxIsCut() throws Exception {
        OverflowBankService bank = start();
        env.config.set("dealers.mines-big.default-mines", 12);
        for (int i = 0; i < 7; i++) {
            inv.slots[i] = new ItemStack(Material.EMERALD, 64);
        }
        inv.slots[7] = new ItemStack(Material.EMERALD, 52); // 500
        table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-big", mock(MinesInventory.class));
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());

        table.handleClick(52, p.player, p.click(52)); // All In 500
        assertEquals(0, inv.countAll(Material.EMERALD), "precondition: 500 staked");
        table.handleClick(44, p.player, p.click(44)); // Start
        Field grid = MinesTable.class.getDeclaredField("mineGrid");
        grid.setAccessible(true);
        boolean[][] mines = new boolean[5][5];
        for (int i = 0; i < 12; i++) {
            mines[i % 5][i / 5] = true;
        }
        grid.set(table, mines);
        int[] gridSlots = {2, 3, 4, 5, 6, 11, 12, 13, 14, 15, 20, 21, 22, 23, 24, 29, 30, 31, 32, 33, 38, 39, 40, 41, 42};
        for (int i = 12; i < 25; i++) {
            table.handleClick(gridSlots[i], p.player, p.click(gridSlots[i]));
        }
        assertEquals(MinesTable.GameState.GAME_OVER, table.gameState, "precondition: all 13 safe tiles cleared, auto cash-out");
        env.scheduler.advance(10);

        double owed = 500 * 0.99 * 5_200_300.0; // C(25,12) = 5,200,300
        long received = inv.countAll(Material.EMERALD) + bank.bankedUnits(p.id)
            + Math.round(env.plugin.getPendingPayoutStore() == null ? 0
                : env.plugin.getPendingPayoutStore().getPending(p.id).stream().mapToDouble(PendingPayout::amount).sum());
        System.out.printf("B10 Mines: owed %.0f, received %d (inventory %d + bank %d), lost %.0f%n",
            owed, received, inv.countAll(Material.EMERALD), bank.bankedUnits(p.id), owed - received);
        assertTrue(Math.abs(owed - received) <= 1,
            String.format("BUG B10: Mines board worth %.0f items paid %d (cut at Integer.MAX_VALUE), %.0f lost",
                owed, received, owed - received));
    }

    @Test
    void s1SlotsJackpotAmountIsReachableAndThePendingStoreCutsIt() {
        // Reachability with the real paytable: HIGH_ROLLER, default 3% edge, 7 reels, 1 line, chip 2,000.
        SlotsPaytable paytable = SlotsPaytable.forConfig(7, SlotsPaytable.DEFAULT_HOUSE_EDGE, SlotsVariance.HIGH_ROLLER);
        long top = SlotsMath.maxPossiblePayoutForGeometry(2_000, 1, 1, paytable);
        System.out.println("S1: top payout for chip 2000 = " + top + " (item-mode limit " + SlotsMath.MAX_ITEM_MODE_PAYOUT + ")");
        assertTrue(top > Integer.MAX_VALUE && top <= SlotsMath.MAX_ITEM_MODE_PAYOUT,
            "precondition: the item-mode gate admits a bet whose top prize exceeds Integer.MAX_VALUE, top=" + top);

        OverflowBankService bank = start();
        PendingPayoutStore store = new PendingPayoutStore(env.plugin);
        PendingPayout owedRecord = PendingPayout.create(p.id, "Slots", "slots-hr", CurrencyMode.STANDARD,
            "EMERALD", "Emerald", (double) top, "jackpot");
        assertTrue(store.addPendingPayout(owedRecord), "precondition: saved");

        store.attemptDeliver(p.player);
        double stillOwed = store.getPending(p.id).stream().mapToDouble(PendingPayout::amount).sum();
        long received = inv.countAll(Material.EMERALD) + bank.bankedUnits(p.id);
        System.out.printf("S1: owed %d, received %d, still pending %.0f, lost %.0f%n",
            top, received, stillOwed, top - received - stillOwed);
        assertEquals((double) top, received + stillOwed,
            "BUG S1: pending Slots payout of " + top + " items delivered/banked " + received
                + " and the record was removed (" + stillOwed + " still pending)");
    }
}
