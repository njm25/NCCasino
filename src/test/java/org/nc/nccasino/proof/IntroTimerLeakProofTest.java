package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.components.AnimationMessage;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.proof.ProofKit.PaperScheduler;

/**
 * Item 13, B15: every dealer intro leaves its sound engine's every-tick
 * timer running (and its event listener registered) until the plugin stops.
 * Drives the real {@link AnimationMessage} the way
 * {@code DealerInteractListener.startAnimation} does, to completion.
 */
class IntroTimerLeakProofTest {

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<JavaPlugin> javaPlugin;
    private PaperScheduler scheduler;
    private PluginManager pluginManager;
    private Nccasino plugin;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        javaPlugin = mockStatic(JavaPlugin.class);
        scheduler = new PaperScheduler();
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler.asBukkit());
        pluginManager = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("IntroProof"));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> ProofKit.inventory(call.getArgument(1)));
        var factory = ProofKit.itemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> ProofKit.registry(call.getArgument(0)));
        plugin = mock(Nccasino.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("IntroProof"));
        LocalizationService localization = mock(LocalizationService.class,
            call -> call.getMethod().getReturnType() == String.class ? "text" : Mockito.RETURNS_DEFAULTS.answer(call));
        when(plugin.getLocalization()).thenReturn(localization);
        Preferences preferences = mock(Preferences.class);
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.ON);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenAnswer(call -> plugin);
    }

    @AfterEach
    void tearDown() {
        javaPlugin.close();
        bukkit.close();
    }

    @Test
    void fiftyIntrosLeaveFiftyTimersRunning() {
        int baseline = scheduler.liveRepeating();
        int intros = 50;
        int completed = 0;
        for (int i = 0; i < intros; i++) {
            Player player = mock(Player.class);
            UUID id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            when(player.isOnline()).thenReturn(true);
            AnimationMessage intro = new AnimationMessage(mock(LivingEntity.class), player, plugin, "NCCasino - Roulette", 0);
            InventoryView view = mock(InventoryView.class);
            when(view.getTopInventory()).thenReturn(intro.getInventory());
            when(player.getOpenInventory()).thenReturn(view);
            AtomicBoolean done = new AtomicBoolean();
            intro.animateMessage(player, () -> done.set(true));
            for (int t = 0; t < 2_000 && !done.get(); t++) {
                scheduler.heartbeat();
            }
            if (done.get()) {
                completed++;
            }
            // the player's window moves on to the game, as afterAnimationComplete does
            InventoryCloseEvent close = mock(InventoryCloseEvent.class);
            when(close.getPlayer()).thenReturn(player);
            when(close.getInventory()).thenReturn(intro.getInventory());
            when(close.getView()).thenReturn(view);
            intro.onInventoryClose(close);
            scheduler.advance(40);
        }
        assertEquals(intros, completed, "precondition: every intro ran to its completion callback");
        long registered = Mockito.mockingDetails(pluginManager).getInvocations().stream()
            .filter(inv -> inv.getMethod().getName().equals("registerEvents")).count();
        int leaked = scheduler.liveRepeating() - baseline;
        System.out.println("after " + intros + " finished intros: repeating tasks still live = " + leaked
            + ", registerEvents calls = " + registered + " (AnimationMessage never calls HandlerList.unregisterAll)");
        assertTrue(leaked == 0,
            "BUG B15: " + intros + " finished and closed intros left " + leaked
                + " every-tick timers running (one per intro, never shut down)");
    }
}
