package org.nc.nccasino.games.DragonDescent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.currency.CurrencyProvider;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.helpers.AttributeHelper;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.payout.PayoutMessages;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.GameTerminationPolicy;
import org.nc.nccasino.session.SessionRegistry;
import org.nc.nccasino.session.TerminableSession;

import java.util.UUID;

public class DragonClient extends Client implements TerminableSession {
    private int numColumns = 7;
    private int numSafeSpots = 5;
    private int numRows = 4;
    private int currentFloor = 1;
    private int playerX;
    private int[][] gameGrid;
    private boolean moveLocked = false;
    private final List<Integer> taskIDs = new ArrayList<>();
    private boolean gameOverTriggered = false;
    private boolean playerLost = false;
    private int displayOffset = 0;
    private int floorsCleared = 0;
    /**
     * The single dealer-budget promise covering this descent, reserved when
     * the floor grid is generated and grown before each floor's reveal.
     * Null between rounds and after settlement.
     */
    private org.nc.nccasino.budget.Commitment budgetCommitment;
    private final String budgetSessionId = java.util.UUID.randomUUID().toString();
    private long budgetRoundCounter = 0;
    private boolean cashOutTriggered = false;
    private boolean shiftlock = false;
    // Set synchronously the instant a floor click is accepted, cleared once
    // the deferred task actually tallies it into floorsCleared. Lets a
    // disconnect that lands inside that ~10-tick window still count the
    // move instead of losing a floor the player already safely cleared.
    private Boolean pendingMoveSafe = null;
    /** One move per floor: a second click on a floor already revealed must not count again. */
    private final DragonMoveGate moveGate = new DragonMoveGate();
    private boolean sessionResolved = false;
    public DragonClient(DragonServer server, Player player, Nccasino plugin, String internalName) {
        super(server, player, plugin.getLocalization().text(player, "dragon-descent.title"), plugin, internalName);
        SessionRegistry.register(player.getUniqueId(), this);

        if (!plugin.getConfig().contains("dealers." + internalName + ".default-columns")) {
            plugin.getConfig().set("dealers." + internalName + ".default-columns", 7);
        }
        if (!plugin.getConfig().contains("dealers." + internalName + ".default-vines")) {
            plugin.getConfig().set("dealers." + internalName + ".default-vines", 5);
        }
        if (!plugin.getConfig().contains("dealers." + internalName + ".default-floors")) {
            plugin.getConfig().set("dealers." + internalName + ".default-floors", 4);
        }
        plugin.saveConfig();
        numColumns = plugin.getDragonDescentColumns(internalName);
        numSafeSpots = plugin.getDragonDescentVines(internalName);
        numRows = plugin.getDragonDescentFloors(internalName);
        
        // Ensure vines are valid for column count
        numSafeSpots = Math.min(numSafeSpots, numColumns - 1);
        
        initializeUI(true, true,false,40,53);
        setupPregame();
    }

    @SuppressWarnings("removal")
    private void setupPregame() {
        cashOutTriggered=false;
        bettingEnabled=true;
        //updateRebetToggle(44);
        // Table layout
        int[] tableSlots = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9,10,11,12,13,14,15,16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,28,29,30,31,32,33,34, 35, 36,37,38,39,41,42,43,44};
        for (int slot : tableSlots) {
            ItemStack item = new ItemStack(Material.BROWN_STAINED_GLASS_PANE);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName("§r"); // Resets to vanilla name (no display)
                meta.setLore(null); // Ensure no lore
                item.setItemMeta(meta);
            }
            inventory.setItem(slot, item);
        }
        inventory.setItem(3, createCustomItem(Material.DRAGON_HEAD, text("dragon-descent.dragon-name"), 1));
        addItem(createCustomItem(Material.DIAMOND_SWORD, text("dragon-descent.begin")), 4); // Hit
        ItemStack item = inventory.getItem(4);
        ItemMeta meta = item.getItemMeta();
        assert meta != null;
        meta.addAttributeModifier(AttributeHelper.getAttributeSafely("ATTACK_DAMAGE"), 
            new AttributeModifier("foo", 0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        for(ItemFlag flag : ItemFlag.values()) {
            meta.addItemFlags(flag);
        }
        meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        inventory.setItem(5, createPlayerHeadItem(player, 1));

        setupGameSettingRow(9, Material.WHITE_STAINED_GLASS_PANE, text("dragon-descent.columns"), numColumns, 2, 9);
        setupGameSettingRow(18, Material.VINE, text("dragon-descent.vines-per-floor"), numSafeSpots, 1, numColumns - 1);
        setupGameSettingRow(27, Material.BLACK_STAINED_GLASS_PANE, text("dragon-descent.floors"), numRows, 1, 100); // Unlimited Floors (for now)
    }

    private void updatePlayerHead() {
        double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
        double payoutMultiplier = calculatePayoutMultiplier();
        double potentialWinnings = totalBet * payoutMultiplier;
        potentialWinnings = Math.round(potentialWinnings * 100.0) / 100.0;
        inventory.setItem(playerX, createPlayerHead(player.getUniqueId(), text("dragon-descent.cash-out"),
            text("dragon-descent.cashout-value", "amount", potentialWinnings))); // Show exact double value
    }
    
    private void setupGameSettingRow(int startSlot, Material material, String settingName, int value, int min, int max) {
        inventory.setItem(startSlot, createCustomItem(Material.RED_STAINED_GLASS_PANE, "§c§o-1 " + settingName, 1));
        inventory.setItem(startSlot + 8, createCustomItem(Material.GREEN_STAINED_GLASS_PANE, "§a§o+1 " + settingName, 1));

        for (int i = 1; i <= 7; i++) {
            int slot = startSlot + i;
            int stackSize = (i == 4) ? value : 1; // Only the middle slot (slot + 4) gets the changing stack size
            inventory.setItem(slot, createCustomItem(material, settingName + ": " + value, stackSize));
        }
    }

    private void handleGameSettingClick(int slot) {
        if (slot == 9) updateSetting("Columns", -1, 2, 9);
        if (slot == 17) updateSetting("Columns", 1, 2, 9);

        if (slot == 18) updateSetting("Vines (Safe Spots per Floor)", -1, 1, numColumns - 1);
        if (slot == 26) updateSetting("Vines (Safe Spots per Floor)", 1, 1, numColumns - 1);

        if (slot == 27) updateSetting("Floors", -1, 1, 100);
        if (slot == 35) updateSetting("Floors", 1, 1, 100);
    }

    private void updateSetting(String setting, int change, int min, int max) {
        int newValue;
        
        if (setting.equals("Columns")) {
            newValue = Math.max(min, Math.min(max, numColumns + change));
            numColumns = newValue;
            
        // Ensure numSafeSpots is within valid range
        if (numSafeSpots >= numColumns) {
            numSafeSpots = numColumns - 1;
        }
        } else if (setting.equals("Vines (Safe Spots per Floor)")) {
            newValue = Math.max(min, Math.min(numColumns - 1, numSafeSpots + change)); // Enforce col - 1
            numSafeSpots = newValue;
        } else {
            newValue = Math.max(min, Math.min(max, numRows + change));
            numRows = newValue;
        }
        
        if (SoundHelper.getSoundSafely("block.metal_pressure_plate.click_on", player) != null)
            player.playSound(player.getLocation(), Sound.BLOCK_METAL_PRESSURE_PLATE_CLICK_ON, SoundCategory.MASTER, 1.0f, 1.0f);
        setupPregame();
    }
    
    private void setupGame() {
        bettingEnabled = false;

        generateGameGrid();
        setupTopRow();
        setupGameBoard();
        //updatePlayerHead();
    }

    /**
     * Checks and, if covered, atomically opens or grows this descent's
     * single dealer-budget reservation to the pot that would exist after one
     * more cleared floor. Denies before the floor's reveal.
     */
    private boolean ensureBudgetCoversNextFloor(int floorsSoFar) {
        org.nc.nccasino.budget.DealerBudgetService budget = plugin.getDealerBudgetService();
        if (budget == null) {
            return true;
        }
        double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
        org.nc.nccasino.budget.Exposure updatedExposure =
            org.nc.nccasino.budget.ProgressiveLiability.dragonExposureAfterNextFloor(
                totalBet, numSafeSpots, numColumns, floorsSoFar);
        updatedExposure = org.nc.nccasino.budget.Exposure.of(
            updatedExposure.stake(),
            MoneyHelper.reservationCeilingForMode(updatedExposure.maxGrossPayout(), currencyMode));

        org.nc.nccasino.budget.Commitment result;
        if (budgetCommitment == null) {
            budgetRoundCounter++;
            Material material = plugin.getCurrency(internalName);
            org.nc.nccasino.payout.BankedCurrency currency = new org.nc.nccasino.payout.BankedCurrency(
                currencyMode, material == null ? null : material.name(), currencyName);
            result = budget.reserve(
                internalName, player.getUniqueId(), "Dragon Descent",
                budgetSessionId + "-round-" + budgetRoundCounter, currency, updatedExposure);
        } else {
            result = budget.increase(
                internalName, budgetCommitment, updatedExposure, org.nc.nccasino.budget.Money.ZERO);
        }

        if (!result.isAccepted()) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD, VERBOSE -> player.sendMessage(text("dragon-descent.dealer-cannot-cover"));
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

    /** Ends the descent's stake in the open-stake ledger, just before {@code payout} is handed over. */
    private void endStake(double payout) {
        StakeLedger.end(plugin, player.getUniqueId(), internalName,
            betStack.stream().mapToDouble(Double::doubleValue).sum(), payout);
    }

    /** Pays the round's result and releases the descent's reservation, exactly once. */
    private void settleBudget(java.math.BigDecimal payout) {
        org.nc.nccasino.budget.DealerBudgetService budget = plugin.getDealerBudgetService();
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

     private void generateGameGrid() {
        gameGrid = new int[numRows][numColumns];
        for (int row = 0; row < numRows; row++) {
            List<Integer> columnIndexes = new ArrayList<>();
            for (int col = 0; col < numColumns; col++) {
                columnIndexes.add(col);
            }
            Collections.shuffle(columnIndexes);
            // Set safe spots randomly
            for (int i = 0; i < numSafeSpots; i++) {
                gameGrid[row][columnIndexes.get(i)] = 1; // 1 = Safe (VINE)
            }
        }
    }

    private void setupTopRow() {
        for (int i = 0; i < 9; i++) {
            inventory.setItem(i, createCustomItem(Material.WHITE_STAINED_GLASS_PANE, "§r", 1));
        }
        playerX = 4; // Player starts at center column
        double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
        double payoutMultiplier = calculatePayoutMultiplier();
        double potentialWinnings = totalBet * payoutMultiplier;
        potentialWinnings = Math.round(potentialWinnings * 100.0) / 100.0;
        inventory.setItem(playerX, createPlayerHead(player.getUniqueId(), text("dragon-descent.cash-out"),
            text("dragon-descent.cashout-value", "amount", potentialWinnings))); // Show exact double value
    }

    private void setupGameBoard() {
        int effectiveColumns = numColumns % 2 == 0 ? numColumns + 1 : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = numColumns % 2 == 0 ? (effectiveColumns / 2) + startCol : -1;
        for (int row = 0; row < 5; row++) { // Always display 5 visible rows
            int gridRow = displayOffset + row; // Adjust based on display offset
            int rowStart = (row + 1) * 9;
    
            for (int col = 0; col < 9; col++) {
                int slot = rowStart + col;
    
                if (gridRow >= numRows) {
                    inventory.setItem(slot, createCustomItem(Material.WHITE_STAINED_GLASS_PANE, "§r", 1));
                } else if (col < startCol || col >= startCol + effectiveColumns) {
                    inventory.setItem(slot, createCustomItem(Material.WHITE_STAINED_GLASS_PANE, "§r", 1));
                } else if (col == middleCol) {
                    inventory.setItem(slot, createCustomItem(Material.BROWN_STAINED_GLASS_PANE, "§r", 1));
                } else {
                    int gridCol = col - startCol;
                    if (numColumns % 2 == 0) {
                        if (col == middleCol) {
                            gridCol = -1; // Ensure brown column is unplayable
                        } else if (col > middleCol) {
                            gridCol--; // Adjust only for valid columns
                        }
                    }
                    
                    // Prevent index out of bounds
                    if (gridCol < 0 || gridCol >= numColumns) return;
                    if (numColumns % 2 == 0 && col == middleCol) return; // Skip brown column

    
                    if (gridCol >= 0 && gridCol < numColumns) {
                        if(row==0){
                            inventory.setItem(slot, createCustomItem(Material.BLACK_STAINED_GLASS_PANE, text("dragon-descent.click-move"), 1));
                        }
                        else {
                            inventory.setItem(slot, createCustomItem(Material.BLACK_STAINED_GLASS_PANE, "§r", 1));
                        }
                    }
                }
            }
        }

    }
    
    private void revealRow(int floor) {
        int actualFloor = displayOffset + (floor - 1); // Convert UI floor to actual grid floor
        if (actualFloor >= numRows) return;
    
        int effectiveColumns = numColumns % 2 == 0 ? numColumns + 1 : numColumns;
        int rowStart = floor * 9;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = numColumns % 2 == 0 ? (effectiveColumns / 2) + startCol : -1;
    
        for (int col = 0; col < 9; col++) {
            int slot = rowStart + col;
    
            if (col < startCol || col >= startCol + effectiveColumns) {
                inventory.setItem(slot, createCustomItem(Material.WHITE_STAINED_GLASS_PANE, "§r", 1));
            } else if (col == middleCol) {
                inventory.setItem(slot, createCustomItem(Material.AIR, "§r", 1));
            } else {
                int gridCol = col - startCol;
                if (numColumns % 2 == 0 && col > middleCol) {
                    gridCol--;
                }
    
                if (gridCol >= 0 && gridCol < numColumns) {
                    if (gameGrid[actualFloor][gridCol] == 1) {
                        inventory.setItem(slot, createCustomItem(Material.VINE, text("dragon-descent.safe"), 1));
                    } else {
                        inventory.setItem(slot, createCustomItem(Material.AIR, text("dragon-descent.unsafe"), 1));
                    }
                }
            }
        }
    }
    
    private void restoreTile(int slot, int floor) {
        if (gameGrid == null || floor < 1 || floor > numRows) {
            return;
        }
    
        // Same references as in animateDragonSweep / setupGameBoard
        int effectiveColumns = (numColumns % 2 == 0) ? (numColumns + 1) : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = (numColumns % 2 == 0) ? (startCol + (effectiveColumns / 2)) : -1;
    
        int col = slot % 9;
    
        // If this slot is outside the playable area, just skip
        if (col < startCol || col >= startCol + effectiveColumns) {
            return;
        }
        // If this slot is the "brown column", restore it to air
        if (numColumns % 2 == 0 && col == middleCol) {
            inventory.setItem(slot, createCustomItem(Material.AIR, "§r", 1));
            return;
        }
    
        // Convert GUI col → gameGrid col
        int gridCol = col - startCol;
        if (numColumns % 2 == 0 && col > middleCol) {
            gridCol--; 
        }
    
        // If out of valid grid range, skip
        if (gridCol < 0 || gridCol >= numColumns) {
            return;
        }
    
        // If this tile is where the player currently is, don't overwrite them
        if (slot == playerX) {
            return;
        }
    
        // Now read whether it's safe (1) or unsafe (0) from the gameGrid
        if (gameGrid[floor - 1][gridCol] == 1) {
            // It's safe => restore vine (or "Start" if you prefer)
            inventory.setItem(slot, createCustomItem(Material.VINE, text("dragon-descent.start"), 1));
        } else {
            // It's unsafe => restore air
            inventory.setItem(slot, createCustomItem(Material.AIR, text("dragon-descent.unsafe"), 1));
        }
    }
    
    private void animateDragonSweep(int floor, boolean gameOver) {
        if (gameGrid == null) return;
        int actualFloor = displayOffset + (floor - 1);

        int rowStart = floor * 9;
        int effectiveColumns = (numColumns % 2 == 0) ? (numColumns + 1) : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = (numColumns % 2 == 0)
                ? (startCol + (effectiveColumns / 2))
                : -1;
    
        java.util.concurrent.atomic.AtomicInteger lastPlacedSlot = new java.util.concurrent.atomic.AtomicInteger(-1);
        java.util.concurrent.atomic.AtomicInteger maxDelay = new java.util.concurrent.atomic.AtomicInteger(0);
            java.util.concurrent.atomic.AtomicInteger tilesToRestore = new java.util.concurrent.atomic.AtomicInteger(
                (numColumns - numSafeSpots) + ((numColumns % 2 == 0) ? 1 : 0)
        );
    
        moveLocked = true; // Prevent moving while dragon sweeps
            for (int col = 0; col < 9; col++) {
            if (col < startCol || col >= (startCol + effectiveColumns)) {
                continue;
            }
    
            int slot = rowStart + col;
            boolean isBrownColumn = (col == middleCol);
            int gridCol = col - startCol;
            if (numColumns % 2 == 0 && col > middleCol) {
                gridCol--;
            }
            if (gridCol < 0 || gridCol >= numColumns) {
                continue;
            }
    
            boolean isUnsafe = (gameGrid[actualFloor][gridCol] == 0);
            if (!isBrownColumn && !isUnsafe) {
                continue;
            }
    
            int thisDelay = col * 2; // each col is 2 ticks later
            maxDelay.set(Math.max(maxDelay.get(), thisDelay));
            if (this.inventory == null|| gameGrid == null) return;
            int taskID = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gameOverTriggered|| gameGrid == null) return;
                    if (lastPlacedSlot.get() != -1) {
                    restoreTile(lastPlacedSlot.get(), actualFloor+1);
                }
                inventory.setItem(slot, createCustomItem(Material.DRAGON_HEAD, text("dragon-descent.sweep"), 1));
                if (SoundHelper.getSoundSafely("entity.ender_dragon.flap", player) != null)
                    player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, SoundCategory.MASTER, 1.0f, 1.0f);
    
                if (slot == playerX) {
                    triggerGameOver();
                    return;
                }
                int restoreTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!gameOverTriggered&& gameGrid != null) {
                        if (isBrownColumn) {
                            inventory.setItem(slot, createCustomItem(Material.AIR, "§r", 1));
                        } else {
                            restoreTile(slot, actualFloor+1);
                        }
                            if (tilesToRestore.decrementAndGet() == 0) {
                            moveLocked = false;
                        }
                    }
                }, 5L).getTaskId();
                taskIDs.add(restoreTask);
    
                lastPlacedSlot.set(slot);
    
            }, thisDelay).getTaskId();
    
            taskIDs.add(taskID);
        }
    
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!gameOver) {
                moveLocked = false;
            }
        }, numColumns * 3L);
    
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!gameOverTriggered) {
                int lastSlot = lastPlacedSlot.get();
                if (lastSlot != -1) {
                    ItemStack item = inventory.getItem(lastSlot);
                    if (item != null && item.getType() == Material.DRAGON_HEAD) {
                        // Check if it's brown or not
                        int colOfSlot = lastSlot % 9;
                        boolean isBrownHere = (colOfSlot == middleCol && (numColumns % 2 == 0));
    
                        if (isBrownHere) {
                            inventory.setItem(lastSlot, createCustomItem(Material.AIR, "§r", 1));
                        } else {
                            restoreTile(lastSlot, actualFloor+1);
                        }
                    }
                }
            }
        }, maxDelay.get() + 10L);
    
        // If we already know it's gameOver, do it right now
        if (gameOver) {
            triggerGameOver();
        }
    }
    
    private void triggerGameOver() {
        if (gameOverTriggered) return; // Prevent multiple triggers
    
        gameOverTriggered = true;
        moveLocked = true;
        settleBudget(org.nc.nccasino.budget.Money.ZERO);
        endStake(0);
    
        // Cancel all scheduled tasks
        for (int taskID : taskIDs) {
            Bukkit.getScheduler().cancelTask(taskID);
        }
        taskIDs.clear();
    
        // Set dragon head where the player is
        inventory.setItem(playerX, createCustomItem(Material.DRAGON_HEAD, text("dragon-descent.got-you"), 1));
        
        server.applyLoseEffects(player);

        // Delay reset slightly to let player see the result
        Bukkit.getScheduler().runTaskLater(plugin, this::resetGame, 30L); // 60 ticks = 3 seconds
    }
    
    @Override
    protected void handleClientSpecificClick(int slot, Player player, InventoryClickEvent event) {
        event.setCancelled(true);
        if (moveLocked|| cashOutTriggered||shiftlock) {
            return;
        }
    
        if (bettingEnabled) {
            if (slot == 4) {
                if(!betStack.isEmpty()){
                    if (SoundHelper.getSoundSafely("entity.ender_dragon.ambient", player) != null)
                        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_AMBIENT, SoundCategory.MASTER, 0.6f, 1.0f);
                    if (!ensureBudgetCoversNextFloor(0)) {
                        return;
                    }
                    setupGame();
                }
                else {
                    switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                        case STANDARD:
                            player.sendMessage(text("dragon-descent.invalid-action"));
                            break;
                        case VERBOSE:
                            player.sendMessage(text("dragon-descent.no-bet"));
                            break;
                        case NONE:
                            break;
                    }
                    if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
                }
                return;
            }
            else if (slot==3){
                if (SoundHelper.getSoundSafely("entity.ender_dragon.hurt", player) != null)
                player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_HURT, SoundCategory.MASTER, 1.0f, 1.0f); 
            }
            else if (slot==5){
                Random random = new Random();
                float randomPitch = 0.5f + (random.nextFloat() * 1.5f);
                if (SoundHelper.getSoundSafely("entity.player.burp", player) != null)
                        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, SoundCategory.MASTER, 1.0f, randomPitch); 
            }
            handleGameSettingClick(slot);
            return;
        }

        if (gameGrid == null) {
            return;
        }
    
        int floor = slot / 9;
        int col = slot % 9;
        int effectiveColumns = numColumns % 2 == 0 ? numColumns + 1 : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = numColumns % 2 == 0 ? (effectiveColumns / 2) + startCol : -1;
    
        if (col < startCol || col >= startCol + effectiveColumns) {
            return;
        }
        // Allow cashing out if the player is on a safe spot
        if (slot == playerX) {

            if (!moveLocked && !cashOutTriggered && !playerLost) {
                moveLocked=true;
                cashOut();
            }
                return;
        }
    
        if (col == middleCol) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(text("dragon-descent.invalid-action-capitalized"));
                break;
                case VERBOSE:
                    player.sendMessage(text("dragon-descent.zone-unavailable"));
                    break;
                case NONE:
                    break;
            }
            return;
        }
    
        int gridCol = col - startCol;
                // Skip brown column (unplayable)
        if (numColumns % 2 == 0) {
            if (col == middleCol&& slot != playerX) return; // Don't allow clicks on brown column
            if (col > middleCol) gridCol--; // Adjust index to ignore the brown column
        }
        
        // Prevent index out of bounds
        if (gridCol < 0 || gridCol >= numColumns) return;
        final int safeGridCol = gridCol; // Create a final copy

        if (floor == (currentFloor - displayOffset)) {
            // This floor's move was already made and its row revealed: on the
            // last floor, or before the move was counted, another click here
            // used to be counted as one more cleared floor.
            if (!moveGate.allows(currentFloor)) {
                return;
            }
            // The grid was fixed when the descent started, but the reveal is
            // the player-visible moment a result becomes known. Deny here,
            // before that reveal, if the dealer could not cover the pot
            // clearing this floor would create.
            if (!ensureBudgetCoversNextFloor(floorsCleared)) {
                return;
            }
            moveGate.accept(currentFloor);
            moveLocked = true;
            revealRow(floor);
            if(this.inventory == null||gameGrid==null) return;
            boolean gameOver = (gameGrid[displayOffset + floor - 1][safeGridCol] == 0);
            if (gameOver) playerLost = true;
            pendingMoveSafe = !gameOver;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if(this.inventory == null) return;
                if (SoundHelper.getSoundSafely("block.cave_vines.step", player) != null)
                    player.playSound(player.getLocation(), Sound.BLOCK_CAVE_VINES_STEP, SoundCategory.MASTER, 1.0f, 1.0f);
                inventory.setItem(playerX, createCustomItem(Material.VINE, text("dragon-descent.safe"), 1));
                playerX = slot;
                if (gameGrid[displayOffset + floor - 1][safeGridCol] == 1) {
                    floorsCleared++; // Move this BEFORE updatePlayerHead
                }
                pendingMoveSafe = null;
                updatePlayerHead();
        
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    animateDragonSweep(floor, gameOver);
                }, 10L);
        
                if (gameOver) {
                    renameAllExcept(playerX, text("dragon-descent.oof"));
                } else {
                    if (currentFloor == numRows) {
                        renameAllExcept(playerX, text("dragon-descent.yay"));
                        moveLocked = true; 
                        int taskID =Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        cashOut(); // Auto cash-out if at last floor
                    }, 40L).getTaskId();
                    taskIDs.add(taskID);
                    } else if (floor == 5) { // Reached last visible row
                        shiftlock=true;
                        Bukkit.getScheduler().runTaskLater(plugin, this::shiftDisplayUp, 60L); // 1.5s delay before shifting
                    } else {
                        setNextClickableRow(currentFloor+1);
                        currentFloor++;
                    }
                }
            }, 10L);
        }
    }

    private double calculatePayoutMultiplier() {
        if (floorsCleared <= 0) return 1.0;
        
        double probability = 1.0;
        for (int i = 0; i < floorsCleared; i++) {
            probability *= (double) numSafeSpots / numColumns;
        }
        return 0.99 / probability; // 1% house edge
    }
    
    
    private double applyProbabilisticRounding(double value, Player player) {
        return MoneyHelper.probabilisticItemUnits(
            value, java.util.concurrent.ThreadLocalRandom.current().nextDouble());
    }
    private void setNextClickableRow(int nextFloor) {
        if (nextFloor > numRows) return; // Prevent out-of-bounds
    
        int effectiveColumns = numColumns % 2 == 0 ? numColumns + 1 : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = numColumns % 2 == 0 ? (effectiveColumns / 2) + startCol : -1;
        int rowStart = (nextFloor - displayOffset) * 9;
    
        for (int col = 0; col < 9; col++) {
            int slot = rowStart + col;
            int gridCol = col - startCol;
            
            if (numColumns % 2 == 0) {
                if (col == middleCol) continue; // Skip brown column
                if (col > middleCol) gridCol--; // Adjust for removed brown column
            }

            if (gridCol >= 0 && gridCol < numColumns) {
                ItemStack item = inventory.getItem(slot);
                if (item != null) {
                    Material material = item.getType(); // Keep material
                    inventory.setItem(slot, createCustomItem(material, text("dragon-descent.click-move"), 1));
                }
            }
        }
    }
    
    private void renameAllExcept(int excludeSlot, String newName) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (slot == excludeSlot) continue; // Skip the excluded slot
    
            ItemStack item = inventory.getItem(slot);
            if (item != null && item.getType() != Material.AIR) {
                ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    meta.setDisplayName(newName);
                    item.setItemMeta(meta);
                    inventory.setItem(slot, item);
                }
            }
        }
    }
    
    private void shiftDisplayUp() {
               if (gameGrid == null ) {
        return;
    }
        if (displayOffset + 5 >= numRows) return;
    
        moveLocked = true; 
        long delayPerStep = 10L; // Ticks between each mini‐step
        for (int step = 1; step <= 5; step++) {
            final int currentStep = step;
    
                int taskID = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (gameGrid == null) return; 

    
                // 1) Shift each row up by 1 (row i+1 ⇒ row i)
                for (int i = 0; i < 5; i++) {  // rows 0..4 in the inventory “board” area
                    for (int col = 0; col < 9; col++) {
                        int fromSlot = ((i + 1) * 9) + col; // row i+1
                        int toSlot   = (i * 9) + col;       // row i
                        inventory.setItem(toSlot, inventory.getItem(fromSlot));
                    }
                }
                int playerRow = playerX / 9;
                if (playerRow >= 1 && playerRow <= 5) {
                    // If player is anywhere from row1..row5, shift them up by 1 row
                    int oldSlot = playerX;
                    int oldCol = oldSlot % 9;
                    int newRow = playerRow - 1;
                    int newSlot = (newRow * 9) + oldCol;
                    if (playerRow == currentStep) {
                        inventory.setItem(oldSlot, null); // clear old
                        playerX = newSlot;
                        playerX-=36;
                    }
                }
    
                displayOffset++;

                fillRowWithFloor(5, displayOffset + 4); 
                if (currentStep == 5) {
                    currentFloor = displayOffset + 1;
                    setNextClickableRow(currentFloor);
                    moveLocked = false;
                    shiftlock=false;
                }
    
            }, delayPerStep * step).getTaskId();
                    taskIDs.add(taskID);

        }
    }
    
    private void fillRowWithFloor(int row, int floorIndex) {
          if (gameGrid == null ) {
        return;
    }
        int rowStart = row * 9;
        int effectiveColumns = (numColumns % 2 == 0) ? (numColumns + 1) : numColumns;
        int startCol = (9 - effectiveColumns) / 2;
        int middleCol = (numColumns % 2 == 0) ? (effectiveColumns / 2) + startCol : -1;
    
        // If we’re out of floors, fill with white
        if (floorIndex >= numRows) {
            for (int col = 0; col < 9; col++) {
                inventory.setItem(rowStart + col,
                    createCustomItem(Material.WHITE_STAINED_GLASS_PANE, "§r", 1));
            }
            return;
        }
    
        // Otherwise, fill row from the specified floor in gameGrid
        for (int col = 0; col < 9; col++) {
            int slot = rowStart + col;
    
            // Non-playable columns => white glass
            if (col < startCol || col >= startCol + effectiveColumns) {
                inventory.setItem(slot, createCustomItem(Material.WHITE_STAINED_GLASS_PANE,
                                                         "§r", 1));
                continue;
            }
    
            // Middle col if even => brown
            if (col == middleCol) {
                inventory.setItem(slot, createCustomItem(Material.BROWN_STAINED_GLASS_PANE,
                                                         "§r", 1));
                continue;
            }
    
            // Convert to gameGrid col
            int gridCol = col - startCol;
            if (numColumns % 2 == 0 && col > middleCol) {
                gridCol--;
            }
    
            if (gridCol < 0 || gridCol >= numColumns) {
                // Safety check
                inventory.setItem(slot, createCustomItem(Material.WHITE_STAINED_GLASS_PANE,
                                                         "§r", 1));
            } else {
                boolean isSafe = (gameGrid[floorIndex][gridCol] == 1);
                if (isSafe) {
                    inventory.setItem(slot, createCustomItem(Material.BLACK_STAINED_GLASS_PANE,
                                                             "§r", 1));
                } else {
                    inventory.setItem(slot, createCustomItem(Material.BLACK_STAINED_GLASS_PANE,
                                                             "§r", 1));
                }
            }
        }
    }

    private void cashOut() {
        if (cashOutTriggered) return;
        cashOutTriggered = true;
        moveLocked = true;
        double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
        double payoutMultiplier = calculatePayoutMultiplier();
		CurrencyProvider provider = (plugin.getCurrencyManager() != null) ? plugin.getCurrencyManager().getProvider(internalName) : null;
		boolean isVault = provider != null && provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider;

		if (isVault) {
			java.math.BigDecimal betAmount = MoneyHelper.clampNonNegative(MoneyHelper.bd(totalBet));
			java.math.BigDecimal winningsBD = betAmount.multiply(MoneyHelper.bd(payoutMultiplier));

			// The dealer's books close here, before delivery, on the exact
			// amount that will actually be deposited -- Vault's fractional
			// currency has no separate rounding step to disagree with.
			settleBudget(org.nc.nccasino.budget.Money.of(winningsBD));
			endStake(MoneyHelper.toVaultDouble(winningsBD));

			double winningsDouble = MoneyHelper.toVaultDouble(winningsBD);
			double profitDouble = MoneyHelper.toVaultDouble(winningsBD.subtract(betAmount));

			server.sendPayoutMessage(player, winningsDouble, true, profitDouble);

			if (winningsBD.compareTo(java.math.BigDecimal.ZERO) > 0) {
				// The dealer's books already closed above (settleBudget) --
				// deposit()'s boolean return must not be ignored, or a failed
				// delivery here would leave the dealer settled while the
				// player received nothing and no durable obligation exists.
				boolean delivered = ((VaultCurrencyProvider) provider).deposit(player, internalName, winningsBD);
				if (delivered) {
					server.applyWinEffects(player);
				} else {
					Material currencyMaterial = plugin.getCurrency(internalName);
					PendingPayout pending = PendingPayout.create(
						player.getUniqueId(),
						"Dragon Descent",
						internalName,
						currencyMode,
						currencyMaterial != null ? currencyMaterial.name() : null,
						currencyName,
						winningsDouble,
						PayoutMessages.committedResultContext("Dragon Descent")
					);
					boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(pending) || plugin.getPendingPayoutStore().isHeld(pending));
					if (!persisted) {
						plugin.getLogger().severe("[NCCasino] Dragon Descent payout of " + winningsDouble
							+ " for " + player.getUniqueId() + " failed to deliver AND was refused by the pending payout store"
							+ " (not recorded) -- requires manual reconciliation.");
					}
				}
			}
		} else {
			// Decide the final item-currency payout exactly once, before the
			// dealer settles, so settlement, delivery and the player-facing
			// message all share the same rounded amount instead of the
			// ledger settling on the raw fractional value while delivery
			// independently re-rounds.
			double winnings = applyProbabilisticRounding(totalBet * payoutMultiplier, player);
			settleBudget(org.nc.nccasino.budget.Money.of(winnings));
			endStake(winnings);
			// Notify the player
			server.sendPayoutMessage(player, winnings, true, (winnings - totalBet));
		
			if (winnings > 0) {
				creditPlayer(player, winnings);
				server.applyWinEffects(player);
			}
		}
        
        playerLost=true;

        Bukkit.getScheduler().runTaskLater(plugin, this::resetGame, 40L);
    }

    private void resetGame() {
        // A reset scheduled before the player left must not run: its Rebet would
        // take a stake into a session that nothing settles any more.
        if (!mayReset(this.inventory != null, sessionResolved, isRetired())) {
            return;
        }
        // Cancel all delayed tasks to prevent conflicts
        for (int taskID : taskIDs) {
            Bukkit.getScheduler().cancelTask(taskID);
        }
        taskIDs.clear();
        floorsCleared=0;
        moveGate.reset();
        playerLost=false;
        gameOverTriggered = false; // Reset game state
        moveLocked = false;
        displayOffset = 0;
        currentFloor = 1;
        playerX = 4;
        gameGrid = null; // Clear old game grid safely
        bettingEnabled = true;
        double totalRebetAmount = betStack.stream().mapToDouble(Double::doubleValue).sum();

        if (rebetEnabled && totalRebetAmount > 0) {
            if (hasEnoughWager(player, totalRebetAmount)) {
                // Deduct the total amount needed for rebet
                int rebetUnits = org.nc.nccasino.currency.MoneyHelper.toWagerUnits(totalRebetAmount);
                boolean removed = rebetUnits > 0 && tryRemoveCurrencyFromInventory(player, rebetUnits);
				if (!removed) {
					player.sendMessage(text("dragon-descent.rebet-reset"));
					betStack.clear();
					initializeUI(true, true,rebetEnabled,40,53);
					setupPregame();
					return;
				}
                switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                    case STANDARD:
                    case VERBOSE:
                        player.sendMessage(text(
                            "dragon-descent.rebet-placed",
                            "amount",
                            plugin.formatWagerDisplay(currencyMode, currencyName, totalRebetAmount)
                        ));
                        break;
                    case NONE:
                        break;
                }
            } else {
                // Not enough funds for rebet, clear the bet stack
                player.sendMessage(text("dragon-descent.rebet-reset"));
                betStack.clear();
            }
        } else {
            betStack.clear(); // If rebet is off, clear the stack.
        }

        initializeUI(true, true,rebetEnabled,40,53);
        setupPregame();
    }

    static boolean mayReset(boolean hasInventory, boolean sessionResolved, boolean retired) {
        return hasInventory && !sessionResolved && !retired;
    }

    @Override
    protected void handleClientInventoryClose() {
        // Defer one tick so PlayerQuitEvent can claim a true disconnect or
        // kick first. If the player remains online, this is a normal GUI
        // close and its refund/cash-out is completed immediately.
        UUID playerId = player.getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!SessionRegistry.isRegistered(playerId, this)) {
                return;
            }
            if (!player.isOnline()) {
                ExitReason reason = SessionRegistry.consumeQuitReason(playerId);
                SessionRegistry.terminatePlayerSession(playerId, reason);
                return;
            }

            SessionRegistry.unregister(playerId, this);
            sessionResolved = true;
            if (!bettingEnabled && !playerLost) {
                // A safe step clicked just before closing is already decided; count it,
                // as a disconnect does, before its animation would have.
                if (Boolean.TRUE.equals(pendingMoveSafe)) {
                    floorsCleared++;
                }
                pendingMoveSafe = null;
                cashOut();
            } else if (bettingEnabled && !betStack.isEmpty()) {
                undoAllBets();
            }
            server.removeClient(playerId);
        });
    }

    /**
     * Authoritative disconnect/kick resolution, reached via SessionRegistry.
     */
    @Override
    public void onSessionTerminated(UUID terminatedPlayerId, ExitReason reason) {
        if (sessionResolved) {
            return; // already resolved through another path
        }
        sessionResolved = true;

        switch (GameTerminationPolicy.dragon(reason, bettingEnabled, playerLost)) {
        case REFUND:
            if (!betStack.isEmpty()) {
                undoAllBets();
            }
            break;
        case CASH_OUT:
            resolveMidGameDisconnect(terminatedPlayerId, reason);
            break;
        case NO_ACTION:
        case FORFEIT:
            break;
        default:
            throw new IllegalStateException("Unexpected Dragon Descent termination action");
            // playerLost already true: already resolved through normal
            // play — either cashed out or the dragon already got them.
        }
        // KICKED: forfeit unconditionally regardless of phase — no refund,
        // no cash-out.

        // Safety net: releases any reservation a path above did not already
        // settle. A no-op wherever the round already settled explicitly,
        // since settleBudget clears the commitment the first time it runs.
        settleBudget(org.nc.nccasino.budget.Money.ZERO);
        StakeLedger.endAll(plugin, terminatedPlayerId, internalName, 0);

        betStack.clear();

        for (int taskId : taskIDs) {
            Bukkit.getScheduler().cancelTask(taskId);
        }
        taskIDs.clear();

        server.removeClient(terminatedPlayerId);
    }

    /**
     * Cashes out the player's current position (bet x multiplier for
     * floorsCleared, finishing the tally of an in-flight accepted move if
     * one hadn't been applied yet) as a durable pending payout for delivery
     * on reconnect. This deliberately never attempts a direct credit here:
     * whether the Player object is still safely usable at the exact moment
     * this runs isn't reliably knowable, so risking a lost payout for
     * slightly faster delivery isn't an acceptable trade.
     */
    private void resolveMidGameDisconnect(UUID terminatedPlayerId, ExitReason reason) {
        if (Boolean.TRUE.equals(pendingMoveSafe)) {
            floorsCleared++;
        }
        pendingMoveSafe = null;

        double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
        double winnings = totalBet * calculatePayoutMultiplier();
        settleBudget(org.nc.nccasino.budget.Money.of(Math.max(0.0, winnings)));
        endStake(Math.max(0.0, winnings));
        if (winnings <= 0) {
            return;
        }

        Material currencyMaterial = plugin.getCurrency(internalName);
        PendingPayout payout = PendingPayout.create(
            terminatedPlayerId,
            "Dragon Descent",
            internalName,
            currencyMode,
            currencyMaterial != null ? currencyMaterial.name() : null,
            currencyName,
            winnings,
            PayoutMessages.endedMidGameContext(reason, "Dragon Descent")
        );

        boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(payout) || plugin.getPendingPayoutStore().isHeld(payout));
        if (!persisted) {
            // Only a refused record (id collision) lands here. A record
            // that merely failed to save is still held and retried, so
            // crediting it here as well would pay it twice. Direct
            // credit is the last resort for a refused record only.
            plugin.getLogger().warning("[NCCasino] Dragon Descent pending payout was refused (not recorded) for "
                + terminatedPlayerId + "; attempting direct credit instead.");
            if (player != null) {
                creditPlayer(player, winnings);
            }
        }
    }

    @Override
    public void onServerUpdate(String eventType, Object data) {
        throw new UnsupportedOperationException("Unimplemented method 'onServerUpdate'");
    }

    private String text(String key, Object... placeholders) {
        return plugin.getLocalization().text(player, key, placeholders);
    }

}
