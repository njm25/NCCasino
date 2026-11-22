package org.nc.nccasino.games.Mines;

import org.nc.nccasino.entities.DealerInventory;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.nc.nccasino.Nccasino;
import org.bukkit.event.HandlerList;
import org.nc.nccasino.session.ExitReason;
import org.nc.nccasino.session.SessionRegistry;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class MinesInventory extends DealerInventory {
    private final Map<UUID, MinesTable> Tables = new HashMap<>();
    private final Nccasino plugin;
    private final Map<UUID, Boolean> interactionLocks = new HashMap<>();
    private String internalName;
    public MinesInventory(UUID dealerId, Nccasino plugin, String internalName) {
        
        super(dealerId, 54, "");
        this.internalName = internalName;
        this.plugin = plugin;
        registerListener();
        plugin.addInventory(dealerId, this);
    }

    private void registerListener() {
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    private void unregisterListener() {
        HandlerList.unregisterAll(this);
    }

    @Override
    public void delete() {
        // Settle each open table now, while the dealer's config (currency, mode)
        // still exists: closing the windows settles them a tick later, after a
        // deleted dealer's config is gone.
        for (Map.Entry<UUID, MinesTable> entry : new java.util.ArrayList<>(Tables.entrySet())) {
            SessionRegistry.terminateSession(entry.getKey(), entry.getValue(), ExitReason.PLUGIN_DISABLE);
        }
        // Each terminated table accepts no more input; close its window.
        closeRetiredWindowsNextTick(plugin);
        super.delete();
        Tables.clear();
        interactionLocks.clear();
        unregisterListener();  // Unregister listener when deleting the inventory
    }

    @Override
    public java.util.Set<UUID> playersMidGame() {
        java.util.Set<UUID> players = new java.util.HashSet<>();
        for (Map.Entry<UUID, MinesTable> entry : Tables.entrySet()) {
            if (SessionRegistry.isRegistered(entry.getKey(), entry.getValue())) {
                players.add(entry.getKey());
            }
        }
        return players;
    }
   

    @EventHandler
    public void handleInventoryOpen(InventoryOpenEvent event) {
        if (event.getInventory() == this.getInventory()){

            Player player = (Player) event.getPlayer();

            if (player.getInventory() != null) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (player.getOpenInventory().getTopInventory().getHolder() == this.getInventory().getHolder()) {

                        UUID playerId = player.getUniqueId();
                        if (Tables.containsKey(playerId)) {
                            // A table from a previous session is still on
                            // record for this UUID — never let a
                            // reconnecting player join a second, orphaned
                            // table. Resolve it through the normal
                            // disconnect path first (idempotent: a no-op
                            // if it was already properly cleaned up), then
                            // guarantee it's gone from Tables regardless.
                            SessionRegistry.terminateSession(
                                playerId,
                                Tables.get(playerId),
                                ExitReason.DISCONNECTED
                            );
                            removeTable(playerId);
                        }

                        MinesTable minesTable = new MinesTable(dealerId, player, plugin, internalName, this);
                        Tables.put(playerId, minesTable);
                        minesTable.initializeTable();
                        player.openInventory(minesTable.getInventory());
                    }

                }, 2L);
            }
        }

    }

    public void removeTable(UUID playerId) {
        Tables.remove(playerId);  // Remove by UUID
        interactionLocks.remove(playerId);  // Clear interaction lock on removal
    }

 


}
