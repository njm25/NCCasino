package org.nc.nccasino.currency;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;

/**
 * B5: a currency stack another plugin made special -- custom name, lore,
 * enchantments, custom model data or damage -- is refused as currency (not
 * counted, not taken), because what comes back is always a plain stack. Any
 * other data on a stack does not make it special.
 */
class CurrencyItemRulesTest {

    private static final String DEALER = "table";
    private static final String NOTICE = "special items notice";

    private Nccasino plugin;
    private Player player;
    private Preferences preferences;
    private StandardItemCurrencyProvider provider;

    @BeforeEach
    void setUp() {
        CurrencyItemRules.resetNotifiedForTests();
        plugin = mock(Nccasino.class);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(plugin.getCurrency(DEALER)).thenReturn(Material.EMERALD);
        preferences = mock(Preferences.class);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.STANDARD);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        LocalizationService localization = mock(LocalizationService.class);
        when(localization.text(player, CurrencyItemRules.REFUSED_MESSAGE_KEY)).thenReturn(NOTICE);
        when(plugin.getLocalization()).thenReturn(localization);
        provider = new StandardItemCurrencyProvider(plugin);
    }

    // ---- the rule ------------------------------------------------------

    private static ItemStack withMeta(Material type, int amount, ItemMeta meta) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(type);
        when(stack.getAmount()).thenReturn(amount);
        when(stack.hasItemMeta()).thenReturn(meta != null);
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.clone()).thenReturn(stack);
        return stack;
    }

    private static ItemStack emeraldWith(Consumer<ItemMeta> setUp) {
        ItemMeta meta = mock(ItemMeta.class);
        setUp.accept(meta);
        return withMeta(Material.EMERALD, 5, meta);
    }

    @Test
    void aCustomDisplayNameIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasDisplayName()).thenReturn(true))));
    }

    @Test
    void aCustomItemNameIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasItemName()).thenReturn(true))));
    }

    @Test
    void loreIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasLore()).thenReturn(true))));
    }

    @Test
    void enchantmentsAreRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasEnchants()).thenReturn(true))));
    }

    @Test
    void storedEnchantmentsAreRefused() {
        EnchantmentStorageMeta book = mock(EnchantmentStorageMeta.class);
        when(book.hasStoredEnchants()).thenReturn(true);
        assertTrue(CurrencyItemRules.isSpecial(withMeta(Material.ENCHANTED_BOOK, 1, book)));
    }

    @Test
    void legacyCustomModelDataIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasCustomModelData()).thenReturn(true))));
    }

    @Test
    void theCustomModelDataComponentIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasCustomModelDataComponent()).thenReturn(true))));
    }

    @Test
    void aCustomItemModelIsRefused() {
        assertTrue(CurrencyItemRules.isSpecial(emeraldWith(m -> when(m.hasItemModel()).thenReturn(true))));
    }

    @Test
    void damageIsRefused() {
        Damageable worn = mock(Damageable.class);
        when(worn.hasDamage()).thenReturn(true);
        when(worn.getDamage()).thenReturn(200);
        assertTrue(CurrencyItemRules.isSpecial(withMeta(Material.IRON_SWORD, 1, worn)));
    }

    @Test
    void aPlainStackIsAccepted() {
        assertFalse(CurrencyItemRules.isSpecial(withMeta(Material.EMERALD, 5, null)));
        assertFalse(CurrencyItemRules.isSpecial(new ItemStack(Material.EMERALD, 5)));
        assertTrue(CurrencyItemRules.isPlainCurrency(new ItemStack(Material.EMERALD, 5), Material.EMERALD));
        assertFalse(CurrencyItemRules.isPlainCurrency(new ItemStack(Material.DIAMOND, 5), Material.EMERALD));
    }

    @Test
    void onlyUnrelatedExtraDataIsAccepted() {
        // What a plugin that tags every item leaves behind: persistent data,
        // attribute modifiers, flags -- and an undamaged Damageable meta, as
        // every meta is on the server.
        Damageable tagged = mock(Damageable.class);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(data.isEmpty()).thenReturn(false);
        when(tagged.getPersistentDataContainer()).thenReturn(data);
        when(tagged.hasAttributeModifiers()).thenReturn(true);
        when(tagged.hasDamage()).thenReturn(false);
        ItemStack stack = withMeta(Material.EMERALD, 5, tagged);

        assertTrue(stack.hasItemMeta(), "precondition: the stack does carry meta");
        assertFalse(CurrencyItemRules.isSpecial(stack));
        assertTrue(CurrencyItemRules.isPlainCurrency(stack, Material.EMERALD));
    }

    // ---- the item-currency provider ------------------------------------

    /** A slot-array inventory, the way StandardItemCurrencyProviderTest models one. */
    private void useSlots(ItemStack[] slots) {
        PlayerInventory inventory = mock(PlayerInventory.class, call -> {
            Object[] args = call.getArguments();
            switch (call.getMethod().getName()) {
                case "getSize":
                    return slots.length;
                case "getContents":
                    return slots.clone();
                case "getItem":
                    if (args.length == 1 && args[0] instanceof Integer slot) {
                        return slots[slot];
                    }
                    break;
                case "setItem":
                    if (args.length == 2 && args[0] instanceof Integer slot) {
                        slots[slot] = (ItemStack) args[1];
                        return null;
                    }
                    break;
                default:
                    break;
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
        when(player.getInventory()).thenReturn(inventory);
    }

    private static ItemStack ruby(int amount) {
        ItemMeta named = mock(ItemMeta.class);
        when(named.hasDisplayName()).thenReturn(true);
        when(named.getDisplayName()).thenReturn("Ruby");
        return withMeta(Material.EMERALD, amount, named);
    }

    @Test
    void aMixedInventoryCountsAndTakesOnlyThePlainStacks() {
        ItemStack[] slots = new ItemStack[41];
        ItemStack ruby = ruby(5);
        slots[0] = ruby;
        slots[1] = new ItemStack(Material.EMERALD, 10);
        slots[2] = new ItemStack(Material.EMERALD, 3);
        useSlots(slots);

        assertEquals(13, provider.getBalance(player, DEALER), "the 5 'Ruby' do not count");
        assertTrue(provider.has(player, DEALER, 13));
        assertEquals(12, provider.withdraw(player, DEALER, 12));

        assertSame(ruby, slots[0], "the 'Ruby' stack stays where it was");
        verify(ruby, never()).setAmount(anyInt());
        assertNull(slots[1]);
        assertEquals(1, slots[2].getAmount());
    }

    @Test
    void aBetOnlyTheSpecialStacksCouldCoverIsRefusedAndLeavesThemAlone() {
        ItemStack[] slots = new ItemStack[41];
        ItemStack ruby = ruby(20);
        slots[0] = ruby;
        slots[4] = new ItemStack(Material.EMERALD, 3);
        useSlots(slots);

        assertFalse(provider.has(player, DEALER, 10));
        assertEquals(0, provider.withdraw(player, DEALER, 10), "refused: the plain 3 cannot cover 10");

        assertSame(ruby, slots[0]);
        verify(ruby, never()).setAmount(anyInt());
        assertEquals(3, slots[4].getAmount(), "the plain stack is put back");
    }

    @Test
    void aStackWithOnlyUnrelatedDataIsCountedAndTaken() {
        Damageable tagged = mock(Damageable.class);
        when(tagged.hasAttributeModifiers()).thenReturn(true);
        ItemStack stack = withMeta(Material.EMERALD, 8, tagged);
        ItemStack[] slots = new ItemStack[41];
        slots[0] = stack;
        useSlots(slots);

        assertEquals(8, provider.getBalance(player, DEALER));
        assertEquals(8, provider.withdraw(player, DEALER, 8));
        assertNull(slots[0]);
    }

    @Test
    void thePlayerIsToldOnlyTheFirstTime() {
        ItemStack[] slots = new ItemStack[41];
        slots[0] = ruby(20);
        useSlots(slots);

        assertFalse(provider.has(player, DEALER, 10));
        assertEquals(0, provider.withdraw(player, DEALER, 10));
        assertFalse(provider.has(player, DEALER, 10));

        verify(player, times(1)).sendMessage(NOTICE);
    }

    @Test
    void aPlayerWithOnlyPlainStacksIsNeverTold() {
        ItemStack[] slots = new ItemStack[41];
        slots[0] = new ItemStack(Material.EMERALD, 3);
        useSlots(slots);

        assertFalse(provider.has(player, DEALER, 10));
        assertEquals(3, provider.withdraw(player, DEALER, 3));

        verify(player, never()).sendMessage(anyString());
    }

    @Test
    void messagesOffMeansNoNoticeYetAndItStillComesOnceTheyAreBackOn() {
        ItemStack[] slots = new ItemStack[41];
        slots[0] = ruby(20);
        useSlots(slots);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);

        assertFalse(provider.has(player, DEALER, 10));
        verify(player, never()).sendMessage(anyString());

        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.VERBOSE);
        assertFalse(provider.has(player, DEALER, 10));
        verify(player, times(1)).sendMessage(NOTICE);
    }

    @Test
    void countsSplitPlainAndRefusedUnits() {
        ItemStack[] contents = { ruby(4), new ItemStack(Material.EMERALD, 6), null, new ItemStack(Material.DIRT, 9) };
        assertEquals(6, CurrencyItemRules.countPlain(contents, Material.EMERALD));
        assertEquals(4, CurrencyItemRules.countRefused(contents, Material.EMERALD));
    }
}
