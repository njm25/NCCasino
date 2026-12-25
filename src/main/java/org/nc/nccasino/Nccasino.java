package org.nc.nccasino;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.ArmorStand;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.commands.CommandExecution;
import org.nc.nccasino.commands.CommandTabCompleter;
import org.nc.nccasino.components.AnimationMessage;
import org.nc.nccasino.components.AdminMenu;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.entities.Menu;
import org.nc.nccasino.games.Blackjack.BlackjackInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.games.Roulette.BettingTable;
import org.nc.nccasino.games.Roulette.RouletteInventory;
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.helpers.ConfigFileCheck;
import org.nc.nccasino.helpers.ConfigMigration;
import org.nc.nccasino.helpers.Metrics;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.listeners.ClientLanguageListener;
import org.nc.nccasino.listeners.DealerDeathHandler;
import org.nc.nccasino.listeners.DealerEventListener;
import org.nc.nccasino.listeners.DealerInitializeListener;
import org.nc.nccasino.listeners.DealerInteractListener;
import org.nc.nccasino.listeners.PlayerSessionListener;
import org.nc.nccasino.integrations.CitizensDealerSupport;
import org.nc.nccasino.entities.JockeyManager;
import org.nc.nccasino.entities.JockeyNode;
import org.nc.nccasino.economy.VaultHook;
import org.nc.nccasino.currency.CurrencyManager;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.CurrencyDisplay;
import org.nc.nccasino.currency.DealerCurrencySettings;
import org.nc.nccasino.currency.DealerCurrencySnapshot;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.payout.OverflowBankReminder;
import org.nc.nccasino.payout.OverflowBankService;
import org.nc.nccasino.payout.OverflowBankStore;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.games.Slots.SlotsChatPromptService;
import org.nc.nccasino.games.Slots.SlotsProfileStore;
import org.nc.nccasino.localization.LanguageMode;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.SessionRegistry;
import org.bukkit.Chunk;
import org.bukkit.entity.EntityType;

public final class Nccasino extends JavaPlugin implements Listener {
    /** Bumped when client-language detection added {@link LanguageMode#CLIENT}. */
    private static final int LANGUAGE_PREFERENCES_VERSION = 2;
    private final Set<String> currentlyDeletingChunks = new HashSet<>();
    private Map<UUID, Preferences> playerPreferences = new HashMap<>();
    private File preferencesFile;
    private FileConfiguration preferencesConfig;
    /** Keeps an unreadable preferences.yml from being saved over. */
    private StoreFile preferencesStore;
    /** Why config.yml could not be read at the last load, or {@code null}. */
    private String configProblem;
    private boolean configLoaded;
    private NamespacedKey INTERNAL_NAME_KEY; // Declare it here

    private Material currency;    // Material used for betting currency
    private String currencyName;  // Display name for the currency
    private VaultHook vaultHook;
    private CurrencyManager currencyManager;
    private PendingPayoutStore pendingPayoutStore;
    private StakeLedger stakeLedger;
    private OverflowBankStore overflowBankStore;
    private OverflowBankService overflowBankService;
    private OverflowBankReminder overflowBankReminder;
    private DealerBudgetStore dealerBudgetStore;
    private DealerBudgetService dealerBudgetService;
    private SlotsProfileStore slotsProfileStore;
    private SlotsChatPromptService slotsChatPromptService;
    private DealerInteractListener dealerInteractListener;
    private PlayerSessionListener playerSessionListener;
    private LocalizationService localizationService;
    private Metrics metrics;

    /**
     * This local map was used in your code. If you still need it,
     * ensure you also clean it up. If not needed, consider removing.
     */
    public Map<UUID, DealerInventory> inventories = new HashMap<>();

    @Override
    public void onDisable() {
        // Settle every active player session (refund/cash-out/forfeit as
        // appropriate, exactly like a disconnect) before the scheduled
        // tasks that would otherwise resolve in-flight rounds get
        // cancelled along with everything else the plugin owns.
        SessionRegistry.terminateAll(ExitReason.PLUGIN_DISABLE);
        // After every session has resolved, so a machine tearing itself down
        // still finds its own prompt to release; anything left here is a
        // prompt whose session was already gone.
        if (slotsChatPromptService != null) {
            slotsChatPromptService.shutdown();
        }
        // Every session is settled now. Nothing will listen to a casino
        // window once this plugin is disabled -- and a reloaded instance does
        // not recognise the old one's -- so a window left open would let its
        // items be taken. Close them, with this plugin's listeners already
        // gone: their close handlers have nothing left to settle, and most of
        // them schedule a task, which a disabling plugin is refused (Bukkit
        // marks it disabled before calling onDisable).
        HandlerList.unregisterAll((org.bukkit.plugin.Plugin) this);
        closeCasinoWindows();
        if (overflowBankReminder != null) {
            overflowBankReminder.stop();
        }
        CitizensDealerSupport.shutdown();
        if (pendingPayoutStore != null) {
            pendingPayoutStore.shutdown();
        }
        if (stakeLedger != null) {
            stakeLedger.close();
        }
        savePreferences();
        // bStats' timer thread holds this plugin; left running, every /reload
        // keeps the old instance (and everything it loaded) alive.
        if (metrics != null) {
            metrics.shutdown();
            metrics = null;
        }
    }

    /**
     * Closes every open window whose holder is one of this plugin's classes --
     * including a previous instance's, after a plugin reload.
     */
    private void closeCasinoWindows() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory() == null) {
                continue;
            }
            Inventory top = player.getOpenInventory().getTopInventory();
            InventoryHolder holder = top == null ? null : top.getHolder();
            if (holder != null && holder.getClass().getName().startsWith("org.nc.nccasino.")) {
                player.closeInventory();
            }
        }
    }

    /**
     * Settles what every online player is owed. Settlements saved while their
     * players stay online -- a dealer rebuilt by /ncc reload, or this plugin
     * reloading -- would otherwise wait for each player's next login.
     */
    /**
     * The chunk a block coordinate is in. Dealers are saved at block centres, so
     * on negative coordinates (x = -0.5 is block -1) a plain (int) cast rounded
     * toward zero and named the neighbouring chunk.
     */
    static int chunkOf(double coordinate) {
        return Math.floorDiv((int) Math.floor(coordinate), 16);
    }

    /** How many payouts each online player is owed right now; see {@link #deliverNewlyOwedSoon}. */
    public Map<UUID, Integer> owedPayoutCountsOfOnlinePlayers() {
        Map<UUID, Integer> counts = new HashMap<>();
        if (pendingPayoutStore == null) {
            return counts;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            counts.put(player.getUniqueId(), pendingPayoutStore.getPending(player.getUniqueId()).size());
        }
        return counts;
    }

    /**
     * Delivers, a moment from now, to each online player who is owed more than in
     * {@code before}. A settlement saved while its player stays online (a dealer
     * deleted or rebuilt mid-round) would otherwise wait for their next login.
     */
    public void deliverNewlyOwedSoon(Map<UUID, Integer> before) {
        if (pendingPayoutStore == null) {
            return;
        }
        List<UUID> newlyOwed = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            if (pendingPayoutStore.getPending(id).size() > before.getOrDefault(id, 0)) {
                newlyOwed.add(id);
            }
        }
        deliverOwedWinningsSoon(newlyOwed);
    }

    /** Delivers what these players are owed a moment from now, if they are still online. */
    public void deliverOwedWinningsSoon(Collection<UUID> playerIds) {
        if (playerIds.isEmpty() || !isEnabled() || playerSessionListener == null) {
            return;
        }
        List<UUID> ids = new ArrayList<>(playerIds);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (UUID id : ids) {
                Player player = Bukkit.getPlayer(id);
                if (player != null && player.isOnline()) {
                    playerSessionListener.deliverOwedWinnings(player);
                }
            }
        }, 2L);
    }

    public void deliverOwedWinningsToOnlinePlayers() {
        if (playerSessionListener == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (stakeLedger != null) {
                stakeLedger.playerPresent(player, false);
            }
            playerSessionListener.deliverOwedWinnings(player);
        }
    }

    /**
     * A dealer set to Vault money plays for its item currency while no economy
     * is available (DealerCurrencySettings). Say so for each one, so an admin
     * whose economy plugin is missing, or loaded after NCCasino, can tell.
     */
    private void warnVaultDealersWithoutEconomy() {
        if (vaultHook != null && vaultHook.isEconomyAvailable()) {
            return;
        }
        org.bukkit.configuration.ConfigurationSection dealers = getConfig().getConfigurationSection("dealers");
        if (dealers == null) {
            return;
        }
        for (String name : dealers.getKeys(false)) {
            String mode = getConfig().getString("dealers." + name + ".currency.mode", "");
            if ("VAULT".equalsIgnoreCase(mode.trim())) {
                getLogger().warning("Dealer '" + name + "' is set to Vault money, but no Vault economy was found."
                    + " It plays for its item currency (" + getConfig().getString("dealers." + name + ".currency.material", "EMERALD")
                    + ") until an economy plugin is installed and the server restarts.");
            }
        }
    }

    @Override
    public void onEnable() {
        INTERNAL_NAME_KEY = new NamespacedKey(this, "internal_name");
        // A network request: off the main thread, so a slow site never holds
        // up the server start.
        Bukkit.getScheduler().runTaskAsynchronously(this, this::checkForUpdates);
        saveDefaultConfig();
        reloadConfig();
        if (configProblem != null) {
            // Every dealer would be rebuilt from defaults and saved over the
            // admin's file. Stop instead, leaving config.yml untouched.
            getLogger().severe("NCCasino is disabled until config.yml is fixed; the file was not changed. "
                + "Fix the error above, then restart the server.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ConfigMigration.apply(this);
        localizationService = new LocalizationService(this);
        localizationService.load();
        loadPreferences();

        // Load currency from config
        loadCurrencyFromConfig();

        // Initialize Vault hook
        vaultHook = new VaultHook(this);
        vaultHook.hookAndLog();

        currencyManager = new CurrencyManager(this);
        warnVaultDealersWithoutEconomy();

        // Durable pending-payout storage (delivered on join once wired up)
        pendingPayoutStore = new PendingPayoutStore(this);
        // Retries a pending-payouts.yml write that failed (cheap when nothing is unsaved).
        Bukkit.getScheduler().runTaskTimer(this, pendingPayoutStore::flush, 1200L, 1200L);

        // Open stakes, so a crash neither loses nor doubles them. Before the
        // budgets, whose leftover reservations are closed with its help.
        stakeLedger = new StakeLedger(this);
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, stakeLedger::flush, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, stakeLedger::tidy, 6000L, 6000L);

        // Overflow banking: already-won item money waiting only for physical
        // space. Constructed before any listener so nothing can pay out
        // before there is somewhere safe for the remainder to go.
        overflowBankStore = new OverflowBankStore(this);
        overflowBankService = new OverflowBankService(this, overflowBankStore);
        overflowBankReminder = new OverflowBankReminder(this, overflowBankStore);
        overflowBankReminder.start();

        // Dealer token inventories. Every existing dealer is UNLIMITED, so
        // constructing this changes no behavior until an administrator opts a
        // dealer into LIMITED mode; the store simply loads an empty file.
        dealerBudgetStore = new DealerBudgetStore(this);
        for (String line : dealerBudgetStore.closeReservationsFromEarlierRuns()) {
            getLogger().warning(line);
        }
        org.bukkit.configuration.ConfigurationSection configuredDealers = getConfig().getConfigurationSection("dealers");
        for (String gone : dealerBudgetStore.forgetDealersNotIn(
                configuredDealers == null ? Set.of() : configuredDealers.getKeys(false))) {
            getLogger().info("Removed the budget of dealer '" + gone + "', which no longer exists.");
        }
        dealerBudgetService = new DealerBudgetService(this, dealerBudgetStore);

        // Globally portable per-player Slots profiles, plus the single chat
        // prompt engine every Slots prompt shares. Both are constructed
        // before any listener so a machine can never be opened before the
        // store it reads from exists.
        slotsProfileStore = new SlotsProfileStore(this);
        slotsChatPromptService = new SlotsChatPromptService(this);

        // Register event listeners
        dealerInteractListener = new DealerInteractListener(this);
        getServer().getPluginManager().registerEvents(dealerInteractListener, this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new DealerDeathHandler(this), this);
        getServer().getPluginManager().registerEvents(new DealerEventListener(), this);
        getServer().getPluginManager().registerEvents(new DealerInitializeListener(this), this); // Register the chunk listener
        playerSessionListener = new PlayerSessionListener(this);
        getServer().getPluginManager().registerEvents(playerSessionListener, this);
        getServer().getPluginManager().registerEvents(new ClientLanguageListener(this), this);

        // Optional Citizens integration. No-op when Citizens is not installed.
        CitizensDealerSupport.register(this);


        // Register the command executor
        if (this.getCommand("ncc") != null) {
            this.getCommand("ncc").setExecutor(new CommandExecution(this));
            this.getCommand("ncc").setTabCompleter(new CommandTabCompleter(this));
        }

        // Load any pre-existing dealer mob from config
        initializeDealersIfLoaded();

        int pluginId = 24579;
        //bStats support
        metrics = new Metrics(this, pluginId);

        // A plugin reload leaves players online: close any casino window the
        // previous instance left open (none at a normal startup), and hand
        // over what its shutdown saved for them once everything is running.
        closeCasinoWindows();
        Bukkit.getScheduler().runTask(this, this::deliverOwedWinningsToOnlinePlayers);

        getLogger().info("NCCasino plugin enabled!");
    }



     public Preferences getPreferences(UUID playerId) {
        return playerPreferences.computeIfAbsent(playerId, id -> {
            Preferences newPrefs = new Preferences(id);
            savePreferences();
            return newPrefs;
        });
    }

    private void loadPreferences() {
        File dataFolder = new File(getDataFolder(), "data"); // Ensure it's in `data/`
        if (!dataFolder.exists()) {
            dataFolder.mkdirs(); // Create the `data/` directory if missing
        }
    
        preferencesFile = new File(dataFolder, "preferences.yml");
    
        if (!preferencesFile.exists()) {
            try {
                preferencesFile.createNewFile();
                getLogger().info("Created new data/preferences.yml file.");
            } catch (IOException e) {
                getLogger().severe("Could not create data/preferences.yml!");
                return;
            }
        }
    
        // Strict load: an unreadable file is copied aside and never saved
        // over, so a typo in a hand edit cannot erase every player's settings.
        preferencesStore = new StoreFile(preferencesFile, getLogger());
        preferencesConfig = preferencesStore.load();
    
        // Read stored preferences into memory
        int unsupportedLanguages = 0;
        for (String key : preferencesConfig.getKeys(false)) {
            UUID playerId;
            try {
                playerId = UUID.fromString(key);
            } catch (IllegalArgumentException e) {
                getLogger().warning("Invalid UUID found in preferences.yml: " + key);
                continue;
            }
    
            Preferences preferences = new Preferences(playerId);
            // Loading never saves: a bad value falls back with a warning
            // instead of aborting startup, and the file is written once below.
            preferences.loadSettings(
                parseEnum(Preferences.SoundSetting.class, preferencesConfig.getString(key + ".sound"), Preferences.SoundSetting.ON),
                parseEnum(Preferences.MessageSetting.class, preferencesConfig.getString(key + ".messages"), Preferences.MessageSetting.STANDARD)
            );
            // A missing mode means the player never chose: follow their client.
            // A saved SERVER_DEFAULT is kept, whichever build wrote it.
            LanguageMode languageMode = parseEnum(
                LanguageMode.class,
                preferencesConfig.getString(key + ".language-mode"),
                LanguageMode.CLIENT
            );
            // Written by an abandoned development detector; carries no choice.
            preferencesConfig.set(key + ".auto-language-attempted", null);
            preferences.loadLanguage(
                languageMode,
                preferencesConfig.getString(key + ".language"),
                preferencesConfig.getString(key + ".client-language")
            );
            preferences.loadOverflowPreference(
                preferencesConfig.getString(key + ".overflow-preference", null)
            );
            preferences.loadBlackjackGuidanceSeen(
                preferencesConfig.getBoolean(key + ".blackjack-chair-guidance-seen", false),
                preferencesConfig.getBoolean(key + ".blackjack-wager-guidance-seen", false)
            );
            if (preferences.getLanguageMode() == LanguageMode.EXPLICIT
                && !localizationService.supportedLanguages().containsKey(preferences.getExplicitLanguage())) {
                unsupportedLanguages++;
            }
            playerPreferences.put(playerId, preferences);
        }
        if (unsupportedLanguages > 0) {
            getLogger().warning(unsupportedLanguages + " player(s) chose a language this build does not include; "
                + "they see their game language or the server default until it returns or they pick another.");
        }
        savePreferences();
    }
    
    private void initializeDealersIfLoaded() {
       // getLogger().info("[Debug] Starting dealer initialization on server start");
        
        // Track which dealers we've already initialized
        Set<UUID> initializedDealers = new HashSet<>();

        Bukkit.getWorlds().forEach(world -> {
            //getLogger().info("[Debug] Checking world: " + world.getName());
            
            // First, load all chunks that have dealers
            File dealersFile = new File(getDataFolder(), "data/dealers.yaml");
            if (dealersFile.exists()) {
                FileConfiguration dealersConfig = YamlConfiguration.loadConfiguration(dealersFile);
                if (dealersConfig.isConfigurationSection("dealers")) {
                    for (String internalName : dealersConfig.getConfigurationSection("dealers").getKeys(false)) {
                        // A hand-edited entry without a world is skipped, not a startup crash.
                        if (world.getName().equals(dealersConfig.getString("dealers." + internalName + ".world"))) {
                            double x = dealersConfig.getDouble("dealers." + internalName + ".X");
                            double z = dealersConfig.getDouble("dealers." + internalName + ".Z");
                            int chunkX = chunkOf(x);
                            int chunkZ = chunkOf(z);
                            world.loadChunk(chunkX, chunkZ);
                        }
                    }
                }
            }

            // Now check all entities
            for (Entity entity : world.getEntities()) {
                if (entity instanceof Mob mob) {
                    // A Citizens-backed dealer is restored by
                    // CitizensDealerSupport, never by this legacy vanilla-mob
                    // scan -- Citizens alone owns this entity's collidability,
                    // passengers, and equipment. Letting a Citizens dealer
                    // fall through here would fight that ownership (an
                    // unconditional setCollidable(false) below, plus the
                    // jockey-stack remount further down actively removing and
                    // remounting passengers) the moment CitizensDealerSupport
                    // tags an already-spawned mob-type NPC before this runs.
                    if (Dealer.isDealer(mob) && Dealer.getBackend(mob) != Dealer.Backend.CITIZENS) {
                        // Skip if we've already initialized this dealer
                        if (initializedDealers.contains(mob.getUniqueId())) {
                            //getLogger().info("[Debug] Skipping already initialized dealer: " + mob.getUniqueId());
                            continue;
                        }
                        
                       // getLogger().info("[Debug] Found dealer on server start: " + mob.getType() + " uuid:" + mob.getUniqueId());
                        initializedDealers.add(mob.getUniqueId());

                        mob.setCollidable(false);
                        String internalName = Dealer.getInternalName(mob);
                        String name = getConfig().getString("dealers." + internalName + ".display-name", "Dealer");
                        String gameType = getConfig().getString("dealers." + internalName + ".game", "Menu");
                        int timer = getConfig().getInt("dealers." + internalName + ".timer", 30);
                        String anmsg = getConfig().getString("dealers." + internalName + ".animation-message");
                        List<Integer> chipSizes = new ArrayList<>();
                        ConfigurationSection chipSizeSection = getConfig().getConfigurationSection("dealers." + internalName + ".chip-sizes");
                        
                        if (chipSizeSection != null) {
                            for (String key : chipSizeSection.getKeys(false)) {
                                chipSizes.add(getConfig().getInt("dealers." + internalName + ".chip-sizes." + key));
                            }
                        }
                        chipSizes.sort(Integer::compareTo);
                
                        String currencyMaterial = getConfig().getString("dealers." + internalName + ".currency.material");
                        String currencyName = getConfig().getString("dealers." + internalName + ".currency.name");
                        Dealer.updateGameType(mob, gameType, timer, anmsg, name, chipSizes, currencyMaterial, currencyName);
                        
                        // Force chunk to stay loaded briefly while we initialize
                        Chunk chunk = mob.getLocation().getChunk();
                        boolean wasForceLoaded = chunk.isForceLoaded();
                        chunk.setForceLoaded(true);
                        
                        // Delay JockeyManager initialization to ensure stack is loaded
                        Bukkit.getScheduler().runTaskLater(this, () -> {
                            // Find the bottom-most mob in the stack
                            Mob bottomMob = mob;
                            while (bottomMob.getVehicle() instanceof Mob) {
                                bottomMob = (Mob) bottomMob.getVehicle();
                            }
                            
                            // Store all mobs in the stack from bottom to top
                            List<Mob> stackMobs = new ArrayList<>();
                            Mob current = bottomMob;
                            while (current != null) {
                                stackMobs.add(current);
                                if (!current.getPassengers().isEmpty() && current.getPassengers().get(0) instanceof Mob) {
                                    current = (Mob) current.getPassengers().get(0);
                                } else {
                                    current = null;
                                }
                            }

                            // Store armor stand info if present
                            ArmorStand armorStand = null;
                            String armorStandName = null;
                            for (Entity passenger : mob.getPassengers()) {
                                if (passenger instanceof ArmorStand) {
                                    armorStand = (ArmorStand) passenger;
                                    armorStandName = armorStand.getCustomName();
                                    break;
                                }
                            }
                            
                            // Temporarily unmount everything
                            for (Mob stackMob : stackMobs) {
                                if (stackMob.getVehicle() != null) {
                                    stackMob.getVehicle().removePassenger(stackMob);
                                }
                                for (Entity passenger : new ArrayList<>(stackMob.getPassengers())) {
                                    stackMob.removePassenger(passenger);
                                }
                            }

                            // Remove old armor stand if it exists
                            if (armorStand != null) {
                                armorStand.remove();
                            }
                            
                            // Remount everything in order from bottom to top
                            for (int i = 0; i < stackMobs.size() - 1; i++) {
                                Mob lower = stackMobs.get(i);
                                Mob upper = stackMobs.get(i + 1);
                                lower.addPassenger(upper);
                                lower.setCustomNameVisible(false);
                            }

                            // If there was an armor stand and no regular passengers, add it back
                            if (armorStandName != null && !mob.getPassengers().stream().anyMatch(p -> p instanceof Mob)) {
                                ArmorStand newArmorStand = (ArmorStand) world.spawnEntity(mob.getLocation(), EntityType.ARMOR_STAND);
                                newArmorStand.setVisible(false);
                                newArmorStand.setGravity(false);
                                newArmorStand.setInvulnerable(true);
                                newArmorStand.setSmall(true);
                                newArmorStand.setMarker(true);
                                newArmorStand.setCustomNameVisible(true);
                                newArmorStand.setCustomName(armorStandName);
                                mob.setCustomNameVisible(false);
                                mob.addPassenger(newArmorStand);
                            }
                            
                            // Now create JockeyManager after ensuring stack is properly mounted
                            new JockeyManager(mob);
                            
                            // Restore original force loaded state after a delay
                            if (!wasForceLoaded) {
                                Bukkit.getScheduler().runTaskLater(this, () -> chunk.setForceLoaded(false), 40L);
                            }
                        }, 5L); // Reduced delay to 5 ticks since we're handling armor stands properly now
                        
                        mob.setPersistent(true);
                        mob.setRemoveWhenFarAway(false);
                        if (mob instanceof org.bukkit.entity.LivingEntity livingEntity) {
                            var equipment = livingEntity.getEquipment();
                            if (equipment != null) { // Ensure the entity has equipment
                                equipment.setItemInMainHand(null);
                                equipment.setItemInOffHand(null);
                                equipment.setHelmet(null);
                                equipment.setChestplate(null);
                                equipment.setLeggings(null);
                                equipment.setBoots(null);
                            }
                        }
                    }
                }
            }
        });
    }

    public void savePreferences() {
        if (preferencesConfig == null || preferencesFile == null) {
            if (configProblem == null) {
                getLogger().severe("preferencesConfig is null! Skipping save.");
            }
            return;
        }
        if (preferencesStore != null && !preferencesStore.canWrite()) {
            return;
        }
    
        for (Map.Entry<UUID, Preferences> entry : playerPreferences.entrySet()) {
            Preferences preferences = entry.getValue();
            preferencesConfig.set(entry.getKey() + ".sound", preferences.getSoundSetting().name());
            preferencesConfig.set(entry.getKey() + ".messages", preferences.getMessageSetting().name());
            preferencesConfig.set(entry.getKey() + ".language-mode", preferences.getLanguageMode().name());
            preferencesConfig.set(
                entry.getKey() + ".language",
                preferences.getLanguageMode() == LanguageMode.EXPLICIT
                    ? preferences.getExplicitLanguage()
                    : null
            );
            preferencesConfig.set(entry.getKey() + ".client-language", preferences.getClientLanguage());
            // Never lower a version written by a newer build.
            preferencesConfig.set(entry.getKey() + ".language-version", Math.max(
                LANGUAGE_PREFERENCES_VERSION,
                preferencesConfig.getInt(entry.getKey() + ".language-version", LANGUAGE_PREFERENCES_VERSION)
            ));
            preferencesConfig.set(
                entry.getKey() + ".overflow-preference",
                preferences.getOverflowPreference() == null ? null : preferences.getOverflowPreference().name());
            preferencesConfig.set(entry.getKey() + ".blackjack-chair-guidance-seen", preferences.hasSeenBlackjackChairGuidance());
            preferencesConfig.set(entry.getKey() + ".blackjack-wager-guidance-seen", preferences.hasSeenBlackjackWagerGuidance());
        }
    
        try {
            if (preferencesStore != null) {
                preferencesStore.save(preferencesConfig);
            } else {
                preferencesConfig.save(preferencesFile);
            }
            //getLogger().info("Saved player preferences.");
        } catch (IOException e) {
            getLogger().severe("Could not save data/preferences.yml!");
        }
    }

    private <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            getLogger().warning("Ignoring invalid " + type.getSimpleName() + " value: " + value);
            return fallback;
        }
    }

    /**
     * The listener that turns a right-click on a dealer into an open menu.
     * Exposed so the Citizens bridge can route Citizens' own click event into
     * exactly the same path a vanilla mob dealer takes.
     */
    public DealerInteractListener getDealerInteractListener() {
        return dealerInteractListener;
    }

    public LocalizationService getLocalization() {
        return localizationService;
    }

    public void reloadLocalization() {
        localizationService.reload();
    }

    /**
     * Re-applies config.yml settings that services read once: the bank
     * reminder period, and the once-per-session budget problem reports.
     */
    /**
     * Loads config.yml only if it parses. Bukkit's loader turns a YAML error
     * into an empty config, which dealer setup would then save over the
     * admin's file. On an error the settings already in use are kept (none
     * yet at startup, which then disables the plugin) and saving is refused
     * until a later load succeeds.
     */
    @Override
    public void reloadConfig() {
        String problem = ConfigFileCheck.problem(new File(getDataFolder(), "config.yml"));
        if (problem != null) {
            configProblem = problem;
            getLogger().severe("config.yml could not be read, so it was not loaded and will not be saved: " + problem);
            if (configLoaded) {
                return;
            }
        } else {
            configProblem = null;
        }
        super.reloadConfig();
        configLoaded = true;
    }

    @Override
    public void saveConfig() {
        if (configProblem != null) {
            getLogger().warning("Not saving config.yml while it has an error; this change is kept in memory only.");
            return;
        }
        super.saveConfig();
    }

    /** Whether config.yml failed to parse at the last load attempt. */
    public boolean hasConfigProblem() {
        return configProblem != null;
    }

    public void reloadServiceSettings() {
        if (dealerBudgetService != null) {
            dealerBudgetService.onConfigReloaded();
        }
        if (overflowBankReminder != null) {
            overflowBankReminder.start();
        }
    }
    

    public void addInventory(UUID mobId, DealerInventory inv) {
        inventories.putIfAbsent(mobId, inv);
    }

    // Load currency material and name from config
    public void loadCurrencyFromConfig() {
        String currencyMaterialName = getConfig().getString("currency.material", "EMERALD").toUpperCase(java.util.Locale.ROOT);
        currency = Material.matchMaterial(currencyMaterialName);

        if (currency == null) {
            getLogger().warning("Invalid currency material specified in config. Defaulting to EMERALD.");
            currency = Material.EMERALD;
        }
        currencyName = getConfig().getString("currency.name", "Emerald");
    }

    public Material getCurrency() {
        return currency;
    }

    public String getCurrencyName() {
        return currencyName;
    }

    public VaultHook getVaultHook() {
        return vaultHook;
    }

    public CurrencyManager getCurrencyManager() {
        return currencyManager;
    }

    public OverflowBankStore getOverflowBankStore() {
        return overflowBankStore;
    }

    public OverflowBankService getOverflowBankService() {
        return overflowBankService;
    }

    /** Every open stake, kept so a crash neither loses nor doubles it. */
    public StakeLedger getStakeLedger() {
        return stakeLedger;
    }

    public PendingPayoutStore getPendingPayoutStore() {
        return pendingPayoutStore;
    }

    public DealerBudgetStore getDealerBudgetStore() {
        return dealerBudgetStore;
    }

    /**
     * The shared dealer-budget gate. Games ask this before taking a wager or
     * increasing exposure; it answers immediately for an UNLIMITED dealer.
     */
    public DealerBudgetService getDealerBudgetService() {
        return dealerBudgetService;
    }

    /**
     * Durable per-player Slots profiles. Global by design: a profile saved at
     * one Slots dealer is loadable at every other one.
     */
    public SlotsProfileStore getSlotsProfileStore() {
        return slotsProfileStore;
    }

    /** The single chat-prompt engine shared by profile naming and every Auto Spin setting. */
    public SlotsChatPromptService getSlotsChatPromptService() {
        return slotsChatPromptService;
    }

    private void reinitializeDealers() {
        Bukkit.getWorlds().forEach(world -> {
            for (Entity entity : world.getEntities()) {
                // LivingEntity rather than Mob: a Citizens player-type NPC
                // dealer is not a Mob, and skipping it here would leave it
                // running stale settings after a reload.
                if (entity instanceof LivingEntity mob) {
                    if (Dealer.isDealer(mob)) {
                        String internalName = Dealer.getInternalName(mob);

                        String name = getConfig().getString("dealers." + internalName + ".display-name", "Dealer");
                        String gameType = getConfig().getString("dealers." + internalName + ".game", "Menu");
                        int timer = getConfig().getInt("dealers." + internalName + ".timer", 30);
                        String animationMessage = getConfig().getString("dealers." + internalName + ".animation-message");
                        List<Integer> chipSizes = new ArrayList<>();
                        ConfigurationSection chipSizeSection = getConfig().getConfigurationSection("dealers." + internalName + ".chip-sizes");
                        if (chipSizeSection != null) {
                            for (String key : chipSizeSection.getKeys(false)) {
                                chipSizes.add(getConfig().getInt("dealers." + internalName + ".chip-sizes." + key));
                            }
                        }
                        chipSizes.sort(Integer::compareTo); // Ensure chip sizes are in ascending order
                
                        String currencyMaterial = getConfig().getString("dealers." + internalName + ".currency.material");
                        String currencyName = getConfig().getString("dealers." + internalName + ".currency.name");
                        Dealer.updateGameType(mob, gameType, timer, animationMessage, name, chipSizes, currencyMaterial, currencyName);
                        Dealer.setName(mob, gameType + " Dealer");
                        Dealer.setAnimationMessage(mob, animationMessage);
                    }
                }
            }
        });
    }

    public void reloadDealer(LivingEntity mob) {
        reloadDealer(mob, null);
    }

    /**
     * Rebuilds a dealer from its config. Its tables are settled first, in
     * {@code playedIn} when the config's currency may have changed under them
     * (see {@link #settleDealerTables}).
     */
    public void reloadDealer(LivingEntity mob, DealerCurrencySnapshot playedIn) {
        if (!Dealer.isDealer(mob)) {
            return;
        }
    
        //getLogger().info("[Debug] Reloading dealer: " + mob.getType());
    
        // Delete the associated inventory for this dealer
        settleDealerTables(mob, playedIn);
    
        String internalName = Dealer.getInternalName(mob);
        String name = getConfig().getString("dealers." + internalName + ".display-name", "Dealer");
        String gameType = getConfig().getString("dealers." + internalName + ".game", "Menu");
        int timer = getConfig().getInt("dealers." + internalName + ".timer", 30);
        String anmsg = getConfig().getString("dealers." + internalName + ".animation-message");
        
        List<Integer> chipSizes = new ArrayList<>();
        ConfigurationSection chipSizeSection = getConfig().getConfigurationSection("dealers." + internalName + ".chip-sizes");
        if (chipSizeSection != null) {
            for (String key : chipSizeSection.getKeys(false)) {
                chipSizes.add(getConfig().getInt("dealers." + internalName + ".chip-sizes." + key));
            }
        }
        chipSizes.sort(Integer::compareTo); // Ensure chip sizes are in ascending order
        
        String currencyMaterial = getConfig().getString("dealers." + internalName + ".currency.material");
        String currencyName = getConfig().getString("dealers." + internalName + ".currency.name");
        
        Dealer.updateGameType(mob, gameType, timer, anmsg, name, chipSizes, currencyMaterial, currencyName);
        // Citizens NPCs have no NCCasino-managed jockey stack to rebuild.
        if (mob instanceof Mob mobEntity && Dealer.getBackend(mob) != Dealer.Backend.CITIZENS) {
            new JockeyManager(mobEntity);
            Dealer.lockStackAges(mobEntity);
        }
    }
    
    private void reloadDealers(Map<String, DealerCurrencySnapshot> playedIn) {
        Bukkit.getWorlds().forEach(world -> {
            for (Entity entity : world.getEntities()) {
                // See reinitializeDealers: Citizens NPC dealers are living
                // entities but not mobs, and must reload with everything else.
                if (entity instanceof LivingEntity mob) {
                    reloadDealer(mob, Dealer.isDealer(mob) ? playedIn.get(Dealer.getInternalName(mob)) : null);
                }
            }
        });
    }
        
    public void deleteAssociatedInventories(LivingEntity mob) {
        deleteAssociatedInventories(Dealer.getUniqueId(mob), Dealer.getInternalName(mob));
    }

    /**
     * Tears down a dealer's game session, inventories, and open player views by
     * id rather than by its live entity.
     *
     * <p>A permanently removed Citizens NPC can have no live Bukkit entity at
     * cleanup time ({@code npc.getEntity() == null}), which makes the
     * entity-keyed {@link #deleteAssociatedInventories(LivingEntity)} unusable —
     * none of the state this method tears down (the {@link DealerInventory},
     * open {@link Menu}/{@link Client}/{@link AnimationMessage} views, active
     * budget reservations released via each game's {@code DealerInventory.delete()})
     * is actually keyed by the entity itself, only by {@code dealerId}/
     * {@code internalName}, so this overload works identically without one.
     */
    public void deleteAssociatedInventories(UUID dealerId, String internalName) {
        if (dealerId == null) {
            return;
        }

        DealerInventory inv = DealerInventory.getInventory(dealerId);
        if (inv != null) {
            Map<UUID, Integer> owedBefore = owedPayoutCountsOfOnlinePlayers();
            inv.delete();
            DealerInventory.inventories.remove(dealerId);
            deliverNewlyOwedSoon(owedBefore);
        }

        // Close inventories on the main thread
        Bukkit.getScheduler().runTask(this, () -> {
            // Close all player inventories linked to this dealer
            List<Player> menuPlayers = Menu.getOpenInventories(dealerId);
            for (Player player : menuPlayers) {
                player.closeInventory();
            }

            List<Player> clientPlayers = Client.getOpenInventories(internalName);
            for (Player player : clientPlayers) {
                player.closeInventory();
            }

            // Close all animation inventories linked to this dealer
            List<Player> animationPlayers = AnimationMessage.getOpenInventories(dealerId);
            for (Player player : animationPlayers) {
                player.closeInventory();
            }

            // Close any players with an open inventory of MinesTable, RouletteInventory, BettingTable, or BlackjackInventory
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (player == null) 
                    continue;
                if (player.getOpenInventory() == null || player.getOpenInventory().getTopInventory() == null) {
                    continue; // Skip if the player has no open inventory
                }

                Inventory holderInventory = player.getOpenInventory().getTopInventory();

                if (holderInventory.getHolder() instanceof MinesTable minesTable) {
                    if (minesTable.dealerId.equals(dealerId)) {
                        player.closeInventory();
                    }
                } else if (holderInventory.getHolder() instanceof RouletteInventory rouletteInventory) {
                    if (rouletteInventory.dealerId.equals(dealerId)) {
                        player.closeInventory();
                    }
                } else if (holderInventory.getHolder() instanceof BettingTable bettingTable) {
                    if (bettingTable.dealerId.equals(dealerId)) {
                        player.closeInventory();
                    }
                } else if (holderInventory.getHolder() instanceof BlackjackInventory blackjackInventory) {
                    if (blackjackInventory.dealerId.equals(dealerId)) {
                        player.closeInventory();
                    }
                }
            }
        });
    }

    // Utility method to create NamespacedKey instances
    public NamespacedKey getKey(String key) {
        return new NamespacedKey(this, key);
    }

    public void saveDefaultDealerConfig(String internalName) {
        String path = "dealers." + internalName;
        if (!getConfig().contains(path)) {
            getConfig().set(path + ".display-name", "Dealer");
            getConfig().set(path + ".game", "Menu");
            getConfig().set(path + ".timer", 30);
            getConfig().set(path + ".animation-message", "NCCASINO");
            getConfig().set(path + ".currency.material", "EMERALD");
            getConfig().set(path + ".currency.name", "Emerald");
            getConfig().set(path + ".currency.mode", "STANDARD");
            getConfig().set(path + ".chip-sizes.size1", 1);
            getConfig().set(path + ".chip-sizes.size2", 5);
            getConfig().set(path + ".chip-sizes.size3", 10);
            getConfig().set(path + ".chip-sizes.size4", 25);
            getConfig().set(path + ".chip-sizes.size5", 50);
            saveConfig();
        }
    }

    public Material getCurrency(String internalName) {
        DealerCurrencySnapshot settling = settlingCurrency(internalName);
        if (settling != null) {
            return settling.material();
        }
        String materialName = getConfig().getString("dealers." + internalName + ".currency.material", "EMERALD").toUpperCase(java.util.Locale.ROOT);
        Material material = Material.matchMaterial(materialName);
        if (material == null || material == Material.AIR) {
            // A hand-edited or removed material: play for emeralds rather than
            // failing every payout that builds an item from it.
            if (invalidCurrencyWarned.add(internalName)) {
                getLogger().warning("Dealer '" + internalName + "' has an invalid currency.material '"
                    + materialName + "'; using EMERALD until it is fixed.");
            }
            return Material.EMERALD;
        }
        return material;
    }

    private final Set<String> invalidCurrencyWarned = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Dealers whose tables are being settled in the currency they were played in; see {@link #settleDealerTables}. */
    private final Map<String, DealerCurrencySnapshot> settlingCurrencies = new java.util.concurrent.ConcurrentHashMap<>();

    /** The currency a dealer's tables are settling in right now, or null when they use the config's. */
    public DealerCurrencySnapshot settlingCurrency(String internalName) {
        return internalName == null || settlingCurrencies == null ? null : settlingCurrencies.get(internalName);
    }

    /** This dealer's currency as the config has it now. */
    public DealerCurrencySnapshot currencySnapshot(String internalName) {
        return new DealerCurrencySnapshot(getCurrencyMode(internalName), getCurrency(internalName), getCurrencyName(internalName));
    }

    /** Every dealer's currency as the config has it now, by internal name. */
    public Map<String, DealerCurrencySnapshot> currencySnapshots() {
        Map<String, DealerCurrencySnapshot> snapshots = new HashMap<>();
        ConfigurationSection dealers = getConfig().getConfigurationSection("dealers");
        if (dealers != null) {
            for (String internalName : dealers.getKeys(false)) {
                snapshots.put(internalName, currencySnapshot(internalName));
            }
        }
        return snapshots;
    }

    /**
     * Settles a dealer's tables the way a server stop does (games end, what is
     * owed is paid, stakes still on the table are refunded), paying all of it
     * in {@code playedIn}: the currency the games were played in, even when the
     * config already names a new one. Null settles in the config's currency.
     */
    public void settleDealerTables(LivingEntity mob, DealerCurrencySnapshot playedIn) {
        String internalName = Dealer.getInternalName(mob);
        if (playedIn == null || internalName == null) {
            deleteAssociatedInventories(mob);
            return;
        }
        settlingCurrencies.put(internalName, playedIn);
        try {
            deleteAssociatedInventories(mob);
        } finally {
            settlingCurrencies.remove(internalName);
        }
    }

    /** The players with money in play at this dealer right now. */
    public Set<UUID> playersMidGame(LivingEntity mob) {
        DealerInventory inv = DealerInventory.getInventory(Dealer.getUniqueId(mob));
        return inv == null ? Set.of() : inv.playersMidGame();
    }

    public String getCurrencyName(String internalName) {
        DealerCurrencySnapshot settling = settlingCurrency(internalName);
        if (settling != null) {
            return settling.name();
        }
        return getConfig().getString("dealers." + internalName + ".currency.name", "Emerald");
    }

    public double getChipValue(String internalName, int index) {
        return getConfig().getDouble("dealers." + internalName + ".chip-sizes.size" + index, 0);
    }

    public String getChipName(String internalName, int index) {
        double value = getChipValue(internalName, index);
        return (int) value + " " + getCurrencyName(internalName);
    }

    /** Resolve once per game: returns this dealer's currency mode (no cache). */
    public CurrencyMode getCurrencyMode(String internalName) {
        if (internalName == null || internalName.isBlank()) return CurrencyMode.STANDARD;
        return DealerCurrencySettings.getMode(this, internalName);
    }

    /** True only when this dealer's config explicitly has currency.mode = VAULT (display "5$"). Vanilla/STANDARD/missing → false. */
    public boolean isVaultCurrency(String internalName) {
        return getCurrencyMode(internalName) == CurrencyMode.VAULT;
    }

    /** Format wager amount for UI: VAULT → "$5.00", else → "5 emeralds" (lowercase, plural). Use this overload with cached mode/name to avoid config read per call. */
    public String formatWagerDisplay(CurrencyMode mode, String currencyName, double amount) {
        if (mode == CurrencyMode.VAULT) {
            return "$" + MoneyHelper.roundDisplay(MoneyHelper.bd(amount)).toPlainString();
        }
        long n = (long) amount;
        String name = currencyName != null ? currencyName.toLowerCase(java.util.Locale.ROOT) : "emerald";
        return n + " " + name + (n != 1 ? "s" : "");
    }

    /** Format wager amount (reads config for mode/name). Prefer formatWagerDisplay(mode, currencyName, amount) with cached values. */
    public String formatWagerDisplay(String internalName, double amount) {
        return formatWagerDisplay(getCurrencyMode(internalName), getCurrencyName(internalName), amount);
    }

    /** Chip button display name: VAULT → "$5.00", else → "5 Emeralds". Use with cached mode/name to avoid config read per call. */
    public String getChipDisplayName(CurrencyMode mode, String currencyName, double value) {
        return CurrencyDisplay.chipName(mode, currencyName, value);
    }

    /** Chip button display name (reads config). Prefer getChipDisplayName(mode, currencyName, value) with cached values. */
    public String getChipDisplayName(String internalName, int index) {
        return getChipDisplayName(getCurrencyMode(internalName), getCurrencyName(internalName), getChipValue(internalName, index));
    }

    public int getTimer(String internalName) {
        String timerValue = getConfig().getString("dealers." + internalName + ".timer", "30").trim();
    
        long timer;
        try {
            timer = Long.parseLong(timerValue);
        } catch (NumberFormatException e) {
            return 30; 
        }
    
        if (timer < 1) return 1; // 0 left no betting window at all
        if (timer > 10000) return 10000; 
    
        return (int) timer;
    }

    /** Max consecutive PvE chain wins before an automatic cash-out. -1 (the default) means unbounded. */
    public int getRpsMaxChainRounds(String internalName) {
        String value = getConfig().getString("dealers." + internalName + ".rps-max-chain-rounds", "-1").trim();

        long rounds;
        try {
            rounds = Long.parseLong(value);
        } catch (NumberFormatException e) {
            return -1;
        }

        if (rounds < -1) return -1;
        if (rounds > 9999) return 9999;

        return (int) rounds;
    }

    /** Whether players may use the in-game PvP/PvE toggle button at all. Defaults to enabled for every existing dealer. */
    public boolean getRpsModeSwitchingEnabled(String internalName) {
        return getConfig().getBoolean("dealers." + internalName + ".rps-mode-switching-enabled", true);
    }

    /** Resolved once per game instance, mirroring getCurrencyMode: no cache, safe fallback for missing/invalid config. */
    public org.nc.nccasino.games.RockPaperScissors.RpsMode getRockPaperScissorsMode(String internalName) {
        String raw = getConfig().getString("dealers." + internalName + ".rps-mode", "PLAYER_VS_PLAYER");
        try {
            return org.nc.nccasino.games.RockPaperScissors.RpsMode.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return org.nc.nccasino.games.RockPaperScissors.RpsMode.PLAYER_VS_PLAYER;
        }
    }

    /** Max consecutive PvE chain wins before an automatic cash-out. -1 (the default) means unbounded. */
    public int getCoinFlipMaxChainRounds(String internalName) {
        String value = getConfig().getString("dealers." + internalName + ".coin-flip-max-chain-rounds", "-1").trim();

        long rounds;
        try {
            rounds = Long.parseLong(value);
        } catch (NumberFormatException e) {
            return -1;
        }

        if (rounds < -1) return -1;
        if (rounds > 9999) return 9999;

        return (int) rounds;
    }

    /** Whether players may use the in-game PvP/PvE toggle button at all. Defaults to enabled for every existing dealer. */
    public boolean getCoinFlipModeSwitchingEnabled(String internalName) {
        return getConfig().getBoolean("dealers." + internalName + ".coin-flip-mode-switching-enabled", true);
    }

    /** Resolved once per game instance, mirroring getCurrencyMode: no cache, safe fallback for missing/invalid config. */
    public org.nc.nccasino.games.CoinFlip.CoinFlipMode getCoinFlipMode(String internalName) {
        String raw = getConfig().getString("dealers." + internalName + ".coin-flip-mode", "PLAYER_VS_PLAYER");
        try {
            return org.nc.nccasino.games.CoinFlip.CoinFlipMode.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return org.nc.nccasino.games.CoinFlip.CoinFlipMode.PLAYER_VS_PLAYER;
        }
    }

    // Dragon Descent specific configuration methods
    public int getDragonDescentColumns(String internalName) {
        int columns;
        if (!getConfig().contains("dealers." + internalName + ".default-columns")) {
            // If the key doesn't exist, set default value
            getConfig().set("dealers." + internalName + ".default-columns", "7");
            columns = 7;
        } else {
            // Retrieve current value
            String value = getConfig().getString("dealers." + internalName + ".default-columns", "7").trim();
            try {
                columns = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                columns = 7; // Default value if parsing fails
            }
        }
        // The admin menu's range: a hand-edited value outside it broke the board.
        return Math.max(2, Math.min(9, columns));
    }

    public int getDragonDescentVines(String internalName) {
        int vines;
        if (!getConfig().contains("dealers." + internalName + ".default-vines")) {
            // If the key doesn't exist, set default value
            getConfig().set("dealers." + internalName + ".default-vines", "5");
            vines = 5;
        } else {
            // Retrieve current value
            String value = getConfig().getString("dealers." + internalName + ".default-vines", "5").trim();
            try {
                vines = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                vines = 5; // Default value if parsing fails
            }
        }
        // At least one vine, and at least one dragon per row: vines < columns.
        return Math.max(1, Math.min(vines, getDragonDescentColumns(internalName) - 1));
    }

    public int getDragonDescentFloors(String internalName) {
        int floors;
        if (!getConfig().contains("dealers." + internalName + ".default-floors")) {
            // If the key doesn't exist, set default value
            getConfig().set("dealers." + internalName + ".default-floors", "4");
            floors = 4;
        } else {
            // Retrieve current value
            String value = getConfig().getString("dealers." + internalName + ".default-floors", "4").trim();
            try {
                floors = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                floors = 4; // Default value if parsing fails
            }
        }
        // 0 or negative threw on the first click; a huge value ran the server out of memory.
        return Math.max(1, Math.min(100, floors));
    }

    public void reinitializeDealerConfigurations() {
        getLogger().info("Reinitializing dealer configurations...");
        reinitializeDealers();
    }

    /**
     * Rebuilds every dealer from a config just reloaded. {@code playedIn} is
     * each dealer's currency before the reload: a hand-edited currency must
     * not re-denominate the stakes its tables still hold.
     */
    public void reloadDealerConfigurations(Map<String, DealerCurrencySnapshot> playedIn) {
        reloadDealers(playedIn);
    }

    public static void sendErrorMessage(Player player, String msg){
        player.sendMessage("§c" + msg);
    }

    public LivingEntity getDealerByInternalName(String internalName) {
        for (var world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                // LivingEntity rather than Mob so Citizens player-type NPC
                // dealers are found here too.
                if (entity instanceof LivingEntity living) {
                    PersistentDataContainer dataContainer = living.getPersistentDataContainer();
                    String storedInternalName = dataContainer.get(INTERNAL_NAME_KEY, PersistentDataType.STRING);
                    if (internalName.equals(storedInternalName)) {
                        UUID dealerId = Dealer.getUniqueId(living);
                        if (dealerId != null) {
                            return Dealer.findDealer(dealerId, living.getLocation());
                        }
                        return living;
                    }
                }
            }
        }
        return null;
    }

    public void checkForUpdates() {
        try {
            String pageContent = fetchPageContent("https://dev.bukkit.org/projects/nccasino");
            String latestVersion = parseVersionFromHtml(pageContent);
            String currentVersion = getDescription().getVersion();
    
            if (latestVersion != null && isVersionBehind(currentVersion, latestVersion)) {
                getLogger().log(Level.WARNING, "A new version of the plugin is available: {0}", latestVersion);
            }
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Failed to check for updates: {0}", e.getMessage());
        }
    }
    
    private boolean isVersionBehind(String currentVersion, String latestVersion) {
        int[] currentParts = parseVersionNumbers(currentVersion);
        int[] latestParts = parseVersionNumbers(latestVersion);
    
        for (int i = 0; i < 3; i++) {
            if (currentParts[i] < latestParts[i]) return true;  // Current version is behind
            if (currentParts[i] > latestParts[i]) return false; // Current version is ahead
        }
        return false; // Versions are equal
    }
    
    private int[] parseVersionNumbers(String version) {
        String[] parts = version.split("\\.");
        int[] numbers = new int[3]; // major.minor.build
        for (int i = 0; i < parts.length && i < 3; i++) {
            try {
                numbers[i] = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                numbers[i] = 0; // Fallback to 0 if parsing fails
            }
        }
        return numbers;
    }
    
    private String fetchPageContent(String urlString) throws Exception {
        URL url = URI.create(urlString).toURL(); 
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
            StringBuilder content = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                content.append(line).append("\n");
            }
            return content.toString();
        }
    }

    private String parseVersionFromHtml(String htmlContent) {
        // Uploads have been named both ways (nccasino-1.4.8.jar, NCCasino-1.4.9.jar).
        Pattern pattern = Pattern.compile("nccasino-(\\d+\\.\\d+\\.\\d+)\\.jar", Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(htmlContent);
        return matcher.find() ? matcher.group(1) : null;
    }

    /**
     * Runs {@code action} once the named dealer's body is found, loading its
     * chunk if needed. If the chunk's entities have loaded and the body still
     * isn't there, the dealer is an orphan -- records whose mob or NPC is
     * gone -- and {@code onOrphan} runs instead. So is a name config.yml still
     * holds with no location in dealers.yaml. A dealer whose world or chunk
     * isn't loaded, or whose location can't be read, may still exist: neither
     * runs.
     */
    public void executeOnDealer(String internalName, Runnable action, Runnable onOrphan) {
        // A Citizens NPC can walk away from the location saved at bind time.
        // If its body is already loaded, use that live identity directly.
        if (Dealer.findDealerByInternalName(internalName) != null) {
            Bukkit.getScheduler().runTask(this, action);
            return;
        }
        // On the main thread, like every write to dealers.yaml: a half-written
        // file read here would make an existing dealer look gone.
        Bukkit.getScheduler().runTask(this, () -> {
            File dealersFile = new File(getDataFolder(), "data/dealers.yaml");
            FileConfiguration dealersConfig = StoreFile.loadForUpdate(dealersFile, getLogger());
            if (dealersConfig == null) {
                getLogger().warning("Dealer '" + internalName + "' was left alone: data/dealers.yaml could not be read.");
                return;
            }

            if (!dealersConfig.contains("dealers." + internalName)) {
                getLogger().warning("Dealer '" + internalName + "' not found in YAML.");
                if (getConfig().contains("dealers." + internalName)) {
                    onOrphan.run();
                }
                return;
            }

            String worldName = dealersConfig.getString("dealers." + internalName + ".world");
            double x = dealersConfig.getDouble("dealers." + internalName + ".X");
            double z = dealersConfig.getDouble("dealers." + internalName + ".Z");

            World world = worldName == null ? null : Bukkit.getWorld(worldName);
            if (world == null) {
                getLogger().warning("World '" + worldName + "' not found for dealer '" + internalName + "'.");
                return;
            }

            int chunkX = chunkOf(x);
            int chunkZ = chunkOf(z);
            world.setChunkForceLoaded(chunkX, chunkZ, true);

            whenEntitiesLoaded(world, chunkX, chunkZ, entitiesLoaded -> {
                LivingEntity mob = getDealerByInternalName(internalName);
                if (mob != null) {
                    action.run();
                } else if (entitiesLoaded) {
                    onOrphan.run();
                } else {
                    getLogger().warning("Dealer '" + internalName + "' could not be found: its chunk did not load in time. Skipping.");
                }
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (world.isChunkForceLoaded(chunkX, chunkZ)) {
                        world.setChunkForceLoaded(chunkX, chunkZ, false);
                    }
                }, 100L);
            });
        });
    }

    /**
     * Calls {@code then} on the main thread once the chunk's entities have
     * loaded, or with {@code false} if they haven't within about five seconds.
     * Entities load after the chunk itself, so a dealer missing straight
     * after a chunk load may simply not be there yet.
     */
    private void whenEntitiesLoaded(World world, int chunkX, int chunkZ, Consumer<Boolean> then) {
        whenEntitiesLoaded(world, chunkX, chunkZ, then, 20);
    }

    private void whenEntitiesLoaded(World world, int chunkX, int chunkZ, Consumer<Boolean> then, int triesLeft) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            boolean loaded = world.isChunkLoaded(chunkX, chunkZ)
                && world.getChunkAt(chunkX, chunkZ).isEntitiesLoaded();
            if (loaded || triesLeft <= 1) {
                then.accept(loaded);
            } else {
                whenEntitiesLoaded(world, chunkX, chunkZ, then, triesLeft - 1);
            }
        }, 5L);
    }
    
    public void executeOnAllDealers(CommandSender sender, boolean sendMessageOnCompletion) {
        File dealersFile = new File(getDataFolder(), "data/dealers.yaml");
        FileConfiguration dealersConfig = YamlConfiguration.loadConfiguration(dealersFile);
    
        if (!dealersConfig.isConfigurationSection("dealers")||dealersConfig.getConfigurationSection("dealers").getKeys(false).isEmpty()) {
            sender.sendMessage(getLocalization().text(sender, "commands.no-dealers"));
            return;
        }
    
        Map<String, List<String>> dealersByChunk = new HashMap<>();
        for (String internalName : dealersConfig.getConfigurationSection("dealers").getKeys(false)) {
            String worldName = dealersConfig.getString("dealers." + internalName + ".world");
            double x = dealersConfig.getDouble("dealers." + internalName + ".X");
            double z = dealersConfig.getDouble("dealers." + internalName + ".Z");
        
            String chunkKey = worldName + ":" + chunkOf(x) + "," + chunkOf(z);
            dealersByChunk.computeIfAbsent(chunkKey, k -> new ArrayList<>()).add(internalName);
        }
    
        int totalChunks = dealersByChunk.size();
        int[] processedChunks = {0};
        int[] totalDeleted = {0}; // Track total dealers removed
    
        for (Map.Entry<String, List<String>> entry : dealersByChunk.entrySet()) {
            String[] chunkParts = entry.getKey().split(":");
            String worldName = chunkParts[0];
            int chunkX = Integer.parseInt(chunkParts[1].split(",")[0]);
            int chunkZ = Integer.parseInt(chunkParts[1].split(",")[1]);
        
            World world = Bukkit.getWorld(worldName);
            if (world == null) {
                // Kept, not deleted: the world may only be unloaded. Still counted,
                // so the completion message is sent.
                getLogger().warning("World '" + worldName + "' not found for chunk " + entry.getKey());
                finishDeletingChunk(sender, totalChunks, processedChunks, sendMessageOnCompletion, totalDeleted);
                continue;
            }
        
            List<String> internalNames = entry.getValue();
            addDeletingChunk(world, chunkX, chunkZ);
            world.setChunkForceLoaded(chunkX, chunkZ, true);
        
            whenEntitiesLoaded(world, chunkX, chunkZ, entitiesLoaded -> {
                if (!world.isChunkLoaded(chunkX, chunkZ)) {
                    getLogger().warning("Chunk (" + chunkX + ", " + chunkZ + ") did not load in time.");
                    removeDeletingChunk(world, chunkX, chunkZ); // Cleanup after deletion
                    finishDeletingChunk(sender, totalChunks, processedChunks, sendMessageOnCompletion, totalDeleted);
                    return;
                }
                deleteDealersInChunk(world, chunkX, chunkZ, internalNames, sender, totalChunks, processedChunks, sendMessageOnCompletion, totalDeleted, entitiesLoaded);
            });
        }
    }
    
    private void deleteDealersInChunk(World world, int chunkX, int chunkZ, List<String> internalNames, CommandSender sender, int totalChunks, int[] processedChunks, boolean sendMessageOnCompletion, int[] totalDeleted, boolean entitiesLoaded) {
        for (String internalName : internalNames) {
            LivingEntity mob = getDealerByInternalName(internalName);
            if (mob != null) {
                // First clean up all associated inventories
                deleteAssociatedInventories(mob);

                // Jockey stacks only exist on mob dealers we spawned; a
                // Citizens-backed dealer has nothing here to tear down.
                if (mob instanceof Mob mobEntity && Dealer.getBackend(mob) != Dealer.Backend.CITIZENS) {
                    // Create a JockeyManager to handle stack cleanup
                    JockeyManager jockeyManager = new JockeyManager(mobEntity);

                    // Clean up all jockeys in the stack
                    jockeyManager.cleanup();

                    // First check and remove any armor stand passengers from ALL mobs in the stack
                    List<JockeyNode> jockeys = jockeyManager.getJockeys();
                    for (JockeyNode jockey : jockeys) {
                        Mob currentMob = jockey.getMob();
                        for (Entity passenger : new ArrayList<>(currentMob.getPassengers())) {
                            if (passenger instanceof ArmorStand) {
                                passenger.remove();
                            }
                        }
                    }

                    // Now remove all jockeys and vehicles from top down
                    for (int i = jockeys.size() - 1; i > 0; i--) {
                        JockeyNode jockey = jockeys.get(i);
                        // First unmount to prevent any issues
                        jockey.unmount();
                        // Then remove the physical entity
                        jockey.getMob().remove();
                    }
                }

                // Remove the dealer and all its data
                if (Dealer.removeDealer(mob)) {
                    DealerInventory.unregisterAllListeners(mob);
                    removeDealerData(internalName);
                    totalDeleted[0]++;
                }
                
                // Clear any remaining references
                AdminMenu.clearAllEditModes(mob);
                
                // Remove from jockey manager cache
                DealerEventListener.clearJockeyManagerCache(mob.getUniqueId());
            } else if (entitiesLoaded && removeOrphanDealer(internalName)) {
                totalDeleted[0]++;
            } else {
                getLogger().warning("Dealer '" + internalName + "' could not be found in chunk.");
            }
        }
    
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (world.isChunkForceLoaded(chunkX, chunkZ)) {
                world.setChunkForceLoaded(chunkX, chunkZ, false);
            }
            removeDeletingChunk(world, chunkX, chunkZ); // Cleanup after deletion
        }, 40L);

        finishDeletingChunk(sender, totalChunks, processedChunks, sendMessageOnCompletion, totalDeleted);
    }

    /** Counts one chunk of a delete-all as done, skipped or not, and reports once the last one is. */
    private void finishDeletingChunk(CommandSender sender, int totalChunks, int[] processedChunks, boolean sendMessageOnCompletion, int[] totalDeleted) {
        synchronized (processedChunks) {
            processedChunks[0]++;
            if (processedChunks[0] == totalChunks && sendMessageOnCompletion) {
                Bukkit.getScheduler().runTask(this, () ->
                    sender.sendMessage(getLocalization().text(
                        sender,
                        "commands.dealers-deleted",
                        "count",
                        totalDeleted[0]
                    ))
                );
            }
        }
    }

    /**
     * Deletes a dealer whose mob or NPC is gone: its settings in config.yml,
     * its location in data/dealers.yaml, and the binding on any Citizens NPC
     * still naming it. Without this such a dealer could never be deleted,
     * and its name never reused.
     *
     * @return false if the dealer's body has turned up after all
     */
    public boolean removeOrphanDealer(String internalName) {
        if (getDealerByInternalName(internalName) != null) {
            return false;
        }
        getLogger().info("Dealer '" + internalName + "' has no mob or NPC left; removing its records.");
        CitizensDealerSupport.releaseNpcsBoundTo(internalName);
        if (getConfig().contains("dealers." + internalName)) {
            getConfig().set("dealers." + internalName, null);
            saveConfig();
        }
        removeDealerData(internalName);
        return true;
    }
    
    
    /** Forgets a deleted dealer's budget ledger; see {@link DealerBudgetStore#forgetDealer}. */
    public void forgetDealerBudget(String internalName) {
        if (dealerBudgetService != null && internalName != null) {
            dealerBudgetService.store().forgetDealer(internalName);
        }
    }

    /** Removes a gone dealer's location from dealers.yaml and its budget, as /ncc delete does. */
    public void removeDealerRecords(String internalName) {
        removeDealerData(internalName);
    }

    private void removeDealerData(String internalName) {
        forgetDealerBudget(internalName);
        File dealersFile = new File(getDataFolder(), "data/dealers.yaml");
        FileConfiguration dealersConfig = StoreFile.loadForUpdate(dealersFile, getLogger());
        // An unreadable file is left alone rather than saved over with one entry.
        boolean dealersWritable = dealersConfig != null;
        if (!dealersWritable) {
            dealersConfig = new YamlConfiguration();
        }
    
        internalName = internalName.trim(); // Sanitize input
        String path = "dealers." + internalName;
    
        if (!dealersConfig.contains(path)) {
            return;
        }
    
        dealersConfig.set(path, null); // Remove dealer
    
        try {
            if (dealersWritable) dealersConfig.save(dealersFile); // Save updated YAML
        } catch (IOException e) {
            getLogger().severe("Failed to save dealers.yaml while removing dealer: " + internalName);
            e.printStackTrace();
        }
    }
    
    public boolean isChunkBeingDeleted(World world, int chunkX, int chunkZ) {
        return currentlyDeletingChunks.contains(world.getName() + ":" + chunkX + "," + chunkZ);
    }
    
    public void addDeletingChunk(World world, int chunkX, int chunkZ) {
        currentlyDeletingChunks.add(world.getName() + ":" + chunkX + "," + chunkZ);
    }
    
    public void removeDeletingChunk(World world, int chunkX, int chunkZ) {
        currentlyDeletingChunks.remove(world.getName() + ":" + chunkX + "," + chunkZ);
    }
    
    
    
}
