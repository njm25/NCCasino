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

    /**
     * A scheduler that reproduces CraftScheduler's main-thread rules as read
     * from the Paper 1.21.11 (build 132) and Spigot 1.21.11 server bytecode:
     * {@code nextRun = currentTick + max(delay, 0)}; each heartbeat first
     * increments currentTick, then runs every task with nextRun <= currentTick
     * in (nextRun, creation order) order, re-parsing newly scheduled tasks
     * after every task (so a delay-0 task scheduled by a running task runs in
     * the same heartbeat); a repeating task (period 0 is treated as 1) is
     * re-queued after the heartbeat with nextRun = currentTick + period and
     * keeps its creation order. Code run between heartbeats (a click) sees
     * the current tick, so its delay-0 and delay-1 tasks both run next tick.
     */
    public static final class PaperScheduler {
        private int currentTick;
        private int nextId = 1;
        private long created;
        private final PriorityQueue<PTask> pending = new PriorityQueue<>(
            Comparator.<PTask>comparingLong(t -> t.nextRun).thenComparingLong(t -> t.createdAt));
        private final Set<Integer> cancelled = new HashSet<>();
        private final BukkitScheduler bukkit = mock(BukkitScheduler.class, Mockito.withSettings().stubOnly());

        private static final class PTask {
            final int id;
            final long createdAt;
            final long period;
            final Runnable body;
            long nextRun;

            PTask(int id, long createdAt, long period, Runnable body, long nextRun) {
                this.id = id;
                this.createdAt = createdAt;
                this.period = period;
                this.body = body;
                this.nextRun = nextRun;
            }
        }

        public PaperScheduler() {
            doAnswer(call -> task(schedule(call.getArgument(1), 0L, -1L)))
                .when(bukkit).runTask(any(), any(Runnable.class));
            doAnswer(call -> task(schedule(call.getArgument(1), call.getArgument(2), -1L)))
                .when(bukkit).runTaskLater(any(), any(Runnable.class), anyLong());
            doAnswer(call -> task(schedule(call.getArgument(1), call.getArgument(2), repeat(call.getArgument(3)))))
                .when(bukkit).runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong());
            doAnswer(call -> schedule(call.getArgument(1), call.getArgument(2), repeat(call.getArgument(3))))
                .when(bukkit).scheduleSyncRepeatingTask(any(), any(Runnable.class), anyLong(), anyLong());
            doAnswer(call -> schedule(call.getArgument(1), call.getArgument(2), -1L))
                .when(bukkit).scheduleSyncDelayedTask(any(), any(Runnable.class), anyLong());
            doAnswer(call -> schedule(call.getArgument(1), 0L, -1L))
                .when(bukkit).scheduleSyncDelayedTask(any(), any(Runnable.class));
            doAnswer(call -> {
                cancelled.add((Integer) call.getArgument(0));
                return null;
            }).when(bukkit).cancelTask(anyInt());
        }

        private static long repeat(long period) {
            return period == 0L ? 1L : (period < -1L ? -1L : period);
        }

        public BukkitScheduler asBukkit() {
            return bukkit;
        }

        public int currentTick() {
            return currentTick;
        }

        private int schedule(Runnable body, long delay, long period) {
            int id = nextId++;
            pending.add(new PTask(id, created++, period, body, currentTick + Math.max(0L, delay)));
            return id;
        }

        private BukkitTask task(int id) {
            return new BukkitTask() {
                @Override
                public int getTaskId() {
                    return id;
                }

                @Override
                public org.bukkit.plugin.Plugin getOwner() {
                    return null;
                }

                @Override
                public boolean isSync() {
                    return true;
                }

                @Override
                public boolean isCancelled() {
                    return cancelled.contains(id);
                }

                @Override
                public void cancel() {
                    cancelled.add(id);
                }
            };
        }

        /** Repeating tasks still scheduled and not cancelled. */
        public int liveRepeating() {
            int live = 0;
            for (PTask t : pending) {
                if (t.period > 0 && !cancelled.contains(t.id)) {
                    live++;
                }
            }
            return live;
        }

        /** One server tick of the scheduler. */
        public void heartbeat() {
            currentTick++;
            List<PTask> temp = new ArrayList<>();
            while (!pending.isEmpty() && pending.peek().nextRun <= currentTick) {
                PTask next = pending.poll();
                if (cancelled.contains(next.id)) {
                    continue;
                }
                next.body.run();
                if (next.period > 0 && !cancelled.contains(next.id)) {
                    next.nextRun = currentTick + next.period;
                    temp.add(next);
                }
            }
            pending.addAll(temp);
        }

        public void advance(int ticks) {
            for (int i = 0; i < ticks; i++) {
                heartbeat();
            }
        }
    }

    /** An inventory that stores what is set; an AIR stack empties the slot, as on a server. */
    public static Inventory inventory(int size) {
        ItemStack[] contents = new ItemStack[size];
        Inventory inventory = mock(Inventory.class, Mockito.withSettings().stubOnly());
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
        when(registry.get(any())).thenAnswer(call -> lookUp(known, call.getArgument(0), type));
        when(registry.getOrThrow(any())).thenAnswer(call -> lookUp(known, call.getArgument(0), type));
        return registry;
    }

    /** Not computeIfAbsent: creating the mock can re-enter the registry (ConcurrentModificationException). */
    private static Object lookUp(Map<Object, Object> known, Object key, Class<?> type) {
        Object value = known.get(key);
        if (value == null) {
            value = mock(type);
            known.put(key, value);
        }
        return value;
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
