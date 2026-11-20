package org.nc.nccasino.listeners;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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

/**
 * The intro animation runs for a few seconds before the table opens. The table
 * captured when it started may have been rebuilt or deleted by then (an admin
 * edit, /ncc delete); opening that one threw. The table is looked up again.
 */
class IntroAnimationStaleTableTest {

    private MockedStatic<Bukkit> bukkit;
    private final UUID dealerId = UUID.randomUUID();

    private static final class Table extends DealerInventory {
        private Table(UUID dealerId) {
            super(dealerId, 9, "table");
        }
    }

    @BeforeEach
    void setUp() {
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.createInventory(any(), anyInt(), nullable(String.class)))
            .thenAnswer(call -> mock(Inventory.class));
    }

    @AfterEach
    void tearDown() {
        DealerInventory.inventories.remove(dealerId);
        bukkit.close();
    }

    @Test
    void theCurrentTableIsTheOneOpened() {
        Table rebuilt = new Table(dealerId);
        DealerInventory.inventories.put(dealerId, rebuilt);

        assertSame(rebuilt, DealerInteractListener.tableToOpenAfterIntro(dealerId));
    }

    @Test
    void aDeletedDealerOpensNothing() {
        assertNull(DealerInteractListener.tableToOpenAfterIntro(dealerId));
        assertNull(DealerInteractListener.tableToOpenAfterIntro(null));
    }

    @Test
    void aTableAlreadyTornDownOpensNothing() {
        Table tornDown = new Table(dealerId);
        tornDown.delete();
        // Still registered by a caller that has not replaced it yet.
        DealerInventory.inventories.put(dealerId, tornDown);

        assertNull(DealerInteractListener.tableToOpenAfterIntro(dealerId));
    }
}
