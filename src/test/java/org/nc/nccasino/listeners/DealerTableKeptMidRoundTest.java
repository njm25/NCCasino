package org.nc.nccasino.listeners;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.nc.nccasino.entities.DealerInventory;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.SessionRegistry;
import org.nc.nccasino.session.TerminableSession;

/**
 * A dealer's table and its round keep running while the dealer's chunk is
 * unloaded. When the chunk loads again the dealer used to be rebuilt, which
 * tears the table down and refunds every stake on it: a player who had seen a
 * losing hand could leave, come back, and have the stake returned.
 */
class DealerTableKeptMidRoundTest {

    private MockedStatic<Bukkit> bukkit;
    private final UUID dealerId = UUID.randomUUID();
    private final UUID playerId = UUID.randomUUID();
    private Table table;

    /** A table that is its own player session, as Blackjack, Roulette and Slots tables are. */
    private static final class Table extends DealerInventory implements TerminableSession {
        private Table(UUID dealerId) {
            super(dealerId, 9, "table");
        }

        @Override
        public void onSessionTerminated(UUID playerId, ExitReason reason) {
        }
    }

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> mock(Inventory.class));
        table = new Table(dealerId);
    }

    @AfterEach
    void tearDown() {
        SessionRegistry.unregister(playerId, table);
        DealerInventory.inventories.remove(dealerId);
        bukkit.close();
    }

    @Test
    void aDealerWithoutATableIsBuiltWhenItsChunkLoads() {
        assertTrue(DealerInitializeListener.rebuildsOnChunkLoad(dealerId));
        assertTrue(DealerInitializeListener.rebuildsOnChunkLoad(null));
    }

    @Test
    void anIdleTableIsRebuiltAsBefore() {
        DealerInventory.inventories.put(dealerId, table);

        assertTrue(DealerInitializeListener.rebuildsOnChunkLoad(dealerId));
    }

    @Test
    void aTableWithAPlayerInARoundIsKept() {
        DealerInventory.inventories.put(dealerId, table);
        SessionRegistry.register(playerId, table);

        assertTrue(DealerInventory.hasPlayersMidGame(dealerId));
        assertFalse(DealerInitializeListener.rebuildsOnChunkLoad(dealerId));
    }

    @Test
    void theTableIsRebuiltAgainOnceTheRoundIsOver() {
        DealerInventory.inventories.put(dealerId, table);
        SessionRegistry.register(playerId, table);
        SessionRegistry.unregister(playerId, table);

        assertFalse(DealerInventory.hasPlayersMidGame(dealerId));
        assertTrue(DealerInitializeListener.rebuildsOnChunkLoad(dealerId));
    }
}
