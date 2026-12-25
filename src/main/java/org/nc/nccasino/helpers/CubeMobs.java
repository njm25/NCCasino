package org.nc.nccasino.helpers;

import org.bukkit.entity.Entity;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Slime;

/**
 * Slimes and magma cubes, the mobs whose size an admin can pick. A magma cube
 * is a kind of slime up to Minecraft 26.1 and is not one from 26.2 on, so both
 * have to be asked for by name. A sulfur cube can count as a slime too, but its
 * size goes with its age.
 */
public final class CubeMobs {

    private CubeMobs() {
    }

    public static boolean isCube(Entity entity) {
        return (entity instanceof Slime || entity instanceof MagmaCube) && !SulfurCubes.is(entity);
    }

    public static int size(Entity cube) {
        return cube instanceof MagmaCube magmaCube ? magmaCube.getSize() : ((Slime) cube).getSize();
    }

    public static void setSize(Entity cube, int size) {
        if (cube instanceof MagmaCube magmaCube) {
            magmaCube.setSize(size);
        } else {
            ((Slime) cube).setSize(size);
        }
    }
}
