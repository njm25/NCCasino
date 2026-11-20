package org.nc.nccasino.proof;

import static org.mockito.Mockito.mock;

import java.util.HashMap;
import java.util.Map;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.mockito.Mockito;

/**
 * A PlayerInventory with the slot layout and semantics read from the Paper
 * 1.21.11 (build 132) server bytecode, not guessed:
 * <ul>
 * <li>{@code getSize()} = 36 storage + 7 equipment = 43
 *     (net.minecraft.world.entity.player.Inventory#getContainerSize = items.size() + EQUIPMENT_SLOT_MAPPING.size());</li>
 * <li>slots 36-39 armor, 40 OFFHAND, 41 BODY, 42 SADDLE (Inventory static init);
 *     {@code getItem/setItem(i)} reach those slots;</li>
 * <li>{@code getContents()} returns all 43 (items + equipment);</li>
 * <li>{@code getStorageContents()} returns the 36 non-equipment items (CraftInventoryPlayer);</li>
 * <li>{@code addItem}, {@code removeItem} and {@code containsAtLeast} only look at
 *     {@code getStorageContents()} (CraftInventory firstPartial/firstEmpty/removeItem/containsAtLeast).</li>
 * </ul>
 * Stacks returned are the live ones, as CraftBukkit's mirrors are.
 */
final class CraftLikeInventory {

    static final int STORAGE = 36;
    static final int OFFHAND = 40;
    static final int SIZE = 43;
    static final int MAX_STACK = 64;

    final ItemStack[] slots = new ItemStack[SIZE];
    final PlayerInventory inventory;

    CraftLikeInventory() {
        inventory = mock(PlayerInventory.class, call -> {
            String name = call.getMethod().getName();
            Object[] args = call.getArguments();
            switch (name) {
                case "getSize":
                    return SIZE;
                case "getItem":
                    if (args.length == 1 && args[0] instanceof Integer i) {
                        return i >= 0 && i < SIZE ? slots[i] : null;
                    }
                    break;
                case "setItem":
                    if (args.length == 2 && args[0] instanceof Integer i) {
                        ItemStack s = (ItemStack) args[1];
                        slots[i] = s == null || s.getType() == Material.AIR || s.getAmount() <= 0 ? null : s;
                        return null;
                    }
                    break;
                case "clear":
                    if (args.length == 1) {
                        slots[(Integer) args[0]] = null;
                        return null;
                    }
                    java.util.Arrays.fill(slots, null);
                    return null;
                case "getContents":
                    return slots.clone();
                case "getStorageContents":
                    return java.util.Arrays.copyOf(slots, STORAGE);
                case "setStorageContents":
                    ItemStack[] in = (ItemStack[]) args[0];
                    for (int i = 0; i < STORAGE; i++) {
                        slots[i] = i < in.length ? in[i] : null;
                    }
                    return null;
                case "getItemInOffHand":
                    return slots[OFFHAND] == null ? new ItemStack(Material.AIR) : slots[OFFHAND];
                case "addItem":
                    return addItem(flatten(args));
                case "removeItem":
                    return removeItem(flatten(args));
                case "containsAtLeast":
                    return countStorage(((ItemStack) args[0]).getType()) >= (Integer) args[1];
                default:
                    break;
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
    }

    private static ItemStack[] flatten(Object[] args) {
        if (args.length == 1 && args[0] instanceof ItemStack[] many) {
            return many;
        }
        ItemStack[] out = new ItemStack[args.length];
        for (int i = 0; i < args.length; i++) {
            out[i] = (ItemStack) args[i];
        }
        return out;
    }

    private HashMap<Integer, ItemStack> addItem(ItemStack[] items) {
        HashMap<Integer, ItemStack> leftovers = new HashMap<>();
        for (int n = 0; n < items.length; n++) {
            ItemStack incoming = items[n];
            int remaining = incoming.getAmount();
            for (int i = 0; i < STORAGE && remaining > 0; i++) {
                ItemStack s = slots[i];
                if (s != null && s.isSimilar(incoming) && s.getAmount() < MAX_STACK) {
                    int move = Math.min(MAX_STACK - s.getAmount(), remaining);
                    s.setAmount(s.getAmount() + move);
                    remaining -= move;
                }
            }
            for (int i = 0; i < STORAGE && remaining > 0; i++) {
                if (slots[i] == null) {
                    int move = Math.min(MAX_STACK, remaining);
                    ItemStack placed = incoming.clone();
                    placed.setAmount(move);
                    slots[i] = placed;
                    remaining -= move;
                }
            }
            if (remaining > 0) {
                ItemStack left = incoming.clone();
                left.setAmount(remaining);
                leftovers.put(n, left);
            }
        }
        return leftovers;
    }

    private HashMap<Integer, ItemStack> removeItem(ItemStack[] items) {
        HashMap<Integer, ItemStack> leftovers = new HashMap<>();
        for (int n = 0; n < items.length; n++) {
            ItemStack wanted = items[n];
            int remaining = wanted.getAmount();
            for (int i = 0; i < STORAGE && remaining > 0; i++) {
                ItemStack s = slots[i];
                if (s != null && s.isSimilar(wanted)) {
                    int take = Math.min(s.getAmount(), remaining);
                    remaining -= take;
                    if (take == s.getAmount()) {
                        slots[i] = null;
                    } else {
                        s.setAmount(s.getAmount() - take);
                    }
                }
            }
            if (remaining > 0) {
                ItemStack left = wanted.clone();
                left.setAmount(remaining);
                leftovers.put(n, left);
            }
        }
        return leftovers;
    }

    int countStorage(Material m) {
        int total = 0;
        for (int i = 0; i < STORAGE; i++) {
            if (slots[i] != null && slots[i].getType() == m) {
                total += slots[i].getAmount();
            }
        }
        return total;
    }

    /** Every unit of {@code m} anywhere in the 43 slots. */
    int countAll(Material m) {
        int total = 0;
        for (ItemStack s : slots) {
            if (s != null && s.getType() == m) {
                total += s.getAmount();
            }
        }
        return total;
    }

    void fillStorage(Material filler) {
        for (int i = 0; i < STORAGE; i++) {
            slots[i] = new ItemStack(filler, MAX_STACK);
        }
    }

    Map<Integer, ItemStack> snapshot() {
        Map<Integer, ItemStack> out = new HashMap<>();
        for (int i = 0; i < SIZE; i++) {
            if (slots[i] != null) {
                out.put(i, slots[i]);
            }
        }
        return out;
    }
}
