package org.nc.nccasino.payout;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.nc.nccasino.helpers.StoreFile;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.currency.MoneyHelper;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Durable, UUID-keyed store for {@link PendingPayout} records, backed by a
 * dedicated {@code data/pending-payouts.yml} file (deliberately separate
 * from {@code preferences.yml} — this is money-bearing state, not a sound/
 * message preference). Survives server restarts between when a
 * disconnected player's outcome is calculated and when they reconnect.
 *
 * <p>Memory is the truth while the server runs; a failed disk write never
 * changes what is owed:
 * <ul>
 *   <li>{@link #addPendingPayout} keeps the record even if it cannot be
 *       written, so a caller that is told {@code true} can clear its own
 *       game state.</li>
 *   <li>{@link #attemptDeliver} keeps a record whose currency deposit
 *       failed pending for a later retry rather than losing it.</li>
 *   <li>Whatever {@code pending-payouts.yml} does not show yet (records owed,
 *       and records already delivered) is written to
 *       {@code pending-payouts-journal.yml} instead and applied on top of the
 *       main file at the next start, so a restart neither forgets a debt nor
 *       pays a delivered one again. Every later write, {@link #flush} and
 *       {@link #shutdown} retry the main file; the journal is deleted once
 *       the main file is current.</li>
 * </ul>
 *
 * <p>A record is taken off the disk just before it is paid and put back if the
 * payment fails, so a crash in between can never pay it twice.
 *
 * <p>Not covered: a disk that accepts neither file until the server stops (those debts
 * and deliveries are logged in full for manual settlement).
 */
public class PendingPayoutStore {

    /** In the main file: the id of the last journal whose changes that file already contains. */
    private static final String JOURNAL_APPLIED = "journal-applied";
    private static final String JOURNAL_ID = "journal-id";
    private static final String JOURNAL_DELIVERED = "delivered";

    private final Nccasino plugin;
    private final File file;
    private final File journalFile;
    /** Guards the file against being rebuilt over unreadable or skipped data. */
    private StoreFile storeFile;
    private StoreFile journalStore;
    private final Map<UUID, PendingPayout> byId = new LinkedHashMap<>();
    private final Map<UUID, List<PendingPayout>> byPlayer = new HashMap<>();
    /** Records in memory that the main file does not show as they are now (new, or reduced). */
    private final Set<UUID> unsavedRecords = new LinkedHashSet<>();
    /** Records already delivered that the main file may still show as owed. */
    private final Set<UUID> unsavedDeliveries = new LinkedHashSet<>();
    /** Id of the journal file on disk; {@code null} if there is none that this store wrote or applied. */
    private String journalIdOnDisk;
    private String appliedJournalId;
    /** Whether the journal on disk holds exactly the two unsaved sets. */
    private boolean journalCurrent;
    private boolean saveFailing;
    private boolean journalFailing;

    public PendingPayoutStore(Nccasino plugin) {
        this.plugin = plugin;

        File dataFolder = new File(plugin.getDataFolder(), "data");
        if (!dataFolder.exists()) {
            dataFolder.mkdirs();
        }
        this.file = new File(dataFolder, "pending-payouts.yml");
        this.journalFile = new File(dataFolder, "pending-payouts-journal.yml");

        load();
    }

    private synchronized void load() {
        byId.clear();
        byPlayer.clear();
        unsavedRecords.clear();
        unsavedDeliveries.clear();

        if (file.exists()) {
            FileConfiguration config = storeFile().load();
            appliedJournalId = config.getString(JOURNAL_APPLIED);
            ConfigurationSection section = config.getConfigurationSection("payouts");
            if (section != null) {
                for (String idKey : section.getKeys(false)) {
                    try {
                        PendingPayout payout = readRecord(section, idKey);
                        if (byId.containsKey(payout.id())) {
                            // One id written twice (upper and lower case, by hand):
                            // it is one debt, and only one of the two can be marked paid.
                            plugin.getLogger().warning("[NCCasino] Pending payout record '" + idKey
                                + "' appears twice in pending-payouts.yml; the first is used and this one"
                                + " is kept under 'unloaded'");
                            storeFile().preserve("payouts." + idKey);
                            continue;
                        }
                        indexAdd(payout);
                    } catch (IllegalArgumentException | NullPointerException e) {
                        plugin.getLogger().log(Level.WARNING,
                            "[NCCasino] Skipping malformed pending payout record '" + idKey
                                + "' in pending-payouts.yml; it is kept under 'unloaded'", e);
                        storeFile().preserve("payouts." + idKey);
                    }
                }
            }
        }

        loadJournal();
    }

    /**
     * Applies what an earlier run could not write to the main file, then
     * tries to write it there now.
     */
    private void loadJournal() {
        if (!journalFile.exists()) {
            return;
        }
        FileConfiguration journal = journalStore().load();
        if (journalStore().isReadOnly()) {
            // StoreFile has logged it and copied it aside; it is left for the administrator.
            return;
        }
        journalIdOnDisk = journal.getString(JOURNAL_ID, "");
        if (journalIdOnDisk.equals(appliedJournalId)) {
            // The main file already contains these changes; only the delete
            // after that save failed. Applying them again could re-add a
            // payout that has been delivered since.
            discardJournal();
            return;
        }

        boolean skipped = false;
        ConfigurationSection section = journal.getConfigurationSection("payouts");
        if (section != null) {
            for (String idKey : section.getKeys(false)) {
                try {
                    PendingPayout payout = readRecord(section, idKey);
                    PendingPayout saved = byId.get(payout.id());
                    if (saved != null) {
                        indexRemove(saved);
                    }
                    indexAdd(payout);
                    unsavedRecords.add(payout.id());
                } catch (IllegalArgumentException | NullPointerException e) {
                    skipped = true;
                    plugin.getLogger().log(Level.SEVERE, "[NCCasino] Skipping malformed pending payout record '"
                        + idKey + "' in " + journalFile.getName(), e);
                }
            }
        }
        for (String idKey : journal.getStringList(JOURNAL_DELIVERED)) {
            try {
                UUID id = UUID.fromString(idKey);
                PendingPayout saved = byId.get(id);
                if (saved != null) {
                    indexRemove(saved);
                }
                unsavedRecords.remove(id);
                unsavedDeliveries.add(id);
            } catch (IllegalArgumentException e) {
                skipped = true;
                plugin.getLogger().log(Level.SEVERE, "[NCCasino] Skipping malformed delivered payout id '"
                    + idKey + "' in " + journalFile.getName(), e);
            }
        }
        if (skipped) {
            keepJournalCopy();
        }
        journalCurrent = true;
        plugin.getLogger().warning("[NCCasino] Applied " + unsavedRecords.size() + " owed and "
            + unsavedDeliveries.size() + " delivered pending payout(s) from " + journalFile.getName()
            + " that an earlier run could not save to pending-payouts.yml.");
        save();
    }

    /** The journal is deleted once applied, so entries that could not be read are kept in a copy first. */
    private void keepJournalCopy() {
        File copy = new File(journalFile.getParentFile(),
            journalFile.getName() + ".skipped-" + System.currentTimeMillis());
        try {
            Files.copy(journalFile.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            plugin.getLogger().severe("[NCCasino] " + journalFile.getName() + " had entries that could not be read;"
                + " a copy was saved as " + copy.getName() + ".");
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "[NCCasino] Could not copy " + journalFile.getName() + " aside.", e);
        }
    }

    private static PendingPayout readRecord(ConfigurationSection section, String idKey) {
        UUID id = UUID.fromString(idKey);
        UUID playerId = UUID.fromString(section.getString(idKey + ".player"));
        String gameType = section.getString(idKey + ".game-type", "");
        String dealer = section.getString(idKey + ".dealer", null);
        CurrencyMode mode = CurrencyMode.valueOf(section.getString(idKey + ".currency-mode", "STANDARD"));
        String material = section.getString(idKey + ".currency-material", null);
        String currencyName = section.getString(idKey + ".currency-name", "");
        double amount = readAmount(section.get(idKey + ".amount"));
        long createdAt = section.getLong(idKey + ".created-at", System.currentTimeMillis());
        String context = section.getString(idKey + ".context", "");

        return new PendingPayout(
            id, playerId, gameType, dealer, mode, material, currencyName, amount, createdAt, context);
    }

    /**
     * A quoted number in a hand-edited file is still that number. Anything
     * that is not a number makes the record malformed (kept, not paid)
     * instead of a payout of zero, which would be delivered and dropped.
     */
    private static double readAmount(Object raw) {
        if (raw == null) {
            return 0d;
        }
        double amount = raw instanceof Number number
            ? number.doubleValue()
            : new BigDecimal(String.valueOf(raw).trim()).doubleValue();
        if (!Double.isFinite(amount)) {
            throw new IllegalArgumentException("amount is not a usable number: " + raw);
        }
        return amount;
    }

    private static void writeRecord(FileConfiguration config, PendingPayout payout) {
        String base = "payouts." + payout.id();
        config.set(base + ".player", payout.playerId().toString());
        config.set(base + ".game-type", payout.gameType());
        config.set(base + ".dealer", payout.dealerInternalName());
        config.set(base + ".currency-mode", payout.currencyMode().name());
        config.set(base + ".currency-material", payout.currencyMaterial());
        config.set(base + ".currency-name", payout.currencyName());
        config.set(base + ".amount", payout.amount());
        config.set(base + ".created-at", payout.createdAtEpochMillis());
        config.set(base + ".context", payout.context());
    }

    private StoreFile storeFile() {
        if (storeFile == null) {
            storeFile = new StoreFile(file, plugin != null ? plugin.getLogger() : null);
        }
        return storeFile;
    }

    private StoreFile journalStore() {
        if (journalStore == null) {
            journalStore = new StoreFile(journalFile, plugin != null ? plugin.getLogger() : null);
        }
        return journalStore;
    }

    /**
     * Writes the main file from memory. It is rebuilt whole from
     * {@code byId}, so a retry cannot write a record twice.
     */
    private boolean persist() {
        FileConfiguration config = new YamlConfiguration();
        String applied = journalIdOnDisk != null ? journalIdOnDisk : appliedJournalId;
        if (applied != null) {
            config.set(JOURNAL_APPLIED, applied);
        }
        for (PendingPayout payout : byId.values()) {
            writeRecord(config, payout);
        }

        try {
            if (!storeFile().save(config)) {
                return false;
            }
        } catch (IOException e) {
            // Saves are retried every minute while the disk is broken; one stack trace per outage is enough.
            if (!saveFailing) {
                plugin.getLogger().log(Level.SEVERE, "[NCCasino] Failed to save pending-payouts.yml", e);
            }
            saveFailing = true;
            return false;
        }
        appliedJournalId = applied;
        if (saveFailing) {
            saveFailing = false;
            plugin.getLogger().info("[NCCasino] pending-payouts.yml can be saved again.");
        }
        return true;
    }

    /**
     * Writes memory to the main file or, if that fails, what the main file is
     * missing to the journal. The caller has already put its change in
     * {@code unsavedRecords} / {@code unsavedDeliveries}.
     *
     * @return whether the main file is current
     */
    private boolean save() {
        if (persist()) {
            unsavedRecords.clear();
            unsavedDeliveries.clear();
            discardJournal();
            return true;
        }
        if (!journalCurrent) {
            writeJournal();
        }
        return false;
    }

    private void writeJournal() {
        FileConfiguration config = new YamlConfiguration();
        // A new id on every write: the main file names the journal it has taken in by this id.
        String id = UUID.randomUUID().toString();
        config.set(JOURNAL_ID, id);
        for (UUID recordId : unsavedRecords) {
            PendingPayout payout = byId.get(recordId);
            if (payout != null) {
                writeRecord(config, payout);
            }
        }
        List<String> delivered = new ArrayList<>();
        for (UUID deliveredId : unsavedDeliveries) {
            delivered.add(deliveredId.toString());
        }
        config.set(JOURNAL_DELIVERED, delivered);

        try {
            if (journalStore().save(config)) {
                journalIdOnDisk = id;
                journalCurrent = true;
                journalFailing = false;
            }
        } catch (IOException e) {
            if (!journalFailing) {
                plugin.getLogger().log(Level.SEVERE, "[NCCasino] Failed to save " + journalFile.getName(), e);
            }
            journalFailing = true;
        }
    }

    /**
     * Deletes a journal the main file has taken in. A failed delete is
     * harmless: the main file names that journal as applied.
     */
    private void discardJournal() {
        journalCurrent = false;
        if (journalIdOnDisk != null && (!journalFile.exists() || journalFile.delete())) {
            journalIdOnDisk = null;
        }
    }

    private String whereKept() {
        return journalCurrent
            ? "It is kept in " + journalFile.getName() + " and in memory until pending-payouts.yml can be saved."
            : "It is held in memory only and is saved as soon as the disk allows.";
    }

    private static String describe(PendingPayout payout) {
        return payout.id() + " (" + payout.amount() + " " + payout.currencyName() + " [" + payout.currencyMode()
            + (payout.currencyMaterial() != null ? " " + payout.currencyMaterial() : "") + "] owed to "
            + payout.playerId() + ", " + payout.gameType() + " at " + payout.dealerInternalName() + ")";
    }

    /**
     * Tries again to save what an earlier failed write left unsaved. Cheap
     * when there is nothing to do.
     *
     * @return whether pending-payouts.yml now matches memory
     */
    public synchronized boolean flush() {
        if (unsavedRecords.isEmpty() && unsavedDeliveries.isEmpty()) {
            // Nothing unsaved; at most a journal file whose delete failed earlier.
            discardJournal();
            return true;
        }
        return save();
    }

    /**
     * The last save attempt, at plugin disable. Whatever is then in neither
     * file is logged in full, because only the log is left to settle it from.
     */
    public synchronized void shutdown() {
        if (flush()) {
            return;
        }
        if (journalCurrent) {
            plugin.getLogger().warning("[NCCasino] pending-payouts.yml could not be saved at shutdown; "
                + unsavedRecords.size() + " owed and " + unsavedDeliveries.size()
                + " delivered pending payout(s) are in " + journalFile.getName()
                + " and are applied at the next start.");
            return;
        }
        plugin.getLogger().severe("[NCCasino] Pending payouts could not be saved at shutdown, neither to"
            + " pending-payouts.yml nor to " + journalFile.getName() + ". Settle the following by hand against"
            + " both files before the next start:");
        for (UUID id : unsavedRecords) {
            PendingPayout payout = byId.get(id);
            if (payout != null) {
                plugin.getLogger().severe("[NCCasino]   owed, not saved: " + describe(payout));
            }
        }
        for (UUID id : unsavedDeliveries) {
            plugin.getLogger().severe("[NCCasino]   already delivered, removal not saved (would be paid again): " + id);
        }
    }

    private void indexAdd(PendingPayout payout) {
        byId.put(payout.id(), payout);
        byPlayer.computeIfAbsent(payout.playerId(), k -> new ArrayList<>()).add(payout);
    }

    private void indexRemove(PendingPayout payout) {
        byId.remove(payout.id());
        List<PendingPayout> list = byPlayer.get(payout.playerId());
        if (list != null) {
            list.remove(payout);
            if (list.isEmpty()) {
                byPlayer.remove(payout.playerId());
            }
        }
    }

    /**
     * Records a new pending payout. It is kept in memory even when the disk
     * write fails, and then goes to the journal and is retried (see the class
     * comment).
     *
     * @return whether the record is on disk, in the main file or the journal.
     *     {@code false} for an id collision, or when neither file could be
     *     written: the record is then still owed this session and retried,
     *     but would not survive a restart yet.
     */
    public synchronized boolean addPendingPayout(PendingPayout payout) {
        PendingPayout existing = byId.get(payout.id());
        if (existing != null) {
            if (!existing.equals(payout)) {
                plugin.getLogger().severe("[NCCasino] Refusing pending payout ID collision for "
                    + payout.id() + ".");
                return false;
            }
            // Retrying the exact same durable operation is a no-op. Without
            // this guard, byPlayer could contain the record twice and pay it
            // twice even though byId only contained one copy.
            return true;
        }

        StakeLedger ledger = StakeLedger.of(plugin);
        if (ledger != null) {
            ledger.beforeExternal(payout.playerId(), payout.currencyMode(), payout.amount());
        }
        indexAdd(payout);
        unsavedRecords.add(payout.id());
        journalCurrent = false;
        if (save()) {
            return true;
        }
        plugin.getLogger().severe("[NCCasino] Could not save pending payout " + describe(payout)
            + " to pending-payouts.yml. " + whereKept());
        return journalCurrent;
    }

    /**
     * Whether this exact record is owed by the store (on disk or held in
     * memory for a retry). A caller whose {@link #addPendingPayout} returned
     * {@code false} must check this before paying the player another way:
     * a held record is delivered later, so a second payment would pay twice.
     * It is {@code false} only when the record was refused (an id collision).
     */
    public synchronized boolean isHeld(PendingPayout payout) {
        return payout != null && payout.equals(byId.get(payout.id()));
    }

    /** Whether a record with this id is owed, whatever it says. */
    synchronized boolean holds(UUID payoutId) {
        return byId.containsKey(payoutId);
    }

    public synchronized List<PendingPayout> getPending(UUID playerId) {
        return List.copyOf(byPlayer.getOrDefault(playerId, List.of()));
    }

    public synchronized boolean hasPending(UUID playerId) {
        List<PendingPayout> list = byPlayer.get(playerId);
        return list != null && !list.isEmpty();
    }

    /**
     * Removes a record whose payout has ALREADY been delivered (the
     * currency has already moved). Idempotent: if the record is already
     * gone, this is a harmless no-op.
     *
     * <p>The in-memory removal is never rolled back: the player has been
     * paid. If the main file cannot be written, the delivered id goes to the
     * journal so the next start does not pay the record again.
     */
    private synchronized void markDelivered(UUID payoutId) {
        PendingPayout removed = byId.get(payoutId);
        if (removed == null) {
            return;
        }

        indexRemove(removed);
        unsavedRecords.remove(payoutId);
        unsavedDeliveries.add(payoutId);
        journalCurrent = false;

        if (!save()) {
            plugin.getLogger().log(Level.SEVERE, "[NCCasino] Delivered pending payout " + payoutId
                + " to " + removed.playerId() + " but could not save its removal to pending-payouts.yml. "
                + (journalCurrent
                    ? "The delivery is recorded in " + journalFile.getName() + ", so it is not paid again after a restart."
                    : "Nor could it be recorded in " + journalFile.getName() + "; it is retried, and logged in full at shutdown if it still fails."));
        }
    }

    /**
     * Attempts to deliver every pending payout currently on record for
     * {@code player}. A record with {@code amount() <= 0} needs no
     * currency movement and is always delivered immediately (there is
     * nothing that can fail). A record with a positive amount is only
     * removed from the store if the actual deposit succeeds; on failure it
     * is left pending for a later retry and logged. A deposit that
     * succeeds is always reported as delivered, even if persisting its
     * removal from disk fails afterward — see {@link #markDelivered}.
     */
    public synchronized DeliveryResult attemptDeliver(Player player) {
        StakeLedger ledger = StakeLedger.of(plugin);
        if (ledger == null || !hasPending(player.getUniqueId())) {
            return deliverPending(player);
        }
        // These payouts end no open stake; the round they came from is already closed.
        DeliveryResult[] result = new DeliveryResult[1];
        ledger.unrelated(() -> result[0] = deliverPending(player));
        if (!result[0].delivered().isEmpty()) {
            ledger.balanceChanged(player);
        }
        return result[0];
    }

    private DeliveryResult deliverPending(Player player) {
        List<PendingPayout> pending = getPending(player.getUniqueId());
        List<PendingPayout> delivered = new ArrayList<>();
        List<PendingPayout> stillPending = new ArrayList<>();
        // Handed over in full, their records still on disk; see the end of this method.
        List<PendingPayout> inHand = new ArrayList<>();
        StakeLedger ledger = StakeLedger.of(plugin);

        for (PendingPayout payout : pending) {
            double owed = payout.amount();
            if (ledger != null && ledger.wasHandedOver(player, payout)) {
                // The server died after the items were saved with the player and before the record was removed.
                markDelivered(payout.id());
                continue;
            }
            if (owed <= 0) {
                markDelivered(payout.id());
                delivered.add(payout);
                continue;
            }

            if (!canDeposit(payout)) {
                stillPending.add(payout);
                plugin.getLogger().warning("[NCCasino] Could not deliver pending payout " + payout.id()
                    + " (" + payout.amount() + " " + payout.currencyMode() + ") to " + player.getUniqueId()
                    + "; left pending for retry.");
                continue;
            }
            boolean recordStays = ledger != null && fitsInHand(player, payout);
            if (!recordStays) {
                markDelivered(payout.id());
            }
            double remaining = depositCurrency(player, payout);
            if (recordStays) {
                if (remaining <= 0) {
                    inHand.add(payout);
                    delivered.add(payout);
                    continue;
                }
                markDelivered(payout.id());
            }
            if (remaining <= 0) {
                delivered.add(payout);
                continue;
            }

            if (remaining < owed) {
                // Part of this payout genuinely reached the player. Shrink the
                // record to only what is still owed so a retry can never pay
                // the delivered portion a second time.
                PendingPayout reduced = reduceTo(payout, remaining);
                stillPending.add(reduced);
                plugin.getLogger().warning("[NCCasino] Partially delivered pending payout " + payout.id()
                    + " to " + player.getUniqueId() + "; " + remaining + " of " + owed
                    + " still owed and retained for retry.");
                continue;
            }

            putBack(payout);
            stillPending.add(payout);
            plugin.getLogger().warning("[NCCasino] Could not deliver pending payout " + payout.id()
                + " (" + payout.amount() + " " + payout.currencyMode() + ") to " + player.getUniqueId()
                + "; left pending for retry.");
        }

        if (ledger != null && !delivered.isEmpty()) {
            // The items and the note that they were handed over reach the disk in one file,
            // then the records go: a crash in between neither loses nor repeats them.
            ledger.handedOver(player, inHand);
            ledger.savePlayer(player);
            inHand.forEach(payout -> markDelivered(payout.id()));
        }
        return new DeliveryResult(delivered, stillPending);
    }

    /** Whether an item payout goes into the inventory whole, so nothing of it has to be banked or dropped. */
    private boolean fitsInHand(Player player, PendingPayout payout) {
        if (payout.currencyMode() == CurrencyMode.VAULT) {
            return false;
        }
        Material material = Material.matchMaterial(payout.currencyMaterial());
        return material != null && payout.amount() <= OverflowBankService.freeCapacityUnits(
            player.getInventory(), material, material.getMaxStackSize());
    }

    /** Whether a payment can even be tried, so a hopeless one costs no disk write on every join. */
    private boolean canDeposit(PendingPayout payout) {
        if (payout.currencyMode() == CurrencyMode.VAULT) {
            return plugin.getVaultHook() != null && plugin.getVaultHook().isEconomyAvailable();
        }
        return payout.currencyMaterial() != null && Material.matchMaterial(payout.currencyMaterial()) != null
            && plugin.getOverflowBankService() != null;
    }

    /** Puts a record back, under the same id, whose payment did not go through. */
    private void putBack(PendingPayout payout) {
        indexAdd(payout);
        unsavedDeliveries.remove(payout.id());
        unsavedRecords.add(payout.id());
        journalCurrent = false;
        if (!save()) {
            plugin.getLogger().severe("[NCCasino] Could not save what is still owed of pending payout "
                + describe(payout) + " to pending-payouts.yml. " + whereKept());
        }
    }

    /** Lowers a waiting payout to what is still certain to be owed; 0 removes it. */
    void withhold(PendingPayout payout, double remainingAmount) {
        if (remainingAmount > 0) {
            indexRemove(payout);
            reduceTo(payout, remainingAmount);
        } else {
            markDelivered(payout.id());
        }
    }

    /** Puts back only what a partly delivered payout still owes. */
    private PendingPayout reduceTo(PendingPayout original, double remainingAmount) {
        PendingPayout reduced = new PendingPayout(
            original.id(), original.playerId(), original.gameType(), original.dealerInternalName(),
            original.currencyMode(), original.currencyMaterial(), original.currencyName(),
            remainingAmount, original.createdAtEpochMillis(), original.context());
        putBack(reduced);
        return reduced;
    }

    /**
     * @return how much of {@code payout} is still owed; {@code 0} means fully
     *     delivered. A value equal to the original amount means nothing moved
     *     and the whole record can be safely retried.
     */
    private double depositCurrency(Player player, PendingPayout payout) {
        try {
            if (payout.currencyMode() == CurrencyMode.VAULT) {
                return depositVault(player, payout) ? 0d : payout.amount();
            }
            return depositItems(player, payout);
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE,
                "[NCCasino] Exception delivering pending payout " + payout.id(), e);
            return payout.amount();
        }
    }

    private boolean depositVault(Player player, PendingPayout payout) {
        if (plugin.getVaultHook() == null || !plugin.getVaultHook().isEconomyAvailable()) {
            return false;
        }

        Economy economy = plugin.getVaultHook().getEconomy();
        double amount = MoneyHelper.toVaultDouble(MoneyHelper.bd(payout.amount()));
        if (amount <= 0) {
            return true;
        }

        EconomyResponse resp = economy.depositPlayer(player, amount);
        return resp != null && resp.transactionSuccess();
    }

    /**
     * Hands a pending item payout over through {@link OverflowBankService},
     * so the part that does not fit is banked rather than scattered on the
     * ground. This is the hand-off point between the two systems: the record
     * stops being an unresolved outcome and whatever could not physically
     * fit becomes a bank balance the player already owns.
     *
     * @return how much is still owed afterwards. The service reserves the
     *     overflow durably before moving anything physical, so this is either
     *     the full amount (nothing happened, safe to retry whole) or only the
     *     portion that genuinely reached neither the player nor the bank.
     */
    private double depositItems(Player player, PendingPayout payout) {
        Material material = payout.currencyMaterial() != null
            ? Material.matchMaterial(payout.currencyMaterial())
            : null;
        if (material == null) {
            return payout.amount();
        }

        long wholeAmount = MoneyHelper.probabilisticItemUnits(
            payout.amount(),
            ThreadLocalRandom.current().nextDouble()
        );
        if (wholeAmount <= 0) {
            return 0d;
        }

        OverflowBankService bank = plugin.getOverflowBankService();
        if (bank == null) {
            // No safe destination for a remainder yet; leave the record
            // pending rather than risk dropping winnings on the floor.
            return payout.amount();
        }

        ItemDeliveryOutcome outcome = bank.deliver(
            player,
            new BankedCurrency(payout.currencyMode(), material.name(), payout.currencyName()),
            wholeAmount);
        if (outcome.unsettled() >= wholeAmount) {
            // Nothing moved. Report the original amount, not the rounded
            // one, so a fractional record is retried whole instead of being
            // shrunk to its rounded-down value.
            return payout.amount();
        }
        return outcome.unsettled();
    }
}
