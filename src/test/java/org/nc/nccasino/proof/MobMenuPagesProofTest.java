package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.components.JockeyMobMenu;
import org.nc.nccasino.components.JockeyOptionsMenu;
import org.nc.nccasino.components.MobSelectionMenu;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.entities.JockeyManager;
import org.nc.nccasino.entities.JockeyNode;
import org.nc.nccasino.entities.Menu;

/** Each mob menu shows 45 mobs a page; Minecraft 26.4 is a few mobs away from a third page. */
class MobMenuPagesProofTest {

    @TempDir
    File dataFolder;

    @Test
    void everyPageOfTheDealerPickerCanBeReachedAndLeft() throws Exception {
        walk(MobSelectionMenu.class, 49, env -> new MobSelectionMenu(player(env), env.plugin, UUID.randomUUID(), p -> { }, "Admin"));
    }

    @Test
    void everyPageOfTheJockeyPickerCanBeReachedAndLeft() throws Exception {
        walk(JockeyMobMenu.class, 49, env -> {
            JockeyManager manager = mock(JockeyManager.class);
            Mob dealer = mob();
            when(manager.getDealer()).thenReturn(dealer);
            return new JockeyMobMenu(player(env), env.plugin, manager, null, "Mobs", p -> { }, false);
        });
    }

    @Test
    void everyPageOfTheJockeyOptionsCanBeReachedAndLeft() throws Exception {
        walk(JockeyOptionsMenu.class, 50, env -> {
            JockeyNode jockey = mock(JockeyNode.class);
            Mob mob = mob();
            when(jockey.getMob()).thenReturn(mob);
            when(jockey.getId()).thenReturn(UUID.randomUUID());
            return new JockeyOptionsMenu(player(env), env.plugin, jockey, "Mobs", p -> { });
        });
    }

    private static Mob mob() {
        Mob mob = mock(Mob.class);
        when(mob.getUniqueId()).thenReturn(UUID.randomUUID());
        when(mob.getPassengers()).thenReturn(List.of());
        when(mob.getPersistentDataContainer()).thenReturn(AdminLifecycleProofTest.mapPdc());
        return mob;
    }

    private static Player player(MinesSlotsProofEnv env) {
        Player player = env.new TestPlayer().player;
        World world = mock(World.class);
        when(world.getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(List.of());
        when(player.getLocation()).thenReturn(new Location(world, 0, 0, 0));
        return player;
    }

    @SuppressWarnings("unchecked")
    private void walk(Class<? extends Menu> type, int arrow, Function<MinesSlotsProofEnv, Menu> open) throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            Class.forName(type.getName());
            Field listField = type.getDeclaredField("spawnEggList");
            listField.setAccessible(true);
            List<Material> eggs = (List<Material>) listField.get(null);
            List<Material> before = new ArrayList<>(eggs);
            Field pageField = type.getDeclaredField("currentPage");
            pageField.setAccessible(true);
            try {
                for (int pages = 2; pages <= 4; pages++) {
                    eggs.clear();
                    while (eggs.size() < 45 * (pages - 1) + 1) {
                        eggs.add(before.get(eggs.size() % before.size()));
                    }
                    Menu menu = open.apply(env);
                    TreeSet<Integer> seen = new TreeSet<>(List.of(1));
                    for (int click = 1; click < pages; click++) {
                        click(menu, arrow);
                        seen.add(pageField.getInt(menu));
                    }
                    assertEquals(pages, seen.size(), type.getSimpleName() + " with " + pages + " pages only ever showed pages " + seen);
                    assertTrue(menu.getInventory().getItem(0) != null, "the last page shows its mob");
                    // Back again, by whichever arrow says so.
                    for (int page = pages - 1; page >= 1; page--) {
                        click(menu, page == pages - 1 ? arrow : arrow - 1);
                        assertEquals(page, pageField.getInt(menu), "going back");
                    }
                }
            } finally {
                eggs.clear();
                eggs.addAll(before);
            }
        }
    }

    private static void click(Menu menu, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getSlot()).thenReturn(slot);
        menu.handleClick(slot, mock(Player.class, call -> call.getMethod().getReturnType() == UUID.class
            ? new UUID(0, 1) : org.mockito.Mockito.RETURNS_DEFAULTS.answer(call)), event);
    }
}
