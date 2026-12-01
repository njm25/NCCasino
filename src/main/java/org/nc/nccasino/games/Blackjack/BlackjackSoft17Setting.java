package org.nc.nccasino.games.Blackjack;

import java.util.logging.Logger;

import org.bukkit.configuration.Configuration;

/**
 * The per-dealer {@code dealers.<name>.hits-soft-17} setting: off (the
 * default) means the dealer stands on every 17; on means the dealer hits a
 * soft 17 and stands on a hard 17. See {@link BlackjackRules#dealerShouldHit}.
 *
 * <p>It replaces the old {@code stand-on-17} percentage, which below 100
 * also made the dealer hit a hard 17. {@link #migrate} converts that key.
 */
public final class BlackjackSoft17Setting {

    public static final String KEY = "hits-soft-17";
    /** The old per-dealer percentage key this setting replaces. */
    public static final String LEGACY_KEY = "stand-on-17";
    public static final boolean DEFAULT = false;

    private BlackjackSoft17Setting() {
    }

    /** The dealer's setting as stored; {@link #DEFAULT} if absent or not a boolean. */
    public static boolean read(Configuration config, String internalName) {
        Object raw = config.get(path(internalName, KEY));
        return raw instanceof Boolean ? (Boolean) raw : DEFAULT;
    }

    /**
     * Brings one dealer's config up to date, staging changes with
     * {@code config.set} only (the caller saves):
     * <ul>
     *   <li>a missing {@code hits-soft-17} is set to off;</li>
     *   <li>a {@code hits-soft-17} that is not true/false is reset to off, with a warning;</li>
     *   <li>an old {@code stand-on-17} key, whatever its value, is removed, with one log
     *       line. Every old value maps to off: 100 already stood on all 17s, and the
     *       lower values only ever made the dealer hit a hard 17 as well.</li>
     * </ul>
     * Nothing else in the dealer's config is touched.
     *
     * @return true if anything was changed and needs saving
     */
    public static boolean migrate(Configuration config, String internalName, Logger logger) {
        String path = path(internalName, KEY);
        String legacyPath = path(internalName, LEGACY_KEY);
        boolean changed = false;

        Object raw = config.get(path);
        boolean hadSetting = raw instanceof Boolean;
        if (!config.contains(path)) {
            config.set(path, DEFAULT);
            changed = true;
        } else if (!(raw instanceof Boolean)) {
            logger.warning("Invalid boolean for " + path + ": '" + raw + "' -- resetting to default " + DEFAULT + ".");
            config.set(path, DEFAULT);
            changed = true;
        }

        if (config.contains(legacyPath)) {
            Object legacy = config.get(legacyPath);
            config.set(legacyPath, null);
            changed = true;
            if (hadSetting) {
                logger.info("Dealer '" + internalName + "': removed the old " + LEGACY_KEY + " setting ('" + legacy
                    + "'); " + KEY + " is already set and is kept.");
            } else {
                logger.info("Dealer '" + internalName + "': converted the old " + LEGACY_KEY + " setting ('" + legacy
                    + "') to " + KEY + ": false (the dealer stands on all 17s).");
            }
        }
        return changed;
    }

    private static String path(String internalName, String key) {
        return "dealers." + internalName + "." + key;
    }
}
