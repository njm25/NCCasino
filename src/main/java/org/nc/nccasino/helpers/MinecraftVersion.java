package org.nc.nccasino.helpers;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;

/**
 * The server's Minecraft version, for behavior that changed without an API
 * change to look for. Servers report "1.21.11-R0.1-SNAPSHOT" or, on Paper
 * since 26.1, "26.1.2.build.74-stable".
 */
public final class MinecraftVersion {
    private static final Pattern VERSION = Pattern.compile("^(\\d+)\\.(\\d+)");

    private MinecraftVersion() {
    }

    /** From 26.1 on, Minecraft no longer lets the camel husk be a baby. */
    public static boolean isAtLeast26_1() {
        return isAtLeast(Bukkit.getServer() == null ? null : Bukkit.getBukkitVersion(), 26, 1);
    }

    /** False for a version that can't be read. */
    static boolean isAtLeast(String version, int major, int minor) {
        Matcher matcher = VERSION.matcher(version == null ? "" : version);
        if (!matcher.find()) {
            return false;
        }
        int serverMajor = Integer.parseInt(matcher.group(1));
        return serverMajor > major || serverMajor == major && Integer.parseInt(matcher.group(2)) >= minor;
    }
}
