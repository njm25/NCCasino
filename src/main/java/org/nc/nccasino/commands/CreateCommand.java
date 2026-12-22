package org.nc.nccasino.commands;

import java.util.List;

import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.nc.nccasino.Nccasino;
import org.nc.nccasino.components.AdminMenu;
import org.nc.nccasino.components.GameOptionsMenu;
import org.nc.nccasino.entities.Dealer;
import org.nc.nccasino.helpers.SoundHelper;
import org.nc.nccasino.integrations.CitizensDealerSupport;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;

public class CreateCommand implements CasinoCommand {
    private final Nccasino plugin;

    public CreateCommand(JavaPlugin plugin) {
        this.plugin = (Nccasino) plugin;
    }

    static boolean isValidDealerName(String name) {
        // '*' means every dealer to /ncc delete (the admin menu's Delete runs
        // "ncc delete <name>"), so a dealer called '*' deleted them all.
        return name != null && !name.isBlank() && name.indexOf('.') < 0 && name.indexOf('*') < 0
            && name.chars().noneMatch(Character::isWhitespace);
    }

    @Override
    public boolean execute(@NotNull CommandSender sender, @NotNull String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(plugin.getLocalization().text(sender, "commands.player-only"));
            return true;
        }

        Player player = (Player) sender;
                
        List<String> occupations = AdminMenu.playerOccupations(player.getUniqueId());
        List<LivingEntity> mobs = AdminMenu.getOccupiedDealers(player.getUniqueId())
            .stream()
            .filter(v -> v != null && !v.isDead() && v.isValid()) // Ensure valid mob
            .toList();

        if (!occupations.isEmpty() && !mobs.isEmpty()) {
            if (SoundHelper.getSoundSafely("entity.villager.no",player) != null) {
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 1.0f, 1.0f);
            }
            for (int i = 0; i < occupations.size(); i++) {
                if (i >= mobs.size()) {
                    break; // Prevent index mismatch
                }
                String occupation = plugin.getLocalization().text(player, occupations.get(i));
                LivingEntity mob = mobs.get(i);
                
                String mobName = (mob != null) ? Dealer.getInternalName(mob) : "unknown dealer";
                player.sendMessage(plugin.getLocalization().text(
                    player,
                    "commands.finish-editing",
                    "occupation",
                    occupation,
                    "name",
                    mobName
                ));
            }
            return true;
        }

        if (args.length < 2) {
            sender.sendMessage(plugin.getLocalization().text(sender, "commands.usage-create"));
            return true;
        }

        String internalName = args[1];
        // A dot would split the name into nested config paths (dealers.a.b).
        if (!isValidDealerName(internalName)) {
            sender.sendMessage(plugin.getLocalization().text(sender, "commands.usage-create"));
            return true;
        }

        // A dealer whose Citizens NPC was removed has settings but no body:
        // this puts it back where the player stands, ready to be bound again.
        if (CitizensDealerSupport.placeAgain(player, internalName)) {
            sender.sendMessage(plugin.getLocalization().text(
                sender,
                "game-options.created",
                "game",
                ListDealersCommand.localizedGameType(
                    plugin, sender, plugin.getConfig().getString("dealers." + internalName + ".game"))
            ));
            return true;
        }

        // Check if the internal name already exists
        if (plugin.getConfig().contains("dealers." + internalName)) {
            sender.sendMessage(plugin.getLocalization().text(
                sender,
                "commands.dealer-exists",
                "name",
                internalName
            ));
            return true;
        }

        // Open the Game Options Inventory
        GameOptionsMenu inventory = new GameOptionsMenu(player, plugin, internalName);
        player.openInventory(inventory.getInventory());

        sender.sendMessage(plugin.getLocalization().text(
            sender,
            "commands.choose-game",
            "name",
            internalName
        ));

        return true;
    }
}
