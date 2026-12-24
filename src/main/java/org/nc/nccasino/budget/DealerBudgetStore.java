package org.nc.nccasino.budget;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.payout.StakeLedger;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.payout.BankedCurrency;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/**
 * Durable dealer balances and reservations, in {@code data/dealer-budgets.yml}.
 *
 * <h2>Stored schema (version 3)</h2>
 *
 * <pre>
 * version: 3
 * dealers:
 *   &lt;internal-name&gt;:
 *     live-balance: "1000.000000"   # exact decimal, plain string
 *     refill-boundary: 1735689600   # epoch seconds of the last applied ADD/RESET period
 *     baseline-initialized: 1735689600  # epoch seconds the one-time LIMITED
 *                                    # baseline seed was applied, or 0/absent
 *                                    # if never. Deliberately separate from
 *                                    # refill-boundary -- see ensureInitialFunding.
 *     reservations:                 # a LIST, not a map: ids contain '.' and
 *       - id: "dealer|uuid|spin-7"  # '|', which YAML paths would split
 *         player: "…-uuid-…"
 *         game: "Slots"
 *         amount: "225.000000"      # this bet's largest NET win (payout - stake)
 *         escrowed-stake: "25.000000"  # the player's stake, held aside
 *         created: 1735689600
 *         currency-mode: STANDARD
 *         currency-material: EMERALD
 *         currency-name: "Casino Token"
 *     settled:                      # tombstones: ids that can never be recreated
 *       - id: "dealer|uuid|spin-6"
 *         settled-at: 1735689650
 *     shortfalls:                   # settlements that could not be fully backed
 *       - reservation-id: "dealer|uuid|spin-9"
 *         amount: "499.000000"      # exact unbacked remainder, player already paid
 *         recorded-at: 1735689700
 * </pre>
 *
 * <p>Version 1 (no {@code shortfalls} key) loads unchanged with an empty
 * shortfall list -- the field is purely additive.</p>
 *
 * <p>Version 3 is the escrow model (see {@link DealerBudgetState}): an open
 * bet's stake is held in {@code escrowed-stake}, outside {@code live-balance},
 * and {@code amount} is that bet's own largest net win. Every reservation in a
 * version 1 or 2 file was made under the old rule (stake credited into the
 * balance, {@code amount} the gross payout); those load marked {@code legacy}
 * and keep the old meaning until they settle. A legacy row is written back
 * with {@code legacy: true} and its {@code credited-stake}.</p>
 *
 * <p>Amounts are stored as plain decimal strings rather than YAML numbers so a
 * value round-trips exactly: a YAML double would reintroduce the binary
 * floating point this system exists to avoid.
 *
 * <h2>Durability</h2>
 *
 * <p>Writes go to a sibling temp file and are then moved over the target, so a
 * crash mid-write leaves the previous complete file rather than a truncated
 * one. Every mutation persists before it is reported successful, and rolls the
 * in-memory state back if the write fails -- so a caller can never act on a
 * reservation that is not on disk.
 *
 * <h2>Recovery</h2>
 *
 * <p>On load, a dealer whose reservations exceed its balance (a hand-edited
 * file, or an older version) is reported and left <em>intact</em>: the
 * reservations are real promises to real players, so they are honored and the
 * balance is raised to cover them rather than reservations being deleted.
 * Losing a promise is worse than a dealer being temporarily over-funded, and
 * silently deleting economically meaningful state is forbidden outright.
 * Malformed individual entries are skipped with a warning rather than
 * discarding the whole file.
 */
public class DealerBudgetStore {

    /**
     * Version 2 adds the {@code shortfalls} list (see {@link
     * DealerBudgetState.Shortfall}), recording any settlement that could not
     * be fully backed without consuming another active reservation's
     * protected balance. Additive: a version-1 file (no {@code shortfalls}
     * key) loads with an empty shortfall list, since no such record could
     * exist before this fix.
     *
     * <p>Version 3 moves open stakes into escrow; see the class comment.
     */
    public static final int SCHEMA_VERSION = 3;

    /** The first schema version whose reservations hold their stake in escrow. */
    static final int ESCROW_SCHEMA_VERSION = 3;

    private final Nccasino plugin;
    private final File file;
    /** Guards the file against being rebuilt over unreadable or skipped data. */
    private StoreFile storeFile;
    private final Map<String, DealerBudgetState> states = new LinkedHashMap<>();

    public DealerBudgetStore(Nccasino plugin) {
        this.plugin = plugin;
        File dataFolder = new File(plugin.getDataFolder(), "data");
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        this.file = new File(dataFolder, "dealer-budgets.yml");
        load();
    }

    /** Test seam: a store backed by an explicit file. */
    DealerBudgetStore(Nccasino plugin, File file) {
        this.plugin = plugin;
        this.file = file;
        load();
    }

    // ---- loading ------------------------------------------------------

    private synchronized void load() {
        states.clear();
        if (!file.exists()) {
            return;
        }

        FileConfiguration config = storeFile().load();
        ConfigurationSection root = config.getConfigurationSection("dealers");
        if (root == null) {
            return;
        }
        // A file without a version key predates versioning: version 1.
        boolean preEscrowFile = config.getInt("version", 1) < ESCROW_SCHEMA_VERSION;

        for (String dealer : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(dealer);
            if (section == null) {
                storeFile().preserve("dealers." + dealer);
                continue;
            }
            BigDecimal balance = Money.parse(section.getString("live-balance"));
            if (balance == null) {
                warn("Dealer '" + dealer + "' has an unreadable live-balance; treating it as 0."
                    + " Its reservations are still honored.");
                balance = Money.ZERO;
            }
            DealerBudgetState state = new DealerBudgetState(
                dealer, balance, section.getLong("refill-boundary", 0L));
            // Absent in a file written before this marker existed -- defaults
            // to 0 ("never seeded"), which is always the safe migration
            // choice (see ensureInitialFunding's javadoc): the seed only ever
            // raises the balance to a floor, so applying it once more on an
            // already-healthy dealer changes nothing.
            state.restoreBaselineInitialized(section.getLong("baseline-initialized", 0L));

            for (Map<?, ?> raw : section.getMapList("reservations")) {
                Reservation reservation = readReservation(dealer, raw);
                if (reservation != null) {
                    state.putReservation(reservation);
                    if (preEscrowFile || Boolean.parseBoolean(string(raw, "legacy"))) {
                        // Made under the old rule: its stake is already in
                        // live-balance and its amount is the gross payout.
                        state.markLegacy(reservation.id());
                        BigDecimal creditedStake = Money.parse(string(raw, "credited-stake"));
                        if (creditedStake != null) {
                            state.restoreCreditedStake(reservation.id(), creditedStake);
                        }
                    } else {
                        BigDecimal escrowed = Money.parse(string(raw, "escrowed-stake"));
                        if (escrowed == null) {
                            warn("Reservation '" + reservation.id() + "' on dealer '" + dealer
                                + "' has no readable escrowed-stake; treating its escrow as 0."
                                + " Its reservation is still honored.");
                            escrowed = Money.ZERO;
                        }
                        state.setEscrowedStake(reservation.id(), escrowed);
                    }
                    BigDecimal settlementPayout = Money.parse(string(raw, "settlement-payout"));
                    if (settlementPayout != null) {
                        state.restoreSettlementIntent(reservation.id(), settlementPayout);
                    }
                    Object operationsRaw = raw.get("applied-operations");
                    if (operationsRaw instanceof Iterable<?> operations) {
                        for (Object operation : operations) {
                            if (operation != null && !String.valueOf(operation).isBlank()) {
                                state.restoreOperation(reservation.id(), String.valueOf(operation));
                            }
                        }
                    }
                }
            }

            for (Map<?, ?> raw : section.getMapList("settled")) {
                String id = string(raw, "id");
                Object settledAtRaw = raw.get("settled-at");
                if (id != null && !id.isBlank() && settledAtRaw instanceof Number number) {
                    state.restoreTombstone(id, number.longValue());
                }
            }

            for (Map<?, ?> raw : section.getMapList("shortfalls")) {
                String reservationId = string(raw, "reservation-id");
                BigDecimal amount = Money.parse(string(raw, "amount"));
                Object recordedAtRaw = raw.get("recorded-at");
                if (reservationId != null && !reservationId.isBlank() && amount != null
                    && recordedAtRaw instanceof Number number) {
                    state.restoreShortfall(reservationId, amount, number.longValue());
                }
            }

            if (state.legacyCount() > 0) {
                info("Dealer '" + dealer + "' has " + state.legacyCount() + " open reservation(s) from an"
                    + " older NCCasino. They keep their old meaning (stake already in the balance) until they"
                    + " settle; every new bet holds its stake in escrow.");
            }
            reconcileOnLoad(state);
            states.put(dealer, state);
        }
    }

    private Reservation readReservation(String dealer, Map<?, ?> raw) {
        try {
            String id = string(raw, "id");
            String playerRaw = string(raw, "player");
            BigDecimal amount = Money.parse(string(raw, "amount"));
            if (id == null || id.isBlank() || playerRaw == null || amount == null) {
                warn("Skipping a malformed reservation on dealer '" + dealer + "': " + raw);
                return null;
            }
            UUID player = UUID.fromString(playerRaw);
            CurrencyMode mode = CurrencyMode.valueOf(
                string(raw, "currency-mode") == null ? "STANDARD" : string(raw, "currency-mode"));
            BankedCurrency currency = new BankedCurrency(
                mode, string(raw, "currency-material"), string(raw, "currency-name"));

            long created = 0L;
            Object createdRaw = raw.get("created");
            if (createdRaw instanceof Number number) {
                created = number.longValue();
            }
            return new Reservation(
                id, dealer, player, string(raw, "game"), currency, amount, created);
        } catch (IllegalArgumentException e) {
            warn("Skipping an unreadable reservation on dealer '" + dealer + "': " + raw + " (" + e + ")");
            return null;
        }
    }

    private static String string(Map<?, ?> raw, String key) {
        Object value = raw.get(key);
        return value == null ? null : String.valueOf(value);
    }

    /**
     * Repairs the one inconsistency that can survive a bad shutdown or a hand
     * edit: reservations totalling more than the stored balance. The
     * reservations win -- they are promises already made to players -- and the
     * balance is raised to cover them, loudly.
     */
    private void reconcileOnLoad(DealerBudgetState state) {
        BigDecimal reserved = state.reservedTotal();
        if (Money.atLeast(state.liveBalance(), reserved)) {
            return;
        }
        warn("Dealer '" + state.dealerInternalName() + "' loaded with "
            + Money.store(reserved) + " reserved but only " + Money.store(state.liveBalance())
            + " on hand. Honoring the reservations and raising the balance to match --"
            + " no promised payout is being cancelled. Please check this dealer's funding.");
        state.setLiveBalance(reserved);
    }

    private void info(String message) {
        if (plugin != null && plugin.getLogger() != null) {
            plugin.getLogger().info("[NCCasino] dealer-budgets.yml: " + message);
        }
    }

    private void warn(String message) {
        if (plugin != null && plugin.getLogger() != null) {
            plugin.getLogger().warning("[NCCasino] dealer-budgets.yml: " + message);
        }
    }

    // ---- persistence --------------------------------------------------

    private StoreFile storeFile() {
        if (storeFile == null) {
            storeFile = new StoreFile(file, plugin != null ? plugin.getLogger() : null);
        }
        return storeFile;
    }

    private synchronized boolean persist() {
        FileConfiguration config = new YamlConfiguration();
        config.set("version", SCHEMA_VERSION);
        for (DealerBudgetState state : states.values()) {
            String base = "dealers." + state.dealerInternalName();
            config.set(base + ".live-balance", Money.store(state.liveBalance()));
            config.set(base + ".refill-boundary", state.refillBoundaryEpochSeconds());
            config.set(base + ".baseline-initialized", state.baselineInitializedAtEpochSeconds());

            List<Map<String, Object>> serialized = new ArrayList<>();
            for (Reservation reservation : state.reservations()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", reservation.id());
                entry.put("player", reservation.playerId() == null ? null : reservation.playerId().toString());
                entry.put("game", reservation.gameType());
                entry.put("amount", Money.store(reservation.amount()));
                entry.put("created", reservation.createdAtEpochSeconds());
                BankedCurrency currency = reservation.currency();
                entry.put("currency-mode", currency == null ? null : currency.mode().name());
                entry.put("currency-material", currency == null ? null : currency.material());
                entry.put("currency-name", currency == null ? null : currency.name());
                if (state.isLegacy(reservation.id())) {
                    entry.put("legacy", true);
                    BigDecimal creditedStake = state.creditedStake(reservation.id());
                    if (creditedStake != null) {
                        entry.put("credited-stake", Money.store(creditedStake));
                    }
                } else {
                    BigDecimal escrowed = state.escrowedStake(reservation.id());
                    entry.put("escrowed-stake", Money.store(escrowed == null ? Money.ZERO : escrowed));
                }
                BigDecimal settlementPayout = state.settlementIntent(reservation.id());
                if (settlementPayout != null) {
                    entry.put("settlement-payout", Money.store(settlementPayout));
                }
                if (!state.operations(reservation.id()).isEmpty()) {
                    entry.put("applied-operations", new ArrayList<>(state.operations(reservation.id())));
                }
                serialized.add(entry);
            }
            config.set(base + ".reservations", serialized);

            List<Map<String, Object>> settled = new ArrayList<>();
            for (Map.Entry<String, Long> tombstone : state.tombstoneEntries()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", tombstone.getKey());
                entry.put("settled-at", tombstone.getValue());
                settled.add(entry);
            }
            config.set(base + ".settled", settled);

            List<Map<String, Object>> shortfalls = new ArrayList<>();
            for (DealerBudgetState.Shortfall shortfall : state.shortfalls()) {
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("reservation-id", shortfall.reservationId());
                entry.put("amount", Money.store(shortfall.amount()));
                entry.put("recorded-at", shortfall.recordedAtEpochSeconds());
                shortfalls.add(entry);
            }
            config.set(base + ".shortfalls", shortfalls);
        }
        // StoreFile.save writes through a temp file, so an interrupted write
        // cannot leave a half-written economic record.
        try {
            return storeFile().save(config);
        } catch (IOException e) {
            if (plugin != null && plugin.getLogger() != null) {
                plugin.getLogger().log(Level.SEVERE,
                    "[NCCasino] Failed to save dealer-budgets.yml; the change was rolled back.", e);
            }
            return false;
        }
    }

    /**
     * Runs {@code mutation} against the dealer's state, persists, and rolls
     * the in-memory state back if the write fails.
     *
     * <p>This is the single place the "never report success off a failed
     * write" rule is enforced. A mutation that returns {@code null} is
     * abandoned without touching the disk.
     */
    private synchronized <T> T mutate(String dealer, java.util.function.Function<DealerBudgetState, T> mutation) {
        DealerBudgetState state = states.computeIfAbsent(dealer, DealerBudgetState::new);
        DealerBudgetState snapshot = state.copy();
        T result = mutation.apply(state);
        if (result == null) {
            state.restoreFrom(snapshot);
            return null;
        }
        if (persist()) {
            return result;
        }
        state.restoreFrom(snapshot);
        return null;
    }

    // ---- queries ------------------------------------------------------

    public synchronized DealerBudgetState state(String dealer) {
        return states.computeIfAbsent(dealer, DealerBudgetState::new);
    }

    /** A read-only snapshot for diagnostics; never used to make decisions. */
    public synchronized List<String> dealers() {
        return List.copyOf(states.keySet());
    }

    public synchronized BigDecimal liveBalance(String dealer) {
        return state(dealer).liveBalance();
    }

    public synchronized BigDecimal available(String dealer) {
        return state(dealer).available();
    }

    public synchronized BigDecimal reservedTotal(String dealer) {
        return state(dealer).reservedTotal();
    }

    /** Stakes of open bets held in escrow: the players' money, never part of {@link #liveBalance}. */
    public synchronized BigDecimal escrowedTotal(String dealer) {
        return state(dealer).escrowTotal();
    }

    /** Whether this open reservation was made under the pre-escrow rule (loaded from a version 1 or 2 file). */
    public synchronized boolean isLegacy(String dealer, String reservationId) {
        return state(dealer).isLegacy(reservationId);
    }

    /**
     * Drops a deleted dealer's ledger, so a new dealer later given the same name
     * starts from its own baseline instead of the old balance. A ledger that still
     * holds a reservation is kept: a promise outlives the dealer that made it.
     *
     * @return true if nothing is left for this dealer
     */
    public synchronized boolean forgetDealer(String dealer) {
        DealerBudgetState state = states.get(dealer);
        if (state == null) {
            return true;
        }
        if (!state.reservations().isEmpty()) {
            // Any open reservation, even one reserving 0, may hold a stake in escrow.
            warn("Dealer '" + dealer + "' was deleted while " + Money.store(state.reservedTotal())
                + " was still reserved (and " + Money.store(state.escrowTotal())
                + " held in escrow) for a round in progress; its budget is kept until the next"
                + " server start, which releases the reservation and then removes the budget.");
            return false;
        }
        states.remove(dealer);
        if (persist()) {
            return true;
        }
        states.put(dealer, state);
        return false;
    }

    // ---- administrative funding ---------------------------------------

    /**
     * Sets a dealer's balance outright. Administrative only -- never called
     * from a game path.
     *
     * @return false if the write failed, in which case nothing changed
     */
    public synchronized boolean setBalance(String dealer, BigDecimal amount) {
        if (!Money.isSafe(amount)) {
            return false;
        }
        return mutate(dealer, state -> {
            // Refuse to drop below what is already promised; a promise
            // outranks an administrative adjustment.
            state.setLiveBalance(Money.max(amount, state.reservedTotal()));
            return Boolean.TRUE;
        }) != null;
    }

    /** Adds to a dealer's balance. Administrative or refill only. */
    public synchronized boolean deposit(String dealer, BigDecimal amount) {
        if (!Money.isSafe(amount) || !Money.isPositive(amount)) {
            return false;
        }
        return mutate(dealer, state -> {
            state.setLiveBalance(Money.min(Money.add(state.liveBalance(), amount), Money.MAX));
            return Boolean.TRUE;
        }) != null;
    }

    /**
     * Withdraws unreserved funds. Reserved money is never withdrawable -- that
     * is the rule that stops a dealer owing more than it holds.
     *
     * @return false if the write failed or the funds are not free
     */
    public synchronized boolean withdrawUnreserved(String dealer, BigDecimal amount) {
        if (!Money.isSafe(amount) || !Money.isPositive(amount)) {
            return false;
        }
        return mutate(dealer, state -> {
            if (!Money.atLeast(state.available(), amount)) {
                return null;
            }
            state.setLiveBalance(Money.subtract(state.liveBalance(), amount));
            return Boolean.TRUE;
        }) != null;
    }

    /**
     * One-time funding bootstrap for a freshly created LIMITED dealer: seeds
     * {@code live-balance} to the underwriting baseline exactly once, marked
     * by a dedicated, explicit {@code baseline-initialized} marker persisted
     * in the same step so a reload or restart can never repeat it.
     *
     * <p>Deliberately <strong>not</strong> gated on {@code refillBoundaryEpochSeconds}:
     * that field can become positive for reasons unrelated to this seed ever
     * having run (an ADD/RESET refill applying against a dealer that
     * predates this seed feature, or a dealer that was manually funded and
     * later refilled) -- treating it as proof of seeding is not
     * migration-safe, since a file written before this method existed can
     * have a positive refill boundary while never having received the
     * baseline floor. This method uses its own marker instead, which starts
     * at {@code 0} ("never seeded") for every file written before it
     * existed, regardless of the refill boundary's value. Because the
     * balance is only ever raised with {@code max(liveBalance, baseline)},
     * running this once during migration on an already-healthy, long-lived
     * dealer is a safe no-op, never a double-mint.
     *
     * <p>The refill boundary itself is still started here (unchanged
     * behavior) -- but only if it has genuinely never been touched
     * ({@code <= 0}); an already-running ADD/RESET clock is never reset back
     * to "now" merely because this seed is (re)considered during migration,
     * which would otherwise discard legitimately accrued refill periods.
     *
     * <p>A later change to the configured baseline never moves already-seeded
     * money -- this method only ever applies its floor once per dealer,
     * gated by the baseline-initialized marker, regardless of how many times
     * the baseline is edited afterward.
     *
     * @return whether the seed was actually applied. {@code false} for a
     *     dealer that has ever been seeded before, one with nothing to seed
     *     ({@code baseline <= 0}), or a write failure.
     */
    public synchronized boolean ensureInitialFunding(String dealer, BigDecimal baseline, long nowEpochSeconds) {
        if (!Money.isSafe(baseline) || !Money.isPositive(baseline)) {
            return false;
        }
        DealerBudgetState current = state(dealer);
        if (current.isBaselineInitialized()) {
            return false;
        }
        Boolean applied = mutate(dealer, state -> {
            if (state.isBaselineInitialized()) {
                // Lost a race with another caller between the check above
                // and this mutation; the other caller already seeded it.
                return null;
            }
            state.setLiveBalance(Money.max(state.liveBalance(), baseline));
            state.markBaselineInitialized(nowEpochSeconds);
            if (state.refillBoundaryEpochSeconds() <= 0L) {
                state.setRefillBoundary(nowEpochSeconds);
            }
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(applied);
    }

    // ---- refills ------------------------------------------------------

    /**
     * Applies any elapsed refill periods for this dealer.
     *
     * @return the number of periods applied, or 0 if nothing changed
     */
    public synchronized long applyRefill(
        String dealer, DealerBudgetSettings settings, long nowEpochSeconds) {

        if (settings == null || !settings.hasRefill()) {
            return 0L;
        }
        DealerBudgetState current = state(dealer);
        RefillPolicy.Result result = RefillPolicy.apply(
            settings,
            current.liveBalance(),
            current.reservedTotal(),
            current.refillBoundaryEpochSeconds(),
            nowEpochSeconds);

        if (!result.applied()) {
            return 0L;
        }
        Long applied = mutate(dealer, state -> {
            state.setLiveBalance(result.liveBalance());
            state.setRefillBoundary(result.boundaryEpochSeconds());
            return result.periodsElapsed();
        });
        return applied == null ? 0L : applied;
    }

    /** Stops a dealer's refill clock. Writes only when one was running. */
    public synchronized void stopRefillClock(String dealer) {
        if (state(dealer).refillBoundaryEpochSeconds() <= 0L) {
            return;
        }
        mutate(dealer, state -> {
            state.setRefillBoundary(0L);
            return Boolean.TRUE;
        });
    }

    // ---- reservations -------------------------------------------------

    /**
     * Holds a bet's stake in escrow and reserves that bet's largest net win,
     * in one persisted step.
     *
     * <p>{@code reservation.amount()} is the bet's own largest possible
     * <em>net</em> win (payout minus stake). It must fit in the dealer's own
     * unreserved money -- {@code liveBalance - reservedTotal} -- with no
     * credit for this stake or anyone else's: the stake is still the player's
     * and goes into escrow, outside the live balance.
     *
     * <p>Both halves land together or neither does. Idempotent on
     * {@link Reservation#id()}: a repeated call for the same commitment
     * returns the existing reservation and escrows nothing a second time,
     * <em>provided</em> the replayed payload actually matches: a reused id
     * carrying a different player, game, currency, exposure or stake is
     * refused rather than silently treated as the original commitment. A
     * commitment id that was already settled (see {@link
     * DealerBudgetState#tombstone}) is refused rather than recreated.
     *
     * @param stake what the player posts for this bet, held in escrow
     * @return the reservation, or {@code null} if the dealer's own money
     *     cannot cover the net win, the payload does not match a live
     *     commitment under the same id, the id was already settled, or the
     *     write failed. A {@code null} return means nothing changed and the
     *     caller must not take the wager.
     */
    public synchronized Reservation escrowAndReserve(Reservation reservation, BigDecimal stake) {
        if (reservation == null || !Money.isSafe(reservation.amount()) || !Money.isSafe(stake)
            || Money.isNegative(stake)) {
            return null;
        }
        String dealer = reservation.dealerInternalName();
        DealerBudgetState existingState = state(dealer);
        Reservation existing = existingState.reservation(reservation.id());
        if (existing != null) {
            if (!samePayload(existing, reservation) || existingState.isLegacy(reservation.id())) {
                warn("Commitment '" + reservation.id() + "' on dealer '" + dealer
                    + "' was reused with different player/game/currency/exposure data;"
                    + " refusing rather than mixing two commitments under one id.");
                return null;
            }
            BigDecimal escrowed = existingState.escrowedStake(reservation.id());
            if (escrowed != null && escrowed.compareTo(Money.of(stake)) != 0) {
                warn("Commitment '" + reservation.id() + "' on dealer '" + dealer
                    + "' was replayed with a different stake (" + Money.store(stake)
                    + " vs. the escrowed " + Money.store(escrowed)
                    + "); refusing rather than silently treating a mismatched replay as the"
                    + " original request.");
                return null;
            }
            // Same commitment, replayed with the same stake. The stake is
            // already in escrow and the win already reserved.
            return existing;
        }
        if (existingState.isTombstoned(reservation.id())) {
            warn("Commitment '" + reservation.id() + "' on dealer '" + dealer
                + "' was already settled and cannot be recreated; refusing.");
            return null;
        }

        return mutate(dealer, state -> {
            BigDecimal reservedAfter = Money.add(state.reservedTotal(), reservation.amount());
            if (!Money.atLeast(state.liveBalance(), reservedAfter)) {
                // The dealer's own money cannot cover this bet's net win.
                return null;
            }
            state.putReservation(reservation);
            state.setEscrowedStake(reservation.id(), stake);
            return reservation;
        });
    }

    /** Whether an existing reservation and a fresh replayed payload describe the same commitment. */
    private static boolean samePayload(Reservation existing, Reservation incoming) {
        return java.util.Objects.equals(existing.playerId(), incoming.playerId())
            && java.util.Objects.equals(existing.gameType(), incoming.gameType())
            && java.util.Objects.equals(existing.currency(), incoming.currency())
            && existing.amount().compareTo(incoming.amount()) == 0;
    }

    /**
     * Grows or shrinks an existing reservation in place -- a Mines tile, the
     * next round of a chain.
     *
     * <p><strong>Legacy, exposure-only idempotency.</strong> Prefer {@link
     * #adjustReservation(String, String, String, BigDecimal, BigDecimal)},
     * which distinguishes a true replay from a different, legitimate
     * operation that happens to land on the same resulting exposure. This
     * overload treats the reservation already being at {@code newAmount} as
     * proof of a replay, which is only right when every legitimate increase
     * changes the amount and posts no new stake.
     *
     * @param newAmount the commitment's new largest net win
     * @param additionalStake stake posted alongside the increase, added to
     *     escrow in the same persisted step
     * @return the updated reservation, or {@code null} if it cannot be covered
     *     or the write failed, in which case nothing changed
     */
    public synchronized Reservation adjustReservation(
        String dealer, String reservationId, BigDecimal newAmount, BigDecimal additionalStake) {

        if (!Money.isSafe(newAmount) || !Money.isSafe(additionalStake) || Money.isNegative(additionalStake)) {
            return null;
        }
        DealerBudgetState currentState = state(dealer);
        Reservation current = currentState.reservation(reservationId);
        if (current != null && current.amount().compareTo(Money.of(newAmount)) == 0) {
            // Already at the requested exposure: either nothing to do, or a
            // replay of an increase that already applied. Escrowing
            // additionalStake again would double-count a real stake.
            return current;
        }
        return mutate(dealer, state -> applyAdjustment(state, reservationId, newAmount, additionalStake, null));
    }

    /**
     * Grows or shrinks an existing reservation in place, guarded by an
     * explicit, caller-supplied {@code operationId} identifying this
     * specific economic action (e.g. one Roulette bet-placement click) --
     * distinct from {@code reservationId}, which identifies the whole
     * commitment being adjusted.
     *
     * <p>Idempotent on {@code operationId}, not on {@code newAmount}: a
     * replay of the exact same operation is a no-op, but a <em>different</em>
     * legitimate operation that happens to leave the reservation unchanged
     * still escrows its {@code additionalStake} exactly once. The
     * operation-identity guard is persisted with the active reservation, so an
     * older operation replayed after a newer one, or after a restart, remains
     * a no-op.
     *
     * @param newAmount the commitment's new largest net win; the growth must
     *     fit in the dealer's own unreserved money
     * @param additionalStake stake posted alongside the increase, added to
     *     escrow in the same persisted step
     * @return the updated reservation, or {@code null} if it cannot be
     *     covered, {@code operationId} is missing, or the write failed, in
     *     which case nothing changed
     */
    public synchronized Reservation adjustReservation(
        String dealer, String reservationId, String operationId, BigDecimal newAmount, BigDecimal additionalStake) {

        if (operationId == null || operationId.isBlank()
            || !Money.isSafe(newAmount) || !Money.isSafe(additionalStake) || Money.isNegative(additionalStake)) {
            return null;
        }
        DealerBudgetState currentState = state(dealer);
        Reservation current = currentState.reservation(reservationId);
        if (current == null) {
            return null;
        }
        if (currentState.isSameOperation(reservationId, operationId)) {
            // A true replay of this exact action: already applied.
            return current;
        }
        return mutate(dealer, state -> applyAdjustment(state, reservationId, newAmount, additionalStake, operationId));
    }

    /** The shared body of both {@code adjustReservation} overloads; {@code null} means refused. */
    private static Reservation applyAdjustment(
        DealerBudgetState state, String reservationId, BigDecimal newAmount,
        BigDecimal additionalStake, String operationId) {

        Reservation existing = state.reservation(reservationId);
        if (existing == null) {
            return null;
        }
        BigDecimal reservedAfter = Money.add(
            Money.subtract(state.reservedTotal(), existing.amount()), newAmount);
        Reservation updated = existing.withAmount(newAmount);
        if (state.isLegacy(reservationId)) {
            // Old rule, kept for a reservation loaded from a version 1 or 2
            // file: the stake is credited into the balance.
            BigDecimal balanceAfter = Money.min(Money.add(state.liveBalance(), additionalStake), Money.MAX);
            if (!Money.atLeast(balanceAfter, reservedAfter)) {
                return null;
            }
            state.setLiveBalance(balanceAfter);
            BigDecimal credited = state.creditedStake(reservationId);
            if (credited != null) {
                state.setCreditedStake(reservationId, Money.add(credited, additionalStake));
            }
        } else {
            if (!Money.atLeast(state.liveBalance(), reservedAfter)) {
                return null;
            }
            BigDecimal escrowed = state.escrowedStake(reservationId);
            state.setEscrowedStake(reservationId,
                Money.add(escrowed == null ? Money.ZERO : escrowed, additionalStake));
        }
        state.putReservation(updated);
        if (operationId != null) {
            state.recordOperation(reservationId, operationId);
        }
        return updated;
    }

    /**
     * Hands a returned stake back out of escrow (an undo, or a bet whose
     * debit failed) and sets the commitment's reservation to the net win of
     * what is still staked, in one persisted step.
     *
     * <p>Under the escrow rule this never touches the dealer's own money and
     * is never refused for funding: lowering a reservation only frees the
     * dealer's money, and the stake leaving was never the dealer's. It fails
     * only on a write failure, an unknown reservation, or a caller asking to
     * hand back more than is escrowed. The commitment closes (and is
     * tombstoned) once nothing is reserved and nothing is left in escrow.
     */
    public synchronized ReservationAdjustment reduceReservation(
        String dealer,
        String reservationId,
        String operationId,
        BigDecimal newAmount,
        BigDecimal stakeToRemove
    ) {
        if (reservationId == null || operationId == null || operationId.isBlank()
            || !Money.isSafe(newAmount) || !Money.isSafe(stakeToRemove) || Money.isNegative(stakeToRemove)) {
            return ReservationAdjustment.failed();
        }
        DealerBudgetState current = state(dealer);
        Reservation existing = current.reservation(reservationId);
        if (existing == null) {
            return current.isTombstoned(reservationId)
                ? ReservationAdjustment.closed()
                : ReservationAdjustment.failed();
        }
        if (current.isSameOperation(reservationId, operationId)) {
            return ReservationAdjustment.updated(existing);
        }

        ReservationAdjustment result = mutate(dealer, state -> {
            Reservation active = state.reservation(reservationId);
            if (active == null) {
                return null;
            }
            BigDecimal normalizedRemoval = Money.of(stakeToRemove);
            BigDecimal otherReserved = Money.subtract(state.reservedTotal(), active.amount());
            BigDecimal reservedAfter = Money.add(otherReserved, newAmount);

            if (state.isLegacy(reservationId)) {
                // Old rule (version 1/2 reservation): the stake is inside the
                // live balance, so handing it back takes it out of there.
                BigDecimal balanceAfter = Money.subtract(state.liveBalance(), normalizedRemoval);
                if (Money.isNegative(balanceAfter) || !Money.atLeast(balanceAfter, reservedAfter)) {
                    return null;
                }
                BigDecimal credited = state.creditedStake(reservationId);
                if (credited != null && credited.compareTo(normalizedRemoval) < 0) {
                    return null;
                }
                state.setLiveBalance(balanceAfter);
                if (!Money.isPositive(newAmount)) {
                    state.removeReservation(reservationId);
                    state.tombstone(reservationId);
                    return ReservationAdjustment.closed();
                }
                Reservation updated = active.withAmount(newAmount);
                state.putReservation(updated);
                if (credited != null) {
                    state.setCreditedStake(reservationId, Money.subtract(credited, normalizedRemoval));
                }
                state.recordOperation(reservationId, operationId);
                return ReservationAdjustment.updated(updated);
            }

            BigDecimal escrowed = state.escrowedStake(reservationId);
            escrowed = escrowed == null ? Money.ZERO : escrowed;
            if (escrowed.compareTo(normalizedRemoval) < 0) {
                // More than this commitment holds: a caller bug, never a
                // reason to move the dealer's money.
                return null;
            }
            if (Money.of(newAmount).compareTo(active.amount()) > 0
                && !Money.atLeast(state.liveBalance(), reservedAfter)) {
                // Not a reduction at all, and the dealer cannot cover it.
                return null;
            }
            BigDecimal escrowAfter = Money.subtract(escrowed, normalizedRemoval);
            if (!Money.isPositive(newAmount) && !Money.isPositive(escrowAfter)) {
                state.removeReservation(reservationId);
                state.tombstone(reservationId);
                return ReservationAdjustment.closed();
            }
            Reservation updated = active.withAmount(newAmount);
            state.putReservation(updated);
            state.setEscrowedStake(reservationId, escrowAfter);
            state.recordOperation(reservationId, operationId);
            return ReservationAdjustment.updated(updated);
        });
        return result == null ? ReservationAdjustment.failed() : result;
    }

    /**
     * Settles a commitment and releases its reservation, in one persisted
     * step. {@code payout} is the gross amount the player receives for this
     * commitment, stake included.
     *
     * <p>Under the escrow rule, with {@code S} the escrowed stake and {@code
     * R} the reservation:
     *
     * <ul>
     *   <li>{@code payout <= S} (a loss, a push, a surrender, a partial
     *       result): the player gets {@code payout} from escrow and the rest,
     *       {@code S - payout}, becomes the dealer's.
     *   <li>{@code payout > S} (a win): the player gets {@code S} back from
     *       escrow plus the net win {@code payout - S}, debited from the
     *       dealer: first from {@code R}, then -- for anything beyond it --
     *       from the dealer's free money ({@code live} minus every other
     *       reservation). Only what free money cannot cover is recorded as a
     *       shortfall: the player is still paid in full by the game layer,
     *       and the dealer's books say exactly how much of that had no
     *       backing. Other bets' reservations are never touched.
     * </ul>
     *
     * <p>A legacy reservation (version 1/2 file) keeps the old rule: the
     * stake is already inside the balance, and the whole payout is debited,
     * bounded by what is left once every other reservation stays covered.
     *
     * <p>Idempotent by construction. The reservation is removed as part of
     * settling, so a replayed settlement finds nothing and reports
     * {@link Settlement.Status#ALREADY_SETTLED} without moving money. The
     * commitment id is also retained afterward (see {@link
     * DealerBudgetState#tombstone}) so a later call cannot recreate it. A
     * player's awarded result is never reduced here: {@link
     * Settlement#paid()} is always the full requested {@code payout}.
     *
     * <p>Two writes, as before: the exact payout is first persisted as the
     * reservation's {@code settlement-payout}, then the money moves and the
     * reservation goes. A crash between them leaves the reservation with its
     * known result, which the next start completes.
     */
    public synchronized Settlement settle(String dealer, String reservationId, BigDecimal payout) {
        if (!Money.isSafe(payout) || Money.isNegative(payout)) {
            return Settlement.numericLimit();
        }
        DealerBudgetState current = state(dealer);
        if (!current.hasReservation(reservationId)) {
            return Settlement.alreadySettled();
        }

        BigDecimal normalizedPayout = Money.of(payout);
        BigDecimal existingIntent = current.settlementIntent(reservationId);
        if (existingIntent != null && existingIntent.compareTo(normalizedPayout) != 0) {
            warn("Commitment '" + reservationId + "' on dealer '" + dealer
                + "' was retried with payout " + Money.store(normalizedPayout)
                + " but its durable settlement intent is " + Money.store(existingIntent)
                + "; refusing the mismatched retry.");
            return Settlement.failed();
        }
        noteBooking(dealer, current, Map.of(reservationId, normalizedPayout));
        if (existingIntent == null) {
            Boolean recorded = mutate(dealer, state -> {
                if (!state.hasReservation(reservationId)) {
                    return null;
                }
                state.recordSettlementIntent(reservationId, normalizedPayout);
                return Boolean.TRUE;
            });
            if (!Boolean.TRUE.equals(recorded)) {
                return Settlement.failed();
            }
        }

        Settlement result = mutate(dealer, state -> applySettlement(state, reservationId, normalizedPayout));
        return result == null ? Settlement.failed() : result;
    }

    /**
     * Settles several commitments of one dealer together -- a Blackjack hand
     * and its Double Down -- so a crash can never leave one of them with a
     * recorded result and the other without.
     *
     * <p>Two writes in all, however many commitments: the first records every
     * payout as its reservation's {@code settlement-payout} at once, the
     * second moves the money for all of them and removes every reservation.
     * A crash between them leaves each reservation with its known result,
     * which the next start completes. Each commitment settles exactly as
     * {@link #settle} would, in the given order.
     *
     * @param payouts reservation id to gross payout, in settlement order
     * @return one result per id, in the same order. A commitment already
     *     settled reports {@link Settlement.Status#ALREADY_SETTLED}; if any
     *     payout is invalid, a recorded result disagrees, or a write fails,
     *     every still-open commitment reports {@link Settlement.Status#FAILED}
     *     (or {@link Settlement.Status#NUMERIC_LIMIT}) and nothing moved.
     */
    public synchronized Map<String, Settlement> settleTogether(String dealer, Map<String, BigDecimal> payouts) {
        Map<String, Settlement> results = new LinkedHashMap<>();
        if (payouts == null || payouts.isEmpty()) {
            return results;
        }
        DealerBudgetState current = state(dealer);
        Map<String, BigDecimal> open = new LinkedHashMap<>();
        boolean invalid = false;
        boolean mismatch = false;
        for (Map.Entry<String, BigDecimal> entry : payouts.entrySet()) {
            String id = entry.getKey();
            BigDecimal payout = entry.getValue();
            if (!Money.isSafe(payout) || Money.isNegative(payout)) {
                invalid = true;
                continue;
            }
            if (!current.hasReservation(id)) {
                continue;
            }
            BigDecimal normalized = Money.of(payout);
            BigDecimal existingIntent = current.settlementIntent(id);
            if (existingIntent != null && existingIntent.compareTo(normalized) != 0) {
                warn("Commitment '" + id + "' on dealer '" + dealer
                    + "' was retried with payout " + Money.store(normalized)
                    + " but its durable settlement intent is " + Money.store(existingIntent)
                    + "; refusing the mismatched retry.");
                mismatch = true;
            }
            open.put(id, normalized);
        }
        if (invalid || mismatch) {
            for (Map.Entry<String, BigDecimal> entry : payouts.entrySet()) {
                String id = entry.getKey();
                BigDecimal payout = entry.getValue();
                if (!Money.isSafe(payout) || Money.isNegative(payout)) {
                    results.put(id, Settlement.numericLimit());
                } else if (!open.containsKey(id)) {
                    results.put(id, Settlement.alreadySettled());
                } else {
                    results.put(id, Settlement.failed());
                }
            }
            return results;
        }

        noteBooking(dealer, current, open);
        boolean needsIntent = false;
        for (String id : open.keySet()) {
            if (current.settlementIntent(id) == null) {
                needsIntent = true;
                break;
            }
        }
        boolean intentsRecorded = !needsIntent || Boolean.TRUE.equals(mutate(dealer, state -> {
            for (Map.Entry<String, BigDecimal> entry : open.entrySet()) {
                if (!state.hasReservation(entry.getKey())) {
                    return null;
                }
                state.recordSettlementIntent(entry.getKey(), entry.getValue());
            }
            return Boolean.TRUE;
        }));

        Map<String, Settlement> settled = !intentsRecorded || open.isEmpty() ? null : mutate(dealer, state -> {
            Map<String, Settlement> each = new LinkedHashMap<>();
            for (Map.Entry<String, BigDecimal> entry : open.entrySet()) {
                Settlement one = applySettlement(state, entry.getKey(), entry.getValue());
                if (one == null) {
                    return null;
                }
                each.put(entry.getKey(), one);
            }
            return each;
        });
        for (String id : payouts.keySet()) {
            if (!open.containsKey(id)) {
                results.put(id, Settlement.alreadySettled());
            } else if (settled == null) {
                results.put(id, Settlement.failed());
            } else {
                results.put(id, settled.get(id));
            }
        }
        return results;
    }

    /**
     * Moves the money for one settlement and removes its reservation, in
     * memory only (the caller persists). {@code null} if it is not open.
     *
     * <p>A win's net part {@code payout - S} is debited first from this
     * bet's own reservation and then, for anything beyond it, from the
     * dealer's free money ({@code live} minus every other reservation). Only
     * what neither can cover is recorded as a shortfall, so the books stay
     * exact: the balance always falls by exactly what the dealer really paid.
     */
    private static Settlement applySettlement(DealerBudgetState state, String reservationId, BigDecimal normalizedPayout) {
        Reservation active = state.reservation(reservationId);
        if (active == null) {
            return null;
        }
        boolean legacy = state.isLegacy(reservationId);
        BigDecimal escrowed = state.escrowedStake(reservationId);
        escrowed = escrowed == null ? Money.ZERO : escrowed;
        state.removeReservation(reservationId);
        state.tombstone(reservationId);
        // reservedTotal() now excludes the reservation just removed: it
        // is exactly "everyone else's" promise, which this settlement
        // must never consume. What is left -- this bet's own reservation
        // plus the dealer's free money -- may all go to this payout.
        BigDecimal otherReserved = state.reservedTotal();
        BigDecimal availableForThis = Money.clampNonNegative(
            Money.subtract(state.liveBalance(), otherReserved));

        if (legacy) {
            boolean exposureViolation = normalizedPayout.compareTo(active.amount()) > 0;
            BigDecimal debit = Money.min(normalizedPayout, availableForThis);
            boolean insolvent = debit.compareTo(normalizedPayout) < 0;
            state.setLiveBalance(Money.subtract(state.liveBalance(), debit));
            if (insolvent) {
                state.recordShortfall(reservationId, Money.subtract(normalizedPayout, debit));
            }
            return Settlement.settled(normalizedPayout, exposureViolation, insolvent);
        }

        if (normalizedPayout.compareTo(escrowed) <= 0) {
            // Loss, push or partial return: what the player does not get
            // back from escrow becomes the dealer's.
            BigDecimal kept = Money.subtract(escrowed, normalizedPayout);
            state.setLiveBalance(Money.min(Money.add(state.liveBalance(), kept), Money.MAX));
            return Settlement.settled(normalizedPayout, false, false);
        }

        BigDecimal netWin = Money.subtract(normalizedPayout, escrowed);
        boolean exposureViolation = netWin.compareTo(active.amount()) > 0;
        // Up to R from this bet's reservation, the rest from free money.
        BigDecimal debit = Money.min(netWin, availableForThis);
        boolean insolvent = debit.compareTo(netWin) < 0;
        state.setLiveBalance(Money.subtract(state.liveBalance(), debit));
        if (insolvent) {
            // The player is still paid the full payout by the game/
            // delivery layer; this is the durable record of the part
            // the dealer's own money could not back at all.
            state.recordShortfall(reservationId, Money.subtract(netWin, debit));
        }
        return Settlement.settled(normalizedPayout, exposureViolation, insolvent);
    }

    /**
     * Tells the open-stake ledger what these settlements are about to put into
     * (or take out of) the dealer's own money, before any of it is written.
     */
    private void noteBooking(String dealer, DealerBudgetState state, Map<String, BigDecimal> payouts) {
        StakeLedger ledger = StakeLedger.of(plugin);
        if (ledger == null) {
            return;
        }
        for (Map.Entry<String, BigDecimal> entry : payouts.entrySet()) {
            Reservation reservation = state.reservation(entry.getKey());
            if (reservation == null || state.isLegacy(entry.getKey())) {
                continue;
            }
            BigDecimal stake = state.escrowedStake(entry.getKey());
            BigDecimal net = Money.subtract(stake == null ? Money.ZERO : stake, entry.getValue());
            BigDecimal free = Money.clampNonNegative(Money.add(
                Money.subtract(state.liveBalance(), state.reservedTotal()), reservation.amount()));
            // A dealer that runs dry pays only what it has.
            ledger.dealerBooked(reservation.playerId(), dealer, entry.getKey(), net.max(free.negate()));
        }
    }

    /**
     * Puts right what a round that a crash undid had moved: {@code delta} is
     * added to the dealer's own money, once per {@code reversalId}.
     *
     * @return whether the change is on disk (now or from an earlier call)
     */
    public synchronized boolean reverse(String dealer, String reversalId, BigDecimal delta) {
        if (state(dealer).isTombstoned(reversalId)) {
            return true;
        }
        return mutate(dealer, state -> {
            // What others were promised stays covered, whatever is undone here.
            state.setLiveBalance(Money.min(Money.add(state.liveBalance(), Money.of(delta)), Money.MAX)
                .max(state.reservedTotal()));
            state.tombstone(reversalId);
            return Boolean.TRUE;
        }) != null;
    }

    /** Durable awarded results still waiting for their ledger debit. */
    public synchronized Map<String, BigDecimal> settlementIntents(String dealer) {
        Map<String, BigDecimal> copy = new LinkedHashMap<>();
        for (Map.Entry<String, BigDecimal> entry : state(dealer).settlementIntentEntries()) {
            copy.put(entry.getKey(), entry.getValue());
        }
        return Map.copyOf(copy);
    }

    /**
     * Releases a reservation without paying it -- a player loss: under the
     * escrow rule the escrowed stake becomes the dealer's. Idempotent for the
     * same reason {@link #settle} is.
     */
    public synchronized Settlement release(String dealer, String reservationId) {
        return settle(dealer, reservationId, Money.ZERO);
    }

    /**
     * Returns a stake to a player for a push or cancellation, and releases the
     * reservation, in one persisted step. Under the escrow rule, refunding the
     * whole escrowed stake moves none of the dealer's own money and can never
     * be refused for funding.
     */
    public synchronized Settlement refund(String dealer, String reservationId, BigDecimal stake) {
        return settle(dealer, reservationId, stake);
    }

    /**
     * Outstanding shortfall records for a dealer, for administrative
     * reconciliation. Never auto-cleared -- an operator resolves them
     * deliberately (e.g. by depositing the missing amount), the same way
     * {@link #staleReservations} are reported.
     */
    public synchronized List<DealerBudgetState.Shortfall> shortfalls(String dealer) {
        return state(dealer).shortfalls();
    }

    /**
     * Marks a shortfall resolved once an administrator has restored the
     * missing backing (e.g. via {@link #deposit}) -- a deliberate, explicit
     * operator action, mirroring the design's rule that a stale reservation
     * of a live session is reported, never auto-released. Persisted atomically: if the write
     * fails, the shortfall record is restored exactly as it was, so a caller
     * can never believe a shortfall is resolved when it is not durably so.
     *
     * <p>Idempotent: resolving an id with no outstanding shortfall (already
     * resolved, or never recorded) returns {@code false} and changes nothing
     * -- it is a harmless no-op, not an error.
     *
     * @return whether a shortfall was actually present and durably cleared
     */
    public synchronized boolean resolveShortfall(String dealer, String reservationId) {
        if (reservationId == null || !state(dealer).hasShortfall(reservationId)) {
            return false;
        }
        Boolean resolved = mutate(dealer, state -> state.resolveShortfall(reservationId) ? Boolean.TRUE : null);
        return Boolean.TRUE.equals(resolved);
    }

    /** Reservations older than {@code olderThanSeconds}, for administrative review. */
    public synchronized List<Reservation> staleReservations(long nowEpochSeconds, long olderThanSeconds) {
        List<Reservation> stale = new ArrayList<>();
        for (DealerBudgetState state : states.values()) {
            for (Reservation reservation : state.reservations()) {
                long created = reservation.createdAtEpochSeconds();
                if (created > 0 && nowEpochSeconds - created > olderThanSeconds) {
                    stale.add(reservation);
                }
            }
        }
        return stale;
    }

    /**
     * Closes every reservation left by an earlier run of the server. Each
     * reservation id carries the random id of the game session that made it,
     * so after a crash nothing can ever settle one, and each would lock its
     * worst case out of the dealer's capacity for good. Called once when the
     * plugin starts, before any game can open, so every reservation still here
     * belongs to a session that is gone. One with a recorded settlement intent
     * was already awarded and is completed at that amount; any other is
     * released with nothing paid, so its stake stays with the dealer (an
     * escrowed stake moves into the dealer's balance, exactly as a legacy
     * reservation's credited stake already sits there).
     *
     * @return one line per reservation closed, for the console
     */
    public synchronized List<String> closeReservationsFromEarlierRuns() {
        List<String> closed = new ArrayList<>();
        StakeLedger ledger = StakeLedger.of(plugin);
        if (ledger != null) {
            ledger.dropUnwrittenBookings((dealer, id) ->
                state(dealer).hasReservation(id) && state(dealer).settlementIntent(id) == null);
        }
        for (String dealer : new ArrayList<>(states.keySet())) {
            for (Reservation reservation : new ArrayList<>(states.get(dealer).reservations())) {
                BigDecimal intent = states.get(dealer).settlementIntent(reservation.id());
                BigDecimal escrow = states.get(dealer).escrowedStake(reservation.id());
                // The open-stake ledger gives the player back an unfinished bet, so the dealer cannot keep it.
                // A player it has never heard of was not charged yet: the reservation is saved first.
                boolean undone = intent == null && escrow != null && ledger != null
                    && (ledger.existedBefore() || ledger.knows(reservation.playerId()));
                BigDecimal payout = undone ? escrow : intent == null ? Money.ZERO : intent;
                Settlement result = settle(dealer, reservation.id(), payout);
                String what = undone
                    ? "released it (the unfinished " + reservation.gameType() + " bet of " + Money.store(escrow) + " is undone)"
                    : intent == null
                    ? "released it (the " + reservation.gameType() + " stake stays with the dealer)"
                    : "completed its awarded payout of " + Money.store(intent);
                closed.add("Dealer '" + dealer + "': a reservation of " + Money.store(reservation.amount())
                    + " for player " + reservation.playerId() + " was left by an earlier run; "
                    + (result.status() == Settlement.Status.FAILED ? "could not close it (will retry next start)" : what) + ".");
            }
        }
        return closed;
    }

    /**
     * Forgets the ledger of every dealer not in {@code existingDealers}: a dealer
     * deleted while a round still held a reservation, or removed by hand from
     * config.yml. Run at startup after {@link #closeReservationsFromEarlierRuns},
     * so no reservation keeps such a ledger alive.
     *
     * @return the dealers whose ledger was removed
     */
    public synchronized List<String> forgetDealersNotIn(java.util.Set<String> existingDealers) {
        List<String> forgotten = new ArrayList<>();
        for (String dealer : new ArrayList<>(states.keySet())) {
            if (!existingDealers.contains(dealer) && forgetDealer(dealer)) {
                forgotten.add(dealer);
            }
        }
        return forgotten;
    }

    /** Forces a reload from disk. Test and administrative use. */
    public synchronized void reload() {
        load();
    }
}
