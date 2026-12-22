package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.games.Roulette.RouletteInventory;
import org.nc.nccasino.helpers.Preferences;
import org.nc.nccasino.localization.LocalizationService;
import org.nc.nccasino.proof.ProofKit.PaperScheduler;

/**
 * Item 2 (B3): the Roulette result is not a fair draw.
 *
 * <p>Runs the real {@link RouletteInventory} (wheel, ball and quadrant code
 * untouched) on {@link PaperScheduler}, a scheduler that follows Paper's
 * CraftScheduler ordering. The only randomness in a spin is the
 * {@code new Random()} in {@code startBallMovement}; it is replaced by a
 * stand-in that returns each of its possible draws in turn, so every
 * equally likely spin is played out once and the winning number counted.
 * Default 30 s betting timer, one player watching, no bets.
 */
@Tag("slow") // plays out every equally likely spin; run it with gradlew slowTest
class RouletteOutcomeProofTest {

    private MockedStatic<Bukkit> bukkit;
    /** The one watching player and the table their open window shows (stubbed once: per-spin stubs slow the static mock). */
    private Player player;
    private RouletteInventory currentTable;
    private MockedStatic<JavaPlugin> javaPlugin;
    private PaperScheduler scheduler;
    private Nccasino plugin;
    private final List<Integer> boundsSeen = new ArrayList<>();
    /** Draws handed out by the stand-in Random, per call with that bound, in order. */
    private final java.util.Map<Integer, java.util.ArrayDeque<Integer>> draws = new java.util.HashMap<>();

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class, Mockito.withSettings().stubOnly());
        javaPlugin = mockStatic(JavaPlugin.class, Mockito.withSettings().stubOnly());
        scheduler = new PaperScheduler();
        bukkit.when(Bukkit::getScheduler).thenAnswer(call -> scheduler.asBukkit());
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(PluginManager.class));
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("RouletteProof"));
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> ProofKit.inventory(call.getArgument(1)));
        ItemFactory factory = fastItemFactory();
        bukkit.when(Bukkit::getItemFactory).thenReturn(factory);
        bukkit.when(() -> Bukkit.getRegistry(any())).thenAnswer(call -> ProofKit.registry(call.getArgument(0)));

        plugin = mock(Nccasino.class, Mockito.withSettings().stubOnly());
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("RouletteProof"));
        when(plugin.getCurrencyMode(anyString())).thenReturn(CurrencyMode.STANDARD);
        when(plugin.getCurrencyName(anyString())).thenReturn("Emerald");
        when(plugin.getCurrency(anyString())).thenReturn(Material.EMERALD);
        when(plugin.getTimer(anyString())).thenReturn(30);
        LocalizationService localization = mock(LocalizationService.class, Mockito.withSettings().stubOnly().defaultAnswer(
            call -> call.getMethod().getReturnType() == String.class ? "text" : Mockito.RETURNS_DEFAULTS.answer(call)));
        when(plugin.getLocalization()).thenReturn(localization);
        Preferences preferences = mock(Preferences.class, Mockito.withSettings().stubOnly());
        when(preferences.getSoundSetting()).thenReturn(Preferences.SoundSetting.OFF);
        when(preferences.getMessageSetting()).thenReturn(Preferences.MessageSetting.NONE);
        when(plugin.getPreferences(any(UUID.class))).thenReturn(preferences);
        javaPlugin.when(() -> JavaPlugin.getProvidingPlugin(any())).thenAnswer(call -> plugin);

        player = mock(Player.class, Mockito.withSettings().stubOnly());
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.isOnline()).thenReturn(true);
        when(player.getInventory()).thenReturn(mock(org.bukkit.inventory.PlayerInventory.class));
        Inventory top = mock(Inventory.class, Mockito.withSettings().stubOnly());
        when(top.getHolder()).thenAnswer(call -> currentTable);
        InventoryView view = mock(InventoryView.class, Mockito.withSettings().stubOnly());
        when(view.getTopInventory()).thenReturn(top);
        when(player.getOpenInventory()).thenReturn(view);
        Server server = mock(Server.class, Mockito.withSettings().stubOnly());
        Collection<Player> online = List.of(player);
        Mockito.doReturn(online).when(server).getOnlinePlayers();
        bukkit.when(Bukkit::getServer).thenReturn(server);
        bukkit.when(() -> Bukkit.getPlayer(id)).thenReturn(player);
    }

    @AfterEach
    void tearDown() {
        javaPlugin.close();
        bukkit.close();
    }

    /** Every metadata request gets the same reusable stand-in (the wheel builds thousands of items). */
    private static ItemFactory fastItemFactory() {
        ItemFactory factory = mock(ItemFactory.class, Mockito.withSettings().stubOnly());
        ItemMeta meta = mock(ItemMeta.class, Mockito.withSettings().stubOnly());
        when(meta.clone()).thenReturn(meta);
        SkullMeta skull = mock(SkullMeta.class, Mockito.withSettings().stubOnly());
        when(skull.clone()).thenReturn(skull);
        when(factory.getItemMeta(any(Material.class))).thenAnswer(call -> {
            Material type = call.getArgument(0);
            return type.name().endsWith("_HEAD") || type.name().endsWith("_SKULL") ? skull : meta;
        });
        when(factory.isApplicable(any(), any(Material.class))).thenReturn(true);
        when(factory.asMetaFor(any(ItemMeta.class), any(Material.class))).thenAnswer(call -> call.getArgument(0));
        return factory;
    }

    /** One table with one watcher; returns the winning number of each of {@code rounds} spins. */
    private int[] playRounds(int rounds) {
        scheduler = new PaperScheduler(); // a fresh scheduler per table: nothing left over from earlier tables
        RouletteInventory table = new RouletteInventory(UUID.randomUUID(), plugin, "roulette");
        if (startOffset != 0) {
            setField(table, "wheelOffset", startOffset);
        }
        currentTable = table;
        InventoryOpenEvent open = mock(InventoryOpenEvent.class);
        when(open.getInventory()).thenReturn(table.getInventory());
        when(open.getPlayer()).thenReturn(player);
        table.handleInventoryOpen(open);

        int[] results = new int[rounds];
        for (int r = 0; r < rounds; r++) {
            int guard = 0;
            while (!this.<Boolean>field(table, "finalpicked")) {
                scheduler.heartbeat();
                if (++guard > 20_000) {
                    throw new AssertionError("no result within 20,000 ticks in round " + (r + 1));
                }
            }
            results[r] = field(table, "winningNumber");
            // wheelOffset is only written as bets close and at the round reset, so this is the spin's start
            lastSpinStart = field(table, "wheelOffset");
            // let the round finish and the next betting phase start
            while (this.<Boolean>field(table, "finalpicked")) {
                scheduler.heartbeat();
                if (++guard > 40_000) {
                    throw new AssertionError("round " + (r + 1) + " never reset");
                }
            }
        }
        table.delete();
        return results;
    }

    private int startOffset;
    /** The wheel position the last spin started from (the scripted offset plus the fix's random turn). */
    private int lastSpinStart;

    private void setField(Object target, String name, Object value) {
        try {
            Field f = RouletteInventory.class.getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private int[] enumerateFirstSpin() {
        int[] counts = new int[37];
        try (MockedConstruction<Random> ignored = scriptedRandom()) {
            for (int a = 0; a < 55; a++) {
                for (int b = 0; b < 19; b++) {
                    draws.clear();
                    draws.computeIfAbsent(55, k -> new java.util.ArrayDeque<>()).add(a);
                    draws.computeIfAbsent(19, k -> new java.util.ArrayDeque<>()).add(b);
                    counts[playRounds(1)[0]]++;
                    progress(a * 19 + b + 1);
                }
            }
        }
        return counts;
    }

    /**
     * Checks the premise of the prerelease-audit Roulette fix (a uniformly
     * random wheel offset added as bets close): starting the wheel k pockets
     * further on must move every single spin's result by exactly k pockets
     * along the wheel, in one direction. If so, a uniform random start makes
     * all 37 pockets exactly equally likely. 118 draws (every 9th of the
     * 1,045 and the corners), each played from three starts.
     *
     * <p>The fix turns the wheel by a secure random amount the test cannot
     * script, so the start each spin really used is read back from the table
     * and the result is compared against that. The check is exact (no
     * statistics): with the start taken out, a draw must give the same pocket
     * every time.
     */
    @Test
    @SuppressWarnings("unchecked")
    void wheelOffsetOnlyRotatesTheResult() throws Exception {
        List<int[]> sample = new ArrayList<>();
        for (int n = 0; n < 1045; n += 9) {
            sample.add(new int[] {n / 19, n % 19});
        }
        sample.add(new int[] {54, 18});
        Field layoutField = RouletteInventory.class.getDeclaredField("wheelLayout");
        layoutField.setAccessible(true);
        List<Integer> layout = (List<Integer>) layoutField.get(new RouletteInventory(UUID.randomUUID(), plugin, "roulette"));
        int[][] results = new int[3][sample.size()];
        int[][] starts = new int[3][sample.size()];
        int[] offsets = {0, 1, 5};
        java.util.Set<Integer> startsSeen = new java.util.TreeSet<>();
        try (MockedConstruction<Random> ignored = scriptedRandom()) {
            for (int o = 0; o < 3; o++) {
                startOffset = offsets[o];
                for (int n = 0; n < sample.size(); n++) {
                    draws.clear();
                    draws.computeIfAbsent(55, k -> new java.util.ArrayDeque<>()).add(sample.get(n)[0]);
                    draws.computeIfAbsent(19, k -> new java.util.ArrayDeque<>()).add(sample.get(n)[1]);
                    results[o][n] = layout.indexOf(playRounds(1)[0]);
                    starts[o][n] = lastSpinStart;
                    startsSeen.add(lastSpinStart);
                }
            }
        }
        startOffset = 0;
        // Turning the start by k must turn the result by k (direction +1) or by -k (direction -1), for every draw alike.
        StringBuilder out = new StringBuilder();
        boolean pure = false;
        for (int direction : new int[] {1, -1}) {
            int broken = 0;
            for (int n = 0; n < sample.size(); n++) {
                int base = Math.floorMod(results[0][n] - direction * starts[0][n], 37);
                for (int o = 1; o < 3; o++) {
                    if (Math.floorMod(results[o][n] - direction * starts[o][n], 37) != base) {
                        broken++;
                    }
                }
            }
            out.append("direction ").append(direction).append(": ").append(broken).append(" of ")
                .append(2 * sample.size()).append(" repeat spins did not land on the start-shifted pocket")
                .append(System.lineSeparator());
            pure |= broken == 0;
        }
        out.append(startsSeen.size()).append(" different wheel starts were used: ").append(startsSeen);
        System.out.println(out);
        assertTrue(startsSeen.size() >= 3, "precondition: the spins started from different wheel positions: " + out);
        assertTrue(pure, "a wheel offset does not just rotate the result: " + out);
    }

    private MockedConstruction<Random> scriptedRandom() {
        return mockConstruction(Random.class, (mock, context) -> {
            when(mock.nextInt(anyInt())).thenAnswer(call -> {
                int bound = call.getArgument(0);
                boundsSeen.add(bound);
                java.util.ArrayDeque<Integer> queue = draws.get(bound);
                return queue == null || queue.isEmpty() ? 0 : queue.poll();
            });
        });
    }

    /**
     * The first spin of a freshly created table, all 55 x 19 = 1,045 draws.
     * A fair wheel would give each pocket 1045/37 = 28.2; the review claims
     * pocket 2 wins 75 times and pockets 7 and 12 never.
     */
    @Test
    void firstSpinOfANewTableIsSkewedAndKnowable() {
        int[] counts = enumerateFirstSpin();
        report("first spin of a new table", counts);
        assertEquals(1045, java.util.Arrays.stream(counts).sum(), "precondition: every draw produced a result");
        int max = java.util.Arrays.stream(counts).max().getAsInt();
        long never = java.util.Arrays.stream(counts).filter(c -> c == 0).count();
        double expected = 1045.0 / 37;
        double chi2 = java.util.Arrays.stream(counts).mapToDouble(c -> (c - expected) * (c - expected) / expected).sum();
        System.out.printf("chi-square vs a fair wheel: %.1f (36 degrees of freedom; 67.98 is the 0.1%% critical value)%n", chi2);
        // A fair draw fails this check 1 time in 1,000.
        assertTrue(chi2 < 67.98,
            "BUG B3: over all 1,045 equally likely spins the best pocket wins " + max + " times ("
                + String.format("%.2f%%", 100.0 * max / 1045) + ", fair 2.70%), " + never
                + " pockets can never win; a straight-up bet on the best pocket returns "
                + String.format("%.1f%%", 100.0 * 36 * max / 1045) + "; chi-square " + String.format("%.1f", chi2));
    }

    /**
     * A later round: round 1 is played with a fixed draw, then round 2 is
     * enumerated. Shows the skew is not a first-spin artefact. Judged like
     * the first spin, by chi-square against a fair wheel: with the fix every
     * spin starts from a random pocket, so the counts are random data and a
     * fixed bound on the best pocket would fail a fair wheel too often.
     */
    @Test
    void secondRoundIsSkewedToo() {
        int[][] firstDraws = {{27, 9}};
        StringBuilder summary = new StringBuilder();
        double worstChi2 = 0;
        for (int[] first : firstDraws) {
            int[] counts = new int[37];
            try (MockedConstruction<Random> ignored = scriptedRandom()) {
                for (int a = 0; a < 55; a++) {
                    for (int b = 0; b < 19; b++) {
                        draws.clear();
                        draws.computeIfAbsent(55, k -> new java.util.ArrayDeque<>()).addAll(List.of(first[0], a));
                        draws.computeIfAbsent(19, k -> new java.util.ArrayDeque<>()).addAll(List.of(first[1], b));
                        counts[playRounds(2)[1]]++;
                    }
                }
            }
            report("round 2 after round-1 draw " + first[0] + "," + first[1], counts);
            assertEquals(1045, java.util.Arrays.stream(counts).sum(), "precondition: every draw produced a result");
            int max = java.util.Arrays.stream(counts).max().getAsInt();
            long never = java.util.Arrays.stream(counts).filter(c -> c == 0).count();
            double expected = 1045.0 / 37;
            double chi2 = java.util.Arrays.stream(counts).mapToDouble(c -> (c - expected) * (c - expected) / expected).sum();
            System.out.printf("round 2 chi-square vs a fair wheel: %.1f (36 degrees of freedom; 67.98 is the 0.1%% critical value)%n", chi2);
            worstChi2 = Math.max(worstChi2, chi2);
            summary.append(" ").append(max).append(" times (").append(never).append(" pockets never win, chi-square ")
                .append(String.format("%.1f", chi2)).append(")");
        }
        // A fair draw fails this check 1 time in 1,000.
        assertTrue(worstChi2 < 67.98, "BUG B3: in round 2 the best pocket wins" + summary + " of 1,045 spins (fair 28.2)");
    }

    private long started = System.nanoTime();

    private void progress(int done) {
        if (done % 50 == 0) {
            try {
                java.nio.file.Files.writeString(java.nio.file.Path.of("build", "roulette-progress.txt"),
                    String.format("%d spins in %.1f s%n", done, (System.nanoTime() - started) / 1e9),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException ignored) {
                // progress only
            }
        }
    }

    private static void report(String label, int[] counts) {
        StringBuilder line = new StringBuilder(label + ": counts for pockets 0..36:");
        for (int c : counts) {
            line.append(' ').append(c);
        }
        int best = 0;
        for (int i = 1; i < 37; i++) {
            if (counts[i] > counts[best]) {
                best = i;
            }
        }
        List<Integer> never = new ArrayList<>();
        int positive = 0;
        for (int i = 0; i < 37; i++) {
            if (counts[i] == 0) {
                never.add(i);
            }
            if (36.0 * counts[i] / 1045 > 1.0) {
                positive++;
            }
        }
        line.append("\n  best pocket ").append(best).append(" wins ").append(counts[best]).append("/1045 = ")
            .append(String.format("%.2f%%", 100.0 * counts[best] / 1045)).append(", straight-up return ")
            .append(String.format("%.1f%%", 100.0 * 36 * counts[best] / 1045)).append("; never win: ").append(never)
            .append("; pockets with a player edge: ").append(positive);
        System.out.println(line);
    }

    @SuppressWarnings("unchecked")
    private <T> T field(Object target, String name) {
        try {
            Field f = RouletteInventory.class.getDeclaredField(name);
            f.setAccessible(true);
            return (T) f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
