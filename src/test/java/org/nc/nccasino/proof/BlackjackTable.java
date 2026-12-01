package org.nc.nccasino.proof;

import static org.nc.nccasino.proof.BjBaccaratProofEnv.call;
import static org.nc.nccasino.proof.BjBaccaratProofEnv.get;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.games.Blackjack.BlackjackHand;
import org.nc.nccasino.games.Blackjack.BlackjackInventory;
import org.nc.nccasino.objects.Card;
import org.nc.nccasino.objects.Rank;
import org.nc.nccasino.objects.Suit;

/**
 * The repo's own real-controller Blackjack harness
 * (games/Blackjack/BlackjackControllerTestSupport, package-private) driven
 * from the proof package by reflection: a genuine BlackjackInventory, a
 * tick scheduler, and an exact-decimal Vault fake that records every
 * deposit (one balance shared by every player in that harness).
 */
final class BlackjackTable implements AutoCloseable {
    final Object harness;
    final BlackjackInventory inventory;
    final Nccasino plugin;
    final Object provider;
    final UUID dealerId;
    final String internalName;

    BlackjackTable() {
        this(Map.of());
    }

    BlackjackTable(Map<String, Object> dealerConfig) {
        try {
            Class<?> support = Class.forName("org.nc.nccasino.games.Blackjack.BlackjackControllerTestSupport");
            harness = call(support, "newHarness", new java.util.HashMap<>(dealerConfig));
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        inventory = (BlackjackInventory) get(harness, "inventory");
        plugin = (Nccasino) get(harness, "plugin");
        provider = get(harness, "currencyProvider");
        dealerId = (UUID) get(harness, "dealerId");
        internalName = (String) get(harness, "internalName");
    }

    org.nc.nccasino.budget.DealerBudgetService budget;

    /** A real LIMITED budget on the harness's temp folder, set up as BlackjackDealerBudgetIntegrationTest does. */
    org.nc.nccasino.budget.DealerBudgetService limitedBudget(long funding) {
        org.nc.nccasino.budget.DealerBudgetStore store = new org.nc.nccasino.budget.DealerBudgetStore(plugin);
        budget = new org.nc.nccasino.budget.DealerBudgetService(plugin, store);
        org.mockito.Mockito.when(plugin.getDealerBudgetService()).thenReturn(budget);
        plugin.getConfig().set("dealers." + internalName + ".budget.mode", "LIMITED");
        plugin.getConfig().set("dealers." + internalName + ".budget.underwriting-baseline", "100000");
        plugin.getConfig().set("dealers." + internalName + ".budget.guaranteed-worst-case-rounds", "1");
        store.ensureInitialFunding(internalName, org.nc.nccasino.budget.Money.of(1L), 1L);
        store.setBalance(internalName, org.nc.nccasino.budget.Money.ZERO);
        if (funding > 0) {
            store.deposit(internalName, org.nc.nccasino.budget.Money.of(funding));
        }
        return budget;
    }

    BigDecimal ledger() {
        return budget.store().liveBalance(internalName);
    }

    BigDecimal reserved() {
        return budget.store().reservedTotal(internalName);
    }

    /** Stakes of open bets held in escrow (the players' money, not in {@link #ledger}). */
    BigDecimal escrowed() {
        return budget.store().escrowedTotal(internalName);
    }

    java.io.File budgetFile() {
        return new java.io.File(new java.io.File(plugin.getDataFolder(), "data"), "dealer-budgets.yml");
    }

    void setNextWithdrawSucceeds(boolean ok) {
        call(provider, "setNextWithdrawSucceeds", ok);
    }

    void setBalance(double amount) {
        call(provider, "setBalance", amount);
    }

    double balance() {
        return ((Number) call(provider, "getBalance", (Player) null, internalName)).doubleValue();
    }

    @SuppressWarnings("unchecked")
    List<BigDecimal> deposits() {
        return new ArrayList<>((List<BigDecimal>) get(provider, "depositAttempts"));
    }

    double depositedTotal() {
        return deposits().stream().mapToDouble(BigDecimal::doubleValue).sum();
    }

    @SuppressWarnings("unchecked")
    List<BigDecimal> withdrawals() {
        return new ArrayList<>((List<BigDecimal>) get(provider, "withdrawAttempts"));
    }

    Player seat(String name, int seatIndex) {
        Player player = (Player) call(harness, "seatOnlinePlayer", UUID.randomUUID(), name);
        click(player, org.nc.nccasino.games.Blackjack.BlackjackSlotLayout.SEAT_SLOTS[seatIndex]);
        return player;
    }

    void click(Player player, int slot) {
        call(harness, "click", player, slot);
    }

    void commit(Player player, double amount) {
        call(inventory, "commitWagerForTest", player, amount);
    }

    void stack(List<Card> cards) {
        call(inventory, "stackDeckForTest", cards);
    }

    void start() {
        call(inventory, "beginStartTransitionForTest");
    }

    void advance(long ticks) {
        call(get(harness, "scheduler"), "advance", ticks);
    }

    void toActionableTurn() {
        call(harness, "advanceToActionableTurn", 20L, 80);
    }

    UUID currentPlayer() {
        return (UUID) call(inventory, "currentPlayerIdForTest");
    }

    boolean gameActive() {
        return (Boolean) call(inventory, "isGameActiveForTest");
    }

    @SuppressWarnings("unchecked")
    List<BlackjackHand> hands(Player player) {
        return (List<BlackjackHand>) call(inventory, "playerHandsForTest", player.getUniqueId());
    }

    double roundRefund(Player player) {
        return (Double) call(inventory, "totalRoundRefundForPlayerForTest", player.getUniqueId());
    }

    static List<Card> flat(Rank rank, int count) {
        List<Card> cards = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            cards.add(new Card(Suit.SPADES, rank));
        }
        return cards;
    }

    static int value(BlackjackHand hand) {
        return org.nc.nccasino.games.Blackjack.BlackjackRules.handValue(hand.getCards());
    }

    @Override
    public void close() {
        call(harness, "close");
    }
}
