package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Slots.SlotsInventory;
import org.nc.nccasino.games.Slots.SlotsMachine;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.session.SessionRegistry;

/**
 * SL1 (refused spin destroys offhand currency), E3 (refused spin blocks the
 * next affordable one on a LIMITED dealer) and V5 (store saves on a refused
 * spin), all through the real SlotsMachine.handleSpin with the real
 * StandardItemCurrencyProvider and WagerTransaction.
 */
class SlotsRefusedSpinProofTest {

    private static final String DEALER = "slots-items";

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private CraftLikeInventory inv;
    private SlotsMachine machine;

    @BeforeEach
    void setUp() {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, Material.EMERALD);
        // One row => one line => total bet = the chip value. Chip 1 = 25, chip 2 = 5.
        env.config.set("dealers." + DEALER + ".slots-columns", 3);
        env.config.set("dealers." + DEALER + ".slots-rows", 1);
        env.config.set("dealers." + DEALER + ".slots-lines", 1);
        when(env.plugin.getChipValue(anyString(), anyInt())).thenAnswer(call -> (int) call.getArgument(1) == 1 ? 25.0 : 5.0);
        p = env.new TestPlayer();
        inv = new CraftLikeInventory();
        p.useInventory(inv.inventory);
    }

    @AfterEach
    void tearDown() {
        if (machine != null) {
            SessionRegistry.unregister(p.id, machine);
        }
        env.close();
    }

    private void newMachine() {
        machine = new SlotsMachine(UUID.randomUUID(), p.player, env.plugin, DEALER, mock(SlotsInventory.class));
    }

    private void spin() throws Exception {
        Method m = SlotsMachine.class.getDeclaredMethod("handleSpin", boolean.class);
        m.setAccessible(true);
        m.invoke(machine, false);
    }

    private void selectChip(int index) throws Exception {
        Field f = SlotsMachine.class.getDeclaredField("denominationIndex");
        f.setAccessible(true);
        f.setInt(machine, index);
    }

    private String controllerState() throws Exception {
        Field f = SlotsMachine.class.getDeclaredField("controller");
        f.setAccessible(true);
        Object controller = f.get(machine);
        return String.valueOf(controller.getClass().getMethod("state").invoke(controller));
    }

    // ---- SL1 -----------------------------------------------------------------

    @Test
    void refusedSpinWithFullStorageDestroysOffhandCurrency() throws Exception {
        assertEquals(64, new ItemStack(Material.EMERALD, 1).getMaxStackSize(), "precondition: fake server reports stack size 64");
        inv.fillStorage(Material.COBBLESTONE);
        inv.slots[CraftLikeInventory.OFFHAND] = new ItemStack(Material.EMERALD, 10);
        newMachine();

        spin();

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: the spin was refused as unaffordable; messages=" + p.messages);
        assertEquals("IDLE", controllerState(), "precondition: no spin was committed");
        assertEquals(36 * 64, inv.countAll(Material.COBBLESTONE), "precondition: storage untouched");
        int emeralds = inv.countAll(Material.EMERALD);
        assertNull(env.plugin.getOverflowBankService(), "precondition: no bank on this server stand-in (nothing could have been banked)");
        System.out.println("SL1: offhand 10 emeralds, bet 25 refused -> emeralds left anywhere: " + emeralds
            + ", warnings logged: " + env.severeLogs);
        assertEquals(10, emeralds,
            "BUG SL1: refused 25 bet took the 10 offhand emeralds and returned " + emeralds
                + " (give-back to full storage failed and was ignored; nothing banked or queued; log: " + env.severeLogs + ")");
    }

    @Test
    void refusedSpinAlsoLosesTheStorageCurrencyTakenInTheSameWithdrawal() throws Exception {
        // The draft's wider case: 35 junk slots + 64 emeralds in storage + 64 in the offhand, bet 200.
        when(env.plugin.getChipValue(anyString(), anyInt())).thenReturn(200.0);
        inv.fillStorage(Material.COBBLESTONE);
        inv.slots[7] = new ItemStack(Material.EMERALD, 64);
        inv.slots[CraftLikeInventory.OFFHAND] = new ItemStack(Material.EMERALD, 64);
        newMachine();

        spin();

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: the 200 spin was refused; messages=" + p.messages);
        int emeralds = inv.countAll(Material.EMERALD);
        System.out.println("SL1 wide: 128 emeralds (64 storage + 64 offhand), bet 200 refused -> left " + emeralds);
        assertEquals(128, emeralds,
            "BUG SL1: refused 200 bet took all 128 (64 from storage, 64 from the offhand) and returned " + emeralds
                + " although one storage slot (64) was free again");
    }

    @Test
    void controlRefusedSpinWithRoomGivesTheOffhandCurrencyBackIntoStorage() throws Exception {
        inv.fillStorage(Material.COBBLESTONE);
        inv.slots[5] = null; // one free storage slot
        inv.slots[CraftLikeInventory.OFFHAND] = new ItemStack(Material.EMERALD, 10);
        newMachine();

        spin();

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: the spin was refused as unaffordable; messages=" + p.messages);
        // Passes on this code: the withdraw did reach the offhand (it is now empty) and the
        // rollback put the 10 into storage slot 5 -- the mechanism the SL1 test relies on.
        assertNull(inv.slots[CraftLikeInventory.OFFHAND], "the withdrawal scanned and emptied the offhand slot 40");
        assertEquals(10, inv.countStorage(Material.EMERALD), "with room, all 10 come back (into storage, not the offhand)");
    }

    // ---- E3 + V5 ---------------------------------------------------------------

    private AtomicInteger limitedDealer() throws Exception {
        env.config.set("dealers." + DEALER + ".budget.mode", "LIMITED");
        env.config.set("dealers." + DEALER + ".budget.underwriting-baseline", "100000");
        env.config.set("dealers." + DEALER + ".budget.guaranteed-worst-case-rounds", "1");
        DealerBudgetStore store = new DealerBudgetStore(env.plugin);
        store.ensureInitialFunding(DEALER, Money.of(new java.math.BigDecimal("100000")), java.time.Instant.now().getEpochSecond());
        store.setBalance(DEALER, Money.of(new java.math.BigDecimal("100000")));
        DealerBudgetService service = new DealerBudgetService(env.plugin, store);
        when(env.plugin.getDealerBudgetService()).thenReturn(service);

        // Count real file saves: swap the store's StoreFile for a spy of itself.
        Method sf = DealerBudgetStore.class.getDeclaredMethod("storeFile");
        sf.setAccessible(true);
        StoreFile real = (StoreFile) sf.invoke(store);
        StoreFile counting = spy(real);
        AtomicInteger saves = new AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            saves.incrementAndGet();
            return call.callRealMethod();
        }).when(counting).save(org.mockito.ArgumentMatchers.any());
        Field f = DealerBudgetStore.class.getDeclaredField("storeFile");
        f.setAccessible(true);
        f.set(store, counting);
        return saves;
    }

    @Test
    void refusedSpinBlocksTheNextAffordableSpinOnALimitedDealer() throws Exception {
        limitedDealer();
        inv.slots[0] = new ItemStack(Material.EMERALD, 10); // room everywhere, so SL1 cannot interfere
        newMachine();

        selectChip(0); // 25: cannot afford
        spin();
        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: the 25 spin was refused for funds; messages=" + p.messages);
        assertEquals(10, inv.countAll(Material.EMERALD), "precondition: the 10 emeralds were given back");
        p.messages.clear();

        selectChip(1); // 5: affordable, and a funded dealer can cover it
        Throwable afterAccept = null;
        try {
            spin();
        } catch (java.lang.reflect.InvocationTargetException e) {
            afterAccept = e.getCause(); // animation code after an accepted debit may not run on the stand-in
        }
        int left = inv.countAll(Material.EMERALD);
        System.out.println("E3: second spin (5) messages=" + p.messages + " emeralds left=" + left
            + " state=" + controllerState() + " afterAccept=" + afterAccept);
        assertEquals(5, left,
            "BUG E3: after a refused 25 spin, the affordable 5 spin was refused too (messages " + p.messages
                + "); emeralds still " + left);
    }

    @Test
    void controlTheSameAffordableSpinIsAcceptedWithoutARefusedOneBeforeIt() throws Exception {
        limitedDealer();
        inv.slots[0] = new ItemStack(Material.EMERALD, 10);
        newMachine();
        selectChip(1);
        try {
            spin();
        } catch (java.lang.reflect.InvocationTargetException e) {
            // animation after an accepted debit may not run on the stand-in; the debit already happened
        }
        assertEquals(5, inv.countAll(Material.EMERALD), "a funded LIMITED dealer accepts the 5 spin; messages=" + p.messages);
    }

    @Test
    void refusedSpinOnALimitedDealerWritesTheBudgetFile() throws Exception {
        AtomicInteger saves = limitedDealer();
        newMachine(); // player holds nothing at all
        int before = saves.get();

        spin();

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: the spin was refused for funds; messages=" + p.messages);
        int written = saves.get() - before;
        System.out.println("V5: budget-file saves for one refused spin by a player with no currency: " + written);
        assertEquals(0, written,
            "BUG V5: a spin refused for funds (player holds 0) still wrote dealer-budgets.yml " + written + " times");
    }
}
