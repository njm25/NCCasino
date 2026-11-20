package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Mob;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.entities.JockeyManager;
import org.nc.nccasino.proof.ProofKit.PaperScheduler;

/**
 * Item 13, B16: a chunk load builds two {@link JockeyManager}s for the same
 * vanilla dealer in one tick ({@code Nccasino.reloadDealer} builds one, the
 * chunk-load listener the next). Each cancels the tracked look task, then
 * starts its own after a delay, so two every-tick look tasks run for the
 * dealer, one of them untracked.
 */
class ChunkLoadLookTaskProofTest {

    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<JavaPlugin> javaPlugin;
    private PaperScheduler scheduler;

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        javaPlugin = mockStatic(JavaPlugin.class);
        scheduler = new PaperScheduler();
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler.asBukkit());
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("JockeyProof"));
        Nccasino plugin = mock(Nccasino.class);
        when(plugin.isEnabled()).thenReturn(true);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenReturn(plugin);
    }

    @AfterEach
    void tearDown() {
        javaPlugin.close();
        bukkit.close();
    }

    private Mob dealer() {
        Mob mob = mock(Mob.class);
        when(mob.getUniqueId()).thenReturn(UUID.randomUUID());
        when(mob.isValid()).thenReturn(true);
        when(mob.isDead()).thenReturn(false);
        when(mob.getPassengers()).thenReturn(List.of());
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(world.getNearbyEntities(any(Location.class), org.mockito.ArgumentMatchers.anyDouble(),
            org.mockito.ArgumentMatchers.anyDouble(), org.mockito.ArgumentMatchers.anyDouble())).thenReturn(List.of());
        when(mob.getWorld()).thenReturn(world);
        when(mob.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        when(mob.getNearbyEntities(org.mockito.ArgumentMatchers.anyDouble(), org.mockito.ArgumentMatchers.anyDouble(),
            org.mockito.ArgumentMatchers.anyDouble())).thenReturn(List.of());
        return mob;
    }

    @Test
    void controlOneManagerStartsOneTask() {
        int before = scheduler.liveRepeating();
        new JockeyManager(dealer());
        scheduler.advance(40);
        assertEquals(1, scheduler.liveRepeating() - before, "precondition: one manager runs one look task");
    }

    @Test
    void chunkLoadStartsTwoLookTasksForOneDealer() {
        Mob mob = dealer();
        int before = scheduler.liveRepeating();
        // DealerInitializeListener.onChunkLoad: plugin.reloadDealer(mob) -> new JockeyManager(mob),
        // then the listener's own new JockeyManager(mob), in the same task.
        new JockeyManager(mob);
        new JockeyManager(mob);
        scheduler.advance(40);
        assertEquals(1, scheduler.liveRepeating() - before,
            "BUG B16: one chunk load left " + (scheduler.liveRepeating() - before) + " every-tick look tasks for one dealer");
    }
}
