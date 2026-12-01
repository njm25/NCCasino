package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.components.AdminMenu;
import org.nc.nccasino.components.BlackjackMenu;
import org.nc.nccasino.entities.Menu;
import org.nc.nccasino.listeners.DealerInitializeListener;

/**
 * Item 4's triggers, each driving the real trigger code into the real
 * teardown of a Blackjack table whose player A has already bust (B still to
 * act). The plugin is the harness's mock, with the real
 * Nccasino.reloadDealer / settleDealerTables / deleteAssociatedInventories
 * switched on, so the path from trigger to BlackjackInventory.delete() is
 * production code throughout.
 */
class BlackjackTeardownTriggersProofTest {

    /** A vanilla dealer mob whose persistent data names this table. */
    static LivingEntity dealerMob(BlackjackTable t) {
        Villager mob = mock(Villager.class);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        Map<String, Object> values = new HashMap<>();
        values.put("dealer_villager", (byte) 1);
        values.put("dealer_unique_id", t.dealerId.toString());
        values.put("internal_name", t.internalName);
        values.put("dealer_game_type", "Blackjack");
        when(data.has(any(NamespacedKey.class), any(PersistentDataType.class)))
            .thenAnswer(call -> values.containsKey(((NamespacedKey) call.getArgument(0)).getKey()));
        when(data.get(any(NamespacedKey.class), any(PersistentDataType.class)))
            .thenAnswer(call -> values.get(((NamespacedKey) call.getArgument(0)).getKey()));
        when(mob.getPersistentDataContainer()).thenReturn(data);
        when(mob.getUniqueId()).thenReturn(UUID.randomUUID());
        when(mob.isValid()).thenReturn(true);
        when(mob.getPassengers()).thenReturn(new ArrayList<>());
        return mob;
    }

    static void realTeardownChain(Nccasino plugin) {
        when(plugin.getName()).thenReturn("NCCasino"); // Dealer's NamespacedKeys are built from it
        doCallRealMethod().when(plugin).reloadDealer(any(LivingEntity.class));
        doCallRealMethod().when(plugin).reloadDealer(any(LivingEntity.class), Mockito.nullable(org.nc.nccasino.currency.DealerCurrencySnapshot.class));
        doCallRealMethod().when(plugin).settleDealerTables(any(LivingEntity.class), Mockito.nullable(org.nc.nccasino.currency.DealerCurrencySnapshot.class));
        doCallRealMethod().when(plugin).deleteAssociatedInventories(any(LivingEntity.class));
        doCallRealMethod().when(plugin).deleteAssociatedInventories(any(UUID.class), anyString());
    }

    /**
     * Review 5: an admin typing a value into a Blackjack settings prompt --
     * here "abc", which the prompt rejects -- tears the live table down.
     */
    @Test
    void review5_aRejectedSettingsPromptValueTearsDownTheLiveTable() {
        try (BlackjackTable t = new BlackjackTable()) {
            BlackjackTeardownProofTest.bustAThenBToAct(t, 40);
            realTeardownChain(t.plugin);
            LivingEntity mob = dealerMob(t);
            Player admin = mock(Player.class);
            UUID adminId = UUID.randomUUID();
            when(admin.getUniqueId()).thenReturn(adminId);

            BlackjackMenu menu = mock(BlackjackMenu.class, Mockito.CALLS_REAL_METHODS);
            BjBaccaratProofEnv.setIn(Menu.class, menu, "ownerId", adminId);
            BjBaccaratProofEnv.setIn(Menu.class, menu, "plugin", t.plugin);
            BjBaccaratProofEnv.setIn(BlackjackMenu.class, menu, "plugin", t.plugin);
            BjBaccaratProofEnv.setIn(BlackjackMenu.class, menu, "dealer", mob);
            BjBaccaratProofEnv.setIn(BlackjackMenu.class, menu, "dealerId", t.dealerId);
            BlackjackMenu.BAInventories.put(adminId, menu);
            AdminMenu.decksEditMode.put(adminId, mob); // the admin clicked "number of decks" and was prompted
            try {
                AsyncPlayerChatEvent chat = mock(AsyncPlayerChatEvent.class);
                when(chat.getPlayer()).thenReturn(admin);
                when(chat.getMessage()).thenReturn("abc");
                assertTrue(t.gameActive(), "precondition: round live before the chat");
                assertTrue(t.deposits().isEmpty(), "precondition: nothing paid yet");

                menu.onPlayerChat(chat);
                RuntimeException late = null;
                try {
                    t.advance(1); // the prompt's main-thread callback
                } catch (RuntimeException e) {
                    late = e; // anything after delete() (menu's own cleanup on a constructor-less instance)
                }

                double paid = t.depositedTotal();
                System.out.println("review5: rejected input 'abc' -> deposits " + t.deposits()
                    + ", table still registered: " + (org.nc.nccasino.entities.DealerInventory.getInventory(t.dealerId) != null)
                    + (late == null ? "" : ", later exception: " + late));
                assertEquals(0.0, paid, 0.001,
                    "BUG review-5 trigger: a rejected number-of-decks value ('abc') tore the live table down and paid "
                        + paid + " (deposits " + t.deposits() + ", including A's busted 100)");
            } finally {
                BlackjackMenu.BAInventories.remove(adminId);
                AdminMenu.decksEditMode.remove(adminId);
                AdminMenu.localMob.remove(adminId);
            }
        }
    }

    /**
     * B4 player route: a vanilla dealer's chunk loading again runs
     * reloadDealer on it one tick later, with no check for a live round.
     */
    @Test
    void b4_chunkLoadOfAVanillaDealerRebuildsTheLiveTable() {
        try (BlackjackTable t = new BlackjackTable()) {
            BlackjackTeardownProofTest.bustAThenBToAct(t, 40);
            realTeardownChain(t.plugin);
            LivingEntity mob = dealerMob(t);
            Chunk chunk = mock(Chunk.class);
            when(chunk.getEntities()).thenReturn(new Entity[] {mob});
            ChunkLoadEvent event = mock(ChunkLoadEvent.class);
            when(event.getChunk()).thenReturn(chunk);
            assertTrue(t.gameActive(), "precondition: round live when the chunk loads");

            new DealerInitializeListener(t.plugin).onChunkLoad(event);
            RuntimeException late = null;
            try {
                t.advance(1);
            } catch (RuntimeException e) {
                late = e; // reloadDealer's re-tagging of the mock mob after the teardown
            }

            double paid = t.depositedTotal();
            System.out.println("chunk-load: deposits " + t.deposits() + ", game active after: " + t.gameActive()
                + (late == null ? "" : ", later exception: " + late));
            assertEquals(0.0, paid, 0.001,
                "BUG B4 (chunk-load route): DealerInitializeListener rebuilt a dealer with a live round and paid "
                    + paid + " (deposits " + t.deposits() + ", including A's busted 100)");
        }
    }

    /** L1: a Citizens dealer despawned by DEATH tears the table down (only reachable if the NPC was made vulnerable). */
    @Test
    void l1_citizensDealerDeathTearsDownTheLiveTable() throws Exception {
        try (BlackjackTable t = new BlackjackTable()) {
            BlackjackTeardownProofTest.bustAThenBToAct(t, 40);
            realTeardownChain(t.plugin);
            java.lang.reflect.Field pluginField = org.nc.nccasino.integrations.CitizensDealerSupport.class.getDeclaredField("plugin");
            pluginField.setAccessible(true);
            Object before = pluginField.get(null);
            pluginField.set(null, t.plugin);
            try {
                Map<String, Object> data = new HashMap<>();
                data.put("nccasino-dealer-id", t.dealerId.toString());
                data.put("nccasino-internal-name", t.internalName);
                net.citizensnpcs.api.npc.NPC npc = mock(net.citizensnpcs.api.npc.NPC.class);
                when(npc.getUniqueId()).thenReturn(UUID.randomUUID());
                when(npc.getEntity()).thenReturn(null);
                net.citizensnpcs.api.npc.MetadataStore store = mock(net.citizensnpcs.api.npc.MetadataStore.class);
                when(store.has(anyString())).thenAnswer(call -> data.containsKey((String) call.getArgument(0)));
                when(store.get(anyString())).thenAnswer(call -> data.get((String) call.getArgument(0)));
                when(npc.data()).thenReturn(store);

                new org.nc.nccasino.integrations.CitizensDealerListener().onNpcDespawn(
                    new net.citizensnpcs.api.event.NPCDespawnEvent(npc, net.citizensnpcs.api.event.DespawnReason.DEATH));

                double paid = t.depositedTotal();
                assertEquals(0.0, paid, 0.001,
                    "BUG L1: a Citizens dealer despawned by DEATH tore the live table down and paid " + paid
                        + " (deposits " + t.deposits() + ", including A's busted 100)");
            } finally {
                pluginField.set(null, before);
            }
        }
    }
}
