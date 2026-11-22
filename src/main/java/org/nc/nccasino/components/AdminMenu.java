package org.nc.nccasino.components;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Frog;
import org.bukkit.entity.Horse;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Mob;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Panda;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.PiglinBrute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Slime;
import org.bukkit.entity.TropicalFish;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.entity.ZombieVillager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.nc.nccasino.currency.DealerCurrencySnapshot;
import org.nc.nccasino.payout.PayoutMessages;
import org.nc.nccasino.helpers.CopperGolemState;
import org.nc.nccasino.helpers.VariantNames;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.integrations.CitizensDealerSupport;
import org.nc.nccasino.entities.JockeyManager;
import org.nc.nccasino.entities.JockeyNode;
import org.nc.nccasino.entities.Menu;
import org.nc.nccasino.games.Slots.SlotsConfig;
import org.nc.nccasino.helpers.NumericInput;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.listeners.DealerEventListener;

import net.md_5.bungee.api.ChatColor;

public class AdminMenu extends Menu {

    /**
     * We store a reference to the "owner" Player's UUID so we know
     * which player maps we must remove references from in cleanup().
     */
    private LivingEntity dealer;
    // Track click state per player
    private int chipIndex=1;
    // Static maps referencing AdminInventory or the player's editing states
    private static final Map<UUID, LivingEntity> moveMode = new HashMap<>();
    private static final Map<UUID, LivingEntity> nameEditMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> timerEditMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> standOn17Mode = new HashMap<>();
    public static final Map<UUID, LivingEntity> editMinesMode = new HashMap<>();
    private static final Map<UUID, LivingEntity> amsgEditMode = new HashMap<>();
    private static final Map<UUID, LivingEntity> chipEditMode = new HashMap<>();
    private static final Map<UUID, LivingEntity> currencyEditMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> decksEditMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> dragonEditMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> editRpsChainMode = new HashMap<>();
    public static final Map<UUID, LivingEntity> editCoinFlipChainMode = new HashMap<>();

    /** Which chat-prompt field {@link #blackjackFieldEditMode} is currently open for. */
    public enum BlackjackEditField { MAX_HANDS, INSURANCE_TIMEOUT, TURN_TIMER_TIMEOUT }
    // One consolidated pair covers every BlackjackMenu numeric chat prompt
    // beyond the pre-existing timer/standOn17/decks maps above -- a typed
    // "which field" companion map instead of one more single-purpose
    // Map<UUID, LivingEntity> per field.
    public static final Map<UUID, LivingEntity> blackjackFieldEditMode = new HashMap<>();
    public static final Map<UUID, BlackjackEditField> blackjackFieldEditTarget = new HashMap<>();

    // All active AdminInventories by player ID
    public static final Map<UUID, AdminMenu> adminInventories = new HashMap<>();
    // Tracks which dealer is being edited by which player
    public static final Map<UUID, LivingEntity> localMob = new HashMap<>();
    private final Map<UUID, Boolean> movingDealers = new HashMap<>();


        private enum CurrencyMode {
            VANILLA,
            CUSTOM,
            VAULT
        }
        private CurrencyMode currencyMode;



    /**
     * Constructor: creates an AdminInventory for a specific dealer, owned by a specific player.
     */
    public AdminMenu(UUID dealerId, Player player, Nccasino plugin) {
        super(
            player, 
            plugin, 
            dealerId, 
            plugin.getLocalization().text(
                player,
                "admin.title",
                "dealer",
                Dealer.getInternalName(Dealer.findDealer(dealerId, player.getLocation()))
            ),
            45,
            null,
            null
        );
        // Find the actual Villager instance (the "dealer")
        this.dealer = Dealer.findDealer(dealerId, player.getLocation());

        this.currencyMode = loadCurrencyModeFromConfig();
        adminInventories.put(this.ownerId, this);
        setupSlotMapping();
        initializeMenu();
        registerListener();
    }
   public UUID getDealerId(){
    return dealerId;
   }

   private final void setupSlotMapping(){
    slotMapping.clear();
    slotMapping.put(SlotOption.EDIT_DISPLAY_NAME, 6);
    slotMapping.put(SlotOption.EDIT_GAME_TYPE, 0);
    slotMapping.put(SlotOption.GAME_OPTIONS, 2);
    slotMapping.put(SlotOption.EDIT_ANIMATION_MESSAGE, 8);
    slotMapping.put(SlotOption.USE_VAULT, 28);   
    slotMapping.put(SlotOption.EDIT_CURRENCY, 31);
    slotMapping.put(SlotOption.TOGGLE_CURRENCY_MODE, 40);
    slotMapping.put(SlotOption.EXIT, 36);
    slotMapping.put(SlotOption.PM, 38);

    slotMapping.put(SlotOption.MOVE_DEALER, 42);
    slotMapping.put(SlotOption.DELETE_DEALER, 44);
    slotMapping.put(SlotOption.CHIP_SIZE1, 20);
    slotMapping.put(SlotOption.CHIP_SIZE2, 21);
    slotMapping.put(SlotOption.CHIP_SIZE3, 22);
    slotMapping.put(SlotOption.CHIP_SIZE4, 23);
    slotMapping.put(SlotOption.CHIP_SIZE5, 24);
    slotMapping.put(SlotOption.MOB_SETTINGS, 4);
    slotMapping.put(SlotOption.JOCKEY_MENU, 13);
    slotMapping.put(SlotOption.CITIZENS_BIND, 5);
   }


    /**
     * Registers this inventory as an event listener with the plugin.
     */
    private void registerListener() {
        HandlerList.unregisterAll(this); // Ensure no duplicate listeners
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }
    
    @Override
    protected void initializeMenu() {


        String internalName = Dealer.getInternalName(dealer);
    
        // Retrieve dealer config values safely
        FileConfiguration config = plugin.getConfig();
        String currentGame = config.getString("dealers." + internalName + ".game", "Unknown");
  
    
        String currentAnimationMessage = config.getString("dealers." + internalName + ".animation-message", "Default Message");
    
        //String currencyMaterial = config.getString("dealers." + internalName + ".currency.material", "UNKNOWN");
       // String currencyName = config.getString("dealers." + internalName + ".currency.name", "Unknown Currency");
        addItemAndLore(
            Material.NAME_TAG,
            1,
            text("admin.edit-display-name"),
            slotMapping.get(SlotOption.EDIT_DISPLAY_NAME),
            text("admin.current", "value", Dealer.getName(dealer))
        );
        switch(currentGame){
            case"Mines":{
                addItemAndLore(Material.TNT, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case"Roulette":{
                addItemAndLore(Material.ENDER_PEARL, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }  
            case"Blackjack":{
                addItemAndLore(Material.CREEPER_HEAD, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case "Baccarat":{
                addItemAndLore(Material.SKELETON_SKULL, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case "Coin Flip":{
                addItemAndLore(Material.SUNFLOWER, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case "Rock Paper Scissors":{
                addItemAndLore(Material.PAPER, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case "Dragon Descent":{
                addItemAndLore(Material.DRAGON_HEAD, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            case "Slots":{
                addItemAndLore(Material.REDSTONE_BLOCK, 1, text("admin.edit-game-type"), slotMapping.get(SlotOption.EDIT_GAME_TYPE), text("admin.current", "value", localizedGameName(currentGame)));
                break;
            }
            default:
            break;
        }
        
        List<String> gameSettingsLore = getGameSettingsLore(config, internalName, currentGame);
        addItemAndLore(
            Material.BOOK,
            1,
            text("admin.game-settings", "game", localizedGameName(currentGame)),
            slotMapping.get(SlotOption.GAME_OPTIONS),
            gameSettingsLore.toArray(new String[0])
        );
    
        addItemAndLore(
            Material.RED_STAINED_GLASS_PANE,
            1,
            text("admin.edit-animation-message"),
            slotMapping.get(SlotOption.EDIT_ANIMATION_MESSAGE),
            text("admin.current", "value", currentAnimationMessage)
        );

       /*  addItem(createCustomItem(Material.GOLD_INGOT, "Edit Currency", "Current: " + currencyName + " (" + currencyMaterial + ")"),slotMapping.get(SlotOption.EDIT_CURRENCY));*/
        if (dealer != null && Dealer.getBackend(dealer) != Dealer.Backend.CITIZENS) {
            addItemAndLore(Material.COMPASS, 1, text("admin.move-dealer"), slotMapping.get(SlotOption.MOVE_DEALER));
        }
        if (CitizensDealerSupport.isAvailable()) {
            boolean bound = dealer != null && Dealer.getBackend(dealer) == Dealer.Backend.CITIZENS;
            addItemAndLore(Material.PLAYER_HEAD, 1,
                text(bound ? "admin.rebind-citizens-npc" : "admin.bind-citizens-npc"),
                slotMapping.get(SlotOption.CITIZENS_BIND),
                text("admin.bind-citizens-npc-lore"));
        }
        addItemAndLore(Material.BARRIER, 1, text("admin.delete-dealer"), slotMapping.get(SlotOption.DELETE_DEALER));
        addItemAndLore(Material.SPRUCE_DOOR, 1, text("admin.exit"), slotMapping.get(SlotOption.EXIT));

        ItemStack head=createPlayerHeadItem(player, 1);
        setCustomItemMeta(head, text("admin.player-menu"));
        ItemMeta meta = head.getItemMeta();
    
        if (meta != null) {
            meta.setDisplayName(ChatColor.YELLOW + text("admin.player-menu"));
            head.setItemMeta(meta);
        }

        addItem(head,slotMapping.get(SlotOption.PM) );
        updateCurrencyButtons();

        if (dealer instanceof Mob mobDealer && Dealer.getBackend(dealer) != Dealer.Backend.CITIZENS) {
            Material mobEgg = MobSelectionMenu.getSpawnEggFor(mobDealer.getType());

            // Now display that egg item in the slot
            List<String> lore = getMobSelectionLore(mobDealer);
            addItemAndLore(mobEgg, 1, text("admin.edit-mob-settings"), slotMapping.get(SlotOption.MOB_SETTINGS), lore.toArray(new String[0]));
        } else {
            // A Citizens NPC's body -- its type, skin, equipment and position --
            // is configured through Citizens' own commands, so offering our mob
            // editor here would be misleading. Show what the dealer is bound to
            // instead, and point the admin at the right tool.
            addItemAndLore(Material.PLAYER_HEAD, 1, text("admin.citizens-npc"),
                slotMapping.get(SlotOption.MOB_SETTINGS),
                text("admin.citizens-npc-lore"));
        }
    }
    
    private List<String> getGameSettingsLore(FileConfiguration config, String internalName, String gameType) {
        List<String> lore = new ArrayList<>();
        
        switch (gameType) {
            case "Blackjack":
                int blackjackTimer = config.getInt("dealers." + internalName + ".timer", 30);
                int standOn17Chance = config.getInt("dealers." + internalName + ".stand-on-17", 100);
                int blackjackDecks = config.getInt("dealers." + internalName + ".number-of-decks", 6);
                lore.add(text("admin.timer-lore", "value", blackjackTimer));
                lore.add(text("admin.stand-17-lore", "value", standOn17Chance));
                lore.add(text("admin.decks-lore", "value", blackjackDecks));
                break;
    
            case "Roulette":
                int rouletteTimer = config.getInt("dealers." + internalName + ".timer", 30);
                lore.add(text("admin.timer-lore", "value", rouletteTimer));
                break;
    
            case "Mines":
                int defaultMines = config.getInt("dealers." + internalName + ".default-mines", 3);
                lore.add(text("admin.default-mines-lore", "value", defaultMines));
                break;
    
            case "Baccarat":
                int baccaratTimer = config.getInt("dealers." + internalName + ".timer", 30);
                int baccaratDecks = config.getInt("dealers." + internalName + ".number-of-decks", 8);
                lore.add(text("admin.timer-lore", "value", baccaratTimer));
                lore.add(text("admin.decks-lore", "value", baccaratDecks));
                break;
    
            case "Coin Flip":
                org.nc.nccasino.games.CoinFlip.CoinFlipMode coinFlipMode = plugin.getCoinFlipMode(internalName);
                String coinFlipModeLabel = text(coinFlipMode == org.nc.nccasino.games.CoinFlip.CoinFlipMode.PLAYER_VS_DEALER
                    ? "coin-flip-settings.mode-pvd"
                    : "coin-flip-settings.mode-pvp");
                lore.add(text("admin.coin-flip-mode-lore", "value", coinFlipModeLabel));
                boolean coinFlipModeSwitching = plugin.getCoinFlipModeSwitchingEnabled(internalName);
                String coinFlipModeSwitchingLabel = text(coinFlipModeSwitching
                    ? "coin-flip-settings.mode-switching-enabled"
                    : "coin-flip-settings.mode-switching-disabled");
                lore.add(text("admin.coin-flip-mode-switching-lore", "value", coinFlipModeSwitchingLabel));
                int coinFlipTimer = config.getInt("dealers." + internalName + ".timer", 30);
                lore.add(text("admin.coin-flip-timer-lore", "value", coinFlipTimer));
                int coinFlipMaxChain = plugin.getCoinFlipMaxChainRounds(internalName);
                lore.add(coinFlipMaxChain <= 0
                    ? text("admin.coin-flip-max-chain-lore-unbounded")
                    : text("admin.coin-flip-max-chain-lore", "value", coinFlipMaxChain));
                break;
            case "Rock Paper Scissors":
                org.nc.nccasino.games.RockPaperScissors.RpsMode rpsMode = plugin.getRockPaperScissorsMode(internalName);
                String rpsModeLabel = text(rpsMode == org.nc.nccasino.games.RockPaperScissors.RpsMode.PLAYER_VS_DEALER
                    ? "rock-paper-scissors-settings.mode-pvd"
                    : "rock-paper-scissors-settings.mode-pvp");
                lore.add(text("admin.rps-mode-lore", "value", rpsModeLabel));
                boolean rpsModeSwitching = plugin.getRpsModeSwitchingEnabled(internalName);
                String rpsModeSwitchingLabel = text(rpsModeSwitching
                    ? "rock-paper-scissors-settings.mode-switching-enabled"
                    : "rock-paper-scissors-settings.mode-switching-disabled");
                lore.add(text("admin.rps-mode-switching-lore", "value", rpsModeSwitchingLabel));
                int rpsTimer = config.getInt("dealers." + internalName + ".timer", 30);
                lore.add(text("admin.rps-timer-lore", "value", rpsTimer));
                int rpsMaxChain = plugin.getRpsMaxChainRounds(internalName);
                lore.add(rpsMaxChain <= 0
                    ? text("admin.rps-max-chain-lore-unbounded")
                    : text("admin.rps-max-chain-lore", "value", rpsMaxChain));
                break;
            case "Dragon Descent":
                int defaultColumns = config.getInt("dealers." + internalName + ".default-columns", 7);
                int defaultVines = config.getInt("dealers." + internalName + ".default-vines", 5);
                int defaultFloors = config.getInt("dealers." + internalName + ".default-floors", 4);
                lore.add(text("admin.default-columns-lore", "value", defaultColumns));
                lore.add(text("admin.default-vines-lore", "value", defaultVines));
                lore.add(text("admin.default-floors-lore", "value", defaultFloors));
                break;
            case "Slots":
                SlotsConfig slotsConfig = SlotsConfig.load(plugin, internalName);
                String slotsRtp = String.format(
                    Locale.ROOT,
                    "%.2f%%",
                    slotsConfig.paytable().theoreticalRtp() * 100.0);
                lore.add(text("admin.slots-rtp-lore", "rtp", slotsRtp));
                break;
            default:
                lore.add(text("admin.no-settings"));
                break;
        }
        
        return lore;
    }
    
    /**
     * Returns whether the player is currently editing something else (rename, timer, etc.).
     */
    public static boolean isPlayerOccupied(UUID playerId) {
        LivingEntity mob = nameEditMode.get(playerId);
        return (mob != null)
            || (standOn17Mode.get(playerId) != null)
            || (editMinesMode.get(playerId) != null)
            || (editRpsChainMode.get(playerId) != null)
            || (editCoinFlipChainMode.get(playerId) != null)
            || (timerEditMode.get(playerId) != null)
            || (amsgEditMode.get(playerId) != null)
            || (moveMode.get(playerId) != null)
            || (chipEditMode.get(playerId) != null)
            || (localMob.get(playerId) != null)
            || (currencyEditMode.get(playerId) != null);

    }
    
    public static List<String> playerOccupations(UUID playerId) {
        List<String> occupations = new ArrayList<>();
    
        if (nameEditMode.get(playerId) != null) {
            occupations.add("occupations.display-name");
        }
        if (timerEditMode.get(playerId) != null) {
            occupations.add("occupations.timer");
        }
        if (amsgEditMode.get(playerId) != null) {
            occupations.add("occupations.animation-message");
        }
        if (moveMode.get(playerId) != null) {
            occupations.add("occupations.location");
        }
        if (chipEditMode.get(playerId) != null) {
            occupations.add("occupations.chip-size");
        }
        if (standOn17Mode.get(playerId) != null) {
            occupations.add("occupations.stand-on-17");
        }
        if (editMinesMode.get(playerId) != null) {
            occupations.add("occupations.default-mines");
        }
        if (editRpsChainMode.get(playerId) != null) {
            occupations.add("occupations.rps-max-chain");
        }
        if (editCoinFlipChainMode.get(playerId) != null) {
            occupations.add("occupations.coin-flip-max-chain");
        }
        if (currencyEditMode.get(playerId) != null) {///////////might never get to this
            occupations.add("occupations.currency-item");
        }
        return occupations;
    }
    public static List<LivingEntity> getOccupiedDealers(UUID playerId) {
        List<LivingEntity> mobs = new ArrayList<>();
    
        LivingEntity mob;
    
        if ((mob = nameEditMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = timerEditMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = standOn17Mode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = editMinesMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = editRpsChainMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = editCoinFlipChainMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = amsgEditMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = moveMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = chipEditMode.get(playerId)) != null) {
            mobs.add(mob);
        }
        if ((mob = currencyEditMode.get(playerId)) != null) {
            mobs.add(mob);
        }
    
        return mobs;
    }
    
    /**
     * Handle inventory clicks for AdminInventory.
     */
    @Override
    public void handleCustomClick(SlotOption option, Player player, InventoryClickEvent event) {

  
        // Throttle clicking slightly to prevent spam
        String internalName = Dealer.getInternalName(dealer);
        String currentGame = plugin.getConfig().getString("dealers." + internalName + ".game", "Unknown");

        switch (option) {
            case EDIT_DISPLAY_NAME:
                handleEditDealerName(player);
                playDefaultSound(player);
                break;
            case EDIT_GAME_TYPE:
                handleSelectGameType(player);
                playDefaultSound(player);
                break;
            case MOVE_DEALER:
                handleMoveDealer(player);
                playDefaultSound(player);
                break;
            case CITIZENS_BIND:
                handleCitizensBind(player);
                playDefaultSound(player);
                break;
            case DELETE_DEALER:
                handleDeleteDealer(player);
                playDefaultSound(player);
                break;
            case EDIT_CURRENCY:
                handleEditCurrency(player,event);
                playDefaultSound(player);
                break;
            case USE_VAULT:
                // handleUseVault(player);
                playDefaultSound(player);
                break;
                case TOGGLE_CURRENCY_MODE:
                handleToggleCurrencyMode(player);
                playDefaultSound(player);
              break;
            case GAME_OPTIONS:
                playDefaultSound(player);
                handleGameOptions(player,currentGame);
                break;
            case EDIT_ANIMATION_MESSAGE:
                handleAnimationMessage(player);
                playDefaultSound(player);
                break;
            case CHIP_SIZE1:
                handleEditChipSize(player,1);
                playDefaultSound(player);
                break;
            case CHIP_SIZE2:
                handleEditChipSize(player,2);
                playDefaultSound(player);
                break;
            case CHIP_SIZE3:
                handleEditChipSize(player,3);
                playDefaultSound(player);
                break;
            case CHIP_SIZE4:
                handleEditChipSize(player,4);
                playDefaultSound(player);
                break;
            case CHIP_SIZE5:
                handleEditChipSize(player,5);
                playDefaultSound(player);
                break;
            case PM:
                playDefaultSound(player);
                handlePlayerMenu(player);
                break;
            case MOB_SETTINGS:
                handleDealerSettings(player);
                playDefaultSound(player);
                break;
            case TEST_MENU:
                handleTestMenu(player);
                playDefaultSound(player);
                break;
            default:
            
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            switch(messPref){
                case STANDARD:{
                player.sendMessage(text("admin.invalid-option"));
                    break;}
                case VERBOSE:{
                player.sendMessage(text("admin.invalid-admin-option"));
                    break;}
                default:{
                    break;}
            }
                
                break;
        }

    }

    /**
     * Starts the "right-click the NPC you want" flow for this dealer.
     */
    private void handleCitizensBind(Player player) {
        if (!CitizensDealerSupport.isAvailable()) {
            return;
        }
        if (dealer == null) {
            dealer = Dealer.findDealer(dealerId, player.getLocation());
        }
        String internalName = (dealer != null) ? Dealer.getInternalName(dealer) : null;
        if (internalName == null) {
            player.sendMessage(text("admin.dealer-not-found"));
            return;
        }
        CitizensDealerSupport.beginBindFlow(player, internalName);
    }

    private void handleDealerSettings(Player player) {
        // Ensure we have a valid dealer reference
        if (dealer == null) {
            dealer = Dealer.findDealer(dealerId, player.getLocation());
        }

        if (dealer == null) {
            player.sendMessage(text("admin.dealer-not-found"));
            return;
        }

        // Species, variant and jockey editing are all mob-only. A Citizens NPC's
        // appearance is Citizens' to manage, so send the admin there instead of
        // opening a menu whose every button would be a no-op.
        if (!(dealer instanceof Mob) || Dealer.getBackend(dealer) == Dealer.Backend.CITIZENS) {
            player.sendMessage(text("admin.citizens-npc-lore"));
            return;
        }

        MobSettingsMenu mobSettingsMenu = new MobSettingsMenu(
            dealerId,
            player,
            text("mob-settings.title", "dealer", Dealer.getInternalName(dealer)),
            (p) -> {
                if (adminInventories.containsKey(player.getUniqueId())) {
                    player.openInventory(adminInventories.get(player.getUniqueId()).getInventory());
                } else {
                    AdminMenu newAdminInventory = new AdminMenu(dealerId, player, plugin);
                    player.openInventory(newAdminInventory.getInventory());
                }
            },
            plugin,
            text("admin.title", "dealer", Dealer.getInternalName(dealer))
        );
        player.openInventory(mobSettingsMenu.getInventory());
    }

    private void handlePlayerMenu(Player player) {
        if (player.hasPermission("nccasino.playermenu")){
            PlayerMenu pm = new PlayerMenu(player, plugin,dealerId, (p) -> {


                if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                    AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                    player.openInventory(adminInventory.getInventory());
                } else {
                    AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                    player.openInventory(adminInventory.getInventory());
                }
            },
                plugin.getLocalization().text(
                    player,
                    "admin.title",
                    "dealer",
                    Dealer.getInternalName(dealer)
                )
            );
            player.openInventory(pm.getInventory());
        }
        else {
            player.sendMessage(text("admin.player-menu-no-permission"));
        }
    }

    private void handleTestMenu(Player player) {
        String returnMessage = plugin.getLocalization().text(
            player,
            "game-options.return-admin",
            "dealer",
            Dealer.getInternalName(dealer)
        );
        TestMenu testMenu = new TestMenu(player, plugin, dealerId, returnMessage,(p) -> {
            if (adminInventories.containsKey(player.getUniqueId())) {
                player.openInventory(adminInventories.get(player.getUniqueId()).getInventory());
            } else {
                AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                player.openInventory(adminInventory.getInventory());
            }
        });
    
        player.openInventory(testMenu.getInventory());
    }
    
    // ----- Option handlers -----
    private void handleGameOptions(Player player, String currentGame) {
        switch(currentGame){
            case "Mines":{
                MinesMenu minesAdminInventory = new MinesMenu(
                    dealerId,
                    player,
                    text("mines-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {

                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
        
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );
            player.openInventory(minesAdminInventory.getInventory());
            break;
            }
            case "Roulette":{
                RouletteMenu rouletteAdminInventory = new RouletteMenu(
                    dealerId,
                    player,
                    text("roulette-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
        
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
        
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );
                player.openInventory(rouletteAdminInventory.getInventory());

                break;
            }
            case "Coin Flip":{
                CoinFlipMenu rouletteAdminInventory = new CoinFlipMenu(
                    dealerId,
                    player,
                    text("coin-flip-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
        
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
        
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );
            
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            switch(messPref){
                case VERBOSE:{
                    //player.sendMessage("§aRoulette Settings Opened.");
                    break;}
                default:{
                    break;}
            }
                player.openInventory(rouletteAdminInventory.getInventory());

                break;
            }
            case "Rock Paper Scissors":{
                RockPaperScissorsMenu rpsAdminInventory = new RockPaperScissorsMenu(
                    dealerId,
                    player,
                    text("rock-paper-scissors-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {

                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }

                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );
                player.openInventory(rpsAdminInventory.getInventory());
                break;
            }
            case "Baccarat":{
                BaccaratMenu baccaratAdminInventory = new BaccaratMenu(
                    dealerId,
                    player,
                    text("baccarat-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
        
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
        
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );
                player.openInventory(baccaratAdminInventory.getInventory());
                break;
            }
            case "Blackjack":{
                BlackjackMenu blackjackAdminInventory = new BlackjackMenu(
                    dealerId,
                    player,
                    text("blackjack-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
        
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
        
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
            );

                player.openInventory(blackjackAdminInventory.getInventory());
                break;
            }
            case "Dragon Descent":{
                DragonDescentMenu dragonAdminInventory = new DragonDescentMenu(
                    dealerId,
                    player,
                    text("dragon-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer))
                );
                player.openInventory(dragonAdminInventory.getInventory());
                break;
            }
            case "Slots":{
                SlotsMenu slotsAdminInventory = new SlotsMenu(
                    dealerId,
                    player,
                    text("slots-settings.title", "dealer", Dealer.getInternalName(dealer)),
                    (uuid) -> {
                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                        }
                    },
                    plugin, text("admin.title", "dealer", Dealer.getInternalName(dealer)),
                    Dealer.getInternalName(dealer)
                );
                player.openInventory(slotsAdminInventory.getInventory());
                break;
            }
            default:{
                break;}
            }

        }

    /** Load dealer's currency mode from config so the menu displays the current selection (VAULT/VANILLA/CUSTOM). */
    private CurrencyMode loadCurrencyModeFromConfig() {
        if (dealer == null) return CurrencyMode.VANILLA;
        String internalName = Dealer.getInternalName(dealer);
        String raw = plugin.getConfig().getString("dealers." + internalName + ".currency.mode", "STANDARD");
        if (raw == null) return CurrencyMode.VANILLA;
        String normalized = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if ("VAULT".equals(normalized)) return CurrencyMode.VAULT;
        return CurrencyMode.VANILLA; // VANILLA, STANDARD, CUSTOM (for now), or any other value
    }

    private void handleToggleCurrencyMode(Player player) {
        this.currencyMode = loadCurrencyModeFromConfig();

        CurrencyMode next;
        switch (this.currencyMode) {
            case VANILLA: next = CurrencyMode.VAULT; break;
            // case CUSTOM:  next = CurrencyMode.VAULT;  break;
            case VAULT:   next = CurrencyMode.VANILLA; break;
            default:     next = CurrencyMode.VANILLA; break;
        }

        // If switching to VAULT, require Vault + economy to be available
        if (next == CurrencyMode.VAULT && plugin.getVaultHook() != null && !plugin.getVaultHook().isEconomyAvailable()) {
            Preferences.MessageSetting messPref = plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            if (messPref != Preferences.MessageSetting.NONE) {
                if (!plugin.getVaultHook().isVaultPresent()) {
                    player.sendMessage(text("admin.vault-missing"));
                } else {
                    player.sendMessage(text("admin.economy-missing"));
                }
            }
            return;
        }

        if (dealer == null) {
            return;
        }
        String internalName = Dealer.getInternalName(dealer);
        changeCurrency(player,
            () -> plugin.getConfig().set("dealers." + internalName + ".currency.mode", next.name()),
            () -> {
                this.currencyMode = next;
                updateCurrencyButtons();
                if (plugin.getPreferences(player.getUniqueId()).getMessageSetting() == Preferences.MessageSetting.VERBOSE) {
                    player.sendMessage(text("admin.currency-mode-switched", "mode", next.name()));
                }
            });
    }

    /**
     * Changes this dealer's currency (item or Vault mode) without touching the
     * money already in play. Its tables are settled first, the way a server
     * stop settles them, while the config still names the currency they were
     * played in: what is owed is paid and stakes are refunded in that currency.
     * Only then does {@code change} write the new one, and the dealer is
     * rebuilt with it. With anyone mid-game the admin confirms first.
     */
    private void changeCurrency(Player player, Runnable change, Runnable afterwards) {
        java.util.Set<UUID> playing = plugin.playersMidGame(dealer);
        if (playing.isEmpty()) {
            applyCurrencyChange(change);
            afterwards.run();
            return;
        }
        String internalName = Dealer.getInternalName(dealer);
        player.sendMessage(text("admin.currency-change-players",
            "count", playing.size(), "currency", plugin.currencySnapshot(internalName).label()));
        confirmCurrencyChange(player, () -> {
            applyCurrencyChange(change);
            afterwards.run();
        });
    }

    /** Opens the Yes/No prompt for a currency change; {@code confirmed} runs on Yes. */
    void confirmCurrencyChange(Player player, Runnable confirmed) {
        ConfirmMenu confirm = new ConfirmMenu(
            player,
            dealerId,
            text("admin.currency-change-confirm-title"),
            (uuid) -> {
                player.closeInventory();
                confirmed.run();
            },
            (uuid) -> {
                AdminMenu adminMenu = AdminMenu.adminInventories.get(player.getUniqueId());
                if (adminMenu == null) {
                    adminMenu = new AdminMenu(dealerId, player, plugin);
                }
                player.openInventory(adminMenu.getInventory());
            },
            plugin
        );
        player.openInventory(confirm.getInventory());
    }

    private void applyCurrencyChange(Runnable change) {
        String internalName = Dealer.getInternalName(dealer);
        // Settle in the old currency before the config names the new one; the
        // pin covers anything in the teardown that reads it.
        DealerCurrencySnapshot playedIn = plugin.currencySnapshot(internalName);
        PayoutMessages.duringCurrencyChange(playedIn.label(),
            () -> plugin.settleDealerTables(dealer, playedIn));
        change.run();
        plugin.saveConfig();
        plugin.reloadDealer(dealer);
    }

    private void updateCurrencyButtons() {
        String internalName = Dealer.getInternalName(dealer);
        Inventory inv = getInventory();
        if (inv == null) return;

        boolean vaultAvailable = plugin.getVaultHook() != null && plugin.getVaultHook().isEconomyAvailable();

        switch (this.currencyMode) {
            case CurrencyMode.VAULT:
                addItemAndLore(Material.GRAY_STAINED_GLASS_PANE, 1, text("admin.select-currency"), slotMapping.get(SlotOption.EDIT_CURRENCY), text("admin.disabled-vault"));
                addItem(createCustomItem(Material.GRAY_STAINED_GLASS_PANE, text("admin.select-currency-disabled")), slotMapping.get(SlotOption.EDIT_CURRENCY));
                if (vaultAvailable) {
                    addItem(createCustomItem(Material.CHEST, text("admin.toggle-currency-mode", "mode", currencyMode.name())), slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE));
                } else {
                    // Vault or economy missing: show disabled state, standard mode used until available
                    String title = (plugin.getVaultHook() != null && plugin.getVaultHook().isVaultPresent())
                        ? text("admin.vault-no-economy")
                        : text("admin.vault-not-found");
                    String subtitle = (plugin.getVaultHook() != null && plugin.getVaultHook().isVaultPresent())
                        ? text("admin.install-economy")
                        : text("admin.install-vault");
                    addItemAndLore(Material.BARRIER, 1, title, slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE), subtitle, text("admin.standard-mode-fallback"));
                }
                break;
            case CurrencyMode.VANILLA:
                addItemAndLore(plugin.getCurrency(internalName), 1, text("admin.select-currency"), slotMapping.get(SlotOption.EDIT_CURRENCY), text("admin.current", "value", plugin.getCurrencyName(internalName)), text("admin.drag-change"));
                addItem(createCustomItem(plugin.getCurrency(internalName), text("admin.select-vanilla-currency")), slotMapping.get(SlotOption.EDIT_CURRENCY));
                addItem(createCustomItem(Material.GRASS_BLOCK, text("admin.toggle-currency-mode", "mode", currencyMode.name())), slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE));
                break;
            // CUSTOM commented out for this release (cycle is VANILLA <-> VAULT only)
            // case CurrencyMode.CUSTOM:
            //     addItem(createCustomItem(plugin.getCurrency(internalName), "Select Custom Currency",1),slotMapping.get(SlotOption.EDIT_CURRENCY));
            //     addItem(createEnchantedItem(Material.GRASS_BLOCK,"Toggle Currency Mode: " + currencyMode.name(),1),slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE));
            //     addItem(createCustomItem(Material.ENDER_CHEST,"Toggle Currency Mode: " + currencyMode.name(),1),slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE));
            //     break;
            default:
                addItem(createCustomItem(plugin.getCurrency(internalName), text("admin.select-vanilla-currency")), slotMapping.get(SlotOption.EDIT_CURRENCY));
                addItem(createCustomItem(Material.GRASS_BLOCK, text("admin.toggle-currency-mode", "mode", currencyMode.name())), slotMapping.get(SlotOption.TOGGLE_CURRENCY_MODE));
                break;
        }
            // Chip Sizes
            for (int i = 1; i <= 5; i++) {
                int chipValue = plugin.getConfig().contains("dealers." + internalName + ".chip-sizes.size" + i)
                    ? plugin.getConfig().getInt("dealers." + internalName + ".chip-sizes.size" + i)
                    : 1; // Default to 1 if missing
                addItemAndLore(
                    plugin.getCurrency(internalName),
                    chipValue,
                    text("admin.edit-chip-size", "index", i),
                    slotMapping.get(SlotOption.valueOf("CHIP_SIZE" + i)),
                    text("admin.current", "value", chipValue)
                );
    } 
    }

    private void handleEditChipSize(Player player,int chipInd) {
        chipIndex=chipInd;
        UUID playerId = player.getUniqueId();
        localMob.put(playerId, dealer);
        chipEditMode.put(playerId, dealer);
        player.closeInventory();
        
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        switch(chipInd){
        case 1:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", 1));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }
            break;
        }
        case 2:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", 2));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }            
            break;
        }
        case 3:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", 3));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }            
            break;
        }
        case 4:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", 4));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }            
            break;
        }
        case 5:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", 5));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }            
            break;
        }
        default:{
            switch(messPref){
                case STANDARD:{
                            player.sendMessage(text("admin.prompt-chip-size"));
                    break;}
                case VERBOSE:{
                            player.sendMessage(text("admin.prompt-chip-index", "index", chipIndex));
                    break;}
                case NONE:{
                            player.sendMessage(text("admin.prompt-new-value"));
                    break;
                }
            }   
            break;
        }
        
        }
    }

    private void handleAnimationMessage(Player player) {
        UUID playerId = player.getUniqueId();
        localMob.put(playerId, dealer);
        amsgEditMode.put(playerId, dealer);
        player.closeInventory();
        
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        switch(messPref){
            case STANDARD:{
                    player.sendMessage(text("admin.prompt-message"));
                break;}
            case VERBOSE:{
                    player.sendMessage(text("admin.prompt-animation-message"));
                break;}
            case NONE:{
                    player.sendMessage(text("admin.prompt-new-value")); break;
            }
        }   
    }

    private void handleEditDealerName(Player player) {
        UUID playerId = player.getUniqueId();
        nameEditMode.put(playerId, dealer);
        localMob.put(playerId, dealer);
        player.closeInventory();
        
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        switch(messPref){
            case STANDARD:{
                    player.sendMessage(text("admin.prompt-name"));
                break;}
            case VERBOSE:{
                    player.sendMessage(text("admin.prompt-dealer-name"));
                break;}
            case NONE:{
                    player.sendMessage(text("admin.prompt-new-value"));break;
            }
        }   
    }

    private void handleSelectGameType(Player player) {
        // Open the Game Options Inventory
        GameOptionsMenu inventory = new GameOptionsMenu(dealerId, player, plugin, dealer,
        (uuid) -> {
        
            // Cancel action: re-open the AdminInventory
            if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                player.openInventory(adminInventory.getInventory());
            } else {
                AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                player.openInventory(adminInventory.getInventory());
            }

        });
        player.openInventory(inventory.getInventory());
    }

    private void handleMoveDealer(Player player) {
        if (dealer == null) {
            player.sendMessage(text("admin.dealer-not-found"));
            return;
        }
        if (Dealer.getBackend(dealer) == Dealer.Backend.CITIZENS) {
            player.sendMessage(text("admin.citizens-npc-lore"));
            return;
        }
        UUID playerId = player.getUniqueId();

        moveMode.put(playerId, dealer);
        localMob.put(playerId, dealer);
        player.closeInventory();
        
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        switch(messPref){
            case STANDARD:{
                    player.sendMessage(text("admin.prompt-move"));
                break;}
            case VERBOSE:{
                    player.sendMessage(text("admin.prompt-move-detailed"));
                 break;}
            case NONE:{
                    player.sendMessage(text("admin.prompt-destination"));break;
            }
        } 
    }

    private void handleDeleteDealer(Player player) {
        int slot = slotMapping.get(SlotOption.DELETE_DEALER);
        Inventory playerInventory = getInventory();
        ItemStack deleteItem = playerInventory.getItem(slot);
        localMob.put(player.getUniqueId(), dealer);

        if (deleteItem != null && deleteItem.getType() == Material.BARRIER) {
            // Open confirmation inventory
            ConfirmMenu confirmInventory = new ConfirmMenu(
                    player,
                    dealerId,
                    text("admin.delete-confirmation"),
                    (uuid) -> {
                        // Confirm action
                        player.closeInventory();
                        UUID pid = player.getUniqueId();
                        clearAllEditModes(dealer);
                        // Remove editing references
                        nameEditMode.remove(pid);
                        amsgEditMode.remove(pid);
                        timerEditMode.remove(pid);
                        moveMode.remove(pid);
                        localMob.remove(pid);
                        adminInventories.remove(pid);

                        // Delete this AdminInventory
                        // Overridden delete() below calls cleanup() 
                        delete();

                        // Execute your "delete" command
                        Bukkit.dispatchCommand(player, "ncc delete " + Dealer.getInternalName(dealer));
                    },
                    (uuid) -> {

                        // Cancel action: re-open the AdminInventory
                        if (AdminMenu.adminInventories.containsKey(player.getUniqueId())) {
                            AdminMenu adminInventory = AdminMenu.adminInventories.get(player.getUniqueId());
                            player.openInventory(adminInventory.getInventory());
                            localMob.remove(player.getUniqueId());
                        } else {
                            AdminMenu adminInventory = new AdminMenu(dealerId, player, plugin);
                            player.openInventory(adminInventory.getInventory());
                            localMob.remove(player.getUniqueId());
                        }

                    },
                    plugin
            );

            player.openInventory(confirmInventory.getInventory());
        }
    }

    private void handleEditCurrency(Player player, InventoryClickEvent event) {
        UUID playerId = player.getUniqueId();
        AdminMenu adminInv = adminInventories.get(playerId);
        
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        if (adminInv.refuseCurrencyItemInVault(player)) {
            return;
        }

        // VANILLA mode: remind how to set currency when clicking with empty cursor
        ItemStack cursorItem = event.getCursor();
        if ((cursorItem == null || cursorItem.getType() == Material.AIR) && (messPref == Preferences.MessageSetting.STANDARD || messPref == Preferences.MessageSetting.VERBOSE)) {
            player.sendMessage(text("admin.prompt-currency-item"));
        }

        handleDrag(cursorItem, player, event);
    }


    /**
     * A Vault dealer plays for money, so its currency item can't be changed: the
     * button refuses it, and so must a shift-click from the admin's own inventory.
     */
    private boolean refuseCurrencyItemInVault(Player player) {
        // Re-read: another admin's menu may have switched this dealer since this one opened.
        currencyMode = loadCurrencyModeFromConfig();
        if (currencyMode != CurrencyMode.VAULT) {
            return false;
        }
        switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
            case STANDARD -> player.sendMessage(text("admin.currency-selection-disabled"));
            case VERBOSE -> player.sendMessage(text("admin.currency-selection-disabled-future"));
            case NONE -> { }
        }
        return true;
    }

    public void handleDrag(ItemStack item, Player player, InventoryClickEvent event){
        if (item == null || item.getType() == Material.AIR) {
            return;
        }
        // Always cancelled, refused or not: an uncancelled shift-click moves the
        // admin's stack into this menu, which clears it on close.
        event.setCancelled(true);
        if (!refuseCurrencyItemInVault(player)) {
            ItemStack selectedItem = item.clone();
            selectedItem.setAmount(1); // Store a single reference item
    
            // Extract material and custom name
            Material selectedMaterial = selectedItem.getType();
            String rawName = selectedMaterial.name();
                    
            // Convert underscore to spaces and apply Pascal Case
            String displayName = Arrays.stream(rawName.split("_"))
                    .map(word -> word.substring(0, 1).toUpperCase(java.util.Locale.ROOT) + word.substring(1).toLowerCase(java.util.Locale.ROOT))
                    .collect(Collectors.joining(" "));
                    
            if (selectedItem.getItemMeta() != null && selectedItem.getItemMeta().hasDisplayName()) {
                displayName = selectedItem.getItemMeta().getDisplayName();
            }
            
            // Save to config, once the tables are settled in the old currency
            String internalName = Dealer.getInternalName(dealer);
            String selectedName = displayName;
            changeCurrency(player, () -> {
                plugin.getConfig().set("dealers." + internalName + ".currency.material", selectedMaterial.name());
                plugin.getConfig().set("dealers." + internalName + ".currency.name", selectedName);
            }, () -> currencyItemChanged(player, selectedMaterial, selectedName));
        }
    }

    private void currencyItemChanged(Player player, Material selectedMaterial, String displayName) {
        // Update inventory display
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            updateCurrencyButtons();
            player.updateInventory(); // Ensure client sees the change immediately
        }, 1L);
    
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
        switch(messPref){
            case STANDARD:{
            player.sendMessage(text("admin.currency-updated"));
                break;}
            case VERBOSE:{
            player.sendMessage(text(
                "admin.currency-updated-detailed",
                "name",
                displayName,
                "material",
                selectedMaterial.name()
            ));
                break;}
            case NONE:{break;
            }
        } 
    }

    // ----- Event handlers -----

    @EventHandler
    public void onPlayerChat(AsyncPlayerChatEvent event) {
        Player chatter = event.getPlayer();
        UUID playerId = chatter.getUniqueId();

        // Only this menu's owner, and only while this instance is still the
        // live admin menu for them -- every open AdminMenu receives every
        // chat message on the server.
        if (!playerId.equals(ownerId) || adminInventories.get(playerId) != this) {
            return;
        }
        if (!hasActiveChatEdit(playerId)) {
            return;
        }

        // Cancelling has to happen here, synchronously, or the input would be
        // broadcast as chat. Everything else touches config, entities and
        // inventories, which are main-thread-only, so it runs on the next tick
        // -- after re-checking that the session is still the one that asked.
        event.setCancelled(true);
        String message = event.getMessage().trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (adminInventories.get(playerId) != this || !hasActiveChatEdit(playerId)) {
                return;
            }
            handleChatEdit(chatter, playerId, message);
        });
    }

    /** Whether this owner is currently being asked to type a value into chat. */
    private static boolean hasActiveChatEdit(UUID playerId) {
        return nameEditMode.get(playerId) != null
            || timerEditMode.get(playerId) != null
            || amsgEditMode.get(playerId) != null
            || chipEditMode.get(playerId) != null;
    }

    /** Applies one chat-entered admin value. Main thread only -- see {@link #onPlayerChat}. */
    private void handleChatEdit(Player player, UUID playerId, String message) {
        // Editing dealer name
        if (nameEditMode.get(playerId) != null) {
            String newName = message;
            if (newName.isEmpty()) {
                denyAction(player, text("admin.invalid-name"));
                return;
            }
            if (dealer != null) {
                Dealer.setName(dealer, newName);
                String internalName = Dealer.getInternalName(dealer);
                plugin.getConfig().set("dealers." + internalName + ".display-name", newName);
                plugin.saveConfig();

                // Name tag and jockey stack are ours to change only on a mob we
                // spawned. On a Citizens NPC the rename still applies to the
                // dealer's configured display name, while the NPC keeps the
                // name and skin its owner gave it.
                if (dealer instanceof Mob mobDealer && Dealer.getBackend(dealer) != Dealer.Backend.CITIZENS) {
                    mobDealer.setCustomNameVisible(true);

                    // Update all jockey names in the stack
                    JockeyManager jockeyManager = new JockeyManager(mobDealer);
                    for (JockeyNode jockey : jockeyManager.getJockeys()) {
                        if (jockey.getPosition() > 0) { // Skip dealer (position 0)
                            jockey.setCustomName(newName);
                        }
                    }
                }

                plugin.reloadDealer(dealer);
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                if(SoundHelper.getSoundSafely("entity.villager.work_cartographer",player)!=null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER,1.0f, 1.0f);
                switch(messPref){
                    case STANDARD:{
                    player.sendMessage(text("admin.dealer-name-updated"));
                        break;}
                    case VERBOSE:{
                    player.sendMessage(text("admin.dealer-name-updated-detailed", "name", newName));
                        break;}
                    case NONE:{break;
                    }
                } 
            } else {
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                switch(messPref){
                    case STANDARD:{
                player.sendMessage(text("admin.dealer-not-found"));
                        break;}
                    case VERBOSE:{
                player.sendMessage(text("admin.dealer-not-found-chat"));

                        break;}
                    case NONE:{break;
                    }
                } 
            }

                
            clearAllEditModes(dealer);
            plugin.deleteAssociatedInventories(dealer);
            cleanup();

        }
        // Editing dealer timer
        else if (timerEditMode.get(playerId) != null) {
            String newTimer = message;

            java.util.OptionalLong newTimerValue = NumericInput.parseNonNegativeLong(newTimer);
            if (newTimerValue.isEmpty() || newTimerValue.getAsLong() <= 0 || newTimerValue.getAsLong() > Integer.MAX_VALUE) {
                denyAction(player, text("admin.positive-number"));
                return;
            }
            if (dealer != null) {
                String internalName = Dealer.getInternalName(dealer);
                plugin.getConfig().set("dealers." + internalName + ".timer", (int) newTimerValue.getAsLong());
                plugin.saveConfig();
                plugin.reloadDealer(dealer);
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                if(SoundHelper.getSoundSafely("entity.villager.work_cartographer",player)!=null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER,1.0f, 1.0f);
                switch(messPref){
                    case STANDARD:{
                    player.sendMessage(text("admin.timer-updated"));
                        break;}
                    case VERBOSE:{
                    player.sendMessage(text("admin.timer-updated-detailed", "timer", newTimerValue.getAsLong()));
                        break;}
                    case NONE:{break;
                    }
                } 
            } else {
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                switch(messPref){
                    case STANDARD:{
                player.sendMessage(text("admin.dealer-not-found"));
                        break;}
                    case VERBOSE:{
                player.sendMessage(text("admin.dealer-not-found-chat"));
                        break;}
                    case NONE:{break;
                    }
                } 
            }

                
            clearAllEditModes(dealer);
            plugin.deleteAssociatedInventories(dealer);
            cleanup();
        }
        // Editing dealer animation message
        else if (amsgEditMode.get(playerId) != null) {
            String newAmsg = message;

            if (newAmsg.isEmpty()) {
                denyAction(player, text("admin.invalid-input"));
                return;
            }
            if (dealer != null) {
                String internalName = Dealer.getInternalName(dealer);
                plugin.getConfig().set("dealers." + internalName + ".animation-message", newAmsg);
                plugin.saveConfig();
                plugin.reloadDealer(dealer);
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                if(SoundHelper.getSoundSafely("entity.villager.work_cartographer",player)!=null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER,1.0f, 1.0f);
                switch(messPref){
                    case STANDARD:{
                    player.sendMessage(text("admin.animation-updated"));
                        break;}
                    case VERBOSE:{
                    player.sendMessage(text("admin.animation-updated-detailed", "message", newAmsg));
                        break;}
                    case NONE:{break;
                    }
                } 
            } else {
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                switch(messPref){
                    case STANDARD:{
                player.sendMessage(text("admin.dealer-not-found"));
                        break;}
                    case VERBOSE:{
                player.sendMessage(text("admin.dealer-not-found-chat"));

                        break;}
                    case NONE:{break;
                    }
                } 
            }

                
            clearAllEditModes(dealer);
            plugin.deleteAssociatedInventories(dealer);
            cleanup();
        }
        else if (chipEditMode.get(playerId) != null) {
            String newChipSize = message;

            java.util.OptionalLong newChipSizeValue = NumericInput.parseNonNegativeLong(newChipSize);
            if (newChipSizeValue.isEmpty() || newChipSizeValue.getAsLong() <= 0 || newChipSizeValue.getAsLong() > Integer.MAX_VALUE) {
                denyAction(player, text("admin.positive-number"));
                return;
            }
            if (dealer != null) {
                String internalName = Dealer.getInternalName(dealer);
                plugin.getConfig().set("dealers." + internalName + ".chip-sizes.size" + chipIndex,(int) newChipSizeValue.getAsLong());
                plugin.saveConfig();
                plugin.reloadDealer(dealer);
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                if(SoundHelper.getSoundSafely("entity.villager.work_cartographer",player)!=null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER,1.0f, 1.0f);
                switch(messPref){
                    case STANDARD:{
                    player.sendMessage(text("admin.chip-size-updated"));
                        break;}
                    case VERBOSE:{
                    player.sendMessage(text(
                        "admin.chip-size-updated-detailed",
                        "index",
                        chipIndex,
                        "size",
                        newChipSizeValue.getAsLong()
                    ));
                        break;}
                    case NONE:{break;
                    }
                } 
            } else {
                
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
                switch(messPref){
                    case STANDARD:{
                player.sendMessage(text("admin.dealer-not-found"));
                        break;}
                    case VERBOSE:{
                player.sendMessage(text("admin.dealer-not-found-chat"));
                        break;}
                    case NONE:{break;
                    }
                } 
            }

                
            clearAllEditModes(dealer);
            plugin.deleteAssociatedInventories(dealer);
            cleanup();
        }
    }
    
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
    
        // Every registered admin menu hears this event: only the menu of the
        // admin who is moving this very dealer may act, or another admin's (or
        // an older) menu teleported its own dealer to the clicked block.
        if (!isMoveForThisMenu(playerId, ownerId, moveMode.get(playerId), dealer, adminInventories.get(playerId) == this)) {
            return;
        }
        if (event.getAction() == org.bukkit.event.block.Action.PHYSICAL
            || event.getHand() == org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
            return;
        }
    
        if (event.getClickedBlock() != null) {
            Location newLocation = event.getClickedBlock().getLocation().add(0.5, 1, 0.5);
            UUID dealerId = dealer.getUniqueId();
    
            // Prevent duplicate move executions using atomic check
            if (movingDealers.putIfAbsent(dealerId, true) != null) {
            player.sendMessage(text("admin.already-moving"));
                return;
            }
    
            // Keep the chunk loaded for the move only. A plugin chunk ticket is
            // released when the move ends below and never outlives the plugin;
            // the force-load used here before was never undone.
            newLocation.getChunk().addPluginChunkTicket(plugin);
    
            // Start teleport attempt sequence
            attemptTeleport(player, newLocation, dealerId, 1);
    
            event.setCancelled(true);
        }
    }
    
    static boolean isMoveForThisMenu(UUID playerId, UUID menuOwner, Object movingDealer, Object menuDealer, boolean registeredMenu) {
        return playerId.equals(menuOwner) && registeredMenu && movingDealer != null && movingDealer == menuDealer;
    }

    private void attemptTeleport(Player player, Location newLocation, UUID dealerId, int attempt) {
        // Ensure dealer is still in moving state
        if (!movingDealers.containsKey(dealerId)) {
            return; // Already teleported or canceled
        }
    
        Chunk chunk = newLocation.getChunk();
        if (!chunk.isLoaded()) {
            chunk.load();
        }
    
        // Successful teleport
        if (chunk.isLoaded() && dealer instanceof Mob mobDealer && dealer.getUniqueId().equals(dealerId)) {
            DealerEventListener.allowAdminTeleport(dealer.getUniqueId()); // Allow this teleport

            // Find the bottom-most vehicle in the stack
            Mob bottomMob = mobDealer;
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
            for (Entity passenger : dealer.getPassengers()) {
                if (passenger instanceof ArmorStand) {
                    armorStand = (ArmorStand) passenger;
                    armorStandName = armorStand.getCustomName();
                    break;
                }
            }
            
            // Temporarily unmount everything
            for (Mob mob : stackMobs) {
                if (mob.getVehicle() != null) {
                    mob.getVehicle().removePassenger(mob);
                }
                for (Entity passenger : new ArrayList<>(mob.getPassengers())) {
                    mob.removePassenger(passenger);
                }
            }
            
            // Teleport the bottom mob first
            bottomMob.setAI(true);
            bottomMob.teleport(newLocation);
            bottomMob.setAI(false);
            
            // Remount everything in order from bottom to top
            for (int i = 0; i < stackMobs.size() - 1; i++) {
                Mob currentMob = stackMobs.get(i);
                Mob nextMob = stackMobs.get(i + 1);
                currentMob.addPassenger(nextMob);
            }
            
            // Respawn armor stand if it existed
            if (armorStand != null) {
                // Remove old armor stand
                armorStand.remove();
                
                // Spawn new armor stand at dealer location
                ArmorStand newArmorStand = (ArmorStand) dealer.getWorld().spawnEntity(newLocation, EntityType.ARMOR_STAND);
                newArmorStand.setVisible(false);
                newArmorStand.setGravity(false);
                newArmorStand.setSmall(true);
                newArmorStand.setMarker(true);
                newArmorStand.setCustomName(armorStandName);
                newArmorStand.setCustomNameVisible(true);
                
                // Add armor stand as passenger to dealer
                dealer.addPassenger(newArmorStand);
            }
            
            // Save the new location
            saveDealerLocation(newLocation);
            
            if (SoundHelper.getSoundSafely("item.chorus_fruit.teleport", player) != null) {
                player.playSound(player.getLocation(), Sound.ITEM_CHORUS_FRUIT_TELEPORT, SoundCategory.MASTER, 1.0f, 1.0f);
            }
    
            Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            switch (messPref) {
                case STANDARD:
                    player.sendMessage(text("admin.dealer-moved"));
                    break;
                case VERBOSE:
                    player.sendMessage(text(
                        "admin.dealer-moved-detailed",
                        "x",
                        newLocation.getX(),
                        "y",
                        newLocation.getY(),
                        "z",
                        newLocation.getZ()
                    ));
                    break;
                case NONE:
                    break;
            }
    
            // Mark move as complete
            chunk.removePluginChunkTicket(plugin);
            movingDealers.remove(dealerId);
            moveMode.remove(player.getUniqueId());
            plugin.deleteAssociatedInventories(dealer);
            clearAllEditModes(dealer);
            cleanup();
            return;
        }
    
        // Retry at increasing intervals
        if (attempt == 1) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> attemptTeleport(player, newLocation, dealerId, 10), 10L);
        } else if (attempt == 10) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> attemptTeleport(player, newLocation, dealerId, 30), 30L);
        } else {
            Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            switch (messPref) {
                case STANDARD:
                    player.sendMessage(text("admin.move-failed"));
                    break;
                case VERBOSE:
                    player.sendMessage(text("admin.move-failed-detailed"));
                    break;
                case NONE:
                    break;
            }
            chunk.removePluginChunkTicket(plugin);
            movingDealers.remove(dealerId); // Ensure cleanup only occurs once
        }
    }
    

    private void saveDealerLocation(Location newLocation) {
        File dealersFile = new File(plugin.getDataFolder(), "data/dealers.yaml");
        if (!dealersFile.getParentFile().exists()) {
            dealersFile.getParentFile().mkdirs();
        }

        FileConfiguration dealersConfig = StoreFile.loadForUpdate(dealersFile, plugin.getLogger());
        // An unreadable file is left alone rather than saved over with one entry.
        boolean dealersWritable = dealersConfig != null;
        if (!dealersWritable) {
            dealersConfig = new YamlConfiguration();
        }
        String path = "dealers." + Dealer.getInternalName(dealer);
        dealersConfig.set(path + ".world", dealer.getWorld().getName());
        dealersConfig.set(path + ".X", newLocation.getX());
        dealersConfig.set(path + ".Y", newLocation.getY());
        dealersConfig.set(path + ".Z", newLocation.getZ());

        try {
            if (dealersWritable) dealersConfig.save(dealersFile);
        } catch (IOException e) {
            plugin.getLogger().severe("Failed to save dealer location to " + dealersFile.getPath());
            e.printStackTrace();
        }
        plugin.saveConfig();
    }



    @EventHandler
    public void onBlockBreak(BlockBreakEvent event) {
        Player player = event.getPlayer();
        UUID pid = player.getUniqueId();
        if (moveMode.get(pid) != null) {
            event.setCancelled(true);
            
        Preferences.MessageSetting messPref=plugin.getPreferences(player.getUniqueId()).getMessageSetting();
            switch(messPref){
                case STANDARD:{
                    player.sendMessage(text("admin.cant-do-that"));
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("admin.cannot-break-moving"));
                    break;}
                case NONE:{break;
                }
            } 
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
        Player player = (Player) event.getPlayer();
        UUID playerId = player.getUniqueId();
        if(player.getOpenInventory().getTopInventory().getHolder() instanceof AdminMenu){
            return;
        }
        if(!(event.getInventory().getHolder() instanceof AdminMenu)){
            return;
        }
        // Check if the player has an active AdminInventory
        if (adminInventories.containsKey(playerId)&&adminInventories.get(playerId).getDealerId()==dealerId) {

            // Check if the player is currently editing something
            if (!isPlayerOccupied(playerId)) {
                // Remove the AdminInventory and clean up references
                AdminMenu inventory = adminInventories.remove(playerId);
                
                if (inventory != null) {
                    inventory.unregisterListener();
                    inventory.delete();
                }

                // Unregister this listener if no more AdminInventories exist
                if (adminInventories.isEmpty()) {
                    unregisterListener();
                }
            }
        }

    }
        , 5L);


    }

    private void unregisterListener() {
        InventoryCloseEvent.getHandlerList().unregister(this);
    }
    
    // --------------------------------------------------------------------------------
    // GC / Cleanup Logic
    // --------------------------------------------------------------------------------

    /**
     * Override delete() from DealerInventory to ensure we do a complete cleanup
     * of references for this AdminInventory.
     */
    @Override
    public void delete() {
        cleanup();
        super.delete(); 
        // super.delete() removes from DealerInventory.inventories & clears the Inventory
    }

    /**
     * Cleanup references to this AdminInventory and unregister event listeners.
     * Once called, there should be no lingering references preventing GC.
     */

    @Override
    public void cleanup() {
        // Unregister this specific instance's handlers even if it is no
        // longer (or never was) the one on record in adminInventories.
        HandlerList.unregisterAll(this);
        clearPlayerEditState(ownerId);
    }

    /**
     * Removes {@code playerId} from every AdminMenu-owned edit-mode/
     * occupation map, and unregisters + tears down their AdminMenu
     * instance if one is currently open. Safe to call even when the
     * player has no admin inventory open at all — e.g. they left the
     * settings menu to type a new value in chat and disconnected before
     * submitting it, which is the scenario that previously left them
     * permanently locked out (nothing but a successful chat submission or
     * an open-inventory close ever cleared these maps).
     */
    public static void clearPlayerEditState(UUID playerId) {
        moveMode.remove(playerId);
        nameEditMode.remove(playerId);
        timerEditMode.remove(playerId);
        standOn17Mode.remove(playerId);
        editMinesMode.remove(playerId);
        editRpsChainMode.remove(playerId);
        editCoinFlipChainMode.remove(playerId);
        amsgEditMode.remove(playerId);
        chipEditMode.remove(playerId);
        currencyEditMode.remove(playerId);
        decksEditMode.remove(playerId);
        dragonEditMode.remove(playerId);
        blackjackFieldEditMode.remove(playerId);
        blackjackFieldEditTarget.remove(playerId);
        localMob.remove(playerId);

        AdminMenu menu = adminInventories.remove(playerId);
        if (menu != null) {
            HandlerList.unregisterAll(menu);
        }
    }

    public static void clearAllEditModes(LivingEntity mob) {
        nameEditMode.values().removeIf(mob::equals);
        timerEditMode.values().removeIf(mob::equals);
        amsgEditMode.values().removeIf(mob::equals);
        chipEditMode.values().removeIf(mob::equals);
        currencyEditMode.values().removeIf(mob::equals);
        blackjackFieldEditMode.entrySet().removeIf(entry -> {
            boolean matches = entry.getValue().equals(mob);
            if (matches) {
                blackjackFieldEditTarget.remove(entry.getKey());
            }
            return matches;
        });
    
        // Unregister any active AdminMenu associated with this Mob
        adminInventories.entrySet().removeIf(entry -> {
            AdminMenu menu = entry.getValue();
            if (menu.dealer.equals(mob)) {
                HandlerList.unregisterAll(menu);
                return true;
            }
            return false;
        });
    }
    

    public static void deleteAssociatedAdminInventories(Player player) {
        if (adminInventories.get(player.getUniqueId()) != null){
            adminInventories.remove(player.getUniqueId());
        }
    }

    private static String formatEntityName(String entityName) {
        return Arrays.stream(entityName.toLowerCase(java.util.Locale.ROOT).replace("_", " ").split(" "))
                     .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                     .collect(Collectors.joining(" "));
    }

    private List<String> getMobSelectionLore(Mob mob) {
        List<String> lore = new ArrayList<>();
        lore.add(text("admin.mob-lore", "mob", formatEntityName(mob.getType().toString())));
        String sizeOrAge = getCurrentSizeOrAge(mob);
        if (!sizeOrAge.isEmpty()) {
            lore.add(sizeOrAge);
        }
        if (isComplicatedVariant(mob)) {
            lore.addAll(getComplexVariantDetails(mob));
        } else {
            String variant = getCurrentVariant(mob);
            if (!variant.isEmpty()) {
                lore.add(text("admin.variant-lore", "variant", variant));
            }
        }

        // Add vehicle and passenger counts using JockeyManager
        JockeyManager jockeyManager = new JockeyManager(mob);
        int vehicleCount = jockeyManager.getVehicleCount();
        int totalJockeys = jockeyManager.getJockeyCount();
        int passengerCount = totalJockeys - vehicleCount;
        
        if (vehicleCount > 0) {
            lore.add(text("admin.vehicles-lore", "count", vehicleCount));
        }
        if (passengerCount > 0) {
            lore.add(text("admin.passengers-lore", "count", passengerCount));
        }
        else if (passengerCount == 0 && vehicleCount == 0) {
            lore.add(text("admin.no-passengers-vehicles"));
        }

        return lore;
    }

    private String getCurrentVariant(Mob mob) {
    if (mob instanceof Cat cat) {
        return formatEntityName(VariantNames.id(cat.getCatType()));
    } else if (mob instanceof Fox fox) {
        return formatEntityName(VariantNames.id(fox.getFoxType()));
    } else if (mob instanceof Frog frog) {
        return formatEntityName(VariantNames.id(frog.getVariant()));
    } else if (mob instanceof Parrot parrot) {
        return formatEntityName(VariantNames.id(parrot.getVariant()));
    } else if (mob instanceof Rabbit rabbit) {
        return formatEntityName(VariantNames.id(rabbit.getRabbitType()));
    } else if (mob instanceof Axolotl axolotl) {
        return formatEntityName(VariantNames.id(axolotl.getVariant()));
    } else if (mob instanceof MushroomCow mooshroom) {
        return formatEntityName(VariantNames.id(mooshroom.getVariant()));
    } else if (mob instanceof Panda panda) {
        return formatEntityName(VariantNames.id(panda.getMainGene()));
    } else if (mob instanceof Villager villager) {
        return formatEntityName(VariantNames.id(villager.getVillagerType()));
    } else if (mob instanceof ZombieVillager zombieVillager) {
        return formatEntityName(VariantNames.id(zombieVillager.getVillagerType()));
    } else if (mob instanceof Sheep sheep) {
        return formatEntityName(VariantNames.id(sheep.getColor()));
    } else if (CopperGolemState.is(mob)) {
        return formatEntityName(VariantNames.id(CopperGolemState.get(mob)));
    }
    return "";
    }

    private List<String> getComplexVariantDetails(Mob mob) {
        List<String> details = new ArrayList<>();
        if (mob instanceof Llama llama) {
            details.add(text("admin.current-color-lore", "value", formatEntityName(llama.getColor().toString())));
            details.add(text("admin.current-decor-lore", "value", getLlamaCarpetName(llama)));
        } else if (mob instanceof Horse horse) {
            details.add(text("admin.current-color-lore", "value", formatEntityName(horse.getColor().toString())));
            details.add(text("admin.current-style-lore", "value", formatEntityName(horse.getStyle().toString())));
        } else if (mob instanceof TropicalFish fish) {
            details.add(text("admin.current-pattern-lore", "value", formatEntityName(fish.getPattern().toString())));
            details.add(text("admin.current-body-color-lore", "value", formatEntityName(fish.getBodyColor().toString())));
            details.add(text("admin.current-pattern-color-lore", "value", formatEntityName(fish.getPatternColor().toString())));
        }
        return details;
    }

    private String getLlamaCarpetName(Llama llama) {
        if (llama.getInventory().getDecor() != null) {
            return formatEntityName(llama.getInventory().getDecor().getType().toString().replace("_CARPET", ""));
        }
        return text("admin.none");
    }

    private boolean isComplicatedVariant(Mob mob) {
        return (mob instanceof Llama)
            || (mob instanceof Horse)
            || (mob instanceof TropicalFish);
    }

    private String getCurrentSizeOrAge(Mob mob) {
    if (mob instanceof Slime slime && !(mob instanceof MagmaCube)) {
        return text("admin.size-lore", "value", slime.getSize());
    } else if (mob instanceof MagmaCube magmaCube) {
        return text("admin.size-lore", "value", magmaCube.getSize());
    } else if (mob instanceof org.bukkit.entity.Ageable ageable&&!(mob instanceof Parrot) &&!(mob instanceof Frog) &&!(mob instanceof PiglinBrute) &&!(mob instanceof WanderingTrader)) {
        return text(
            "admin.age-lore",
            "value",
            ageable.isAdult() ? text("admin.adult") : text("admin.baby")
        );
    }
    return "";
    }

    private String localizedGameName(String gameName) {
        return switch (gameName) {
            case "Blackjack" -> text("game-options.blackjack");
            case "Roulette" -> text("game-options.roulette");
            case "Mines" -> text("game-options.mines");
            case "Baccarat" -> text("game-options.baccarat");
            case "Coin Flip" -> text("game-options.coin-flip");
            case "Rock Paper Scissors" -> text("game-options.rock-paper-scissors");
            case "Dragon Descent" -> text("game-options.dragon-descent");
            case "Slots" -> text("game-options.slots");
            case "Test Game" -> text("game-options.test-game");
            default -> gameName;
        };
    }

    private String text(String key, Object... placeholders) {
        return plugin.getLocalization().text(player, key, placeholders);
    }
}
