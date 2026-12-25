package org.nc.nccasino.helpers;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * The sulfur cube of Minecraft 26.2, by name because its class doesn't exist on
 * older servers. Unlike a slime it has an age, not a size to pick: a baby is
 * size 1 and an adult size 2.
 */
public final class SulfurCubes {
    private static final int BABY_SIZE = 1;
    private static final int ADULT_SIZE = 2;

    private SulfurCubes() {
    }

    public static boolean is(Entity entity) {
        EntityType type = entity.getType();
        return type != null && type.name().equals("SULFUR_CUBE");
    }

    /** Minecraft sizes a cube when it spawns, not when a plugin changes its age. */
    static void matchSizeToAge(Ageable cube) {
        try {
            cube.getClass().getMethod("setSize", int.class).invoke(cube, cube.isAdult() ? ADULT_SIZE : BABY_SIZE);
        } catch (ReflectiveOperationException e) {
            // Its age is right; only the size stays as it was.
        }
    }

    /**
     * Puts a block the cube swallowed back on the ground. It swallows blocks
     * lying next to it without a pickup event to cancel, and with a block inside
     * players can push it away, or blow it up if the block is TNT.
     */
    public static void spitOut(Mob mob) {
        if (!is(mob)) {
            return;
        }
        EntityEquipment equipment = mob.getEquipment();
        ItemStack swallowed = equipment == null ? null : equipment.getItem(EquipmentSlot.BODY);
        if (swallowed == null || swallowed.getType() == Material.AIR) {
            return;
        }
        ItemStack back = swallowed.clone();
        equipment.setItem(EquipmentSlot.BODY, null);
        // Thrown to where it looks, out of reach, or it would swallow it again.
        Location mouth = mob.getEyeLocation();
        Vector forward = mouth.getDirection().setY(0);
        Item item = mob.getWorld().dropItem(mouth, back);
        item.setVelocity((forward.lengthSquared() > 0 ? forward.normalize().multiply(0.3) : forward).setY(0.2));
        item.setPickupDelay(20);
    }
}
