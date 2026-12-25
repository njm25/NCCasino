package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.budget.Commitment;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.budget.DealerBudgetStore;
import org.nc.nccasino.budget.Exposure;
import org.nc.nccasino.budget.Money;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.VaultCurrencyProvider;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.OverflowBankStore;
import org.nc.nccasino.payout.PayoutMessages;
import org.nc.nccasino.payout.PendingPayout;
import org.nc.nccasino.payout.PendingPayoutStore;
import org.nc.nccasino.payout.StakeLedger;

/**
 * Every crash point against every save point, on the real stores. A script of
 * casino events runs on a small stand-in for a server whose player file is
 * saved after a chosen step. The disk (the data folder, the saved player file
 * and the saved economy) is recorded at every step and also inside the steps,
 * each time the code touches the player, the inventory or the plugin. Each
 * recorded disk is then started as if the server had died right there, the
 * player rejoins, and the money is counted; the recovery itself is recorded and
 * killed the same way.
 */
class StakeLedgerCrashTest {

    private static final String DEALER = "slots";
    private static final int PURSE = 200;
    private static final BankedCurrency EMERALD = new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald");

    @TempDir
    File root;

    // ---- the stand-in server ----------------------------------------------------

    /** What one player's file holds. */
    private record PlayerFile(int items, Map<String, Object> data) { }

    private record Disk(Map<String, String> files, Map<UUID, PlayerFile> players, Map<UUID, Double> economy, String at) {
        String key() {
            return files + "|" + players + "|" + economy;
        }
    }

    private static final class Person {
        final UUID id;
        final Player player = mock(Player.class);
        final CraftLikeInventory inventory = new CraftLikeInventory();
        final Map<String, Object> data = new HashMap<>();
        final int room;

        Person(UUID id, int room) {
            this.id = id;
            this.room = room;
        }

        int items() {
            int total = 0;
            for (ItemStack stack : inventory.slots) {
                total += stack != null && stack.getType() == Material.EMERALD ? stack.getAmount() : 0;
            }
            return total;
        }

        void fill(int items) {
            Arrays.fill(inventory.slots, null);
            int left = items;
            for (int i = 0; i < CraftLikeInventory.STORAGE; i++) {
                if (i >= room) {
                    inventory.slots[i] = new ItemStack(Material.DIRT, 64);
                } else if (left > 0) {
                    inventory.slots[i] = new ItemStack(Material.EMERALD, Math.min(64, left));
                    left -= inventory.slots[i].getAmount();
                }
            }
            assertEquals(0, left, "precondition: the purse fits");
        }
    }

    private final class Server implements AutoCloseable {
        final MinesSlotsProofEnv env;
        final File live = new File(root, "live-" + UUID.randomUUID());
        final boolean limited;
        final CurrencyMode mode;
        final Map<UUID, Person> people = new LinkedHashMap<>();
        Map<UUID, PlayerFile> playerFiles = new LinkedHashMap<>();
        Map<UUID, Double> economyFile = new LinkedHashMap<>();
        final Map<String, Disk> disks = new LinkedHashMap<>();
        final Map<UUID, Commitment> commitments = new HashMap<>();
        String step = "start";
        boolean recording;
        boolean busy;
        int rounds;
        StakeLedger ledger;
        PendingPayoutStore pending;
        DealerBudgetStore budgetStore;
        DealerBudgetService budget;

        Server(CurrencyMode mode, boolean limited, int room, UUID... ids) {
            this.mode = mode;
            this.limited = limited;
            env = new MinesSlotsProofEnv(live, mode, Material.EMERALD);
            env.config.set("dealers.slots.game", "Slots");
            env.config.set("payouts.overflow-mode", "BANK");
            if (limited) {
                env.config.set("dealers.slots.budget.mode", "LIMITED");
                env.config.set("dealers.slots.budget.underwriting-baseline", "1000");
                env.config.set("dealers.slots.budget.guaranteed-worst-case-rounds", "1");
            }
            when(env.plugin.getStakeLedger()).thenAnswer(call -> {
                record();
                return ledger;
            });
            for (UUID id : ids) {
                Person person = new Person(id, room);
                wire(person);
                people.put(id, person);
                person.fill(mode == CurrencyMode.VAULT ? 0 : PURSE);
                env.economy.set(id, mode == CurrencyMode.VAULT ? PURSE : 0);
            }
            boot();
            if (limited) {
                // A dealer nobody has bet at yet has no entry; make it stand at its baseline of 1000.
                UUID first = UUID.randomUUID();
                Commitment opened = budget.reserve(DEALER, first, "Slots", "first", EMERALD, Exposure.of(1, 2));
                budget.settle(DEALER, opened, Money.of(1));
                assertEquals(1000, house(), "precondition: the dealer stands at its baseline");
            }
            people.values().forEach(this::join);
            savePlayers();
            saveEconomy();
        }

        private void wire(Person person) {
            Player player = person.player;
            when(player.getUniqueId()).thenReturn(person.id);
            when(player.getName()).thenReturn("p");
            when(player.isOnline()).thenAnswer(call -> env.online.contains(player));
            when(player.getInventory()).thenAnswer(call -> {
                record();
                return person.inventory.inventory;
            });
            PersistentDataContainer container = mock(PersistentDataContainer.class);
            when(container.get(any(), any())).thenAnswer(call -> person.data.get(call.getArgument(0).toString()));
            doAnswer(call -> {
                record();
                person.data.put(call.getArgument(0).toString(), call.getArgument(2));
                return null;
            }).when(container).set(any(), any(), any());
            when(player.getPersistentDataContainer()).thenReturn(container);
            doAnswer(call -> {
                record();
                save(person);
                record();
                return null;
            }).when(player).saveData();
        }

        void save(Person person) {
            playerFiles.put(person.id, new PlayerFile(person.items(), new HashMap<>(person.data)));
        }

        void savePlayers() {
            people.values().stream().filter(p -> env.online.contains(p.player)).forEach(this::save);
        }

        void saveEconomy() {
            economyFile = new LinkedHashMap<>(env.economy.balances);
        }

        /** onEnable's order. */
        void boot() {
            pending = new PendingPayoutStore(env.plugin);
            when(env.plugin.getPendingPayoutStore()).thenReturn(pending);
            ledger = null;
            ledger = new StakeLedger(env.plugin);
            env.enableOverflowBank("BANK");
            when(env.plugin.getDealerBudgetService()).thenReturn(null);
            budgetStore = new DealerBudgetStore(env.plugin);
            budgetStore.closeReservationsFromEarlierRuns();
            budget = new DealerBudgetService(env.plugin, budgetStore);
            when(env.plugin.getDealerBudgetService()).thenReturn(budget);
            commitments.clear();
        }

        void join(Person person) {
            env.online.add(person.player);
            ledger.playerPresent(person.player, true);
            pending.attemptDeliver(person.player);
            env.plugin.getOverflowBankService().claimAll(person.player);
        }

        void quit(Person person) {
            ledger.playerLeft(person.id);
            env.online.remove(person.player);
            save(person);
            env.scheduler.advance(1);
        }

        /** The disk as it is this instant. */
        void record() {
            if (!recording || busy) {
                return;
            }
            busy = true;
            try {
                Map<String, String> files = new TreeMap<>();
                try (Stream<Path> all = Files.walk(live.toPath())) {
                    for (Path path : all.filter(Files::isRegularFile).toList()) {
                        files.put(live.toPath().relativize(path).toString(),
                            Files.readString(path));
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                Disk disk = new Disk(files, new LinkedHashMap<>(playerFiles), new LinkedHashMap<>(economyFile), step);
                disks.putIfAbsent(disk.key(), disk);
            } finally {
                busy = false;
            }
        }

        List<Disk> taken() {
            List<Disk> all = new ArrayList<>(disks.values());
            disks.clear();
            return all;
        }

        /** The machine comes back with exactly this on its disk. */
        void restart(Disk disk) {
            recording = false;
            ledger.close();
            try {
                Path folder = live.toPath();
                try (Stream<Path> all = Files.walk(folder)) {
                    for (Path path : all.filter(Files::isRegularFile).toList()) {
                        Files.delete(path);
                    }
                }
                for (Map.Entry<String, String> file : disk.files().entrySet()) {
                    Path path = folder.resolve(file.getKey());
                    Files.createDirectories(path.getParent());
                    Files.writeString(path, file.getValue());
                }
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            env.online.clear();
            playerFiles = new LinkedHashMap<>(disk.players());
            economyFile = new LinkedHashMap<>(disk.economy());
            env.economy.balances.clear();
            env.economy.balances.putAll(disk.economy());
            for (Person person : people.values()) {
                PlayerFile file = disk.players().get(person.id);
                person.fill(file.items());
                person.data.clear();
                person.data.putAll(file.data());
            }
            boot();
        }

        /** What the player owns, wherever it is. */
        double owned(UUID id) {
            double total = mode == CurrencyMode.VAULT ? env.economy.balance(id) : people.get(id).items();
            for (PendingPayout payout : pending.getPending(id)) {
                total += payout.amount();
            }
            return total + env.plugin.getOverflowBankStore().totalUnits(id);
        }

        double house() {
            return limited ? budgetStore.liveBalance(DEALER).doubleValue() : 0;
        }

        // ---- casino events, in the order the games do them ----

        void bet(UUID id, int amount) {
            Commitment open = commitments.get(id);
            Commitment next = open == null
                ? budget.reserve(DEALER, id, "Slots", "round-" + (++rounds) + "-" + UUID.randomUUID(), EMERALD, Exposure.of(amount, amount * 3L))
                : budget.increase(DEALER, open, Exposure.of(amount, amount * 6L), Money.of(amount), "more-" + UUID.randomUUID());
            assertTrue(next.isAccepted(), "precondition: covered");
            commitments.put(id, next);
            record();
            assertEquals(amount, env.currencyManager.getProvider(DEALER).withdraw(people.get(id).player, DEALER, amount));
            record();
        }

        void refund(UUID id, int amount) {
            settle(id, amount, amount);
        }

        void settle(UUID id, int stake, int payout) {
            budget.settle(DEALER, commitments.remove(id), Money.of(payout));
            record();
            ledger.settled(id, DEALER, stake, payout);
            record();
            pay(id, payout);
        }

        void pay(UUID id, int amount) {
            Player player = people.get(id).player;
            if (amount <= 0) {
                return;
            }
            if (!env.online.contains(player)) {
                pending.addPendingPayout(PendingPayout.create(id, "Slots", DEALER, mode, "EMERALD", "Emerald", amount,
                    PayoutMessages.disconnectedMidGameContext("Slots")));
            } else if (mode == CurrencyMode.VAULT) {
                ((VaultCurrencyProvider) env.currencyManager.getProvider(DEALER)).deposit(player, DEALER, BigDecimal.valueOf(amount));
            } else {
                assertTrue(env.plugin.getOverflowBankService().deliver(player, EMERALD, amount).settled());
            }
            record();
        }

        @Override
        public void close() {
            ledger.close();
            env.close();
        }
    }

    // ---- scripts --------------------------------------------------------------------

    private record Script(String name, List<Consumer<Server>> steps) { }

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    private static List<Script> scripts() {
        return List.of(
            new Script("loss", List.of(s -> s.bet(A, 10), s -> s.settle(A, 10, 0))),
            new Script("win", List.of(s -> s.bet(A, 10), s -> s.settle(A, 10, 30))),
            new Script("push", List.of(s -> s.bet(A, 10), s -> s.settle(A, 10, 10))),
            new Script("added bets, then a win", List.of(s -> s.bet(A, 10), s -> s.bet(A, 20), s -> s.settle(A, 30, 60))),
            new Script("added bets, then a loss", List.of(s -> s.bet(A, 10), s -> s.bet(A, 20), s -> s.settle(A, 30, 0))),
            new Script("rounds in a row", List.of(s -> s.bet(A, 10), s -> s.settle(A, 10, 30), s -> s.bet(A, 40),
                s -> s.settle(A, 40, 0), s -> s.bet(A, 5), s -> s.settle(A, 5, 10))),
            new Script("leaves, then wins", List.of(s -> s.bet(A, 10), s -> s.quit(s.people.get(A)), s -> s.settle(A, 10, 30),
                s -> s.join(s.people.get(A)), s -> s.bet(A, 7))),
            new Script("leaves, then loses", List.of(s -> s.bet(A, 10), s -> s.quit(s.people.get(A)), s -> s.settle(A, 10, 0),
                s -> s.join(s.people.get(A)))),
            new Script("win decided, paid a second later", List.of(s -> s.bet(A, 10), s -> {
                s.budget.settle(DEALER, s.commitments.remove(A), Money.of(30));
                s.record();
                s.ledger.known(A, DEALER, 30);
                s.record();
            }, s -> {
                s.ledger.settled(A, DEALER, 10, 30);
                s.pay(A, 30);
            })));
    }

    /** Every crash point, and a second crash during a share of the recoveries. */
    @TestFactory
    Stream<DynamicTest> aCrashAnywhereNeverMakesOrLosesMoney() {
        return all(9);
    }

    /** The same with a second crash at every point of every recovery. */
    @TestFactory
    @Tag("slow")
    Stream<DynamicTest> twoCrashesAnywhereNeverMakeOrLoseMoney() {
        return all(1);
    }

    private Stream<DynamicTest> all(int every) {
        List<DynamicTest> tests = new ArrayList<>();
        for (CurrencyMode mode : List.of(CurrencyMode.STANDARD, CurrencyMode.VAULT)) {
            for (boolean limited : new boolean[] {false, true}) {
                for (int room : mode == CurrencyMode.VAULT ? new int[] {36} : new int[] {36, 4}) {
                    for (Script script : scripts()) {
                        tests.add(DynamicTest.dynamicTest(mode + (limited ? " limited " : " unlimited ")
                            + (room == 4 ? "full inventory " : "") + script.name(), () -> check(mode, limited, room, script, every)));
                    }
                }
            }
        }
        return tests.stream();
    }

    private void check(CurrencyMode mode, boolean limited, int room, Script script, int every) {
        int recoveries = 0;
        List<String> wrong = new ArrayList<>();
        Set<String> examples = new LinkedHashSet<>();
        int crashes = 0;
        int short1 = 0;
        try (Server server = new Server(mode, limited, room, A)) {
            Disk clean = snapshotOf(server);
            // -1: never saved after the first bet; otherwise saved right after that step.
            for (int savedAfter = -1; savedAfter < script.steps().size(); savedAfter++) {
                server.restart(clean);
                server.people.values().forEach(server::join);
                double start = server.owned(A) + server.house();
                double startHouse = server.house();
                List<Double> worth = new ArrayList<>(List.of(server.owned(A)));
                server.disks.clear();
                server.recording = true;
                for (int i = 0; i < script.steps().size(); i++) {
                    server.step = "step " + i + ", saved after " + savedAfter;
                    server.record();
                    script.steps().get(i).accept(server);
                    if (savedAfter == i) {
                        server.savePlayers();
                        server.saveEconomy();
                    }
                    server.record();
                    worth.add(server.owned(A) + server.ledger.openStake(A, DEALER).doubleValue());
                }
                for (Disk disk : server.taken()) {
                    server.restart(disk);
                    server.recording = recoveries++ % every == 0;
                    server.step = disk.at() + " > rejoin";
                    server.record();
                    server.people.values().forEach(server::join);
                    server.record();
                    crashes++;
                    short1 += judge(server, disk.at(), start, startHouse, worth, limited, wrong, examples);
                    for (Disk again : server.taken()) {
                        server.restart(again);
                        server.people.values().forEach(server::join);
                        crashes++;
                        short1 += judge(server, again.at() + " > killed again", start, startHouse, worth, limited, wrong, examples);
                    }
                }
            }
        }
        System.out.println("[crash points] " + mode + " limited=" + limited + " room=" + room + " " + script.name()
            + ": " + crashes + " kills, " + short1 + " of them short");
        examples.stream().limit(6).forEach(example -> System.out.println("[short] " + example));
        assertTrue(wrong.isEmpty(), wrong.size() + " of " + crashes + ":\n" + String.join("\n", wrong.subList(0, Math.min(12, wrong.size()))));
        if (mode == CurrencyMode.STANDARD) {
            assertEquals(0, short1, "item money went missing: " + examples);
        }
    }

    private Disk snapshotOf(Server server) {
        server.recording = true;
        server.record();
        Disk disk = server.taken().get(0);
        server.recording = false;
        return disk;
    }

    /** @return 1 when money is missing where that is allowed (Vault, and the gap between two files), else 0 */
    private int judge(Server server, String at, double start, double startHouse, List<Double> worth,
            boolean limited, List<String> wrong, Set<String> examples) {
        double most = worth.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
        double least = worth.stream().mapToDouble(Double::doubleValue).min().orElseThrow();
        double owned = server.owned(A);
        double total = owned + server.house();
        String state = " -- player " + owned + ", dealer " + server.house() + " (from " + (start - startHouse) + " and " + startHouse + ")";
        if (server.ledger.openStake(A, DEALER).signum() != 0) {
            wrong.add(at + ": a stake is still open" + state);
        }
        if (owned > most + 1e-6) {
            wrong.add(at + ": the player has more than at any time before the crash" + state);
        } else if (limited && total > start + 1e-6) {
            wrong.add(at + ": money was created" + state);
        } else if (limited && total < start - 1e-6 || owned < least - 1e-6) {
            examples.add(at + state);
            return 1;
        }
        return 0;
    }

    // ---- a bet that stays open for longer than economies usually take to save ---------

    /**
     * A Vault bet can be open for a long time. Its age says nothing about whether
     * the economy ever saved the withdrawal, so after a crash the balance decides.
     */
    @TestFactory
    Stream<DynamicTest> anOldOpenVaultBetIsNotRepaidWhenTheEconomyLostTheWithdrawal() {
        List<DynamicTest> tests = new ArrayList<>();
        for (boolean limited : new boolean[] {false, true}) {
            for (boolean rewritten : new boolean[] {false, true}) {
                String name = (limited ? "limited" : "unlimited") + (rewritten ? ", journal rewritten" : "");
                tests.add(DynamicTest.dynamicTest("withdrawal lost, " + name, () -> oldBet(limited, rewritten, -1, 0)));
                tests.add(DynamicTest.dynamicTest("withdrawal saved, " + name, () -> oldBet(limited, rewritten, 0, 0)));
                tests.add(DynamicTest.dynamicTest("more bet later, both lost, " + name, () -> oldBet(limited, rewritten, -1, 20)));
                tests.add(DynamicTest.dynamicTest("more bet later, only that lost, " + name, () -> oldBet(limited, rewritten, 0, 20)));
                tests.add(DynamicTest.dynamicTest("more bet later, all saved, " + name, () -> oldBet(limited, rewritten, 1, 20)));
            }
        }
        return tests.stream();
    }

    /** @param savedAfter the last bet the economy saved: -1 none, 0 the old one, 1 both */
    private void oldBet(boolean limited, boolean rewritten, int savedAfter, int more) throws Exception {
        List<String> logged = new ArrayList<>();
        try (Server server = new Server(CurrencyMode.VAULT, limited, 36, A)) {
            server.env.plugin.getLogger().addHandler(new java.util.logging.Handler() {
                @Override
                public void publish(java.util.logging.LogRecord line) {
                    logged.add(line.getMessage());
                }

                @Override
                public void flush() { }

                @Override
                public void close() { }
            });
            double house = server.house();
            server.bet(A, 10);
            if (savedAfter == 0) {
                server.saveEconomy();
            }
            // What tidy() does once the bet is older than ECONOMY_SAVED_AFTER_MILLIS.
            Method aged = StakeLedger.class.getDeclaredMethod("vaultSavedBefore", long.class);
            aged.setAccessible(true);
            aged.invoke(server.ledger, System.currentTimeMillis() + 1);
            if (rewritten) {
                Method rewrite = StakeLedger.class.getDeclaredMethod("rewrite");
                rewrite.setAccessible(true);
                rewrite.invoke(server.ledger);
            }
            if (more > 0) {
                server.bet(A, more);
            }
            if (savedAfter == 1) {
                server.saveEconomy();
            }
            server.savePlayers();
            server.ledger.flush();
            server.restart(snapshotOf(server));
            if (rewritten) {
                server.restart(snapshotOf(server)); // killed again before the player is back
            }
            server.join(server.people.get(A));

            assertEquals(PURSE, server.owned(A), 1e-6, "the player has what they had before the bet, no more and no less; " + logged);
            assertEquals(house, server.house(), 1e-6, "the dealer kept nothing of a bet that is back");
            assertEquals(0, server.ledger.openStake(A, DEALER).signum(), "nothing stays open");
            double lost = (savedAfter < 0 ? 10 : 0) + (savedAfter < 1 ? more : 0);
            List<String> doubts = logged.stream().filter(line -> line.contains("was not paid after the crash")).toList();
            assertEquals(lost > 0 ? 1 : 0, doubts.size(), "the unpaid part is logged once: " + logged);
            if (lost > 0) {
                assertTrue(doubts.get(0).contains(A.toString()) && doubts.get(0).contains("'" + DEALER + "'")
                    && doubts.get(0).contains(" of " + (int) lost), "player, dealer and amount are logged: " + doubts);
            }
        }
    }

    // ---- player against player ------------------------------------------------------

    /** Both stakes make the pot: whatever is on the disk, two players never end up with more than they brought. */
    @TestFactory
    Stream<DynamicTest> aPvpRoundNeverPaysMoreThanBothPlayersBrought() {
        List<DynamicTest> tests = new ArrayList<>();
        for (boolean saveA : new boolean[] {false, true}) {
            for (boolean saveB : new boolean[] {false, true}) {
                for (String end : List.of("A wins", "both back", "B gone, A wins")) {
                    tests.add(DynamicTest.dynamicTest(end + (saveA ? ", A saved" : "") + (saveB ? ", B saved" : ""),
                        () -> pvp(end, saveA, saveB)));
                }
            }
        }
        return tests.stream();
    }

    private void pvp(String end, boolean saveA, boolean saveB) {
        List<String> wrong = new ArrayList<>();
        int crashes = 0;
        int missing = 0;
        try (Server server = new Server(CurrencyMode.STANDARD, false, 36, A, B)) {
            Disk clean = snapshotOf(server);
            for (int savedAfter = -1; savedAfter < 4; savedAfter++) {
                server.restart(clean);
                server.people.values().forEach(server::join);
                server.disks.clear();
                server.recording = true;
                for (int step = 0; step < 4; step++) {
                    server.step = "step " + step + ", saved after " + savedAfter;
                    Player a = server.people.get(A).player;
                    Player b = server.people.get(B).player;
                    switch (step) {
                        case 0 -> server.bet(A, 50);
                        case 1 -> server.bet(B, 50);
                        case 2 -> {
                            server.ledger.savePlayers(CurrencyMode.STANDARD, a, b); // what CoinFlip and RPS do as the round starts
                            if (end.startsWith("B gone")) {
                                server.quit(server.people.get(B));
                            }
                        }
                        default -> {
                            boolean both = end.equals("both back");
                            server.ledger.settledPvp(A, both ? 50 : 100, B, both ? 50 : 0, DEALER, 50);
                            server.record();
                            server.pay(A, both ? 50 : 100);
                            server.pay(B, both ? 50 : 0);
                        }
                    }
                    server.record();
                    if (savedAfter == step) {
                        if (saveA) {
                            server.save(server.people.get(A));
                        }
                        if (saveB && server.env.online.contains(server.people.get(B).player)) {
                            server.save(server.people.get(B));
                        }
                        server.record();
                    }
                }
                for (Disk disk : server.taken()) {
                    for (List<UUID> order : List.of(List.of(A, B), List.of(B, A))) {
                        server.restart(disk);
                        order.forEach(id -> server.join(server.people.get(id)));
                        crashes++;
                        double total = server.owned(A) + server.owned(B);
                        if (total > 2 * PURSE + 1e-6) {
                            wrong.add(disk.at() + ": " + server.owned(A) + " + " + server.owned(B));
                        } else if (total < 2 * PURSE - 1e-6) {
                            missing++;
                            if (missing <= 2) {
                                System.out.println("[pvp short] " + end + " " + disk.at() + ": " + server.owned(A) + " + " + server.owned(B));
                            }
                        }
                    }
                }
            }
        }
        System.out.println("[crash points] pvp " + end + " " + saveA + saveB + ": " + crashes + " kills, " + missing + " of them short");
        assertTrue(wrong.isEmpty(), wrong.size() + " of " + crashes + ":\n" + String.join("\n", wrong.subList(0, Math.min(12, wrong.size()))));
    }
}
