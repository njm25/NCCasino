# NCCasino Plugin for Minecraft

## Overview

NCCasino is a Spigot/Paper plugin that brings casino games to Minecraft servers. Each game is run by a dealer: a mob, or a Citizens NPC, that players right-click to play. Join the official Discord [here](https://discord.gg/PaN3Dd4pD8).

## Games

Blackjack, Roulette, Baccarat, Mines, Dragon Descent, Coin Flip (against another player or the dealer), Rock Paper Scissors (against another player or the dealer) and Slots.

## Requirements

- Minecraft 1.21 (1.21.0) through 1.21.11, or Minecraft 26.1.1 through 26.4.1, on Paper or Spigot. The same JAR works on all of them.
  - Tested on Paper on every version in that range, and on Spigot 1.21.1, 1.21.11, 26.3 and 26.4.1.
  - Paper marks its 26.4.1 builds as beta, and 1.21.5, 1.21.9, 26.1.1 and 26.4 as alpha. Keep backups if you use one of those on a live server.
  - On servers older than a game feature, that feature is simply left out. For example, mobs the server cannot spawn are hidden from the dealer pickers.
- Java 21 or newer for Minecraft 1.21, Java 25 for Minecraft 26.
- Optional: [Vault](https://www.spigotmc.org/resources/vault.34315/) with an economy plugin, for dealers that play for money instead of items.
- Optional: [Citizens](https://www.spigotmc.org/resources/citizens.13811/), for NPC dealers. Use the Citizens build made for your server version:
  - Tested with 2.0.35 (build 3580) on 1.21 and 1.21.1, 2.0.36 on 1.21.3, 2.0.37 on 1.21.4, 2.0.38 on 1.21.5, 2.0.41 on 1.21.6 to 1.21.8, 2.0.42 on 1.21.9 and 1.21.10, and 2.0.43 on 1.21.11.
  - Tested with 2.0.44 on 26.1.1, 26.1.2 and 26.3, and 2.0.45 (build 4287) on 26.2, 26.4 and 26.4.1. 2.0.43 does not load on 26.3.
  - On Spigot 1.21.11, use 2.0.41 (build 4100). Player-type NPCs do not show with 2.0.42 or 2.0.43 (a Citizens bug).
  - On Spigot 26.4.1, do not create player-type NPCs: with 2.0.45 (builds 4282 and 4287) that crashes the server, even without NCCasino (a Citizens bug). Mob NPCs work.

## Installing and upgrading

1. Stop the server, put the NCCasino JAR in `plugins/`, and start the server.
2. When upgrading, remove the old NCCasino JAR first. Your dealers, settings and player data are kept:
   - New options are added to your existing `config.yml`, and a backup of the old file is saved next to it. `config.reference.yml` explains every option.
   - Old full language files are moved to `lang/legacy-backup-<date>/`; NCCasino uses its built-in translations.

A full restart is the safest way to update. `/reload` and `/ncc reload` are supported too: seated players get their stakes back, and repeated reloads no longer use up the server's memory. A crash (not a normal stop) can't finish rounds in progress. When a player next joins, stakes of an unfinished round are given back, and a result that was already recorded is paid if it was still owed. Nothing is paid twice: items follow the player's last save. For Vault money, the plugin compares the balance with the one right after the bet; if the economy plugin may have lost the withdrawal, the stake is not given back, and the console names the player, the dealer and the amount. Two things can still be lost: a Vault payout at the very moment of the crash (also named in the console when the plugin can tell), and about the last second of records in a power cut.

## Commands

- **/ncc create `<name>`**: Create a dealer at your location.
- **/ncc list `(page)`**: List all dealers.
- **/ncc delete `<name>`**: Delete a dealer by name. `/ncc delete *` deletes every dealer. Both also remove dealers whose mob or NPC is gone.
- **/ncc reload**: Reload the configuration. Seated players get their stakes back.
- **/ncc claim**: Collect winnings that were banked because they did not fit in your inventory.
- **/ncc help**: List the commands you can use.

After `/ncc create`, pick the dealer's game from the menu that opens. Sneak + right-click a dealer to open its admin menu (game, mob, currency, chip sizes, per-game settings); players without the admin permission get their own menu (preferences and language) instead. To make a Citizens NPC a dealer, bind it from a dealer's admin menu. If that NPC is later removed, `/ncc create` with the dealer's name places the dealer again with its settings, ready to bind to another NPC.

## Permissions

| Permission | Default | Allows |
|---|---|---|
| `nccasino.use` | everyone | the `/ncc` command itself |
| `nccasino.commands.claim` | everyone | `/ncc claim` |
| `nccasino.commands.help` | everyone | `/ncc help` (lists only what the player may use) |
| `nccasino.commands.create`, `.delete`, `.list`, `.reload` | op | the admin subcommands |
| `nccasino.adminmenu` | op | a dealer's admin menu |
| `nccasino.playermenu` | everyone | the player menu (preferences, language) |
| `nccasino.games.<game>` | everyone | playing a game: `blackjack`, `roulette`, `baccarat`, `mines`, `dragon`, `coinflip`, `rockpaperscissors`, `slots` |

`nccasino.commands` and `nccasino.games` grant every permission in their group.

## Languages

NCCasino ships in 90 languages, including right-to-left Arabic, Persian, Hebrew and Yiddish. Each player sees it in their Minecraft language automatically, or picks one in Preferences. `language.default` in `config.yml` sets the language for everyone else, and `language.detect-client: false` turns detection off.

To change a single line, put it in `plugins/NCCasino/lang/overrides/<locale>.yml`, using the same key as the built-in catalog.

## Configuration

Dealers are stored in `config.yml` under `dealers`, and most settings are easier to change from the admin menu. A dealer looks like this:

```yaml
dealers:
  myDealer:
    game: Blackjack
    timer: 10
    currency:
      material: EMERALD
      name: Emerald
    chip-sizes:
      size1: 1
      size2: 5
      size3: 10
      size4: 25
      size5: 50
```

- **Item currency** is matched by material: any plain emerald counts as an emerald chip. Items with a custom name, lore, enchantments, custom model data or damage are refused as currency and stay in the player's inventory, because winnings and refunds are always paid back as plain items. Other hidden data that plugins put on items does not matter. Pick a material players can't get cheaply.
- **Money dealers**: with Vault and an economy plugin installed, set a dealer's currency to Vault in its admin menu (`currency.mode: VAULT`). Without an economy, such a dealer plays for its item currency, and the console says so at startup.
- **Dealer budgets**: by default a dealer can pay out without limit. `budget.mode: LIMITED` gives it a bankroll, with optional refills. Set it in the dealer's own block in `config.yml`, then run `/ncc reload`; there is no menu for it yet. To change the money a dealer holds right now, stop the server and edit its `live-balance` in `data/dealer-budgets.yml`. A bet's stake is held aside (escrow) until the bet settles, and each bet must be covered by the dealer's own money, without counting other players' stakes or hedges; wagers it could not cover are refused up front, and an undo or refund is never refused for lack of dealer funds. Existing `dealer-budgets.yml` files upgrade automatically; do not go back to an older NCCasino while a round is open. See [docs/DEALER_BUDGET_SCHEMA.md](docs/DEALER_BUDGET_SCHEMA.md).
- **Blackjack dealer and 17**: each Blackjack dealer has a "Dealer hits soft 17" switch in its admin menu (`hits-soft-17`). Off (the default): the dealer stands on every 17. On: the dealer draws on a soft 17 (a 17 that counts an Ace as 11, such as Ace + 6) and stands on a hard 17. The dealer never draws on a hard 17. This replaces the old `stand-on-17` percentage: a dealer that still has it is switched to Off when its Blackjack table is next built (when its chunk loads, or when it is switched to Blackjack), the console logs one line for it, and the old key is removed from `config.yml`. A dealer currently running another game keeps the old key until then; it has no effect there.
- **Winnings that do not fit**: the `payouts` section decides whether item winnings that do not fit in a player's inventory are banked (claimed with `/ncc claim` or delivered automatically) or dropped. Nothing is ever deleted.

## Contributing

We welcome contributions to improve NCCasino. Whether it's reporting issues, suggesting new features, or submitting code, your input is valuable. To learn more about how to contribute, [click here](deploy.md) to get started.
