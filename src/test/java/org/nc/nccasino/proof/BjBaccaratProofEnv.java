package org.nc.nccasino.proof;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.currency.CurrencyManager;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.payout.PendingPayoutStore;

/**
 * A mocked Bukkit + mocked Nccasino plugin around which the real game
 * classes (BaccaratServer/Client, Roulette BettingTable) run. Money moves
 * through {@link Wallet}, a Vault provider with one balance per player, so
 * a test can read exactly what each player was debited and credited.
 * Optionally a real LIMITED {@link DealerBudgetService} on a temp folder.
 */
public final class BjBaccaratProofEnv implements AutoCloseable {

    public final Nccasino plugin;
    public final ProofKit.TickScheduler scheduler = new ProofKit.TickScheduler();
    public final Wallet wallet = new Wallet();
    public final YamlConfiguration config = new YamlConfiguration();
    public final PendingPayoutStore pending;
    public final File dataFolder;
    public DealerBudgetService budget;
    private final MockedStatic<Bukkit> bukkit;
    private final MockedStatic<JavaPlugin> javaPlugin;
    private final Map<UUID, Player> online = new HashMap<>();
    private final List<UUID> everyPlayer = new ArrayList<>();

    public BjBaccaratProofEnv(double... chips) {
        bukkit = Mockito.mockStatic(Bukkit.class);
        javaPlugin = Mockito.mockStatic(JavaPlugin.class);
        var schedulerMock = scheduler.asBukkit();
        bukkit.when(Bukkit::getScheduler).thenReturn(schedulerMock);
        PluginManager pluginManager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), Mockito.nullable(String.class)))
            .thenAnswer(call -> holderInventory(call.getArgument(0), call.getArgument(1)));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt()))
            .thenAnswer(call -> holderInventory(call.getArgument(0), call.getArgument(1)));
        ItemFactory factory = itemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> ProofKit.registry(call.getArgument(0)));
        bukkit.when(() -> Bukkit.getPlayer(any(UUID.class))).thenAnswer(call -> online.get((UUID) call.getArgument(0)));
        bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(call -> new ArrayList<>(online.values()));
        java.util.logging.Logger logger = java.util.logging.Logger.getLogger("BjBaccaratProofEnv");
        bukkit.when(Bukkit::getLogger).thenReturn(logger);
        bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenAnswer(call -> {
            OfflinePlayer offline = mock(OfflinePlayer.class);
            when(offline.getUniqueId()).thenReturn(call.getArgument(0));
            return offline;
        });

        plugin = mock(Nccasino.class);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenReturn(plugin);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("NCCasino");
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getCurrencyMode(anyString())).thenReturn(CurrencyMode.VAULT);
        when(plugin.getCurrencyName(anyString())).thenReturn("Dollar");
        when(plugin.getCurrency(anyString())).thenReturn(Material.EMERALD);
        when(plugin.getTimer(anyString())).thenReturn(30);
        when(plugin.formatWagerDisplay(any(CurrencyMode.class), anyString(), anyDouble()))
            .thenAnswer(call -> "$" + call.getArgument(2));
        when(plugin.getChipDisplayName(any(CurrencyMode.class), anyString(), anyDouble()))
            .thenAnswer(call -> "$" + call.getArgument(2));
        double[] chipValues = chips.length == 5 ? chips : new double[] {1, 5, 10, 25, 100};
        when(plugin.getChipValue(anyString(), anyInt())).thenAnswer(call -> chipValues[(int) call.getArgument(1) - 1]);

        LocalizationService localization = mock(LocalizationService.class, call -> {
            if (call.getMethod().getReturnType() == String.class) {
                for (int i = 1; i < call.getArguments().length; i++) {
                    if (call.getArgument(i) instanceof String key) {
                        return key;
                    }
                }
                return "text";
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
        when(plugin.getLocalization()).thenReturn(localization);

        Preferences preferences = mock(Preferences.class);
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.OFF);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);

        try {
            dataFolder = Files.createTempDirectory("nccasino-proof").toFile();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        dataFolder.deleteOnExit();
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        pending = new PendingPayoutStore(plugin);
        when(plugin.getPendingPayoutStore()).thenReturn(pending);

        CurrencyManager currencyManager = mock(CurrencyManager.class);
        when(currencyManager.getProvider(anyString())).thenReturn(wallet);
        when(plugin.getCurrencyManager()).thenReturn(currencyManager);
    }

    /**
     * A real LIMITED dealer budget for {@code dealer}: the same set-up the
     * repo's BlackjackDealerBudgetIntegrationTest uses (wide tier so only
     * the live balance limits, no refill), then the live balance set to
     * exactly {@code funding}.
     */
    public DealerBudgetService limitedBudget(String dealer, long funding) {
        DealerBudgetStore store = new DealerBudgetStore(plugin);
        budget = new DealerBudgetService(plugin, store);
        when(plugin.getDealerBudgetService()).thenReturn(budget);
        config.set("dealers." + dealer + ".budget.mode", "LIMITED");
        config.set("dealers." + dealer + ".budget.underwriting-baseline", "100000");
        config.set("dealers." + dealer + ".budget.guaranteed-worst-case-rounds", "1");
        store.ensureInitialFunding(dealer, Money.of(1L), 1L);
        store.setBalance(dealer, Money.ZERO);
        if (funding > 0) {
            store.deposit(dealer, Money.of(funding));
        }
        return budget;
    }

    public BigDecimal ledger(String dealer) {
        return budget.store().liveBalance(dealer);
    }

    public BigDecimal reserved(String dealer) {
        return budget.store().reservedTotal(dealer);
    }

    /** Stakes of open bets held in escrow (the players' money, not in {@link #ledger}). */
    public BigDecimal escrowed(String dealer) {
        return budget.store().escrowedTotal(dealer);
    }

    public Player player(String name, double balance) {
        UUID id = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(ProofKit.playerInventory(new ProofKit.ItemLedger()));
        World world = mock(World.class);
        Location location = mock(Location.class);
        when(location.getWorld()).thenReturn(world);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(location);
        online.put(id, player);
        everyPlayer.add(id);
        wallet.set(player, balance);
        return player;
    }

    public void setOffline(Player player) {
        when(player.isOnline()).thenReturn(false);
        online.remove(player.getUniqueId());
    }

    /** A fresh click event (WagerActionIds keys on the event's identity, so every click needs its own). */
    public static InventoryClickEvent click(InventoryHolder holder, Inventory inventory, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getClickedInventory()).thenReturn(inventory);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getRawSlot()).thenReturn(slot);
        when(event.getSlot()).thenReturn(slot);
        if (inventory != null) {
            ItemStack current = inventory.getItem(slot);
            when(event.getCurrentItem()).thenReturn(current);
        }
        return event;
    }

    @Override
    public void close() {
        try {
            Field field = org.nc.nccasino.session.SessionRegistry.class.getDeclaredField("activeSessions");
            field.setAccessible(true);
            Map<?, ?> sessions = (Map<?, ?>) field.get(null);
            for (UUID id : everyPlayer) {
                sessions.remove(id);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        bukkit.close();
        javaPlugin.close();
    }

    // ---- inventories and items ---------------------------------------------

    private static Inventory holderInventory(InventoryHolder holder, int size) {
        Inventory inventory = ProofKit.inventory(size);
        when(inventory.getHolder()).thenReturn(holder);
        return inventory;
    }

    /** Item metas that remember their display name, lore and enchant flag, and survive clone(). */
    static ItemFactory itemFactory() {
        ItemFactory factory = mock(ItemFactory.class);
        when(factory.getItemMeta(any(Material.class))).thenAnswer(call -> {
            Material type = call.getArgument(0);
            boolean skull = type.name().endsWith("_HEAD") || type.name().endsWith("_SKULL");
            return meta(skull ? SkullMeta.class : ItemMeta.class, new HashMap<>());
        });
        when(factory.isApplicable(any(), any(Material.class))).thenReturn(true);
        when(factory.asMetaFor(any(ItemMeta.class), any(Material.class))).thenAnswer(call -> call.getArgument(0));
        when(factory.equals(any(), any())).thenReturn(false);
        return factory;
    }

    private static ItemMeta meta(Class<? extends ItemMeta> type, Map<String, Object> state) {
        return mock(type, call -> {
            String name = call.getMethod().getName();
            switch (name) {
                case "setDisplayName" -> {
                    state.put("name", call.getArgument(0));
                    return null;
                }
                case "getDisplayName" -> {
                    return state.get("name");
                }
                case "hasDisplayName" -> {
                    return state.get("name") != null;
                }
                case "setLore" -> {
                    state.put("lore", call.getArgument(0) == null ? null : new ArrayList<>((List<?>) call.getArgument(0)));
                    return null;
                }
                case "getLore" -> {
                    Object lore = state.get("lore");
                    return lore == null ? null : new ArrayList<>((List<?>) lore);
                }
                case "hasLore" -> {
                    return state.get("lore") != null;
                }
                case "addEnchant" -> {
                    state.put("enchanted", true);
                    return true;
                }
                case "hasEnchants" -> {
                    return Boolean.TRUE.equals(state.get("enchanted"));
                }
                case "setOwningPlayer" -> {
                    state.put("owner", call.getArgument(0));
                    return true;
                }
                case "getOwningPlayer" -> {
                    return state.get("owner");
                }
                case "hasOwner" -> {
                    return state.get("owner") != null;
                }
                case "clone" -> {
                    return meta(type, new HashMap<>(state));
                }
                default -> {
                    return Mockito.RETURNS_DEFAULTS.answer(call);
                }
            }
        });
    }

    // ---- reflection ----------------------------------------------------------

    public static Object get(Object target, String field) {
        try {
            Field f = findField(target.getClass(), field);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void set(Object target, String field, Object value) {
        try {
            Field f = findField(target.getClass(), field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Sets a field declared exactly on {@code owner} (for a name shadowed in a subclass). */
    public static void setIn(Class<?> owner, Object target, String field, Object value) {
        try {
            Field f = owner.getDeclaredField(field);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // keep looking up
            }
        }
        throw new NoSuchFieldException(name);
    }

    /** Calls a (possibly private) method by name and argument count. */
    public static Object call(Object target, String method, Object... args) {
        Class<?> start = target instanceof Class<?> c ? c : target.getClass();
        Object receiver = target instanceof Class<?> ? null : target;
        for (Class<?> c = start; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(method) && m.getParameterCount() == args.length && fits(m, args)) {
                    try {
                        m.setAccessible(true);
                        return m.invoke(receiver, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        Throwable cause = e.getCause();
                        if (cause instanceof RuntimeException r) {
                            throw r;
                        }
                        if (cause instanceof Error err) {
                            throw err;
                        }
                        throw new IllegalStateException(cause);
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
        throw new IllegalArgumentException("no method " + method + "/" + args.length + " on " + start);
    }

    private static boolean fits(Method m, Object[] args) {
        Class<?>[] types = m.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (args[i] == null) {
                if (types[i].isPrimitive()) {
                    return false;
                }
                continue;
            }
            Class<?> t = types[i].isPrimitive() ? box(types[i]) : types[i];
            if (!t.isInstance(args[i])) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> box(Class<?> primitive) {
        if (primitive == int.class) return Integer.class;
        if (primitive == long.class) return Long.class;
        if (primitive == double.class) return Double.class;
        if (primitive == boolean.class) return Boolean.class;
        if (primitive == float.class) return Float.class;
        return primitive;
    }

    // ---- money ---------------------------------------------------------------

    /** A Vault economy with one exact balance per player; records every deposit and withdrawal. */
    public static final class Wallet extends VaultCurrencyProvider {
        private final Map<UUID, BigDecimal> balances = new HashMap<>();
        public final Map<UUID, BigDecimal> deposited = new HashMap<>();
        public final Map<UUID, BigDecimal> withdrawn = new HashMap<>();
        public boolean depositsSucceed = true;
        public boolean withdrawalsSucceed = true;

        Wallet() {
            super(null);
        }

        public void set(Player player, double amount) {
            balances.put(player.getUniqueId(), BigDecimal.valueOf(amount));
        }

        public BigDecimal balance(Player player) {
            return balances.getOrDefault(player.getUniqueId(), BigDecimal.ZERO);
        }

        public double of(Player player) {
            return balance(player).doubleValue();
        }

        public BigDecimal totalDeposited() {
            return deposited.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        public BigDecimal totalWithdrawn() {
            return withdrawn.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        @Override
        public CurrencyMode getMode() {
            return CurrencyMode.VAULT;
        }

        @Override
        public int getBalance(Player player, String internalName) {
            return balance(player).intValue();
        }

        @Override
        public boolean has(Player player, String internalName, int amount) {
            return balance(player).compareTo(BigDecimal.valueOf(amount)) >= 0;
        }

        @Override
        public int withdraw(Player player, String internalName, int amount) {
            return withdrawDecimal(player, internalName, BigDecimal.valueOf(amount)) ? amount : 0;
        }

        @Override
        public boolean deposit(Player player, String internalName, int amount) {
            return deposit(player, internalName, BigDecimal.valueOf(amount));
        }

        @Override
        public boolean deposit(Player player, String internalName, BigDecimal amount) {
            if (!depositsSucceed) {
                return false;
            }
            balances.merge(player.getUniqueId(), amount, BigDecimal::add);
            deposited.merge(player.getUniqueId(), amount, BigDecimal::add);
            return true;
        }

        @Override
        public boolean hasAtLeastDecimal(Player player, String internalName, BigDecimal amount) {
            return balance(player).compareTo(amount) >= 0;
        }

        @Override
        public boolean withdrawDecimal(Player player, String internalName, BigDecimal amount) {
            if (!withdrawalsSucceed || balance(player).compareTo(amount) < 0) {
                return false;
            }
            balances.merge(player.getUniqueId(), amount.negate(), BigDecimal::add);
            withdrawn.merge(player.getUniqueId(), amount, BigDecimal::add);
            return true;
        }

        @Override
        public boolean isCurrencyItem(ItemStack stack, String internalName) {
            return false;
        }

        @Override
        public ItemStack createCurrencyStack(String internalName, int amount) {
            return null;
        }
    }
}
