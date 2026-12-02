package org.nc.nccasino.currency;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.helpers.Preferences;

/**
 * Which stacks of an item-currency material may be wagered.
 *
 * <p>Item currency is matched by material, and whatever comes back (a refund,
 * a payout) is a fresh plain stack. A stack another plugin made special -- a
 * renamed "Ruby" emerald, an enchanted or worn item, one with lore or a custom
 * model -- would lose what made it special, so it is refused as currency: it is
 * simply not counted and not taken. Other data a plugin may stamp on every item
 * (persistent data, attribute tweaks and the like) does not make a stack
 * special, so a server that tags all items keeps working.
 */
public final class CurrencyItemRules {

    public static final String REFUSED_MESSAGE_KEY = "betting.special-items-refused";

    /** Players already told, once per server run, that special stacks are refused. */
    private static final Set<UUID> NOTIFIED = ConcurrentHashMap.newKeySet();

    private CurrencyItemRules() {
    }

    /**
     * @return whether {@code stack} carries a custom display or item name,
     *         lore, enchantments (stored ones included), custom model data, a
     *         custom item model, or damage
     */
    @SuppressWarnings("deprecation") // hasCustomModelData: still the legacy-integer check on every supported server
    public static boolean isSpecial(ItemStack stack) {
        if (stack == null || !hasItemMeta(stack)) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return false;
        }
        if (meta.hasDisplayName() || meta.hasLore() || meta.hasEnchants() || meta.hasCustomModelData()) {
            return true;
        }
        if (meta instanceof EnchantmentStorageMeta stored && stored.hasStoredEnchants()) {
            return true;
        }
        if (meta instanceof Damageable damageable && damageable.hasDamage()) {
            return true;
        }
        return hasNewerCustomisation(meta);
    }

    private static boolean hasItemMeta(ItemStack stack) {
        try {
            return stack.hasItemMeta();
        } catch (NullPointerException noItemFactory) {
            // Only without a running server (no item factory), where no stack can carry meta.
            return false;
        }
    }

    /**
     * Item name (1.20.5+), the custom model data component (Paper 1.21.4+; missing from Spigot 1.21.4) and the
     * item model (1.21.2+) are not on every supported server; an API that
     * lacks one cannot have set it.
     */
    private static boolean hasNewerCustomisation(ItemMeta meta) {
        try {
            if (meta.hasItemName()) {
                return true;
            }
        } catch (LinkageError absent) {
            // Older server: no item names.
        }
        try {
            if (meta.hasCustomModelDataComponent()) {
                return true;
            }
        } catch (LinkageError absent) {
            // Older server: only the legacy integer, checked above.
        }
        try {
            if (meta.hasItemModel()) {
                return true;
            }
        } catch (LinkageError absent) {
            // Older server: no item models.
        }
        return false;
    }

    /** @return whether {@code stack} is of {@code material} and may be wagered as it */
    public static boolean isPlainCurrency(ItemStack stack, Material material) {
        return material != null && stack != null && stack.getType() == material && !isSpecial(stack);
    }

    /** @return whether {@code stack} is of {@code material} but refused as currency */
    public static boolean isRefusedCurrency(ItemStack stack, Material material) {
        return material != null && stack != null && stack.getType() == material && isSpecial(stack);
    }

    /** @return the number of units in {@code contents} that may be wagered as {@code material} */
    public static int countPlain(ItemStack[] contents, Material material) {
        int total = 0;
        if (contents == null || material == null) {
            return total;
        }
        for (ItemStack stack : contents) {
            if (isPlainCurrency(stack, material)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    /** @return the number of units in {@code contents} of {@code material} that are refused */
    public static int countRefused(ItemStack[] contents, Material material) {
        int total = 0;
        if (contents == null || material == null) {
            return total;
        }
        for (ItemStack stack : contents) {
            if (isRefusedCurrency(stack, material)) {
                total += stack.getAmount();
            }
        }
        return total;
    }

    /**
     * Tells {@code player}, the first time only, that special stacks of the
     * currency are not accepted. Respects the player's message setting: with
     * messages off nothing is sent, and the player still counts as not told.
     */
    public static void notifyRefused(Nccasino plugin, Player player) {
        if (plugin == null || player == null) {
            return;
        }
        UUID id = player.getUniqueId();
        if (id == null || NOTIFIED.contains(id)) {
            return;
        }
        try {
            Preferences preferences = plugin.getPreferences(id);
            if (preferences != null && preferences.getMessageSetting() == Preferences.MessageSetting.NONE) {
                return;
            }
            if (plugin.getLocalization() == null) {
                return;
            }
            String message = plugin.getLocalization().text(player, REFUSED_MESSAGE_KEY);
            if (message == null || message.isEmpty()) {
                return;
            }
            if (NOTIFIED.add(id)) {
                player.sendMessage(message);
            }
        } catch (RuntimeException e) {
            // A notice must never break a bet path.
        }
    }

    /** Test hook: forget who was told. */
    static void resetNotifiedForTests() {
        NOTIFIED.clear();
    }
}
