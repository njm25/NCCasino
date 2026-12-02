package org.nc.nccasino.payout;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.economy.VaultHook;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PendingPayoutStoreTest {

    @TempDir
    Path tempDir;

    private Nccasino plugin;
    private VaultHook vaultHook;
    private Economy economy;
    private OverflowBankStore overflowBankStore;

    @BeforeEach
    void setUp() {
        plugin = mock(Nccasino.class);
        vaultHook = mock(VaultHook.class);
        economy = mock(Economy.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("PendingPayoutStoreTest"));
        when(plugin.getVaultHook()).thenReturn(vaultHook);
        when(vaultHook.isEconomyAvailable()).thenReturn(true);
        when(vaultHook.getEconomy()).thenReturn(economy);

        // Item payouts are handed over through the overflow bank, so the
        // store needs a real one to deliver into.
        org.bukkit.configuration.file.FileConfiguration config =
            new org.bukkit.configuration.file.YamlConfiguration();
        config.set(OverflowSettings.PATH_MODE, "BANK");
        when(plugin.getConfig()).thenReturn(config);
        org.nc.nccasino.helpers.Preferences preferences =
            mock(org.nc.nccasino.helpers.Preferences.class);
        when(preferences.getOverflowPreference()).thenReturn(null);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        overflowBankStore = new OverflowBankStore(plugin);
        when(plugin.getOverflowBankStore()).thenReturn(overflowBankStore);
        when(plugin.getOverflowBankService())
            .thenReturn(new OverflowBankService(plugin, overflowBankStore));
    }

    @Test
    void addedPayoutSurvivesStoreReloadWithFullCurrencySnapshot() {
        UUID playerId = UUID.randomUUID();
        PendingPayout payout = PendingPayout.create(
            playerId, "Roulette", "roulette-a", CurrencyMode.CUSTOM,
            "EMERALD", "Casino Token", 37, "won on red");
        PendingPayoutStore first = new PendingPayoutStore(plugin);

        assertTrue(first.addPendingPayout(payout));
        PendingPayoutStore reloaded = new PendingPayoutStore(plugin);

        assertEquals(java.util.List.of(payout), reloaded.getPending(playerId));
        assertTrue(new File(tempDir.toFile(), "data/pending-payouts.yml").isFile());
    }

    @Test
    void aPayoutOwedWhileTheFileIsUnreadableIsKeptInMemoryNotLost() throws Exception {
        File file = new File(tempDir.toFile(), "data/pending-payouts.yml");
        file.getParentFile().mkdirs();
        java.nio.file.Files.writeString(file.toPath(), "payouts: [unclosed\n");
        String original = java.nio.file.Files.readString(file.toPath());
        UUID playerId = UUID.randomUUID();
        PendingPayoutStore store = new PendingPayoutStore(plugin);

        assertTrue(store.addPendingPayout(payout(playerId, UUID.randomUUID(), 25)),
            "the payout is still owed, not dropped");
        assertTrue(store.hasPending(playerId));
        assertEquals(original, java.nio.file.Files.readString(file.toPath()), "the unreadable file is left alone");
    }

    @Test
    void zeroValueOutcomeIsDeliveredAndRemovedWithoutTouchingEconomy() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = payout(playerId, UUID.randomUUID(), 0);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult result = store.attemptDeliver(player);

        assertEquals(java.util.List.of(payout), result.delivered());
        assertTrue(result.stillPending().isEmpty());
        assertFalse(store.hasPending(playerId));
        verify(economy, never()).depositPlayer(any(Player.class), any(Double.class));
    }

    @Test
    void owedPayoutsKeepTheirCurrencyAcrossARestartAfterTheDealerSwitched() {
        // Owed while the dealer played for diamonds and dollars ...
        UUID playerId = UUID.randomUUID();
        PendingPayout diamonds = new PendingPayout(UUID.randomUUID(), playerId, "Coin Flip", "cf",
            CurrencyMode.STANDARD, "DIAMOND", "Diamond", 64, 1L, "refund");
        PendingPayout dollars = new PendingPayout(UUID.randomUUID(), playerId, "Baccarat", "bac",
            CurrencyMode.VAULT, null, "Dollar", 19.8, 2L, "refund");
        PendingPayoutStore beforeRestart = new PendingPayoutStore(plugin);
        assertTrue(beforeRestart.addPendingPayout(diamonds));
        assertTrue(beforeRestart.addPendingPayout(dollars));
        // ... then the dealers switched: cf to Vault, bac to emeralds.
        plugin.getConfig().set("dealers.cf.currency.mode", "VAULT");
        plugin.getConfig().set("dealers.bac.currency.mode", "STANDARD");
        plugin.getConfig().set("dealers.bac.currency.material", "EMERALD");

        PendingPayoutStore afterRestart = new PendingPayoutStore(plugin);
        assertEquals(java.util.List.of(diamonds, dollars), afterRestart.getPending(playerId));
        Player player = player(playerId);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getStorageContents()).thenReturn(new ItemStack[36]);
        when(inventory.addItem(any(ItemStack[].class))).thenReturn(new HashMap<>());
        when(economy.depositPlayer(player, 19.8)).thenReturn(success(19.8));

        DeliveryResult result = afterRestart.attemptDeliver(player);

        assertEquals(2, result.delivered().size());
        verify(inventory).addItem(argThat((ItemStack item) ->
            item.getType() == Material.DIAMOND && item.getAmount() == 64));
        verify(economy, times(1)).depositPlayer(player, 19.8);
        verify(economy, never()).depositPlayer(any(Player.class), eq(64.0));
        verify(inventory, never()).addItem(argThat((ItemStack item) -> item.getType() == Material.EMERALD));
    }

    @Test
    void successfulVaultPayoutIsDepositedOnceAndDurablyRemoved() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = payout(playerId, UUID.randomUUID(), 50);
        when(economy.depositPlayer(player, 50.0)).thenReturn(success(50));
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult first = store.attemptDeliver(player);
        DeliveryResult second = store.attemptDeliver(player);

        assertEquals(java.util.List.of(payout), first.delivered());
        assertTrue(second.isEmpty());
        verify(economy, times(1)).depositPlayer(player, 50.0);
        assertFalse(new PendingPayoutStore(plugin).hasPending(playerId));
    }

    @Test
    void failedVaultDepositStaysPendingAndCanSucceedOnRetry() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = payout(playerId, UUID.randomUUID(), 25);
        when(economy.depositPlayer(player, 25.0))
            .thenReturn(failure(25))
            .thenReturn(success(25));
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult failed = store.attemptDeliver(player);
        assertEquals(java.util.List.of(payout), failed.stillPending());
        assertTrue(store.hasPending(playerId));
        assertTrue(new PendingPayoutStore(plugin).hasPending(playerId));

        DeliveryResult retried = store.attemptDeliver(player);
        assertEquals(java.util.List.of(payout), retried.delivered());
        assertFalse(store.hasPending(playerId));
        verify(economy, times(2)).depositPlayer(player, 25.0);
    }

    @Test
    void addingSameRecordTwiceCannotProduceDuplicatePayment() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = payout(playerId, UUID.randomUUID(), 10);
        when(economy.depositPlayer(player, 10.0)).thenReturn(success(10));
        PendingPayoutStore store = new PendingPayoutStore(plugin);

        assertTrue(store.addPendingPayout(payout));
        assertTrue(store.addPendingPayout(payout));
        assertEquals(1, store.getPending(playerId).size());
        store.attemptDeliver(player);

        verify(economy, times(1)).depositPlayer(player, 10.0);
    }

    @Test
    void collidingIdWithDifferentContentsIsRejectedWithoutReplacingOriginal() {
        UUID playerId = UUID.randomUUID();
        UUID payoutId = UUID.randomUUID();
        PendingPayout original = payout(playerId, payoutId, 10);
        PendingPayout collision = payout(playerId, payoutId, 999);
        PendingPayoutStore store = new PendingPayoutStore(plugin);

        assertTrue(store.addPendingPayout(original));
        assertFalse(store.addPendingPayout(collision));
        assertTrue(store.isHeld(original));
        assertFalse(store.isHeld(collision), "a refused record is not held: only then may a caller pay directly");

        assertEquals(java.util.List.of(original), store.getPending(playerId));
    }

    @Test
    void payoutForDifferentPlayerIsNotDeliveredOnThisJoin() {
        UUID owedPlayer = UUID.randomUUID();
        PendingPayout payout = payout(owedPlayer, UUID.randomUUID(), 15);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult result = store.attemptDeliver(player(UUID.randomUUID()));

        assertTrue(result.isEmpty());
        assertTrue(store.hasPending(owedPlayer));
        verify(economy, never()).depositPlayer(any(Player.class), eq(15.0));
    }

    @Test
    void standardItemPayoutAddsSnapshottedMaterialToInventory() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getStorageContents()).thenReturn(new ItemStack[36]);
        when(inventory.addItem(any(ItemStack[].class))).thenReturn(new HashMap<>());
        PendingPayout payout = itemPayout(playerId, "EMERALD", 32);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult result = store.attemptDeliver(player);

        assertEquals(java.util.List.of(payout), result.delivered());
        verify(inventory).addItem(argThat((ItemStack item) ->
            item.getType() == Material.EMERALD && item.getAmount() == 32));
        assertFalse(store.hasPending(playerId));
    }

    @Test
    void itemOverflowIsBankedRatherThanDroppedOrLost() {
        // Before overflow banking this dropped the remainder on the ground,
        // where it could despawn or be stolen. It is now recorded as a bank
        // balance the player already owns and can claim when they make room.
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PlayerInventory inventory = mock(PlayerInventory.class);
        World world = mock(World.class);
        Location location = mock(Location.class);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(location);
        // A completely full inventory: nothing can be handed over directly.
        ItemStack[] full = new ItemStack[36];
        for (int i = 0; i < full.length; i++) {
            full[i] = new ItemStack(Material.COBBLESTONE, 64);
        }
        when(inventory.getStorageContents()).thenReturn(full);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(itemPayout(playerId, "EMERALD", 32)));

        DeliveryResult result = store.attemptDeliver(player);

        assertEquals(1, result.delivered().size(),
            "the pending obligation is fully resolved once the remainder is banked");
        assertFalse(store.hasPending(playerId));
        assertEquals(32L, overflowBankStore.balanceOf(
            playerId, new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Casino Token")));
        verify(world, never()).dropItemNaturally(any(Location.class), any(ItemStack.class));
    }

    @Test
    void fractionalItemPayoutThatMovesNothingIsKeptWhole() {
        // 2.5 rounds to 2 or 3 at random. Whichever way it rounds, a delivery
        // that moved nothing must leave the full 2.5 owed, never 2.
        OverflowBankService refusingBank = mock(OverflowBankService.class);
        when(refusingBank.deliver(any(Player.class), any(BankedCurrency.class), org.mockito.ArgumentMatchers.anyLong()))
            .thenAnswer(call -> ItemDeliveryOutcome.allUnsettled(call.getArgument(2)));
        when(plugin.getOverflowBankService()).thenReturn(refusingBank);
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = itemPayout(playerId, "EMERALD", 2.5);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        for (int attempt = 0; attempt < 40; attempt++) {
            DeliveryResult result = store.attemptDeliver(player);
            assertTrue(result.delivered().isEmpty());
            assertEquals(java.util.List.of(payout), store.getPending(playerId));
        }
        assertEquals(java.util.List.of(payout), new PendingPayoutStore(plugin).getPending(playerId));
    }

    @Test
    void invalidSnapshottedMaterialLeavesPayoutPending() {
        UUID playerId = UUID.randomUUID();
        Player player = player(playerId);
        PendingPayout payout = itemPayout(playerId, "NOT_A_REAL_MATERIAL", 5);
        PendingPayoutStore store = new PendingPayoutStore(plugin);
        assertTrue(store.addPendingPayout(payout));

        DeliveryResult result = store.attemptDeliver(player);

        assertEquals(java.util.List.of(payout), result.stillPending());
        assertTrue(store.hasPending(playerId));
    }

    @Test
    void failedDiskWriteKeepsThePayoutOwedInMemory() throws Exception {
        // Was failedDiskWriteRollsBackInMemoryAddition: a failed write used to
        // drop the debt (P4/B12). It is now kept and retried.
        File blockedDataFolder = Files.createFile(tempDir.resolve("not-a-directory")).toFile();
        when(plugin.getDataFolder()).thenReturn(blockedDataFolder);
        UUID playerId = UUID.randomUUID();
        PendingPayoutStore store = new PendingPayoutStore(plugin);

        // Neither pending-payouts.yml nor the journal can be written here, so
        // the store reports it as not durable, but the player is still owed it.
        PendingPayout held = payout(playerId, UUID.randomUUID(), 10);
        assertFalse(store.addPendingPayout(held));
        assertTrue(store.hasPending(playerId));
        // Mines, Dragon and Slots pay directly only when this is false; a held
        // record is delivered later, so paying it now as well would pay twice.
        assertTrue(store.isHeld(held));
        assertFalse(store.flush());
    }

    private Player player(UUID playerId) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        return player;
    }

    private PendingPayout payout(UUID playerId, UUID payoutId, double amount) {
        return new PendingPayout(
            payoutId, playerId, "Roulette", "roulette-a", CurrencyMode.VAULT,
            null, "Dollar", amount, 123456789L, "test outcome");
    }

    private PendingPayout itemPayout(UUID playerId, String material, double amount) {
        return new PendingPayout(
            UUID.randomUUID(), playerId, "Mines", "mines-a", CurrencyMode.STANDARD,
            material, "Emerald", amount, 123456789L, "test item payout");
    }

    private EconomyResponse success(double amount) {
        return new EconomyResponse(amount, amount, EconomyResponse.ResponseType.SUCCESS, null);
    }

    private EconomyResponse failure(double amount) {
        return new EconomyResponse(amount, 0, EconomyResponse.ResponseType.FAILURE, "test failure");
    }
}
