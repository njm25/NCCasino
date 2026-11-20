package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.Stack;

import org.bukkit.Material;
import org.bukkit.entity.LivingEntity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Roulette.BettingTable;
import org.nc.nccasino.games.Roulette.RouletteInventory;
import org.nc.nccasino.objects.Pair;

/**
 * B25: a Roulette result schedules the betting table's repaint 25 ticks
 * later (BettingTable.java:592); the repaint ends with
 * Bukkit.getPlayer(playerId).updateInventory() (:131). A player who quits in
 * those 1.25 s must not make the repaint throw.
 */
class RouletteQuitRepaintProofTest {

    @TempDir
    File dataFolder;

    @Test
    void aPlayerWhoQuitsAfterTheResultIsNotRepainted() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            MinesSlotsProofEnv.TestPlayer player = PvpSpectatorLeaveProofTest.seated(env);
            RouletteInventory wheel = mock(RouletteInventory.class);
            LivingEntity dealer = mock(LivingEntity.class);
            when(dealer.getPersistentDataContainer()).thenReturn(AdminLifecycleProofTest.mapPdc());
            BettingTable table = new BettingTable(player.player, dealer, env.plugin, new Stack<Pair<String, Integer>>(),
                "roulette", wheel, 30);
            assertNotNull(table.getInventory(), "precondition: the table was built");

            // The ball lands on 17 while the player is online (no bets, so nothing is owed).
            table.processSpinResult(17, new Stack<>());
            env.scheduler.advance(10);

            // The player disconnects half a second later.
            env.online.remove(player.player);
            when(player.player.isOnline()).thenReturn(false);

            Throwable thrown = PvpSpectatorLeaveProofTest.runCatching(env, 40);
            if (thrown != null) {
                fail("BUG B25: the scheduled Roulette repaint for a player who quit threw " + thrown
                    + " at " + thrown.getStackTrace()[0]);
            }
        }
    }
}
