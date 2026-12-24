package org.nc.nccasino.games.Mines;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Collectors;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.ChipSlots;
import org.nc.nccasino.currency.CurrencyProvider;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.payout.PayoutMessages;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.GameTerminationPolicy;
import org.nc.nccasino.session.TerminationAction;
import org.nc.nccasino.session.SessionRegistry;
import org.nc.nccasino.session.TerminableSession;
import org.nc.nccasino.payout.WagerGate;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.ItemDeliveryOutcome;
import org.nc.nccasino.payout.OverflowBankService;
import org.nc.nccasino.payout.WagerFunding;
import org.nc.nccasino.payout.UnsettledPayouts;
import org.nc.nccasino.budget.Commitment;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.Exposure;
import org.nc.nccasino.budget.Money;

public class MinesTable extends DealerInventory implements TerminableSession {
    // Game state management
    public enum GameState {
        PLACING_WAGER,
        WAITING_TO_START,
        PLAYING,
        GAME_OVER
    }
    private final UUID playerId;
    private final Player player;
    private final Nccasino plugin;
    private final String internalName;
    private final CurrencyMode currencyMode;
    private final String currencyName;
    private final MinesInventory minesInventory;
    private final Map<Integer, Double> chipValues;
    private double selectedWager;
    private final Deque<Double> betStack = new ArrayDeque<>();
    public Boolean closeFlag = false;
    public GameState gameState;
    private int gridSize = 5;
    private int totalTiles = gridSize * gridSize;
    private int minesCount = 3; // default number of mines is 3
    private boolean[][] mineGrid;      // [5][5]
    private boolean[][] revealedGrid;  // [5][5]
    private int safePicks;
    /**
     * The single dealer-budget promise covering this board, reserved when
     * the mine layout is generated and grown before each safe-tile reveal.
     * Null between rounds and after settlement.
     */
    private Commitment budgetCommitment;
    private final String budgetSessionId = java.util.UUID.randomUUID().toString();
    private long budgetRoundCounter = 0;
    private boolean gameOver;
    private boolean wagerPlaced = false;
    private boolean minesSelected = true; // Default to true since default minesCount is set
    private double wager;
    private double previousWager = 0.0; // New field to store previous wager
    private boolean[][] fireGrid; // [6][9] To track which tiles are on fire
    private final List<Integer> scheduledTasks = new ArrayList<>();
    private boolean rebetEnabled = false;
    // Set the instant cashOut() commits to paying out (alongside gameOver/
    // gameState flipping to GAME_OVER), cleared once that deferred deposit
    // actually completes. Lets onSessionTerminated tell "already paid or
    // lost" apart from "paying out is in flight, ~10 ticks away" on a
    // plugin/server shutdown, where that deferred task would otherwise be
    // cancelled by Bukkit before it ever runs.
    private boolean cashOutDepositPending = false;
    private int cashOutTaskId = -1;
    // Adjusted fields for grid mapping
    private final int[] gridSlots = {
        2, 3, 4, 5, 6,
        11, 12, 13, 14, 15,
        20, 21, 22, 23, 24,
        29, 30, 31, 32, 33,
        38, 39, 40, 41, 42
    };
    private final List<Integer> gridSlotList = Arrays.stream(gridSlots).boxed().collect(Collectors.toList());

    private int instrumentIndex = 0;
    private int modeIndex = 0;

    private final Sound[] instruments = {
        Sound.BLOCK_NOTE_BLOCK_BANJO, 
        Sound.BLOCK_NOTE_BLOCK_BASEDRUM , 
         Sound.BLOCK_NOTE_BLOCK_BASS, 
         Sound.BLOCK_NOTE_BLOCK_BELL ,
         Sound.BLOCK_NOTE_BLOCK_BIT ,
         Sound.BLOCK_NOTE_BLOCK_CHIME,
         Sound.BLOCK_NOTE_BLOCK_COW_BELL,
         Sound.BLOCK_NOTE_BLOCK_DIDGERIDOO ,
         Sound.BLOCK_NOTE_BLOCK_FLUTE ,
         Sound.BLOCK_NOTE_BLOCK_GUITAR ,
         Sound.BLOCK_NOTE_BLOCK_HARP ,
         Sound.BLOCK_NOTE_BLOCK_HAT,
         Sound.BLOCK_NOTE_BLOCK_IRON_XYLOPHONE,
         Sound.BLOCK_NOTE_BLOCK_PLING, 
         Sound.BLOCK_NOTE_BLOCK_SNARE, 
         Sound.BLOCK_NOTE_BLOCK_XYLOPHONE
    };

  private final String[] instrumentstrings = {
    "block.note_block.banjo",
    "block.note_block.basedrum",
    "block.note_block.bass",
    "block.note_block.bell",
    "block.note_block.bit",
    "block.note_block.chime",
    "block.note_block.cow_bell",
    "block.note_block.didgeridoo",
    "block.note_block.flute",
    "block.note_block.guitar",
    "block.note_block.harp",
    "block.note_block.hat",
    "block.note_block.iron_xylophone",
    "block.note_block.pling",
    "block.note_block.snare",
    "block.note_block.xylophone"};

    private final String[] modeNames = {"All", "Jazz", "Chords"};

    /** "block.note_block.iron_xylophone" -> "Iron Xylophone" (Sound.toString() is a raw id, and junk on Paper). */
    private String instrumentName(int index) {
        String id = instrumentstrings[index];
        StringBuilder name = new StringBuilder();
        for (String word : id.substring(id.lastIndexOf('.') + 1).split("_")) {
            if (name.length() > 0) {
                name.append(' ');
            }
            name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return name.toString();
    }

    private final Map<Integer, float[]> tileNotes = new HashMap<>();



    // Field to keep track of selected mine count slot
    private int selectedMineSlot = -1;
    public MinesTable(UUID dealerId, Player player,  Nccasino plugin, String internalName, MinesInventory minesInventory) {
        super(player.getUniqueId(), 54, plugin.getLocalization().text(player, "mines.title"));
        this.playerId = player.getUniqueId();
        this.player = player;
        this.plugin = plugin;
        this.internalName = internalName;
        this.currencyMode = plugin.getCurrencyMode(internalName);
        this.currencyName = plugin.getCurrencyName(internalName);
        this.minesInventory = minesInventory;
        this.chipValues = new LinkedHashMap<>();
        // Initialize game state
        this.gameState = GameState.PLACING_WAGER;
        this.safePicks = 0;
        this.gameOver = false;
        int defMines;
        this.dealerId = dealerId;
        SessionRegistry.register(playerId, this);

        loadChipValuesFromConfig();
        if (!plugin.getConfig().contains("dealers." + internalName + ".default-mines")) {
            // If the key doesn't exist, set it to 100
            plugin.getConfig().set("dealers." + internalName + ".default-mines", 3);
            defMines=3;
        } else {
            // Retrieve the current value
            String value = plugin.getConfig().getString("dealers." + internalName + ".default-mines", "3").trim();
            
            try {
                defMines = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                defMines = 3; // Default
                plugin.getConfig().set("dealers." + internalName + ".default-mines", 3);
                plugin.saveConfig();
            }
        
            // Check if the value is greater than 100 or less than 0
            // Clamp the value used here too, not only the config: 25 or more mines on
            // 25 tiles made placeMines loop forever and froze the server.
            if (defMines > 24 ) {
                plugin.getConfig().set("dealers." + internalName + ".default-mines", 24);
                defMines = 24;
            }
            else if(defMines < 1){
                plugin.getConfig().set("dealers." + internalName + ".default-mines", 1);
                defMines = 1;
            }
        }
        
        minesCount = defMines;
        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.welcome"));
                break;     
            }
                case NONE:{
                break;
            }
        } 
        setMode(0);
        instrumentIndex=15;
        registerListener();
    }

    private void registerListener() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void loadChipValuesFromConfig() {
        List<Double> configuredValues = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            configuredValues.add(plugin.getChipValue(internalName, i));
        }
        chipValues.putAll(ChipSlots.assign(configuredValues));
    }

    void initializeTable() {
        inventory.clear();

        if (gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START) {
            initializeWagerPlacement();
        } else if (gameState == GameState.PLAYING) {
            initializeGameGrid();
        }
    }

    private void initializeWagerPlacement() {
        inventory.clear();
    
        // Set the rainbow sides (red, orange, yellow, lime, blue)
        setRainbowBorders();
    
        // Add wager options (chips)
        addWagerOptions();
    
        // Add mine count selection options
        addMineSelectionOptions();
    
        // Fill remaining slots with placeholders
        for (int i = 0; i < inventory.getSize(); i++) {
            if (inventory.getItem(i) == null) {
                ItemStack item = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName("§r"); // Resets to vanilla name (no display)
                    meta.setLore(null); // Ensure no lore
                    item.setItemMeta(meta);
                }
                inventory.setItem(i, item);
            }
        }
        updateRebetToggle();

        // Add "Start Game" lever if mines are selected (which they are by default)
        if (minesSelected) {
            updateStartGameLever(true);
        } else {
            updateStartGameLever(false);
        }
    
        inventory.setItem(36, createCustomItem(Material.SPRUCE_DOOR, text("mines.refund-exit"), 1));
        // Add undo buttons
        inventory.setItem(45, createCustomItem(Material.BARRIER, text("mines.undo-all"), 1));
        inventory.setItem(46, createCustomItem(Material.WIND_CHARGE, text("mines.undo-last"), 1));
        inventory.setItem(52, createCustomItem(Material.SNIFFER_EGG, text("mines.all-in-label"), 1));
    }
    
   // Method to toggle rebet on/off
   private void updateRebetToggle() {
    Material material = rebetEnabled ? Material.GREEN_WOOL : Material.RED_WOOL;
    String name = text(rebetEnabled ? "mines.rebet-on" : "mines.rebet-off");
    inventory.setItem(43, createCustomItem(material, name, 1));  // Slot 48
}

    // Method to set rainbow border colors
    private void setRainbowBorders() {
        // Red Glass Pane for slots 0-1, 7-8
        setGlassPane(Material.RED_STAINED_GLASS_PANE, new int[]{0, 1, 7, 8});
    
        // Orange Glass Pane for slots 9-10, 16-17
        setGlassPane(Material.ORANGE_STAINED_GLASS_PANE, new int[]{9, 10, 16, 17});
    
        // Yellow Glass Pane for slots 18-19, 25-26
        setGlassPane(Material.YELLOW_STAINED_GLASS_PANE, new int[]{18, 19, 25, 26});
    
        // Lime Glass Pane for slots 27-28, 34-35
        setGlassPane(Material.LIME_STAINED_GLASS_PANE, new int[]{27, 28, 34, 35});
    
        // Blue Glass Pane for slots 36-37, 43-44
        setGlassPane(Material.LIGHT_BLUE_STAINED_GLASS_PANE, new int[]{36, 37, 43, 44});
    }
    
    // Utility method to place stained glass panes in specific slots
    private void setGlassPane(Material material, int[] slots) {
        for (int slot : slots) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName("§r"); // Resets to vanilla name (no display)
                meta.setLore(null); // Ensure no lore
                item.setItemMeta(meta);
            }
            inventory.setItem(slot, item);
        }
    }

    private void addWagerOptions() {
        // Add sorted currency chips (slots 47-51)
        for (Map.Entry<Integer, Double> entry : chipValues.entrySet()) {
            double value = entry.getValue();
            inventory.setItem(
                entry.getKey(),
                createCustomItem(
                    plugin.getCurrency(internalName),
                    plugin.getChipDisplayName(currencyMode, currencyName, value),
                    (int) value
                )
            );
        }

        // Add a single betting option in slot 53.
        inventory.setItem(53, createCustomItem(Material.PAPER, text("betting.place-bet"), 1));
        double currentBet=0;
        for(double t:betStack){
            currentBet+=t;
        }
        // If there is a current bet, update the lore
        if (currentBet > 0) {
            updateBetLore(53, currentBet);
        }
    }

    private void addMineSelectionOptions() {
        // Middle 5 columns (columns 2-6), top 5 rows (rows 0-4)
        int[] slots = {
            2, 3, 4, 5, 6,
            11, 12, 13, 14, 15,
            20, 21, 22, 23, 24,
            29, 30, 31, 32, 33,
            38, 39, 40, 41, 42
        };

        int mineCountOption = 1;
        for (int slot : slots) {
            if (slot == 22) {
                // Place instruction item in slot 22
                ItemStack instructions = createCustomItem(Material.BOOK, text("mines.select-mines"), 1);
                inventory.setItem(slot, instructions);
                continue;
            }
            if (mineCountOption <= 24) {
                if (mineCountOption == minesCount) {
                    // Selected mine count, show stack of red glass panes
                    ItemStack selectedMineOption = createEnchantedItem(
                        Material.TNT,
                        text("mines.mine-option", "count", mineCountOption),
                        mineCountOption
                    );
                    inventory.setItem(slot, selectedMineOption);
                    selectedMineSlot = slot;
                } else {
                    ItemStack mineOption = createCustomItem(
                        Material.TNT,
                        text("mines.mine-option", "count", mineCountOption),
                        mineCountOption
                    );
                    inventory.setItem(slot, mineOption);
                }
                mineCountOption++;
            }
        }
    }

    private void initializeGameGrid() {
        inventory.clear();
        setRainbowBorders();
        setGlassPane(Material.PURPLE_STAINED_GLASS_PANE, new int[]{45,46,47,48,50,51,52,53});
        for (int i = 0; i < gridSlots.length; i++) {
            int slot = gridSlots[i];
            ItemStack tile = createCustomItem(Material.BLACK_STAINED_GLASS_PANE, text("mines.hidden"), 1);
            inventory.setItem(slot, tile);
        }

        // Add cash out button with potential winnings in lore
        ItemStack cashOutButton = createCustomItem(plugin.getCurrency(internalName), text("mines.cash-out"), 1);
        updateCashOutLore(cashOutButton);
        inventory.setItem(49, cashOutButton);
    }

    private void updateCashOutLore(ItemStack cashOutButton) {
        double totalBet = 0;
        for (double t : betStack) {
         totalBet += t;
        }
        // Mirrors the safePicks==0 guard in closeCashOut/final-pick/disconnect
        // payout paths -- no risk taken yet means no house edge applied.
        double potentialWinnings = safePicks == 0 ? totalBet : totalBet * calculatePayoutMultiplier(safePicks);
        potentialWinnings = Math.round(potentialWinnings * 100.0) / 100.0;

        ItemMeta meta = cashOutButton.getItemMeta();
        if (meta != null) {
            meta.setLore(Collections.singletonList(text("mines.potential-winnings", "amount", potentialWinnings)));
            cashOutButton.setItemMeta(meta);
        }
    }

    @SuppressWarnings("null")
    @Override
    public void handleClick(int slot, Player player, InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MinesTable)) return;

        if (!event.getWhoClicked().getUniqueId().equals(playerId)) return;

        // A closed or terminated table is settled: a stake taken now would never be refunded.
        if (isRetired()) return;

        ItemStack clickedItem = event.getCurrentItem();
        if (clickedItem == null) return;

        if (slot == 0) { // Instrument Button
            instrumentIndex = (instrumentIndex + 1) % instruments.length;
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                case STANDARD:{
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("mines.instrument-set", "instrument", instrumentName(instrumentIndex)));
                    break;     
                }
                    case NONE:{
                    break;
                }
            } 
             if (SoundHelper.getSoundSafely("ui.button.click", player) != null)player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }
        
        if (slot == 1) { // Mode Button
            modeIndex = (modeIndex + 1) % modeNames.length;
            setMode(modeIndex);
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                case STANDARD:{
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("mines.mode-set", "mode", localizedModeName(modeIndex)));
                                        break;     
                }
                    case NONE:{
                    break;
                }
            } 
            
             if (SoundHelper.getSoundSafely("ui.button.click", player) != null)player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }
        Boolean wow=false;
             if (tileNotes.containsKey(slot)) {
            if(slot==36||(slot>=43&&slot<=48)||(slot>=50&&slot<=53)){
                if (gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START) {
                wow=true;
                }
            }
            if(!wow){
            Sound instrument = instruments[instrumentIndex];
            float[] pitches = tileNotes.get(slot);
        
            for (float pitch : pitches) {
                 if(SoundHelper.getSoundSafely(instrumentstrings[instrumentIndex],player)!=null)player.playSound(player.getLocation(), instrument, SoundCategory.MASTER, 1.0f, pitch);
            }}
           
        }
        
        if (gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START) {
            handleWagerPlacement(clickedItem, slot, event);
        } else if (gameState == GameState.PLAYING) {
            // Cash Out button (slot 49) – handle explicitly so it works with VAULT (no physical currency item)
            if (slot == 49) {
                cashOut();
                return;
            }
            // Adjusted to handle grid slots
            int index = gridSlotList.indexOf(slot);
            if (index != -1) {
                int x = index % gridSize;
                int y = index / gridSize;
                handleTileSelection(x, y);
            } else if (clickedItem != null) {
                CurrencyProvider provider = getCurrencyProvider();
                boolean isCurrencyItem = false;
                if (provider != null) {
                    isCurrencyItem = provider.isCurrencyItem(clickedItem, internalName);
                } else {
                    Material currencyMat = plugin.getCurrency(internalName);
                    isCurrencyItem = (currencyMat != null && clickedItem.getType() == currencyMat);
                }
                if (isCurrencyItem) {
                    cashOut();
                }
            }
        }

           // Handle Exit Button (Slot 36)
    if (slot == 36 && clickedItem != null && clickedItem.getType() == Material.SPRUCE_DOOR) {
        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.exiting"));
                break;
            }
                case NONE:{
                break;
            }
        } 
        
         if (SoundHelper.getSoundSafely("block.wooden_door.close", player) != null)player.playSound(player.getLocation(), Sound.BLOCK_WOODEN_DOOR_CLOSE, SoundCategory.MASTER,1.0f, 1.0f);
        endGame(); // End the game and clean up resources
        player.closeInventory(); // Close the inventory
        return;
    }
        // Handle rebet toggle
        if (slot == 43 && clickedItem != null && (clickedItem.getType() == Material.RED_WOOL || clickedItem.getType() == Material.GREEN_WOOL)) {
            rebetEnabled = !rebetEnabled;
            if (SoundHelper.getSoundSafely("ui.button.click", player) != null)
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 1.0f, 1.0f);
           

            updateRebetToggle();
        }
        // Only while betting: the win animation paints the currency item here, and with
        // sniffer eggs as currency that looked like the All In button.
        if (slot == 52 && (gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START)
            && clickedItem != null && clickedItem.getType() == Material.SNIFFER_EGG) {
            // sum up how many currency items the player has
            int count = 0;
            CurrencyProvider provider = getCurrencyProvider();
            if (provider != null) {
                count = provider.getBalance(player, internalName);
            } else {
                Material currencyMat = plugin.getCurrency(internalName);
                if (currencyMat != null) {
                    count = Arrays.stream(player.getInventory().getContents())
                                  .filter(Objects::nonNull)
                                  .filter(it -> org.nc.nccasino.currency.CurrencyItemRules.isPlainCurrency(it, currencyMat))
                                  .mapToInt(ItemStack::getAmount).sum();
                }
            }
            // The total stake stops at the int limit: All In takes only what still fits.
            boolean stakeFull = count > 0 && stakeRoom() <= 0;
            count = Math.min(count, stakeRoom());
            if (count <= 0) {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.invalid-action"));
                        break;}
                    case VERBOSE:{
                        player.sendMessage(
                            stakeFull
                                ? text("mines.invalid-action")
                                : currencyMode == org.nc.nccasino.currency.CurrencyMode.VAULT
                                ? text("mines.no-funds")
                                : text(
                                    "mines.no-currency",
                                    "currency",
                                    plugin.getCurrencyName(internalName).toLowerCase(java.util.Locale.ROOT) + (Math.abs(count) == 1 ? "" : "s")
                                )
                        );
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                 if(SoundHelper.getSoundSafely("entity.villager.no",player)!=null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f);
                return;
            }
            // place that entire count as a single bet in the betStack
            boolean removed = removeWagerFromInventory(player, count);
			if (!removed) {
				return;
			}
            betStack.push((double) count);
            double totalBet = betStack.stream().mapToDouble(d -> d).sum();
            updateBetLore(53, totalBet);
            wager = count;
            wagerPlaced = true;
            updateStartGameLever(true);
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                case STANDARD:{
                    player.sendMessage(text("mines.all-in"));
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("mines.all-in-with", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, count)));
                    break;
                }
                    case NONE:{
                    break;
                }
            } 
             if (SoundHelper.getSoundSafely("entity.lightning_bolt.thunder", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.MASTER,1.0f, 1.0f);
            return;
        }
    }

    private void handleWagerPlacement(ItemStack clickedItem, int slot, InventoryClickEvent event) {
        if (clickedItem == null || !clickedItem.hasItemMeta()) return;

        if (ChipSlots.isChipSlot(slot)) {
            // Handle currency chips (slots 47-51)
             if (SoundHelper.getSoundSafely("item.flintandsteel.use", player) != null)player.playSound(player.getLocation(), Sound.ITEM_FLINTANDSTEEL_USE, SoundCategory.MASTER,1.0f, 1.0f);  
            selectedWager = chipValues.getOrDefault(slot, 0.0);
            if (selectedWager <= 0) return;
    
            // Update the display of all chips
            for (Map.Entry<Integer, Double> entry : chipValues.entrySet()) {
                int chipSlot = entry.getKey();
                double chipValue = entry.getValue();
                String chipName = plugin.getChipDisplayName(currencyMode, currencyName, chipValue);
                inventory.setItem(
                    chipSlot,
                    chipSlot == slot
                        ? createEnchantedItem(plugin.getCurrency(internalName), chipName, (int) chipValue)
                        : createCustomItem(plugin.getCurrency(internalName), chipName, (int) chipValue)
                );
            }
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                case STANDARD:{
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("mines.wager-selected", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, selectedWager)));
                    break;     
                }
                    case NONE:{
                    break;
                }
            } 
        }
        if (slot == 53 && clickedItem.getType() == Material.PAPER) {
            // Check if the player is holding the currency item
            ItemStack heldItem = player.getItemOnCursor();
            double wagerAmount = 0;
            boolean usedHeldItem = false;

            if (isCursorCurrency(heldItem)) {
                wagerAmount = heldItem.getAmount();
                usedHeldItem = true;
            } else {
                wagerAmount = selectedWager;
            }
        
            // Ensure the player has selected a valid wager
            if (wagerAmount > 0) {
                // The total stake stops at the int limit: a bet that would pass it is refused whole.
                if (wagerAmount > stakeRoom()) {
                    if (plugin.getPreferences(player.getUniqueId()).getMessageSetting() != org.nc.nccasino.helpers.Preferences.MessageSetting.NONE) {
                        player.sendMessage(text("mines.invalid-action"));
                    }
                    if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
                    return;
                }
                int units = org.nc.nccasino.currency.MoneyHelper.toWagerUnits(wagerAmount);
                boolean canBet = usedHeldItem || (units > 0 && hasEnoughCurrency(player, units));
        
                if (canBet) {
                    // If the player was holding the item, remove it from the cursor
                    if (usedHeldItem) {
                        // A cursor-dragged stack IS the debit: clearing it is irreversible,
                        // so the gate runs here, inside the cursor branch only. Inventory
                        // wagers are gated by their own INVENTORY debit instead -- running
                        // both would trigger two automatic claim attempts per wager.
                        if (!WagerGate.allowsWager(plugin, player, WagerFunding.CURSOR)) {
                            return;
                        }
                        player.setItemOnCursor(null);
                        StakeLedger.taken(plugin, player, internalName, wagerAmount);
                    } else {
                        boolean removed = units > 0 && removeWagerFromInventory(player, units);
						if (!removed) {
							return;
						}
                    }
        
                    double newBetAmount = wagerAmount;
                    betStack.push(newBetAmount);
        
                    double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
                    updateBetLore(53, totalBet);
        
                    if (SoundHelper.getSoundSafely("item.armor.equip_chain", player) != null)
                        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_CHAIN, SoundCategory.MASTER, 1.0f, 1.0f);
        
                    switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                        case STANDARD:
                            break;
                        case VERBOSE:
                            player.sendMessage(text("mines.bet-placed", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, newBetAmount)));
                            break;
                        case NONE:
                            break;
                    }
        
                    wager = newBetAmount;
                    wagerPlaced = true;
                    updateStartGameLever(true);
                } else {
                    switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                        case STANDARD:
                            player.sendMessage(text("mines.invalid-action"));
                            break;
                        case VERBOSE:
                            player.sendMessage(
                                currencyMode == org.nc.nccasino.currency.CurrencyMode.VAULT
                                    ? text("mines.insufficient-funds")
                                    : text(
                                        "mines.insufficient-currency",
                                        "currency",
                                        plugin.getCurrencyName(internalName).toLowerCase(java.util.Locale.ROOT) + "s"
                                    )
                            );
                            break;
                        case NONE:
                            break;
                    }
                    if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
                }
            } else {
                switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                    case STANDARD:
                        player.sendMessage(text("mines.invalid-action"));
                        break;
                    case VERBOSE:
                        player.sendMessage(text("betting.select-wager"));
                        break;
                    case NONE:
                        break;
                }
                if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                    player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            }
            return;
        }
        
        if (clickedItem.getType() == Material.TNT) {
            // Handle mine selection
            int selectedMines = clickedItem.getAmount();
                    if (selectedMines >= 1 && selectedMines <= (totalTiles - 1)) {
                        // Update the previous selected mine count slot back to default
                        if (selectedMineSlot != -1 && selectedMineSlot != slot) {
                            // Reset previous selection
                            int prevMineCountOption = minesCount; // Previous selected mines count
                            ItemStack prevMineOption = createCustomItem(
                                Material.TNT,
                                text("mines.mine-option", "count", prevMineCountOption),
                                prevMineCountOption
                            );
                            inventory.setItem(selectedMineSlot, prevMineOption);
                        }

                        // Update the new selected slot
                        minesCount = selectedMines;
                        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                            case STANDARD:{
                                break;}
                            case VERBOSE:{
                                player.sendMessage(text("mines.mine-count", "count", minesCount));
                                break;     
                            }
                                case NONE:{
                                break;
                            }
                        } 
                        minesSelected = true;

                        // Update the selected mine slot
                        selectedMineSlot = slot;
                         if (SoundHelper.getSoundSafely("block.lantern.break", player) != null)player.playSound(player.getLocation(), Sound.BLOCK_LANTERN_BREAK, SoundCategory.MASTER,1.0f, 1.0f);
                        // Change the selected slot to stack of red glass panes
                        ItemStack selectedMineOption = createEnchantedItem(
                            Material.TNT,
                            text("mines.mine-option", "count", minesCount),
                            minesCount
                        );

                        inventory.setItem(slot, selectedMineOption);

                        // Update "Start Game" lever visibility
                        updateStartGameLever(true);
                    } else {
                        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                            case STANDARD:{
                                player.sendMessage(text("mines.invalid-action"));
                                break;}
                            case VERBOSE:{
                                player.sendMessage(text("mines.invalid-mine-count"));
                                break;     
                            }
                                case NONE:{
                                break;
                            }
                        } 
                         if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f); 
                    }
            return;
        }

        if (slot == 44 && clickedItem.getType() == Material.LEVER) {
            // Start the gamet
            if (minesSelected) {
                if (wager > 0) {
                     if (!ensureBudgetCoversNextPick(0)) {
                        return;
                     }
                     if (SoundHelper.getSoundSafely("block.enchantment_table.use", player) != null)player.playSound(player.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.MASTER,1.0f, 1.0f);
                    startGame();
                } else {
                    switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                        case STANDARD:{
                            player.sendMessage(text("mines.invalid-action"));
                            break;}
                        case VERBOSE:{
                            player.sendMessage(text("mines.place-wager-first"));
                            break;     
                        }
                            case NONE:{
                            break;
                        }
                    } 
                     if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f); 
                }
            } else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.invalid-action"));
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.select-mines-first"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                 if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f); 
            }
            return;
        }

        // Undo all bets
        if (slot == 45) {
            if(!betStack.isEmpty()){
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.all-bets-undone"));
                         break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
            refundAllBets(player);
            betStack.clear();
             if (SoundHelper.getSoundSafely("entity.villager.work_cartographer", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER,1.0f, 1.0f);
            updateBetLore(53, 0);  // Reset the lore on the bet option after clearing bets
            wager = 0;
            wagerPlaced = false;
            return;}
            else{
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.invalid-action"));

                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.no-bets-to-undo"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                 if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f); 
            }
        }

        // Undo last bet
        if (slot == 46) {
            if (!betStack.isEmpty()) {
                double indBet=betStack.pop();
                refundBet(player, (int) indBet);
                double totalBet=0;
                for(double t:betStack){
                    totalBet+=t;
                }
                if (totalBet < 0) totalBet = 0;
                updateBetLore(53, totalBet);
                wager = totalBet; // Start must not play a round on a stake that was just refunded
                wagerPlaced = totalBet > 0;
                 if (SoundHelper.getSoundSafely("ui.toast.in", player) != null)player.playSound(player.getLocation(), Sound.UI_TOAST_IN, 3f, 1.0f);
                 if (SoundHelper.getSoundSafely("ui.toast.out", player) != null)player.playSound(player.getLocation(), Sound.UI_TOAST_OUT, 3f, 1.0f);
                 switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.last-bet-undone"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
 
            } else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.invalid-action"));

                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.no-bets-to-undo"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                 if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER,1.0f, 1.0f); 
            }
            return;
        }
    }

    private void startGame() {
        this.mineGrid = new boolean[gridSize][gridSize];       // [5][5]
        this.revealedGrid = new boolean[gridSize][gridSize];   // [5][5]
        this.safePicks = 0;
        this.gameState = GameState.PLAYING;
        this.gameOver = false;
        this.fireGrid = new boolean[6][9];  // [6 rows][9 columns] for the full inventory grid

        // Place mines randomly
        placeMines();

        // Initialize the game grid in the inventory
        initializeTable(); // This will call initializeGameGrid

        double totalBet = 0;
        for (double t : betStack) {
         totalBet += t;
        }
        // Set previous wager
        previousWager = totalBet;
    }

    /**
     * Checks and, if covered, atomically opens or grows this board's single
     * dealer-budget reservation to the cash-out that would exist after one
     * more safe pick. Denies before the tile reveal, before any currency or
     * random result is involved for this pick.
     */
    private boolean ensureBudgetCoversNextPick(int picksSoFar) {
        DealerBudgetService budget = plugin.getDealerBudgetService();
        if (budget == null) {
            return true;
        }
        // Summed exactly as the cash-out sums it (a plain loop, not the
        // compensated stream sum), so the reservation is priced on the very
        // double the payout multiplies.
        double totalBet = 0;
        for (double t : betStack) {
            totalBet += t;
        }
        Exposure updatedExposure = MinesLiability.exposureAfterNextSafePick(
            totalBet, totalTiles, minesCount, picksSoFar);
        updatedExposure = Exposure.of(
            updatedExposure.stake(),
            MoneyHelper.reservationCeilingForMode(updatedExposure.maxGrossPayout(), currencyMode));

        Commitment result;
        if (budgetCommitment == null) {
            budgetRoundCounter++;
            Material material = plugin.getCurrency(internalName);
            org.nc.nccasino.payout.BankedCurrency currency = new org.nc.nccasino.payout.BankedCurrency(
                currencyMode, material == null ? null : material.name(), currencyName);
            result = budget.reserve(
                internalName, playerId, "Mines",
                budgetSessionId + "-round-" + budgetRoundCounter, currency, updatedExposure);
        } else {
            result = budget.increase(internalName, budgetCommitment, updatedExposure, Money.ZERO);
        }

        if (!result.isAccepted()) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD, VERBOSE -> player.sendMessage(text("mines.dealer-cannot-cover"));
                case NONE -> {
                }
            }
            if (SoundHelper.getSoundSafely("entity.villager.no", player) != null) {
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            }
            return false;
        }
        budgetCommitment = result;
        return true;
    }

    /** Pays the round's result and releases the board's reservation, exactly once. */
    private void settleBudget(java.math.BigDecimal payout) {
        DealerBudgetService budget = plugin.getDealerBudgetService();
        if (budget == null || budgetCommitment == null) {
            budgetCommitment = null;
            return;
        }
        // A result that could not be saved is kept and retried by the budget
        // service. This bet is over either way: holding on to it would make
        // every later bet here an increase of a closed reservation, refused.
        budget.settle(internalName, budgetCommitment, payout);
        budgetCommitment = null;
    }

    /** At least one tile stays safe, so placing mines always ends. */
    static int placeableMines(int mines, int tiles) {
        return Math.max(0, Math.min(mines, tiles - 1));
    }

    private void placeMines() {
        Random random = new Random();
        int minesPlaced = 0;
        int placeable = placeableMines(minesCount, gridSize * gridSize);
        while (minesPlaced < placeable) {
            int x = random.nextInt(gridSize);
            int y = random.nextInt(gridSize);
            if (!mineGrid[x][y]) {
                mineGrid[x][y] = true;
                minesPlaced++;
            }
        }
    }

   private void handleTileSelection(int x, int y) {
    if (gameOver) {
        //player.sendMessage("§c§lGame over.");
        return;
    }

    if (revealedGrid[x][y]) {
        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                player.sendMessage(text("mines.invalid-action"));

                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.tile-revealed"));
             break;     
            }
                case NONE:{
                break;
            }
        } 
        return;
    }

    // The mine layout was fixed when the round started, but the reveal is
    // the player-visible moment a result becomes known. Deny here, before
    // that reveal, if the dealer could not cover the cash-out a safe tile
    // would create -- never after the player has already seen a win.
    if (!ensureBudgetCoversNextPick(safePicks)) {
        return;
    }

    if (mineGrid[x][y]) {
       // Change the cash-out button to a barrier immediately
       updateCashOutToBarrier();
        
       updateTile(x, y, true);
      // Pass the coordinates of the mine hit
     if (SoundHelper.getSoundSafely("entity.creeper.primed", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_CREEPER_PRIMED, SoundCategory.MASTER,1.0f, 1.0f);
       // Trigger a visual explosion at the player's location without causing damage


       Bukkit.getScheduler().runTaskLater(plugin, () -> {
    
     startMineHitAnimation(x, y); 
                }, 15L); 

       gameOver = true;
       gameState = GameState.GAME_OVER;
       settleBudget(Money.ZERO);
       endStake(0);
       switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
        case STANDARD:{
            player.sendMessage(text("mines.game-over-message"));

            break;}
        case VERBOSE:{
            player.sendMessage(text("mines.game-over-message"));
            break;     
        }
            case NONE:{
            break;
        }
    } 
        } else {
            // Safe tile clicked
        revealedGrid[x][y] = true;
        safePicks++;
        updateTile(x, y, false);  // Reveal a safe tile

        // Optionally update cash out button with updated potential winnings
        updateCashOutLore(inventory.getItem(49));
        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.safe-pick"));
                break;     
            }
                case NONE:{
                break;
            }
        } 

        float basePitch = 0.8f;
        float incremental = 0.05f * safePicks;  
        float finalPitch = basePitch + incremental;


        finalPitch = Math.min(finalPitch, 2.0f); // 2.0 is max in vanilla MC
         if (SoundHelper.getSoundSafely("entity.experience_orb.pickup", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, finalPitch);
            // Optionally check if the game is won (all safe tiles cleared)
            if (safePicks == (totalTiles - minesCount)) {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.all-safe-cleared"));
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.all-safe-cleared"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                cashOut();  // End game and cash out the player
            }
        }
}

    
    private void updateCashOutToBarrier() {
        ItemStack barrierItem = createCustomItem(Material.BARRIER, text("mines.game-over-label"), 1);
        inventory.setItem(49, barrierItem);
    }
    
    private void updateTile(int x, int y, boolean isMine) {
        int index = y * gridSize + x;
        int slot = gridSlots[index];
        ItemStack tile;
        if (isMine) {
            tile = createCustomItem(Material.TNT, text("mines.mine-label"), 1);
        } else {
            tile = createCustomItem(plugin.getCurrency(internalName), text("mines.safe-label"), 1);
        }
        inventory.setItem(slot, tile);
    }

    private void startMineHitAnimation(int mineX, int mineY) {
        // Convert mineX and mineY to inventory coordinates
        int centerSlot = gridSlots[mineY * gridSize + mineX];
        int centerX = centerSlot % 9;
        int centerY = centerSlot / 9;

        // Step 1: After a short delay, reveal all tiles
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            revealAllTiles();

            // Step 2: After another short delay, change the clicked mine tile to fire
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                 if (SoundHelper.getSoundSafely("entity.generic.explode", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.MASTER,1.0f, 1.0f);
        player.getWorld().spawnParticle(Particle.EXPLOSION, player.getLocation(), 20);  
                
                setTileToFire(centerX, centerY);

                // Step 3: Start spreading the fire from the hit mine
                spreadFireFrom(centerX, centerY, 1);

            }, 10L); // Reduced delay for faster fire spread (0.25 seconds)
        }, 5L); // Reduced delay before revealing all tiles (0.25 seconds)
    }

    private void setTileToFire(int x, int y) {
        int index = y * 9 + x;
        if (index >= 0 && index < inventory.getSize()) {
            setTileAtSlot(index, Material.BLAZE_POWDER, text("mines.burning"));
            fireGrid[y][x] = true; // Mark the tile as on fire
    
            // After a quick delay, turn the tile into smoke (wind charge/bone meal)
            BukkitTask smokeTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                setTileAtSlot(index, Material.BONE_MEAL, text("mines.smoke"));
    
                // After a slower delay, turn the tile into air (empty)
                BukkitTask airTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    setTileAtSlot(index, Material.AIR, "");
                }, 20L); // Smoke lingers for 1 second (20 ticks) before disappearing
                scheduledTasks.add(airTask.getTaskId()); // Add air task ID to the list
    
            }, 5L); // Smoke appears after 0.25 seconds
            scheduledTasks.add(smokeTask.getTaskId()); // Add smoke task ID to the list
        }
    }
    

    private void setTileAtSlot(int slot, Material material, String name) {
        ItemStack tile = createCustomItem(material, name, 1);
        inventory.setItem(slot, tile);
    }

    private void spreadFireFrom(int centerX, int centerY, int currentRadius) {
        // Fire spreads quickly with minimal delay
        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            boolean anyTilesSetOnFire = false;
    
            for (int y = 0; y < 6; y++) { // 6 rows
                for (int x = 0; x < 9; x++) { // 9 columns
                    int distance = Math.max(Math.abs(centerX - x), Math.abs(centerY - y));
                    if (distance == currentRadius && !fireGrid[y][x]) { // If tile is not on fire
                        int index = y * 9 + x;
                        if (index >= 0 && index < inventory.getSize()) {
                            // Set the tile to fire
                            setTileAtSlot(index, Material.BLAZE_POWDER, text("mines.burning"));
                            fireGrid[y][x] = true; // Mark as on fire
                            anyTilesSetOnFire = true;
    
                            // After a quick delay, turn the tile into smoke (wind charge/bone meal)
                            BukkitTask smokeTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                setTileAtSlot(index, Material.BONE_MEAL, text("mines.smoke"));
    
                                // After a slower delay, turn the tile into air (empty)
                                BukkitTask airTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                    setTileAtSlot(index, Material.AIR, "");
                                }, 20L); // Smoke lingers for 1 second (20 ticks) before disappearing
                                scheduledTasks.add(airTask.getTaskId()); // Add air task ID to the list
    
                            }, 5L); // Smoke appears after 0.25 seconds
                            scheduledTasks.add(smokeTask.getTaskId()); // Add smoke task ID to the list
                        }
                    }
                }
            }
    
            if (anyTilesSetOnFire) {
                // Continue spreading fire to the next ring
                spreadFireFrom(centerX, centerY, currentRadius + 1);
            } else {
                // After all tiles are on fire and smoke fades, reset the game
                BukkitTask resetTask = Bukkit.getScheduler().runTaskLater(plugin, this::resetGame, 5L);
                scheduledTasks.add(resetTask.getTaskId()); // Add reset task ID to the list
            }
    
        }, 3L); // Fire spreads quickly (1 tick delay between rings)
        scheduledTasks.add(task.getTaskId()); // Add the task ID to the list
    }
    
    
    
    private void revealAllTiles() {
        for (int y = 0; y < gridSize; y++) { // 5 rows
            for (int x = 0; x < gridSize; x++) { // 5 columns
                if (!revealedGrid[x][y]) {
                    if (mineGrid[x][y]) {
                        updateTile(x, y, true);
                    } else {
                        updateTile(x, y, false);
                    }
                }
            }
        }
    }

    private void cashOut() {
        if (gameOver) {
            //player.sendMessage("§cGame over.");
            return;
        }

        // Mark the game resolved synchronously, before any of the payout
        // itself runs — mirroring how a mine hit already does this. The
        // actual deposit below is deferred behind a scheduled task, but
        // onSessionTerminated relies on gameState to know whether a
        // disconnect still needs resolving; leaving it at PLAYING until
        // after the deposit already happened let a disconnect in that
        // window queue a second, independent payout for the same cash-out.
        gameOver = true;
        gameState = GameState.GAME_OVER;
        cashOutDepositPending = true;

        // Step 1: Reveal all tiles (mines and safes)
        revealAllTiles();
        player.getWorld().spawnParticle(Particle.GLOW, player.getLocation(), 50);
        Random random = new Random();
  
        float[] possiblePitches = {0.5f, 0.8f, 1.2f, 1.5f, 1.8f,0.7f, 0.9f, 1.1f, 1.4f, 1.9f};
        for (int i = 0; i < 3; i++) {
            float chosenPitch = possiblePitches[random.nextInt(possiblePitches.length)];
             if (SoundHelper.getSoundSafely("entity.player.levelup", player) != null)player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER,1.0f,chosenPitch);
        }

        // Step 2: Start emerald expansion from the cash-out button (slot 49)
        cashOutTaskId = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            cashOutTaskId = -1;
            startEmeraldExpansion(49);
            
            
            double totalBet = 0;
            for (double t : betStack) {
             totalBet += t;
            }
            double winnings;
            // If no tiles were clicked, return the exact wager
            if (safePicks == 0) {
                winnings = totalBet; // No multiplier, return exact wager
            } else {
                // Give the winnings to the player with payout multiplier applied
                double payoutMultiplier = calculatePayoutMultiplier(safePicks);
                winnings = totalBet * payoutMultiplier;
            }
			CurrencyProvider provider = getCurrencyProvider();
			boolean isVault = provider != null && provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider;

			// Decide the final item-currency payout exactly once, before the
			// dealer settles -- Vault's fractional currency has no separate
			// rounding step to disagree with, so only the item-mode branch
			// needs to round before this settles. Either way, settlement,
			// delivery and the player-facing message now share one value.
			if (!isVault) {
				winnings = applyProbabilisticRounding(winnings, player);
			}
			// The dealer's books close here, before delivery -- delivery may
			// still bank or queue the amount, but the dealer has already
			// paid it either way.
			settleBudget(Money.of(winnings));
			endStake(winnings);

			if (isVault) {
				java.math.BigDecimal betBD = MoneyHelper.clampNonNegative(MoneyHelper.bd(totalBet));
				java.math.BigDecimal winningsBD = MoneyHelper.clampNonNegative(MoneyHelper.bd(winnings));
				java.math.BigDecimal displayWinnings = MoneyHelper.roundDisplay(winningsBD);
				java.math.BigDecimal displayProfit = MoneyHelper.roundDisplay(winningsBD.subtract(betBD));

				boolean delivered = true;
				if (winningsBD.compareTo(java.math.BigDecimal.ZERO) > 0) {
					// The dealer's books already closed above (settleBudget)
					// -- deposit()'s boolean return must not be ignored, or a
					// failed delivery here would leave the dealer settled
					// while the player received nothing and no durable
					// obligation exists.
					delivered = ((VaultCurrencyProvider) provider).deposit(player, internalName, winningsBD);
					if (!delivered) {
						queueFailedVaultPayout(player.getUniqueId(), winningsBD.doubleValue());
					}
				}

				if (delivered)
				switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
					case STANDARD:{
						player.sendMessage(text(
                            "payout.paid",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayWinnings.doubleValue())
                        ));
						break;}
					case VERBOSE:{
						player.sendMessage(text(
                            "payout.paid-with-profit",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayWinnings.doubleValue()),
                            "profit",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayProfit.doubleValue())
                        ));
						break;     
					}
						case NONE:{
						break;
					}
				}
			} else {
				// winnings was already rounded once, above, before settlement.
				switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
					case STANDARD:{
						player.sendMessage(text(
                            "payout.paid",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, winnings)
                        ));
						break;}
					case VERBOSE:{
						player.sendMessage(text(
                            "payout.paid-with-profit",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, winnings),
                            "profit",
                            (long) Math.abs(winnings - totalBet)
                        ));
						break;     
					}
						case NONE:{
						break;
					}
				} 
				giveWinningsToPlayer(winnings);
			}

            cashOutDepositPending = false;

            // Reset the game after a delay
            Bukkit.getScheduler().runTaskLater(plugin, this::resetGame, 20L); // Wait 5 seconds before resetting
    
        }, 10L).getTaskId(); // Wait briefly before starting the emerald expansion
        scheduledTasks.add(cashOutTaskId);
    }
    
    private double applyProbabilisticRounding(double value,Player  player) {
        return MoneyHelper.probabilisticItemUnits(
            value, java.util.concurrent.ThreadLocalRandom.current().nextDouble());
    }
    

    void closeCashOut() {
        if (gameOver) {
            //player.sendMessage("§cGame over.");
            return;
        }
     

            // Slot 49 is the cash-out button position
            double totalBet = 0;
            for (double t : betStack) {
             totalBet += t;
            }
            double winnings;
            // If no tiles were clicked, return the exact wager
            if (safePicks == 0) {
                winnings = totalBet; // No multiplier, return exact wager
            } else {
                // Give the winnings to the player with payout multiplier applied
                double payoutMultiplier = calculatePayoutMultiplier(safePicks);
                winnings = totalBet * payoutMultiplier;
            }
			CurrencyProvider provider = getCurrencyProvider();
			boolean isVault = provider != null && provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider;

			// Decide the final item-currency payout exactly once, before the
			// dealer settles -- Vault's fractional currency has no separate
			// rounding step to disagree with, so only the item-mode branch
			// needs to round before this settles. Either way, settlement,
			// delivery and the player-facing message now share one value.
			if (!isVault) {
				winnings = applyProbabilisticRounding(winnings, player);
			}
			// The dealer's books close here, before delivery -- delivery may
			// still bank or queue the amount, but the dealer has already
			// paid it either way.
			settleBudget(Money.of(winnings));
			endStake(winnings);

			if (isVault) {
				java.math.BigDecimal betBD = MoneyHelper.clampNonNegative(MoneyHelper.bd(totalBet));
				java.math.BigDecimal winningsBD = MoneyHelper.clampNonNegative(MoneyHelper.bd(winnings));
				java.math.BigDecimal displayWinnings = MoneyHelper.roundDisplay(winningsBD);
				java.math.BigDecimal displayProfit = MoneyHelper.roundDisplay(winningsBD.subtract(betBD));

				boolean delivered = true;
				if (winningsBD.compareTo(java.math.BigDecimal.ZERO) > 0) {
					// The dealer's books already closed above (settleBudget)
					// -- deposit()'s boolean return must not be ignored, or a
					// failed delivery here would leave the dealer settled
					// while the player received nothing and no durable
					// obligation exists.
					delivered = ((VaultCurrencyProvider) provider).deposit(player, internalName, winningsBD);
					if (!delivered) {
						queueFailedVaultPayout(player.getUniqueId(), winningsBD.doubleValue());
					}
				}

				if (delivered)
				switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
					case STANDARD:{
						player.sendMessage(text(
                            "payout.paid",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayWinnings.doubleValue())
                        ));
						break;}
					case VERBOSE:{
						player.sendMessage(text(
                            "payout.paid-with-profit",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayWinnings.doubleValue()),
                            "profit",
                            plugin.formatWagerDisplay(currencyMode, currencyName, displayProfit.doubleValue())
                        ));
						break;     
					}
						case NONE:{
						break;
					}
				}
			} else {
				// winnings was already rounded once, above, before settlement.
				switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
					case STANDARD:{
						player.sendMessage(text(
                            "payout.paid",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, winnings)
                        ));
						break;}
					case VERBOSE:{
						player.sendMessage(text(
                            "payout.paid-with-profit",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, winnings),
                            "profit",
                            (long) Math.abs(winnings - totalBet)
                        ));
						break;     
					}
						case NONE:{
						break;
					}
				} 
		
				if (winnings > 0) {
					giveWinningsToPlayer(winnings);
				}
			}
    
            gameOver = true;
            gameState = GameState.GAME_OVER;
    
            //check if properly closed?
    }

    // Step 2: Emerald expansion animation from the cash-out button (slot 49)
    private void startEmeraldExpansion(int centerSlot) {
        int centerX = centerSlot % 9;
        int centerY = centerSlot / 9;
        spreadEmeraldsFrom(centerX, centerY, 1); // Start with a radius of 1
    }
    
    private void spreadEmeraldsFrom(int centerX, int centerY, int currentRadius) {
        // Expansion of emeralds from the center
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            boolean anyTilesSetToEmerald = false;
    
            for (int y = 0; y < 6; y++) { // 6 rows
                for (int x = 0; x < 9; x++) { // 9 columns
                    int distance = Math.max(Math.abs(centerX - x), Math.abs(centerY - y));
                    if (distance == currentRadius) {
                        int index = y * 9 + x;
                        if (index >= 0 && index < inventory.getSize()) {
                            // Overwrite every tile with an emerald
                            setTileAtSlot(index, plugin.getCurrency(internalName), text("mines.money"));
                            anyTilesSetToEmerald = true;
                        }
                    }
                }
            }
    
            if (anyTilesSetToEmerald) {
                // Continue expanding if any tiles were set to emerald
                spreadEmeraldsFrom(centerX, centerY, currentRadius + 1);
            }
    
        }, 3L); // Delay of 0.5 seconds between each expansion ring
    }
    
    
    private void resetGame() {
        // A reset still scheduled when the table closed must not touch the player:
        // its Rebet would take a stake into a table nobody can settle any more.
        if (Boolean.TRUE.equals(closeFlag)) {
            return;
        }
        // Cancel ongoing tasks
        for (int taskId : scheduledTasks) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        scheduledTasks.clear();

        // Reset game variables
        this.gameOver = false;
        this.safePicks = 0;
        this.wagerPlaced = false;
        this.gameState = GameState.PLACING_WAGER;
        betStack.clear();
        // Keep the number of mines the same
        switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.mine-count", "count", minesCount));
                break;     
            }
                case NONE:{
                break;
            }
        } 
        

        // Handle rebet logic
        if (rebetEnabled && previousWager > 0) {
            // Rebet charges whole units through an int. A stake that does not fit (0 here)
            // is refused: charging the int part and recording all of it created money.
            int rebetUnits = MoneyHelper.toWagerUnits(previousWager);
            if (rebetUnits > 0 && hasEnoughCurrency(player, rebetUnits)) {
                // Check if the player still has the MinesTable open before deducting the bet
                InventoryView openInventory = player.getOpenInventory();
                if (isRebetDebitAllowed(closeFlag, openInventory == null ? null : openInventory.getTopInventory().getHolder(), this)) {
                    boolean removed = removeWagerFromInventory(player, rebetUnits);
					if (!removed) {
						// Nothing was staked: show the normal betting table, not the win animation.
						wager = 0;
						initializeTable();
						return;
					}
                    betStack.push(previousWager);
                    updateBetLore(53, previousWager);
                    switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                        case STANDARD:{
                            player.sendMessage(text("mines.rebet-placed", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, previousWager)));
                            break;}
                        case VERBOSE:{
                            player.sendMessage(text("mines.rebet-placed", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, previousWager)));
                            break;     
                        }
                            case NONE:{
                            break;
                        }
                    } 
                    wagerPlaced = true;
                } 
            } else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text("mines.rebet-broke"));
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text("mines.rebet-broke"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                wager = 0;
                betStack.clear();
                updateBetLore(53, wager);
                wagerPlaced = false;
            }
        }

         else {
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                case STANDARD:{
                    break;}
                case VERBOSE:{
                    player.sendMessage(text("mines.rebet-off-reset"));
                    break;     
                }
                    case NONE:{
                    break;
                }
            } 
            wager = 0;
            betStack.clear();
            updateBetLore(53, wager);
            wagerPlaced = false;
        }

        // Re-initialize the table
        initializeTable();
    }
    

    private double calculatePayoutMultiplier(int picks) {
        double probability = 1.0;
        for (int i = 0; i < picks; i++) {
            probability *= (double) (totalTiles - minesCount - i) / (totalTiles - i);
        }
    
        double payoutMultiplier = (0.99 / probability); // 1% house edge
        return payoutMultiplier;
    }
    

    private void updateBetLore(int slot, double totalBet) {
        ItemStack item = inventory.getItem(slot);
        if (item != null) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (totalBet > 0) {
                    List<String> lore = new ArrayList<>();
                    lore.add(text("mines.wager-lore", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, totalBet)));
                    meta.setLore(lore);
                } else {
                    meta.setLore(new ArrayList<>());  // Clear lore if no wager
                }
                item.setItemMeta(meta);
            }
        }
    }

    private void updateStartGameLever(boolean showLever) {
        if (showLever) {
            inventory.setItem(44, createCustomItem(Material.LEVER, text("mines.start-game"), 1));
        } else {
            inventory.setItem(44, null); // Remove the lever if conditions not met
        }
    }

    /**
     * How much more may be staked. Stakes are charged and refunded through int
     * amounts, so the total in betStack never passes the int limit.
     */
    private int stakeRoom() {
        double total = betStack.stream().mapToDouble(Double::doubleValue).sum();
        return (int) Math.max(0.0, Integer.MAX_VALUE - total);
    }

    private boolean hasEnoughCurrency(Player player, int amount) {
        if (amount == 0) return true; // Allow zero wager

        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
            return provider.has(player, internalName, amount);
        }

        Material currencyMat = plugin.getCurrency(internalName);
        if (currencyMat == null) {
            return false;
        }
        ItemStack currencyItem = new ItemStack(currencyMat);
        return player.getInventory().containsAtLeast(currencyItem, amount);
    }

    private boolean removeWagerFromInventory(Player player, int amount) {
        if (amount == 0) return true; // No need to remove currency for zero wager

        // Universal overflow-bank gate: any banked balance, in any currency,
        // blocks every new wager. Checked here -- the single point money
        // actually leaves the player -- so no betting path can bypass it.
        if (!WagerGate.allowsWager(plugin, player)) {
            return false;
        }

        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
			if (provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT) {
				int withdrawn = provider.withdraw(player, internalName, amount);
				return withdrawn >= amount;
			}

            int withdrawn = provider.withdraw(player, internalName, amount);
            return withdrawn >= amount;
        }

        Material currencyMat = plugin.getCurrency(internalName);
        if (currencyMat != null) {
            player.getInventory().removeItem(new ItemStack(currencyMat, amount));
			return true;
        }
		return false;
    }

    /** Ends the round's stake in the open-stake ledger, just before {@code payout} is handed over. */
    private void endStake(double payout) {
        StakeLedger.end(plugin, playerId, internalName,
            betStack.stream().mapToDouble(Double::doubleValue).sum(), payout);
    }

    private void refundAllBets(Player player) {
        double totalBet=0;
        for(double t:betStack){
            totalBet+=t;
        }
        if (totalBet > Integer.MAX_VALUE) {
            // (int) totalBet would stop at the int limit and lose the rest: refund bet by bet.
            for (double bet : betStack) {
                refundBet(player, (int) bet);
            }
            return;
        }
        refundBet(player, (int) totalBet);
    }

    private void refundBet(Player player, int amount) {
        if (amount <= 0) return; // No refund needed for zero amount

        StakeLedger.end(plugin, player.getUniqueId(), internalName, amount, amount);

		CurrencyProvider provider = getCurrencyProvider();
		if (provider != null && provider.getMode() != org.nc.nccasino.currency.CurrencyMode.STANDARD) {
			// VAULT/CUSTOM: refund is a balance credit.
			boolean delivered = provider.deposit(player, internalName, amount);
			if (!delivered) {
				queueFailedVaultPayout(player.getUniqueId(), amount);
			}
			return;
		}

        deliverCurrencyItems(player, amount);
    }

    /**
     * Hands whole currency items over through the shared overflow bank rather
     * than dropping whatever will not fit. Anything beyond the inventory (and
     * beyond the server's drop cap) is durably banked, so a large payout or
     * refund can no longer despawn on the floor.
     *
     * @return the full accounting -- inventory, dropped, banked and any
     *     genuinely unsettled remainder the caller still owes
     */
    private ItemDeliveryOutcome deliverCurrencyItems(Player recipient, long amount) {
        if (amount <= 0) {
            return ItemDeliveryOutcome.nothing();
        }
        OverflowBankService bank = plugin.getOverflowBankService();
        Material material = plugin.getCurrency(internalName);
        if (bank == null || material == null || recipient == null) {
            retainUnsettledPayout(recipient, amount, material);
            return ItemDeliveryOutcome.allUnsettled(amount);
        }
        ItemDeliveryOutcome outcome = bank.deliver(recipient,
            new BankedCurrency(currencyMode, material.name(), currencyName), amount);
        if (!outcome.settled()) {
            // Never dropped without limit and never merely logged: an
            // unbankable remainder becomes a retryable pending payout.
            retainUnsettledPayout(recipient, outcome.unsettled(), material);
        }
        return outcome;
    }

    /**
     * Records a remainder that reached neither the player nor the bank as a
     * durable, retryable obligation. The amount is by construction
     * undelivered, so retaining it can never double-pay.
     */
    private void retainUnsettledPayout(Player recipient, long amount, Material material) {
        if (recipient == null || amount <= 0) {
            return;
        }
        UnsettledPayouts.retain(
            plugin,
            recipient.getUniqueId(),
            "Mines",
            internalName,
            currencyMode,
            material == null ? null : material.name(),
            currencyName,
            amount);
    }


    private void giveWinningsToPlayer(double amount) {
        if (amount <= 0) return; // No winnings to give

		CurrencyProvider provider = getCurrencyProvider();
		if (provider != null && provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider vaultProvider) {
			java.math.BigDecimal payout = MoneyHelper.clampNonNegative(MoneyHelper.bd(amount));
			if (payout.compareTo(java.math.BigDecimal.ZERO) > 0) {
				boolean delivered = vaultProvider.deposit(player, internalName, payout);
				if (!delivered) {
					queueFailedVaultPayout(player.getUniqueId(), payout.doubleValue());
				}
			}
			return;
		}

        long totalAmount = MoneyHelper.wholeItemUnits(amount);

        ItemDeliveryOutcome delivery = deliverCurrencyItems(player, totalAmount);
        // Dropped and banked are reported apart: "dropping" a banked amount was wrong.
        long totalDropped = delivery.dropped();
        if (delivery.banked() > 0 && plugin.getPreferences(player.getUniqueId()).getMessageSetting() != org.nc.nccasino.helpers.Preferences.MessageSetting.NONE) {
            player.sendMessage(text("payout.bank-reminder", "amount",
                plugin.formatWagerDisplay(currencyMode, currencyName, delivery.banked())));
        }

        if (totalDropped > 0) {     
            switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
            case STANDARD:{
                player.sendMessage(text("mines.inventory-full", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, totalDropped)));
                break;}
            case VERBOSE:{
                player.sendMessage(text("mines.inventory-full", "amount", plugin.formatWagerDisplay(currencyMode, currencyName, totalDropped)));
                break;     
            }
                case NONE:{
                break;
            }
        } 
        }
    }

    /** Rebet may take a stake only for this live table, never for another table the player opened since. */
    static boolean isRebetDebitAllowed(Boolean closed, Object openHolder, Object table) {
        return !Boolean.TRUE.equals(closed) && openHolder != null && openHolder == table;
    }

    // CurrencyProvider helper for this dealer/game
    private CurrencyProvider getCurrencyProvider() {
        if (plugin.getCurrencyManager() == null) {
            return null;
        }
        return plugin.getCurrencyManager().getProvider(internalName);
    }

    // A Vault dealer has no currency item, so a stack of its display material must not count as a wager.
    // A named/enchanted/worn stack of the currency is refused too (see CurrencyItemRules): it stays on
    // the cursor, the click falls back to the selected wager, and the player is told the first time.
    private boolean isCursorCurrency(ItemStack heldItem) {
        CurrencyProvider provider = getCurrencyProvider();
        Material currencyMat = plugin.getCurrency(internalName);
        if (isCurrencyMaterial(provider, currencyMat, heldItem, internalName)
            && org.nc.nccasino.currency.CurrencyItemRules.isSpecial(heldItem)) {
            org.nc.nccasino.currency.CurrencyItemRules.notifyRefused(plugin, player);
            return false;
        }
        return isCursorCurrency(provider, currencyMat, heldItem, internalName);
    }

    static boolean isCursorCurrency(CurrencyProvider provider, Material fallbackMaterial, ItemStack heldItem, String internalName) {
        return isCurrencyMaterial(provider, fallbackMaterial, heldItem, internalName)
            && !org.nc.nccasino.currency.CurrencyItemRules.isSpecial(heldItem);
    }

    private static boolean isCurrencyMaterial(CurrencyProvider provider, Material fallbackMaterial, ItemStack heldItem, String internalName) {
        if (heldItem == null || heldItem.getType() == Material.AIR) {
            return false;
        }
        if (provider != null) {
            return provider.isCurrencyItem(heldItem, internalName);
        }
        return fallbackMaterial != null && heldItem.getType() == fallbackMaterial;
    }


    void endGame() {
        if (cashOutDepositPending) {
            // Exit clicked just after Cash Out: pay it now, as closing the
            // window does. Clearing the bets below would leave its delayed
            // task with nothing to pay.
            if (cashOutTaskId != -1) {
                Bukkit.getScheduler().cancelTask(cashOutTaskId);
                scheduledTasks.remove(Integer.valueOf(cashOutTaskId));
                cashOutTaskId = -1;
            }
            cashOutDepositPending = false;
            gameOver = false;
            closeCashOut();
        }
        // Safety net for a mid-game exit (e.g. the Exit door clicked while
        // GameState.PLAYING): a round already resolved via cashOut()/a mine
        // hit already settled and cleared this, making the call below a
        // harmless no-op; an abandoned live round forfeits here with
        // nothing paid, exactly like a voluntary mid-round leave elsewhere.
        // Never while a real cash-out's own delayed delivery is already
        // in flight (cashOutDepositPending) -- that win is committed and
        // its own scheduled task will settle the true amount when it runs;
        // forfeiting here first would zero out the reservation before that
        // task's settle call ever sees it, leaving the dealer's ledger
        // silently short by exactly what it just paid out.
        if (!cashOutDepositPending) {
            settleBudget(Money.ZERO);
        }
        if (player != null) {
            if (gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START) {
                refundAllBets(player);  // Refund any remaining bets
            }
            if (!cashOutDepositPending) {
                StakeLedger.endAll(plugin, playerId, internalName, 0);
            }
            betStack.clear();
        }

        // No separate Rebet refund: resetGame puts the re-placed stake in
        // betStack, which refundAllBets above already returned. Refunding
        // previousWager again paid it twice, and after a mine hit it handed
        // back the stake that was just lost.

        betStack.clear();
    

        // Notify minesInventory to remove the player's table
        minesInventory.removeTable(playerId);
        SessionRegistry.unregister(playerId, this);

        cleanup();  // Clean up game state
    }
    

    // Method to unregister event listener
    private void unregisterListener() {
        HandlerList.unregisterAll(this);
    }

    // Clean up method to unregister listeners and clear data
    private void cleanup() {
        unregisterListener();
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /**
     * Whether this table's session has ended (see {@link #onSessionTerminated}
     * and {@link #onInventoryClose}). Its window can outlive it when the dealer
     * is rebuilt, and an ended table accepts no input.
     */
    @Override
    public boolean isRetired() {
        return Boolean.TRUE.equals(closeFlag);
    }

    // Handle inventory close event
    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof MinesTable) || !event.getPlayer().getUniqueId().equals(playerId)) {
            return;
        }

        // Defer one tick so PlayerQuitEvent can claim a true disconnect or
        // kick first. If the player remains online, this is a normal GUI
        // close and its refund/cash-out is completed immediately.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!SessionRegistry.isRegistered(playerId, this)) {
                return;
            }
            if (!player.isOnline()) {
                ExitReason reason = SessionRegistry.consumeQuitReason(playerId);
                SessionRegistry.terminatePlayerSession(playerId, reason);
                return;
            }

            closeFlag = true;
            SessionRegistry.unregister(playerId, this);

            if (gameState == GameState.GAME_OVER && cashOutDepositPending) {
                // Cash Out was clicked just before the GUI closed. Claim
                // its delayed task and complete the same payout now.
                if (cashOutTaskId != -1) {
                    Bukkit.getScheduler().cancelTask(cashOutTaskId);
                    scheduledTasks.remove(Integer.valueOf(cashOutTaskId));
                    cashOutTaskId = -1;
                }
                cashOutDepositPending = false;
                gameOver = false;
                closeCashOut();
            } else if (gameState == GameState.PLAYING) {
                closeCashOut();
            }

            endGame();
        });
    }

    /**
     * Authoritative disconnect/kick resolution, reached via SessionRegistry.
     * Mines resolves each tile click
     * synchronously (gameState/safePicks/gameOver are already fully
     * updated the instant a click is accepted, before any reveal
     * animation runs), so whatever this table's state shows at the moment
     * of termination already reflects the true, finished outcome of the
     * last accepted move — there is no separate "still resolving" state
     * to wait for.
     */
    @Override
    public void onSessionTerminated(UUID terminatedPlayerId, ExitReason reason) {
        if (Boolean.TRUE.equals(closeFlag)) {
            return; // already resolved through another path
        }
        closeFlag = true;

        GameTerminationPolicy.MinesPhase phase =
            gameState == GameState.PLACING_WAGER || gameState == GameState.WAITING_TO_START
                ? GameTerminationPolicy.MinesPhase.PREGAME
                : gameState == GameState.PLAYING
                    ? GameTerminationPolicy.MinesPhase.PLAYING
                    : gameState == GameState.GAME_OVER && cashOutDepositPending
                        ? GameTerminationPolicy.MinesPhase.GAME_OVER_DEPOSIT_PENDING
                        : GameTerminationPolicy.MinesPhase.RESOLVED;
        TerminationAction action = GameTerminationPolicy.mines(reason, phase);

        if (action != TerminationAction.FORFEIT) {
            if (action == TerminationAction.REFUND) {
                refundAllBets(player);
            } else if (action == TerminationAction.CASH_OUT
                && phase == GameTerminationPolicy.MinesPhase.PLAYING) {
                resolveMidGameDisconnect(terminatedPlayerId, reason);
            }
            if (phase == GameTerminationPolicy.MinesPhase.GAME_OVER_DEPOSIT_PENDING
                && action == TerminationAction.CASH_OUT) {
                // cashOut() committed the amount, but its deposit is still
                // delayed. Persist it before this path cancels the task and
                // clears betStack.
                resolveMidGameDisconnect(terminatedPlayerId, reason);
            }
            // GAME_OVER otherwise: already resolved through normal play —
            // either a win was already paid, a mine was hit and nothing is
            // owed, or a live cash-out deposit is still safely in flight.
        }
        // KICKED: forfeit unconditionally regardless of phase — no refund,
        // no cash-out.

        // Safety net: releases any reservation a path above did not already
        // settle (e.g. a pregame refund, or a forfeit). A no-op wherever the
        // round already settled explicitly, since settleBudget clears the
        // commitment the first time it runs.
        settleBudget(Money.ZERO);
        StakeLedger.endAll(plugin, terminatedPlayerId, internalName, 0);

        betStack.clear();

        for (int taskId : scheduledTasks) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        scheduledTasks.clear();

        minesInventory.removeTable(terminatedPlayerId);
        unregisterListener();
    }

    /**
     * Cashes out the player's current position (bet x current multiplier)
     * as a durable pending payout for delivery on reconnect, per the
     * required policy. This deliberately never attempts a direct credit
     * here: whether a Player object is still safely usable at the exact
     * moment this runs is not reliably knowable (it's unclear whether
     * InventoryCloseEvent fires before or after connection teardown
     * begins on a real disconnect), so silently risking a lost payout in
     * exchange for slightly faster delivery in the ambiguous cases is not
     * an acceptable trade.
     */
    /**
     * Durably queues a payout this player was owed but a live Vault deposit
     * failed to deliver -- the dealer's books have already closed by the
     * time either win-path Vault branch calls this, so the money must not
     * simply vanish while the player receives nothing and no durable
     * obligation exists.
     */
    private void queueFailedVaultPayout(UUID playerId, double amount) {
        if (amount <= 0) {
            return;
        }
        Material currencyMaterial = plugin.getCurrency(internalName);
        PendingPayout payout = PendingPayout.create(
            playerId,
            "Mines",
            internalName,
            currencyMode,
            currencyMaterial != null ? currencyMaterial.name() : null,
            currencyName,
            amount,
            PayoutMessages.committedResultContext("Mines")
        );
        boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(payout) || plugin.getPendingPayoutStore().isHeld(payout));
        if (!persisted) {
            plugin.getLogger().severe("[NCCasino] Mines payout of " + amount + " for " + playerId
                + " failed to deliver AND was refused by the pending payout store (not recorded) -- requires manual reconciliation.");
        }
    }

    private void resolveMidGameDisconnect(UUID terminatedPlayerId, ExitReason reason) {
        double totalBet = 0;
        for (double t : betStack) {
            totalBet += t;
        }
        double winnings = safePicks == 0 ? totalBet : totalBet * calculatePayoutMultiplier(safePicks);
        settleBudget(Money.of(Math.max(0.0, winnings)));
        endStake(Math.max(0.0, winnings));
        if (winnings <= 0) {
            return;
        }

        Material currencyMaterial = plugin.getCurrency(internalName);
        PendingPayout payout = PendingPayout.create(
            terminatedPlayerId,
            "Mines",
            internalName,
            currencyMode,
            currencyMaterial != null ? currencyMaterial.name() : null,
            currencyName,
            winnings,
            PayoutMessages.endedMidGameContext(reason, "Mines")
        );

        boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(payout) || plugin.getPendingPayoutStore().isHeld(payout));
        if (!persisted) {
            // Only a refused record (id collision) lands here. A record
            // that merely failed to save is still held and retried, so
            // crediting it here as well would pay it twice. Direct
            // credit is the last resort for a refused record only.
            plugin.getLogger().warning("[NCCasino] Mines pending payout was refused (not recorded) for "
                + terminatedPlayerId + "; attempting direct credit instead.");
            if (player != null) {
                giveWinningsToPlayer(winnings);
            }
        }
    }

    public ItemStack createCustomItem(Material material, String name, int amount) {
        ItemStack itemStack = new ItemStack(material, amount);
        ItemMeta meta = itemStack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            itemStack.setItemMeta(meta);
        }
        return itemStack;
    }

    public ItemStack createEnchantedItem(Material material, String name, int amount) {
            ItemStack itemStack = new ItemStack(material, amount);
            ItemMeta meta = itemStack.getItemMeta();
            if (meta != null) {
                
                meta.setDisplayName(name);
               
                // Add a harmless enchantment to make the item glow
                meta.addEnchant(org.bukkit.enchantments.Enchantment.LURE, 1, true);
                
                // Hide the enchantment's lore for a clean look
                meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ENCHANTS);
                itemStack.setItemMeta(meta);
            }
            return itemStack;
        }
    
    
private void setMode(int modeIndex) {
    List<Integer> tileKeys = Arrays.asList(45,46,47,48,50,51,52,53,36,37,43,44,27,28,34,35,18,19,25,26,9,10,16,17,7,8);

    switch(modeIndex)
{
    case 0: { // Every Note Mode (Chromatic Scale)
        tileNotes.clear();
        float[] chromaticScale = {
            0.5f,  // G♭3
            0.53f, // G3
            0.56f, // A♭3
            0.6f,  // A3
            0.63f, // B♭3
            0.67f, // B3
            0.7f,  // C4
            0.75f, // D♭4
            0.8f,  // D4
            0.85f, // E♭4
            0.9f,  // E4
            0.95f, // F4
            1.0f,  // G♭4
            1.06f, // G4
            1.12f, // A♭4
            1.18f, // A4
            1.25f, // B♭4
            1.33f, // B4
            1.41f, // C5
            1.5f,  // D♭5
            1.6f,  // D5
            1.7f,  // E♭5
            1.8f,  // E5
            1.9f,  // F5
            2.0f, // G♭5
            0.5f   
        };
        
        for (int i = 0; i < tileKeys.size() && i < chromaticScale.length; i++) {
            tileNotes.put(tileKeys.get(i), new float[]{chromaticScale[i]});
        }
        break;
    }
case 1:{
    tileNotes.clear();
        float[] azzyScale = {
            0.5f,  // G♭3
            0.6f,  // A3
            0.67f, // B3
            0.7f,  // C4
            0.75f, // D♭4
            0.9f,  // E4
            1.0f,  // G♭4
            1.18f, // A4
            1.33f, // B4
            1.41f, // C5
            1.5f,  // D♭5
            1.8f,  // E5
            2.0f, // G♭5         
            0.67f, // B3       
            0.8f,  // D4       
            0.9f,  // E4
            0.95f, // F4
            1.0f,  // G♭4
            1.18f, // A4
            1.33f, // B4
            0.9f,  // E4
            1.06f, // G4
            1.18f, // A4
            1.25f, // B♭4
            1.33f, // B4
            1.6f,  // D5
        };
        
        for (int i = 0; i < tileKeys.size() && i < azzyScale.length; i++) {
            tileNotes.put(tileKeys.get(i), new float[]{azzyScale[i]});
        }
        break;
}
case 2: { // Unique Chords for Each Tile
    tileNotes.clear();

    float[][] chordPresets = {
        {0.60f, 0.91f, 1.33f},  // B♭ minor 7
        {1.12f, 0.75f, 1.50f},  // C dominant 9
        {0.67f, 1.27f, 1.06f},  // F# augmented 7
        {1.42f, 0.85f, 1.19f},  // A minor 11
        {0.81f, 1.61f, 0.54f},  // D# minor 7
        {1.31f, 0.56f, 0.88f},  // G diminished 7
        {0.79f, 1.44f, 0.95f},  // E♭ major 13
        {1.25f, 0.63f, 1.08f},  // B dominant 9
        {0.53f, 1.72f, 1.04f},  // C# minor 9
        {1.82f, 0.69f, 1.33f},  // F dominant 7
        {0.73f, 1.90f, 0.67f},  // A♭ major 7
        {1.47f, 0.51f, 1.61f},  // D minor 7♭5
        {0.50f, 1.56f, 0.85f},  // G♭ dominant 7♯9
        {1.88f, 0.79f, 1.11f},  // B♭ minor 9
        {0.94f, 1.35f, 1.71f},  // E dominant 7
        {1.53f, 0.67f, 1.99f},  // G major 9
        {0.59f, 1.23f, 1.42f},  // A diminished 7
        {1.04f, 0.75f, 1.79f},  // C dominant 11
        {0.91f, 1.18f, 1.65f},  // D# minor 7♭9
        {1.27f, 0.83f, 1.06f},  // F# augmented
        {1.99f, 0.50f, 1.47f},  // B dominant 7♭5
        {0.56f, 1.09f, 1.92f},  // G diminished 9
        {1.16f, 0.73f, 1.88f},  // A♭ major 13
        {0.81f, 1.35f, 1.22f},  // E♭ dominant 7♯11
        {1.74f, 0.69f, 1.50f},  // D major 7
        {0.60f, 1.44f, 0.95f}
    };

    
    for (int i = 0; i < tileKeys.size(); i++) {
        tileNotes.put(tileKeys.get(i), chordPresets[i]);
    }
    break;
}
default :{
    for (int i = 0; i < 25; i++) {
        tileNotes.put(tileKeys.get(i), new float[] {(1.0f)});
    }
    break;
}   
}
}

private String localizedModeName(int index) {
    return switch (index) {
        case 0 -> text("mines.mode-all");
        case 1 -> text("mines.mode-jazz");
        case 2 -> text("mines.mode-chords");
        default -> modeNames[index];
    };
}

private String text(String key, Object... placeholders) {
    return plugin.getLocalization().text(player, key, placeholders);
}

}
