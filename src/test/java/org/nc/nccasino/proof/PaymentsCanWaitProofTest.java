package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Commitment;
import org.nc.nccasino.budget.Exposure;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.budget.Settlement;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.ItemDeliveryOutcome;
import org.nc.nccasino.payout.OverflowBankService;
import org.nc.nccasino.payout.OverflowBankStore;
import org.nc.nccasino.payout.PendingPayoutStore;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;

/** "Can wait" payment and persistence findings: P2, P5, P9, V1, V2, BR1 (no-crash form). */
class PaymentsCanWaitProofTest {

    @TempDir
    File dataFolder;

    private File data() {
        File d = new File(dataFolder, "data");
        d.mkdirs();
        return d;
    }

    private static String record(UUID player, double amountYaml, String amountText) {
        return "    player: " + player + "\n"
            + "    game-type: Coin Flip\n"
            + "    dealer: coin\n"
            + "    currency-mode: VAULT\n"
            + "    currency-name: Dollar\n"
            + "    amount: " + (amountText != null ? amountText : String.valueOf(amountYaml)) + "\n"
            + "    created-at: 1700000000000\n"
            + "    context: won\n";
    }

    // ---------------------------------------------------------------- P2

    @Test
    void oneRecordSpelledTwiceIsPaidOnce() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.VAULT, Material.EMERALD)) {
            when(env.plugin.getVaultHook().isEconomyAvailable()).thenReturn(true);
            MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
            String id = UUID.randomUUID().toString();
            // The same record twice: the key once upper-case (a hand edit or a bad merge), once as the plugin writes it.
            Files.writeString(new File(data(), "pending-payouts.yml").toPath(), "payouts:\n"
                + "  " + id.toUpperCase(Locale.ROOT) + ":\n" + record(p.id, 100, null)
                + "  " + id + ":\n" + record(p.id, 100, null));
            PendingPayoutStore store = new PendingPayoutStore(env.plugin);

            store.attemptDeliver(p.player); // join
            store.attemptDeliver(p.player); // rejoin
            store.attemptDeliver(p.player); // rejoin
            double paid = env.economy.deposits.stream().mapToDouble(Double::doubleValue).sum();
            assertEquals(100.0, paid, "BUG P2: one 100 record written under two spellings of its id paid "
                + env.economy.deposits + " over three joins (total " + paid + ")");
        }
    }

    // ---------------------------------------------------------------- P5

    @Test
    void aQuotedAmountIsKeptNotTreatedAsALoss() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.VAULT, Material.EMERALD)) {
            when(env.plugin.getVaultHook().isEconomyAvailable()).thenReturn(true);
            MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
            String id = UUID.randomUUID().toString();
            Files.writeString(new File(data(), "pending-payouts.yml").toPath(),
                "payouts:\n  " + id + ":\n" + record(p.id, 0, "\"100\""));
            PendingPayoutStore store = new PendingPayoutStore(env.plugin);
            assertEquals(1, store.getPending(p.id).size(), "precondition: the hand-edited record loaded");

            store.attemptDeliver(p.player);
            double paid = env.economy.deposits.stream().mapToDouble(Double::doubleValue).sum();
            String onDisk = Files.readString(new File(data(), "pending-payouts.yml").toPath());
            assertTrue(paid == 100.0 || onDisk.contains("100"),
                "BUG P5: amount \"100\" (quoted) was read as " + "0, delivered as an outcome-only loss (paid "
                    + paid + ") and the record is gone from disk: " + onDisk.replace('\n', '|'));
        }
    }

    @Test
    void aQuotedBankAmountSurvivesTheNextBankSave() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            UUID alice = UUID.randomUUID();
            UUID bob = UUID.randomUUID();
            Files.writeString(new File(data(), "overflow-bank.yml").toPath(), "banks:\n"
                + "  " + alice + ":\n    STANDARD-EMERALD:\n      mode: STANDARD\n      material: EMERALD\n      name: Emerald\n"
                + "      amount: \"100\"\n");
            OverflowBankStore bank = new OverflowBankStore(env.plugin);
            // Any later bank change rewrites the file from memory.
            assertTrue(bank.credit(bob, new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald"), 5),
                "precondition: an unrelated bank save succeeded");
            String onDisk = Files.readString(new File(data(), "overflow-bank.yml").toPath());
            assertTrue(onDisk.contains(alice.toString()),
                "BUG P5: alice's banked \"100\" emeralds (quoted amount) were dropped from overflow-bank.yml by the next save: "
                    + onDisk.replace('\n', '|'));
        }
    }

    // ---------------------------------------------------------------- P9

    @Test
    void anExtremeExponentIsRejectedNotThrown() {
        try {
            BigDecimal parsed = Money.parse("1E+2147483647");
            assertEquals(null, parsed, "an absurd value must be refused");
        } catch (ArithmeticException e) {
            fail("BUG P9: Money.parse(\"1E+2147483647\") threw " + e
                + " (only NumberFormatException is caught; the budget loader calls it from onEnable)");
        }
    }

    @Test
    void anExtremeBudgetBalanceDoesNotStopTheStoreLoading() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            Files.writeString(new File(data(), "dealer-budgets.yml").toPath(),
                "dealers:\n  vip:\n    live-balance: '1E+2147483647'\n");
            try {
                new DealerBudgetStore(env.plugin);
            } catch (ArithmeticException e) {
                fail("BUG P9: one hand-edited live-balance makes new DealerBudgetStore (run in onEnable) throw " + e);
            }
        }
    }

    // ---------------------------------------------------------------- V1

    @Test
    @Tag("known-issue") // economy plugins do not fill in the moved amount reliably
    void aVaultWithdrawalIsCountedAsWhatTheEconomyMoved() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.VAULT, Material.EMERALD)) {
            when(env.plugin.getVaultHook().isEconomyAvailable()).thenReturn(true);
            Economy rounding = mock(Economy.class);
            when(env.plugin.getVaultHook().getEconomy()).thenReturn(rounding);
            when(rounding.getBalance(any(OfflinePlayer.class))).thenReturn(1000.0);
            // An economy that reports success but moved a different amount (here: half).
            when(rounding.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> {
                double asked = call.getArgument(1);
                return new EconomyResponse(asked / 2, 1000 - asked / 2, EconomyResponse.ResponseType.SUCCESS, null);
            });
            MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
            int taken = new VaultCurrencyProvider(env.plugin).withdraw(p.player, "coin", 100);
            assertEquals(50, taken, "V1: provider reported " + taken + " taken while the economy's response says it moved 50"
                + " (resp.amount is never read; only transactionSuccess)");
        }
    }

    // ---------------------------------------------------------------- V2

    @Test
    @Tag("known-issue") // item-stacking plugins cancel drops they have already merged; banking those would pay twice
    void aDropTheWorldRefusedIsBankedNotLost() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            OverflowBankService bank = env.enableOverflowBank("DROP");
            MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
            CraftLikeInventory inv = new CraftLikeInventory();
            inv.fillStorage(Material.COBBLESTONE);
            p.useInventory(inv.inventory);
            World world = mock(World.class);
            // A protection plugin cancels ItemSpawnEvent: the server hands back an entity that never entered the world.
            when(world.dropItemNaturally(any(Location.class), any(ItemStack.class))).thenAnswer(call -> {
                Item item = mock(Item.class);
                when(item.isValid()).thenReturn(false);
                when(item.isDead()).thenReturn(true);
                return item;
            });
            when(p.player.getWorld()).thenReturn(world);
            BankedCurrency emerald = new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald");

            ItemDeliveryOutcome outcome = bank.deliver(p.player, emerald, 200);
            long banked = env.plugin.getOverflowBankStore().balanceOf(p.id, emerald);
            assertEquals(200L, banked + outcome.unsettled(),
                "BUG V2: 200 emeralds went to drops the world refused; outcome says dropped=" + outcome.dropped()
                    + ", banked=" + banked + ", unsettled=" + outcome.unsettled() + ", so the player keeps nothing");
        }
    }

    // ---------------------------------------------------------------- BR1

    /**
     * Review 53's no-crash form: a LIMITED Slots dealer reserves and credits the
     * stake, the player's debit fails, the cancellation's first write fails
     * (kept in memory only), then the server stops cleanly. onDisable
     * (Nccasino.java:129-161) never retries it; the next start closes the
     * reservation at 0 and the dealer keeps a stake nobody paid.
     */
    @Test
    @Tag("known-issue") // needs a second file the budget can be written to while the disk is broken
    void anUnpaidStakeIsNotLeftWithTheDealerAfterACleanRestart() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            env.config.set("dealers.slots.budget.mode", "LIMITED");
            env.config.set("dealers.slots.budget.underwriting-baseline", "100");
            env.config.set("dealers.slots.budget.guaranteed-worst-case-rounds", "1");
            DealerBudgetStore store = new DealerBudgetStore(env.plugin);
            DealerBudgetService service = new DealerBudgetService(env.plugin, store);
            BankedCurrency emerald = new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald");
            UUID player = UUID.randomUUID();

            // SlotsMachine.DealerBudgetUnderwriting.underwrite: reserve (stake 10 credited) before the debit.
            Commitment c = service.reserve("slots", player, "Slots", "session-spin-1", emerald, Exposure.of(10, 50));
            assertTrue(c.isAccepted(), "precondition: the spin was underwritten");
            // 10c escrow model: the stake is held in escrow, not credited to the dealer's balance.
            assertEquals(0, Money.of(100).compareTo(store.liveBalance("slots")), "precondition: dealer funded with 100");
            assertEquals(0, Money.of(10).compareTo(store.escrowedTotal("slots")), "precondition: stake 10 escrowed");

            // The player's debit fails; cancel() refunds the stake out of the dealer -- but that write fails.
            File tmp = new File(data(), "dealer-budgets.yml.tmp");
            assertTrue(tmp.mkdirs(), "fixture: block the temp file");
            Files.writeString(new File(tmp, "keep").toPath(), "x");
            Settlement cancelled = service.refund("slots", c, Money.of(10));
            assertEquals(Settlement.Status.FAILED, cancelled.status(), "precondition: the cancellation could not be saved");

            // Clean stop (nothing in onDisable touches the budget service), disk repaired, clean start.
            assertTrue(new File(tmp, "keep").delete() && tmp.delete(), "fixture: unblock");
            DealerBudgetStore restarted = new DealerBudgetStore(env.plugin);
            List<String> lines = restarted.closeReservationsFromEarlierRuns();
            BigDecimal after = restarted.liveBalance("slots");
            assertEquals(0, Money.of(100).compareTo(after),
                "BUG BR1: after a clean restart the LIMITED dealer holds " + Money.store(after)
                    + " (funded 100; the player never paid the 10 stake). Startup said: " + lines);
        }
    }
}
