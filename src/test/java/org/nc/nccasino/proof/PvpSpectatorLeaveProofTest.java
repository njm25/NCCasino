package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.util.UUID;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.games.CoinFlip.CoinFlipClient;
import org.nc.nccasino.games.CoinFlip.CoinFlipMode;
import org.nc.nccasino.games.CoinFlip.CoinFlipServer;
import org.nc.nccasino.games.RockPaperScissors.RockPaperScissorsClient;
import org.nc.nccasino.games.RockPaperScissors.RockPaperScissorsServer;
import org.nc.nccasino.games.RockPaperScissors.RpsMode;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.session.ExitReason;

/**
 * N2: both seated PvP players disconnect mid-round while a third player
 * watches the shared table. The real server's round end sends
 * PLAYER_LEAVE_ONE then PLAYER_LEAVE_TWO to every PvP viewer; the real
 * spectator client must handle both without throwing and show both chairs
 * empty afterwards.
 */
class PvpSpectatorLeaveProofTest {

    @TempDir
    File dataFolder;

    @Test
    void rpsSpectatorSurvivesBothSeatedPlayersLeaving() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            PendingPayoutStore pending = stubTable(env);
            when(env.plugin.getRockPaperScissorsMode(anyString())).thenReturn(RpsMode.PLAYER_VS_PLAYER);
            RockPaperScissorsServer server = new RockPaperScissorsServer(UUID.randomUUID(), env.plugin, "rps");

            MinesSlotsProofEnv.TestPlayer alice = seated(env);
            MinesSlotsProofEnv.TestPlayer bob = seated(env);
            MinesSlotsProofEnv.TestPlayer watcher = seated(env);
            Client aliceClient = server.getOrCreateClient(alice.player);
            Client bobClient = server.getOrCreateClient(bob.player);
            Client watcherClient = server.getOrCreateClient(watcher.player);
            assertTrue(watcherClient instanceof RockPaperScissorsClient, "the spectator runs the real RPS client");

            server.onClientUpdate(aliceClient, "PLAYER_SIT_ONE", null);
            server.onClientUpdate(bobClient, "PLAYER_SIT_TWO", null);
            server.onClientUpdate(aliceClient, "PLAYER_SUBMIT_BET", 10L);
            server.onClientUpdate(bobClient, "PLAYER_ACCEPT_BET", Boolean.FALSE);
            assertNotNull(field(watcherClient, RockPaperScissorsClient.class, "chairOneOccupant"),
                "precondition: the spectator sees chair 1 taken");
            assertNotNull(field(watcherClient, RockPaperScissorsClient.class, "chairTwoOccupant"),
                "precondition: the spectator sees chair 2 taken");

            // Both seated players disconnect mid-round (real termination path).
            env.online.remove(alice.player);
            env.online.remove(bob.player);
            when(alice.player.isOnline()).thenReturn(false);
            when(bob.player.isOnline()).thenReturn(false);
            ((RockPaperScissorsClient) aliceClient).onSessionTerminated(alice.id, ExitReason.DISCONNECTED);
            ((RockPaperScissorsClient) bobClient).onSessionTerminated(bob.id, ExitReason.DISCONNECTED);

            // The pick timer runs out with nobody picking: the round is voided and the chairs reset.
            Throwable thrown = runCatching(env, 400);
            if (thrown != null) {
                fail("BUG N2: Rock Paper Scissors round end threw " + thrown + " at " + thrown.getStackTrace()[0]
                    + " in the spectator's window (chair 1 already null when PLAYER_LEAVE_TWO arrived); spectator still shows chair 2 as "
                    + field(watcherClient, RockPaperScissorsClient.class, "chairTwoOccupant")
                    + " (money unaffected: pending records queued before the throw = "
                    + org.mockito.Mockito.mockingDetails(pending).getInvocations().size() + ")");
            }
            assertNull(field(watcherClient, RockPaperScissorsClient.class, "chairOneOccupant"));
            assertNull(field(watcherClient, RockPaperScissorsClient.class, "chairTwoOccupant"));
        }
    }

    @Test
    void coinFlipSpectatorSurvivesBothSeatedPlayersLeaving() throws Exception {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            PendingPayoutStore pending = stubTable(env);
            when(env.plugin.getCoinFlipMode(anyString())).thenReturn(CoinFlipMode.PLAYER_VS_PLAYER);
            CoinFlipServer server = new CoinFlipServer(UUID.randomUUID(), env.plugin, "coin");

            MinesSlotsProofEnv.TestPlayer alice = seated(env);
            MinesSlotsProofEnv.TestPlayer bob = seated(env);
            MinesSlotsProofEnv.TestPlayer watcher = seated(env);
            Client aliceClient = server.getOrCreateClient(alice.player);
            Client bobClient = server.getOrCreateClient(bob.player);
            Client watcherClient = server.getOrCreateClient(watcher.player);
            assertTrue(watcherClient instanceof CoinFlipClient, "the spectator runs the real Coin Flip client");

            server.onClientUpdate(aliceClient, "PLAYER_SIT_ONE", null);
            server.onClientUpdate(bobClient, "PLAYER_SIT_TWO", null);
            server.onClientUpdate(aliceClient, "PLAYER_SUBMIT_BET", 10L);
            server.onClientUpdate(bobClient, "PLAYER_ACCEPT_BET", Boolean.FALSE);
            assertNotNull(field(watcherClient, CoinFlipClient.class, "chairTwoOccupant"),
                "precondition: the spectator sees chair 2 taken");

            env.online.remove(alice.player);
            env.online.remove(bob.player);
            when(alice.player.isOnline()).thenReturn(false);
            when(bob.player.isOnline()).thenReturn(false);
            ((CoinFlipClient) aliceClient).onSessionTerminated(alice.id, ExitReason.DISCONNECTED);
            ((CoinFlipClient) bobClient).onSessionTerminated(bob.id, ExitReason.DISCONNECTED);

            Throwable thrown = runCatching(env, 600);
            if (thrown != null) {
                fail("BUG N2: Coin Flip round end threw " + thrown + " at " + thrown.getStackTrace()[0]
                    + " in the spectator's window; spectator still shows chair 2 as "
                    + field(watcherClient, CoinFlipClient.class, "chairTwoOccupant")
                    + " (pending records queued before the throw = "
                    + org.mockito.Mockito.mockingDetails(pending).getInvocations().size() + ")");
            }
            assertNull(field(watcherClient, CoinFlipClient.class, "chairOneOccupant"));
            assertNull(field(watcherClient, CoinFlipClient.class, "chairTwoOccupant"));
        }
    }

    /** Advances tick by tick; returns the first exception a task threw (Paper would log it and go on). */
    static Throwable runCatching(MinesSlotsProofEnv env, int ticks) {
        Throwable first = null;
        for (int i = 0; i < ticks; i++) {
            try {
                env.scheduler.advance(1);
            } catch (RuntimeException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        return first;
    }

    /** Heads get a SkullMeta (which is also Damageable, like every CraftMetaItem); everything else as the env has it. */
    static void skullAwareItems() {
        org.bukkit.inventory.ItemFactory factory = org.bukkit.Bukkit.getItemFactory();
        when(factory.getItemMeta(any(Material.class))).thenAnswer(call -> {
            Material type = call.getArgument(0);
            boolean head = type.name().endsWith("_HEAD") || type.name().endsWith("_SKULL");
            org.bukkit.inventory.meta.ItemMeta meta = head
                ? mock(org.bukkit.inventory.meta.SkullMeta.class,
                    org.mockito.Mockito.withSettings().extraInterfaces(org.bukkit.inventory.meta.Damageable.class))
                : mock(org.bukkit.inventory.meta.Damageable.class);
            when(meta.clone()).thenReturn(meta);
            return meta;
        });
    }

    static PendingPayoutStore stubTable(MinesSlotsProofEnv env) {
        skullAwareItems();
        when(env.plugin.getTimer(anyString())).thenReturn(2);
        when(env.plugin.getRpsModeSwitchingEnabled(anyString())).thenReturn(true);
        when(env.plugin.getCoinFlipModeSwitchingEnabled(anyString())).thenReturn(true);
        when(env.plugin.getRpsMaxChainRounds(anyString())).thenReturn(-1);
        when(env.plugin.getCoinFlipMaxChainRounds(anyString())).thenReturn(-1);
        PendingPayoutStore pending = mock(PendingPayoutStore.class);
        when(pending.addPendingPayout(any())).thenReturn(true);
        when(env.plugin.getPendingPayoutStore()).thenReturn(pending);
        return pending;
    }

    static MinesSlotsProofEnv.TestPlayer seated(MinesSlotsProofEnv env) {
        MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
        p.useInventory(new CraftLikeInventory().inventory);
        return p;
    }

    static Object field(Object target, Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

}
