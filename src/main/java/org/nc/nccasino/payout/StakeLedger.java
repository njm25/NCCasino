package org.nc.nccasino.payout;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.logging.Level;
import java.util.zip.CRC32;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.budget.DealerBudgetService;
import org.nc.nccasino.currency.CurrencyMode;

/**
 * Remembers every open stake, so a server crash neither loses it nor pays it twice.
 *
 * <h2>Item money</h2>
 *
 * <p>The server saves a player's inventory only now and then, so after a crash
 * the player file can be older than the last bets. Every money movement gets a
 * number. The last number and the open stakes are kept in the player's own
 * persistent data, which the server writes in the same file as the inventory:
 * whatever the file holds after a crash, it says exactly which movements that
 * inventory includes. The journal ({@code data/open-stakes.log}) lists the
 * movements themselves. On the next join:
 *
 * <ul>
 *   <li>a stake the file has already lost is refunded, or paid its result if the
 *       journal says the round had finished;</li>
 *   <li>a stake the file never lost is void: nothing for the player, and the
 *       dealer's budget goes back to what it was before that bet.</li>
 * </ul>
 *
 * <p>Money that leaves for another file (the overflow bank, a pending payout)
 * would not roll back with the player file, so the player file is saved first
 * ({@link #beforeExternal}). Both players' files are saved when a player-versus-
 * player round starts, because one of them is paid with the other's stake.
 *
 * <h2>Vault money</h2>
 *
 * <p>It lives in the economy plugin's storage, which cannot be saved together
 * with anything here. The journal line that ends a stake is therefore written
 * <em>before</em> the deposit, and one rule covers the rest: any doubt means do
 * not pay, and log the player, the dealer and the amount. When the balance on
 * the next join is higher than after the last bet, the economy may have
 * forgotten recent withdrawals. That much is taken off what the casino would
 * still pay, and off what a limited dealer earned from those bets. A bet that
 * was still open is checked this way however old it is; only finished rounds
 * count as saved after a while.
 *
 * <p>Main thread only, except {@link #flush}.
 */
public final class StakeLedger {

    /** Beyond this many remembered movements the player file is saved and they are dropped. */
    static final int MAX_EVENTS = 2000;
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
    private static final BigDecimal EPSILON = new BigDecimal("0.0005");
    /**
     * After this long the economy plugin is taken to have saved what a dealer
     * won or a player was paid. Never assumed for a bet that is still open.
     */
    static final long ECONOMY_SAVED_AFTER_MILLIS = 10 * 60 * 1000L;
    private static final char BATCH = '\u001e';

    /** Where a stake was placed, and in what money. */
    record Pot(String dealer, String game, CurrencyMode mode, String material, String name) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Pot p && dealer.equals(p.dealer) && mode == p.mode
                && Objects.equals(material, p.material);
        }

        @Override
        public int hashCode() {
            return Objects.hash(dealer, mode, material);
        }

        boolean items() {
            return mode != CurrencyMode.VAULT;
        }
    }

    /** One reservation the dealer's budget has settled, or was about to. */
    private record Booking(String dealer, BigDecimal net) { }

    private enum Type { TAKE, CLOSE, ADJUST }

    /** One numbered movement. */
    private static final class Event {
        final Type type;
        final long seq;
        final Pot pot;
        final BigDecimal stake;
        final BigDecimal payout;
        /** Whether the dealer's own budget is on the other side of this result. */
        final boolean booked;
        /** Written by {@link #recover}: its payout goes out as a pending payout only. */
        final boolean recovery;
        /** How much of the payout went to a store of its own, or into the economy. */
        BigDecimal elsewhere = BigDecimal.ZERO;
        final long at = System.currentTimeMillis();

        Event(Type type, long seq, Pot pot, BigDecimal stake, BigDecimal payout, boolean booked, boolean recovery) {
            this.type = type;
            this.seq = seq;
            this.pot = pot;
            this.stake = stake;
            this.payout = payout;
            this.booked = booked;
            this.recovery = recovery;
        }

        BigDecimal inHand() {
            return payout.subtract(elsewhere).max(BigDecimal.ZERO);
        }
    }

    /** Everything remembered about one player. */
    private static final class Account {
        long seq;
        /** The newest movement believed to be in the saved player file. */
        long saved;
        /** The newest Vault movement the economy is taken to have saved. */
        long vaultSaved;
        final Map<Pot, BigDecimal> open = new LinkedHashMap<>();
        final List<Event> events = new ArrayList<>();
        /** Results already shown to the player whose payout is still on its way. */
        final Map<Pot, BigDecimal> known = new HashMap<>();
        /** Stake minus payout per dealer: what the dealer's budget took in... */
        final Map<String, BigDecimal> dealerBooked = new HashMap<>();
        /** ...and the same for the movements no longer in {@link #events}. */
        final Map<String, BigDecimal> playerBase = new HashMap<>();
        final Map<String, Booking> bookedReservations = new LinkedHashMap<>();
        /** The balance the economy reported after the last Vault movement, or null. */
        BigDecimal vaultBalance;
        /** A Vault withdrawal that was started and not yet known to have worked. */
        BigDecimal withdrawing;
        String withdrawingAt;
        /** Whether this run has already read the player's file. */
        boolean live;
    }

    private final Nccasino plugin;
    private final File file;
    private final Map<UUID, Account> accounts = new LinkedHashMap<>();
    private String id;
    private FileChannel channel;
    private volatile boolean dirty;
    private boolean writeFailed;
    private boolean detached;
    private final boolean existed;

    public StakeLedger(Nccasino plugin) {
        this.plugin = plugin;
        this.file = new File(new File(plugin.getDataFolder(), "data"), "open-stakes.log");
        file.getParentFile().mkdirs();
        this.existed = file.exists();
        load();
        if (id == null) {
            id = UUID.randomUUID().toString();
        }
        rewrite();
    }

    /** The plugin's ledger, or null where there is none (before onEnable, and in most tests). */
    public static StakeLedger of(Nccasino plugin) {
        return plugin == null ? null : plugin.getStakeLedger();
    }

    /** Whether an earlier run already kept this ledger, so every reservation it left behind has one. */
    public boolean existedBefore() {
        return existed;
    }

    // ---- taking a stake ----------------------------------------------------

    /** The stake has just left the player's inventory or balance. Same tick, always. */
    public synchronized void staked(Player player, String dealer, double amount) {
        staked(player, dealer, money(amount));
    }

    public synchronized void staked(Player player, String dealer, BigDecimal amount) {
        if (player == null || dealer == null || amount.signum() <= 0) {
            return;
        }
        UUID playerId = player.getUniqueId();
        Account account = account(playerId);
        Pot pot = pot(dealer);
        Event event = new Event(Type.TAKE, ++account.seq, pot, amount, BigDecimal.ZERO, false, false);
        if (!pot.items()) {
            account.withdrawing = null;
            account.vaultBalance = balance(player);
        }
        append(line(playerId, event, account.vaultBalance));
        apply(account, event);
        remember(player, account);
    }

    /** {@link #staked} for a stack taken straight off the cursor. */
    public static void taken(Nccasino plugin, Player player, String dealer, double amount) {
        StakeLedger ledger = of(plugin);
        if (ledger != null) {
            ledger.staked(player, dealer, amount);
        }
    }

    /** Written before the economy is asked for the money. */
    public synchronized void withdrawing(Player player, String dealer, BigDecimal amount) {
        Account account = account(player.getUniqueId());
        account.withdrawing = amount;
        account.withdrawingAt = dealer;
        append(join("W", player.getUniqueId(), dealer, amount));
    }

    /** The economy refused; nothing was taken. */
    public synchronized void notWithdrawn(Player player) {
        account(player.getUniqueId()).withdrawing = null;
        append(join("N", player.getUniqueId()));
    }

    // ---- ending a stake ----------------------------------------------------

    /**
     * {@code stake} is decided and {@code payout} of it (the stake included) is
     * about to be handed over. Call it in the same tick as the delivery and
     * before it; 0 for a loss, the stake itself for a refund.
     */
    public void settled(UUID playerId, String dealer, double stake, double payout) {
        settle(playerId, dealer, money(stake), money(payout), true);
    }

    /** {@link #settled} for everything the player still has open at this dealer. */
    public void settledAll(UUID playerId, String dealer, double payout) {
        settle(playerId, dealer, null, money(payout), true);
    }

    /**
     * Ends a player-versus-player round for both seats at once, in one write: a
     * crash can never leave one side settled and the other to be refunded.
     * Each player staked {@code stake}; a null player is skipped.
     */
    public synchronized void settledPvp(
            UUID one, double payoutOne, UUID two, double payoutTwo, String dealer, double stake) {
        StringBuilder batch = new StringBuilder();
        List<Runnable> after = new ArrayList<>();
        prepare(one, dealer, money(stake), money(payoutOne), false, batch, after);
        prepare(two, dealer, money(stake), money(payoutTwo), false, batch, after);
        write(batch, after);
        flush();
    }

    /** {@link #settled} for callers that may run without a ledger (none exists in most unit tests). */
    public static void end(Nccasino plugin, UUID playerId, String dealer, double stake, double payout) {
        StakeLedger ledger = of(plugin);
        if (ledger != null) {
            ledger.settled(playerId, dealer, stake, payout);
        }
    }

    /** {@link #settledAll}, likewise. */
    public static void endAll(Nccasino plugin, UUID playerId, String dealer, double payout) {
        StakeLedger ledger = of(plugin);
        if (ledger != null) {
            ledger.settledAll(playerId, dealer, payout);
        }
    }

    /** {@link #known}, likewise. */
    public static void decided(Nccasino plugin, UUID playerId, String dealer, double payout) {
        StakeLedger ledger = of(plugin);
        if (ledger != null) {
            ledger.known(playerId, dealer, payout);
        }
    }

    private synchronized void settle(UUID playerId, String dealer, BigDecimal stake, BigDecimal payout, boolean house) {
        StringBuilder batch = new StringBuilder();
        List<Runnable> after = new ArrayList<>();
        prepare(playerId, dealer, stake, payout, house, batch, after);
        write(batch, after);
    }

    private void write(StringBuilder batch, List<Runnable> after) {
        if (batch.length() > 0) {
            append(batch.toString());
        }
        after.forEach(Runnable::run);
    }

    private void prepare(UUID playerId, String dealer, BigDecimal stake, BigDecimal payout, boolean house,
            StringBuilder batch, List<Runnable> after) {
        if (playerId == null || dealer == null) {
            return;
        }
        Account account = account(playerId);
        boolean booked = house && limited(dealer);
        BigDecimal openHere = BigDecimal.ZERO;
        List<Pot> pots = new ArrayList<>();
        for (Map.Entry<Pot, BigDecimal> entry : account.open.entrySet()) {
            if (entry.getKey().dealer().equals(dealer)) {
                pots.add(entry.getKey());
                openHere = openHere.add(entry.getValue());
            }
        }
        BigDecimal closing = stake == null ? openHere : stake.min(openHere);
        if (closing.signum() <= 0 && payout.signum() <= 0) {
            return;
        }
        if (pots.isEmpty()) {
            pots.add(pot(dealer));
        }
        // Almost always one pot. After a currency change there can be two; the payout goes with the first.
        BigDecimal left = closing;
        BigDecimal pay = payout;
        for (Pot pot : pots) {
            BigDecimal part = left.min(account.open.getOrDefault(pot, BigDecimal.ZERO));
            if (part.signum() <= 0 && pay.signum() <= 0) {
                continue;
            }
            left = left.subtract(part);
            Event event = new Event(Type.CLOSE, ++account.seq, pot, part, pay, booked, false);
            pay = BigDecimal.ZERO;
            if (batch.length() > 0) {
                batch.append(BATCH);
            }
            batch.append(line(playerId, event, null));
            after.add(() -> apply(account, event));
        }
        if (booked) {
            after.add(() -> absorbDrift(playerId, account, dealer));
        }
        after.add(() -> remember(online(playerId), account));
    }

    /**
     * With nothing left open at this dealer, both sides must have recorded the
     * same money. A rest (rounding, or a budget switched on in mid-round) is
     * written off here, so a later crash does not mistake it for a lost round.
     */
    private void absorbDrift(UUID playerId, Account account, String dealer) {
        if (openStake(playerId, dealer).signum() > 0) {
            return;
        }
        BigDecimal gap = account.dealerBooked.getOrDefault(dealer, BigDecimal.ZERO)
            .subtract(account.playerBase.getOrDefault(dealer, BigDecimal.ZERO));
        for (Event event : account.events) {
            if ((event.type == Type.ADJUST || event.booked) && event.pot.dealer().equals(dealer)) {
                gap = gap.subtract(net(event));
            }
        }
        if (gap.abs().compareTo(EPSILON) > 0) {
            Event event = new Event(Type.ADJUST, account.seq, correction(dealer, pot(dealer).mode()),
                gap, BigDecimal.ZERO, true, false);
            append(line(playerId, event, null));
            account.events.add(event);
        }
    }

    /**
     * The result is on screen but its payout is handed over a moment later. A
     * crash in between pays this instead of giving the stake back.
     */
    public synchronized void known(UUID playerId, String dealer, double payout) {
        Account account = account(playerId);
        for (Pot pot : account.open.keySet()) {
            if (pot.dealer().equals(dealer)) {
                account.known.put(pot, money(payout));
                append(join("K", playerId, potFields(pot), money(payout)));
                return;
            }
        }
    }

    /** What the player has open at this dealer right now. */
    public synchronized BigDecimal openStake(UUID playerId, String dealer) {
        Account account = accounts.get(playerId);
        BigDecimal total = BigDecimal.ZERO;
        if (account != null) {
            for (Map.Entry<Pot, BigDecimal> entry : account.open.entrySet()) {
                if (entry.getKey().dealer().equals(dealer)) {
                    total = total.add(entry.getValue());
                }
            }
        }
        return total;
    }

    // ---- money leaving for another file -------------------------------------

    /**
     * Part of the last result is about to be written to the overflow bank or to
     * a pending payout. The player file is saved first: from here on it can no
     * longer fall back to before the bet while that other file keeps the win.
     */
    public synchronized void beforeExternal(UUID playerId, CurrencyMode mode, double amount) {
        if (detached || playerId == null || amount <= 0) {
            if (detached && mode != CurrencyMode.VAULT) {
                savePlayer(online(playerId));
            }
            return;
        }
        Account account = accounts.get(playerId);
        if (account == null) {
            return;
        }
        Event last = lastPaid(account, mode == CurrencyMode.VAULT);
        if (last != null) {
            BigDecimal part = money(amount).min(last.inHand());
            last.elsewhere = last.elsewhere.add(part);
            append(join("E", playerId, last.seq, part));
        }
        flush();
        if (mode != CurrencyMode.VAULT) {
            savePlayer(online(playerId));
        }
    }

    /** The economy confirmed the deposit of the last Vault result. */
    public synchronized void deposited(Player player) {
        Account account = accounts.get(player.getUniqueId());
        if (account == null) {
            return;
        }
        Event last = lastPaid(account, true);
        account.vaultBalance = balance(player);
        if (last != null) {
            append(join("D", player.getUniqueId(), last.seq, last.inHand(), account.vaultBalance));
            last.elsewhere = last.payout;
        }
        prune(account);
    }

    private static Event lastPaid(Account account, boolean vault) {
        for (int i = account.events.size() - 1; i >= 0; i--) {
            Event event = account.events.get(i);
            if (event.type == Type.CLOSE && event.pot.items() != vault) {
                return event.inHand().signum() > 0 ? event : null;
            }
        }
        return null;
    }

    /** Runs a delivery of money that belongs to no open stake (a pending payout). */
    public synchronized void unrelated(Runnable delivery) {
        boolean before = detached;
        detached = true;
        try {
            delivery.run();
        } finally {
            detached = before;
        }
    }

    /** Has the server write this player's file now. */
    public synchronized void savePlayer(Player player) {
        if (player == null) {
            return;
        }
        try {
            player.saveData();
        } catch (RuntimeException e) {
            log(Level.WARNING, "Could not save the player file of " + player.getUniqueId() + ".", e);
            return;
        }
        Account account = accounts.get(player.getUniqueId());
        if (account != null && account.live) {
            markSaved(player.getUniqueId(), account);
        }
    }

    /** A player-versus-player round starts: each stake may soon be paid to the other player. */
    public void savePlayers(CurrencyMode mode, Player... players) {
        if (mode == CurrencyMode.VAULT) {
            return;
        }
        for (Player player : players) {
            savePlayer(player);
        }
    }

    // ---- the dealer's side ---------------------------------------------------

    /** The dealer's budget is about to record {@code net} (stake minus payout) for this player. */
    public synchronized void dealerBooked(UUID playerId, String dealer, String reservationId, BigDecimal net) {
        if (playerId == null || dealer == null) {
            return;
        }
        Account account = account(playerId);
        if (reservationId != null && account.bookedReservations.putIfAbsent(reservationId, new Booking(dealer, net)) != null) {
            return;
        }
        append(join("B", playerId, dealer, net, reservationId == null ? "" : reservationId));
        account.dealerBooked.merge(dealer, net, BigDecimal::add);
    }

    /**
     * Takes back every booking whose reservation is still open and undecided in
     * the budget file: the server died between the two writes. Run at startup
     * before those reservations are closed.
     */
    public synchronized void dropUnwrittenBookings(BiPredicate<String, String> stillUndecided) {
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            Account account = entry.getValue();
            for (Map.Entry<String, Booking> booked : new ArrayList<>(account.bookedReservations.entrySet())) {
                Booking booking = booked.getValue();
                if (stillUndecided.test(booking.dealer(), booked.getKey())) {
                    append(join("X", entry.getKey(), booked.getKey()));
                    account.bookedReservations.remove(booked.getKey());
                    account.dealerBooked.merge(booking.dealer(), booking.net().negate(), BigDecimal::add);
                }
            }
        }
    }

    /** Whether this player's bets are written down here, so {@link #playerPresent} decides what becomes of them. */
    public synchronized boolean knows(UUID playerId) {
        return accounts.containsKey(playerId);
    }

    // ---- joining, leaving, recovering ----------------------------------------

    /**
     * The player is here. The first time in a run this settles whatever a crash
     * left open; afterwards it only brings the player's own record up to date.
     *
     * @param fromFile whether the player's data was just read from disk (a join),
     *     as opposed to a plugin reload with the player still online
     */
    public synchronized void playerPresent(Player player, boolean fromFile) {
        UUID playerId = player.getUniqueId();
        Snapshot snapshot = read(player);
        Account account = accounts.get(playerId);
        if (account == null && (snapshot == null || snapshot.open.isEmpty())) {
            if (snapshot != null) {
                // Keeps the numbers rising, so an old file is never mistaken for a newer one.
                Account fresh = account(playerId);
                fresh.seq = snapshot.seq;
                fresh.saved = snapshot.seq;
                fresh.live = true;
            }
            return;
        }
        if (account != null && account.live) {
            if (fromFile && snapshot != null) {
                account.seq = Math.max(account.seq, snapshot.seq);
                account.saved = Math.max(account.saved, snapshot.seq);
                prune(account);
            }
            remember(player, account);
            return;
        }
        if (account == null) {
            account = account(playerId);
        }
        recover(player, account, snapshot == null ? new Snapshot(0) : snapshot, fromFile);
    }

    /** The server writes the player's file right after the quit event; from then on it holds everything. */
    public void playerLeft(UUID playerId) {
        long at;
        synchronized (this) {
            Account account = accounts.get(playerId);
            if (account == null) {
                return;
            }
            at = account.seq;
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            synchronized (this) {
                Account account = accounts.get(playerId);
                if (account != null && at > account.saved) {
                    account.saved = at;
                    append(join("S", playerId, at));
                    prune(account);
                }
            }
        });
    }

    private void recover(Player player, Account account, Snapshot file, boolean fromFile) {
        UUID playerId = player.getUniqueId();
        account.live = true;
        if (file.seq < account.saved) {
            // Not a state this server ever leaves behind (a restored backup, or a save that failed).
            for (Map.Entry<Pot, BigDecimal> entry : file.open.entrySet()) {
                log(Level.SEVERE, "The player file of " + player.getName() + " (" + playerId
                    + ") is older than the last one the server saved, so an open stake of " + entry.getValue().toPlainString()
                    + " " + entry.getKey().name() + " at dealer '" + entry.getKey().dealer()
                    + "' was NOT given back: it may already have been paid.", null);
            }
            file = new Snapshot(account.seq);
        }
        List<Event> written = new ArrayList<>();
        List<PendingPayout> owed = new ArrayList<>();
        List<Event> owedFor = new ArrayList<>();
        Map<String, BigDecimal> playerBooked = new HashMap<>(account.playerBase);
        Map<String, BigDecimal> playerTotal = new HashMap<>(account.playerBase);
        long next = Math.max(account.seq, file.seq);
        Set<String> undone = new HashSet<>();
        // Pots paid a finished round's result rather than given a stake back.
        Set<Pot> redone = new HashSet<>();
        List<Event> replaced = new ArrayList<>();
        StringBuilder batch = new StringBuilder();

        // 1. Bring each pot from what the player file holds to where the journal ended.
        Map<Pot, BigDecimal> old = new LinkedHashMap<>(file.open);
        Map<Pot, BigDecimal> young = new HashMap<>();
        Map<Pot, BigDecimal> pay = new LinkedHashMap<>();
        for (Event event : account.events) {
            boolean vault = !event.pot.items();
            if (!vault && event.recovery && event.seq > file.seq) {
                // An earlier recovery the player file never got: this one replaces it.
                if (event.inHand().signum() > 0) {
                    append(batch, join("E", playerId, event.seq, event.inHand()));
                    replaced.add(event);
                }
                continue;
            }
            if (event.type == Type.ADJUST || event.booked) {
                playerTotal.merge(event.pot.dealer(), net(event), BigDecimal::add);
            }
            if (vault || event.seq <= file.seq) {
                if (event.type == Type.ADJUST || event.booked) {
                    playerBooked.merge(event.pot.dealer(), net(event), BigDecimal::add);
                }
                if (event.recovery && event.inHand().signum() > 0) {
                    // Recovered by an earlier start that died before it could record the payout.
                    owed.add(payout(playerId, event, event.payout.compareTo(event.stake) == 0));
                    owedFor.add(event);
                }
                continue;
            }
            if (event.type == Type.TAKE) {
                young.merge(event.pot, event.stake, BigDecimal::add);
                undone.add(event.pot.dealer());
                continue;
            }
            if (event.type == Type.ADJUST) {
                continue;
            }
            BigDecimal before = old.getOrDefault(event.pot, BigDecimal.ZERO);
            BigDecimal fresh = young.getOrDefault(event.pot, BigDecimal.ZERO);
            BigDecimal total = before.add(fresh);
            BigDecimal oldPart = fresh.signum() == 0 || total.signum() == 0
                ? event.stake.min(before)
                : event.stake.multiply(before).divide(total, 6, RoundingMode.HALF_UP).min(before);
            old.computeIfPresent(event.pot, (p, v) -> v.subtract(oldPart));
            young.computeIfPresent(event.pot, (p, v) -> v.subtract(event.stake.subtract(oldPart)).max(BigDecimal.ZERO));
            if (oldPart.signum() <= 0) {
                continue;
            }
            BigDecimal share = oldPart.compareTo(event.stake) == 0 ? event.payout
                : event.payout.multiply(oldPart).divide(event.stake, 6, RoundingMode.DOWN);
            // What already went to the bank or to a pending payout is not paid from here again.
            BigDecimal inHand = share.subtract(event.elsewhere).max(BigDecimal.ZERO);
            if (event.booked) {
                playerBooked.merge(event.pot.dealer(), oldPart.subtract(share), BigDecimal::add);
            }
            if (inHand.signum() > 0) {
                pay.merge(event.pot, inHand, BigDecimal::add);
                redone.add(event.pot);
            }
        }

        // 2. Vault stakes live only in the journal.
        // Corrections of Vault rounds: they hold whatever the player file says.
        Map<String, BigDecimal> vaultOff = new HashMap<>();
        BigDecimal back = alreadyBack(player, account);
        boolean unsure = back != null && back.signum() > 0;
        Set<Pot> doubtful = new HashSet<>();
        for (Map.Entry<Pot, BigDecimal> entry : account.open.entrySet()) {
            if (entry.getKey().items()) {
                continue;
            }
            BigDecimal stake = entry.getValue();
            BigDecimal kept = back == null ? stake : back.min(stake);
            if (kept.compareTo(EPSILON) > 0) {
                doubt(player, entry.getKey().dealer(), kept, back == null ? "the balance could not be read"
                    : "the balance is that much higher than right after the bet, so the withdrawal may not have been saved", "bet");
                doubtful.add(entry.getKey());
            }
            back = back == null ? null : back.subtract(kept);
            old.merge(entry.getKey(), stake.subtract(kept), BigDecimal::add);
        }
        if (unsure) {
            // What is left can only come from finished rounds the economy may still have forgotten.
            back = back.min(recentFinishedBets(account));
            back = back.subtract(withholdPending(player, account, back));
            for (Map.Entry<String, BigDecimal> gain : recentGains(account).entrySet()) {
                BigDecimal part = gain.getValue().min(back);
                if (part.compareTo(EPSILON) > 0) {
                    // The player still has the money this dealer won: the dealer does not keep it as well.
                    playerBooked.merge(gain.getKey(), part.negate(), BigDecimal::add);
                    vaultOff.merge(gain.getKey(), part.negate(), BigDecimal::add);
                    doubt(player, gain.getKey(), part, "the balance is that much higher than after the bet, so the loss may not have been saved",
                        "loss");
                    back = back.subtract(part);
                }
            }
        }

        // 3. Whatever is still open: its recorded result, or the stake back.
        Map<Pot, BigDecimal> closing = new LinkedHashMap<>();
        for (Map.Entry<Pot, BigDecimal> entry : old.entrySet()) {
            Pot pot = entry.getKey();
            BigDecimal stake = entry.getValue();
            if (stake.signum() <= 0) {
                continue;
            }
            BigDecimal result = stake;
            boolean decided = false;
            BigDecimal gap = account.dealerBooked.getOrDefault(pot.dealer(), BigDecimal.ZERO)
                .subtract(playerBooked.getOrDefault(pot.dealer(), BigDecimal.ZERO));
            if (undone.contains(pot.dealer()) || doubtful.contains(pot)) {
                decided = false; // Part of that dealer's play is void or in doubt: only the stake, never a win.
            } else if (gap.abs().compareTo(EPSILON) > 0 && gap.compareTo(stake.add(EPSILON)) <= 0) {
                // The dealer's budget already recorded a result the player never got.
                result = stake.subtract(gap).max(BigDecimal.ZERO);
                decided = true;
            } else if (account.known.containsKey(pot)
                    && (!limited(pot.dealer()) || account.known.get(pot).compareTo(stake) == 0)) {
                // A limited dealer pays only a result its own budget has recorded (the case above).
                result = account.known.get(pot);
                decided = true;
            }
            if (decided) {
                BigDecimal booked = gap.abs().compareTo(EPSILON) > 0 ? gap : BigDecimal.ZERO;
                playerBooked.merge(pot.dealer(), booked, BigDecimal::add);
                if (!pot.items()) {
                    vaultOff.merge(pot.dealer(), booked, BigDecimal::add);
                }
                if (result.signum() > 0) {
                    redone.add(pot);
                }
            }
            closing.put(pot, stake);
            pay.merge(pot, result, BigDecimal::add);
        }
        for (Map.Entry<Pot, BigDecimal> entry : account.open.entrySet()) {
            // A Vault stake ends here whole, also the part that is in doubt (already logged).
            if (!entry.getKey().items() && entry.getValue().signum() > 0) {
                closing.put(entry.getKey(), entry.getValue());
            }
        }

        // 4. Write it down, then save the player file, then hand the money to the pending payouts.
        Set<Pot> all = new LinkedHashSet<>(closing.keySet());
        all.addAll(pay.keySet());
        for (Pot pot : all) {
            BigDecimal amount = pay.getOrDefault(pot, BigDecimal.ZERO);
            BigDecimal stake = closing.getOrDefault(pot, BigDecimal.ZERO);
            Event event = new Event(Type.CLOSE, ++next, pot, stake, amount, false, true);
            written.add(event);
            append(batch, line(playerId, event, null));
            if (amount.signum() > 0) {
                owed.add(payout(playerId, event, !redone.contains(pot)));
                owedFor.add(event);
            }
        }
        Map<String, BigDecimal> reversals = new LinkedHashMap<>();
        Set<String> dealers = new LinkedHashSet<>(account.dealerBooked.keySet());
        dealers.addAll(playerTotal.keySet());
        for (String dealer : dealers) {
            BigDecimal target = playerBooked.getOrDefault(dealer, BigDecimal.ZERO);
            BigDecimal off = target.subtract(playerTotal.getOrDefault(dealer, BigDecimal.ZERO));
            BigDecimal vaultPart = vaultOff.getOrDefault(dealer, BigDecimal.ZERO);
            for (CurrencyMode mode : List.of(CurrencyMode.VAULT, CurrencyMode.STANDARD)) {
                BigDecimal part = mode == CurrencyMode.VAULT ? vaultPart : off.subtract(vaultPart);
                if (part.abs().compareTo(EPSILON) > 0) {
                    Event event = new Event(Type.ADJUST, ++next, correction(dealer, mode), part, BigDecimal.ZERO, true, false);
                    written.add(event);
                    append(batch, line(playerId, event, null));
                }
            }
            BigDecimal gap = account.dealerBooked.getOrDefault(dealer, BigDecimal.ZERO).subtract(target);
            if (account.dealerBooked.containsKey(dealer) && gap.abs().compareTo(EPSILON) > 0) {
                reversals.put(dealer, gap.negate());
            }
        }
        account.seq = next;
        BigDecimal balance = account.vaultBalance == null ? null : balance(player);
        if (balance != null) {
            reportUnsavedPayout(player, account, account.vaultBalance.subtract(balance));
            append(batch, join("V", playerId, balance));
            append(batch, join("Q", playerId, next));
            account.vaultBalance = balance;
            account.vaultSaved = next;
        }
        if (batch.length() > 0) {
            append(batch.toString());
        }
        replaced.forEach(event -> event.elsewhere = event.payout);
        account.events.addAll(written);
        account.open.clear();
        remember(player, account);
        flush();
        if (!owed.isEmpty() || !written.isEmpty()) {
            savePlayer(player);
        }
        PendingPayoutStore pending = plugin.getPendingPayoutStore();
        for (int i = 0; i < owed.size(); i++) {
            PendingPayout payout = owed.get(i);
            Event event = owedFor.get(i);
            boolean[] recorded = new boolean[1];
            if (pending != null) {
                unrelated(() -> recorded[0] = pending.holds(payout.id()) || pending.addPendingPayout(payout) || pending.isHeld(payout));
            }
            boolean kept = recorded[0];
            if (kept) {
                append(join("E", playerId, event.seq, event.inHand()));
                event.elsewhere = event.payout;
                flush();
            }
            log(kept ? Level.INFO : Level.SEVERE, (kept ? "Crash recovery: " : "Crash recovery FAILED to record: ")
                + player.getName() + " (" + playerId + ") gets " + event.payout.toPlainString() + " "
                + (event.pot.items() ? event.pot.name() : "Vault money") + " for a round at dealer '" + event.pot.dealer()
                + "' that the server never finished.", null);
        }
        for (Map.Entry<String, BigDecimal> entry : reversals.entrySet()) {
            reverseDealer(playerId, account, entry.getKey(), entry.getValue());
        }
        if (fromFile && written.isEmpty()) {
            account.saved = Math.max(account.saved, file.seq);
        }
        prune(account);
    }

    /** A bet the player file never lost (or one refunded) must not stay in the dealer's budget either. */
    private void reverseDealer(UUID playerId, Account account, String dealer, BigDecimal delta) {
        DealerBudgetService budget = plugin.getDealerBudgetService();
        if (budget == null || budget.isUnlimited(dealer)) {
            return;
        }
        String reversal = "crash|" + playerId + "|" + account.seq;
        if (!budget.store().reverse(dealer, reversal, delta)) {
            log(Level.SEVERE, "Could not take " + delta.negate().toPlainString() + " of an unfinished round back out of dealer '"
                + dealer + "'s budget.", null);
            return;
        }
        append(join("B", playerId, dealer, delta, ""));
        account.dealerBooked.merge(dealer, delta, BigDecimal::add);
        log(Level.INFO, "Crash recovery: dealer '" + dealer + "'s budget changed by " + delta.toPlainString()
            + " to undo a round the server never finished.", null);
    }

    /**
     * How much more the player has now than right after the last Vault movement.
     * The economy may have forgotten the withdrawal itself, so this much of an
     * open stake counts as already back, however old it is: a refund can never
     * leave the player with more than they had before the bet. Null when that
     * cannot be told.
     */
    private BigDecimal alreadyBack(Player player, Account account) {
        BigDecimal balance = balance(player);
        if (balance == null || account.vaultBalance == null) {
            return null;
        }
        return balance.subtract(account.vaultBalance).max(BigDecimal.ZERO);
    }

    /** The Vault bets of finished rounds the economy may not have saved yet. */
    private static BigDecimal recentFinishedBets(Account account) {
        Map<Pot, BigDecimal> recent = new HashMap<>();
        for (Event event : account.events) {
            if (event.type == Type.TAKE && !event.pot.items() && event.seq > account.vaultSaved) {
                recent.merge(event.pot, event.stake, BigDecimal::add);
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<Pot, BigDecimal> entry : recent.entrySet()) {
            BigDecimal open = account.open.getOrDefault(entry.getKey(), BigDecimal.ZERO);
            total = total.add(entry.getValue().subtract(open).max(BigDecimal.ZERO));
        }
        return total;
    }

    /** Takes up to {@code back} off the Vault payouts still waiting from the bets in question; returns how much. */
    private BigDecimal withholdPending(Player player, Account account, BigDecimal back) {
        PendingPayoutStore pending = plugin.getPendingPayoutStore();
        BigDecimal held = BigDecimal.ZERO;
        if (pending == null) {
            return held;
        }
        Set<UUID> seen = new HashSet<>();
        for (Event event : account.events) {
            if (event.type != Type.CLOSE || event.pot.items() || event.seq <= account.vaultSaved) {
                continue;
            }
            for (PendingPayout payout : pending.getPending(player.getUniqueId())) {
                BigDecimal amount = money(payout.amount());
                BigDecimal part = amount.min(back.subtract(held));
                if (payout.currencyMode() != CurrencyMode.VAULT || part.compareTo(EPSILON) <= 0
                        || !event.pot.dealer().equals(payout.dealerInternalName())
                        || amount.subtract(event.payout).abs().compareTo(EPSILON) > 0 || !seen.add(payout.id())) {
                    continue;
                }
                pending.withhold(payout, amount.subtract(part).doubleValue());
                doubt(player, event.pot.dealer(), part,
                    "the balance is that much higher than right after the bet, so the withdrawal may not have been saved", "payout");
                held = held.add(part);
                break;
            }
        }
        return held;
    }

    /** The balance is {@code missing} lower than after the last payout: the economy may have lost it. Logged, never repeated. */
    private void reportUnsavedPayout(Player player, Account account, BigDecimal missing) {
        for (int i = account.events.size() - 1; i >= 0; i--) {
            Event event = account.events.get(i);
            if (event.type == Type.CLOSE && !event.pot.items() && !event.recovery && event.payout.signum() > 0
                    && event.seq > account.vaultSaved) {
                BigDecimal part = missing.min(event.payout);
                if (part.compareTo(EPSILON) > 0) {
                    log(Level.WARNING, "A Vault payout of " + part.toPlainString() + " to " + player.getName() + " (" + player.getUniqueId()
                        + ") from dealer '" + event.pot.dealer() + "' may be lost: the balance is that much lower than right after it. "
                        + "It was not paid again.", null);
                }
                return;
            }
        }
    }

    /**
     * The most each limited dealer can have won from this player in Vault rounds
     * the economy has forgotten. It forgets the latest ones, however many, so
     * this is the best run of rounds that ends with the last one.
     */
    private static Map<String, BigDecimal> recentGains(Account account) {
        Map<String, BigDecimal> run = new HashMap<>();
        Map<String, BigDecimal> gains = new LinkedHashMap<>();
        for (int i = account.events.size() - 1; i >= 0; i--) {
            Event event = account.events.get(i);
            if (event.type == Type.CLOSE && event.booked && !event.pot.items() && event.seq > account.vaultSaved) {
                gains.merge(event.pot.dealer(), run.merge(event.pot.dealer(), net(event), BigDecimal::add), BigDecimal::max);
            }
        }
        return gains;
    }

    /** Money from a waiting payout reached the economy: later balances are compared with this one. */
    public synchronized void balanceChanged(Player player) {
        Account account = accounts.get(player.getUniqueId());
        BigDecimal balance = account == null || account.vaultBalance == null ? null : balance(player);
        if (balance != null) {
            account.vaultBalance = balance;
            append(join("V", player.getUniqueId(), balance));
        }
    }

    private void doubt(Player player, String dealer, BigDecimal amount, String why, String what) {
        log(Level.WARNING, "A Vault " + what + " of " + amount.toPlainString() + " by " + player.getName() + " ("
            + player.getUniqueId() + ") at dealer '" + dealer + "' was not paid after the crash: " + why + ".", null);
    }

    /** The id comes from the movement itself: recording the same recovery twice is one payout. */
    private PendingPayout payout(UUID playerId, Event event, boolean refund) {
        Pot pot = event.pot;
        UUID payoutId = UUID.nameUUIDFromBytes((id + "|" + playerId + "|" + event.seq).getBytes(StandardCharsets.UTF_8));
        return new PendingPayout(payoutId, playerId, pot.game(), pot.dealer(), pot.mode(), pot.material(), pot.name(),
            event.inHand().doubleValue(), 0L, refund ? PayoutMessages.serverRestartRefundContext(pot.game())
                : PayoutMessages.committedResultContext(pot.game()));
    }

    // ---- bookkeeping ---------------------------------------------------------

    private Account account(UUID playerId) {
        return accounts.computeIfAbsent(playerId, key -> {
            Account account = new Account();
            // Created by a bet in this run: nothing is left over from an earlier one.
            account.live = true;
            Player player = online(key);
            Snapshot snapshot = player == null ? null : read(player);
            account.seq = snapshot == null ? 0 : snapshot.seq;
            account.saved = account.seq;
            return account;
        });
    }

    private static void apply(Account account, Event event) {
        account.events.add(event);
        if (event.type == Type.TAKE) {
            account.open.merge(event.pot, event.stake, BigDecimal::add);
            account.known.remove(event.pot);
        } else if (event.type == Type.CLOSE) {
            BigDecimal left = account.open.getOrDefault(event.pot, BigDecimal.ZERO).subtract(event.stake);
            if (left.signum() <= 0) {
                account.open.remove(event.pot);
                if (!event.recovery) {
                    // Kept by a recovery, which may have to run again if the server dies once more.
                    account.known.remove(event.pot);
                }
            } else {
                account.open.put(event.pot, left);
            }
        }
    }

    private static Pot correction(String dealer, CurrencyMode mode) {
        return new Pot(dealer, "", mode, "", "");
    }

    private static BigDecimal net(Event event) {
        return event.stake.subtract(event.payout);
    }

    /** Shortens the file once it has grown; called now and then while the server runs. */
    public synchronized void tidy() {
        vaultSavedBefore(System.currentTimeMillis() - ECONOMY_SAVED_AFTER_MILLIS);
        if (file.length() > MAX_FILE_BYTES) {
            rewrite();
        }
    }

    private void vaultSavedBefore(long time) {
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            Account account = entry.getValue();
            long upTo = account.vaultSaved;
            for (Event event : account.events) {
                if (!event.pot.items() && event.at <= time) {
                    upTo = Math.max(upTo, event.seq);
                }
            }
            if (account.live && upTo > account.vaultSaved) {
                account.vaultSaved = upTo;
                append(join("Q", entry.getKey(), upTo));
                prune(account);
            }
        }
    }

    private void remember(Player player, Account account) {
        write(player, account);
        if (account.events.size() > MAX_EVENTS && account.events.get(0).pot.items()) {
            savePlayer(player);
        }
        prune(account);
    }

    private void markSaved(UUID playerId, Account account) {
        if (account.seq > account.saved) {
            account.saved = account.seq;
            append(join("S", playerId, account.saved));
        }
        prune(account);
    }

    /** Forgets the movements nobody can ask about again. */
    private static void prune(Account account) {
        for (Iterator<Event> events = account.events.iterator(); events.hasNext();) {
            Event event = events.next();
            boolean done = event.pot.items() ? event.seq <= account.saved
                : event.seq <= account.vaultSaved && (event.type != Type.CLOSE || event.inHand().signum() <= 0);
            if (!done || event.recovery && event.inHand().signum() > 0) {
                continue;
            }
            if (!event.pot.items() && account.open.containsKey(event.pot)) {
                // The journal is the only record of an open Vault bet, and it is rewritten from these.
                continue;
            }
            if (event.type == Type.ADJUST || event.booked) {
                account.playerBase.merge(event.pot.dealer(), net(event), BigDecimal::add);
            }
            events.remove();
        }
        if (account.events.isEmpty() && account.open.isEmpty()) {
            account.bookedReservations.clear();
            for (String dealer : new ArrayList<>(account.dealerBooked.keySet())) {
                BigDecimal gap = account.dealerBooked.get(dealer)
                    .subtract(account.playerBase.getOrDefault(dealer, BigDecimal.ZERO));
                if (gap.abs().compareTo(EPSILON) <= 0) {
                    account.dealerBooked.remove(dealer);
                    account.playerBase.remove(dealer);
                }
            }
        }
    }

    private boolean limited(String dealer) {
        DealerBudgetService budget = plugin.getDealerBudgetService();
        return budget != null && !budget.isUnlimited(dealer);
    }

    private Pot pot(String dealer) {
        CurrencyMode mode = plugin.getCurrencyManager() == null || plugin.getCurrencyManager().getProvider(dealer) == null
            ? CurrencyMode.STANDARD : plugin.getCurrencyManager().getProvider(dealer).getMode();
        Material material = plugin.getCurrency(dealer);
        String name = plugin.getCurrencyName(dealer);
        String game = plugin.getConfig().getString("dealers." + dealer + ".game");
        return new Pot(dealer, game == null ? "NCCasino" : game, mode, material == null ? "" : material.name(),
            name == null ? "" : name);
    }

    private static Player online(UUID playerId) {
        return playerId == null ? null : Bukkit.getPlayer(playerId);
    }

    private BigDecimal balance(Player player) {
        try {
            return plugin.getVaultHook() == null || plugin.getVaultHook().getEconomy() == null ? null
                : BigDecimal.valueOf(plugin.getVaultHook().getEconomy().getBalance(player));
        } catch (RuntimeException e) {
            return null;
        }
    }

    static BigDecimal money(double amount) {
        return Double.isFinite(amount) && amount > 0 ? BigDecimal.valueOf(amount) : BigDecimal.ZERO;
    }

    // ---- the player's own record ----------------------------------------------

    /** What one player file says: the newest movement in it, and the stakes open at that moment. */
    private static final class Snapshot {
        final long seq;
        final Map<Pot, BigDecimal> open = new LinkedHashMap<>();

        Snapshot(long seq) {
            this.seq = seq;
        }
    }

    private void write(Player player, Account account) {
        PersistentDataContainer data = player == null ? null : player.getPersistentDataContainer();
        if (data == null) {
            return;
        }
        StringBuilder text = new StringBuilder(id).append('\t').append(account.seq);
        for (Map.Entry<Pot, BigDecimal> entry : account.open.entrySet()) {
            if (entry.getKey().items()) {
                text.append('\t').append(join(potFields(entry.getKey()), entry.getValue()));
            }
        }
        data.set(key(), PersistentDataType.STRING, text.toString());
    }

    /** Null when the player has no record, or one written by a different server's ledger. */
    private Snapshot read(Player player) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        String text = data == null ? null : data.get(key(), PersistentDataType.STRING);
        if (text == null) {
            return null;
        }
        String[] fields = text.split("\t", -1);
        try {
            if (!fields[0].equals(id)) {
                return null;
            }
            Snapshot snapshot = new Snapshot(Long.parseLong(fields[1]));
            for (int i = 2; i + 5 < fields.length; i += 6) {
                snapshot.open.merge(pot(fields, i), new BigDecimal(fields[i + 5]), BigDecimal::add);
            }
            return snapshot;
        } catch (RuntimeException e) {
            log(Level.WARNING, "Unreadable open-stake record of " + player.getUniqueId() + "; nothing is paid from it.", e);
            return null;
        }
    }

    /** Notes in the player's own file, next to the items, which waiting payouts those items were. */
    void handedOver(Player player, List<PendingPayout> payouts) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data != null) {
            StringBuilder text = new StringBuilder();
            payouts.forEach(payout -> text.append(token(payout)).append(' '));
            data.set(handedOverKey(), PersistentDataType.STRING, text.toString());
        }
    }

    boolean wasHandedOver(Player player, PendingPayout payout) {
        PersistentDataContainer data = player.getPersistentDataContainer();
        String text = data == null ? null : data.get(handedOverKey(), PersistentDataType.STRING);
        return text != null && text.contains(token(payout) + " ");
    }

    /** With the amount: what is left of a partly delivered payout keeps its id. */
    private static String token(PendingPayout payout) {
        return payout.id() + "/" + payout.amount();
    }

    private NamespacedKey handedOverKey() {
        return new NamespacedKey(plugin, "handed_over");
    }

    private NamespacedKey key() {
        return new NamespacedKey(plugin, "open_stakes");
    }

    // ---- the journal ------------------------------------------------------------

    private static Object[] potFields(Pot pot) {
        return new Object[] {pot.dealer(), pot.game(), pot.mode().name(), pot.material(), pot.name()};
    }

    private static Pot pot(String[] fields, int at) {
        return new Pot(decode(fields[at]), decode(fields[at + 1]), CurrencyMode.valueOf(fields[at + 2]),
            decode(fields[at + 3]), decode(fields[at + 4]));
    }

    private static String line(UUID playerId, Event event, BigDecimal balance) {
        return switch (event.type) {
            case TAKE -> join("T", playerId, event.seq, potFields(event.pot), event.stake, balance == null ? "" : balance);
            case CLOSE -> join("R", playerId, event.seq, potFields(event.pot), event.stake, event.payout,
                event.booked ? 1 : 0, event.recovery ? 1 : 0);
            case ADJUST -> join("A", playerId, event.seq, event.pot.dealer(), event.stake, event.pot.mode().name());
        };
    }

    private static String join(Object... fields) {
        StringBuilder text = new StringBuilder();
        for (Object field : fields) {
            if (text.length() > 0) {
                text.append('\t');
            }
            if (field instanceof Object[] nested) {
                text.append(join(nested));
            } else if (field instanceof BigDecimal number) {
                text.append(number.toPlainString());
            } else {
                text.append(URLEncoder.encode(String.valueOf(field), StandardCharsets.UTF_8));
            }
        }
        return text.toString();
    }

    private static void append(StringBuilder batch, String line) {
        if (batch.length() > 0) {
            batch.append(BATCH);
        }
        batch.append(line);
    }

    private static String decode(String field) {
        return URLDecoder.decode(field, StandardCharsets.UTF_8);
    }

    private static String sealed(String line) {
        CRC32 crc = new CRC32();
        crc.update(line.getBytes(StandardCharsets.UTF_8));
        return line + '\t' + Long.toHexString(crc.getValue()) + '\n';
    }

    /** One write call per line: it survives the server process being killed. {@link #flush} covers the machine. */
    private void append(String line) {
        try {
            if (channel == null || !channel.isOpen()) {
                channel = FileChannel.open(file.toPath(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            ByteBuffer bytes = ByteBuffer.wrap(sealed(line).getBytes(StandardCharsets.UTF_8));
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            dirty = true;
            writeFailed = false;
        } catch (IOException e) {
            if (!writeFailed) {
                writeFailed = true;
                log(Level.SEVERE, "Could not write " + file.getName() + "; bets open now may not be recovered after a crash.", e);
            }
        }
    }

    /** Pushes what was written through to the disk. Safe from any thread. */
    public void flush() {
        FileChannel current = channel;
        if (!dirty || current == null) {
            return;
        }
        dirty = false;
        try {
            current.force(false);
        } catch (IOException e) {
            dirty = true;
        }
    }

    /** A normal stop or reload: the economy saves its balances too. */
    public synchronized void close() {
        vaultSavedBefore(Long.MAX_VALUE);
        closeFile();
    }

    private void closeFile() {
        flush();
        try {
            if (channel != null) {
                channel.close();
            }
        } catch (IOException ignored) {
            // Everything was already written.
        }
        channel = null;
    }

    private void load() {
        if (!file.exists()) {
            return;
        }
        String text;
        try {
            text = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log(Level.SEVERE, "Could not read " + file.getName() + ".", e);
            return;
        }
        int bad = 0;
        for (String line : text.split("\n")) {
            int cut = line.lastIndexOf('\t');
            if (line.isEmpty()) {
                continue;
            }
            if (cut < 0 || !sealed(line.substring(0, cut)).equals(line + "\n")) {
                bad++;
                continue;
            }
            for (String part : line.substring(0, cut).split(String.valueOf(BATCH))) {
                try {
                    replay(part.split("\t", -1));
                } catch (RuntimeException e) {
                    bad++;
                }
            }
        }
        if (bad > 0) {
            // The last line of a killed server can be cut short; anything else is damage.
            log(Level.WARNING, bad + " unreadable line(s) in " + file.getName() + " were skipped.", null);
        }
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            reportVaultDoubts(entry.getKey(), entry.getValue());
            prune(entry.getValue());
        }
        accounts.values().removeIf(account -> account.events.isEmpty() && account.open.isEmpty()
            && account.dealerBooked.isEmpty() && account.seq == 0);
    }

    private void replay(String[] f) {
        if (f[0].equals("H")) {
            id = f[1];
            return;
        }
        UUID playerId = UUID.fromString(f[1]);
        Account account = accounts.computeIfAbsent(playerId, key -> new Account());
        switch (f[0]) {
            case "T" -> {
                Event event = new Event(Type.TAKE, Long.parseLong(f[2]), pot(f, 3), new BigDecimal(f[8]), BigDecimal.ZERO, false, false);
                account.seq = Math.max(account.seq, event.seq);
                apply(account, event);
                if (!event.pot.items()) {
                    account.withdrawing = null;
                    account.vaultBalance = f[9].isEmpty() ? null : new BigDecimal(f[9]);
                }
            }
            case "R" -> {
                Event event = new Event(Type.CLOSE, Long.parseLong(f[2]), pot(f, 3), new BigDecimal(f[8]),
                    new BigDecimal(f[9]), f[10].equals("1"), f[11].equals("1"));
                account.seq = Math.max(account.seq, event.seq);
                apply(account, event);
            }
            case "A" -> {
                Event event = new Event(Type.ADJUST, Long.parseLong(f[2]), correction(decode(f[3]), CurrencyMode.valueOf(f[5])),
                    new BigDecimal(f[4]), BigDecimal.ZERO, true, false);
                account.seq = Math.max(account.seq, event.seq);
                account.events.add(event);
            }
            case "E", "D" -> {
                long seq = Long.parseLong(f[2]);
                for (Event event : account.events) {
                    if (event.seq == seq) {
                        event.elsewhere = event.elsewhere.add(new BigDecimal(f[3]));
                    }
                }
                if (f[0].equals("D")) {
                    account.vaultBalance = f[4].equals("null") ? null : new BigDecimal(f[4]);
                }
            }
            case "K" -> account.known.put(pot(f, 2), new BigDecimal(f[7]));
            case "B" -> {
                BigDecimal net = new BigDecimal(f[3]);
                account.dealerBooked.merge(decode(f[2]), net, BigDecimal::add);
                if (!f[4].isEmpty()) {
                    account.bookedReservations.put(decode(f[4]), new Booking(decode(f[2]), net));
                }
            }
            case "G" -> account.bookedReservations.put(decode(f[4]), new Booking(decode(f[2]), new BigDecimal(f[3])));
            case "X" -> {
                Booking dropped = account.bookedReservations.remove(decode(f[2]));
                if (dropped != null) {
                    account.dealerBooked.merge(dropped.dealer(), dropped.net().negate(), BigDecimal::add);
                }
            }
            case "C" -> {
                account.dealerBooked.put(decode(f[2]), new BigDecimal(f[3]));
                account.playerBase.put(decode(f[2]), new BigDecimal(f[4]));
            }
            case "S" -> {
                account.saved = Math.max(account.saved, Long.parseLong(f[2]));
                account.seq = Math.max(account.seq, f.length > 3 ? Long.parseLong(f[3]) : account.saved);
            }
            case "V" -> account.vaultBalance = new BigDecimal(f[2]);
            case "Q" -> account.vaultSaved = Math.max(account.vaultSaved, Long.parseLong(f[2]));
            case "W" -> {
                account.withdrawing = new BigDecimal(f[3]);
                account.withdrawingAt = decode(f[2]);
            }
            case "N" -> account.withdrawing = null;
            default -> throw new IllegalArgumentException(f[0]);
        }
    }

    /** What the economy was in the middle of when the server died: never paid again, always logged. */
    private void reportVaultDoubts(UUID playerId, Account account) {
        if (account.withdrawing != null) {
            log(Level.WARNING, "The server stopped while " + playerId + " was betting " + account.withdrawing.toPlainString()
                + " Vault money at dealer '" + account.withdrawingAt + "'. It is not known whether it was withdrawn; nothing was given back.", null);
            account.withdrawing = null;
        }
        for (Event event : account.events) {
            if (event.type == Type.CLOSE && !event.pot.items() && !event.recovery && event.inHand().signum() > 0) {
                log(Level.WARNING, "The server stopped while paying " + event.inHand().toPlainString() + " Vault money to "
                    + playerId + " from dealer '" + event.pot.dealer() + "'. It is not known whether it arrived; it was not paid again.", null);
                event.elsewhere = event.payout;
            }
        }
    }

    /** Writes the file afresh from memory, without the movements that are settled for good. */
    private void rewrite() {
        StringBuilder text = new StringBuilder(sealed(join("H", id)));
        for (Map.Entry<UUID, Account> entry : accounts.entrySet()) {
            UUID playerId = entry.getKey();
            Account account = entry.getValue();
            Set<String> dealers = new LinkedHashSet<>(account.dealerBooked.keySet());
            dealers.addAll(account.playerBase.keySet());
            // Movement lines first, so replaying them cannot disturb the totals below.
            for (Event event : account.events) {
                text.append(sealed(line(playerId, event, null)));
                if (event.elsewhere.signum() > 0) {
                    text.append(sealed(join("E", playerId, event.seq, event.elsewhere)));
                }
            }
            for (Map.Entry<Pot, BigDecimal> known : account.known.entrySet()) {
                text.append(sealed(join("K", playerId, potFields(known.getKey()), known.getValue())));
            }
            for (String dealer : dealers) {
                text.append(sealed(join("C", playerId, dealer, account.dealerBooked.getOrDefault(dealer, BigDecimal.ZERO),
                    account.playerBase.getOrDefault(dealer, BigDecimal.ZERO))));
            }
            for (Map.Entry<String, Booking> booked : account.bookedReservations.entrySet()) {
                text.append(sealed(join("G", playerId, booked.getValue().dealer(), booked.getValue().net(), booked.getKey())));
            }
            if (account.vaultBalance != null) {
                text.append(sealed(join("V", playerId, account.vaultBalance)));
            }
            if (account.vaultSaved > 0) {
                text.append(sealed(join("Q", playerId, account.vaultSaved)));
            }
            text.append(sealed(join("S", playerId, account.saved, account.seq)));
        }
        File temp = new File(file.getParentFile(), file.getName() + ".tmp");
        closeFile();
        try {
            Files.writeString(temp.toPath(), text.toString(), StandardCharsets.UTF_8);
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            temp.delete();
            log(Level.WARNING, "Could not tidy " + file.getName() + "; it is used as it is.", e);
            if (!file.exists()) {
                append(join("H", id));
            }
        }
    }

    private void log(Level level, String message, Throwable cause) {
        if (plugin.getLogger() != null) {
            plugin.getLogger().log(level, "[NCCasino] " + message, cause);
        }
    }
}
