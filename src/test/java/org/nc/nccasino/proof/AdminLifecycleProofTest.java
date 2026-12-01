package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Villager;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.commands.CommandExecution;
import org.nc.nccasino.components.GameOptionsMenu;
import org.nc.nccasino.currency.CurrencyManager;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.DealerCurrencySettings;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.economy.VaultHook;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.entities.Menu;
import org.nc.nccasino.games.Blackjack.BlackjackInventory;
import org.nc.nccasino.listeners.DealerInteractListener;

import net.milkbowl.vault.economy.Economy;

/** Admin and lifecycle findings from the 1.5.0 audit: B23, V4, Q1, B14. */
class AdminLifecycleProofTest {

    @TempDir
    File dataFolder;

    // ---------------------------------------------------------------- B23

    @Test
    void consoleDeleteIsRefusedNotThrown() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            CommandExecution ncc = new CommandExecution(env.plugin);
            ConsoleCommandSender console = mock(ConsoleCommandSender.class);
            when(console.hasPermission(anyString())).thenReturn(true);
            when(console.getName()).thenReturn("CONSOLE");
            try {
                ncc.onCommand(console, mock(Command.class), "ncc", new String[] {"delete", "vip"});
            } catch (ClassCastException e) {
                fail("BUG B23: console `/ncc delete vip` passed the shared permission checks and threw " + e);
            }
        }
    }

    // ---------------------------------------------------------------- V4

    @Test
    void anEconomyRegisteredAfterEnableIsUsed() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.VAULT, Material.EMERALD)) {
            org.bukkit.plugin.PluginManager pm = Bukkit.getPluginManager();
            when(pm.getPlugin("Vault")).thenReturn(mock(Plugin.class));
            ServicesManager services = mock(ServicesManager.class);
            env.bukkit.when(Bukkit::getServicesManager).thenReturn(services);
            when(services.getRegistration(Economy.class)).thenReturn(null);

            // onEnable order (Nccasino.java:298-302): hook once, then build the currency manager.
            VaultHook hook = new VaultHook(env.plugin);
            when(env.plugin.getVaultHook()).thenReturn(hook);
            hook.hookAndLog();
            CurrencyManager currencies = new CurrencyManager(env.plugin);
            env.config.set("dealers.vip.currency.mode", "VAULT");
            assertFalse(hook.isEconomyAvailable(), "precondition: no economy yet when NCCasino enabled");

            // The economy plugin enables after NCCasino and registers with Vault.
            Economy economy = env.economy.asVault();
            when(economy.getName()).thenReturn("LateEconomy");
            RegisteredServiceProvider<Economy> rsp =
                new RegisteredServiceProvider<>(Economy.class, economy, ServicePriority.Normal, mock(Plugin.class));
            when(services.getRegistration(Economy.class)).thenReturn(rsp);

            CurrencyMode mode = DealerCurrencySettings.getMode(env.plugin, "vip");
            Object provider = currencies.getProvider("vip");
            assertTrue(hook.isEconomyAvailable() && mode == CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider,
                "BUG V4: a Vault economy registered after NCCasino enabled is never seen: isEconomyAvailable="
                    + hook.isEconomyAvailable() + ", VAULT dealer 'vip' plays as " + mode + " with "
                    + provider.getClass().getSimpleName());
        }
    }

    // ---------------------------------------------------------------- Q1

    @Test
    void aCreateMenuLeftOpenDoesNotOverwriteADealerMadeMeanwhile() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            PvpSpectatorLeaveProofTest.stubTable(env);
            when(env.plugin.getCoinFlipMode(anyString())).thenReturn(org.nc.nccasino.games.CoinFlip.CoinFlipMode.PLAYER_VS_PLAYER);
            World world = mock(World.class);
            when(world.getName()).thenReturn("world");
            Location spot = new Location(world, 10, 64, 10);
            Block block = mock(Block.class);
            when(block.getLocation()).thenAnswer(call -> new Location(world, 10, 64, 10));
            when(world.getBlockAt(any(Location.class))).thenReturn(block);
            Villager body = mock(Villager.class);
            PersistentDataContainer pdc = mapPdc();
            when(body.getPersistentDataContainer()).thenReturn(pdc);
            when(body.getUniqueId()).thenReturn(UUID.randomUUID());
            when(body.getLocation()).thenReturn(spot);
            when(body.getAttribute(any())).thenReturn(mock(AttributeInstance.class));
            when(world.spawnEntity(any(Location.class), any(EntityType.class))).thenReturn(body);

            MinesSlotsProofEnv.TestPlayer adminA = PvpSpectatorLeaveProofTest.seated(env);
            when(adminA.player.getLocation()).thenReturn(spot);

            // Admin A: `/ncc create vip` -- the name is free, the game picker opens and stays open.
            assertFalse(env.config.contains("dealers.vip"), "precondition: vip is free when A opens the picker");
            GameOptionsMenu picker = new GameOptionsMenu(adminA.player, env.plugin, "vip");

            // Meanwhile admin B creates and configures vip: a diamond Roulette dealer with custom chips.
            env.config.set("dealers.vip.game", "Roulette");
            env.config.set("dealers.vip.timer", 45);
            env.config.set("dealers.vip.currency.material", "DIAMOND");
            env.config.set("dealers.vip.currency.name", "Diamond");
            env.config.set("dealers.vip.chip-sizes.size1", 100);
            env.config.set("dealers.vip.chip-sizes.size5", 5000);

            // A clicks Coin Flip in the picker that was left open.
            InventoryClickEvent click = mock(InventoryClickEvent.class);
            picker.handleClick(4, adminA.player, click);

            int spawned = (int) org.mockito.Mockito.mockingDetails(world).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("spawnEntity")).count();
            String summary = "game=" + env.config.getString("dealers.vip.game")
                + ", currency=" + env.config.getString("dealers.vip.currency.material")
                + ", chip1=" + env.config.getInt("dealers.vip.chip-sizes.size1")
                + ", chip5=" + env.config.getInt("dealers.vip.chip-sizes.size5")
                + ", timer=" + env.config.getInt("dealers.vip.timer");
            assertEquals("Roulette", env.config.getString("dealers.vip.game"),
                "BUG Q1: A's stale picker rewrote B's dealer 'vip' to " + summary + " and spawned " + spawned + " more 'vip' mob(s)");
            assertEquals("DIAMOND", env.config.getString("dealers.vip.currency.material"), "BUG Q1: " + summary);
            verify(world, never()).spawnEntity(any(Location.class), any(EntityType.class));
        }
    }

    // ---------------------------------------------------------------- B14

    @Test
    void theAdminGamePickerHasNoTestGameButton() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            MinesSlotsProofEnv.TestPlayer admin = PvpSpectatorLeaveProofTest.seated(env);
            // Location holds its world weakly: keep the mock reachable for the whole test, or a GC
            // mid-test makes getWorld() throw "World unloaded" (seen once in a full-suite run).
            World world = mock(World.class);
            when(admin.player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
            GameOptionsMenu create = new GameOptionsMenu(admin.player, env.plugin, "fresh");
            org.bukkit.entity.LivingEntity dealer = mock(org.bukkit.entity.LivingEntity.class);
            when(dealer.getPersistentDataContainer()).thenReturn(mapPdc());
            GameOptionsMenu edit = new GameOptionsMenu(UUID.randomUUID(), admin.player, env.plugin, dealer, p -> { });
            for (GameOptionsMenu menu : List.of(create, edit)) {
                @SuppressWarnings("unchecked")
                Map<Menu.SlotOption, Integer> slots = (Map<Menu.SlotOption, Integer>) PvpSpectatorLeaveProofTest
                    .field(menu, Menu.class, "slotMapping");
                // Menu.SlotOption.TEST_GAME was removed with the game, so the option is looked for by name.
                assertTrue(slots.keySet().stream().noneMatch(option -> option.name().equals("TEST_GAME")),
                    "the picker exposes a Test Game button: " + slots);
                assertTrue(slots.containsKey(Menu.SlotOption.COIN_FLIP), "precondition: the picker has real game buttons");
            }
            java.lang.ref.Reference.reachabilityFence(world);
        }
    }

    /**
     * The Test Game is removed: its seat 2 staked nothing and was paid both
     * stakes, so every round minted seat 1's stake (the proof was
     * {@code testGameSeatTwoNeverPaysButIsPaidBothStakes}, which drove the
     * removed {@code TestServer} directly). A hand-edited
     * {@code game: Test Game} is now an unknown game name like any other: a
     * rebuild gives the dealer the table every unknown name gets, and the
     * dealer cannot be opened, not even with every permission, so nothing is
     * staked or paid there.
     */
    @Test
    void aDealerConfiguredAsTestGameGetsNoTestGameTableAndMovesNoMoney() {
        for (String gone : List.of("TestServer", "TestClient")) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName("org.nc.nccasino.games.TestGame." + gone),
                "BUG B14: the Test Game class " + gone + " still ships");
        }
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            UUID dealerId = UUID.randomUUID();
            env.config.set("dealers.test.game", "Test Game");
            Villager dealer = mock(Villager.class);
            PersistentDataContainer pdc = mapPdc();
            pdc.set(new NamespacedKey("nccasino", "dealer_villager"), PersistentDataType.BYTE, (byte) 1);
            pdc.set(new NamespacedKey("nccasino", "dealer_unique_id"), PersistentDataType.STRING, dealerId.toString());
            pdc.set(new NamespacedKey("nccasino", "internal_name"), PersistentDataType.STRING, "test");
            when(dealer.getPersistentDataContainer()).thenReturn(pdc);
            when(dealer.getUniqueId()).thenReturn(UUID.randomUUID());
            assertTrue(Dealer.isDealer(dealer) && "test".equals(Dealer.getInternalName(dealer)),
                "precondition: the mob is the dealer 'test'");
            assertEquals("test game", Dealer.canonicalGameName("test game"),
                "BUG B14: 'Test Game' is still one of the plugin's game names");

            try {
                // What a reload or a chunk load does with the dealer's config (Nccasino.reloadDealer).
                Dealer.updateGameType(dealer, env.config.getString("dealers.test.game"), 30, "NCCasino - Test Game",
                    "Dealer", List.of(1, 5, 10, 25, 50), "EMERALD", "Emerald");
                DealerInventory table = DealerInventory.getInventory(dealerId);
                assertTrue(table instanceof BlackjackInventory,
                    "BUG B14: a dealer configured as 'Test Game' was given the table "
                        + (table == null ? null : table.getClass().getName())
                        + ", not the Blackjack table every unknown game name gets");

                CraftLikeInventory purse = new CraftLikeInventory();
                purse.slots[0] = new ItemStack(Material.EMERALD, 10);
                MinesSlotsProofEnv.TestPlayer admin = env.new TestPlayer();
                admin.useInventory(purse.inventory);
                when(admin.player.hasPermission(anyString())).thenReturn(true);

                boolean opened = new DealerInteractListener(env.plugin).handleDealerClick(admin.player, dealer);
                env.scheduler.advance(40);

                assertFalse(opened, "BUG B14: a click on a 'Test Game' dealer was accepted");
                verify(admin.player, never()).openInventory(any(Inventory.class));
                assertNull(admin.top.get(), "BUG B14: a 'Test Game' dealer opened a window");
                assertTrue(admin.messages.contains("interaction.no-game-permission"),
                    "the click is refused the way any unknown game name is, but the player was told " + admin.messages);
                assertEquals(10, purse.countAll(Material.EMERALD), "BUG B14: money moved at a 'Test Game' dealer");
            } finally {
                DealerInventory.inventories.remove(dealerId);
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    /** A PersistentDataContainer that stores what is set, keyed by NamespacedKey. */
    static PersistentDataContainer mapPdc() {
        Map<NamespacedKey, Object> values = new HashMap<>();
        return mock(PersistentDataContainer.class, call -> {
            String name = call.getMethod().getName();
            Object[] a = call.getArguments();
            switch (name) {
                case "set":
                    values.put((NamespacedKey) a[0], a[2]);
                    return null;
                case "get":
                    return values.get(a[0]);
                case "getOrDefault":
                    return values.getOrDefault(a[0], a[2]);
                case "has":
                    return values.containsKey(a[0]);
                case "remove":
                    values.remove(a[0]);
                    return null;
                default:
                    return org.mockito.Mockito.RETURNS_DEFAULTS.answer(call);
            }
        });
    }
}
