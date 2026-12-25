package org.nc.nccasino.helpers;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Slime;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The 1.21.11 API these tests run against has no sulfur cube, so it is built from the parts the plugin uses. */
class SulfurCubesTest {
    public interface SulfurCube extends Mob, Ageable {
        void setSize(int size);
    }

    /** Spigot 26.2 and up make every cube ageable, and may count the sulfur cube as a slime. */
    public interface AgeableSlime extends Slime, Ageable {
    }

    public interface AgeableMagmaCube extends MagmaCube, Ageable {
    }

    private static <T extends Mob> T mob(Class<T> kind, String type) {
        T mob = mock(kind);
        EntityType entityType = mock(EntityType.class);
        when(entityType.name()).thenReturn(type);
        when(mob.getType()).thenReturn(entityType);
        return mob;
    }

    @Test
    void theAgeButtonAlsoChangesASulfurCubesSize() {
        SulfurCube cube = mob(SulfurCube.class, "SULFUR_CUBE");
        when(cube.isAdult()).thenReturn(true, false);
        MobAges.toggle(cube);
        verify(cube).setBaby();
        verify(cube).setSize(1);

        SulfurCube baby = mob(SulfurCube.class, "SULFUR_CUBE");
        when(baby.isAdult()).thenReturn(false, true);
        MobAges.toggle(baby);
        verify(baby).setAdult();
        verify(baby).setSize(2);
    }

    @Test
    void mobsThatAreNeverBabiesGetNoAgeButton() {
        assertFalse(MobAges.canChange(mob(SulfurCube.class, "CAMEL_HUSK"), true));
        assertTrue(MobAges.canChange(mob(SulfurCube.class, "CAMEL_HUSK"), false), "a baby until 26.1");
        assertFalse(MobAges.canChange(mob(SulfurCube.class, "ZOMBIE_NAUTILUS"), true));
        assertFalse(MobAges.canChange(mob(SulfurCube.class, "ZOMBIE_NAUTILUS"), false));
        assertFalse(MobAges.canChange(mob(SulfurCube.class, "PARROT")));
        assertTrue(MobAges.canChange(mob(SulfurCube.class, "CAMEL")));
        assertTrue(MobAges.canChange(mob(SulfurCube.class, "SULFUR_CUBE")));
        assertFalse(MobAges.canChange(mob(Mob.class, "CREAKING")));
    }

    @Test
    void aCubeWithASizeGetsTheSizeButtonEvenWhenItIsAgeable() {
        for (Mob cube : new Mob[] {mob(AgeableSlime.class, "SLIME"), mob(AgeableMagmaCube.class, "MAGMA_CUBE")}) {
            assertTrue(CubeMobs.isCube(cube));
            assertFalse(MobAges.canChange(cube));
        }
        AgeableSlime sulfurCube = mob(AgeableSlime.class, "SULFUR_CUBE");
        assertFalse(CubeMobs.isCube(sulfurCube));
        assertTrue(MobAges.canChange(sulfurCube));
    }

    @Test
    void aSwallowedBlockIsPutBackOnTheGround() {
        SulfurCube cube = mob(SulfurCube.class, "SULFUR_CUBE");
        EntityEquipment equipment = mock(EntityEquipment.class);
        ItemStack tnt = mock(ItemStack.class);
        when(tnt.getType()).thenReturn(Material.TNT);
        when(tnt.clone()).thenReturn(tnt);
        when(cube.getEquipment()).thenReturn(equipment);
        when(equipment.getItem(EquipmentSlot.BODY)).thenReturn(tnt);
        World world = mock(World.class);
        Location eyes = new Location(world, 0.5, -59, 0.5, 90, 0);
        when(cube.getWorld()).thenReturn(world);
        when(cube.getEyeLocation()).thenReturn(eyes);
        Item item = mock(Item.class);
        when(world.dropItem(any(), any())).thenReturn(item);

        SulfurCubes.spitOut(cube);

        verify(equipment).setItem(EquipmentSlot.BODY, null);
        verify(world).dropItem(eyes, tnt);
        verify(item).setVelocity(argThat(v -> v.getX() < -0.2 && Math.abs(v.getZ()) < 0.01));
        verify(item).setPickupDelay(anyInt());
    }

    @Test
    void otherMobsKeepWhatTheyWear() {
        Mob horse = mob(Mob.class, "HORSE");
        SulfurCubes.spitOut(horse);
        verify(horse, never()).getEquipment();
    }
}
