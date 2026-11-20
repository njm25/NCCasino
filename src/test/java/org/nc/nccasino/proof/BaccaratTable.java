package org.nc.nccasino.proof;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.nc.nccasino.entities.Server;
import org.nc.nccasino.games.Baccarat.BaccaratClient;
import org.nc.nccasino.games.Baccarat.BaccaratClient.BetOption;
import org.nc.nccasino.games.Baccarat.BaccaratServer;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Deck;

/**
 * A real {@link BaccaratServer} with real {@link BaccaratClient}s, driven
 * only through the clients' own click handler (the same entry point a
 * player's inventory click reaches) and the scheduler clock.
 */
final class BaccaratTable {
    static final String NAME = "bacc";
    static final int UNDO_ALL = 45;
    static final int UNDO_LAST = 46;
    static final int REBET = 53;

    final BjBaccaratProofEnv env;
    final BaccaratServer server;
    private final Map<UUID, BaccaratClient> clients = new HashMap<>();
    private int nextSeat = 37;

    BaccaratTable(BjBaccaratProofEnv env) {
        this.env = env;
        this.server = new BaccaratServer(UUID.randomUUID(), env.plugin, NAME);
    }

    /** Opens the table window for {@code player} (what DealerInteractListener does on a dealer click). */
    BaccaratClient open(Player player) {
        BaccaratClient client = (BaccaratClient) server.getOrCreateClient(player);
        clients.put(player.getUniqueId(), client);
        return client;
    }

    BaccaratClient client(Player player) {
        return clients.get(player.getUniqueId());
    }

    void click(Player player, int slot) {
        BaccaratClient client = client(player);
        client.handleClick(slot, player, BjBaccaratProofEnv.click(client, client.getInventory(), slot));
    }

    void sit(Player player) {
        click(player, nextSeat++);
    }

    void clickSeatOf(Player player, int seat) {
        click(player, seat);
    }

    @SuppressWarnings("unchecked")
    void chip(Player player, double value) {
        Map<Integer, Double> chips = (Map<Integer, Double>) BjBaccaratProofEnv.get(client(player), "chipValues");
        for (Map.Entry<Integer, Double> chip : chips.entrySet()) {
            if (chip.getValue() == value) {
                click(player, chip.getKey());
                return;
            }
        }
        throw new IllegalArgumentException("no chip " + value + " in " + chips);
    }

    static int slotOf(BetOption option) {
        return switch (option) {
            case PLAYERPAIR -> 19;
            case PLAYER -> 20;
            case TIE -> 22;
            case BANKER -> 23;
            case BANKERPAIR -> 25;
        };
    }

    void bet(Player player, BetOption option, double chip) {
        chip(player, chip);
        click(player, slotOf(option));
    }

    @SuppressWarnings("unchecked")
    Map<BetOption, Double> serverBetsOf(Player player) {
        Map<UUID, Map<BetOption, Double>> all = (Map<UUID, Map<BetOption, Double>>) BjBaccaratProofEnv.get(server, "playerBets");
        Map<BetOption, Double> mine = all.get(player.getUniqueId());
        return mine == null ? Map.of() : new HashMap<>(mine);
    }

    double serverTotalOf(Player player) {
        return serverBetsOf(player).values().stream().mapToDouble(Double::doubleValue).sum();
    }

    Server.GameState state() {
        return server.getGameState();
    }

    void stackShoe(List<Card> cards) {
        ((Deck) BjBaccaratProofEnv.get(server, "deck")).stackForTest(cards);
    }

    /** Advances tick by tick until {@code done} holds, at most {@code maxTicks}. */
    boolean advanceUntil(java.util.function.BooleanSupplier done, long maxTicks) {
        for (long t = 0; t < maxTicks; t++) {
            if (done.getAsBoolean()) {
                return true;
            }
            env.scheduler.advance(1);
        }
        return done.getAsBoolean();
    }
}
