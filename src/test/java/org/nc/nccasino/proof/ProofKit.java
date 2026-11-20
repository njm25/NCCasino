package org.nc.nccasino.proof;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.mockito.Mockito;

/**
 * Copied from the prerelease-audit worktree's WindowTestKit. The few Bukkit stand-ins a real game window needs to run in a unit test: a
 * scheduler driven tick by tick, an inventory that remembers its items, an
 * item factory, and a player inventory that counts what it is given.
 */
public final class ProofKit {

    private ProofKit() {
    }

    /** Runs scheduled tasks only when the test advances the clock, in tick then scheduling order. */
    public static final class TickScheduler {
        private long now;
        private int nextId = 1;
        private long sequence;
        private final PriorityQueue<Task> pending = new PriorityQueue<>(
            Comparator.<Task>comparingLong(task -> task.due).thenComparingLong(task -> task.order));
        private final Set<Integer> cancelled = new HashSet<>();
        private final BukkitScheduler bukkit = mock(BukkitScheduler.class);

        private record Task(int id, long due, long period, Runnable body, long order) {
        }

        public TickScheduler() {
            doAnswer(call -> task(schedule(call.getArgument(1), 0L, 0L)))
                .when(bukkit).runTask(any(), any(Runnable.class));
            doAnswer(call -> task(schedule(call.getArgument(1), call.getArgument(2), 0L)))
                .when(bukkit).runTaskLater(any(), any(Runnable.class), anyLong());
            doAnswer(call -> task(schedule(call.getArgument(1), call.getArgument(2), call.getArgument(3))))
                .when(bukkit).runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong());
            doAnswer(call -> schedule(call.getArgument(1), call.getArgument(2), call.getArgument(3)))
                .when(bukkit).scheduleSyncRepeatingTask(any(), any(Runnable.class), anyLong(), anyLong());
            doAnswer(call -> schedule(call.getArgument(1), call.getArgument(2), 0L))
                .when(bukkit).scheduleSyncDelayedTask(any(), any(Runnable.class), anyLong());
            doAnswer(call -> {
                cancelled.add((Integer) call.getArgument(0));
                return null;
            }).when(bukkit).cancelTask(anyInt());
        }

        public BukkitScheduler asBukkit() {
            return bukkit;
        }

        public long now() {
            return now;
        }

        private int schedule(Runnable body, long delay, long period) {
            int id = nextId++;
            pending.add(new Task(id, now + Math.max(0L, delay), period, body, sequence++));
            return id;
        }

        private BukkitTask task(int id) {
            BukkitTask task = mock(BukkitTask.class);
            when(task.getTaskId()).thenReturn(id);
            doAnswer(call -> {
                cancelled.add(id);
                return null;
            }).when(task).cancel();
            return task;
        }

        /** Runs everything due within the next {@code ticks} ticks and moves the clock that far. */
        public void advance(long ticks) {
            long target = now + ticks;
            while (!pending.isEmpty() && pending.peek().due() <= target) {
                Task next = pending.poll();
                now = next.due();
                if (cancelled.contains(next.id())) {
                    continue;
                }
                next.body().run();
                if (next.period() > 0 && !cancelled.contains(next.id())) {
                    pending.add(new Task(next.id(), now + next.period(), next.period(), next.body(), sequence++));
                }
            }
            now = target;
        }
    }

    /** An inventory that stores what is set; an AIR stack empties the slot, as on a server. */
    public static Inventory inventory(int size) {
        ItemStack[] contents = new ItemStack[size];
        Inventory inventory = mock(Inventory.class);
        when(inventory.getSize()).thenReturn(size);
        when(inventory.getItem(anyInt())).thenAnswer(call -> {
            int slot = call.getArgument(0);
            return slot >= 0 && slot < size ? contents[slot] : null;
        });
        doAnswer(call -> {
            int slot = call.getArgument(0);
            ItemStack item = call.getArgument(1);
            if (slot >= 0 && slot < size) {
                contents[slot] = item == null || item.getType() == Material.AIR ? null : item;
            }
            return null;
        }).when(inventory).setItem(anyInt(), any());
        doAnswer(call -> {
            java.util.Arrays.fill(contents, null);
            return null;
        }).when(inventory).clear();
        when(inventory.getContents()).thenAnswer(call -> contents.clone());
        return inventory;
    }

    /** An item factory whose metas survive {@code ItemStack#setItemMeta}/{@code getItemMeta}. */
    public static ItemFactory itemFactory() {
        ItemFactory factory = mock(ItemFactory.class);
        when(factory.getItemMeta(any(Material.class))).thenAnswer(call -> {
            Material type = call.getArgument(0);
            return meta(type.name().endsWith("_HEAD") || type.name().endsWith("_SKULL")
                ? SkullMeta.class : ItemMeta.class);
        });
        when(factory.isApplicable(any(), any(Material.class))).thenReturn(true);
        when(factory.asMetaFor(any(ItemMeta.class), any(Material.class))).thenAnswer(call -> call.getArgument(0));
        return factory;
    }

    private static ItemMeta meta(Class<? extends ItemMeta> type) {
        ItemMeta meta = mock(type);
        when(meta.clone()).thenReturn(meta);
        return meta;
    }

    /** A registry answering every key with a mock of its type (Attribute and the like load through one). */
    public static Registry<?> registry(Class<?> type) {
        Registry<?> registry = mock(Registry.class);
        Map<Object, Object> known = new HashMap<>();
        when(registry.get(any())).thenAnswer(call -> known.computeIfAbsent(call.getArgument(0), key -> mock(type)));
        when(registry.getOrThrow(any())).thenAnswer(call -> known.computeIfAbsent(call.getArgument(0), key -> mock(type)));
        return registry;
    }

    /** What a {@link #playerInventory} was given and had taken, in items. */
    public static final class ItemLedger {
        public final List<Integer> added = new ArrayList<>();
        public final List<Integer> removed = new ArrayList<>();

        public int totalAdded() {
            return added.stream().mapToInt(Integer::intValue).sum();
        }

        public int totalRemoved() {
            return removed.stream().mapToInt(Integer::intValue).sum();
        }
    }

    /** A player inventory that always has the items asked for and room for everything, recording both in {@code ledger}. */
    public static PlayerInventory playerInventory(ItemLedger ledger) {
        return mock(PlayerInventory.class, call -> {
            String method = call.getMethod().getName();
            if (method.equals("addItem") || method.equals("removeItem")) {
                List<Integer> target = method.equals("addItem") ? ledger.added : ledger.removed;
                for (Object argument : call.getArguments()) {
                    if (argument instanceof ItemStack stack) {
                        target.add(stack.getAmount());
                    } else if (argument instanceof ItemStack[] stacks) {
                        for (ItemStack stack : stacks) {
                            target.add(stack.getAmount());
                        }
                    }
                }
                return new HashMap<Integer, ItemStack>();
            }
            if (method.equals("containsAtLeast")) {
                return true;
            }
            return Mockito.RETURNS_DEFAULTS.answer(call);
        });
    }
}
