package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.entities.Server;
import org.nc.nccasino.games.RockPaperScissors.RockPaperScissorsClient;
import org.nc.nccasino.games.RockPaperScissors.RockPaperScissorsServer;
import org.nc.nccasino.games.RockPaperScissors.RpsMode;
import org.nc.nccasino.games.RockPaperScissors.Throw;

/**
 * PF1: the server settles an RPS round from either its own fallback timer or
 * the client's echoed ANIMATION_FINISHED, and the echo is routed to whatever
 * match the player views at arrival. The audits' claim that a stale echo can
 * settle another match needs a moment, between the server's settlement and
 * the echo, where the player can switch views. Driven here with the real
 * server and real client on a scheduler that reproduces Paper 1.21.11's
 * CraftScheduler order, every reveal's echo lands in the same heartbeat as,
 * and after, the server's own settlement, and every view switch attempted
 * between the reveal and that heartbeat is refused.
 */
class RpsStaleCallbackProofTest {

    @TempDir
    File dataFolder;

    private record Event(int tick, String direction, String type) {
    }

    @Test
    void pveEchoNeverTrailsTheServerSettlement() {
        drivePve(false);
    }

    /**
     * Sensitivity check, not a finding: if a delay-0 timer started one tick
     * later (the reading the audits could not rule out), the same drive must
     * catch the echo trailing the settlement.
     */
    @Test
    void theDriveWouldCatchAnEchoOneTickLate() {
        org.junit.jupiter.api.Assertions.assertThrows(org.opentest4j.AssertionFailedError.class, () -> drivePve(true));
    }

    private void drivePve(boolean zeroDelayTimersStartNextTick) {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            ProofKit.PaperScheduler paper = new ProofKit.PaperScheduler();
            org.bukkit.scheduler.BukkitScheduler real = paper.asBukkit();
            if (zeroDelayTimersStartNextTick) {
                org.bukkit.scheduler.BukkitScheduler late = org.mockito.Mockito.mock(org.bukkit.scheduler.BukkitScheduler.class,
                    call -> {
                        Object[] args = call.getArguments().clone();
                        if (call.getMethod().getName().equals("runTaskTimer") && args.length == 4
                            && args[2] instanceof Long delay && delay == 0L) {
                            args[2] = 1L;
                        }
                        return call.getMethod().invoke(real, args);
                    });
                env.bukkit.when(Bukkit::getScheduler).thenReturn(late);
            } else {
                env.bukkit.when(Bukkit::getScheduler).thenReturn(real);
            }
            PvpSpectatorLeaveProofTest.stubTable(env);
            when(env.plugin.getRockPaperScissorsMode(anyString())).thenReturn(RpsMode.PLAYER_VS_DEALER);
            List<Event> log = new ArrayList<>();
            RecordingServer server = new RecordingServer(env.plugin, paper, log);
            MinesSlotsProofEnv.TestPlayer alice = PvpSpectatorLeaveProofTest.seated(env);
            Client client = server.getOrCreateClient(alice.player);
            server.onClientUpdate(client, "PLAYER_SIT_ONE", null);

            int decisive = 0;
            int deniedSwitches = 0;
            for (int round = 0; round < 400 && decisive < 25; round++) {
                if (!lastIs(log, "CHAIN_WIN")) {
                    server.onClientUpdate(client, "PLAYER_SUBMIT_BET", 10L);
                }
                server.onClientUpdate(client, "PLAYER_CHOOSE", Throw.values()[round % 3]);
                // Heartbeats until the round is settled (chain win or end) or tied back to a pick.
                for (int guard = 0; guard < 200; guard++) {
                    paper.heartbeat();
                    if (lastIs(log, "RETHROW")) {
                        break;
                    }
                    if (settledThisTick(log, paper.currentTick())) {
                        decisive++;
                        assertEchoSameHeartbeatAfterSettle(log, paper.currentTick());
                        break;
                    }
                    if (sawSince(log, "REVEAL")) {
                        // A click between heartbeats while the reveal plays: the switch must be refused.
                        int before = count(log, "TOGGLE_MODE_DENIED");
                        server.onClientUpdate(client, "PLAYER_TOGGLE_MODE", null);
                        assertEquals(before + 1, count(log, "TOGGLE_MODE_DENIED"),
                            "a view switch during the reveal must be refused (tick " + paper.currentTick() + ")");
                        deniedSwitches++;
                    }
                }
            }
            assertTrue(decisive >= 10, "precondition: enough decisive PvE reveals were driven (" + decisive + ") log " + summary(log));
            assertEveryEchoFollowsASettlementInItsHeartbeat(log);
            assertTrue(deniedSwitches > 0, "precondition: switches were attempted during reveals");
        }
    }

    @Test
    void pvpEchoNeverTrailsTheServerSettlement() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            ProofKit.PaperScheduler paper = new ProofKit.PaperScheduler();
            env.bukkit.when(Bukkit::getScheduler).thenReturn(paper.asBukkit());
            PvpSpectatorLeaveProofTest.stubTable(env);
            when(env.plugin.getTimer(anyString())).thenReturn(30);
            when(env.plugin.getRockPaperScissorsMode(anyString())).thenReturn(RpsMode.PLAYER_VS_PLAYER);
            List<Event> log = new ArrayList<>();
            RecordingServer server = new RecordingServer(env.plugin, paper, log);
            MinesSlotsProofEnv.TestPlayer alice = PvpSpectatorLeaveProofTest.seated(env);
            MinesSlotsProofEnv.TestPlayer bob = PvpSpectatorLeaveProofTest.seated(env);
            MinesSlotsProofEnv.TestPlayer carol = PvpSpectatorLeaveProofTest.seated(env);
            Client a = server.getOrCreateClient(alice.player);
            Client b = server.getOrCreateClient(bob.player);
            Client c = server.getOrCreateClient(carol.player);
            server.onClientUpdate(a, "PLAYER_SIT_ONE", null);
            server.onClientUpdate(b, "PLAYER_SIT_TWO", null);

            int decisive = 0;
            for (int round = 0; round < 30 && decisive < 6; round++) {
                if (!lastIs(log, "RETHROW")) {
                    server.onClientUpdate(a, "PLAYER_SUBMIT_BET", 10L);
                    server.onClientUpdate(b, "PLAYER_ACCEPT_BET", Boolean.FALSE);
                }
                server.onClientUpdate(a, "PLAYER_CHOOSE", Throw.ROCK);
                server.onClientUpdate(b, "PLAYER_CHOOSE", round % 2 == 0 ? Throw.PAPER : Throw.SCISSORS);
                for (int guard = 0; guard < 300; guard++) {
                    paper.heartbeat();
                    if (settledThisTick(log, paper.currentTick())) {
                        decisive++;
                        assertEchoSameHeartbeatAfterSettle(log, paper.currentTick());
                        break;
                    }
                    if (sawSince(log, "REVEAL")) {
                        int before = count(log, "TOGGLE_MODE_DENIED");
                        server.onClientUpdate(c, "PLAYER_TOGGLE_MODE", null);
                        assertEquals(before + 1, count(log, "TOGGLE_MODE_DENIED"),
                            "a spectator's view switch during the shared reveal must be refused");
                    }
                }
            }
            assertTrue(decisive >= 6, "precondition: decisive PvP reveals were driven (" + decisive + ")");
            assertEveryEchoFollowsASettlementInItsHeartbeat(log);
        }
    }

    private static String summary(List<Event> log) {
        StringBuilder b = new StringBuilder();
        String last = null;
        for (Event e : log) {
            if (e.type.equals("TOGGLE_MODE_DENIED") || e.type.equals("UPDATE_TIMER")) {
                continue;
            }
            String k = e.tick + e.direction + e.type;
            if (!k.equals(last)) {
                b.append(e.tick).append(e.direction).append(e.type).append(' ');
            }
            last = k;
        }
        return b.toString();
    }

    /** Server -> client ANIMATION_FINISHED or CHAIN_WIN means the round was settled server-side in this tick. */
    private static boolean settledThisTick(List<Event> log, int tick) {
        for (Event e : log) {
            if (e.tick == tick && e.direction.equals("s>c")
                && (e.type.equals("ANIMATION_FINISHED") || e.type.equals("CHAIN_WIN"))) {
                return true;
            }
        }
        return false;
    }

    private static void assertEchoSameHeartbeatAfterSettle(List<Event> log, int tick) {
        int settleIndex = -1;
        int echoIndex = -1;
        for (int i = 0; i < log.size(); i++) {
            Event e = log.get(i);
            if (e.tick != tick) {
                continue;
            }
            if (settleIndex < 0 && e.direction.equals("s>c")
                && (e.type.equals("ANIMATION_FINISHED") || e.type.equals("CHAIN_WIN"))) {
                settleIndex = i;
            }
            if (e.direction.equals("c>s") && e.type.equals("ANIMATION_FINISHED")) {
                echoIndex = i;
            }
        }
        assertTrue(echoIndex >= 0, "PF1: the client's echo must arrive in the settling heartbeat " + tick + "; log tail "
            + log.subList(Math.max(0, log.size() - 8), log.size()));
        assertTrue(echoIndex > settleIndex, "PF1: the server's fallback settles before the echo in heartbeat " + tick);
    }

    /** No echo may ever arrive in a heartbeat where the server had not already settled that round. */
    private static void assertEveryEchoFollowsASettlementInItsHeartbeat(List<Event> log) {
        int echoes = 0;
        for (int i = 0; i < log.size(); i++) {
            Event e = log.get(i);
            if (!(e.direction.equals("c>s") && e.type.equals("ANIMATION_FINISHED"))) {
                continue;
            }
            echoes++;
            boolean settledBefore = false;
            for (int j = i - 1; j >= 0 && log.get(j).tick == e.tick; j--) {
                Event f = log.get(j);
                if (f.direction.equals("s>c") && (f.type.equals("ANIMATION_FINISHED") || f.type.equals("CHAIN_WIN"))) {
                    settledBefore = true;
                }
            }
            assertTrue(settledBefore, "BUG PF1: an echo arrived in heartbeat " + e.tick
                + " with no server settlement before it in that heartbeat");
        }
        assertTrue(echoes > 0, "precondition: echoes were observed");
    }

    private static boolean lastIs(List<Event> log, String type) {
        for (int i = log.size() - 1; i >= 0; i--) {
            Event e = log.get(i);
            if (e.direction.equals("s>c") && !e.type.equals("UPDATE_TIMER") && !e.type.equals("TOGGLE_MODE_DENIED")
                && !e.type.equals("GET_CHAIRS")) {
                return e.type.equals(type);
            }
        }
        return false;
    }

    /** Whether a REVEAL went out after the last settlement/rethrow, i.e. a reveal is playing now. */
    private static boolean sawSince(List<Event> log, String type) {
        for (int i = log.size() - 1; i >= 0; i--) {
            Event e = log.get(i);
            if (!e.direction.equals("s>c")) {
                continue;
            }
            if (e.type.equals(type)) {
                return true;
            }
            if (e.type.equals("ANIMATION_FINISHED") || e.type.equals("CHAIN_WIN") || e.type.equals("RETHROW")
                || e.type.equals("TIE_REVEAL")) {
                return false;
            }
        }
        return false;
    }

    private static int count(List<Event> log, String type) {
        int n = 0;
        for (Event e : log) {
            if (e.type.equals(type)) {
                n++;
            }
        }
        return n;
    }

    private static final class RecordingServer extends RockPaperScissorsServer {
        private final ProofKit.PaperScheduler paper;
        private final List<Event> log;

        RecordingServer(Nccasino plugin, ProofKit.PaperScheduler paper, List<Event> log) {
            super(UUID.randomUUID(), plugin, "rps");
            this.paper = paper;
            this.log = log;
        }

        @Override
        protected Client createClientForPlayer(Player player) {
            return new RecordingClient(this, player, plugin, internalName, paper, log);
        }

        @Override
        public void onClientUpdate(Client client, String eventType, Object data) {
            if ("ANIMATION_FINISHED".equals(eventType)) {
                log.add(new Event(paper.currentTick(), "c>s", eventType));
            }
            super.onClientUpdate(client, eventType, data);
        }
    }

    private static final class RecordingClient extends RockPaperScissorsClient {
        private final ProofKit.PaperScheduler paper;
        private final List<Event> log;

        RecordingClient(Server server, Player player, Nccasino plugin, String internalName,
                        ProofKit.PaperScheduler paper, List<Event> log) {
            super(server, player, plugin, internalName);
            this.paper = paper;
            this.log = log;
        }

        @Override
        public void onServerUpdate(String eventType, Object data) {
            if (log != null) {
                log.add(new Event(paper.currentTick(), "s>c", eventType));
            }
            super.onServerUpdate(eventType, data);
        }
    }
}
