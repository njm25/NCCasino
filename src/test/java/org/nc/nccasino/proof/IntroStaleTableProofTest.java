package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.listeners.DealerInteractListener;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.proof.ProofKit.PaperScheduler;

/**
 * B22: the dealer intro remembers the table it saw when the player clicked
 * and opens that one when the intro ends, even if the dealer was rebuilt
 * (reload, settings change, chunk reload) or deleted meanwhile. Drives the
 * real {@code DealerInteractListener.startAnimation} and the real
 * {@code AnimationMessage} to completion on the Paper-ordered scheduler;
 * the rebuild is the real {@code DealerInventory.delete()} plus a new table
 * registered under the same dealer id, which is what a rebuild leaves.
 */
class IntroStaleTableProofTest {

    /** The plain table every non-Roulette, non-Blackjack game opens through. */
    static final class PlainTable extends DealerInventory {
        PlainTable(UUID dealerId) {
            super(dealerId, 54, "table");
            inventories.put(dealerId, this);
        }
    }

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<JavaPlugin> javaPlugin;
    private PaperScheduler scheduler;
    private Nccasino plugin;
    private final List<Inventory> opened = new ArrayList<>();

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        javaPlugin = mockStatic(JavaPlugin.class);
        scheduler = new PaperScheduler();
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler.asBukkit());
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("IntroStaleProof"));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> ProofKit.inventory(call.getArgument(1)));
        var factory = ProofKit.itemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> ProofKit.registry(call.getArgument(0)));
        plugin = mock(Nccasino.class);
        when(plugin.getName()).thenReturn("NCCasino");
        when(plugin.isEnabled()).thenReturn(true);
        YamlConfiguration config = new YamlConfiguration();
        config.set("dealers.vip.animation-message", "NCCasino - Mines");
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("IntroStaleProof"));
        LocalizationService localization = mock(LocalizationService.class,
            call -> call.getMethod().getReturnType() == String.class ? "text" : Mockito.RETURNS_DEFAULTS.answer(call));
        when(plugin.getLocalization()).thenReturn(localization);
        Preferences preferences = mock(Preferences.class);
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.OFF);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenAnswer(call -> plugin);
        DealerInventory.inventories.clear();
        DealerInteractListener.activeAnimations.clear();
    }

    @AfterEach
    void tearDown() {
        DealerInventory.inventories.clear();
        DealerInteractListener.activeAnimations.clear();
        javaPlugin.close();
        bukkit.close();
    }

    private Player player() {
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        InventoryView view = mock(InventoryView.class);
        when(player.getOpenInventory()).thenReturn(view);
        when(player.openInventory(nullable(Inventory.class))).thenAnswer(call -> {
            Inventory inv = call.getArgument(0);
            opened.add(inv);
            when(view.getTopInventory()).thenReturn(inv);
            return view;
        });
        return player;
    }

    private LivingEntity dealerBody() {
        LivingEntity dealer = mock(LivingEntity.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(pdc.get(any(), any())).thenReturn("vip");
        when(dealer.getPersistentDataContainer()).thenReturn(pdc);
        return dealer;
    }

    @Test
    void aTableRebuiltDuringTheIntroIsTheOneOpened() throws Exception {
        UUID dealerId = UUID.randomUUID();
        PlainTable before = new PlainTable(dealerId);
        Player player = player();
        DealerInteractListener listener = new DealerInteractListener(plugin);
        Method start = DealerInteractListener.class.getDeclaredMethod("startAnimation",
            LivingEntity.class, Player.class, DealerInventory.class, UUID.class);
        start.setAccessible(true);
        start.invoke(listener, dealerBody(), player, before, dealerId);

        scheduler.advance(5);
        assertTrue(!opened.isEmpty(), "precondition: the intro window opened");
        // an admin rebuilds the dealer while the intro plays (reload / settings save / chunk reload)
        before.delete();
        PlainTable after = new PlainTable(dealerId);

        for (int t = 0; t < 2_000 && opened.size() < 2; t++) {
            scheduler.heartbeat();
        }
        assertTrue(opened.size() >= 2, "precondition: the intro finished and the listener opened a table");
        Inventory last = opened.get(opened.size() - 1);
        System.out.println("B22: after the intro the listener opened " + (last == null ? "null (the deleted table's window)"
            : last == after.getInventory() ? "the rebuilt table" : "another window"));
        assertSame(after.getInventory(), last,
            "BUG B22: the intro opened the table seen before it started (deleted meanwhile, its window is "
                + (last == null ? "null: Paper's openInventory(null) throws in the scheduled task" : "stale")
                + ") instead of the dealer's rebuilt table");
    }
}
