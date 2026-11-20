package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
import org.bukkit.persistence.PersistentDataContainer;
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
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.entities.Menu;
import org.nc.nccasino.games.TestGame.TestServer;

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
            when(admin.player.getLocation()).thenReturn(new Location(mock(World.class), 0, 64, 0));
            GameOptionsMenu create = new GameOptionsMenu(admin.player, env.plugin, "fresh");
            org.bukkit.entity.LivingEntity dealer = mock(org.bukkit.entity.LivingEntity.class);
            when(dealer.getPersistentDataContainer()).thenReturn(mapPdc());
            GameOptionsMenu edit = new GameOptionsMenu(UUID.randomUUID(), admin.player, env.plugin, dealer, p -> { });
            for (GameOptionsMenu menu : List.of(create, edit)) {
                @SuppressWarnings("unchecked")
                Map<Menu.SlotOption, Integer> slots = (Map<Menu.SlotOption, Integer>) PvpSpectatorLeaveProofTest
                    .field(menu, Menu.class, "slotMapping");
                assertFalse(slots.containsKey(Menu.SlotOption.TEST_GAME),
                    "the picker exposes a Test Game button at slot " + slots.get(Menu.SlotOption.TEST_GAME));
                assertTrue(slots.containsKey(Menu.SlotOption.COIN_FLIP), "precondition: the picker has real game buttons");
            }
        }
    }

    /**
     * Once reached (hand-edited config, then nccasino.adminmenu to open it),
     * the Test Game pays the winner both stakes although only seat 1 ever
     * paid: ACCEPT_BET takes nothing from seat 2 (TestServer.handleAcceptBet,
     * "seat2Bet = seat1Bet"). Every round mints seat 1's stake.
     */
    @Test
    void testGameSeatTwoNeverPaysButIsPaidBothStakes() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            PvpSpectatorLeaveProofTest.skullAwareItems();
            TestServer server = new TestServer(UUID.randomUUID(), env.plugin, "test");
            Field random = TestServer.class.getDeclaredField("random");
            random.setAccessible(true);
            random.set(server, new Random() {
                @Override
                public boolean nextBoolean() {
                    return false; // seat 2 wins this flip
                }
            });
            MinesSlotsProofEnv.TestPlayer one = PvpSpectatorLeaveProofTest.seated(env);
            CraftLikeInventory twoInv = new CraftLikeInventory();
            MinesSlotsProofEnv.TestPlayer two = env.new TestPlayer();
            two.useInventory(twoInv.inventory);
            Client c1 = server.getOrCreateClient(one.player);
            Client c2 = server.getOrCreateClient(two.player);
            server.onClientUpdate(c1, "SIT", 0);
            server.onClientUpdate(c2, "SIT", 1);
            // Seat 1's client has already taken 10 from seat 1 (Client.handleBet) before it sends this.
            server.onClientUpdate(c1, "PLACE_BET", 10.0);
            assertEquals(0, twoInv.countAll(Material.EMERALD), "precondition: seat 2 holds no currency at all");
            server.onClientUpdate(c2, "ACCEPT_BET", null);
            int paid = twoInv.countAll(Material.EMERALD);
            assertEquals(0, paid, "BUG B14 (new detail): seat 2 staked nothing and was paid " + paid
                + " emeralds; the pot is seat 1's 10 counted twice, so each round mints 10");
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
