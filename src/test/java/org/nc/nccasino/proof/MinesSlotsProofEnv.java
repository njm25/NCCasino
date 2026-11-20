package org.nc.nccasino.proof;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockito.MockedStatic;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyManager;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.CurrencyProvider;
import org.nc.nccasino.currency.StandardItemCurrencyProvider;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.economy.VaultHook;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;

/**
 * Agent B's shared stand-in for a running server: static Bukkit and JavaPlugin
 * mocks, a tick scheduler, a plugin mock wired the way the game classes read
 * it, a Vault economy that keeps a real balance, and players whose open window
 * and inventory behave like CraftBukkit's.
 */
final class MinesSlotsProofEnv implements AutoCloseable {

    final MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
    final MockedStatic<JavaPlugin> javaPlugin = mockStatic(JavaPlugin.class);
    final ProofKit.TickScheduler scheduler = new ProofKit.TickScheduler();
    final Nccasino plugin = mock(Nccasino.class);
    final YamlConfiguration config = new YamlConfiguration();
    final List<Player> online = new ArrayList<>();
    final Preferences preferences = mock(Preferences.class);
    final FakeEconomy economy = new FakeEconomy();
    final CurrencyManager currencyManager = mock(CurrencyManager.class);
    final List<String> severeLogs = new ArrayList<>();

    MinesSlotsProofEnv(File dataFolder, CurrencyMode mode, Material currency) {
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler.asBukkit());
        PluginManager pluginManager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> holderInventory(call.getArgument(0), call.getArgument(1)));
        ItemFactory factory = ProofKit.itemFactory();
        // Meta equality as the server has it for our purposes: no meta equals no meta,
        // a meta equals only itself. Makes hasItemMeta() false for plain stacks and
        // lets plain stacks of one material be similar (stack together).
        when(factory.equals(any(), any())).thenAnswer(call -> {
            Object a = call.getArgument(0);
            Object b = call.getArgument(1);
            return a == b;
        });
        // On the server every CraftMetaItem implements Damageable, and ItemStack.getDurability()
        // casts to it (via isSimilar when stacks merge), so fresh metas must be Damageable too.
        when(factory.getItemMeta(any(Material.class))).thenAnswer(call -> {
            org.bukkit.inventory.meta.Damageable meta = mock(org.bukkit.inventory.meta.Damageable.class);
            when(meta.clone()).thenReturn(meta);
            return meta;
        });
        bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> registryFor(call.getArgument(0)));
        bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(call -> new ArrayList<>(online));
        bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenAnswer(call -> online.stream()
            .filter(p -> p.getUniqueId().equals(call.getArgument(0))).findFirst().orElse(null));
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("MinesSlotsProofEnv"));
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenReturn(plugin);

        Logger logger = Logger.getLogger("MinesSlotsProofEnv-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.addHandler(new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                    severeLogs.add(record.getLevel() + " " + record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });

        when(plugin.getName()).thenReturn("NCCasino");
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        when(plugin.getCurrencyMode(anyString())).thenReturn(mode);
        when(plugin.getCurrencyName(anyString())).thenReturn("Emerald");
        when(plugin.getCurrency(anyString())).thenReturn(currency);
        when(plugin.getChipValue(anyString(), anyInt())).thenAnswer(call -> switch ((int) call.getArgument(1)) {
            case 1 -> 1.0;
            case 2 -> 5.0;
            case 3 -> 10.0;
            case 4 -> 25.0;
            default -> 50.0;
        });
        when(plugin.getChipDisplayName(any(), any(), anyDouble())).thenReturn("chip");
        when(plugin.formatWagerDisplay(any(), any(), anyDouble())).thenAnswer(call -> String.valueOf((double) call.getArgument(2)));
        when(plugin.owedPayoutCountsOfOnlinePlayers()).thenReturn(new HashMap<>());

        LocalizationService localization = mock(LocalizationService.class, call ->
            call.getMethod().getName().equals("text") && call.getArguments().length > 1
                ? String.valueOf(call.getArguments()[1]) : null);
        when(plugin.getLocalization()).thenReturn(localization);

        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.OFF);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);

        VaultHook hook = mock(VaultHook.class);
        Economy eco = economy.asVault();
        when(hook.getEconomy()).thenReturn(eco);
        when(plugin.getVaultHook()).thenReturn(hook);

        CurrencyProvider provider = mode == CurrencyMode.VAULT
            ? new VaultCurrencyProvider(plugin)
            : new StandardItemCurrencyProvider(plugin);
        when(currencyManager.getProvider(anyString())).thenReturn(provider);
        when(plugin.getCurrencyManager()).thenReturn(currencyManager);
    }

    /** A real overflow bank (store file in the temp data folder) in the given payouts.overflow-mode. */
    org.nc.nccasino.payout.OverflowBankService enableOverflowBank(String mode) {
        config.set(org.nc.nccasino.payout.OverflowSettings.PATH_MODE, mode);
        org.nc.nccasino.payout.OverflowBankStore store = new org.nc.nccasino.payout.OverflowBankStore(plugin);
        org.nc.nccasino.payout.OverflowBankService service = new org.nc.nccasino.payout.OverflowBankService(plugin, store);
        when(plugin.getOverflowBankStore()).thenReturn(store);
        when(plugin.getOverflowBankService()).thenReturn(service);
        return service;
    }

    @Override
    public void close() {
        javaPlugin.close();
        bukkit.close();
    }

    /** An inventory that remembers items and reports its holder, as Bukkit.createInventory's would. */
    static Inventory holderInventory(InventoryHolder holder, int size) {
        Inventory inventory = ProofKit.inventory(size);
        when(inventory.getHolder()).thenReturn(holder);
        return inventory;
    }

    /**
     * ItemType answers null, so {@code Material#getMaxStackSize()} takes its own
     * fallback of 64 (spigot-api 1.21.11 bytecode: {@code asItemType() == null ? 64}).
     * Every other registry answers mocks.
     */
    private static Object registryFor(Class<?> type) {
        if (type == ItemType.class) {
            return mock(Registry.class);
        }
        return ProofKit.registry(type);
    }

    /** A player with a real open-window slot, a world and a location. */
    final class TestPlayer {
        final UUID id = UUID.randomUUID();
        final Player player = mock(Player.class);
        final AtomicReference<Inventory> top = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final List<String> messages = new ArrayList<>();
        PlayerInventory inventory;

        TestPlayer() {
            when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn("p-" + id.toString().substring(0, 4));
            when(player.isOnline()).thenReturn(true);
            when(player.getWorld()).thenReturn(mock(World.class));
            when(player.getLocation()).thenReturn(mock(Location.class));
            InventoryView view = mock(InventoryView.class);
            when(view.getTopInventory()).thenAnswer(call -> top.get());
            when(player.getOpenInventory()).thenReturn(view);
            doAnswer(call -> {
                closes.incrementAndGet();
                top.set(null);
                return null;
            }).when(player).closeInventory();
            doAnswer(call -> {
                top.set(call.getArgument(0));
                return view;
            }).when(player).openInventory(any(Inventory.class));
            doAnswer(call -> {
                messages.add(call.getArgument(0));
                return null;
            }).when(player).sendMessage(anyString());
            online.add(player);
        }

        void useInventory(PlayerInventory playerInventory) {
            this.inventory = playerInventory;
            when(player.getInventory()).thenReturn(playerInventory);
        }

        /** A left click on {@code slot} of the window this player has open, routed the way DealerInteractListener routes it. */
        InventoryClickEvent click(int slot) {
            Inventory window = top.get();
            InventoryClickEvent event = mock(InventoryClickEvent.class);
            when(event.getInventory()).thenReturn(window);
            when(event.getClickedInventory()).thenReturn(window);
            when(event.getWhoClicked()).thenReturn(player);
            when(event.getSlot()).thenReturn(slot);
            when(event.getRawSlot()).thenReturn(slot);
            ItemStack current = window == null ? null : window.getItem(slot);
            when(event.getCurrentItem()).thenReturn(current);
            return event;
        }
    }

    /** A Vault economy holding one exact balance per player (doubles are exact for integers below 2^53). */
    static final class FakeEconomy {
        final Map<UUID, Double> balances = new HashMap<>();
        boolean failWithdrawals;
        boolean failDeposits;
        final List<Double> withdrawals = new ArrayList<>();
        final List<Double> deposits = new ArrayList<>();

        double balance(UUID id) {
            return balances.getOrDefault(id, 0.0);
        }

        void set(UUID id, double amount) {
            balances.put(id, amount);
        }

        Economy asVault() {
            Economy economy = mock(Economy.class);
            when(economy.getBalance(any(OfflinePlayer.class)))
                .thenAnswer(call -> balance(((OfflinePlayer) call.getArgument(0)).getUniqueId()));
            when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> {
                UUID id = ((OfflinePlayer) call.getArgument(0)).getUniqueId();
                double amount = call.getArgument(1);
                if (failWithdrawals || amount > balance(id)) {
                    return new EconomyResponse(0, balance(id), EconomyResponse.ResponseType.FAILURE, "refused");
                }
                withdrawals.add(amount);
                balances.put(id, balance(id) - amount);
                return new EconomyResponse(amount, balance(id), EconomyResponse.ResponseType.SUCCESS, null);
            });
            when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> {
                UUID id = ((OfflinePlayer) call.getArgument(0)).getUniqueId();
                double amount = call.getArgument(1);
                if (failDeposits) {
                    return new EconomyResponse(0, balance(id), EconomyResponse.ResponseType.FAILURE, "economy down");
                }
                deposits.add(amount);
                balances.put(id, balance(id) + amount);
                return new EconomyResponse(amount, balance(id), EconomyResponse.ResponseType.SUCCESS, null);
            });
            return economy;
        }
    }
}
