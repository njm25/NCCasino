package org.nc.nccasino.entities;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.ChipSlots;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.CurrencyProvider;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

import java.util.*;
import java.util.stream.Collectors;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.payout.OverflowBankService;
import org.nc.nccasino.payout.WagerGate;
import org.nc.nccasino.payout.WagerFunding;
import org.nc.nccasino.payout.ItemDeliveryOutcome;
import org.nc.nccasino.payout.UnsettledPayouts;

public abstract class Client extends DealerInventory {

    protected final Server server;
    protected final Player player;
    protected final Nccasino plugin;
    public final String internalName;
    /** Resolved once at init; use for formatWagerDisplay / getChipDisplayName to avoid config read per call. */
    protected final CurrencyMode currencyMode;
    protected final String currencyName;

    protected final Deque<Double> betStack = new ArrayDeque<>();
    public boolean rebetEnabled = false;
    protected double selectedWager = 0.0;
    protected final Map<Integer, Double> chipValues = new LinkedHashMap<>();
    protected boolean bettingEnabled = false;
    protected boolean rebetSwitch = false;
    protected boolean betSlip = false; 
    protected int bettingPaperSlot=53;
    protected int rebetSlot=44;
    /**
     * Set once this client has been removed from its table. Its window can
     * stay open for a tick after that (a dealer rebuilt by /ncc reload closes
     * windows on the next tick), and a click in that gap must not place a bet
     * on a table that has already settled and let go of this player.
     */
    private boolean retired = false;

    public Client(Server server, Player player, String title,
                  Nccasino plugin, String internalName)
    {
        super(player.getUniqueId(), 54, title);
        this.server = server;
        this.player = player;
        this.plugin = plugin;
        this.internalName = internalName;
        this.currencyMode = plugin.getCurrencyMode(internalName);
        this.currencyName = plugin.getCurrencyName(internalName);

        // Load chip values from config so we can replicate Mines logic
        loadChipValuesFromConfig();

        // Register event listener & set up the 'betting row' 
        registerListener();
    }
    public Player getPlayer(){
        return player;
    }
    public void initializeUI(boolean rebetSwitch, boolean betSlip,boolean deafultRebet) {
        this.betSlip=betSlip;
        setupBettingRow(rebetSwitch, betSlip, deafultRebet);
    }

    public void initializeUI(boolean rebetSwitch, boolean betSlip,boolean deafultRebet,int paperSlot,int rebetSlot) {
        bettingPaperSlot=paperSlot;
        this.rebetSlot=rebetSlot;
        this.betSlip=betSlip;
        setupBettingRow(rebetSwitch, betSlip, deafultRebet);
    }

    private void loadChipValuesFromConfig() {
        List<Double> configuredValues = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            configuredValues.add(plugin.getChipValue(internalName, i));
        }
        chipValues.putAll(ChipSlots.assign(configuredValues));
    }


    private void setupBettingRow(Boolean rebetSwitch, boolean betSlip,boolean defaultRebet) {
        bettingEnabled = true;
        // 1) Build the chips (slots 47..51)
        rebetEnabled = defaultRebet; 
        this.rebetSwitch = rebetSwitch;
        for (Map.Entry<Integer, Double> entry : chipValues.entrySet()) {
            int chipSlot = entry.getKey();
            double chipVal = entry.getValue();
            String chipName = plugin.getChipDisplayName(currencyMode, currencyName, chipVal);
            if (chipVal == selectedWager) {
                inventory.setItem(chipSlot, createEnchantedItem(getCurrencyMaterial(), chipName, (int) chipVal));
            } else {
                inventory.setItem(chipSlot, createCustomItem(getCurrencyMaterial(), chipName, (int) chipVal));
            }
        }
        if(betSlip){
            // 2) Paper in slot 53: "Click here to place bet"
            inventory.setItem(bettingPaperSlot, createCustomItem(
                Material.PAPER,
                plugin.getLocalization().text(player, "betting.place-bet"),
                1
            ));
        }
        if(rebetSwitch){
        // 2) Paper in slot 53: "Click here to place bet"
        // 3) Rebet: slot 44
        Material rebetMat = rebetEnabled ? Material.GREEN_WOOL : Material.RED_WOOL;
        String rebetName = plugin.getLocalization().text(
            player,
            rebetEnabled ? "betting.rebet-on" : "betting.rebet-off"
        );
        inventory.setItem(rebetSlot, createCustomItem(rebetMat, rebetName, 1));
        }
        // 4) Undo All: slot 45
        inventory.setItem(45, createCustomItem(
            Material.BARRIER,
            plugin.getLocalization().text(player, "betting.undo-all"),
            1
        ));

        // 5) Undo Last: slot 46
        inventory.setItem(46, createCustomItem(
            Material.WIND_CHARGE,
            plugin.getLocalization().text(player, "betting.undo-last"),
            1
        ));

        // 6) All In: slot 52
        inventory.setItem(
            52,
            createCustomItem(
                Material.SNIFFER_EGG,
                plugin.getLocalization().text(player, "betting.all-in"),
                1
            )
        );

        // If we had any existing bets, update the lore on slot 53
        double curr = betStack.stream().mapToDouble(Double::doubleValue).sum();
        if (curr > 0) {
            updateBetLore(bettingPaperSlot, curr);
        }
    }

    public void onServerStateChange(Server.SessionState oldState, Server.SessionState newState) {
        // Do nothing by default
    }


    @Override
    public void handleClick(int slot, Player clicker, InventoryClickEvent event) {
        if (retired || !clicker.getUniqueId().equals(player.getUniqueId())) return;

        // If it's one of the bet slots (chips, rebet, etc.), handle it:
        if (bettingEnabled && isBetSlot(slot)) {
            handleBet(slot, clicker, event);
        } else {
            // Otherwise, let game-specific logic handle it
            handleClientSpecificClick(slot, clicker, event);
        }
    }

    protected boolean isBetSlot(int slot) {
        int start = 45;
        int end = 52;
        return (slot >= start && slot <= end) || (slot==bettingPaperSlot && betSlip) || (slot==rebetSlot && rebetSwitch); // This covers rebet(44), chips(47-51), all in(52), place bet(53), etc.
    }

    protected void handleBet(int slot, Player player, InventoryClickEvent event) {
        event.setCancelled(true);
 
        // Handle Wager & All In Selection
        if (slot >= 47 && slot <= 52) {
            updateSelectedWager(slot);
            return;
        }
        // Rebet
        if (slot == rebetSlot && rebetSwitch) {
            toggleRebet();
            updateRebetToggle(slot);
            return;
        }

        // Undo all 
        if (slot == 45) {
            undoAllBets();
            updateBetLore(bettingPaperSlot, 0);
            return;
        }

        // Undo last
        if (slot == 46) {
            undoLastBet();
            double currBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
            updateBetLore(bettingPaperSlot, currBet);
            return;
        }

        // All In
        if (slot == 52) {
            placeAllInBet();
            double totalBet = betStack.stream().mapToDouble(Double::doubleValue).sum();
            updateBetLore(bettingPaperSlot, totalBet);
            return;
        }

        // Chips: 47..51
        if (ChipSlots.isChipSlot(slot)) {
            playDefaultSound(player);
            double val = chipValues.getOrDefault(slot, 0.0);
            if (val <= 0) return;
            // Mark it as selected
            selectedWager = val;

            // Re-enchant the clicked chip, revert others
            for (Map.Entry<Integer, Double> entry : chipValues.entrySet()) {
                int chipSlot = entry.getKey();
                double chipValue = entry.getValue();
                String chipName = plugin.getChipDisplayName(currencyMode, currencyName, chipValue);
                inventory.setItem(
                    chipSlot,
                    chipSlot == slot
                        ? createEnchantedItem(getCurrencyMaterial(), chipName, (int) chipValue)
                        : createCustomItem(getCurrencyMaterial(), chipName, (int) chipValue)
                );
            }
            return;
        }

        // slot == 53 => "Click here to place bet"
        if (slot == bettingPaperSlot) {
            handleBetPlacement();
            double total = betStack.stream().mapToDouble(Double::doubleValue).sum();
            updateBetLore(bettingPaperSlot, total);
        }

   
    }

    protected abstract void handleClientSpecificClick(int slot, Player player, InventoryClickEvent event);


    protected void handleBetPlacement() {
        // Check if user is holding the currency item
        ItemStack heldItem = player.getItemOnCursor();
        double wagerAmount = 0;
        boolean usedHeldItem = false;

        boolean isCurrencyItem = false;
		if (heldItem != null) {
			isCurrencyItem = isWagerableCurrencyItem(heldItem);
		}

        if (isCurrencyItem && heldItem != null) {
            wagerAmount = heldItem.getAmount();
            usedHeldItem = true;
        } else {
            wagerAmount = selectedWager; 
        }

        if (selectedWager <= 0 && !usedHeldItem) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(plugin.getLocalization().text(player, "errors.invalid-option"));
                    break;
                case VERBOSE:
                    player.sendMessage(plugin.getLocalization().text(player, "betting.select-wager"));
                    break;
                case NONE:
                    break;
            }
            if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }
        if (!hasEnoughWager(player, selectedWager) && !usedHeldItem) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(plugin.getLocalization().text(player, "errors.invalid-option"));
                    break;
                case VERBOSE:
                    player.sendMessage(plugin.getLocalization().text(player, "betting.insufficient-funds"));
                    break;
                case NONE:
                    break;
            }
            if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }

        if (wagerAmount <= 0) {
            // Possibly send a message to the user "Invalid action" or "Select a wager first."
            return;
        }

        // Remove currency from inventory or from cursor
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
            int units = MoneyHelper.toWagerUnits(wagerAmount);
            boolean removed = units > 0 && tryRemoveCurrencyFromInventory(player, units);
			if (!removed) {
				// The bank gate already said why; don't add "not enough" on top.
				switch (WagerGate.refusedLastCheck(player) ? org.nc.nccasino.helpers.Preferences.MessageSetting.NONE : plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
					case STANDARD:
					case VERBOSE:
						player.sendMessage(plugin.getLocalization().text(player, "betting.insufficient-funds"));
						break;
					case NONE:
						break;
				}
				return;
			}
        }
        if (SoundHelper.getSoundSafely("item.armor.equip_chain", player) != null)player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_CHAIN, SoundCategory.MASTER, 1.0f, 1.0f);
        betStack.push(wagerAmount);
    }

    protected void placeAllInBet() {
        int count = getTotalCurrency(player);

        if (count <= 0) {
            // Possibly message "No currency"
            return;
        }

        // Remove them from inventory
        boolean removed = tryRemoveCurrencyFromInventory(player, count);
		if (!removed) {
			return;
		}

        // push onto bet stack
        betStack.push((double) count);
    }

    protected void undoLastBet() {
        if (betStack.isEmpty()) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(plugin.getLocalization().text(player, "errors.invalid-option"));
                    break;
                case VERBOSE:
                    player.sendMessage(plugin.getLocalization().text(player, "betting.nothing-to-undo"));
                    break;
                case NONE:
                    break;
            }
            if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }
        if (SoundHelper.getSoundSafely("ui.toast.in", player) != null)
            player.playSound(player.getLocation(), Sound.UI_TOAST_IN, 3f, 1.0f);
        if (SoundHelper.getSoundSafely("ui.toast.out", player) != null)
            player.playSound(player.getLocation(), Sound.UI_TOAST_OUT, 3f, 1.0f);
        if (!betStack.isEmpty()) {
            double last = betStack.pop();
            refundCurrency(player, (int) last);
        }
    }

    protected void undoAllBets() {
        if (betStack.isEmpty()) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(plugin.getLocalization().text(player, "errors.invalid-option"));
                    break;
                case VERBOSE:
                    player.sendMessage(plugin.getLocalization().text(player, "betting.nothing-to-undo"));
                    break;
                case NONE:
                    break;
            }
            if (SoundHelper.getSoundSafely("entity.villager.no", player) != null)
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            return;
        }
        if (SoundHelper.getSoundSafely("entity.villager.work_cartographer", player) != null)
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER, 1.0f, 1.0f);
        while (!betStack.isEmpty()) {
            double b = betStack.pop();
            refundCurrency(player, (int) b);
        }
    }

    protected void toggleRebet() {
        if (SoundHelper.getSoundSafely("ui.button.click", player) != null)
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 1.0f, 1.0f);
        rebetEnabled = !rebetEnabled;
    }

    protected void updateRebetToggle(int index) {
        Material rebetMat = rebetEnabled ? Material.GREEN_WOOL : Material.RED_WOOL;
        String rebetName = plugin.getLocalization().text(
            player,
            rebetEnabled ? "betting.rebet-on" : "betting.rebet-off"
        );
        inventory.setItem(index, createCustomItem(rebetMat, rebetName, 1));
        player.updateInventory();
    }

    protected static String formatCurrencyName(String entityName) {
        return Arrays.stream(entityName.toLowerCase(java.util.Locale.ROOT).replace("_", " ").split(" "))
                     .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1))
                     .collect(Collectors.joining(" "));
    }

    
    protected void setCardItem(int slot, Card card) {
        Material material = (card.getSuit() == Suit.HEARTS || card.getSuit() == Suit.DIAMONDS) 
                            ? Material.RED_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE;
        ItemStack cardItem = new ItemStack(material, getCardValueStackSize(card));
        ItemMeta meta = cardItem.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(plugin.getLocalization().text(
                player,
                "cards.name",
                "rank",
                plugin.getLocalization().text(
                    player,
                    "cards.ranks." + card.getRank().name().toLowerCase(Locale.ROOT)
                ),
                "suit",
                plugin.getLocalization().text(
                    player,
                    "cards.suits." + card.getSuit().name().toLowerCase(Locale.ROOT)
                )
            ));
            cardItem.setItemMeta(meta);
        }
        inventory.setItem(slot, cardItem);
    }

    protected void applyStaticEnchantment(int[] slots, Material material, String message) {
        for (int slot : slots) {
            ItemStack item = new ItemStack(material);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                meta.setDisplayName(message);
                meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true);
                meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
                item.setItemMeta(meta);
            }
            inventory.setItem(slot, item);
        }
        player.updateInventory();
    }


    protected boolean hasEnoughWager(Player player, double amount) {
        int requiredAmount = MoneyHelper.toWagerUnits(amount);

        if (requiredAmount <= 0) {
            return false;
        }

        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
            return provider.has(player, internalName, requiredAmount);
        }

        return player.getInventory().containsAtLeast(new ItemStack(plugin.getCurrency(internalName)), requiredAmount);
    }

    
    protected void removeWagerFromInventory(Player player, double amount) {
        tryRemoveWagerFromInventory(player, amount);
    }

    protected boolean tryRemoveWagerFromInventory(Player player, double amount) {
        int requiredAmount = MoneyHelper.toWagerUnits(amount);
		if (requiredAmount <= 0) {
			return false;
		}

        return tryRemoveCurrencyFromInventory(player, requiredAmount);
    }

    
	protected void creditPlayer(Player player, double amount) {
		Material currencyMaterial = plugin.getCurrency(internalName);
		if (currencyMaterial == null) {
			player.sendMessage(plugin.getLocalization().text(player, "errors.currency-unavailable"));
			return;
		}

		CurrencyProvider provider = getCurrencyProvider();
		if (provider != null && provider.getMode() == org.nc.nccasino.currency.CurrencyMode.VAULT) {
			if (provider instanceof VaultCurrencyProvider vaultProvider) {
				java.math.BigDecimal payout = MoneyHelper.clampNonNegative(MoneyHelper.bd(amount));
				if (payout.compareTo(java.math.BigDecimal.ZERO) <= 0) {
					return;
				}
				// deposit()'s boolean return exists specifically so a caller
				// that owes this amount unconditionally must not treat a
				// false return as success -- queue it durably instead of
				// letting a failed Vault deposit silently vanish the money.
				boolean delivered = vaultProvider.deposit(player, internalName, payout);
				if (!delivered) {
					queueFailedDepositPayout(player.getUniqueId(), amount, currencyMaterial);
				}
				return;
			}
		}

		if (amount > Integer.MAX_VALUE && currencyMode == CurrencyMode.STANDARD) {
			// More than one int can count: hand it to the bank-backed delivery whole.
			reportOverflow(player, dropExcessItems(player, MoneyHelper.wholeItemUnits(amount), currencyMaterial));
			return;
		}
		int toGive = (int) amount;
		if (toGive <= 0) {
			return;
		}

		if (provider != null) {
			// STANDARD: keep existing "add then drop leftovers" behavior via provider.
			if (provider.getMode() == org.nc.nccasino.currency.CurrencyMode.STANDARD) {
				int before = provider.getBalance(player, internalName);
				provider.deposit(player, internalName, toGive);
				int after = provider.getBalance(player, internalName);

				int actuallyAdded = Math.max(0, after - before);
				int leftoverAmount = toGive - actuallyAdded;

				if (leftoverAmount > 0) {
					// The deposit is all or nothing, so leftoverAmount is the whole payout:
					// report what the delivery below actually dropped and banked.
					reportOverflow(player, dropExcessItems(player, leftoverAmount, currencyMaterial));
				}
				return;
			}

			// CUSTOM (or any non-STANDARD except VAULT): rely solely on the provider.
			boolean delivered = provider.deposit(player, internalName, toGive);
			if (!delivered) {
				queueFailedDepositPayout(player.getUniqueId(), toGive, currencyMaterial);
			}
			return;
		}

		// No provider: legacy material-only behavior.
		int fullStacks = toGive / 64;
		int remainder = toGive % 64;
		int totalLeftoverAmount = 0;
		HashMap<Integer, ItemStack> leftover;
	
		// Try adding full stacks
		for (int i = 0; i < fullStacks; i++) {
			ItemStack stack = new ItemStack(currencyMaterial, 64);
			leftover = player.getInventory().addItem(stack);
			if (!leftover.isEmpty()) {
				totalLeftoverAmount += leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
			}
		}
	
		// Try adding remainder
		if (remainder > 0) {
			ItemStack remainderStack = new ItemStack(currencyMaterial, remainder);
			leftover = player.getInventory().addItem(remainderStack);
			if (!leftover.isEmpty()) {
				totalLeftoverAmount += leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
			}
		}
	
		if (totalLeftoverAmount > 0) {
			switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
				case STANDARD:{
					player.sendMessage(plugin.getLocalization().text(
						player,
						"betting.inventory-full",
						"amount",
						plugin.formatWagerDisplay(currencyMode, currencyName, totalLeftoverAmount)
					));
	
					break;}
				case VERBOSE:{
					player.sendMessage(plugin.getLocalization().text(
						player,
						"betting.inventory-full",
						"amount",
						plugin.formatWagerDisplay(currencyMode, currencyName, totalLeftoverAmount)
					));
					break;     
				}
					case NONE:{
					break;
				}
			} 
			dropExcessItems(player, totalLeftoverAmount, currencyMaterial);
		}
    }
    
    private ItemDeliveryOutcome dropExcessItems(Player player, long amount, Material currencyMaterial) {
        if (amount <= 0 || currencyMaterial == null) {
            return null;
        }
        OverflowBankService bank = plugin.getOverflowBankService();
        if (bank == null) {
            retainUnsettledPayout(player, amount, currencyMaterial);
            return null;
        }
        // Deliver what fits, drop only within the configured cap, bank the
        // rest. Anything the bank could not record becomes a durable pending
        // payout -- never an uncapped drop, and never merely a log line.
        ItemDeliveryOutcome outcome = bank.deliver(
            player, new BankedCurrency(currencyMode, currencyMaterial.name(), currencyName), amount);
        if (!outcome.settled()) {
            retainUnsettledPayout(player, outcome.unsettled(), currencyMaterial);
        }
        return outcome;
    }

    /** Tells the player what of a payout did not fit: what was dropped, and what was banked. */
    private void reportOverflow(Player player, ItemDeliveryOutcome outcome) {
        if (outcome == null || plugin.getPreferences(player.getUniqueId()).getMessageSetting() == org.nc.nccasino.helpers.Preferences.MessageSetting.NONE) {
            return;
        }
        if (outcome.dropped() > 0) {
            player.sendMessage(plugin.getLocalization().text(player, "betting.inventory-full", "amount",
                plugin.formatWagerDisplay(currencyMode, currencyName, outcome.dropped())));
        }
        if (outcome.banked() > 0) {
            player.sendMessage(plugin.getLocalization().text(player, "payout.bank-reminder", "amount",
                plugin.formatWagerDisplay(currencyMode, currencyName, outcome.banked())));
        }
    }

    /**
     * Records a remainder that reached neither the player nor the bank as a
     * retryable obligation. The amount is by construction undelivered, so
     * retaining it cannot double-pay.
     */
    private void retainUnsettledPayout(Player player, long amount, Material currencyMaterial) {
        UnsettledPayouts.retain(
            plugin,
            player.getUniqueId(),
            resolveGameType(),
            internalName,
            currencyMode,
            currencyMaterial.name(),
            currencyName,
            amount);
    }

    /** The dealer's configured game, used to label a retained obligation. */
    private String resolveGameType() {
        String configured = plugin.getConfig().getString("dealers." + internalName + ".game");
        return configured == null ? "NCCasino" : configured;
    }

    /**
     * Durably queues a payout this player was owed but a live Vault/CUSTOM
     * provider deposit failed to deliver. Unlike {@link #retainUnsettledPayout}
     * (item currency, whole units only), this keeps the amount as a
     * fractional double -- Vault currency can be fractional, and truncating
     * it here would silently lose cents. The dealer must never be treated as
     * having settled this money while the player received nothing and no
     * durable obligation exists.
     */
    private void queueFailedDepositPayout(UUID playerId, double amount, Material currencyMaterial) {
        if (amount <= 0) {
            return;
        }
        if (plugin.getPendingPayoutStore() == null) {
            plugin.getLogger().severe("[NCCasino] " + resolveGameType() + " payout of " + amount
                + " for " + playerId + " failed to deliver and could not be durably retained"
                + " -- not recorded (refused by the pending payout store), requires manual reconciliation.");
            return;
        }
        org.nc.nccasino.payout.PendingPayout payout = org.nc.nccasino.payout.PendingPayout.create(
            playerId,
            resolveGameType(),
            internalName,
            currencyMode,
            currencyMaterial.name(),
            currencyName,
            amount,
            org.nc.nccasino.payout.PayoutMessages.committedResultContext(resolveGameType())
        );
        boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(payout) || plugin.getPendingPayoutStore().isHeld(payout));
        if (!persisted) {
            plugin.getLogger().severe("[NCCasino] " + resolveGameType() + " payout of " + amount
                + " for " + playerId + " failed to deliver AND was refused by the pending payout store (not recorded)"
                + " -- not recorded (refused by the pending payout store), requires manual reconciliation.");
        }
    }


    private int getCardValueStackSize(Card card) {
        Rank rank = card.getRank();
        return switch (rank) {
            case ACE -> 1;
            case TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE -> rank.ordinal() + 2;
            default -> 10;
        };
    }

    protected void reapplyPreviousBets(){

    }

    protected void updateSelectedWager(int slot) {
        boolean isAllIn = (slot == 52);
        selectedWager = isAllIn ? getTotalCurrency(player) : chipValues.getOrDefault(slot, 0.0);
        if (!isAllIn && selectedWager <= 0) return;

        if (isAllIn) {
            if (SoundHelper.getSoundSafely("entity.lightning_bolt.thunder", player) != null) {
                player.playSound(player.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.MASTER, 1.0f, 1.0f);
            }
        } else {
            if (SoundHelper.getSoundSafely("item.flintandsteel.use", player) != null) {
                player.playSound(player.getLocation(), Sound.ITEM_FLINTANDSTEEL_USE, SoundCategory.MASTER, 1.0f, 1.0f);
            }
        }

        // Loop through wager slots (chips & All In) to update enchantment
        for (Map.Entry<Integer, Double> entry : chipValues.entrySet()) {
            int chipSlot = entry.getKey();
            double chipValue = entry.getValue();
            String chipName = plugin.getChipDisplayName(currencyMode, currencyName, chipValue);
            inventory.setItem(
                chipSlot,
                chipSlot == slot
                    ? createEnchantedItem(getCurrencyMaterial(), chipName, (int) chipValue)
                    : createCustomItem(getCurrencyMaterial(), chipName, (int) chipValue)
            );
        }
        String allInName = isAllIn
            ? plugin.getLocalization().text(
                player,
                "betting.all-in-amount",
                "amount",
                plugin.formatWagerDisplay(currencyMode, currencyName, selectedWager)
            )
            : plugin.getLocalization().text(player, "betting.all-in");
        inventory.setItem(
            52,
            isAllIn
                ? createEnchantedItem(Material.SNIFFER_EGG, allInName, 1)
                : createCustomItem(Material.SNIFFER_EGG, allInName, 1)
        );
    }



    protected void updateBetLore(int slot, double totalBet) {
        ItemStack item = inventory.getItem(slot);
        if (item != null && item.hasItemMeta()) {
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (totalBet > 0) {
                    List<String> lore = new ArrayList<>();
                    lore.add(plugin.getLocalization().text(
                        player,
                        "betting.wager",
                        "amount",
                        plugin.formatWagerDisplay(currencyMode, currencyName, totalBet)
                    ));
                    meta.setLore(lore);
                } else {
                    meta.setLore(Collections.emptyList());
                }
                item.setItemMeta(meta);
            }
        }
    }

    protected boolean hasEnoughCurrency(Player player, int amount) {
        if (amount <= 0) return true;
        return getTotalCurrency(player) >= amount;
    }

    protected int getTotalCurrency(Player player) {
        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
            return provider.getBalance(player, internalName);
        }

        return org.nc.nccasino.currency.CurrencyItemRules.countPlain(
            player.getInventory().getContents(), getCurrencyMaterial());
    }

    protected void removeCurrencyFromInventory(Player player, int amount) {
        tryRemoveCurrencyFromInventory(player, amount);
    }

    protected boolean tryRemoveCurrencyFromInventory(Player player, int amount) {
        if (amount <= 0) return false;

        // Universal overflow-bank gate: any banked balance, in any currency,
        // blocks every new wager. Checked here -- the single point money
        // actually leaves the player -- so no betting path can bypass it.
        if (!WagerGate.allowsWager(plugin, player)) {
            return false;
        }

        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
			int withdrawn = provider.withdraw(player, internalName, amount);
			return withdrawn >= amount;
        }

        player.getInventory().removeItem(new ItemStack(getCurrencyMaterial(), amount));
        return true;
    }

    public void refundCurrency(Player player, int amount) {
        if (amount <= 0) return;

        StakeLedger.end(plugin, player.getUniqueId(), internalName, amount, amount);

        CurrencyProvider provider = getCurrencyProvider();
        ItemStack stack = null;

        if (provider != null) {
			// Non-item currencies (VAULT/CUSTOM): refunds are balance credits, not ItemStacks.
			if (provider.getMode() != org.nc.nccasino.currency.CurrencyMode.STANDARD) {
				boolean delivered = provider.deposit(player, internalName, amount);
				if (!delivered) {
					Material currencyMaterial = plugin.getCurrency(internalName);
					if (currencyMaterial != null) {
						queueFailedDepositPayout(player.getUniqueId(), amount, currencyMaterial);
					}
				}
				return;
			}

            stack = provider.createCurrencyStack(internalName, amount);

            if (stack == null || stack.getType() == Material.AIR) {
                // STANDARD: preserve legacy fallback to material.
                if (provider.getMode() == org.nc.nccasino.currency.CurrencyMode.STANDARD) {
                    stack = new ItemStack(getCurrencyMaterial(), amount);
                } else {
                    // VAULT/CUSTOM: no legacy item fallback; treat as unimplemented.
                    return;
                }
            }
        } else {
            // No provider: legacy material-only behavior.
            stack = new ItemStack(getCurrencyMaterial(), amount);
        }

        // Routed through the overflow bank rather than a bare addItem: this
        // previously discarded the leftover outright, so a refund into a full
        // inventory silently destroyed the player's stake.
        OverflowBankService bank = plugin.getOverflowBankService();
        Material refundMaterial = stack.getType();
        if (bank == null || refundMaterial == Material.AIR) {
            player.getInventory().addItem(stack);
            return;
        }
        ItemDeliveryOutcome refundOutcome = bank.deliver(
            player, new BankedCurrency(currencyMode, refundMaterial.name(), currencyName), amount);
        if (!refundOutcome.settled()) {
            retainUnsettledPayout(player, refundOutcome.unsettled(), refundMaterial);
        }
    }

    protected Material getCurrencyMaterial(){
        return plugin.getCurrency(internalName);
    }

    /**
     * Thin wrapper around the CurrencyManager to obtain the provider for this client.
     * Call sites are responsible for handling null or stub behavior.
     */
    private CurrencyProvider getCurrencyProvider() {
        if (plugin.getCurrencyManager() == null) {
            return null;
        }

        return plugin.getCurrencyManager().getProvider(internalName);
    }

    /**
     * Determines whether the given stack represents this dealer's currency item,
     * using the configured CurrencyProvider where available and falling back to
     * material-only checks for legacy behavior.
     */
    protected boolean isCurrencyItem(ItemStack stack) {
        CurrencyProvider provider = getCurrencyProvider();
        if (provider != null) {
            return provider.isCurrencyItem(stack, internalName);
        }
        return stack != null && stack.getType() == getCurrencyMaterial();
    }

    /**
     * Whether a stack held on the cursor may be wagered as it is: this dealer's
     * currency item, and not one with a custom name, lore, enchantments, a
     * custom model or damage (see {@link org.nc.nccasino.currency.CurrencyItemRules}).
     * A refused stack stays on the cursor and the click falls back to the
     * selected wager, as for any other item; the player is told the first time.
     */
    protected boolean isWagerableCurrencyItem(ItemStack stack) {
        if (!isCurrencyItem(stack)) {
            return false;
        }
        if (org.nc.nccasino.currency.CurrencyItemRules.isSpecial(stack)) {
            org.nc.nccasino.currency.CurrencyItemRules.notifyRefused(plugin, player);
            return false;
        }
        return true;
    }

    /**
     * Creates a stack of this dealer's currency using the CurrencyProvider where
     * available, falling back to a plain material-based ItemStack for legacy
     * behavior.
     */
    protected ItemStack createCurrencyStack(int amount) {
        if (amount <= 0) {
            return new ItemStack(Material.AIR);
        }

        CurrencyProvider provider = getCurrencyProvider();
        ItemStack stack = null;
        if (provider != null) {
            stack = provider.createCurrencyStack(internalName, amount);

            if (stack == null || stack.getType() == Material.AIR) {
                // STANDARD: preserve material fallback.
                if (provider.getMode() == org.nc.nccasino.currency.CurrencyMode.STANDARD) {
                    stack = new ItemStack(getCurrencyMaterial(), amount);
                } else {
                    // VAULT/CUSTOM: no legacy item fallback.
                    return new ItemStack(Material.AIR);
                }
            }

            return stack;
        }

        // No provider: legacy behavior.
        return new ItemStack(getCurrencyMaterial(), amount);
    }

    protected void registerListener() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    protected void unregisterListener() {
        HandlerList.unregisterAll(this);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder() == this) {
            if (event.getPlayer() instanceof Player) {
                Player p = (Player) event.getPlayer();
                if (p.getUniqueId().equals(player.getUniqueId())) {
                    handleClientInventoryClose();
                }
            }
        }
    }

    protected void handleClientInventoryClose() {
        server.removeClient(player.getUniqueId());
    }

    public void cleanup() {
        retired = true;
        unregisterListener();
    }

    @Override
    public boolean isRetired() {
        return retired;
    }

    public UUID getOwnerId() {
        return player.getUniqueId();
    }

    protected void sendUpdateToServer(String eventType, Object data) {
        if (server != null) {
            //Bukkit.getLogger().info("[Client] Sending update to server: " + eventType + " | Data: " + data);
            server.onClientUpdate(this, eventType, data);
        }
    }

    public abstract void onServerUpdate(String eventType, Object data);

    protected void clearBettingRow(){
        
        bettingEnabled = false;
        inventory.setItem(53, null);
        inventory.setItem(52, null);
        inventory.setItem(51, null);
        inventory.setItem(50, null);
        inventory.setItem(49, null);
        inventory.setItem(48, null);
        inventory.setItem(47, null);
        inventory.setItem(46, null);
        inventory.setItem(45, null);
    }

    private String getInternalName(){
        return internalName;
    }

    public static List<Player> getOpenInventories(String internalName) {
        List<Player> players = new ArrayList<>();
        
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player == null) 
                continue; 
            
            if (player.getOpenInventory() == null || player.getOpenInventory().getTopInventory() == null) {
                continue; // Skip if no inventory is open
            }
    
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof Client client) {
                if (client.getInternalName().equals(internalName)) {
                    players.add(player);
                }
            }
        }
        
        return players;
    }
}
