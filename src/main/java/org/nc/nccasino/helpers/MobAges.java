package org.nc.nccasino.helpers;

import java.util.Set;

import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;

/**
 * Which mobs an admin can switch between baby and adult. Bukkit calls more mobs
 * ageable than Minecraft lets be babies. They are listed by name because some
 * don't exist on every supported version. Spigot 26.2 and up call slimes and magma
 * cubes ageable too; those have a size to pick instead.
 */
public final class MobAges {
    private static final Set<String> NEVER_BABIES = Set.of(
        "PARROT", "FROG", "PIGLIN_BRUTE", "WANDERING_TRADER", "CAMEL_HUSK", "ZOMBIE_NAUTILUS");

    private MobAges() {
    }

    public static boolean canChange(Entity entity) {
        return entity instanceof Ageable && !CubeMobs.isCube(entity) && !NEVER_BABIES.contains(entity.getType().name());
    }

    /** Turns an adult into a baby or a baby into an adult. */
    public static void toggle(Ageable mob) {
        if (mob.isAdult()) {
            mob.setBaby();
        } else {
            mob.setAdult();
        }
        if (SulfurCubes.is(mob)) {
            SulfurCubes.matchSizeToAge(mob);
        }
    }
}
