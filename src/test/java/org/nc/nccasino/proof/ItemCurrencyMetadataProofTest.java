package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.games.Slots.SlotsInventory;
import org.nc.nccasino.games.Slots.SlotsMachine;
import org.nc.nccasino.session.SessionRegistry;

/**
 * B5 and reviews 50/55: item currency is matched by material only, and what
 * comes back is a fresh plain stack. Item metadata here is a Mockito meta set
 * through the real ItemStack.setItemMeta; "comes back plain" means the stack the
 * player ends up holding has no meta at all (hasItemMeta() == false).
 */
class ItemCurrencyMetadataProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private CraftLikeInventory inv;
    private Object session;

    private void start(Material currency) {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, currency);
        env.enableOverflowBank("BANK");
        p = env.new TestPlayer();
        inv = new CraftLikeInventory();
        p.useInventory(inv.inventory);
    }

    @AfterEach
    void tearDown() {
        if (session instanceof MinesTable t) {
            SessionRegistry.unregister(p.id, t);
        } else if (session instanceof SlotsMachine m) {
            SessionRegistry.unregister(p.id, m);
        }
        if (env != null) {
            env.close();
        }
    }

    private static ItemStack withMeta(Material type, int amount, ItemMeta meta) {
        when(meta.clone()).thenReturn(meta);
        ItemStack stack = new ItemStack(type, amount);
        stack.setItemMeta(meta);
        return stack;
    }

    private ItemStack firstOf(Material m) {
        for (ItemStack s : inv.slots) {
            if (s != null && s.getType() == m) {
                return s;
            }
        }
        return null;
    }

    @Test
    void b5RenamedEmeraldBetAtMinesComesBackPlain() throws Exception {
        start(Material.EMERALD);
        ItemMeta ruby = mock(ItemMeta.class);
        when(ruby.hasDisplayName()).thenReturn(true);
        when(ruby.getDisplayName()).thenReturn("Ruby");
        ItemStack cursorStack = withMeta(Material.EMERALD, 5, ruby);
        assertTrue(cursorStack.hasItemMeta(), "precondition: the cursor stack carries its 'Ruby' meta");
        AtomicReference<ItemStack> cursor = new AtomicReference<>(cursorStack);
        when(p.player.getItemOnCursor()).thenAnswer(call -> cursor.get());
        doAnswer(call -> {
            cursor.set(call.getArgument(0));
            return null;
        }).when(p.player).setItemOnCursor(any());

        MinesTable table = new MinesTable(UUID.randomUUID(), p.player, env.plugin, "mines-b5", mock(MinesInventory.class));
        session = table;
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.top.set(table.getInventory());

        when(env.preferences.getMessageSetting()).thenReturn(org.nc.nccasino.helpers.Preferences.MessageSetting.STANDARD);

        // Since the B5 fix a special stack is refused as currency, so the old
        // precondition "the renamed stack was taken as the bet" no longer holds:
        // the 'Ruby' stays on the cursor. The BUG assertion keeps its meaning --
        // the player must not end up with plain emeralds in place of the 'Ruby'.
        table.handleClick(53, p.player, p.click(53)); // Place Bet with the cursor stack
        table.handleClick(45, p.player, p.click(45)); // Undo All

        ItemStack held = cursor.get();
        assertEquals(0, inv.countAll(Material.EMERALD), "no plain EMERALD was handed out for the 'Ruby'");
        assertNotNull(held, "the 'Ruby' stack is still on the cursor");
        assertEquals(5, held.getAmount(), "all 5 'Ruby' are still there");
        assertTrue(held.hasItemMeta(),
            "BUG B5: 5 'Ruby' (renamed EMERALD) bet at Mines, Undo All returned 5 plain EMERALD (meta lost)");
        assertTrue(p.messages.stream().anyMatch(m -> m.contains("betting.special-items-refused")),
            "the player is told why the 'Ruby' was not taken; messages=" + p.messages);
    }

    private SlotsMachine slots(String dealer) {
        env.config.set("dealers." + dealer + ".slots-rows", 1);
        when(env.plugin.getChipValue(anyString(), anyInt())).thenReturn(2.0);
        SlotsMachine machine = new SlotsMachine(UUID.randomUUID(), p.player, env.plugin, dealer, mock(SlotsInventory.class));
        session = machine;
        return machine;
    }

    private void spin(SlotsMachine machine) throws Exception {
        Method m = SlotsMachine.class.getDeclaredMethod("handleSpin", boolean.class);
        m.setAccessible(true);
        m.invoke(machine, false);
    }

    @Test
    void review50RefusedSlotsSpinRepairsADamagedCurrencyItem() throws Exception {
        start(Material.IRON_SWORD);
        Damageable worn = mock(Damageable.class);
        when(worn.hasDamage()).thenReturn(true);
        when(worn.getDamage()).thenReturn(200);
        inv.slots[3] = withMeta(Material.IRON_SWORD, 1, worn);
        SlotsMachine machine = slots("slots-sword");

        spin(machine); // bet 2, holds 1: refused, the 1 is taken and "given back"

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: refused for funds; messages=" + p.messages);
        ItemStack back = firstOf(Material.IRON_SWORD);
        assertNotNull(back, "precondition: a sword is back in the inventory");
        int damage = back.hasItemMeta() && back.getItemMeta() instanceof Damageable d ? d.getDamage() : 0;
        assertEquals(200, damage,
            "BUG B5/review 50: a refused Slots spin took the sword with 200 damage and returned one with " + damage);
    }

    @Test
    void review55RefusedSlotsSpinEmptiesAFilledShulkerBoxCurrency() throws Exception {
        start(Material.SHULKER_BOX);
        BlockStateMeta filled = mock(BlockStateMeta.class);
        when(filled.hasBlockState()).thenReturn(true);
        inv.slots[3] = withMeta(Material.SHULKER_BOX, 1, filled);
        SlotsMachine machine = slots("slots-shulker");

        spin(machine);

        assertTrue(p.messages.stream().anyMatch(m -> m.contains("slots.insufficient-funds")),
            "precondition: refused for funds; messages=" + p.messages);
        ItemStack back = firstOf(Material.SHULKER_BOX);
        assertNotNull(back, "precondition: a shulker box is back in the inventory");
        boolean contentsKept = back.hasItemMeta() && back.getItemMeta() instanceof BlockStateMeta b && b.hasBlockState();
        assertTrue(contentsKept,
            "BUG B5/review 55: a refused Slots spin took a filled shulker box and returned an empty one (block state lost)");
    }
}
