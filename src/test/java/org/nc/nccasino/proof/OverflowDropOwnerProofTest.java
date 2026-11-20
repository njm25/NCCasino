package org.nc.nccasino.proof;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.nc.nccasino.currency.CurrencyMode;
import org.nc.nccasino.payout.BankedCurrency;
import org.nc.nccasino.payout.ItemDeliveryOutcome;
import org.nc.nccasino.payout.OverflowBankService;

/**
 * L2: in DROP mode the overflow of a payout is dropped at the player's feet
 * with nothing that ties it to the winner. Drives the real OverflowBankService.
 */
class OverflowDropOwnerProofTest {

    @TempDir
    Path dir;
    private MinesSlotsProofEnv env;

    @AfterEach
    void tearDown() {
        env.close();
    }

    @Test
    void droppedWinningsCarryNoOwner() {
        env = new MinesSlotsProofEnv(dir.toFile(), CurrencyMode.STANDARD, Material.EMERALD);
        OverflowBankService bank = env.enableOverflowBank("DROP");
        MinesSlotsProofEnv.TestPlayer p = env.new TestPlayer();
        CraftLikeInventory inv = new CraftLikeInventory();
        inv.fillStorage(Material.COBBLESTONE);
        p.useInventory(inv.inventory);
        World world = mock(World.class);
        List<Item> spawned = new ArrayList<>();
        when(world.dropItemNaturally(any(Location.class), any(ItemStack.class))).thenAnswer(call -> {
            Item item = mock(Item.class);
            spawned.add(item);
            return item;
        });
        when(p.player.getWorld()).thenReturn(world);

        ItemDeliveryOutcome outcome = bank.deliver(p.player,
            new BankedCurrency(CurrencyMode.STANDARD, "EMERALD", "Emerald"), 200);

        assertEquals(200L, outcome.dropped(), "precondition: the whole 200 was dropped (inventory full, DROP mode)");
        assertTrue(!spawned.isEmpty(), "precondition: item entities were spawned");
        List<String> calls = spawned.stream()
            .flatMap(i -> mockingDetails(i).getInvocations().stream())
            .map(inv2 -> inv2.getMethod().getName())
            .collect(Collectors.toList());
        System.out.println("L2: " + spawned.size() + " stacks dropped; calls on the Item entities: " + calls);
        assertTrue(calls.contains("setOwner"),
            "BUG L2: " + spawned.size() + " dropped stacks (200 emeralds) got no setOwner/setThrower/setPickupDelay;"
                + " calls on the entities: " + calls);
    }
}
