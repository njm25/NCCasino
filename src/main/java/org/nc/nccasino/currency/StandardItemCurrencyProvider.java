package org.nc.nccasino.currency;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.payout.StakeLedger;

public class StandardItemCurrencyProvider implements CurrencyProvider {
	private final Nccasino plugin;

	public StandardItemCurrencyProvider(Nccasino plugin) {
		this.plugin = plugin;
	}

	@Override
	public CurrencyMode getMode() {
		return CurrencyMode.STANDARD;
	}

	@Override
	public int getBalance(Player player, String internalName) {
		if (player == null || internalName == null) {
			return 0;
		}

		Material mat = plugin.getCurrency(internalName);
		if (mat == null) {
			return 0;
		}

		// Only plain stacks count: a named, enchanted or worn one would come
		// back plain (see CurrencyItemRules).
		return CurrencyItemRules.countPlain(player.getInventory().getContents(), mat);
	}

	@Override
	public boolean has(Player player, String internalName, int amount) {
		if (amount <= 0) {
			return true;
		}
		int balance = getBalance(player, internalName);
		if (balance < amount) {
			noteRefusedStacks(player, internalName);
		}
		return balance >= amount;
	}

	/** Tells the player, the first time, if special stacks of the currency were left out. */
	private void noteRefusedStacks(Player player, String internalName) {
		if (player == null || internalName == null) {
			return;
		}
		Material mat = plugin.getCurrency(internalName);
		if (mat != null && CurrencyItemRules.countRefused(player.getInventory().getContents(), mat) > 0) {
			CurrencyItemRules.notifyRefused(plugin, player);
		}
	}

	@Override
	public int withdraw(Player player, String internalName, int amount) {
		if (player == null || internalName == null || amount <= 0) {
			return 0;
		}

		Material mat = plugin.getCurrency(internalName);
		if (mat == null) {
			return 0;
		}

		PlayerInventory inv = player.getInventory();
		int remaining = amount;
		// What each touched slot held, so a withdrawal that falls short can put
		// the very same stacks (metadata included) back where they came from.
		List<Integer> takenSlots = new ArrayList<>();
		List<ItemStack> takenStacks = new ArrayList<>();

		for (int slot = 0; slot < inv.getSize() && remaining > 0; slot++) {
			ItemStack stack = inv.getItem(slot);
			if (!CurrencyItemRules.isPlainCurrency(stack, mat)) {
				continue;
			}

			takenSlots.add(slot);
			takenStacks.add(stack.clone());
			int stackAmount = stack.getAmount();
			int take = Math.min(stackAmount, remaining);
			int newAmount = stackAmount - take;

			if (newAmount <= 0) {
				inv.setItem(slot, null);
			} else {
				stack.setAmount(newAmount);
				inv.setItem(slot, stack);
			}

			remaining -= take;
		}

		noteRefusedStacks(player, internalName);
		if (remaining > 0 && !takenSlots.isEmpty()) {
			// Refused part-way: the caller gets nothing it can keep, so hand
			// everything back and report only what could not be restored.
			return restoreTaken(player, internalName, inv, mat, takenSlots, takenStacks);
		}
		StakeLedger ledger = StakeLedger.of(plugin);
		if (ledger != null && remaining == 0) {
			ledger.staked(player, internalName, amount);
		}
		return amount - remaining;
	}

	/**
	 * Puts every stack a short withdrawal took back into its own slot.
	 *
	 * @return how many units are still missing afterwards -- {@code 0} unless
	 *         the inventory refused a stack, in which case the caller still
	 *         owes the player exactly that many
	 */
	private int restoreTaken(Player player, String internalName, PlayerInventory inv, Material mat,
			List<Integer> takenSlots, List<ItemStack> takenStacks) {
		int missing = 0;
		for (int i = 0; i < takenSlots.size(); i++) {
			int slot = takenSlots.get(i);
			ItemStack original = takenStacks.get(i);
			try {
				inv.setItem(slot, original);
			} catch (RuntimeException e) {
				plugin.getLogger().severe("[NCCasino] Could not return a refused wager stack to slot " + slot
					+ " of " + player.getUniqueId() + " at dealer " + internalName + ": " + e);
			}
			ItemStack now = inv.getItem(slot);
			int held = now != null && now.getType() == mat ? now.getAmount() : 0;
			missing += Math.max(0, original.getAmount() - held);
		}
		if (missing > 0) {
			plugin.getLogger().severe("[NCCasino] A refused wager of " + mat + " at dealer " + internalName
				+ " left " + missing + " unit(s) that could not be put back into the inventory of "
				+ player.getUniqueId() + "; reporting them as withdrawn so the caller can return them.");
		}
		return missing;
	}

	@Override
	public boolean deposit(Player player, String internalName, int amount) {
		if (amount <= 0) {
			return true;
		}
		if (player == null || internalName == null) {
			return false;
		}

		Material mat = plugin.getCurrency(internalName);
		if (mat == null) {
			return false;
		}

		PlayerInventory inventory = player.getInventory();
		ItemStack unit = new ItemStack(mat, 1);
		ItemStack[] storage = inventory.getStorageContents();
		long capacity = 0;
		for (ItemStack stack : storage) {
			if (stack == null || stack.getType() == Material.AIR) {
				capacity += unit.getMaxStackSize();
			} else if (stack.getType() == mat) {
				capacity += Math.max(0, stack.getMaxStackSize() - stack.getAmount());
			}
			if (capacity >= amount) {
				break;
			}
		}
		if (capacity < amount) {
			return false;
		}

		// Keep the boolean contract genuinely all-or-nothing. The capacity
		// preflight should make leftovers impossible on the main thread, but a
		// deep snapshot lets us roll back safely if Bukkit still rejects any
		// portion instead of returning false after a partial credit.
		ItemStack[] before = cloneStorageContents(storage);
		Map<Integer, ItemStack> leftovers = inventory.addItem(new ItemStack(mat, amount));
		if (!leftovers.isEmpty()) {
			inventory.setStorageContents(before);
			return false;
		}
		return true;
	}

	private static ItemStack[] cloneStorageContents(ItemStack[] contents) {
		ItemStack[] copy = new ItemStack[contents.length];
		for (int i = 0; i < contents.length; i++) {
			copy[i] = contents[i] == null ? null : contents[i].clone();
		}
		return copy;
	}

	@Override
	public boolean isCurrencyItem(ItemStack stack, String internalName) {
		if (stack == null || internalName == null) {
			return false;
		}
		Material mat = plugin.getCurrency(internalName);
		return mat != null && stack.getType() == mat;
	}

	@Override
	public ItemStack createCurrencyStack(String internalName, int amount) {
		if (internalName == null || amount <= 0) {
			return new ItemStack(Material.AIR);
		}
		Material mat = plugin.getCurrency(internalName);
		if (mat == null) {
			return new ItemStack(Material.AIR);
		}
		return new ItemStack(mat, amount);
	}
}
