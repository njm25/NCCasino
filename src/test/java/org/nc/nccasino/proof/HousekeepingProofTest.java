package org.nc.nccasino.proof;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Villager;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.listeners.DealerInteractListener;

/** Small "can wait" items that a unit test can still pin: L4. */
class HousekeepingProofTest {

    @TempDir
    File dataFolder;

    /**
     * L4: a right-click that a protection plugin already cancelled must not
     * open the dealer. The vanilla listener has no ignoreCancelled and never
     * reads isCancelled() (DealerInteractListener.java:105-131).
     */
    @Test
    @Tag("known-issue") // obeying it would close every dealer inside a protected region
    void aCancelledClickDoesNotOpenTheDealer() {
        try (MinesSlotsProofEnv env = new MinesSlotsProofEnv(dataFolder, CurrencyMode.STANDARD, Material.EMERALD)) {
            MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
            Villager dealer = mock(Villager.class);
            PersistentDataContainer pdc = AdminLifecycleProofTest.mapPdc();
            pdc.set(new NamespacedKey("nccasino", "dealer_villager"), PersistentDataType.BYTE, (byte) 1);
            when(dealer.getPersistentDataContainer()).thenReturn(pdc);
            when(dealer.getUniqueId()).thenReturn(UUID.randomUUID());
            assertTrue(Dealer.isDealer(dealer), "precondition: the mob is a dealer");

            DealerInteractListener listener = spy(new DealerInteractListener(env.plugin));
            doReturn(true).when(listener).handleDealerClick(any(), any(LivingEntity.class));

            PlayerInteractEntityEvent event = new PlayerInteractEntityEvent(p.player, dealer);
            event.setCancelled(true); // a region plugin denied the interaction first
            listener.onPlayerInteractEntity(event);

            List<String> calls = mockingDetails(listener).getInvocations().stream()
                .map(i -> i.getMethod().getName()).toList();
            long opened = calls.stream().filter("handleDealerClick"::equals).count();
            assertEquals(0, opened, "BUG L4: an interaction another plugin had already cancelled still went to"
                + " handleDealerClick (" + opened + "x), which opens the casino window");
        }
    }
}
