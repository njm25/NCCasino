package org.nc.nccasino.games.Baccarat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.CurrencyProvider;
import org.nc.nccasino.currency.MoneyHelper;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.entities.Client;
import org.nc.nccasino.entities.Server;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Deck;
import org.nc.nccasino.payout.PayoutMessages;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.SessionRegistry;
import org.nc.nccasino.session.TerminableSession;

public class BaccaratServer extends Server {
    private final Map<BaccaratClient.BetOption, Double> totalBets = new HashMap<>();
    private final Map<UUID, Map<BaccaratClient.BetOption, Double>> playerBets = new HashMap<>();
    private final Map<Integer, UUID> seatMap = new HashMap<>(); // Maps seat slot to player UUID
    private final List<UUID> seatedPlayers = new ArrayList<>();
    private final Map<UUID, TerminableSession> ridingSessions = new HashMap<>();
    /**
     * The client of a player whose bets still ride after they closed the window or
     * disconnected mid-hand. It holds that hand's dealer-budget reservation, which
     * the hand's result must still settle.
     */
    private final Map<UUID, BaccaratClient> departedBudgetHolders = new HashMap<>();

    private int countdownTaskId = -1;
    /**
     * Every pending one-shot step of the current round (deal, draw, evaluate,
     * reset). Tracked so a table torn down mid-hand -- a dealer rebuilt by
     * /ncc reload -- can stop the hand after its players were refunded,
     * instead of leaving it to deal on in the background.
     */
    private final Set<BukkitTask> roundTasks = new HashSet<>();
    private int timeLeft;
    private Deck deck;
    private List<Card> playerHand = new ArrayList<>();
    private List<Card> bankerHand = new ArrayList<>();
    private String currentWinString=null;
    public BaccaratServer(UUID dealerId, Nccasino plugin, String internalName) {
        super(dealerId, plugin, internalName);
        this.timeLeft = plugin.getTimer(internalName); // Load timer from config
        int numberOfDecks;

        if (!plugin.getConfig().contains("dealers." + internalName + ".number-of-decks")) {
            numberOfDecks = 8;
            plugin.getConfig().set("dealers." + internalName + ".number-of-decks", numberOfDecks);
        } else {
            // Retrieve the current value
            int currentDecks = plugin.getConfig().getInt("dealers." + internalName + ".number-of-decks");
        
            // Check if the value is less than 1
            if (currentDecks <= 0) {
                numberOfDecks = 8;
                plugin.getConfig().set("dealers." + internalName + ".number-of-decks", numberOfDecks);
            }
            else if (currentDecks>10000){
                numberOfDecks = 10000;
                plugin.getConfig().set("dealers." + internalName + ".number-of-decks", numberOfDecks);
            }
            else{
                numberOfDecks=currentDecks;
            }
        }
        this.deck = new Deck(numberOfDecks); // Initialize the deck
    }

    @Override
    protected Client createClientForPlayer(Player player) {
        BaccaratClient client = new BaccaratClient(this, player, plugin, internalName);
        client.initializeUI(true, false,false);
        clients.put(player.getUniqueId(), client);
    
        // Send current hand totals (if hands are empty, this will send {-1, -1})
        int playerTotal = getBaccaratHandValue(playerHand);
        int bankerTotal = getBaccaratHandValue(bankerHand);
        client.onServerUpdate("UPDATE_HAND_TOTALS", new int[]{playerTotal, bankerTotal});
        client.onServerUpdate("UPDATE_TIMER", timeLeft);
        sendSeatUpdates();

        // If game is running, send the correct game state
        if (gameState == GameState.RUNNING) {
            client.onServerUpdate("CATCHUP_START", null);
            
    
            // **Send cards in the correct sequence, one at a time**
            if (playerHand.size() > 0) {
                client.onServerUpdate("DEAL_CARDS", Arrays.asList(playerHand.get(0)));
            }
            if (bankerHand.size() > 0) {
                client.onServerUpdate("DEAL_CARDS", Arrays.asList(bankerHand.get(0)));
            }
            if (playerHand.size() > 1) {
                client.onServerUpdate("DEAL_CARDS", Arrays.asList(playerHand.get(1)));
            }
            if (bankerHand.size() > 1) {
                client.onServerUpdate("DEAL_CARDS", Arrays.asList(bankerHand.get(1)));
            }
    
            // Send third-card draws if applicable
            if (playerHand.size() == 3) {
                client.onServerUpdate("PLAYER_DRAW", playerHand.get(2));
            }
            if (bankerHand.size() == 3) {
                client.onServerUpdate("BANKER_DRAW", bankerHand.get(2));
            }
            if(currentWinString!=null){
               client.onServerUpdate("RESULT", currentWinString);
            }
            client.onServerUpdate("CATCHUP_COMPLETE", null);

        }
    
        // Send current bet displays
        if (playerBets.containsKey(player.getUniqueId()) && gameState == GameState.RUNNING) {
            List<BetData> storedHistory = new ArrayList<>();
            for (Map.Entry<BaccaratClient.BetOption, Double> entry : playerBets.get(player.getUniqueId()).entrySet()) {
                storedHistory.add(new BetData(entry.getKey(), entry.getValue()));
            }
            client.onServerUpdate("RESTORE_BETS", storedHistory);
        }
        
        // Send current bet displays
        for (BaccaratClient.BetOption betType : totalBets.keySet()) {
            double totalBet = totalBets.get(betType);
            double playerBet = playerBets.getOrDefault(player.getUniqueId(), new HashMap<>()).getOrDefault(betType, 0.0);
            client.onServerUpdate("UPDATE_BET_DISPLAY", new BetDisplayData(betType, playerBet, totalBet));
        }
        
        // Start timer if this is the first player joining
        if (clients.size() == 1 && gameState == GameState.WAITING) {
            startTimer();
        }
    
        return client;
    }
    
        
    
    
    @Override
    public void onClientUpdate(Client client, String eventType, Object data) {
        Player player = client.getPlayer();
    
        switch (eventType) {
            case "PLAYER_LEFT_BEFORE_START":
            if (gameState == GameState.WAITING) {
                removeFromSeat(player);
                undoAllBets(player);
            }
            break;
            case "PLACE_BET":
            if (gameState == GameState.WAITING) {     
                if (data instanceof BetData) {
                    BetData bet = (BetData) data;
                    processBet(player, bet.betType, bet.amount);
                }
            }
            else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text(player, "baccarat.invalid-action"));
        
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text(player, "baccarat.bets-closed-place"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                return;
            }
                break;
            case "UNDO_BET":
            if (gameState == GameState.WAITING) {     
                if (data instanceof BetData) {
                    BetData bet = (BetData) data;
                    undoLastBet(player, bet.betType, bet.amount);
                }
            }
            else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text(player, "baccarat.invalid-action"));
        
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text(player, "baccarat.bets-closed-undo"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                return;
            }
                break;
            case "UNDO_ALL_BETS":
            if (gameState == GameState.WAITING) {     
                undoAllBets(player);
            }
            else {
                switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
                    case STANDARD:{
                        player.sendMessage(text(player, "baccarat.invalid-action"));
        
                        break;}
                    case VERBOSE:{
                        player.sendMessage(text(player, "baccarat.bets-closed-undo"));
                        break;     
                    }
                        case NONE:{
                        break;
                    }
                } 
                return;
            }
                break;
            case "SEAT_CLICK":
                if (data instanceof Integer slot) {
                    handleSeatClick(player, slot);
                }
                break;

            case "INVENTORY_OPEN":
                if (gameState == GameState.PAUSED) {
                    startTimer();
                }
                resumeGame();
                break;
            case "INVENTORY_CLOSE":
                if (clients.isEmpty() && totalBets.isEmpty()) {
                    pauseGame();
                }
                break;
        }
    }

    private void handleSeatClick(Player player, int slot) {
        UUID playerId = player.getUniqueId();

        if (seatMap.containsKey(slot)) {
            if (seatMap.get(slot).equals(playerId)) {
                // Leaving refunds every bet, so it is only allowed while bets are open.
                if (!mayLeaveSeat(gameState, playerBets.containsKey(playerId))) {
                    switch (plugin.getPreferences(playerId).getMessageSetting()) {
                        case STANDARD:
                            player.sendMessage(text(player, "baccarat.invalid-action"));
                            break;
                        case VERBOSE:
                            player.sendMessage(text(player, "baccarat.bets-closed"));
                            break;
                        case NONE:
                            break;
                    }
                    return;
                }
                // Player clicked their own seat -> Leave and refund
                removeFromSeat(player);
                if (SoundHelper.getSoundSafely("block.wooden_door.close", player) != null)player.playSound(player.getLocation(), Sound.BLOCK_WOODEN_DOOR_CLOSE,SoundCategory.MASTER, 1.0f, 1.0f); 
            }
        } else if (seatedPlayers.contains(playerId)) {
            switch (plugin.getPreferences(player.getUniqueId()).getMessageSetting()) {
                case STANDARD:
                    player.sendMessage(text(player, "baccarat.invalid-action"));
                    break;
                case VERBOSE:
                player.sendMessage(text(player, "baccarat.already-seated"));
                break;
                case NONE:
                    break;
            }
        } else {
            if (SoundHelper.getSoundSafely("block.wood.place", player) != null)player.playSound(player.getLocation(), Sound.BLOCK_WOOD_PLACE,SoundCategory.MASTER, 1.0f, 1.0f); 
            seatPlayer(player, slot);
        }
    }

    /** A seated player with live bets may stand up only before the hand is dealt. */
    static boolean mayLeaveSeat(GameState state, boolean hasBets) {
        return !hasBets || state != GameState.RUNNING;
    }

    private void seatPlayer(Player player, int slot) {
        UUID playerId = player.getUniqueId();

        seatedPlayers.add(playerId);
        seatMap.put(slot, playerId);
        sendSeatUpdates();
    }

    private void removeFromSeat(Player player) {
        UUID playerId = player.getUniqueId();

        seatedPlayers.remove(playerId);
        seatMap.values().removeIf(id -> id.equals(playerId));

        if (playerBets.containsKey(playerId)) {
            double totalRefund = playerBets.get(playerId).values().stream().mapToDouble(Double::doubleValue).sum();
            if (clients.get(playerId) instanceof BaccaratClient baccaratClient) {
                baccaratClient.refundPortfolio(MoneyHelper.clampNonNegative(MoneyHelper.bd(totalRefund)));
            }
            StakeLedger.end(plugin, playerId, internalName, totalRefund, totalRefund);
            creditPlayer(player, totalRefund);
            if (SoundHelper.getSoundSafely("entity.villager.work_cartographer", player) != null)
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_WORK_CARTOGRAPHER, SoundCategory.MASTER, 1.0f, 1.0f);
        }
        undoAllBets(player);
        sendSeatUpdates();
    }

    /**
     * Kicked players forfeit unconditionally, regardless of round phase —
     * no refund, no pending payout. Also strips their contribution out of
     * the shared totalBets display so it doesn't overstate what's actually
     * still in play.
     */
    void forfeitPlayer(UUID playerId) {
        clearRidingSession(playerId);
        seatedPlayers.remove(playerId);
        seatMap.values().removeIf(id -> id.equals(playerId));

        // A forfeit keeps the stake with the house -- a loss, not a refund --
        // so the reservation is released with nothing paid, exactly like an
        // ordinary loss settlement.
        BaccaratClient budgetHolder = takeBudgetHolder(playerId);
        if (budgetHolder != null) {
            budgetHolder.settlePortfolio(java.math.BigDecimal.ZERO);
        }
        StakeLedger.endAll(plugin, playerId, internalName, 0);

        Map<BaccaratClient.BetOption, Double> bets = playerBets.remove(playerId);
        if (bets != null) {
            for (Map.Entry<BaccaratClient.BetOption, Double> entry : bets.entrySet()) {
                double amount = entry.getValue();
                totalBets.computeIfPresent(entry.getKey(), (k, v) -> (v - amount) <= 0 ? null : v - amount);
            }
            broadcastBetDisplays();
        }
        sendSeatUpdates();
    }

    /**
     * A mid-hand disconnect (not a kick) frees the seat immediately for
     * someone else, but deliberately leaves playerBets untouched — that
     * bet still rides the hand to a real outcome in processPayouts,
     * resolved by UUID regardless of whether they're back online by then.
     */
    void releaseSeatForDisconnect(UUID playerId) {
        seatedPlayers.remove(playerId);
        seatMap.values().removeIf(id -> id.equals(playerId));
        sendSeatUpdates();
    }

    /** Schedules one step of the round, remembered until it runs so a teardown can cancel it. */
    private void later(Runnable step, long delayTicks) {
        BukkitTask[] self = new BukkitTask[1];
        self[0] = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            roundTasks.remove(self[0]);
            step.run();
        }, delayTicks);
        roundTasks.add(self[0]);
    }

    @Override
    protected boolean ownsSession(TerminableSession session) {
        return super.ownsSession(session) || ridingSessions.containsValue(session);
    }

    @Override
    protected void cancelScheduledTasks() {
        if (countdownTaskId != -1) {
            Bukkit.getScheduler().cancelTask(countdownTaskId);
            countdownTaskId = -1;
        }
        for (BukkitTask task : new ArrayList<>(roundTasks)) {
            task.cancel();
        }
        roundTasks.clear();
    }

    @Override
    public void removeClient(UUID uuid) {
        if (clients.get(uuid) instanceof BaccaratClient leaving
            && leaving.holdsBudgetCommitment() && playerBets.containsKey(uuid)) {
            departedBudgetHolders.put(uuid, leaving);
        }
        super.removeClient(uuid);
    }

    /**
     * The client whose reservation covers {@code playerId}'s bets: the open one, or
     * the one they left mid-hand (a player who reopens the table gets a new client
     * with no reservation of its own). Forgets the departed one, since each
     * reservation is settled exactly once.
     */
    BaccaratClient takeBudgetHolder(UUID playerId) {
        BaccaratClient departed = departedBudgetHolders.remove(playerId);
        if (clients.get(playerId) instanceof BaccaratClient open && (departed == null || open.holdsBudgetCommitment())) {
            return open;
        }
        return departed;
    }

    void registerRidingSession(UUID playerId) {
        TerminableSession session = ridingSessions.computeIfAbsent(
            playerId,
            RidingSession::new
        );
        SessionRegistry.register(playerId, session);
    }

    private void clearRidingSession(UUID playerId) {
        TerminableSession session = ridingSessions.remove(playerId);
        if (session != null) {
            SessionRegistry.unregister(playerId, session);
        }
    }

    private final class RidingSession implements TerminableSession {
        private final UUID playerId;

        private RidingSession(UUID playerId) {
            this.playerId = playerId;
        }

        @Override
        public void onSessionTerminated(UUID terminatedPlayerId, ExitReason reason) {
            if (!playerBets.containsKey(playerId)) {
                ridingSessions.remove(playerId, this);
                return;
            }
            if (reason == ExitReason.KICKED) {
                forfeitPlayer(playerId);
            } else if (reason == ExitReason.PLUGIN_DISABLE) {
                refundForShutdown(playerId);
            } else {
                // The hand is still live after an ordinary disconnect.
                SessionRegistry.register(playerId, this);
            }
        }
    }

    private void sendSeatUpdates() {
        for (Client client : clients.values()) {
            if (client instanceof BaccaratClient baccaratClient) {
                baccaratClient.onServerUpdate("UPDATE_SEATS", new HashMap<>(seatMap));
            }
        }
    }
    
    private void processBet(Player player, BaccaratClient.BetOption betType, double amount) {
        UUID playerId = player.getUniqueId();

        playerBets.putIfAbsent(playerId, new HashMap<>());
    
        // Accumulate this player's bet correctly
        playerBets.get(playerId).merge(betType, amount, (existing, newValue) -> (existing != null ? existing : 0.0) + (newValue != null ? newValue : 0.0));
    
        // Accumulate total bets correctly
        totalBets.merge(betType, amount, (existing, newValue) -> (existing != null ? existing : 0.0) + (newValue != null ? newValue : 0.0));
    
        // Broadcast a single update to ALL players
        for (Client c : clients.values()) {
            if (c instanceof BaccaratClient baccaratClient) {
                baccaratClient.onServerUpdate("UPDATE_BET_DISPLAY", new BetDisplayData(
                    betType, 
                    playerBets.getOrDefault(c.getPlayer().getUniqueId(), new HashMap<>()).getOrDefault(betType, 0.0), // Their personal bet
                    totalBets.get(betType) // Correct total bet
                ));
            }
        }
    }
    
    /**
     * What {@link #undoLastBet} would take back right now, without taking it:
     * lets the client release the dealer budget first and refuse the undo if
     * that cannot be saved.
     */
    double previewUndoLastBet(UUID playerId, BaccaratClient.BetOption betType, double amount) {
        if (gameState != GameState.WAITING || amount <= 0
            || !playerBets.containsKey(playerId) || !playerBets.get(playerId).containsKey(betType)) {
            return 0.0;
        }
        return Math.min(amount, playerBets.get(playerId).get(betType));
    }

    /**
     * Takes back up to {@code amount} of this player's bet on {@code betType}.
     *
     * @return what was actually removed: the only amount the client may refund,
     *     since its own bet history can be stale (a chair-leave already refunded
     *     the bets, or a past round's history)
     */
    double undoLastBet(Player player, BaccaratClient.BetOption betType, double amount) {
        UUID playerId = player.getUniqueId();
        if (gameState != GameState.WAITING || amount <= 0
            || !playerBets.containsKey(playerId) || !playerBets.get(playerId).containsKey(betType)) {
            return 0.0;
        }
        amount = Math.min(amount, playerBets.get(playerId).get(betType));
        double removed = amount;
    
        double remaining = playerBets.get(playerId).get(betType) - amount;
        if (remaining <= 0) {
            playerBets.get(playerId).remove(betType);
            // Every bet undone: no longer a bettor, so the hand doesn't "pay" them 0.
            if (playerBets.get(playerId).isEmpty()) {
                playerBets.remove(playerId);
            }
        } else {
            playerBets.get(playerId).put(betType, remaining);
        }
    
        totalBets.computeIfPresent(betType, (k, v) -> (v - removed) <= 0 ? null : v - removed);
    
        // Update bet displays correctly for EACH player
        for (Client c : clients.values()) {
            if (c instanceof BaccaratClient baccaratClient) {
                UUID clientId = c.getPlayer().getUniqueId();
    
                baccaratClient.onServerUpdate("UPDATE_BET_DISPLAY", new BetDisplayData(
                    betType, 
                    playerBets.getOrDefault(clientId, new HashMap<>()).getOrDefault(betType, 0.0), // THEIR personal bet
                    totalBets.getOrDefault(betType, 0.0) // Correct total bet
                ));
            }
        }
        return removed;
    }
    
    
    /**
     * Takes every bet of this player off the table.
     *
     * @return what was actually removed: the only amount the client may refund,
     *     since its own totals can be stale
     */
    double undoAllBets(Player player) {
        UUID playerId = player.getUniqueId();
        if (!playerBets.containsKey(playerId)) return 0.0;
    
        double removed = 0.0;
        for (BaccaratClient.BetOption betType : new ArrayList<>(playerBets.get(playerId).keySet())) {
            double amount = playerBets.get(playerId).get(betType);
            removed += amount;
            totalBets.computeIfPresent(betType, (k, v) -> (v - amount) <= 0 ? null : v - amount);
        }        
    
        playerBets.remove(playerId);
    
        // Send bet reset only to **this player**
        getOrCreateClient(player).onServerUpdate("RESET_BETS", null);
    
        // Send total bet update to **ALL players**
        broadcastBetDisplays();
    
        if (playerBets.isEmpty() && clients.isEmpty()) {
            pauseGame();
        }
        return removed;
    }

    /**
     * Sends every client the table totals together with its OWN total per bet.
     * A client stores that personal figure as what it has staked, so it must
     * never be another player's or a blanket zero.
     */
    private void broadcastBetDisplays() {
        for (Client c : clients.values()) {
            if (c instanceof BaccaratClient baccaratClient) {
                Map<BaccaratClient.BetOption, Double> own = playerBets.get(c.getPlayer().getUniqueId());
                for (BaccaratClient.BetOption betType : BaccaratClient.BetOption.values()) {
                    baccaratClient.onServerUpdate("UPDATE_BET_DISPLAY", new BetDisplayData(
                        betType,
                        own == null ? 0.0 : own.getOrDefault(betType, 0.0),
                        totalBets.getOrDefault(betType, 0.0)
                    ));
                }
            }
        }
    }

    /** Everything this player has staked on the table right now. */
    double getPlayerBetTotal(UUID playerId) {
        Map<BaccaratClient.BetOption, Double> bets = playerBets.get(playerId);
        return bets == null ? 0.0 : bets.values().stream().mapToDouble(Double::doubleValue).sum();
    }
    
    
    public double getTotalBetForType(BaccaratClient.BetOption betType) {
        return totalBets.getOrDefault(betType, 0.0);
    }

    public int getBettorCountForType(BaccaratClient.BetOption betType) {
        int count = 0;
        for (Map<BaccaratClient.BetOption, Double> bets : playerBets.values()) {
            if (bets.containsKey(betType)) {
                count++;
            }
        }
        return Math.max(1, count); // Ensure at least 1 bettor is always displayed
    }

    private void startTimer() {
        if (countdownTaskId != -1) return; // Timer is already running

        gameState = GameState.WAITING;
        timeLeft = plugin.getTimer(internalName);
              // Trigger rebet for all clients if enabled
              for (Client client : clients.values()) {
                if (client instanceof BaccaratClient baccaratClient) {
                    baccaratClient.reapplyPreviousBets();
                }
            }
        countdownTaskId = Bukkit.getScheduler().scheduleSyncRepeatingTask(plugin, () -> {
            if (timeLeft <= 0) {
                Bukkit.getScheduler().cancelTask(countdownTaskId);
                countdownTaskId = -1;
                // If no viewers and no bets, PAUSE instead of restarting timer
                if (clients.isEmpty() && totalBets.isEmpty()) {
                    pauseGame();
                    return;
                }
                gameState = GameState.RUNNING;

                // Otherwise, start the game
                startGame();
                return;
            }

            updateTimerDisplay(timeLeft);
            timeLeft--;

            if (timeLeft <= 6) {
                playCountdownSound();
            }

        }, 0L, 20L); // Run every second
    }
    
    private void pauseGame() {
        if (countdownTaskId != -1) {
            Bukkit.getScheduler().cancelTask(countdownTaskId);
            countdownTaskId = -1;
        }
        gameState = GameState.PAUSED;
        updateTimerDisplay(-1); // Remove timer
    }

    private void resumeGame() {
        if (gameState == GameState.PAUSED) {
            startTimer();
        }
    }

    private void updateTimerDisplay(int seconds) {
        broadcastUpdate("UPDATE_TIMER", seconds);
    }

    private void startGame() {
        if (clients.isEmpty() && totalBets.isEmpty()) {
            return; // Do nothing, just wait for players to return
        }
    
        updateTimerDisplay(-1); // Remove timer UI
        later(() -> {
            dealInitialCards();
        }, 20L);
        //evaluateHands();
    
  
    }
    
    private void dealInitialCards() {
        playerHand.clear();
        bankerHand.clear();
        // Reshuffle at the cut card: a shoe dealt to its last cards lets a
        // player who tracks them bet the pairs with an edge.
        if (deck.shouldReshuffleBeforeRound(2)) {
            deck.resetDeck();
        }
    
        // Correct Baccarat draw order
        later(() -> {
            playerHand.add(deck.dealCard());
            broadcastUpdate("DEAL_CARDS", Arrays.asList(playerHand.get(0)));
            updateHandTotals();
        }, 20L);
    
        later(() -> {
            bankerHand.add(deck.dealCard());
            broadcastUpdate("DEAL_CARDS", Arrays.asList(bankerHand.get(0)));
            updateHandTotals();
        }, 40L);
    
        later(() -> {
            playerHand.add(deck.dealCard());
            broadcastUpdate("DEAL_CARDS", Arrays.asList(playerHand.get(1)));
            updateHandTotals();
        }, 60L);
    
        later(() -> {
            bankerHand.add(deck.dealCard());
            broadcastUpdate("DEAL_CARDS", Arrays.asList(bankerHand.get(1)));
            updateHandTotals();
        }, 80L);

        later(() -> {
            if (playerHand.size() >= 2 && bankerHand.size() >= 2) {
                evaluateHands();
            } else {
                Bukkit.getLogger().warning("evaluateHands() called too early, retrying...");
                later(this::evaluateHands, 20L);
            }
        }, 100L);
    
      
    }
    
    
    private void evaluateHands() {
         if (playerHand.size() < 2 || bankerHand.size() < 2) {
            Bukkit.getLogger().warning("evaluateHands called too early! Delaying...");
            later(this::evaluateHands, 20L);
            return;
        }
        later(() -> {
            int playerTotal = getBaccaratHandValue(playerHand);
            int bankerTotal = getBaccaratHandValue(bankerHand);
    
            if (playerTotal >= 8 || bankerTotal >= 8) {
                determineWinner();
                return;
            }
    
            boolean playerDraws = playerTotal <= 5 && playerHand.size() < 3;
    
            if (playerDraws) {
                // Player draws a third card
                later(() -> {
                    playerHand.add(deck.dealCard());
                    broadcastUpdate("PLAYER_DRAW", playerHand.get(playerHand.size() - 1));
                    updateHandTotals();
    
                    int newPlayerTotal = getBaccaratHandValue(playerHand);
                    int playerThirdCard = getCardValue(playerHand.get(2));
    
                    // Now decide if banker draws
                    handleBankerDraw(newPlayerTotal, bankerTotal, playerThirdCard);
                }, 20L);
            } else {
                // If the player does not draw, check if banker should draw
                handleBankerDraw(playerTotal, bankerTotal, null);
            }
        }, 20L);
    }
    
    private void handleBankerDraw(int playerTotal, int bankerTotal, Integer playerThirdCard) {
        boolean bankerDraws = shouldBankerDraw(playerTotal, bankerTotal, playerThirdCard);
        
        if (bankerDraws) {
                drawBankerCard();
        } else {
            determineWinner();
        }
    }
    
    
    private void drawBankerCard() {
        later(() -> {
            bankerHand.add(deck.dealCard());
            broadcastUpdate("BANKER_DRAW", bankerHand.get(bankerHand.size() - 1));
            updateHandTotals();
            determineWinner();
        }, 20L);
    }
    
    private void updateHandTotals() {
        broadcastUpdate("UPDATE_HAND_TOTALS", new int[]{
            getBaccaratHandValue(playerHand), 
            getBaccaratHandValue(bankerHand)
        });
    }
    
    private int getBaccaratHandValue(List<Card> hand) {
        if (hand.isEmpty()) return -1; // Prevent IndexOutOfBoundsException
        int total = 0;
        for (Card card : hand) {
            total += getCardValue(card);
        }
        return total % 10; // Baccarat rule: only last digit matters
    }
    
    static boolean shouldBankerDraw(int playerTotal, int bankerTotal, Integer playerThirdCard) {
        if (bankerTotal <= 2) return true; // Banker always draws if total is 0, 1, or 2
        if (bankerTotal >= 7) return false; // Banker stands on 7+
    
        // If the player did NOT draw, banker draws if total is 5 or less
        if (playerThirdCard == null) return bankerTotal <= 5;
    
        // Player did draw, apply third-card rules
        return switch (bankerTotal) {
            case 3 -> playerThirdCard != 8;  // Banker draws unless Player's third card is 8
            case 4 -> playerThirdCard >= 2 && playerThirdCard <= 7;
            case 5 -> playerThirdCard >= 4 && playerThirdCard <= 7;
            case 6 -> playerThirdCard == 6 || playerThirdCard == 7;
            default -> false;
        };
    }

    private String handResult() {
        int playerTotal = getBaccaratHandValue(playerHand);
        int bankerTotal = getBaccaratHandValue(bankerHand);
        if (playerTotal > bankerTotal) {
            return "PLAYER_WINS";
        } else if (playerTotal < bankerTotal) {
            return "BANKER_WINS";
        }
        return "TIE";
    }

    private void determineWinner() {
        String result = handResult();
    
        broadcastUpdate("RESULT", result);
        currentWinString=result;
        processPayouts(result);

        // Clear bets synchronously now that they're paid, rather than
        // waiting for resetGame()'s 70-tick visual-reset delay — otherwise
        // a shutdown landing in that window still sees a payable-looking
        // bet for a hand that was already paid, and refundForShutdown
        // would queue a second payout on top of what processPayouts just
        // gave everyone.
        playerBets.clear();
        totalBets.clear();

        // Save the current bets before the game resets
        for (Client client : clients.values()) {
            if (client instanceof BaccaratClient &&client.rebetEnabled) {
                ((BaccaratClient) client).saveCurrentBets();
            }
        }
    
        resetGame();
    }
    
    
    /** What {@code bets} return, stake included, for {@code result} on the dealt hands. */
    private double grossPayout(Map<BaccaratClient.BetOption, Double> bets, String result) {
    	double payout = 0.0;
    	for (BaccaratClient.BetOption betType : bets.keySet()) {
    		double wager = bets.get(betType);
    		switch (betType) {
    			case PLAYER:
    				if (result.equals("PLAYER_WINS")) payout += wager * 2;
    				if (result.equals("TIE")) payout += wager ;
    				break;
    			case BANKER:
    				if (result.equals("BANKER_WINS")) payout += wager * 1.95; // 5% commission
    				if (result.equals("TIE")) payout += wager ;
    				break;
    			case TIE:
    				if (result.equals("TIE")) payout += wager * 9;
    				break;
    			case PLAYERPAIR:
    				if (playerHand.get(0).getRank() == playerHand.get(1).getRank()) payout += wager * 12;
    				break;
    			case BANKERPAIR:
    				if (bankerHand.get(0).getRank() == bankerHand.get(1).getRank()) payout += wager * 12;
    				break;
    		}
    	}
    	return payout;
    }

    private void processPayouts(String result) {
    	for (UUID playerId : playerBets.keySet()) {
    		Player player = Bukkit.getPlayer(playerId);
    		boolean online = player != null && player.isOnline();

    		double payout = 0.0;
    		double totalBet = 0.0;
    		Map<BaccaratClient.BetOption, Double> bets = playerBets.get(playerId);
    		
    		for (BaccaratClient.BetOption betType : bets.keySet()) {
    			double wager = bets.get(betType);
    			totalBet += wager; 
    		}
    		payout = grossPayout(bets, result);

			// Decide the final item-currency payout exactly once, before the
			// dealer settles -- applyProbabilisticRoundingIfDiscrete no-ops for
			// VAULT (fractional payouts pass through unchanged), so this is
			// safe to apply unconditionally here. Settlement, delivery,
			// pending-payout queuing and the player-facing message all now
			// share this one rounded value instead of the ledger settling on
			// the raw fractional amount while delivery independently re-rounds.
			payout = applyProbabilisticRoundingIfDiscrete(payout);

			// The dealer's books close here, at the moment the result is known --
			// before delivery, which may still queue the amount if the player is
			// offline. Whether the player is online only changes how the payout
			// is delivered, not whether the dealer has already paid it.
			BaccaratClient budgetHolder = takeBudgetHolder(playerId);
			if (budgetHolder != null) {
				budgetHolder.settlePortfolio(MoneyHelper.clampNonNegative(MoneyHelper.bd(payout)));
			}
			StakeLedger.end(plugin, playerId, internalName, totalBet, payout);

			CurrencyProvider provider = plugin.getCurrencyManager() != null ? plugin.getCurrencyManager().getProvider(internalName) : null;
			boolean isVault = provider != null && provider.getMode() == CurrencyMode.VAULT && provider instanceof VaultCurrencyProvider;

			if (isVault) {
				java.math.BigDecimal betAmount = MoneyHelper.clampNonNegative(MoneyHelper.bd(totalBet));
				java.math.BigDecimal payoutBD = MoneyHelper.clampNonNegative(MoneyHelper.bd(payout));
				java.math.BigDecimal displayPayout = MoneyHelper.roundDisplay(payoutBD);
				java.math.BigDecimal displayProfit = MoneyHelper.roundDisplay(payoutBD.subtract(betAmount));

				if (online) {
					boolean delivered = true;
					if (payoutBD.compareTo(java.math.BigDecimal.ZERO) > 0) {
						// deposit()'s boolean return exists specifically so a
						// committed, already-settled payout must not be
						// treated as paid when it wasn't -- queue it durably
						// instead of silently vanishing the money and still
						// telling the player they were paid.
						delivered = ((VaultCurrencyProvider) provider).deposit(player, internalName, payoutBD);
						if (!delivered) {
							queuePendingPayout(playerId, payoutBD.doubleValue());
						}
					}

					if (delivered) {
						switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
							case STANDARD:{
								player.sendMessage(text(
									player,
									"payout.paid",
									"amount",
									plugin.formatWagerDisplay(currencyMode, currencyName, displayPayout.doubleValue())
								));
								break;}
							case VERBOSE:{
								player.sendMessage(text(
									player,
									"payout.paid-with-profit",
									"amount",
									plugin.formatWagerDisplay(currencyMode, currencyName, displayPayout.doubleValue()),
									"profit",
									plugin.formatWagerDisplay(currencyMode, currencyName, displayProfit.doubleValue())
								));
								break;
							}
								case NONE:{
								break;
							}
						}
					}
				} else if (payoutBD.compareTo(java.math.BigDecimal.ZERO) > 0) {
					queuePendingPayout(playerId, payoutBD.doubleValue());
				}
			} else {
				// payout was already rounded once, above, before settlement.
				if (online) {
		    		if (payout > 0) {
		    			creditPlayer(player, payout);
		    		}
		    		switch(plugin.getPreferences(player.getUniqueId()).getMessageSetting()){
		    			case STANDARD:{
							player.sendMessage(text(
                                player,
                                "payout.paid",
                                "amount",
                                plugin.formatWagerDisplay(currencyMode, currencyName, payout)
                            ));
		    				break;}
		    			case VERBOSE:{
							player.sendMessage(text(
                                player,
                                "payout.paid-with-profit",
                                "amount",
                                plugin.formatWagerDisplay(currencyMode, currencyName, payout),
                                "profit",
                                plugin.formatWagerDisplay(currencyMode, currencyName, payout - totalBet)
                            ));
		    				break;
		    			}
		    				case NONE:{
		    				break;
		    			}
		    		}
				} else if (payout > 0) {
					queuePendingPayout(playerId, payout);
				}
			}

    		if (online) {
	    		if (payout > totalBet) {
	    			player.getWorld().spawnParticle(Particle.GLOW, player.getLocation(), 50);
	    			Random random = new Random();
	    			float[] possiblePitches = {0.5f, 0.8f, 1.2f, 1.5f, 1.8f,0.7f, 0.9f, 1.1f, 1.4f, 1.9f};
	    			for (int i = 0; i < 3; i++) {
	    				float chosenPitch = possiblePitches[random.nextInt(possiblePitches.length)];
	    				 if (SoundHelper.getSoundSafely("entity.player.levelup", player) != null)player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.MASTER,1.0f,chosenPitch);
	    			}
	    		} else if (payout == totalBet) {
	    			if (SoundHelper.getSoundSafely("item.shield.break", player) != null)player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BREAK,SoundCategory.MASTER,1.0f, 1.0f);
	    			player.getWorld().spawnParticle(Particle.SCRAPE, player.getLocation(), 20);
	    		} else {
	    			if (SoundHelper.getSoundSafely("entity.generic.explode", player) != null)player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE,SoundCategory.MASTER,1.0f, 1.0f);
	    			player.getWorld().spawnParticle(Particle.EXPLOSION, player.getLocation(), 20);
	    		}
    		}

            clearRidingSession(playerId);

    	}

    	resetGame();
    }

    /**
     * Queues a won bet as a durable pending payout when the player is
     * offline at the exact moment the hand resolves. This runs well after
     * any disconnect (through the deal/draw/evaluate task chain), so
     * checking online status here is reliable — not the same uncertain
     * timing window as resolving directly inside a quit/close handler.
     */
    private void queuePendingPayout(UUID playerId, double amount) {
    	queuePendingPayout(playerId, amount, PayoutMessages.disconnectedMidGameContext("Baccarat"));
    }

    private void queuePendingPayout(UUID playerId, double amount, String context) {
    	Material currencyMaterial = plugin.getCurrency(internalName);
    	PendingPayout pendingPayout = PendingPayout.create(
    		playerId,
    		"Baccarat",
    		internalName,
    		currencyMode,
    		currencyMaterial != null ? currencyMaterial.name() : null,
    		currencyName,
    		amount,
    		context
    	);
    	boolean persisted = (plugin.getPendingPayoutStore().addPendingPayout(pendingPayout) || plugin.getPendingPayoutStore().isHeld(pendingPayout));
    	if (!persisted) {
    		plugin.getLogger().warning("[NCCasino] Baccarat pending payout was refused (not recorded) for " + playerId + ".");
    	}
    }

    /**
     * The table is going away (server stop, /ncc reload, dealer rebuild) with
     * this player's bet still committed to an in-flight hand, and the
     * scheduled deal/draw/evaluate chain that would normally carry it to a
     * real outcome is about to be cancelled along with everything else.
     *
     * <p>Before the fourth card nothing is decided, so the wager is refunded
     * via the durable pending-payout store. From the fourth card on the
     * players have seen the hand: it is played out and paid on the spot
     * instead, or a teardown would hand back bets that had already lost.
     */
    void refundForShutdown(UUID playerId) {
        clearRidingSession(playerId);
        if (!playerBets.containsKey(playerId)) {
            return;
        }
        if (gameState == GameState.RUNNING && playerHand.size() >= 2 && bankerHand.size() >= 2) {
            settleHandForTeardown();
            return;
        }
    	Map<BaccaratClient.BetOption, Double> bets = playerBets.remove(playerId);
    	if (bets == null || bets.isEmpty()) {
    		return;
    	}

    	double total = bets.values().stream().mapToDouble(Double::doubleValue).sum();
		BaccaratClient budgetHolder = takeBudgetHolder(playerId);
		if (budgetHolder != null) {
			budgetHolder.refundPortfolio(MoneyHelper.clampNonNegative(MoneyHelper.bd(total)));
		}
    	for (Map.Entry<BaccaratClient.BetOption, Double> entry : bets.entrySet()) {
    		double amount = entry.getValue();
    		totalBets.computeIfPresent(entry.getKey(), (k, v) -> (v - amount) <= 0 ? null : v - amount);
    	}
    	broadcastBetDisplays();

    	if (total > 0) {
    		StakeLedger.end(plugin, playerId, internalName, total, total);
    		queuePendingPayout(playerId, total, PayoutMessages.serverRestartRefundContext("Baccarat"));
    	}
    }

    /**
     * Plays the dealt hand to its result in one pass and settles every bet on
     * it. Each bet leaves {@code playerBets} as it is settled, so neither this,
     * the per-player refund, nor a round task that still runs can pay or
     * release it a second time. Winnings go to the pending-payout store, as the
     * teardown refund does: the plugin may be disabling.
     */
    private void settleHandForTeardown() {
        drawRemainingCards();
        String result = handResult();
        for (UUID playerId : new ArrayList<>(playerBets.keySet())) {
            Map<BaccaratClient.BetOption, Double> bets = playerBets.remove(playerId);
            java.math.BigDecimal payout = MoneyHelper.clampNonNegative(MoneyHelper.bd(
                applyProbabilisticRoundingIfDiscrete(grossPayout(bets, result))));
            BaccaratClient budgetHolder = takeBudgetHolder(playerId);
            if (budgetHolder != null) {
                budgetHolder.settlePortfolio(payout);
            }
            StakeLedger.end(plugin, playerId, internalName,
                bets.values().stream().mapToDouble(Double::doubleValue).sum(), payout.doubleValue());
            if (payout.compareTo(java.math.BigDecimal.ZERO) > 0) {
                queuePendingPayout(playerId, payout.doubleValue(), PayoutMessages.committedResultContext("Baccarat"));
            }
            clearRidingSession(playerId);
        }
        totalBets.clear();
    }

    /**
     * The third-card draws of {@link #evaluateHands()}, without the timers.
     * Picks up wherever the timed chain stopped, and draws nothing when the
     * hand is already complete.
     */
    private void drawRemainingCards() {
        int playerTotal = getBaccaratHandValue(playerHand);
        int bankerTotal = getBaccaratHandValue(bankerHand);
        boolean natural = playerHand.size() == 2 && bankerHand.size() == 2
            && (playerTotal >= 8 || bankerTotal >= 8);
        if (natural || bankerHand.size() > 2) {
            return;
        }
        if (playerHand.size() == 2 && playerTotal <= 5) {
            playerHand.add(deck.dealCard());
        }
        Integer playerThirdCard = playerHand.size() > 2 ? getCardValue(playerHand.get(2)) : null;
        if (shouldBankerDraw(getBaccaratHandValue(playerHand), bankerTotal, playerThirdCard)) {
            bankerHand.add(deck.dealCard());
        }
    }

    /**
     * Apply probabilistic rounding for discrete (item-based) currencies so that
     * fractional expected values are preserved over time while still paying
     * whole-item amounts to players.
     */
    private double applyProbabilisticRoundingIfDiscrete(double value) {
    	if (value <= 0) {
    		return value;
    	}

    	if (plugin.getCurrencyManager() == null) {
    		return value;
    	}

    	CurrencyProvider provider = plugin.getCurrencyManager().getProvider(internalName);
    	if (provider == null) {
    		return value;
    	}

    	CurrencyMode mode = provider.getMode();
    	// Only apply to discrete, item-based currencies (STANDARD/CUSTOM)
    	if (mode != CurrencyMode.STANDARD && mode != CurrencyMode.CUSTOM) {
    		return value;
    	}

	return MoneyHelper.probabilisticItemAmount(
		value, java.util.concurrent.ThreadLocalRandom.current().nextDouble());
    }

private void resetGame() {
    later(() -> {
        currentWinString=null;
        playerBets.clear();
        totalBets.clear();
        playerHand.clear();
        bankerHand.clear();
        broadcastUpdate("RESET_BETS", null);
        broadcastUpdate("CLEAR_CARDS", null);
        broadcastUpdate("UPDATE_HAND_TOTALS", new int[]{-1, -1});

        List<UUID> toRemove = new ArrayList<>();
        for (UUID playerId : seatedPlayers) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null || !clients.containsKey(playerId)) {
                toRemove.add(playerId);
            }
        }
        for (UUID playerId : toRemove) {
            seatedPlayers.remove(playerId);
            seatMap.values().removeIf(id -> id.equals(playerId));
        }
        sendSeatUpdates();
        
        later(() -> {
        startTimer();
        }, 10L);
    }, 70L); // Delay before resetting for UI effects
}


    private int getCardValue(Card card) {
        return switch (card.getRank()) {
            case ACE -> 1;
            case TWO, THREE, FOUR, FIVE, SIX, SEVEN, EIGHT, NINE -> card.getRank().ordinal() + 2;
            default -> 0;
        };
    }

    private String text(Player player, String key, Object... placeholders) {
        return plugin.getLocalization().text(player, key, placeholders);
    }

}
