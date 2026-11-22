package org.nc.nccasino.session;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class KickClassifierTest {

    @Test
    void paperCausesThatAreNotThePlayersFaultDoNotForfeit() {
        for (String cause : KickClassifier.NON_PUNITIVE_CAUSES) {
            assertFalse(KickClassifier.isPunitive(cause, "anything", null, true), cause);
        }
    }

    @Test
    void paperPunitiveCausesForfeitWhateverTheReasonSays() {
        assertTrue(KickClassifier.isPunitive("KICK_COMMAND", "Timed out", null, false));
        assertTrue(KickClassifier.isPunitive("BANNED", null, null, false));
        assertTrue(KickClassifier.isPunitive("FLYING_PLAYER", null, null, false));
        assertTrue(KickClassifier.isPunitive("SPAM", null, null, false));
    }

    @Test
    void paperPluginKickFollowsTheSwitch() {
        assertFalse(KickClassifier.isPunitive("PLUGIN", "You were idle for 15 minutes", null, false));
        assertFalse(KickClassifier.isPunitive("PLUGIN", "", null, false));
        assertFalse(KickClassifier.isPunitive("PLUGIN", "Kicked by an operator", null, false));
        assertTrue(KickClassifier.isPunitive("PLUGIN", "You were idle for 15 minutes", null, true));
        assertTrue(KickClassifier.isPunitive("PLUGIN", "Timed out", null, true));
    }

    @Test
    void unknownPaperCauseFallsBackToTheReasonText() {
        assertFalse(KickClassifier.isPunitive("UNKNOWN", "Timed out", null, true));
        assertTrue(KickClassifier.isPunitive("UNKNOWN", "Kicked by an operator", null, false));
    }

    @Test
    void spigotVanillaReasonsThatAreNotThePlayersFaultDoNotForfeit() {
        assertFalse(KickClassifier.isPunitive(null, "Timed out", null, true));
        assertFalse(KickClassifier.isPunitive(null, "§cTimed out", null, true));
        assertFalse(KickClassifier.isPunitive(null, "You have been idle for too long!", null, true));
        assertFalse(KickClassifier.isPunitive(null, "You logged in from another location", null, true));
        assertFalse(KickClassifier.isPunitive(null, "Server closed", null, true));
        assertFalse(KickClassifier.isPunitive(null, "This server requires a custom resource pack", null, true));
    }

    @Test
    void spigotRestartMessageDoesNotForfeit() {
        assertFalse(KickClassifier.isPunitive(null, "Server is restarting", "Server is restarting", true));
        assertFalse(KickClassifier.isPunitive(null, "&6Back in a minute!", "&6Back in a minute!", true));
        // Spigot kicks with the configured message's "\n" already turned into a line break.
        assertFalse(KickClassifier.isPunitive(null, "§cRestarting\nBack soon", "&cRestarting\\nBack soon", true));
    }

    @Test
    void spigotVanillaPunitiveReasonsForfeit() {
        assertTrue(KickClassifier.isPunitive(null, "Kicked by an operator", "Server is restarting", false));
        assertTrue(KickClassifier.isPunitive(null, "You are banned from this server", null, false));
        assertTrue(KickClassifier.isPunitive(null, "You have been IP banned from this server", null, false));
        assertTrue(KickClassifier.isPunitive(null, "Flying is not enabled on this server", null, false));
        assertTrue(KickClassifier.isPunitive(null, "Kicked for spamming", null, false));
    }

    @Test
    void anythingElseOnSpigotFollowsTheSwitch() {
        assertFalse(KickClassifier.isPunitive(null, "You have been kicked for idling (AFK)", null, false));
        assertFalse(KickClassifier.isPunitive(null, "You timed out of my patience", null, false));
        assertFalse(KickClassifier.isPunitive(null, "", "", false));
        assertFalse(KickClassifier.isPunitive(null, null, null, false));

        assertTrue(KickClassifier.isPunitive(null, "You have been kicked for idling (AFK)", null, true));
        assertTrue(KickClassifier.isPunitive(null, "You timed out of my patience", null, true));
        assertTrue(KickClassifier.isPunitive(null, "", "", true));
        assertTrue(KickClassifier.isPunitive(null, null, null, true));
    }
}
