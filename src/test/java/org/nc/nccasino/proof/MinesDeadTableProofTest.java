package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.games.Mines.MinesInventory;
import org.nc.nccasino.games.Mines.MinesTable;
import org.nc.nccasino.session.SessionRegistry;

/**
 * B13 + the Citizens case (NEW-2). The rebuild below is the exact call
 * CitizensDealerSupport.restoreOnSpawn makes when an NPC gets a new body:
 * Dealer.updateGameType(..."Mines"...), which ends in
 * DealerInventory.updateInventory and deletes the old MinesInventory.
 */
class MinesDeadTableProofTest {

    private static final String DEALER = "mines-citizens";
    private static final int ALL_IN = 52;

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;
    private MinesSlotsProofEnv.TestPlayer p;
    private UUID dealerId;
    private MinesInventory oldInventory;
    private MinesTable table;
    private LivingEntity npcBody;

    @BeforeEach
    void setUp() throws Exception {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.VAULT, Material.EMERALD);
        env.config.set("dealers." + DEALER + ".game", "Mines");
        p = env.new TestPlayer();
        env.economy.set(p.id, 1000.0);
        dealerId = UUID.randomUUID();

        oldInventory = new MinesInventory(dealerId, env.plugin, DEALER);
        DealerInventory.updateInventory(dealerId, oldInventory);

        // What MinesInventory.handleInventoryOpen does two ticks after the dealer is clicked.
        table = new MinesTable(dealerId, p.player, env.plugin, DEALER, oldInventory);
        Field tables = MinesInventory.class.getDeclaredField("Tables");
        tables.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<UUID, MinesTable> map = (Map<UUID, MinesTable>) tables.get(oldInventory);
        map.put(p.id, table);
        Method init = MinesTable.class.getDeclaredMethod("initializeTable");
        init.setAccessible(true);
        init.invoke(table);
        p.player.openInventory(table.getInventory());

        npcBody = npcBody(dealerId, DEALER);
    }

    @AfterEach
    void tearDown() {
        SessionRegistry.unregister(p.id, table);
        DealerInventory.inventories.remove(dealerId);
        env.close();
    }

    private static LivingEntity npcBody(UUID dealerId, String internalName) {
        Map<String, Object> data = new HashMap<>();
        data.put("dealer_unique_id", dealerId.toString());
        data.put("internal_name", internalName);
        data.put("dealer_backend", "CITIZENS");
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(pdc.get(any(NamespacedKey.class), any(PersistentDataType.class)))
            .thenAnswer(call -> data.get(((NamespacedKey) call.getArgument(0)).getKey()));
        doAnswer(call -> {
            data.put(((NamespacedKey) call.getArgument(0)).getKey(), call.getArgument(2));
            return null;
        }).when(pdc).set(any(NamespacedKey.class), any(PersistentDataType.class), any());
        LivingEntity body = mock(LivingEntity.class);
        when(body.getPersistentDataContainer()).thenReturn(pdc);
        when(body.getUniqueId()).thenReturn(UUID.randomUUID());
        return body;
    }

    private void clickAllIn() {
        table.handleClick(ALL_IN, p.player, p.click(ALL_IN));
    }

    /** The respawn rebuild, then one tick for updateInventory's deferred window sweep. */
    private void citizensRespawnRebuild() {
        Dealer.updateGameType(npcBody, "Mines", 30, "NCCasino", "Dealer",
            List.of(1, 5, 10, 25, 50), "EMERALD", "Emerald");
        env.scheduler.advance(2);
    }

    @Test
    void respawnRebuildLeavesTheDeadMinesWindowOpen() {
        clickAllIn();
        assertEquals(0.0, env.economy.balance(p.id), "precondition: All In staked the 1000");

        citizensRespawnRebuild();

        assertNotSame(oldInventory, DealerInventory.getInventory(dealerId), "precondition: the dealer was rebuilt");
        assertTrue(Boolean.TRUE.equals(table.closeFlag), "precondition: the old table was terminated");
        assertFalse(SessionRegistry.isRegistered(p.id, table), "precondition: the old table's session is gone");
        assertEquals(1000.0, env.economy.balance(p.id), "precondition: termination refunded the pregame stake");

        assertTrue(p.closes.get() > 0 && p.top.get() == null,
            "BUG B13/NEW-2: after the respawn rebuild the player's window still shows the terminated Mines table"
                + " (closeInventory calls: " + p.closes.get() + ", open holder is the dead table: "
                + (p.top.get() != null && p.top.get().getHolder() == table) + ")");
    }

    @Test
    void deadTableTakesAStakeThatNothingEverRefunds() {
        citizensRespawnRebuild();
        assertTrue(Boolean.TRUE.equals(table.closeFlag), "precondition: the old table was terminated");
        assertEquals(1000.0, env.economy.balance(p.id), "precondition: player holds 1000");
        // The rebuild closes the dead window now (see the other test). Put it back, so this test
        // still clicks a terminated table whose window some other route left open.
        p.top.set(table.getInventory());
        assertTrue(p.top.get() != null && p.top.get().getHolder() == table,
            "precondition: the dead table's window is still the one the player sees");

        clickAllIn();
        double afterClick = env.economy.balance(p.id);

        // Closing the window: the table's close listener was unregistered at termination;
        // even calling it directly does nothing because the session is no longer registered.
        InventoryCloseEvent close = mock(InventoryCloseEvent.class);
        when(close.getInventory()).thenReturn(table.getInventory());
        when(close.getPlayer()).thenReturn(p.player);
        table.onInventoryClose(close);
        p.player.closeInventory();
        env.scheduler.advance(40);

        double end = env.economy.balance(p.id);
        System.out.printf("B13: balance 1000 -> %.0f after All In on dead table -> %.0f after close%n", afterClick, end);
        assertEquals(1000.0, end,
            String.format("BUG B13: the terminated table accepted All In and took %.0f; after closing, %.0f refunded",
                1000.0 - afterClick, end - afterClick));
    }
}
