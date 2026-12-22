# NCCasino translation guide

This is the normative localization contract for human contributors and coding
agents. Read it before modifying player-facing text or any file under
`src/main/resources/lang`. For the mechanics of comparing multiple
translation candidates, blind review, and promotion, see
`tools/localization/REVIEW_PROTOCOL.md` — that document owns the *process*;
this one owns *what a correct translation is*.

## Sources and boundaries

- `src/main/resources/lang/en_US.yml` is the semantic source of truth.
- `src/main/resources/lang/locales.yml` is the locale registry. Adding a
  locale is data-only (id and native display name) —
  `LocaleRegistry`/`LocalizationService` discover new entries automatically,
  no Java change is required to add a language.
- Runtime catalogs live at `src/main/resources/lang/<locale>.yml`. These are
  production.
- Generated comparisons and experiments belong under
  `tools/localization/benchmarks/`. They are not production translations —
  see the operation model below.
- Reviewed, intentionally pinned values may live under
  `tools/localization/overrides/<locale>.yml`.
- Translation is maintainer-led and context-sensitive. Do not add bulk
  machine-translation providers, provider credentials, or runtime network
  calls to the plugin.

Never overwrite runtime catalogs merely because a candidate passes structural
validation. Promotion requires an explicit user decision — see the operation
model.

## A. Operation model

Every localization task is exactly one of five operation types. Classify the
task before editing anything, and do not let it silently change type mid-task
(a targeted refinement must not become a full rewrite merely because other
weak strings were noticed along the way — report them out of scope instead).

### Approved English delta

- Reads current production catalogs.
- Writes production catalogs directly.
- Changes only the exact new or meaningfully-changed English keys.
- Normally triggered by the user's **"ready to translate"** handoff (see
  below).

### Targeted refinement

- Starts from an explicit, machine-readable dotted-key allowlist (see
  §B) — never "improve whatever looks weak."
- Reads current production for context, but does not write it by default.
- Produces a candidate plus a change ledger (§B), not a direct edit.
- Unrelated defects noticed along the way may be *reported* in the ledger,
  never silently fixed — that would expand scope without authorization.

### New locale

- Produces a complete candidate under `tools/localization/benchmarks` first,
  never directly in `src/main/resources/lang`.
- Requires locale/regional-variant review, glossary/context review,
  structural validation, and linguistic review before promotion.
- Once approved, register the locale in `locales.yml` and copy the reviewed
  candidate into production as a promotion (§P), not as a side effect of
  generation.

### Full benchmark/rewrite

- Is an experiment, not an implicit production replacement — treat a
  full-catalog regeneration as a benchmark run, always.
- May be blind or production-aware depending on the benchmark protocol in
  use (see `REVIEW_PROTOCOL.md`).
- Must freeze the exact English source used (hash it) before generating, so
  the comparison has a fixed baseline.
- Produces immutable benchmark artifacts — see §N (candidate immutability).

### Candidate promotion

- May write production only when the user explicitly authorizes it, every
  time — a prior approval does not cover a later, different promotion.
- May promote a whole candidate, or selected keys from a hybrid (§P).
- Requires validation, review, provenance, and a stale-baseline check (§O)
  before any key is copied into production.

**An operation must not silently change type.** For example, a targeted
refinement must not become a full rewrite merely because the agent notices
other weak strings; a benchmark must not become a promotion merely because
the candidate looks strong.

## Current localization surface inventory

This inventory defines the already-established product vocabulary and UI
contexts. A game, menu, or feature family absent from this list is new and
needs a short context/terminology review before translation. Update this
section when the new surface becomes an accepted part of the project; also
extend the glossary or semantic context registry when it introduces a
durable new concept.

Current games/dealer types:

- Blackjack
- Roulette
- Mines
- Baccarat
- Coin Flip
- Rock Paper Scissors
- Dragon Descent
- Slots
- Test Game (development/testing surface, not a normal player-facing release
  game)

Current shared/player menu surfaces:

- Player, Preferences, Language, Game Options, and Confirm menus
- The overflow bank: `payout.bank-*`, `payout.wager-blocked`,
  `preferences.overflow.*`, and `slots.payout-banked`
- Shared betting, card, payout, game-welcome, interaction, dealer, occupation,
  error, and command messages

Current administration/configuration menu surfaces:

- Admin, Mob Selection, Mob Settings, Jockey Mob, Jockey Options, and Complex
  Variant menus
- Per-game settings menus for Blackjack, Roulette, Mines, Baccarat, Coin Flip,
  Rock Paper Scissors, and Dragon Descent
- Test Menu (development/testing surface)

For a new surface, inspect its Java implementation and answer before
translation: who sees it, whether it is a title/button/lore/chat/error string,
what game rule it describes, which values are machine-readable, which new terms
need glossary decisions, and whether its tone differs from existing UI. Do not
blindly infer a new game's vocabulary from an unrelated existing game.

## "Ready to translate" handoff

The phrase **"ready to translate"** means the user is confident that the
relevant English wording expresses the intended product behavior and
authorizes an **approved English delta** (§A) for that copy.

When the user gives that handoff:

1. Treat the affected English values as frozen. Do not casually rewrite or
   polish them. Raise a question only for a concrete ambiguity or runtime
   hazard that would make faithful translation unsafe.
2. Determine the exact English keys added or meaningfully changed, normally
   from the current task and `git diff`. If unrelated English edits are
   present, keep them out of scope unless the user includes them.
3. Translate only those keys into every registered production locale, using
   nearby values, the semantic context registry (§C), and Java call sites as
   context.
4. If any key belongs to a game, menu, feature family, token type, or concept
   absent from the inventory, glossary, or semantic context registry, perform
   the new-surface review above and update this guide when the resulting
   decision will matter to future translations.
5. Run deterministic validation (§E) and report the exact translated keys.
   Do not perform a full rewrite, targeted refinement of unrelated keys,
   promotion of a benchmark candidate, commit, or push unless separately
   requested.

Ordinary requests containing "translate," "localize," "add a language," or
similar language still trigger this guide and the operation classification
in §A. "Ready to translate" specifically means **approved English delta**;
it does not authorize a targeted refinement, a full rewrite, or a promotion.

## B. Scope discipline for targeted refinement

A targeted refinement always starts from an exact, machine-readable dotted-key
allowlist (e.g. a literal list of `section.key` paths, not a prose
description like "the blackjack settings menu"). Only keys on that list may
be changed in the candidate.

Every proposed changed key requires a change-ledger entry with at least:

| Field | Meaning |
| --- | --- |
| `key` | Exact dotted key. |
| `english_source` | The current English value the change targets. |
| `production_baseline` | The current production value being replaced. |
| `proposed_value` | The new candidate value. |
| `reason` | Why the change is being made. |
| `context_checked` | Java/runtime context consulted, if any (file/method or "none needed"). |
| `severity_class` | The Tier this addresses, if it's a fix (§L). |
| `provenance` | Candidate/source this value came from, if applicable (e.g. a benchmark run id). |
| `review_status` | Whether an independent reviewer has looked at this key yet. |

Out-of-scope defects may be *recorded* (in the ledger or a short note) but
must not be edited unless the user explicitly expands the scope to include
them. See `REVIEW_PROTOCOL.md` for the full ledger format used in
multi-candidate comparisons.

## C. Semantic context registry

Meaning is not always recoverable from the English string alone. This
section records concepts already verified against Java so future agents
don't have to rediscover them from scratch. If Java contradicts an entry
below (the code changed since this was written), trust and document the
actual implementation, and update this section.

- **`*.player-turn` and similar third-person turn messages** (e.g.
  `coin-flip.player-turn`, `rock-paper-scissors.player-turn`) are rendered as
  an item name/lore visible to *every* viewer at the table (both players'
  clients render the same GUI slot), announcing whose turn it is next. They
  are third-person announcements ("It's {player}'s turn"), not direct
  second-person address to that player — do not translate them as "your
  turn." Contrast with keys like `blackjack.your-turn`/`your-turn-message`,
  which *are* direct second-person address sent to the acting player.
  (Verified: `CoinFlipClient.handlePlayerTwoSit`/`handleSubmitBet`,
  `RockPaperScissorsClient` equivalents.)
- **`*.mode-switch-cashout-notice`** (Coin Flip/RPS) appears only when
  switching game mode will *automatically cash the player out first*; it
  describes a future/conditional consequence of clicking the button the
  player is currently looking at, not something that already happened.
  Preserve future/conditional tense — do not translate it as a past-tense
  confirmation. (Verified: `RockPaperScissorsClient` — the notice is only
  attached when `safeToAutoCashOut` is true, immediately before the
  mode-switch action, describing what clicking switch will do.)
- **Coin Flip and Rock Paper Scissors strings shared between PvP and PvE**
  must remain semantically valid in both contexts — e.g. a "your opponent"
  phrasing must work whether the opponent is another player or the dealer.
  Do not translate in a way that only makes sense for one mode.
- **`PvP`/`PvE` are protected literals** (§D, Class B) even in a locale that
  commonly uses a localized abbreviation for "player vs. player" (e.g.
  French `JcJ`/`JcE`). Do not substitute a localized abbreviation; keep the
  English initialism exactly as written. Spelled-out phrases like "Player vs
  Player" may still be translated.
- **"Max chain" is a streak/round-count cap, not a monetary cap.** Coin
  Flip/RPS `*-settings.edit-max-chain`/`max-chain-current` describe how many
  consecutive PvE rounds a win-streak may extend before it is forced to
  cash out — a count of rounds, never an amount of currency. Contrast with
  `*.max-pot-hit`, which *is* about hitting a payout ceiling.
- **`{game}` receives an arbitrary localized game name** at render time
  (`Server.localizedGameName`, driven by `game-options.*`), one of
  Blackjack/Roulette/Mines/Baccarat/Coin Flip/Rock Paper Scissors/Dragon
  Descent/Test Game (or the raw internal name as a fallback). In a
  gender/article-marking language, do not write surrounding grammar that
  assumes one fixed gender or article for whatever fills `{game}` — different
  game names may take different genders/articles in that locale.
- **Admin "chip size" means monetary denomination/value, not physical
  dimension.** `admin.prompt-chip-size`/`chip-size-updated*` configure
  `dealers.<name>.chip-sizes.sizeN`, an integer currency amount per chip
  slot — translate as "value"/"denomination," not "size" in the
  physical-dimension sense, where the target language would otherwise
  distinguish them. (Verified: `AdminMenu` stores the typed number directly
  as `chip-sizes.sizeN`, later read as `chipValue`.)
- **"Closed player" context (`blackjack.closed-during-turn` /
  `closed-before-turn` / `closed-during-insurance`)** refers to a
  reconnecting player who had closed their inventory (disconnected or
  exited the menu) while a specific timer was or wasn't running against
  them — the three keys are selected by which timer context applies at the
  moment they return, not by a generic "closed" concept. Preserve that
  distinction; do not collapse the three into one generic
  "you were away" message. (Verified:
  `BlackjackInventory.sendRideToResultMessage`.)
- **Blackjack "shoe"** (`blackjack.shoe-exhausted-refunded`) means the
  casino multi-deck card shoe cards are drawn from, not footwear or a
  generic single deck. Use the target language's established casino term
  for the card shoe.
- **Blackjack split-matching rules are two genuinely different game rules,**
  configurable per dealer (`dealers.<name>.splitting.matching`):
  `SAME_RANK` only allows splitting identical ranks (King-King); `SAME_VALUE`
  allows splitting any two ten-value cards (King-Queen, Ten-Jack) as well.
  `blackjack-settings.match-same-rank`/`match-same-value` and their
  descriptions must clearly distinguish these — a near-identical pair of
  labels risks a player picking the wrong rule. (Verified:
  `BlackjackSplitMatching` enum.)
- **`commands.player-only` checks sender type (console vs. player), not
  whether a player is currently inside a game.** It fires from
  `!(sender instanceof Player)` in `HelpCommand`/`CreateCommand`/etc. —
  translate as "this command can only be used by a player," not "can only
  be used in-game" or "while seated."
- **"Rebet" means repeat the immediately previous round's exact wager(s),**
  not a refund, a discount, or an arbitrary new wager. (Verified:
  `BaccaratClient.reapplyPreviousBets` re-applies the stored `previousBets`
  from the prior round.) The same concept and translation should be used
  everywhere rebet appears (Blackjack, Baccarat, Mines, Roulette).
- **Baccarat's "banker"/bank side is distinct from the physical
  dealer/croupier role.** `baccarat.dealer` labels the physical dealer
  skull item; `baccarat.banker` labels a separate betting-outcome slot for
  the banker side of the hand. Do not default the generic "dealer" glossary
  term onto `baccarat.banker` or vice versa. (Verified:
  `BaccaratClient` — separate `text("baccarat.dealer")` and
  `text("baccarat.banker")` calls on different inventory items.)
- **Dragon Descent "vines" is the Minecraft climbing-vine mechanic**
  (`Material.VINE`, `Sound.BLOCK_CAVE_VINES_STEP`), the game's safe-spot
  marker — not a false-friend "grapevine" translation. Use the target
  language's word for the climbing-plant/jungle-vine sense.
- **Payout/cash-out strings must preserve who receives money and whether
  payment is current, future, conditional, or already completed.** The
  `payout.context-*` family in particular distinguishes three different
  historical situations (disconnected mid-round and the game resolved while
  offline; server restarted before resolution and the bet was refunded;
  server restarted after resolution and the outcome was preserved) — do not
  collapse them into one generic "your bet was handled" message, and do not
  change a completed-past-tense payout into a future/conditional one or vice
  versa.

- **The overflow bank is a delivery buffer, not a second wallet or a bet.**
  `payout.bank-*`, `payout.wager-blocked`, `preferences.overflow.*` and
  `slots.payout-banked` all describe winnings the player has *already won*
  that could not physically fit in their inventory, so NCCasino is holding
  them until space exists. Three consequences for translation: the money is
  never described as at risk, lost, or still being gambled; "banked" here is
  storage, not a Baccarat banker (§C) and not a real-world bank account; and
  `payout.wager-blocked` states a precondition for playing again, not a
  punishment or an error in the player's conduct. `preferences.overflow.bank`
  vs. `drop` is a player choice between *holding* the excess and *dropping it
  on the ground nearby up to a server limit* -- "drop" is the Minecraft
  drop-item sense, and even DROP holds whatever exceeds the limit, so it must
  not be translated as discarding or losing anything. (Verified:
  `OverflowBankService.deliver`, `WagerGate.allowsWager`,
  `OverflowPreferenceToggle`.)
- **`preferences.overflow.server-controlled` / `server-controlled-notice`
  mean the administrator has overridden the choice, while the player's own
  saved choice is untouched and will apply again later.** Keep both halves:
  the override is current, and the personal setting survives it. Do not
  translate these as the player's setting having been reset or removed.
  (Verified: `OverflowPreferenceToggle.toggle` returns the stored choice
  unchanged while forced.)

- **Slots "variance" is a risk/volatility preset that never changes the
  return.** `slots-settings.variance*` and `slots.variance-steady|low|balanced|
  high|high_roller` select how a machine's payouts are *shaped* -- higher
  variance pays a winning line less often but with a much larger ceiling --
  while `theoreticalRtp` stays identical across every level at the same house
  edge. `variance-same-rtp` exists specifically to say so, so it must not be
  translated as though variance changed the payout percentage. `{variance}`
  receives an already-localized level name, so surrounding grammar must suit a
  noun phrase in that locale. `variance-hit-rate` is the chance a single active
  line pays *anything*, not the chance of winning the spin; `variance-top-line`
  is the biggest single-line multiplier; `variance-max-exposure` is the largest
  total payout at a per-line wager of 1 across the default line count -- a
  ceiling, not an expected or average win. (Verified: `SlotsVarianceStats`
  field docs, `SlotsMenu` variance lore block.)
- **The Slots house edge is typed into chat, and the parser accepts a decimal
  comma.** `slots-settings.house-edge-hint` was changed from a click-to-cycle
  control to a chat prompt, so a "click to cycle between {min} and {max}"
  translation is now wrong. `{min}`/`{max}` already arrive formatted with their
  own `%` sign (`SlotsMenu.formatPercent` -> `"%.2f%%"`), so do not add another.
  A locale may write its example with a decimal comma ("2,5 %"):
  `SlotsHouseEdgeInput.parse` replaces a comma with a point when no point is
  present, so the advice stays executable. (Verified:
  `SlotsHouseEdgeInput.parse`, `SlotsMenu.formatPercent`.)
- **`slots.music-paused` / `slots.music-playing` are glyph-only.** They name the
  Slots cabinet's rainbow housing, which is the shared play/pause control for
  the in-game jukebox, and their entire value is a colour code plus a music
  note. They are deliberately byte-identical in every locale; that is not
  source-language residue. zh_CN pins for this surface: variance 波动性,
  house edge 庄家优势, Slots machine 老虎机.

- **Slots chat keywords are parser literals.** `{overwrite}`, `{cancel}` and
  `{unlimited}` are filled with the exact words the player must type
  (`SlotsPromptValues.OVERWRITE`/`CANCEL`/`UNLIMITED`), and the literal `off`
  in `slots.prompt-big-win-multiplier`/`prompt-profit-target`/
  `prompt-loss-limit` is matched as typed (`SlotsPromptValues.OFF`). Keep
  `off` byte-exact and write the surrounding sentence so the inserted word
  reads as something to type, in every locale. (Verified:
  `SlotsPromptValues`, `SlotsMachine` prompt calls.)
- **The house-edge example must stay parseable.**
  `SlotsHouseEdgeInput.parse` strips only a *trailing* `%` and accepts a
  decimal comma, so "2,5%" and "2,5 %" work but a locale convention that puts
  the percent sign first (Turkish "%2,5") would be rejected. Write the example
  with the sign after the number even in such a locale.
- **`cards.suits.*` are only ever inserted into `cards.name`** (with
  `cards.ranks.*`), never shown alone, so a locale may put suits in the
  grammatical form that `cards.name` needs (e.g. a genitive plural).
  `blackjack.drew-card` receives a bare rank name. `{rank}` must still precede
  `{suit}` in `cards.name` (ordered-placeholder rule), so a locale whose
  natural order is suit-first uses a construction such as "{rank} ({suit})".
  (Verified: `Client` card naming, `BlackjackFrame`.)
- **`dragon-settings.columns`/`vines`/`floors` are only inserted into
  `dragon-settings.prompt-setting` and `prompt-setting-detailed`** as
  `{setting}` (`DragonDescentMenu.handleEditSetting`), so a case-marking
  locale may inflect them for that one slot. `{occupation}` likewise only
  fills `commands.finish-editing`.
- **`coin-flip.waiting-bet` / `rock-paper-scissors.waiting-bet` are only shown
  to the chair-two player,** under the chair-one "`{player}`'s turn" title,
  while chair one has not bet yet (`CoinFlipClient.handlePlayerTwoSit`,
  `resetPlayerTwoUI`). "Their bet" is therefore the opponent's bet from the
  viewer's side, so an "opponent" rendering is correct here.
- **`coin-flip.chain-win` / `rock-paper-scissors.chain-win` `{amount}` is the
  current compounded pot,** not the prize of the next win: the server
  compounds `betAmount` on the win, sends it with `CHAIN_WIN`
  (`CoinFlipServer.advanceChain`, `RockPaperScissorsServer`), and cashing out
  pays exactly that `betAmount`. It is what the player keeps by cashing out
  now and what the next flip/throw puts at stake, so "flip again for
  `{amount}`" must not be rendered as "win `{amount}` if you win again".
- **`slots-settings.variance-tradeoff` "fewer paying lines" means lines pay
  less often** (the hit rate falls), never that there are fewer paylines. In a
  locale whose payline term is itself "winning lines" (cs_CZ `výherní
  linie`, pl_PL `linie wygrywające`), phrase it as "lines win less often" so
  it cannot read as a smaller line count.
- **`blackjack.resplit-offer` confirms a re-split that already happened.**
  Despite the English "Split again!", `BlackjackInventory` sends it right
  after a hand has been split a second time (`wasResplit ?
  "blackjack.resplit-offer" : "blackjack.split-success"`); it is the
  re-split counterpart of `split-success` ("Hand split!"), not an
  instruction or an offer to split. Translate it as a completed action
  ("Hand split again!").
- **`betting.special-items-refused` tells a player why some of their
  item-currency stacks were skipped.** `CurrencyItemRules` refuses a stack
  with a custom or item name, lore, enchantments, custom model data or an
  item model, or durability damage ("damage" = a worn item, not harm to the
  player). Such stacks are neither counted nor taken; they stay in the
  player's inventory. It is sent once per player per server run
  (`CurrencyItemRules.NOTIFIED`). "Lore" is the item's extra description
  lines: use the locale's Minecraft word, or a plain "description".
- **`blackjack-settings.*hits-soft-17*` / `admin.hits-soft-17-lore-*` are the
  dealer's 17 rule, an admin setting.** "Soft 17" is the standard Blackjack
  term for a 17 that counts an Ace as 11 (Ace + 6); "hard 17" has no Ace
  counted as 11. Use the locale's established Blackjack terms for soft/hard
  hands, not a literal "soft". "Hits" means the dealer draws another card,
  "stands" means it stops. Off = stands on every 17; On = draws on soft 17,
  stands on hard 17 (`BlackjackRules.dealerShouldHit`). "17" is a game total:
  keep the number. In `admin.hits-soft-17-lore-*`, "Dealer:" names the
  physical dealer, not a Baccarat-style banker.
- **`coin-flip.seat-unavailable` / `rock-paper-scissors.seat-unavailable`
  label an empty, locked chair.** `CoinFlipClient` and
  `RockPaperScissorsClient` put it on chair 2 while that chair is empty,
  whenever chair 1 is free too (PvP) or the table has just been reset to
  PvP; chair 2 only opens after someone takes chair 1, which is why its
  lore is `sit-other-chair`. Translate "unavailable / not open yet", never
  "occupied" or "taken": in many languages "not free / not vacant"
  (`nije slobodno`, `ikke ledig`, `užimta`) reads as occupied.
- **`betting.inventory-full` fires for refunds as well as winnings.** It is
  sent from `Client.creditPlayer`/`Server.creditPlayer`, which also returns
  stakes (Baccarat refunds, undone bets, cancelled Coin Flip/RPS offers), so
  the dropped `{amount}` must be described neutrally ("it", "the items"), never
  as winnings.
- **Slots profile names accept letters of every script.**
  `SlotsProfileName` NFC-normalizes the name and then allows any
  `Character.isLetter`/`isDigit` code point plus space, `-` and `_`, so
  `slots.profile-name-illegal-characters` must say "letters" generically. Do
  not narrow it to Latin/alphanumeric characters (e.g. Japanese 英数字), which
  would wrongly tell players their own script is forbidden.
- **A placeholder directly followed by a letter fails validation**
  (`SyntaxTokens.introducedPlaceholderWordJoins`). Scripts written without
  spaces (zh_CN, ja_JP, th_TH) put a space after a placeholder that is followed
  by a letter, and agglutinative locales (fi_FI, tr_TR) must not attach case
  suffixes to a placeholder; restructure so the placeholder stays in its base
  form (e.g. a colon label or an apposition).
- **`mob-settings.none` / `admin.none` only fill the llama-decor and
  wolf-collar-colour slots.** Every call site is `getLlamaCarpetName` (after
  `decor-lore` / `current-decor-lore`) or the wolf collar value in
  `jockey-options.current` under `edit-collar-color` (`JockeyOptionsMenu`,
  `MobSelectionMenu`). In gendered languages, make "None" agree with the
  locale's decor and colour nouns (gl_ES `Ningunha` for `decoración` /
  `cor`), not with a generic masculine default.
- **`slots-settings.house-edge-prompt` / `house-edge-invalid` show a value
  the player will type.** `SlotsHouseEdgeInput.parse` accepts `2.5`, `2,5`
  (a comma is read as the decimal point when no `.` is present) and a
  trailing `%`, but not a leading one, so the example must stay typeable
  (`2,5%` or `2,5`) even in locales that write the sign first (eu_ES `% 2,5`,
  tr_TR `%2,5`); display-only percentages elsewhere may follow local style.
- **RTP labels must not read as a refund.** `slots.guide-machine-rtp` and
  `admin.slots-rtp-lore` label the machine's return-to-player rate. When the
  locale's label word shares a root with its refund wording (`refund-exit`,
  `*-refunded`, round-voided "returned") and carries no rate/percent word,
  append `(RTP)` (sl_SI `Povračilo igralcu (RTP)`, hr_HR/bs_BA `Povrat igraču
  (RTP)`, ca_ES `Retorn al jugador (RTP)`); a label that already says
  rate/percent (sv_SE `återbetalningsprocent`, tr_TR `geri ödeme oranı`) needs
  nothing more. Running sentences that mirror English "returns {rtp}"
  (`house-edge-current`, `house-edge-updated`) may keep the plain verb.
- **Vault is optional.** `admin.vault-missing` is sent only when an admin tries
  to switch a dealer to VAULT currency mode without Vault present, and
  `admin.install-vault` / `install-economy` / `standard-mode-fallback` sit on
  the disabled toggle while the dealer keeps the vanilla item currency
  (`AdminMenu.handleToggleCurrencyMode`, `updateCurrencyButtons`). Render "install
  Vault to use it with NCCasino", never "install Vault to use NCCasino", which
  would claim the plugin needs Vault.
- **`admin.currency-change-players` / `currency-change-confirm-title` settle
  games in the old currency.** An admin changing a dealer's currency mode or
  currency item while players are mid-game gets the chat line, then a Yes/No
  `ConfirmMenu` titled by the second key. On Yes the dealer's games end the way
  a server shutdown ends them: decided winnings are paid and stakes still on
  the table are refunded, in `{currency}` = the *old* currency (literal `Vault`
  or the item's display name, so keep it behind a colon label or a governing
  "currency" noun in inflecting locales). `{count}` is a number of players in
  label-colon form. "Dealer" is the physical dealer. (Verified:
  `AdminMenu.changeCurrency`/`confirmCurrencyChange`.) The title sits in a
  one-row inventory title: keep it within ~32 characters (CJK/Hangul count
  double; `LocalizationResourcesTest` enforces this). The matching chat lines
  are `payout.context-currency-change` (open stake refunded) and
  `payout.context-currency-change-committed` (result already decided, paid
  out in `{currency}` = the old currency); restarts and `/ncc reload` keep
  `context-server-restart` / `context-committed-result`
  (`PayoutMessages.duringCurrencyChange`).
- **`payout.context-left-mid-game` is not a disconnect.** The player was
  still online and closed the game window (e.g. Slots mid-spin) before the
  already-decided result was paid; the game was settled on their behalf and
  the paid/lost line follows. Never word it as a lost connection
  (`PayoutMessages.endedMidGameContext`).
- **`slots.spin-lore-breakdown` in RTL locales: keep an RTL word between
  `{wager}` and `×`.** `{wager}` renders as `1 emerald` in item mode, a digit
  followed by Latin text. In "per line {wager} × {lines} lines" order the
  client's bidi pass glues `× 5` onto `emerald`, and the line displays as
  "per-line 1 5 × emerald lines". The fa/ar/he/yi values use "bet {wager} per
  line × {lines} lines" instead. (Checked with `java.text.Bidi`.)
- **`dragon-descent.invalid-action-capitalized` differs from `invalid-action`
  only by English Title Case** (`DragonClient`). A script without letter case
  (Tamil, Thai, Devanagari, CJK, Georgian, Armenian) uses the same text for
  both keys; do not add emphasis such as `!` or all-caps (a Cyrillic all-caps
  rendering reads as shouting).
- **`coin-flip.max-chain-hit` / `rock-paper-scissors.max-chain-hit` count
  "`{rounds}` games"** in English (`CoinFlipServer`, `RockPaperScissorsServer`),
  so "games", "rounds" or a locale's counted-rounds label are all faithful; do
  not "correct" one into another.

This registry is not exhaustive. When a new ambiguous key is resolved via
Java inspection, add it here with the exact affected key family and a short
"verified: <file/method>" note, so the next translation pass does not have
to re-derive it.

- **Mob names must not borrow culturally or religiously significant
  figures.**
  - se_NO had labelled `mob-selection.illusioner` (a hostile Minecraft mob)
    with *noaidi*, the Sámi religious specialist. Use a neutral loan or a
    descriptive coinage.
  - Same family: `mob-selection.evoker`, `witch`, `illusioner`, `vindicator`.
- **Exclamations stay neutral.**
  - `roulette.hit-green` and similar EN interjections ("WOW!") must not
    become religious oaths (li_LI had *GOEDJEZUS!*).
  - Mild conventional minced forms are acceptable (vec_IT *OSTREGA!*).
- **Failure messages blame the system, not the admin.**
  - `admin.move-failed(-detailed)`, `mob-selection.save-failed`,
    `mob-selection.location-not-found`, `jockey-mob.change-failed` and
    `mob-settings.jockey-not-found` report what could not happen.
  - A first- or second-person "I/you failed" is a meaning error (mt_MT
    *Fallejt*).
- **`slots.auto-rule-profit` = stop once profit reaches the target.**
  - It is not "exceeds" (verified via its siblings
    `auto-profit-target-description` / `-set`; szl had *przekroczy*).
- **Baccarat odds labels are noun phrases.**
  - `baccarat.player-win-odds` / `banker-win-odds` label a bet type
    ("Banker Win - 0.95:1"), not an event that happened (ig_NG had used
    the past tense).
- **`dragon-settings.updated-detailed` / `blackjack-settings.updated-detailed`
  are a §K source defect.**
  - Every call site (`DragonDescentMenu`, `BlackjackMenu`, `BaccaratMenu`,
    `CoinFlipMenu`, `MinesMenu`, `RockPaperScissorsMenu`) passes an
    already-finished localized sentence (`text(settingUpdatedKey(…))` /
    `text(messageKey)`) as `{setting}`.
  - The result in every locale, English included, is "<finished sentence>
    to <value>."
  - Translate the template faithfully. Do not score the doubled sentence
    against a candidate; fix it in Java (pass a setting *name*, or use
    dedicated per-setting detailed keys).

## D. Protected-token classes

Protected material is not all the same kind of "do not touch." Classify it:

### Class A — byte-exact runtime syntax

Never altered, reordered, or paraphrased, in any locale:

- YAML keys and hierarchy
- Placeholders such as `{player}`, `{amount}`, `{seconds}`
- Minecraft legacy formatting codes such as `&a`, `&7`, `&c`, `&o`
- Executable commands/subcommands (`/ncc`, `create`, `list`, `delete`,
  `reload`)
- Parser sentinels such as the `-1` unlimited value
- Permission nodes, config keys, enum/material identifiers, and
  machine-readable paths/URLs where they occur as literal values

Preserve the **combined left-to-right sequence** of Class A tokens, not
merely each category's count — see §E for why frequency-only checks are
insufficient and how to self-check this.

### Class B — exact protected product/technical literals

Kept exactly as written, in every locale, even where a locale would
naturally have its own abbreviation:

- `NCCasino` / `NCCASINO`
- `Vault` / `VAULT`
- `PvP`
- `PvE`

### Class C — context-sensitive technical concepts

These **are** translated, but only correctly after understanding the
implementation/context behind them — a dictionary-literal translation is
often wrong. See §C (semantic context registry) for verified examples:

- Chip denomination/value
- "Max chain" (streak cap)
- Cash out / payout timing
- Blackjack shoe
- Baccarat banker vs. dealer
- RPS "throw"/action vs. generic "turn"
- Rebet (repeat previous wager)
- Split-matching rule pair (same-rank vs. same-value)
- Dragon Descent vine mechanic

### Class D — ordinary translatable prose

Normal linguistic freedom, subject to semantic fidelity (§C), locale voice,
and the glossary (§H). Notable sub-cases that are **not** blanket
do-not-translate items:

- Display-only "Unlimited" is translated naturally.
- `Dealer`, bet/wager terminology, `ON`/`OFF`, and ordinary UI labels are
  translated according to the locale glossary and voice.
- Spelled-out phrases such as "Player vs Player" are translated even though
  the abbreviations `PvP`/`PvE` (Class B) are not.
- Documentation metavariables such as `<name>` and `(page)` may be
  localized; the executable command tokens beside them (Class A) may not.
- Game names use the conventional target-language name when one exists;
  globally established names such as Blackjack may remain unchanged when
  that is normal local usage.

Keep placeholders and formatting tokens unchanged even when surrounding
grammar would tempt movement. Rewrite the prose around the fixed token
order, not the other way around.

## E. Mechanical self-check (make protected-token preservation mechanical, not just a promise)

`.\gradlew.bat localizationCheck` already validates coverage and enforces
**ordered** Class A placeholder/command/`-1`-sentinel matching as a hard
failure (not just token frequency). Minecraft color/format (`&`) codes are
checked too, but only as a frequency comparison surfaced as a non-fatal
warning for values already checked into `src/main/resources/lang` — full
order enforcement for `&` codes is a hard failure in
`localizationCandidateCheck` for newly reviewed candidate content, not on
existing hand-edited production catalog values.
See the tooling notes
in `README.md` for the exact current scope. Do not rely on
`localizationCheck` alone to prove `&`-code interleaving correctness for a
hand-edited catalog value; also do this by hand for every changed value:

1. **List Class A tokens in order** for the English source and for your
   translated value (placeholders and `&`-codes together, left to right).
2. **Compare the two ordered lists**, not just their counts. A translation
   that has the right *number* of `&o` codes but in the wrong position, or
   that has the right placeholders but reordered relative to a
   formatting-code bracket around them, still fails this check even though
   a naive frequency count would pass it.
3. **Watch formatting-token pairs/brackets around a placeholder
   specifically.** If a source contains a bracket like:

   ```
   &o{player}&o's turn
   ```

   the translation must keep *both* `&o` tokens, even if the placeholder
   moves grammatically (e.g. to the end of the sentence). It is easy to
   drop the closing token when restructuring a sentence around a moved
   placeholder — this exact pattern has caused a real, cross-locale defect
   in this catalog before. Preserving the *count* of `&o` independently of
   *where* it sits is not sufficient; the pairing has to make sense too.
4. **Grep your own changed values for Class B literals** that appear in the
   English source (`NCCasino`, `Vault`, `PvP`, `PvE`) and confirm they still
   appear verbatim, unmodified, uninitialismed, in the translation.
5. **Confirm the `-1` sentinel and `/ncc <subcommand>` tokens** are present
   verbatim wherever the English source has them.

Locale-specific mechanical checks:

- lo_LA: missing final punctuation is the norm, not a dropped-clause signal.
- kn_IN: ZWNJ (U+200C) between a loanword and a suffix is standard.
- haw_US: check the ʻokina code point (U+02BB) mechanically. Visually similar
  substitutes (U+2018, U+0027) are defects.

## F. Source-language residue detection

A structurally valid translation can still be wrong in the worst possible
way: literally the wrong language. Before finishing any translation work
(delta, refinement, or benchmark), scan changed/generated target values for
source-language (English) residue. Treat a hit as a review gate, not
automatic proof of a defect — legitimate English may remain for protected
brands, commands, technical literals, conventional game names, or other
explicitly allowed terms (§D).

Useful detection signals, in roughly increasing order of confidence:

- The target value is byte-identical (or near-identical) to the English
  source, and the source is more than a couple of words.
- A long identical substring appears in both source and target.
- Multiple common English function words appear in the target
  (e.g. "the," "and," "of," "use," "command" showing up untranslated in a
  non-English value).
- An otherwise-translated sentence has one embedded, obviously-untranslated
  English clause or phrase.
- An unusually high ratio of source-language tokens to total tokens in an
  otherwise target-language value.

This has already caught a real defect: a full-catalog regeneration once left
~215 of 871 keys with untranslated English fragments in one locale, entirely
missed by structural validation because the values were still valid strings
— just wrong-language ones. Do not skip this check because
`localizationCheck` passed.

If the repository's localization tooling can run this deterministically
(see `README.md`), prefer that over a purely manual pass — but a manual
scan is still required wherever the tool doesn't cover the exact case.

- `blackjack.round-summary-hand-blackjack` byte-identical to English
  (`&aHand {number}: Blackjack! +{amount}`) is legitimate where *Hand* is the
  native word: lb_LU, nds_DE, li_LI (and the existing de_DE, nl_NL). The
  residue warning on it is advisory only.

## G. Preserve instruction/action-location clauses

Operational clauses are meaning-bearing, not decorative filler, even when
they make a UI string longer. Do not drop them for concision. Examples:

- "in chat" (tells the player *where* to type a value, not just *what*)
- "at your location"
- "after the round"
- "before betting closes"
- other phrases telling the player where, when, or how to act

Dropping one of these is a semantic defect (§L, Tier 1), not a minor style
difference — a player told "type a new value" without "in chat" may not
know where to type it at all.

## H. Working glossary

Use these as defaults unless code context (§C) clearly changes the concept.
Extend this table when a reviewed decision is made so later delta
translations do not re-litigate terminology. A pin here applies **catalog
wide** — gameplay strings, admin/configuration menus, commands, errors,
lore, and help text alike. Do not let one section of a catalog fall back to
a different or untranslated term for the same concept just because it is
far from the original example that established the pin.

| Concept | de_DE | es_ES | fr_FR | pt_BR | nl_NL | fi_FI | ja_JP | ru_RU | th_TH | tr_TR | vi_VN |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | Dealer | crupier | croupier | crupiê | dealer | jakaja | ディーラー | дилер | ดีลเลอร์ | krupiye | người chia bài |
| Baccarat banker/bank side | *(distinct from dealer — record locale decision when made)* | *(distinct from dealer — record locale decision when made)* | *(distinct from dealer — record locale decision when made)* | *(distinct from dealer — record locale decision when made)* | Bank (Speler / Bank) | Pankkiiri (Pelaaja / Pankkiiri) | バンカー (プレイヤー / バンカー) | Банкир (Игрок / Банкир) | แบงเกอร์ (ผู้เล่น / แบงเกอร์) | Banker (Oyuncu / Banker) | Nhà Cái (Nhà Con / Nhà Cái) |
| bet / wager amount | Einsatz | apuesta | mise | aposta | inzet | panos | ベット (ベット額) | ставка | เดิมพัน | bahis | cược (mức cược) |
| all in | alles setzen | apostar todo | tout miser | apostar tudo | alles inzetten | kaikki peliin | オールイン | ва-банк | ออลอิน | hepsini yatır | tất tay |
| rebet (repeat previous wager) | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | inzet herhalen | toista panos | リベット | повтор ставки | เดิมพันซ้ำ | bahis tekrarı | cược lại |
| chip denomination/value | *(pin when first reviewed — not a physical-size word)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | fichewaarde | pelimerkin arvo | チップの額面 | номинал фишки | มูลค่าชิป | fiş değeri | mệnh giá chip |
| win streak / chain (PvE) | *(pin when first reviewed — a round count, not a payout)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | winreeks (max. rondes winreeks) | voittoputki (voittoputken enimmäiskierrokset) | 連勝 (最大連勝ラウンド数) | серия побед (макс. раундов в серии) | ชนะติดต่อกัน (จำนวนรอบชนะติดต่อกันสูงสุด) | galibiyet serisi (maks. seri eli) | chuỗi thắng (số ván chuỗi thắng tối đa) |
| cash out / payout | *(pin when first reviewed — preserve current/future/conditional tense per key)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | incasseren / uitbetaling | kotiuttaa / voitonmaksu | キャッシュアウト / 配当 | забрать выигрыш / выплата | เก็บเงินรางวัล / จ่ายเงินรางวัล | kazancı al / ödeme | nhận thưởng / trả thưởng |
| Blackjack: shoe | *(pin when first reviewed — the card shoe, not footwear)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | kaartenschoen | korttikenkä | シュー | шуз | กล่องแจกไพ่ | kart kutusu | hộp chia bài |
| Blackjack: hit | Karte ziehen | pedir | tirer | pedir carta | kaart (nemen) | ota kortti | ヒット | взять карту | จั่วไพ่ | kart çek | rút bài |
| Blackjack: stand | halten | plantarse | rester | parar | passen | jää | スタンド | хватит (остановиться) | หยุด | dur | dừng |
| Blackjack: split | teilen | dividir | séparer | dividir | splitsen | jaa käsi (käden jakaminen) | スプリット | разделить | แยกไพ่ | böl | tách bài |
| Blackjack: insurance | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | verzekering | vakuutus | インシュランス | страховка | ประกัน | sigorta | bảo hiểm |
| Blackjack: same-rank vs. same-value split rule | *(pin distinctly — two different rules, do not use near-identical labels)* | *(pin distinctly)* | *(pin distinctly)* | *(pin distinctly)* | gelijke rang / gelijke waarde | vain parit / sama pistearvo | 同じランク / 同じ点数 | одинаковый ранг / одинаковые очки | หน้าไพ่เดียวกัน / แต้มเท่ากัน | yalnızca çift / aynı puan | cùng quân / cùng điểm |
| RPS: throw/action (not generic "turn") | Wurf | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | keuze (kiezen) | valinta (valita) | 手 (出す手) | жест | ออกมือ (มือที่ออก) | seçim | lựa chọn (ra tay) |
| Dragon Descent: vine mechanic | *(pin when first reviewed — climbing-vine sense)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | klimranken | köynnökset | ツタ | лианы | เถาวัลย์ | sarmaşık | dây leo |
| ON/OFF display state | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | *(pin when first reviewed)* | AAN / UIT | PÄÄLLÄ / POIS | オン / オフ | ВКЛ / ВЫКЛ | เปิด / ปิด | AÇIK / KAPALI | BẬT / TẮT |
| Slots: variance (risk preset, not the RTP) | Varianz | varianza | variance | variância | variantie | varianssi | ボラティリティ | волатильность | ความผันผวน | oynaklık | độ biến động |
| Slots: house edge | Hausvorteil | ventaja de la casa | avantage de la maison | vantagem da casa | huisvoordeel | talon etu | ハウスエッジ | преимущество казино | ความได้เปรียบของคาสิโน | kasa avantajı | lợi thế nhà cái |
| Slots: return/RTP verb | zahlt zurück | devuelve | redistribue | devolve | keert uit (uitbetalingspercentage) | palauttaa (palautusprosentti) | 還元率 | возвращает (процент возврата) | จ่ายคืน (อัตราการจ่ายคืน) | geri öder (geri ödeme oranı) | hoàn trả (tỷ lệ hoàn trả) |
| seat | Sitz | asiento | siège | assento | plaats | paikka | 席 | место | ที่นั่ง | koltuk | chỗ ngồi |
| banked winnings (overflow bank) | verwahrte Gewinne | ganancias guardadas | gains conservés | ganhos guardados | bewaarde winst | säilytetyt voitot | 保管中の配当 | отложенные выигрыши | เงินรางวัลที่เก็บไว้ | saklanan kazançlar | tiền thưởng đang giữ |
| overflow: hold vs. drop nearby | aufbewahren / fallen lassen | guardar / soltar | garder / lâcher | guardar / largar | bewaren / laten vallen | säilytä / pudota lähelle | 保管 / 近くにドロップ | хранить / выложить рядом | เก็บไว้ / ดรอปไว้ใกล้ๆ | sakla / yakına düşür | giữ lại / thả ở gần |

Continuation of the table above for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued) | ko_KR | pl_PL | it_IT | id_ID | zh_TW | uk_UA | cs_CZ | sv_SE |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | 딜러 | krupier | croupier | bandar | 荷官 | круп'є | krupiér | croupier |
| Baccarat banker/bank side | 뱅커 (플레이어 / 뱅커) | Bankier (Gracz / Bankier) | Banco (Giocatore / Banco) | Bankir (Pemain / Bankir) | 莊家（閒家 / 莊家） | Банкір (Гравець / Банкір; game: Бакара) | Bankéř (Hráč / Bankéř) | Bank (Spelare / Bank) |
| bet / wager amount | 베팅 (베팅액) | zakład (stawka) | puntata | taruhan (nilai taruhan) | 下注（下注金額） | ставка | sázka (výše sázky) | insats |
| all in | 올인 | va banque | punta tutto | pertaruhkan semua | 全押 | ва-банк | vsadit vše | satsa allt |
| rebet (repeat previous wager) | 재베팅 | ponawianie zakładu (ponowiono zakład) | ripeti puntata (ripetizione) | taruhan ulang | 重複下注 | повтор ставки | opakování sázky | upprepa insats |
| chip denomination/value | 칩 금액 | nominał żetonu | valore della fiche | nilai keping | 籌碼面額 | номінал фішки | hodnota žetonu | markervalör |
| win streak / chain (PvE) | 연승 (최대 연승 라운드) | seria zwycięstw (maks. liczba rund serii) | serie di vittorie (round massimi della serie) | beruntun (ronde beruntun maksimum) | 連勝（最大連勝回合數） | серія перемог (макс. кількість раундів серії) | série výher (max. počet kol série) | vinstsvit (max antal rundor i vinstsvit) |
| cash out / payout | 캐시아웃 / 지급 (당첨금) | wypłać / wypłata | incassa / vincita, pagamento | cairkan / pembayaran | 兌現 / 派彩 | забрати виграш / виплата | vybrat výhru / výplata | ta ut / utbetalning |
| Blackjack: shoe | 슈 | sabot | sabot | kotak kartu | 牌靴 | сабо | sabot | kortsko |
| Blackjack: hit | 히트 | Dobierz | Carta | Ambil | 要牌 | Ще карту | Karta | Kort |
| Blackjack: stand | 스탠드 | Pas (pasujesz) | Stai | Tahan (memilih Tahan) | 停牌 | Досить | Stát | Stanna |
| Blackjack: split | 스플릿 | Rozdziel (rozdzielanie) | Dividi (divisione) | Pisah | 分牌 | Розділити | Rozdělit | Dela |
| Blackjack: insurance | 인슈어런스 | ubezpieczenie | assicurazione | asuransi | 保險 | страховка | pojištění | försäkring |
| Blackjack: same-rank vs. same-value split rule | 같은 랭크 / 같은 점수 | Ta sama ranga / Ta sama wartość | Stesso rango / Stesso valore | Peringkat Sama / Nilai Sama | 相同牌面 / 相同點數 | Однаковий ранг / Однакове значення | Stejné označení / Stejná bodová hodnota | Samma valör / Samma poängvärde |
| RPS: throw/action (not generic "turn") | 낼 손 (내다) | zagranie (zatwierdź zagranie) | mossa | pilihan (kunci pilihan) | 出拳 | жест | volba | val (låsa ditt val) |
| Dragon Descent: vine mechanic | 덩굴 | pnącza | rampicanti | tanaman rambat | 藤蔓 | ліани | liány | klängväxter |
| ON/OFF display state | 켜짐 / 꺼짐 | WŁ. / WYŁ. | ATTIVATA / DISATTIVATA (Attivato / Disattivato; Sì / No where one value fills labels of both genders) | AKTIF / NONAKTIF | 開啟 / 關閉 | УВІМК. / ВИМК. | ZAP. / VYP. | PÅ / AV |
| Slots: variance (risk preset, not the RTP) | 변동성 | zmienność | volatilità | volatilitas | 波動度 | волатильність | volatilita | volatilitet |
| Slots: house edge | 하우스 엣지 | przewaga kasyna | vantaggio della casa | keunggulan kasino | 賭場優勢 | перевага казино | výhoda kasina | husets fördel |
| Slots: return/RTP verb | 환수율 (돌려받다) | zwrot (zwrot dla gracza) | ritorno al giocatore | pengembalian ke pemain | 返還率（玩家返還率） | повернення гравцеві | návratnost | återbetalningsprocent (återbetalning till spelaren) |
| seat | 자리 | miejsce (krzesło = chair) | posto (sedia = chair) | kursi | 座位（椅子 = chair） | місце (стілець = chair) | místo (židle = chair) | plats (stol = chair) |
| banked winnings (overflow bank) | 보관 중인 당첨금 | przechowywane wygrane | vincite custodite | kemenangan yang disimpan | 暫存獎金 | збережені виграші | uschované výhry | sparade vinster |
| overflow: hold vs. drop nearby | 보관해 두기 / 근처에 떨어뜨리기 | Przechowaj dla mnie / Upuść obok | Tienile da parte / Falle cadere vicino | Simpan Untukku / Jatuhkan di Dekatku | 替我保管 / 掉落在附近 | Зберегти для мене / Скинути поруч | Uschovat pro mě / Upustit poblíž | Spara åt mig / Släpp i närheten |

Second continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 2) | hu_HU | ro_RO | pt_PT | da_DK | nb_NO | el_GR | sk_SK | bg_BG |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | osztó | crupier | croupier | dealer | dealer | ντίλερ | krupiér | крупие |
| Baccarat banker/bank side | Bankár (Játékos / Bankár) | Bancher (Jucător / Bancher) | Banca (Jogador / Banca) | Bank (Spiller / Bank) | Bank (Spiller / Bank) | Τράπεζα (Παίκτης / Τράπεζα) | Bankár (Hráč / Bankár) | Банкер (Играч / Банкер) |
| bet / wager amount | tét | pariu (miză = suma) | aposta | indsats | innsats | στοίχημα | stávka | залог |
| all in | mindent bele | Mizează tot | Apostar tudo | All-in | All-in | Πόνταρε τα πάντα | Vsadiť všetko | Заложи всичко |
| rebet (repeat previous wager) | tét ismétlése | Repetă pariul | Repetir aposta | Gentag indsats | Gjenta innsats | Επανάληψη στοιχήματος | Opakovať stávku | Повторен залог |
| chip denomination/value | zsetoncímlet | valoarea jetonului | valor da ficha | jetonværdi | sjetongverdi | αξία μάρκας | hodnota žetónu | стойност на чипа |
| win streak / chain (PvE) | győzelmi sorozat (sorozat max. körszáma) | serie de victorii (număr maxim de runde în serie) | série de vitórias (máximo de rondas em série) | sejrsstime (maks. antal runder i træk) | seiersrekke (maks antall runder på rad) | σερί νικών (μέγιστοι συνεχόμενοι γύροι) | séria výhier (max. počet kôl v sérii) | серия от победи (макс. брой рундове в серия) |
| cash out / payout | nyeremény felvétele / kifizetés | Încasează / plată | Retirar / pagamento | Indkasser / udbetaling | Ta ut / utbetaling | Εξαργύρωση / πληρωμή | Vybrať výhru / výplata | Вземи печалбата / изплащане |
| Blackjack: shoe | kártyaadagoló | sabot | sapato | kortskoen | kortskoen | σαμπό | sabot | кутията с тестетата |
| Blackjack: hit | Lap | Carte | Pedir carta | Træk kort | Trekk kort | Κάρτα | Karta | Карта |
| Blackjack: stand | Megállok | Stai | Ficar | Stå | Stå | Μένω | Stáť | Стоп |
| Blackjack: split | Szétválasztás | Împarte | Dividir | Del | Splitt | Διαχωρισμός | Rozdeliť | Раздели |
| Blackjack: insurance | biztosítás | asigurare | seguro | forsikring | forsikring | ασφάλεια | poistenie | застраховка |
| Blackjack: same-rank vs. same-value split rule | Azonos rang / Azonos pontérték | Același rang / Aceeași valoare | Mesma carta / Mesmo valor | Samme rang / Samme værdi | Samme valør / Samme verdi | Ίδιο φύλλο / Ίδια αξία | Rovnaká hodnosť / Rovnaká hodnota | Еднакъв ранг / Еднаква стойност |
| RPS: throw/action (not generic "turn") | választás | alegere | jogada | træk | trekk | κίνηση | ťah | избор |
| Dragon Descent: vine mechanic | inda | liană | trepadeira | slyngplante | klatreplante | αναρριχητικό φυτό | liana | лиана |
| ON/OFF display state | BE / KI | PORNIT / OPRIT | LIGADO / DESLIGADO | TIL / FRA | PÅ / AV | ΕΝΕΡΓΗ / ΑΝΕΝΕΡΓΗ (Ενεργό / Ανενεργό) | ZAPNUTÉ / VYPNUTÉ | ВКЛЮЧЕН / ИЗКЛЮЧЕН |
| Slots: variance (risk preset, not the RTP) | volatilitás | volatilitate | volatilidade | volatilitet | volatilitet | μεταβλητότητα | volatilita | волатилност |
| Slots: house edge | házelőny | avantajul casei | vantagem da casa | husets fordel | husets fordel | πλεονέκτημα του καζίνο | výhoda kasína | предимство на казиното |
| Slots: return/RTP verb | visszafizetési arány | rata de returnare (către jucător) | retorno ao jogador | tilbagebetaling til spilleren | tilbakebetaling til spilleren | ποσοστό επιστροφής στον παίκτη | návratnosť pre hráča | възвръщаемост за играча |
| seat | hely (szék = chair) | loc (scaun = chair) | lugar (cadeira = chair) | plads (stol = chair) | plass (stol = chair) | θέση (καρέκλα = chair) | miesto (stolička = chair) | място (стол = chair) |
| banked winnings (overflow bank) | tárolt nyeremények | câștiguri păstrate | ganhos guardados | gemte gevinster | lagrede gevinster | φυλαγμένα κέρδη | uschované výhry | запазени печалби |
| overflow: hold vs. drop nearby | Őrizd meg nekem / Leejtés a közelben | Păstrează-le pentru mine / Lasă-le pe jos lângă mine | Guardar para mim / Largar aqui perto | Gem dem til mig / Læg dem på jorden i nærheden | Ta vare på dem for meg / Legg dem på bakken i nærheten | Κράτα τα για μένα / Άφησέ τα στο έδαφος κοντά μου | Uschovať pre mňa / Položiť na zem nablízku | Пази ги за мен / Остави ги на земята наблизо |

Third continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 3) | es_MX | hr_HR | sl_SI | sr_RS | lt_LT | lv_LV | et_EE | ca_ES |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | crupier | djelitelj | delivec | делилац | dalytojas | dīleris | diiler | crupier |
| Baccarat banker/bank side | Banca (Jugador / Banca) | Bankar (Igrač / Bankar) | Bankir (Igralec / Bankir) | Банкар (Играч / Банкар) | Bankininkas (Žaidėjas / Bankininkas) | Baņķieris (Spēlētājs / Baņķieris) | Pankur (Mängija / Pankur) | Banca (Jugador / Banca) |
| bet / wager amount | apuesta | ulog (oklada = placed bet) | vložek (stava = placed bet) | улог (опклада = placed bet) | statymas (atlikti statymą = place a bet) | likme | panus | aposta |
| all in | Apostar todo | Uloži sve | Stavi vse | Уложи све | Statyti viską | Likt visu | Pane kõik | Apostar-ho tot |
| rebet (repeat previous wager) | Repetir apuesta | Ponovi ulog | Ponovi stavo | Понови улог | Kartoti statymą | Atkārtot likmi | Korda panust | Repetir aposta |
| chip denomination/value | valor de la ficha | vrijednost žetona | vrednost žetona | вредност жетона | žetono vertė | žetona vērtība | žetooni väärtus | valor de la fitxa |
| win streak / chain (PvE) | racha (máx. de rondas en racha) | serija pobjeda (najveći broj rundi u seriji) | niz zmag (največ krogov v nizu) | низ победа (највећи број рунди у низу) | pergalių serija (didžiausias raundų skaičius serijoje) | uzvaru sērija (maksimālais raundu skaits sērijā) | võiduseeria (seeria maksimaalne voorude arv) | ratxa (màxim de rondes en ratxa) |
| cash out / payout | Cobrar / pago | Podigni dobitak / isplata | Unovči / izplačilo | Подигни добитак / исплата | Atsiimti / išmoka | Paņemt laimestu / izmaksa | Võta võit välja / väljamakse | Cobra / pagament |
| Blackjack: shoe | zapato | kutija za dijeljenje | delilnik kart | кутија за дељење | kortų dėžė | kāršu kaste | kaardikast | sabata |
| Blackjack: hit | Pedir | Karta | Karta | Карта | Imti | Ņemt | Võta | Demana |
| Blackjack: stand | Plantarse | Stani | Stoj | Стој | Sustoti | Pietiek | Jää | Planta't |
| Blackjack: split | Dividir | Podijeli | Razdeli | Подели | Skaidyti | Sadalīt | Jaga | Divideix |
| Blackjack: insurance | seguro | osiguranje | zavarovanje | осигурање | draudimas | apdrošināšana | kindlustus | assegurança |
| Blackjack: same-rank vs. same-value split rule | Mismo rango / Mismo valor | Isti rang / Ista vrijednost | Enak rang / Enaka vrednost | Исти ранг / Иста вредност | Tas pats rangas / Ta pati vertė | Vienāds rangs / Vienāda vērtība | Sama aste / Sama väärtus | Mateix rang / Mateix valor |
| RPS: throw/action (not generic "turn") | jugada | izbor | izbira | избор | pasirinkimas | izvēle | valik | jugada |
| Dragon Descent: vine mechanic | enredadera | puzavica | plezalka | пузавица | vijoklis | vīteņaugs | vääd | liana |
| ON/OFF display state | ACTIVADO / DESACTIVADO | UKLJUČENO / ISKLJUČENO | VKLOPLJENO / IZKLOPLJENO | УКЉУЧЕНО / ИСКЉУЧЕНО | ĮJUNGTA / IŠJUNGTA | IESLĒGTS / IZSLĒGTS | SEES / VÄLJAS | ACTIVAT / DESACTIVAT |
| Slots: variance (risk preset, not the RTP) | volatilidad | volatilnost | volatilnost | волатилност | volatilumas | volatilitāte | volatiilsus | volatilitat |
| Slots: house edge | ventaja de la casa | prednost kuće | prednost igralnice | предност куће | kazino pranašumas | kazino priekšrocība | kasiino eelis | avantatge de la casa |
| Slots: return/RTP verb | retorno al jugador | povrat igraču | povračilo igralcu | повраћај играчу | grąža žaidėjui | atdeve spēlētājam | tagastus mängijale | retorn al jugador |
| seat | lugar (silla = chair) | mjesto (stolica = chair) | mesto (stol = chair) | место (столица = chair) | vieta (kėdė = chair) | vieta (krēsls = chair) | koht (tool = chair) | seient (cadira = chair) |
| banked winnings (overflow bank) | ganancias guardadas | sačuvani dobici | shranjeni dobitki | сачувани добици | išsaugoti laimėjimai | saglabātie laimesti | hoiustatud võidud | guanys guardats |
| overflow: hold vs. drop nearby | Guárdalas por mí / Suéltalas cerca | Čuvaj ih za mene / Ostavi ih na tlu u blizini | Shrani jih zame / Odvrzi jih na tla v bližini | Чувај их за мене / Остави их на тлу у близини | Saugoti juos man / Padėti juos ant žemės šalia | Glabāt drošībā / Nolikt tos uz zemes tuvumā | Hoia neid minu jaoks / Pane need lähedale maha | Guarda'ls per a mi / Deixa'ls a terra a prop |

Fourth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 4) | ms_MY | fil_PH | gl_ES | af_ZA | be_BY | hi_IN |
| --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | pengendali | dealer | crupier | kroepier | крупье | डीलर |
| Baccarat banker/bank side | Jurubank (Pemain / Jurubank) | Bangkero (Manlalaro / Bangkero) | Banca (Xogador / Banca) | Bankier (Speler / Bankier) | Банкір (Гулец / Банкір) | बैंकर (प्लेयर / बैंकर) |
| bet / wager amount | taruhan | taya | aposta | weddenskap (inset = amount) | стаўка | दांव |
| all in | Pertaruhkan Semua | Itaya Lahat | Apostalo todo | Alles in | Ва-банк | सब दांव पर |
| rebet (repeat previous wager) | Ulang Taruhan | Ulitin ang Taya | Repetir aposta | Herhaal weddenskap | паўтор стаўкі | दांव दोहराना |
| chip denomination/value | nilai cip | halaga ng chip | valor da ficha | skyfiewaarde | намінал фішкі | चिप का मूल्य |
| win streak / chain (PvE) | berturut-turut (had pusingan berturut-turut) | sunod-sunod na panalo (max na sunod-sunod na round) | racha (máximo de roldas en racha) | wenreeks (maksimum reeksrondes) | серыя перамог (макс. колькасць раўндаў серыі) | लगातार जीत (लगातार जीत के अधिकतम राउंड) |
| cash out / payout | Tunaikan / bayaran | Kunin ang Panalo / bayad | Cobrar / pagamento | Betaal uit / uitbetaling | забраць выйгрыш / выплата | कैश आउट / भुगतान |
| Blackjack: shoe | kotak kad | shoe | zapata | kaartskoen | шуз | कार्ड शू |
| Blackjack: hit | Ambil | Kumuha | Pedir | Trek | Яшчэ карту | कार्ड लें |
| Blackjack: stand | Berhenti | Tumigil | Plantarse | Staan | Хопіць | रुकें |
| Blackjack: split | Pisah | Hatiin | Dividir | Verdeel | Падзяліць | बाँटें |
| Blackjack: insurance | insurans | insurance | seguro | versekering | страхоўка | बीमा |
| Blackjack: same-rank vs. same-value split rule | Pangkat Sama / Nilai Sama | Parehong Ranggo / Parehong Halaga | Mesmo rango / Mesmo valor | Dieselfde rang / Dieselfde waarde | Аднолькавы ранг / Аднолькавая вартасць | एक ही रैंक / एक ही मूल्य |
| RPS: throw/action (not generic "turn") | pilihan | tira | xogada | keuse | жэст | चाल |
| Dragon Descent: vine mechanic | tumbuhan menjalar | baging | enredadeira | rankplant | ліяна | बेल |
| ON/OFF display state | HIDUP / MATI | NAKA-ON / NAKA-OFF | ACTIVADO / DESACTIVADO | AAN / AF | УКЛ. / ВЫКЛ. | चालू / बंद |
| Slots: variance (risk preset, not the RTP) | volatiliti | volatility | volatilidade | wisselvalligheid | валацільнасць | अस्थिरता |
| Slots: house edge | kelebihan kasino | kalamangan ng casino | vantaxe da casa | huisvoordeel | перавага казіно | कैसीनो का लाभ |
| Slots: return/RTP verb | pulangan kepada pemain | balik sa manlalaro | retorno ao xogador | terugbetaling aan speler | вяртанне гульцу | खिलाड़ी को वापसी |
| seat | tempat duduk (kerusi = chair) | upuan | asento | sitplek (stoel = chair) | месца (крэсла = chair) | सीट (कुर्सी = chair) |
| banked winnings (overflow bank) | kemenangan simpanan | nakatabing panalo | gañancias gardadas | bewaarde winste | захаваныя выйгрышы | सहेजी गई जीत |
| overflow: hold vs. drop nearby | Simpan Untuk Saya / Jatuhkan Berdekatan | Itabi Para Sa Akin / Ihulog sa Malapit | Gárdamas / Déixaas no chan, preto de min | Hou dit vir my / Los dit naby op die grond | Захаваць для мяне / Скінуць побач | मेरे लिए रखें / पास में गिरा दें |

Fifth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 5) | mk_MK | az_AZ | eu_ES | sq_AL | is_IS | kk_KZ | ka_GE | cy_GB |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | дилер | diler | krupierra | krupieri | gjafari | дилер | დილერი | deliwr |
| Baccarat banker/bank side | Банкар (Играч / Банкар) | Bankir (Oyunçu / Bankir) | Bankaria (Jokalaria / Bankaria) | Bankieri (Lojtari / Bankieri) | Banki (Leikmaður / Banki) | Банкир (Ойыншы / Банкир) | ბანკირი (მოთამაშე / ბანკირი) | Banciwr (Chwaraewr / Banciwr) |
| bet / wager amount | облог | mərc | apustua | bast | veðmál | бәс | ფსონი | bet |
| all in | Ва-банк | Hamısını qoy | Dena jokoan | Gjithçka në lojë | Allt undir | Барын тігу | ყველაფრის დადება | Betio'r Cyfan |
| rebet (repeat previous wager) | Повтор на облог | Mərci təkrarla | Errepikatu apustua | Përsërit bastin | Endurtaka veðmál | Бәсті қайталау | ფსონის გამეორება | Ailadrodd bet |
| chip denomination/value | вредност на жетонот | fişkanın dəyəri | fitxaren balioa | vlera e fishës | virði spilapenings | фишка құны | ფიშკის ღირებულება | gwerth sglodyn |
| win streak / chain (PvE) | низа победи (макс. број рунди во низа) | qələbə seriyası (seriyada maks. raund) | garaipen-bolada (boladako gehieneko txandak) | seri fitoresh (raundet maksimale në seri) | hrina (hámarksumferðir hrinu) | серия (сериядағы ең көп раунд) | სერია (სერიის მაქსიმალური რაუნდები) | cyfres (uchafswm rowndiau cyfres) |
| cash out / payout | Подигни добивка / исплата | Uduşu götür / ödəniş | Kobratu / ordainketa | Tërhiq fitimin / pagesë | Innleysa / útborgun | Ұтысты алу / төлем | მოგების აღება / გადახდა | Casglu enillion / taliad |
| Blackjack: shoe | кутија со карти | kart qutusu | karta-kutxa | kutia e letrave | stokkahólf | карта қорабы | კარტის ყუთი | blwch cardiau |
| Blackjack: hit | Карта | Kart al | Eskatu | Letër | Spil | Карта алу | კარტის აღება | Cymryd Cerdyn |
| Blackjack: stand | Доста | Dayan | Plantatu | Ndal | Standa | Тоқтау | გაჩერება | Aros |
| Blackjack: split | Подели | Böl | Banatu | Ndaj | Skipta | Бөлу | გაყოფა | Hollti |
| Blackjack: insurance | осигурување | sığorta | asegurua | sigurim | trygging | сақтандыру | დაზღვევა | yswiriant |
| Blackjack: same-rank vs. same-value split rule | Ист ранг / Иста вредност | Eyni rütbə / Eyni dəyər | Maila bera / Balio bera | I njëjti rang / E njëjta vlerë | Sama tegund / Sama virði | Бірдей дәреже / Бірдей құн | ერთნაირი რანგი / ერთნაირი ღირებულება | Yr Un Safle / Yr Un Gwerth |
| RPS: throw/action (not generic "turn") | потег | seçim | jokaldia | lëvizje | val | жүріс | სვლა | tafliad |
| Dragon Descent: vine mechanic | лијана | sarmaşıq | liana | lianë | klifurjurt | шырмауық | ლიანა | planhigion dringo |
| ON/OFF display state | ВКЛ. / ИСКЛ. | AÇIQ / BAĞLI | PIZTUTA / ITZALITA | AKTIV / JOAKTIV | KVEIKT / SLÖKKT | ҚОСУЛЫ / ӨШІРУЛІ | ჩართული / გამორთული | YMLAEN / I FFWRDD |
| Slots: variance (risk preset, not the RTP) | волатилност | volatillik | hegazkortasuna | luhatshmëri | sveiflur (sveiflustig) | құбылмалылық | ვოლატილობა | amrywiant |
| Slots: house edge | предност на казиното | kazino üstünlüyü | etxearen abantaila | avantazhi i kazinosë | forskot hússins | казино артықшылығы | კაზინოს უპირატესობა | mantais y tŷ |
| Slots: return/RTP verb | враќање кон играчите | oyunçuya qayıdış | jokalariarentzako itzulera | kthimi për lojtarin | útborgunarhlutfall (not endurgreiðsla = refund) | ойыншыға қайтарым | მოთამაშეზე დაბრუნება (RTP) | dychweliad i'r chwaraewr (RTP) |
| seat | место (стол = chair) | yer (stul = chair) | eserlekua (aulkia = chair) | vend (karrige = chair) | sæti (stóll = chair) | орын (орындық = chair) | ადგილი (სკამი = chair) | sedd (cadair = chair) |
| banked winnings (overflow bank) | зачувана добивка | saxlanılan uduş | gordetako irabaziak | fitimet e ruajtura | geymdir vinningar | сақталған ұтыс | შენახული მოგება | enillion a gadwyd |
| overflow: hold vs. drop nearby | Чувај ја за мене / Фрли ја во близина | Mənim üçün saxla / Yaxınlıqda yerə at | Gorde niretzat / Bota ondoan | Mbaji për mua / Hidhi afër meje | Geyma fyrir mig / Sleppa nálægt | Маған сақтап қою / Жаныма тастау | ჩემთვის შენახვა / ახლოს დაყრა | Cadw i Mi / Gollwng Gerllaw |

Sixth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 6) | bs_BA | hy_AM | uz_UZ | sw_KE | ga_IE | mn_MN | bn_BD | ta_IN |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | diler | դիլեր | diler | mgawaji | déileálaí | дилер | ডিলার | டீலர் |
| Baccarat banker/bank side | Bankar (Igrač / Bankar) | Բանկիր (Խաղացող / Բանկիր) | Bankir (Oʻyinchi / Bankir) | Benki (Mchezaji / Benki) | Baincéir (Imreoir / Baincéir) | Банкир (Тоглогч / Банкир) | ব্যাংকার (খেলোয়াড় / ব্যাংকার) | வங்கியாளர் (வீரர் / வங்கியாளர்) |
| bet / wager amount | ulog (placed bet: opklada) | խաղադրույք | stavka | dau (wingi: madau) | geall (iol. geallta; gin. gill) | бооцоо | বাজি | பந்தயம் |
| all in | Uloži sve | Դնել ամբողջը | Hammasini tikish | Weka yote | Cuir an t-iomlán | Бүгдийг тавих | সবকিছু বাজি ধরুন | அனைத்தையும் பந்தயம் கட்டு |
| rebet (repeat previous wager) | Ponovi ulog | Կրկնել խաղադրույքը | Stavkani takrorlash | Rudia dau | Geall arís | Бооцоо давтах | আবার বাজি | மீண்டும் பந்தயம் |
| chip denomination/value | vrijednost žetona | ֆիշկայի արժեք | fishka qiymati | thamani ya chipu | luach licín | фишкийн үнэ | চিপের মান | சிப் மதிப்பு |
| win streak / chain (PvE) | serija (najveći broj rundi u seriji) | սերիա (սերիայի ռաունդների առավելագույն քանակ) | seriya (seriyadagi raundlarning eng koʻp soni) | mfululizo (idadi ya juu ya raundi za mfululizo) | sraith (uaslíon na mbabhtaí sraithe) | цуврал (цуврал тойргийн дээд тоо) | টানা জয় (টানা রাউন্ডের সর্বোচ্চ সংখ্যা) | தொடர் வெற்றி (அதிகபட்சத் தொடர் சுற்றுகள்) |
| cash out / payout | Podigni dobitak / isplata | Ստանալ շահումը / վճարում | Yutuqni olish / toʻlov | Chukua ushindi / malipo | Bailigh an t-airgead / íocaíocht | Хожлоо авах / төлбөр | জেতা অর্থ তুলুন / পরিশোধ | வெற்றித் தொகையைப் பெறு / செலுத்துகை |
| Blackjack: shoe | kutija za dijeljenje | քարտերի տուփ | karta qutisi | kisanduku cha karata | bosca cártaí | картын хайрцаг | কার্ডের বাক্স | அட்டைப் பெட்டி |
| Blackjack: hit | Karta | Վերցնել քարտ | Karta olish | Chukua karata | Tarraing | Карт авах | কার্ড নিন | அட்டை எடு |
| Blackjack: stand | Stani | Կանգ առնել | Toʻxtash | Simama | Seas | Зогсох | থামুন | நில் |
| Blackjack: split | Podijeli | Բաժանել | Boʻlish | Gawanya | Scoilt | Хуваах | ভাগ করুন | பிரி |
| Blackjack: insurance | osiguranje | ապահովագրություն | sugʻurta | bima | árachas | даатгал | বিমা | காப்பீடு |
| Blackjack: same-rank vs. same-value split rule | Isti rang / Ista vrijednost | Նույն կարգ / Նույն արժեք | Bir xil daraja / Bir xil qiymat | Cheo sawa / Thamani sawa | Céim chéanna / Luach céanna | Ижил зэрэг / Ижил оноо | একই কার্ড / একই মান | ஒரே அட்டை / ஒரே மதிப்பு |
| RPS: throw/action (not generic "turn") | potez | քայլ | yurish | chaguo | caitheamh | сонголт | চাল | நகர்வு |
| Dragon Descent: vine mechanic | puzavica | լիանա | chirmoviq | mtambaa (wingi: mitambaa) | féithleog (iol. féithleoga) | ороонго | লতা | படர்கொடி (பன்மை: படர்கொடிகள்) |
| ON/OFF display state | UKLJUČENO / ISKLJUČENO | ՄԻԱՑՎԱԾ / ԱՆՋԱՏՎԱԾ | YOQILGAN / OʻCHIRILGAN | IMEWASHWA / IMEZIMWA | AIR / AS | АСААЛТТАЙ / УНТРААЛТТАЙ | চালু / বন্ধ | இயக்கத்தில் / முடக்கத்தில் |
| Slots: variance (risk preset, not the RTP) | volatilnost | տատանողականություն | volatillik | kuyumba | luaineacht | хэлбэлзэл | অস্থিরতা | ஏற்ற இறக்கம் |
| Slots: house edge | prednost kuće | խաղատան առավելություն | kazino ustunligi | faida ya kasino | buntáiste an tí | казиногийн давуу тал | ক্যাসিনোর সুবিধা | கேசினோ சாதகம் |
| Slots: return/RTP verb | povrat igraču | Խաղացողին վերադարձի տոկոս (RTP) | Oʻyinchiga qaytim foizi (RTP) | Asilimia ya malipo kwa mchezaji (RTP) | Ráta íocaíochta don imreoir (RTP) | Тоглогчид олгох төлбөрийн хувь (RTP) | খেলোয়াড়কে প্রদানের হার (RTP) | வீரருக்கான செலுத்துகை விகிதம் (RTP) |
| seat | mjesto (stolica = chair) | տեղ (աթոռ = chair) | joy (oʻrindiq = chair) | kiti (nafasi ya kukaa) | suíochán (cathaoir = chair) | суудал (сандал = chair) | আসন (চেয়ার = chair) | இருக்கை (நாற்காலி = chair) |
| banked winnings (overflow bank) | sačuvani dobici | պահված շահումներ | saqlangan yutuqlar | ushindi uliohifadhiwa | airgead buaite sábháilte | хадгалсан хожил | সংরক্ষিত জেতা অর্থ | சேமிக்கப்பட்ட வெற்றித் தொகை |
| overflow: hold vs. drop nearby | Čuvaj ih za mene / Ostavi ih na tlu u blizini | Պահել ինձ համար / Գցել մոտակայքում | Men uchun saqlash / Yaqin atrofga tashlash | Nihifadhie / Dondosha karibu | Coinnigh dom é / Scaoil in aice láimhe | Надад хадгалж өгөх / Ойролцоо хаях | আমার জন্য রেখে দিন / কাছে মাটিতে ফেলুন | எனக்காக வைத்திருங்கள் / அருகில் போடுங்கள் |

Seventh continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 7) | nn_NO | eo_UY |
| --- | --- | --- |
| generic physical dealer/croupier | dealer | krupiero |
| Baccarat banker/bank side | Bank (Spelar / Bank) | Bankisto (Ludanto / Bankisto) |
| bet / wager amount | innsats | veto |
| all in | All-in | Ĉion veti |
| rebet (repeat previous wager) | Gjenta innsats | Reveti |
| chip denomination/value | sjetongverdi | valoro de ĵetono |
| win streak / chain (PvE) | rekkje / sigersrekkje (maks tal på rundar på rad) | serio / venkoserio (maksimuma nombro de seriaj raŭndoj) |
| cash out / payout | Ta ut / utbetaling | Enkasigi / elpago |
| Blackjack: shoe | kortsko | kartujo |
| Blackjack: hit | Trekk kort | Preni karton |
| Blackjack: stand | Stå | Resti |
| Blackjack: split | Splitt | Dividi |
| Blackjack: insurance | forsikring | asekuro |
| Blackjack: same-rank vs. same-value split rule | Same valør / Same verdi | Sama rango / Sama valoro |
| RPS: throw/action (not generic "turn") | trekk | taktoj |
| Dragon Descent: vine mechanic | klatreplante (fl. klatreplantar) | lianoj |
| ON/OFF display state | PÅ / AV | ŜALTITA / MALŜALTITA |
| Slots: variance (risk preset, not the RTP) | volatilitet | volatileco |
| Slots: house edge | fordelen til huset | avantaĝo de la kazino |
| Slots: return/RTP verb | tilbakebetaling til spelaren (RTP) | elpaga procento al la ludanto (RTP) |
| seat | plass (stol = chair) | sidloko (seĝo = chair) |
| banked winnings (overflow bank) | lagra gevinstar | konservitaj gajnoj |
| overflow: hold vs. drop nearby | Ta vare på dei for meg / Legg dei på bakken i nærleiken | Konservu ilin por mi / Demetu ilin proksime |

Eighth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 8) | tt_RU | ba_RU | ky_KG | cv_CU | mt_MT | gd_GB | kw_GB | br_FR |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | дилер | дилер | дилер | дилер | dealer | roinneadair | kroupyer | kroupier |
| Baccarat banker/bank side | Банкир (Уенчы / Банкир) | Банкир (Уйынсы / Банкир) | Банкир (Оюнчу / Банкир) | Банкир (Вӑйӑҫӑ / Банкир) | Bankier (Plejer / Bankier) | Bancair (Cluicheadair / Bancair) | Bankyer (Gwarier / Bankyer) | Bankour (C'hoarier / Bankour) |
| bet / wager amount | ставка | ставка | коюм | ставка | imħatra | geall | gweystel | klaoustre |
| all in | Барысын кую | Барыһын ҡуйыу | Баарын коюу | Пӗтӗмпех хурасси | All-in | Cuir na h-uile | Gorra oll | Lakaat pep tra |
| rebet (repeat previous wager) | Ставканы кабатлау | Ставканы ҡабатлау | Коюмду кайталоо | Ставкӑна тепӗр хут хурасси | Ripetizzjoni tal-Imħatra | Ath-gheall | Arta-gweystla | Adklaoustreañ |
| chip denomination/value | фишка кыйммәте | фишка ҡиммәте | фишканын наркы | фишка хакӗ | valur taċ-ċippa | luach an tòcain | talvos an chyp | talvoud ar jeton |
| win streak / chain (PvE) | җиңүләр сериясе (сериядәге иң күп раунд саны) | серия (сериялағы иң күп раунд һаны) | серия (сериядагы эң көп раунд саны) | сери | serje ta' rebħ | sreath bhuannachdan | kevres gwayn | heuliad gounidoù |
| cash out / payout | Отышны алу / түләү | Отошто алыу / түләү | Утушту алуу / төлөм | Укҫана илесси / тӳлев | Iġbor ir-Rebħ / ħlas | Tog na buannachdan / pàigheadh | Kemmeres an gwaynyans / tal | Tennañ ar gounidoù / paeamant |
| Blackjack: shoe | карта тартмасы | карта тартмаһы | карта кутусу | карта ещӗкӗ | kaxxa tal-karti | bogsa nan cairtean | boks an kartennow | boest ar c'hartennoù |
| Blackjack: hit | Карта алу | Карта алыу | Карта алуу | Карта илесси | Karta | Cairt eile | Karten moy | Ur gartenn all |
| Blackjack: stand | Туктау | Туҡтау | Токтоо | Чарӑнасси | Ieqaf | Seas | Sevel | Chom |
| Blackjack: split | Бүлү | Бүлеү | Бөлүү | Уйӑрасси | Aqsam | Sgoilt | Ranna | Rannañ |
| Blackjack: insurance | страховка | страховка | камсыздандыруу | страховка | assigurazzjoni | àrachas | surheans | asurañs |
| Blackjack: same-rank vs. same-value split rule | Бер үк дәрәҗә / Бер үк кыйммәт | Бер үк дәрәжә / Бер үк ҡиммәт | Бирдей даража / Бирдей нарк | Пӗр пек ранг / Пӗр пек хак | Grad Ugwali / Valur Ugwali | An aon inbhe / An aon luach | An keth renk / An keth talvos | Memes renk / Memes talvoud |
| RPS: throw/action (not generic "turn") | йөреш | йөрөш | жүрүш | суйлав | għażla | tilgeadh | tewl | taoladenn (≠ taol = table) |
| Dragon Descent: vine mechanic | чырмавык | сырмауыҡ | чырмоок | лианӑсем | pjanti li jixxebilku | lusan-streap | plansow krambla | plant-pign |
| ON/OFF display state | КАБЫЗЫЛГАН / СҮНДЕРЕЛГӘН | ҠАБЫҘЫЛҒАН / ҺҮНДЕРЕЛГӘН | КҮЙҮК / ӨЧҮК | ҪУТНӐ / СӲНТЕРНӖ | MIXGĦULA / MITFIJA | AIR / DHETH | GWEYTHRESEK / ANWEYTHRESEK | ENAOUET / LAZHET |
| Slots: variance (risk preset, not the RTP) | үзгәрүчәнлек | үҙгәреүсәнлек | өзгөрмөлүүлүк | улшӑнуллӑх | varjanza | caochlaideachd | varians | varians |
| Slots: house edge | казино өстенлеге | казино өҫтөнлөгө | казинонун артыкчылыгы | казино пайӗ | vantaġġ tal-każinò | brath an taighe | avauntach an chi | avantaj an ti |
| Slots: return/RTP verb | Уенчыга кайтарым (RTP) | Уйынсыға ҡайтарым (RTP) | Оюнчуга кайтарым (RTP) | Вӑйӑҫӑна тавӑрни (RTP) | Ritorn lill-plejer | Tilleadh don chluicheadair (RTP) | Dehwelans dhe'n gwarier (RTP) | Distro d'ar c'hoarier (RTP) |
| seat | урын (урындык = chair) | урын (ултырғыс = chair) | орун (отургуч = chair) | вырӑн (пукан = chair) | post (siġġu = chair) | àite (cathair = chair) | esedh (kador = chair) | plas (kador = chair) |
| banked winnings (overflow bank) | сакланган отыш | һаҡланған отош | сакталган утуш | упранӑ укҫа | rebħ merfugħ | buannachdan glèidhte | gwaynyans gwithys | gounid miret |
| overflow: hold vs. drop nearby | Минем өчен саклау / Янәшәгә төшерү | Минең өсөн һаҡлау / Яҡынға ташлау | Мага сактап коюу / Жаныма таштоо | Ман валли упраса хурӑр / Ҫывӑха ӳкерӗр | Żommhom Għalija / Waqqagħhom Fil-Qrib | Glèidh dhomh iad / Leig às faisg orm | Gwithewgh ragov / Gasa dhe goedha yn ogas | Mirit anezho evidon / Lezel da gouezhañ e-kichen |

Ninth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 9) | lb_LU | fo_FO | fy_NL | nds_DE | li_LI | oc_FR | ast_ES | vec_IT | szl |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | Croupier | býtari | dealer | Croupier | dealer | cropièr | crupier | crupier | krupier |
| Baccarat banker/bank side | Bank (Spiller / Bank) | Banki (Leikari / Banki) | Bank (Spiler / Bank) | Bank (Speler / Bank) | Bank (Speler / Bank) | Banca (Jogaire / Banca) | Banca (Xugador / Banca) | Banco (Zogador / Banco) | Bankier (Grŏcz / Bankier) |
| bet / wager amount | Asaz | vedding | ynset | Insatz | inzèt | escomesa | apuesta | scomesa | zakład |
| all in | Alles setzen | Seta alt | Alles ynsette | Allens setten | Alles inzètte | Tot metre | Apostalo too | Tuto drento | Wszyjsko |
| rebet (repeat previous wager) | Asaz widderhuelen | Endurtaka vedding | Ynset werhelje | Insatz wedderhalen | Inzèt herhaole | Repetir l'escomesa | Repetir apuesta | Ripeti scomesa | Powtōrz zakład |
| chip denomination/value | Wäert vum Jeton | virði á spælpeningi | fichewearde | Weert vun de Spelmark | fichewaerde | valor del geton | valor de la ficha | valor del getón | wertość żetonu |
| win streak / chain (PvE) | Gewënnserie (count label: Ronnen) | vinningsfylgi | winreeks | Winnserie | winreeks | seria de victòrias | racha | serie de vitorie | seryjŏ (wygranych) |
| cash out / payout | Gewënn huelen / Auszuelung | Taka vinningin / útgjald | Winst ophelje / útbetelling | Winst afhalen / Utbetahlung | Winst ophaole / oetbetaoling | Recuperar los ganhs / pagament | Cobrar les ganancies / pagu | Incasa le vìnsite / pagamento | Wypłać wygrane / wypłata |
| Blackjack: shoe | Kaarteschong | kortakassi | kaartskoech | Koortenschoh | kaartesjoon | sabòt de cartas | zapatu de cartes | sabot de le carte | but na karty |
| Blackjack: hit | Kaart huelen | Eitt kort afturat | Kaart | Koort nehmen | Kaart | Carta | Carta | Carta | Karta |
| Blackjack: stand | Halen | Steðga | Passe | Blieven | Pas | Demorar | Plantase | Star | Stoj |
| Blackjack: split | Deelen | Deila | Splitse | Delen | Splits | Separar | Dividir | Dividar | Podziel |
| Blackjack: insurance | Versécherung | trygging | fersekering | Versekern | verzekering | assegurança | seguru | sicurasion | ubezpieczynie |
| Blackjack: same-rank vs. same-value split rule | Selwechte Rang / Selwechte Wäert | Sama stig / Sama virði | Gelikense rang / Gelikense wearde | Gliek Rang / Gliek Weert | Zelfde rang / Zelfde waerde | Meteis reng / Meteissa valor | Mesmu rangu / Mesmu valor | Stesso grado / Stesso valor | Ta sama ranga / Ta sama wertość |
| RPS: throw/action (not generic "turn") | Wuerf | kast | kar | Wahl | keus | causida | eleición | sielta | wybōr |
| Dragon Descent: vine mechanic | Lianen | klivurplantur | klimplanten | Klatterplanten | klumplante | plantas grimpairas | enredaderes | piante rampeganti | pnōncza |
| ON/OFF display state | UN / AUS | TENDRAÐ / SLØKT | OAN / ÚT | AN / UT | AAN / OET | ACTIVAT / DESACTIVAT | ACTIVÁU / DESACTIVÁU | ATIVO / DESATIVO | ZAŁŌNCZŌNE / WYŁŌNCZŌNE |
| Slots: variance (risk preset, not the RTP) | Varianz | sveiggj | fariânsje | Varianz | variantie | volatilitat | volatilidá | volatilità | zmiynność |
| Slots: house edge | Hausvirdeel | fyrimunur hjá húsinum | hûsfoardiel | Huusvördeel | hoesvoordeil | avantatge del casino | ventaya de la casa | vantajo de la casa | przewaga kasyna |
| Slots: return/RTP verb | Retour un de Spiller (RTP) | Útgjaldsprosent til leikaran (RTP) | Útbetellingspersintaazje (RTP) | Utbetahlquote (RTP) | Oetbetaolingspercentage (RTP) | Retorn al jogaire (RTP) | Retornu al xugador (RTP) | Ritorno al zogador (RTP) | Zwrot dlŏ grŏcza (RTP) |
| seat | Plaz (Stull = chair) | sæti (stólur = chair) | plak (stoel = chair) | Platz (Stohl = chair) | plaats (stool = chair) | plaça (cadièra = chair) | asientu (silla = chair) | posto (carega = chair) | plac (krzesło = chair) |
| banked winnings (overflow bank) | ofgeluechte Gewënn | goymdur vinningur | bewarre winst | opbewohrte Winst | bewaorde winst | ganh gardat | ganancies guardaes | vìnsite tegnùe da parte | schowane wygrane |
| overflow: hold vs. drop nearby | Fir mech ophalen / Nobäi fale loossen | Goym fyri meg / Slepp nær við meg | Foar my bewarje / Yn 'e buert falle litte | För mi opbewohren / In de Neegde fallen laten | Veur mich bewaore / In de buurt laote valle | Gardatz-los per ieu / Daissatz-los tombar a prèp | Guárdameles / Déxales cayer cerca | Tegnìmele da parte / Làsale cascar vissin | Trzim je dlŏ mie / Puść je kole mie |

Tenth continuation for later locales (same concept rows; split so neither table grows too wide to read):

| Concept (continued 10) | yo_NG | ig_NG | so_SO | lo_LA | kn_IN | haw_US | se_NO | la_LA |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| generic physical dealer/croupier | olùpín | onye nkesa | qaybiye | ເຈົ້າມື | ಡೀಲರ್ | mea hoʻokele | juogadeaddji | dispensator |
| Baccarat banker/bank side | Báńkì (Òṣèré / Báńkì) | Ụlọ akụ (Onye egwuregwu / Ụlọ akụ) | Bangiga (Ciyaartoy / Bangiga) | ແບັງເກີ (ຜູ້ຫຼິ້ນ / ແບັງເກີ) | ಬ್ಯಾಂಕರ್ (ಆಟಗಾರ / ಬ್ಯಾಂಕರ್) | Panakō (Mea pāʻani / Panakō) | Báŋku (Speallejeaddji / Báŋku) | Argentaria (Lusor / Argentaria) |
| bet / wager amount | tẹ́tẹ́ (ta tẹ́tẹ́) | nzọ (gbaa nzọ) | sharad (dhig sharad) | ເດີມພັນ | ಪಣ | pili | veađđu | pignus |
| all in | Gbogbo rẹ̀ | Ha niile | Dhammaan | ທຸ່ມໝົດໜ້າຕັກ | ಎಲ್ಲವನ್ನೂ ಪಣಕ್ಕಿಡಿ | Kau pau loa | Buot sisa | Omnia in medium |
| rebet (repeat previous wager) | Tún tẹ́tẹ́ ta | Gbaa nzọ ọzọ | Ku celi sharadka | ເດີມພັນຊ້ຳ | ಮರು ಪಣ | Pili hou | Veađđo ođđasit | Pignus iterare |
| chip denomination/value | iye ẹyọ | uru mkpụrụ | qiimaha jajabka | ມູນຄ່າຊິບ | ಚಿಪ್ ಮೌಲ್ಯ | waiwai pihi | mearkka árvu | valor tesserae |
| win streak / chain (PvE) | ìtẹ̀léra ìborí | usoro mmeri | guulo isku xigta | ການຊະນະຕິດຕໍ່ກັນ | ಸತತ ಗೆಲುವು | lanakila hoʻomau | vuoitoráidu | victoriae continuae |
| cash out / payout | Gba owó ìborí / ìsanwó | Were ego mmeri / ịkwụ ụgwọ | Qaado lacagta guusha / bixinta | ຮັບເງິນລາງວັນ / ການຈ່າຍເງິນ | ಗೆಲುವಿನ ಹಣ ಪಡೆಯಿರಿ / ಪಾವತಿ | Lawe i ke kālā eo / uku | Váldde vuittuid / máksu | Lucra cape / solutio |
| Blackjack: shoe | àpótí káàdì | igbe kaadị | Sanduuqa kaararku | ກ່ອງແຈກໄພ່ | ಕಾರ್ಡ್ ಪೆಟ್ಟಿಗೆ | pahu kāleka | kortaboksa | capsa chartarum |
| Blackjack: hit | Káàdì kan sí i | Kaadị ọzọ | Kaar kale | ຈົ່ວ | ಇನ್ನೊಂದು ಕಾರ್ಡ್ | Kāleka hou | Ođđa kortta | Chartam pete |
| Blackjack: stand | Dúró | Kwụsị | Joogso | ຢຸດ | ನಿಲ್ಲಿ | Kū | Bisán | Consiste |
| Blackjack: split | Pín | Kewaa | Kala qaad | ແຍກ | ವಿಭಜಿಸಿ | Māhele | Juoge | Divide |
| Blackjack: insurance | ìdánilójú | mkpuchi | caymis | ປະກັນ | ವಿಮೆ | ʻinikua | dáhkádus | cautio |
| Blackjack: same-rank vs. same-value split rule | Ipò kan náà / Iye kan náà | Otu ọkwa / Otu uru | Darajo isku mid ah / Qiime isku mid ah | ອັນດັບດຽວກັນ / ຄ່າດຽວກັນ | ಒಂದೇ ಶ್ರೇಣಿ / ಒಂದೇ ಮೌಲ್ಯ | Kūlana like / Waiwai like | Seamma dássi / Seamma árvu | Idem gradus / Idem valor |
| RPS: throw/action (not generic "turn") | àṣàyàn | nhọrọ | doorasho | ການເລືອກ | ಆಯ್ಕೆ | koho | válljejupmi | electio |
| Dragon Descent: vine mechanic | ìtàkùn | osisi na-arị elu | geed fuulaa | ເຄືອໄມ້ | ಬಳ್ಳಿಗಳು | nā hihi | goarggŋunšattut | vites |
| ON/OFF display state | TÀN / PA | GBANYERE / GBANYỤRỤ | SHIDAN / DEMAN | ເປີດ / ປິດ | ಆನ್ / ಆಫ್ | HOʻĀ ʻIA / HOʻOPIO ʻIA | ALDE / ERET | ACTIVUM / INACTIVUM |
| Slots: variance (risk preset, not the RTP) | ìyàtọ̀ ewu | ọdịiche ihe egwu | kala duwanaanshaha khatarta | ຄວາມຜັນຜວນ | ಏರಿಳಿತ | loli pōʻino | variánsa | variantia |
| Slots: house edge | àǹfààní ilé | uru ụlọ | faa'iidada guriga | ຂໍ້ໄດ້ປຽບຂອງຄາສິໂນ | ಕ್ಯಾಸಿನೊ ಲಾಭಾಂಶ | pōmaikaʻi o ka hale | kasiinno ovdamunni | commodum domus |
| Slots: return/RTP verb | Ìdápadà fún òṣèré (RTP) | Nlọghachi nye onye egwuregwu (RTP) | Celinta ciyaartoyga (RTP) | ອັດຕາຄືນໃຫ້ຜູ້ຫຼິ້ນ (RTP) | ಆಟಗಾರರಿಗೆ ಹಿಂದಿರುಗುವ ಪ್ರಮಾಣ (RTP) | Hoʻihoʻi i ka mea pāʻani (RTP) | Máksu speallejeaddjái (RTP) | Reditus lusori (RTP) |
| seat | ìjókòó (àga = chair) | ebe nọdụ (oche = chair) | boos (kursi = chair) | ບ່ອນນັ່ງ (ຕັ່ງ = chair) | ಆಸನ (ಕುರ್ಚಿ = chair) | wahi noho (noho = chair) | sadji (stuollu = chair) | sedes (sella = chair) |
| banked winnings (overflow bank) | owó ìborí tí a pa mọ́ | ego mmeri e debere | lacag guul ah oo la kaydiyay | ເງິນລາງວັນທີ່ເກັບໄວ້ | ಇಟ್ಟುಕೊಂಡ ಗೆಲುವಿನ ಹಣ | kālā eo i mālama ʻia | vurkejuvvon vuoitu | lucra servata |
| overflow: hold vs. drop nearby | Pa wọ́n mọ́ fún mi / Jẹ́ kí wọ́n já sílẹ̀ nítòsí | Debere ha maka m / Hapụ ha ka ha daa n'akụkụ | Ii kaydi / Ku ag dhig | ເກັບໄວ້ໃຫ້ຂ້ອຍ / ປ່ອຍໃຫ້ຕົກໃກ້ໆ | ನನಗಾಗಿ ಇಟ್ಟುಕೊಳ್ಳಿ / ಹತ್ತಿರದಲ್ಲಿ ಬೀಳಲಿ | E mālama no ʻu / E hoʻokuʻu ma kahi kokoke | Vurke munnje / Luoitte lahka | Serva mihi / Sine iuxta te cadere |

Where a terminology decision is genuinely unresolved, leave the cell marked
as such and require review before the next translation pass treats it as
settled — do not fill a cell with a guess presented as an established pin.

Do not force a generic glossary term into a technically distinct role. For
example, Baccarat's banker is not automatically the physical dealer, and RPS
"throw" is not automatically the generic "turn"/"move" term used elsewhere
in the catalog for Blackjack/Coin Flip turn order — using the wrong one is
a real, previously-observed defect, not a hypothetical risk.

## Locale voice

- `de_DE`: natural, concise German; informal `du` for direct player address.
- `es_ES`: European Spanish; informal `tú`; natural sentence casing.
- `fr_FR`: metropolitan French; preserve the current catalog's formal `vous`
  unless the user explicitly approves a whole-catalog register migration.
- `pt_BR`: Brazilian Portuguese; use `você`; favor terms natural to Brazilian
  gaming and Minecraft players.
- `nl_NL`: Netherlands Dutch; informal `je`/`jij` for direct player address
  (the norm in Dutch Minecraft and gaming UIs); natural sentence casing, not
  English title case. Placeholders stay uninflected: possessives use
  "X van {name}" rather than an attached `-s`. The `{game}` name for Slots is
  `Slots` (a proper-name label), while the machine itself is `gokkast`. Slots
  "run" is `serie`, kept distinct from the PvE win streak `winreeks`; a line
  payout is `uitbetaald`, never `terugbetaald` (that means a refund).
- `fi_FI`: standard written Finnish; informal singular `sinä` for direct
  player address (imperatives such as `Klikkaa`, `Valitse`, `Kirjoita`).
  Placeholders are never inflected: the case ending goes on a neighbouring
  noun ("pelaajan {name}", "peliin {game}", "jakajan {dealer}") or the value
  follows a colon label. Protected literals are kept intact inside hyphen
  compounds ("Vault-lisäosa", "NCCasino-lisäosan") instead of taking a case
  ending. `dragon-settings.columns`/`vines`/`floors` are genitive plurals for
  the `{setting}` slot. Slots "run" is `sarja`, distinct from the PvE win
  streak `voittoputki`. Card ranks use
  standard numerals (`Kaksi` … `Kymmenen`), not colloquial `seiska`/`kasi`.
- `ja_JP`: standard Japanese; polite です/ます for messages and
  sentences, concise noun-style labels for buttons, titles and lore; no
  explicit あなた except where the English contrasts players. Standard
  casino katakana (ディーラー, ベット, ヒット, スタンド, バンカー,
  リベット). A half-width space follows a placeholder before a particle or
  counter ("{amount} を", "{seconds} 秒"), as in zh_CN; placeholder order
  still follows English, so a Japanese-natural order is achieved by
  rephrasing (colon labels, parenthetical `（ベット {bet}）`) rather than by
  moving placeholders. Slots "run" is 連続数, distinct from the PvE win
  streak 連勝.
- `ru_RU`: standard Russian; polite plural `вы` (as in the official Russian
  Minecraft client); `ЛКМ`/`ПКМ` for left/right click, as is standard on
  Russian Minecraft servers. Placeholders are never declined: they sit behind
  a governing noun ("ход игрока {player}", "в игру «{game}»", "дилера
  {dealer}") or after a label colon ("Удалено дилеров: {count}") so numeral
  agreement never depends on the inserted value. `cards.suits.*` are genitive
  plural ("Туз пик") and `dragon-settings.columns`/`vines`/`floors` are
  genitive plural for their single `{setting}` slot. Slots "run" is
  `цепочка`, distinct from the PvE win streak `серия побед`.
- `th_TH`: standard Thai; neutral polite UI register with no gendered
  particles (no ครับ/ค่ะ) and `คุณ` only where the sentence needs a subject;
  Thai punctuation (no sentence-final full stops, spaces between phrases).
  A space surrounds each placeholder, which Thai spacing tolerates and the
  validator requires before a Thai letter. The Baccarat Banker side is
  `แบงเกอร์`, never `เจ้ามือ` (which also means the house/dealer), keeping
  it distinct from the dealer `ดีลเลอร์`. Overflow "drop" is `ดรอป` (the
  Minecraft item-drop word), never `ทิ้ง`, which reads as discarding. Slots
  "run" is `เรียงติดกัน`, distinct from the PvE win streak `ชนะติดต่อกัน`.
- `tr_TR`: standard Turkish; informal `sen` (as in the Turkish Minecraft
  client). Placeholders never take suffixes, because vowel harmony depends on
  the inserted word: the suffix goes on a head noun ("{game} oyununa",
  "{name} adlı oyuncunun") or the value follows a colon label; dealer-owned
  menu titles use "{dealer} – … Ayarları". Card indices in Blackjack examples
  are Turkish (P = Papaz/King, K = Kız/Queen). Display-only percentages may
  use the Turkish prefix form (`%{value}`), but typed house-edge examples
  keep the sign after the number ("2,5%") because the parser rejects a
  leading `%`. Slots "run" is `dizi`, distinct from the PvE win streak
  `galibiyet serisi`.
- `vi_VN`: standard Vietnamese; friendly neutral `bạn` for direct player
  address. The physical dealer/NPC is `người chia bài`, never `nhà cái`:
  in Vietnamese baccarat `Nhà Cái`/`Nhà Con` are the Banker/Player betting
  sides, and `lợi thế nhà cái` is the house edge, so the dealer term must stay
  separate. Blackjack is `Xì Dách`. Overflow "drop" is `thả` (Minecraft item
  drop), never `vứt` (discard). Catalog text is NFC-normalized. Slots "run"
  is `dãy`, distinct from the PvE win streak `chuỗi thắng`.
- `ko_KR`: standard Korean; polite 합니다/하세요 style for messages and
  sentences, concise noun-style labels for buttons, titles and lore; no
  explicit 당신 (player address is implied, other players are `{player} 님`).
  Korean particles cannot attach to a placeholder (the validator rejects a
  letter after `{...}`) and a spaced particle (`{amount} 을(를)`) is
  ungrammatical, so placeholders sit before a colon label, a following noun
  (`{game} 게임`, `{player} 님`, `{amount} 초과`) or a spaced counter
  (`{seconds} 초`, `{count} 개`). The physical dealer is `딜러`; the Baccarat
  Banker side is `뱅커`. Slots "run" is `연속`, distinct from the PvE win
  streak `연승`.
- `pl_PL`: standard Polish; informal `ty` address as in Polish Minecraft,
  imperative for buttons and prompts. Second-person past tense and adjectives
  are gendered in Polish (`wygrałeś/wygrałaś`, `spłukany`), so player-facing
  text uses impersonal, present-tense or noun forms (`Wygrana!`, `Pasujesz.`,
  `Nie wybrano na czas`). Placeholders cannot inflect: they follow a colon
  label or a governing noun (`gracza {player}`, `w grze {game}`,
  `krupiera {dealer}`); counts use labels (`liczba gier: {rounds}`) to avoid
  numeral agreement. `dragon-settings.columns`/`vines`/`floors` are genitive
  plurals for their single `{setting}` slot. Slots "run" is `ciąg`, distinct
  from the PvE win streak `seria`; the Auto Spin "batch" is
  `od ich uruchomienia` (never `sesja`, which is the whole Slots session).
  Horse "style" is `wzór sierści` (`umaszczenie` means coat colour).
- `it_IT`: standard Italian; informal `tu` address as in Italian Minecraft,
  imperative for buttons and prompts. Agreement that would reveal the
  player's gender (`sei seduto/a`, `benvenuto/a`) is avoided: `Hai già un
  posto.`, `Ti diamo il benvenuto nel gioco {game}`; `hai vinto/perso` is
  invariant and fine. Placeholders never take an article: they follow a
  colon label or a governing noun (`Turno di {player}`, `nel gioco {game}`);
  `{currency}` is labelled (`Valuta insufficiente: {currency}`) because its
  gender is unknown. The physical dealer is `croupier`; the Baccarat Banker
  side is `Banco` (Giocatore / Banco), so the house edge is `vantaggio della
  casa`, never `vantaggio del banco`. Slots "run" is `sequenza`, distinct
  from the PvE win streak `serie`. Shift is `Maiusc`, as on Italian keyboards. On/off states use participles
  (`ATTIVATA`/`DISATTIVATA`), never the imperative-looking `ATTIVA`/`DISATTIVA`.
- `id_ID`: standard Indonesian; friendly casual `kamu` address (possessive
  `-mu`), imperative for buttons and prompts. Indonesian has no gender or
  inflection, so placeholders sit anywhere. The physical dealer/NPC is
  `bandar`; the Baccarat Banker side is `Bankir` (Pemain / Bankir), and the
  house edge is `keunggulan kasino`, so the three stay distinct. Chip is
  `keping` and multiplier `pengali` (no English loanword for either).
  Blackjack uses `Ambil` / `Tahan` / `Gandakan` / `Pisah`; the transitive
  `menahan` never stands alone (`memilih Tahan`); bust is `lewat 21`. Dragon
  Descent is `Turun ke Sarang Naga` (`penurunan` means a decline).
  Slots "run" is `deret`, distinct from the PvE win streak `beruntun`.
  Odds and house-edge examples use a decimal comma (`0,95:1`, `2,5%`).
- `zh_TW`: Traditional Chinese with Taiwan vocabulary (`設定`, `伺服器`,
  `物品欄`, `預設`, `訊息`, `選單`, `外掛`, `區塊`), full-width punctuation,
  `你` for the player. CJK characters count as letters for the validator, so a
  placeholder touching Han text is spaced on both sides (`在 {columns} 個`,
  `{name} 的`), Taiwan-style spacing around inserted Latin/number text. The
  physical dealer is `荷官`; the Baccarat sides are `閒家` / `莊家`, so the
  house edge is `賭場優勢`
  (never `莊家優勢`). Payout is `派彩`, cash out `兌現`. Slots "run" is
  `連線`, distinct from the PvE win streak `連勝`. Card names keep
  `{rank}（{suit}）` order with `A`/`K`/`Q`/`J` ranks. Minecraft drop is
  `掉落` (never `丟棄`, which means discard); llama is `駱馬` (`羊駝` is the
  Mainland term and means alpaca in Taiwan).
- `uk_UA`: standard Ukrainian (no Russianisms or Russian-only letters);
  polite plural `ви`, as in Ukrainian Minecraft, so past tense is plural and
  never gendered. Placeholders cannot inflect: they follow a colon label or a
  governing noun (`гравця {player}`, `у грі {game}`, `моба {mob}`); the
  dealer `круп'є` is indeclinable, which keeps `{dealer}` titles simple.
  Counts use labels (`ігор: {rounds}`) to avoid numeral agreement.
  `dragon-settings.columns`/`vines`/`floors` are genitive plurals for their
  single `{setting}` slot. Baccarat sides are `Гравець` / `Банкір`; the
  house edge is `перевага казино`. Slots hints use `ЛКМ`/`ПКМ`. Slots "run"
  is `комбінація`, distinct from the PvE win streak `серія`; the Auto Spin
  "batch" is counted `від їхнього запуску`. Card examples use Cyrillic
  indices (`К-К`, `К-Д`). Loanwords follow the 2019 spelling (`Бакара`, not
  the Russian-style `Баккара`); conditions use `за`/`коли`, not Russian-style
  `при` + locative; `ймовірність` throughout.
- `cs_CZ`: standard Czech; informal `ty` address as in Czech games,
  imperative or second-person present for hints (`Kliknutím vybereš.`).
  Czech past tense is gendered even with formal `vy` (`vyhrál/vyhrála
  jste`), so player-facing text avoids past-tense player forms and `(a)`
  slashes: nouns (`Výhra!`, `Prohra`), present tense (`Stojíš.`) or passive
  (`Hra opuštěna.`). Placeholders follow a colon label or a governing noun
  (`hráč {player}`, `ve hře {game}`, `krupiéra {dealer}`); counts use labels
  (`počet her: {rounds}`). `dragon-settings.columns`/`vines`/`floors` are
  genitive plurals for their single `{setting}` slot. Baccarat sides are
  `Hráč` / `Bankéř`; the house edge is `výhoda kasina`. The Slots game is
  `Automaty`; its "run" is `řada`, distinct from the PvE win streak `série`.
- `sv_SE`: standard Swedish; `du` address as in Swedish Minecraft
  (ungendered). A placeholder cannot carry the genitive `-s`, so possession
  is rephrased (`{player} har turen`, `Adminmeny för {dealer}`,
  `Spelare 2:s plats` only with a literal). The physical dealer is
  `croupier`; the Baccarat sides are `Spelare` / `Bank`; the house edge is
  `husets fördel`. The Slots game is `Spelautomat` with `hjul` (reels) and
  `vinstlinjer` (paylines); its "run" is `följd`, kept apart from `rad`
  (a row of symbols) and from the PvE win streak `vinstsvit`. RTP is
  `återbetalningsprocent` (bare `återbetalning` also means refund).
  Blackjack rounds are `omgång`. Decimal comma and spaced percent (`0,95:1`,
  `2,5 %`); lowercase after a colon (`Hand {number}: blackjack!`).
- `hu_HU`: standard Hungarian; informal `te` address as in Hungarian
  Minecraft (no grammatical gender). Suffixes cannot attach to a placeholder,
  so placeholders sit behind a colon label, in parentheses (`Adminmenü
  ({dealer})`), or before a suffixed noun (`{player} következik`,
  `hány {setting} legyen`); nouns stay singular after numbers. The dealer
  is `osztó`; the Baccarat sides are `Játékos` / `Bankár`; the house edge is
  `házelőny`. The Slots game is `Nyerőgép` with `tárcsák` (reels) and
  `nyerővonalak` (paylines); its "run" is `lánc`, distinct from `sor` (row)
  and the PvE win streak `sorozat`. Inventory is `tárgylista` (`eszköztár`
  is the hotbar); overflow drop is `leejtés` / `a földre kerül`
  (`eldobás` can read as discarding). Paytable "Return" is `Kifizetés`
  (`visszatérítés` means refund).
- `ro_RO`: standard Romanian with comma-below `ș`/`ț` (never the cedilla
  forms); informal `tu` address as in Romanian Minecraft, and gender-neutral
  toward the player (no participle or adjective agreeing with the player:
  `Ai deja un loc`, `Te-ai așezat`, `Sigur vrei asta?`). A number placeholder
  does not sit directly before a counted noun (Romanian needs `de` from 20 up
  and the singular for 1), so counts use a colon label (`Crupieri șterși:
  {count}`) or parentheses. The dealer is `crupier`; the Baccarat sides are
  `Jucător` / `Bancher`; the house edge is `avantajul casei`. Coin Flip is
  `Cap sau pajură`; Mines is `Câmp minat` (plain `Mine` collides with the
  pronoun in `la Mine`, "at my place"). Slots is `Sloturi`, played on an
  `aparat` with `role` and `linii de plată`; its run is `șir` (`{run} la
  rând`), distinct from the PvE win streak `serie`. Overflow drop is `lăsate
  pe jos` (Minecraft's `Aruncă` can read as throwing away).
- `pt_PT`: European Portuguese, post-1990 spelling (`ação`, `atual`,
  `carateres`, `contacto`, `prémio`); informal `tu` with Portuguese clitic
  placement (`Sentaste-te`, `levanta-te`) and `a + infinitive` rather than
  the gerund (`A sair do jogo...`). It must not read as pt_BR: `ronda` (a
  game round), `definições`, `guardar`, `eliminar`, `ficheiro`, `croupier`
  (not `crupiê`), `ecrã`. Gender-neutral toward the player (`Já tens um
  lugar`, `Boas-vindas a {game}`); welcome lines avoid gendering the player,
  and `{game}` follows a bare preposition as a proper name. Cash-out is
  `Retirar`; the Baccarat sides are `Jogador` / `Banca`; the house edge is
  `vantagem da casa`. Slots keeps the name `Slots`, with `rolos`, `filas`
  (rows) and `linhas de pagamento`; its run is `sequência`, distinct from
  the PvE win streak `série`; a spin is `rodada` and Auto Spin `rodadas
  automáticas`. Minecraft mobs are `criatura`. Same Rank / Same Value are
  `Mesma carta` / `Mesmo valor` (`figura` would mean a face card).
- `da_DK`: standard Danish, informal `du`, closed compounds
  (`gevinstlinjer`, `spinhastighed`, `autospin-indstillinger` with a hyphen
  only after a name or abbreviation). The dealer is `dealer`; the Baccarat
  sides are `Spiller` / `Bank`; a bet is `indsats`, cash-out `Indkasser`,
  the pot `pulje`, the house edge `husets fordel`. Coin Flip is `Plat eller
  krone`, Rock Paper Scissors `Sten, saks, papir`, Slots `Spilleautomat`
  with `hjul` (reels), `rækker` (rows) and `gevinstlinjer`; its run is
  `stribe` (`{run} på stribe`), distinct from the PvE win streak `stime` /
  `sejrsstime`. A dealer timer is `nedtælling` (`timer` means hours in
  Danish). Turn announcements use `{player} har tur` so no genitive `-s`
  attaches to the placeholder. Overflow drop is `lægges på jorden` (`smid`
  can read as throwing away); a Minecraft mob is `væsen`.
- `nb_NO`: standard Bokmål (moderate forms), informal `du`, closed
  compounds; written from the English source, not adapted from da_DK
  (`innsats`, `spill`, `klikk for å`, `sjetong`). The dealer is `dealer`;
  the Baccarat sides are `Spiller` / `Bank`; cash-out is `Ta ut`, the pot
  `pott`, all in `All-in`, the house edge `husets fordel`. Player
  preferences are `Preferanser`, admin settings `innstillinger`. Coin Flip
  is `Kron eller mynt`, Slots `Spilleautomat` with `hjul`, `rader` and
  `gevinstlinjer`; its run is `serie` (`{run} etter hverandre`, avoiding
  `på rad` next to `rad` = row), distinct from the PvE win streak `rekke` /
  `seiersrekke`. A dealer timer is `nedtelling` (`timer` means hours); a
  Minecraft mob is `skapning`. Turn announcements use `Turen til {player}` (`ha tur` means
  to be lucky).
- `el_GR`: modern monotonic Greek, informal singular `εσύ`, Greek
  question mark `;` and `«»` quotes; gender-neutral toward the player (no
  gendered adjectives, participles or vocatives: `Έχεις ήδη θέση`,
  `Σίγουρα;`). Articles never sit directly on an inserted name: `{game}`
  follows an apposition (`στο παιχνίδι {game}`) or a colon/parentheses, and
  third-person turns are `Παίζει: {player}`. `occupations.*` are genitive
  (they fill `την επεξεργασία {occupation}`) and `dragon-settings.columns|
  vines|floors` genitive plural (they fill `αριθμό {setting}`). Dealer
  `ντίλερ`; Baccarat `Παίκτης` / `Τράπεζα`, so the house edge is
  `πλεονέκτημα του καζίνο`; cash-out `Εξαργύρωση`; Slots `Κουλοχέρης` with
  `τροχοί`, `σειρές` and `γραμμές πληρωμής`; its run is `αλληλουχία`
  (`{run} συνεχόμενα`), distinct from the PvE streak `σερί`. Chat is
  `συνομιλία`, inventory `αποθέματα`, a mob `πλάσμα`, a jockey `αναβάτης`.
- `sk_SK`: standard Slovak, informal `ty`, written from the English
  source rather than adapted from cs_CZ (no `ř`/`ě`/`ů`). Gender-neutral
  toward the player: Slovak second-person past tense is gendered
  (`vyhral si` / `vyhrala si`), so outcomes are nouns or present tense
  (`Výhra!`, `Prehra!`, `Už sedíš.`, `Stolička uvoľnená.`) and hints use
  `Kliknutím ...` with a present-tense verb. Number placeholders stay out
  of 1 / 2-4 / 5+ agreement positions (colon labels). `occupations.*` are
  genitive and `dragon-settings.columns|vines|floors` genitive plural for
  their template slots. Dealer `krupiér`; Baccarat `Hráč` / `Bankár`; pot
  `bank`; cash-out `Vybrať výhru`; house edge `výhoda kasína`. Slots is
  `Výherný automat` with `valce`, `riadky` and `výherné línie`; its run is
  `rad` (`{run} v rade`), distinct from the PvE streak `séria`; since the
  payline term contains "výherné", `variance-tradeoff` says lines "vyhrávajú
  zriedkavejšie". A mob is `tvor`, a jockey `jazdec`, vehicle/passenger
  `nosič` / `pasažier`.
- `bg_BG`: standard Bulgarian, informal `ти`, `„“` quotes;
  gender-neutral toward the player (no perfect-tense participles or
  adjectives aimed at the player: aorist, present tense or nouns such as
  `Печалба!`, `Загуба!`, `Вече седиш.`; welcomes use the plural
  `Добре дошли`). No definite article on an inserted name (`в играта
  {game}`, colon labels, parentheses). Turns are `ход` (`На ход:
  {player}`, `Твой ход.`) because `ред` is the slots row; a Rock Paper
  Scissors throw is `избор`, and the Auto Spin batch `текущ цикъл`. Dealer `крупие`;
  Baccarat `Играч` / `Банкер`; pot `пот`; cash-out `Вземи печалбата`; house
  edge `предимство на казиното`. Coin Flip is `Ези или тура`; Slots `Слот
  машина` with `барабани`, `редове` and `линии за изплащане`; its run is
  `поредица` (`{run} поред`), distinct from the PvE streak `серия`. The
  card shoe is described as `кутията с тестетата`; a mob is `същество`, a
  jockey `ездач`, vehicle/passenger `носач` / `пътник`.
- `es_MX`: Mexican Spanish, informal `tú`, decimal point (`0.95:1`,
  `2.5%`), written from the English source rather than adapted from es_ES
  (`tragamonedas`, `configuración`, `pozo`, no `vosotros`). Gender-neutral
  toward the player (`Ya tienes asiento`, `Te damos la bienvenida a
  {game}`, `Tomaste asiento`). Coin Flip is `Águila o sol`; the dealer
  `crupier`; the Baccarat sides `Jugador` / `Banca`; cash-out `Cobrar`; the
  house edge `ventaja de la casa`. Slots uses `carretes`, `filas` and
  `líneas de pago`; its run is `secuencia` (`{run} seguidos`), distinct from
  the PvE streak `racha`; big win is `premio grande`, kept apart from
  `jackpot`. Blackjack is `Pedir` / `Plantarse` / `Doblar` / `Dividir` with
  the shoe `zapato`; a mob is `criatura`, a vehicle `montura`.
- `hr_HR`: standard ijekavian Croatian, informal `ti`, `„”` quotes;
  Croatian UI vocabulary (`izbornik`, `gumb`, `mogućnost`, `postavke`,
  `vrijeme`, `točno`), never Serbian forms. Gender-neutral toward the
  player: the second-person perfect is gendered (`dobio si` / `dobila si`),
  so outcomes are nouns, present tense or impersonal (`Pobjeda!`, `Već
  sjediš.`, `Stolica je slobodna.`); welcomes use the plural `Dobro
  došli`. Number placeholders stay out of 1 / 2-4 / 5+ agreement (colon
  labels). `occupations.*` are genitive and `dragon-settings.columns|
  vines|floors` genitive plural for their template slots. Dealer
  `djelitelj`; Baccarat `Igrač` / `Bankar`; stake `ulog`, a placed bet
  `oklada`; cash-out `Podigni dobitak`; house edge `prednost kuće`. Coin
  Flip is `Pismo ili glava`; Slots `Slot automat` with `valjci`, `redovi`
  and `dobitne linije`; its run is `niz` (`{run} zaredom`), distinct from
  the PvE streak `serija`; a delivery queue is `čekanje`, never `red`
  (row). The card shoe is described as `kutija za dijeljenje`.
- `sl_SI`: standard Slovenian, informal `ti`, `»«` quotes; Slovenian UI
  vocabulary (`meni`, `gumb`, `možnost`, `nastavitve`, `strežnik`,
  `klepet`, `časovnik`), never Croatian or Serbian forms. Gender-neutral
  toward the player: the second-person past is gendered (`si zmagal` /
  `si zmagala`), so outcomes are nouns, present tense or impersonal
  (`Zmaga!`, `Že sediš.`, `Stave so razveljavljene.`); welcomes use
  `Dobrodošli`. Number placeholders stay out of singular / dual / plural
  agreement (colon labels, `{seconds} s`). `occupations.*` are genitive and
  `dragon-settings.columns|vines|floors` genitive plural for their template
  slots. Dealer `delivec`; Baccarat `Igralec` / `Bankir`; stake amount
  `vložek`, a placed bet `stava`; cash-out `Unovči`; the Coin Flip / RPS
  pot is `sklad`, so the mob-editor stack is `kup`, never `sklad`. Admin
  settings are `Nastavitve`, personal preferences `Osebne nastavitve`.
  Coin Flip is `Cifra ali mož`; Slots `Igralni avtomat` with `koluti`,
  `vrstice` and `dobitne linije`. Plugin literals in running text take a
  classifier noun (`vtičnik Vault`, `z vtičnikom NCCasino`). The card shoe
  is described as `delilnik kart`.
- `sr_RS`: standard ekavian Serbian in Cyrillic, informal `ти`, `„“`
  quotes, decimal comma; Serbian UI vocabulary (`мени`, `дугме`,
  `подешавања`, `сервер`, `чет`, `тајмер`, `подразумевано`, `спрат`,
  `колона`), never Croatian or ijekavian forms, and no Latin letters inside
  Cyrillic words (seconds are `с`; Latin only in protected tokens).
  Gender-neutral toward the player: the second-person perfect and `да би`
  clauses are gendered (`победио си`, `да би уложио`), so outcomes are
  nouns, present tense or impersonal (`Победа!`, `Седни да се кладиш.`);
  welcomes use the plural `Добро дошли`. Number placeholders stay out of 1 /
  2-4 / 5+ agreement (colon labels, including the profile-name length).
  `occupations.*` are genitive and `dragon-settings.columns|vines|floors`
  genitive plural for their template slots. Dealer `делилац`; Baccarat
  `Играч` / `Банкар`; stake `улог`, a placed bet `опклада`; cash-out
  `Подигни добитак`; pot `пот`; ace `кец`. Coin Flip is `Писмо или
  глава`; Slots `Слот машина` with `ролне`, `редови` and `добитне линије`,
  a spin `окретање`. The card shoe is described as `кутија за дељење`.
- `lt_LT`: standard Lithuanian, informal `tu` (imperatives `Spustelėk`,
  `Pasirink`), `„“` quotes, decimal comma; Lithuanian UI vocabulary
  (`meniu`, `mygtukas`, `nustatymai`, `serveris`, `pokalbis` for chat,
  `laikmatis`). Gender-neutral toward the player: finite verbs are
  ungendered, but half-participles and active participles are not
  (`keisdamas`, `spustelėdamas`, `prisijungęs`), so use gerunds (`keičiant`,
  `spustelint`, `laimėjus`), nouns or finite verbs (`Atsiėmei …`); the
  plural `Sveiki atvykę` greeting is conventional. Number placeholders stay
  out of 1 / 2-9 / 10+ agreement (colon labels; `iki {max}` takes the
  genitive). `occupations.*` are accusative (`baik redaguoti
  {occupation}`) and `dragon-settings.columns|vines|floors` genitive plural
  (`numatytąjį {setting} skaičių`). Dealer `dalytojas`; Baccarat `Žaidėjas` /
  `Bankininkas`; bet and stake `statymas` (placed with `atlikti`); cash-out
  `Atsiimti`; pot `Bankas`; slot reels `ritiniai` (never `būgnai`, the
  diamonds suit); slots run `seka` vs PvE streak `serija`. Coin Flip is
  `Herbas ar skaičius`; Slots `Lošimo automatas`. Closed betting is
  `Statymai nebepriimami`. The card shoe is described as `kortų dėžė`.
- `lv_LV`: standard Latvian, informal `tu` (imperatives `Noklikšķini`,
  `Izvēlies`), `„“` quotes, decimal comma; Latvian UI vocabulary
  (`izvēlne`, `poga`, `iestatījumi`, `serveris`, `tērzēšana` for chat,
  `taimeris`). Gender-neutral toward the player: finite verbs are
  ungendered, but past participles are not and 2sg reflexive pasts can read
  as participles (`atteicies`), so use impersonal or finite forms
  (`Apdrošināšana atteikta.`); the `Laipni lūdzam` greeting is neutral. Number
  placeholders stay out of the 1 / other agreement (colon labels). No colon
  directly after a preposition (`nomainīts. Jaunais …: {value}`).
  `occupations.*` are accusative (`pabeidz rediģēt {occupation}`) and
  `dragon-settings.columns|vines|floors` genitive plural (`noklusējuma
  {setting} skaitu`). Dealer `dīleris`; Baccarat `Spēlētājs` / `Baņķieris`;
  bet and stake `likme`; cash-out `Paņemt laimestu`; pot `banka`; slot reels
  `ruļļi`, spin `grieziens`; slots run `virkne` vs PvE streak `sērija`
  (never reused for the auto-spin batch). Coin Flip is `Ģerbonis vai
  cipars`; Slots `Spēļu automāts`. The card shoe is described as `kāršu
  kaste`.
- `et_EE`: standard Estonian, informal `sina` (imperatives `Klõpsa`,
  `Vali`), `„“` quotes, decimal comma; Estonian UI vocabulary (`menüü`,
  `nupp`, `seaded`, `server`, `vestlus` for chat, `taimer`, `seljakott` for
  the inventory). Estonian has no grammatical gender, so gender neutrality
  is automatic; the risks are numerals (partitive after numbers above 1) and
  case endings around placeholders, handled with colon labels (`käte arv:
  {count}`) and quoted appositions (`mängu „{game}“`). Suffixes on protected
  literals follow common practice (`Vault'i`, `NCCasino-ga`).
  `occupations.*` are genitive (`{occupation} muutmine`) and
  `dragon-settings.columns|vines|floors` genitive plural (`vaikimisi
  {setting} arv`). Dealer `diiler`; Baccarat (`Bakkara`) `Mängija` /
  `Pankur`; bet and stake `panus`; cash-out `Võta võit välja`; pot `pott`;
  slot reels `rullid`, spin `keerutus`; slots run `jada` vs PvE streak
  `seeria`. Coin Flip is `Kull või kiri`; Slots `Mänguautomaat`. Closed
  betting is `Panuseid enam vastu ei võeta`. The card shoe is `kaardikast`.
- `ca_ES`: standard Central Catalan (Softcatalà / TERMCAT conventions),
  informal `tu` (`Fes clic`, `Tria`), `«»` quotes, decimal comma; Catalan UI
  vocabulary (`configuració`, `preferències`, `servidor`, `xat`, `botó`,
  `temporitzador`, `desar`, `esborrar`), never Spanish forms; `nombre` for a
  quantity vs `número` for an identifier. Gender-neutral toward the player:
  avoid gendered adjectives (`Ja tens seient`, `Et donem la benvinguda`);
  the invariable participle after `haver` is fine (`T'has assegut`).
  Button labels in running text are quoted (`S'ha desactivat «Repetir
  aposta»`). `occupations.*` carry their own article (`d'editar
  {occupation}`), and `dragon-settings.columns|vines|floors` are lowercase
  plurals (`el nou nombre de {setting}`). Dealer `crupier`; Baccarat
  `Jugador` / `Banca`; `aposta`; cash-out `Cobra`; pot `Pot`; Slots
  `Escurabutxaques` with `rodets`, spin `tirada`; slots run `seqüència` vs
  PvE streak `ratxa`. Coin Flip is `Cara o creu`; game names are
  capitalized in titles. The card shoe is `sabata`.
- `ms_MY`: standard Malaysian Malay (DBP spelling), `anda` address,
  decimal point; Malaysian UI vocabulary (`tetapan`, `keutamaan` for
  personal preferences, `pelayan` for server, `sembang` for chat, `butang`,
  `pemasa`, `cip`, `pentadbir`), never Indonesian forms (`uang`, `kursi`,
  `pengaturan`, `obrolan`, `tombol`, `bisa`). Malay has no gender or number
  agreement. The physical dealer/NPC is `pengendali` (not `bandar`, which
  in Malay chiefly means a town); the Baccarat banker side is `Jurubank`.
  `taruhan` for bet and stake; cash-out `Tunaikan`; pot `pot`; Slots `Mesin
  Slot` with `gelendong`, spin `putaran` vs round `pusingan`; slots run
  `urutan` vs PvE streak `berturut-turut`. Coin Flip is `Lambung Syiling`
  (the player picks left/right, not heads/tails); Mines `Periuk Api`.
  Traditional card names `Sat`, `Jek`, `Ratu`, `Raja` and suits `Lekuk`,
  `Wajik`, `Kelawar`, `Sped`. The card shoe is `kotak kad`.
- `fil_PH`: standard Tagalog-based Filipino, informal `ka` / `mo`, decimal
  point, keeping only the loanwords Philippine players actually use in UIs
  (dealer, chip, timer, chat, server, setting, reel, jackpot, multiplier,
  volatility, currency, `i-click`, `i-type`); English word order is
  avoided (`Menu ng Admin`, `mode ng currency`). Filipino has no
  grammatical gender; gendered vocatives (`pare`, `tol`) are not used.
  Standard affixes and linkers (`pagpapalit`, `paglalagay`, `ng` vs
  `nang`); watch linker collisions (`talo` + `-ng` = eggplant). Seats are
  left with `umalis sa upuan` (not `tumayo sa`, which reads as standing on
  it). `taya` for bet and stake; cash-out `Kunin ang Panalo`; Baccarat
  `Manlalaro` / `Bangkero`; spin `ikot` vs round `round`; slots run
  `sunuran` vs PvE streak `sunod-sunod`; `Awtomatikong Ikot` for Auto Spin.
  Coin Flip is `Kara o Krus`; Spanish-derived card names (`Alas`, `Sota`,
  `Reyna`, `Hari`; `Puso`, `Diyamante`, `Trebol`, `Ispada`).
- `gl_ES`: normative Galician (RAG/ILG), informal `ti`, decimal comma,
  `«»` quotes. Watch for Spanish interference (`Bieeen`, `jackpots`,
  Castilian clitic habits): pronouns go before the verb after negation,
  subordinators, `así que` and quantifier subjects (`todo … se paga`), and
  after it otherwise (`Déixaas`, `Gárdamas`). Stay neutral toward the player
  (`Dámosche a benvida`, `Xa tes asento`, `doutra persoa`, `Unha persoa
  administradora`) and use label forms where `{amount}` or a count could be
  singular (`Cantidade retirada: …`, `devolvéronche {amount}`). `preto` is
  both "near" and "black", so write `preto de ti/min`. Blackjack buttons are
  infinitives (`Pedir`, `Plantarse`, `Dobrar`, `Dividir`); spin `tirada` vs
  round `rolda`; slots run `secuencia` vs PvE streak `racha`; `None` is
  `Ningunha` (decor/colour slots).
- `af_ZA`: standard Afrikaans (AWS / Taalkommissie), informal `jy` /
  `jou`, decimal comma, `“”` quotes; written from the English source, not
  adapted from nl_NL (Dutch-form scan: `je`, `inzet`, `gewonnen`). Every
  negation closes with `nie`; subordinate clauses are verb-final (`wat
  aanbly`, `dat lyne minder gereeld uitbetaal`), and possessive relatives
  use `wie se`. Compounds are written solid unless long or vowel-clashing
  (`Verstekrolle`, `Spelerpaar`, but `Slotmasjien-instellings`). Opponents
  and other players are neutral (`'n keuse vasgelê`). Count phrases that
  can be 1 use labels, `keer` or `lyn(e)`; seconds as `{seconds} s`.
  `kroepier`, Baccarat `Speler` / `Bankier`, `weddenskap` (bet) vs `inset`
  (amount), `Betaal uit`, `skyfiewaarde`, card suits `harte` / `ruitens` /
  `klawers` / `skoppens`; game names in sentence case (`Kop of stert`,
  `Draak se afdaling`); slots run `opeenvolging` vs PvE streak `reeks`;
  payout queue `wagtou`; `Outodraai` for Auto Spin.
- `be_BY`: standard Belarusian in the official 2008 orthography (not
  тарашкевіца), written from the English source rather than adapted from
  ru_RU / uk_UA; polite plural `вы`, as uk_UA does, so every past form
  addressed to the player is plural (`выйгралі`, `селі`) and never
  gendered; `«»` quotes, decimal comma. Watch for Russian-pattern calques:
  conditional `пры` + locative (`у выпадку перамогі`, `пасля любога
  выйгрышу`), `мэта па прыбытку` (`мэтавы прыбытак`), `памылка пры …`.
  Placeholders follow a colon label or a governing noun (`гульца {player}`,
  `гульню {game}`, `моба {mob}`); counts use labels (`раўндаў:
  {rounds}`); `dragon-settings.columns`/`vines`/`floors` are genitive
  plurals. `крупье` (indeclinable), Baccarat `Гулец` / `Банкір`
  (capitalized as side names), `Забраць выйгрыш`, card indices `К-К` /
  `К-Д`; slots run `камбінацыя` vs PvE streak `серыя`; `Аўтакручэнне`;
  `ЛКМ` / `ПКМ`.
- `hi_IN`: standard conversational Hindi in Devanagari with the loanwords
  Indian game UIs use (गेम, डीलर, चैट, मेनू, सर्वर, टाइमर, स्पिन, रील,
  पेलाइन, कैश आउट, चिप); polite `आप` with `-एँ` imperatives, danda `।`,
  `“”` quotes, Western digits, decimal point. Hindi verbs agree with the
  subject's gender, so nothing addressed to the player (or about another
  player) uses an intransitive perfective, progressive, future or `सकते
  हैं` with a human subject: use the ergative `आपने …`, the dative `आपको …
  होगा / चाहिए`, nominal forms (`आपकी जीत हुई`, `आपकी हार हुई`), passives
  (`… किया जा सकता है`) and the existential `आप सीट पर हैं`. SOV order
  must still keep placeholders in the English order (parentheticals such
  as `(दांव {bet})`); `cards.name` is `{rank} ({suit})` because `का/की`
  would have to agree with the rank. Traditional card names (दुक्की …
  गुलाम, बेगम, बादशाह, इक्का; पान, ईंट, चिड़ी, हुकुम); run `क्रम` vs
  PvE streak `लगातार जीत`. Minecraft does not shape Devanagari, so matras
  and conjuncts need an in-game check before release.
- `mk_MK`: standard literary Macedonian (Cyrillic), written from the
  English source rather than adapted from bg_BG / sr_RS (script scan: no
  ћ/ђ/я/ю/щ/ъ/ь); polite plural `Вие`, so aorist 2nd plural (`победивте`,
  `Изгубивте`, `Веќе седите`) keeps the player gender-neutral; `„“`
  quotes, decimal comma. Definite articles and clitic doubling as the
  language requires (`Подигнете ја добивката`); `occupations.*` are
  definite noun phrases for `finish-editing`; counts use labels (`рунди:
  {rounds}`). `облог` is placed with `става` (not the non-standard
  `влога`); `добивка` is winnings, `профит` is profit. `дилер`, Baccarat
  `Играч` / `Банкар`, `Подигни добивка`, `банка` for the pot, card index
  `П-П` / `П-Д` (Поп / Дама); slots run `комбинација` vs PvE streak
  `низа`; `Автоматско вртење`.
- `az_AZ`: standard literary North Azerbaijani (Latin script), polite
  `siz`, `“”` quotes, decimal comma; written from the English source, not
  adapted from tr_TR (Turkish-form scan: `için`, `değil`, `bahis`,
  `oyuncu`, `menü`). No grammatical gender. No suffix may follow a
  placeholder, so the case ending goes on a governing noun (`{game}
  oyununa`, `{game} oyunundakı`, `{columns} barabana`, `/ncc help
  əmrindən`) and numerals take a singular noun (`{rounds} raund`,
  `{count} ödənişiniz`). `ədəd` for a number (not `rəqəm`, a digit);
  `söndürüldü` for switched off, `AÇIQ` / `BAĞLI` for toggle states.
  `diler`, Baccarat `Oyunçu` / `Bankir`, `mərc`, `Uduşu götür`, roulette
  straight-up `Bir nömrə` (not `Tək`, the Odd bet); slots run
  `ardıcıllıq` vs PvE streak `seriya`; `Avtomatik fırlatma`.
- `eu_ES`: standard Basque (euskara batua), `zu` address (never hika),
  `«»` quotes, decimal comma; imperative buttons (`Egin klik`, `Aukeratu`).
  No case suffix may follow a placeholder, so endings go on a governing
  noun or verb (`{game} jokora`, `{columns} arrabolatan`, `{amount}
  gordetzeko`) or the value follows a colon label; `-ko` adjectives precede
  their noun (`baliozko zenbatekoa`); inanimate purpose takes `-rako`, not
  `-rentzat`. `gehieneko` for max (not `maximo`); typed examples keep a
  parseable `2,5` even though Basque writes `% 2,5`. `krupierra`, Baccarat
  `Jokalaria` / `Bankaria`, `Kobratu`, `sari nagusi` for jackpot, RPS
  `Harri, orri, artazi`, vines `lianak`; slots run `segida` vs PvE streak
  `bolada`; `Bira automatikoa`.
- `sq_AL`: standard literary Albanian (Tosk-based), polite plural `ju`
  for instructions (`Klikoni`, `Fituat`, perfect `jeni ulur` with the
  invariant participle) and the singular imperative for buttons and admin
  items (`Ngrihu`, `Dil`, `Zgjidh monedhën`); `„”` quotes, decimal comma.
  Adjective predicates about the player or a named player are avoided
  (`Zonë e sigurt`, `E ka radhën {player}`). Placeholders cannot take the
  genitive after a linking article, so a classifier noun carries it
  (`e lojës Blackjack`, `e mob-it {mob}`); non-specific indefinite
  objects are not clitic-doubled (`nuk mund të mbulojë një fitim`).
  `krupieri`, Baccarat `Lojtari` / `Bankieri`, `bast`, `Tërhiq fitimin`,
  vines `Liana`; slots run `varg` vs PvE streak `seri`; `Rrotullim
  automatik`.
- `is_IS`: standard Icelandic, informal singular `þú` as Icelandic
  software does (`Smelltu`, `Þú situr nú þegar`) and the infinitive for
  buttons and admin items (`Standa`, `Breyta tímamæli`); `„“` quotes,
  decimal comma. Gender is never assumed for the player or a named player:
  finite verbs replace predicate adjectives (`Þú vannst`, `{player} á
  leik`), and "welcome" becomes `Góða skemmtun í …`. Placeholders cannot
  show case, so they sit in nominative slots, after a colon or in a
  parenthesis. The comma-list game name is quoted where it is inserted
  into running text (`stillingar „Steinn, skæri, blað“`). `gjafari`,
  Baccarat `Leikmaður` / `Banki`, `veðmál`, `Innleysa`; RTP is
  `útborgunarhlutfall` because `endurgreiða` means refund; turn `röð` vs
  round `umferð`; slots run `runa` vs PvE streak `hrina`; vines
  `klifurjurtir`.
- `kk_KZ`: standard literary Kazakh in Cyrillic, polite `Сіз` for
  instructions (`Басыңыз`, `Сіз ұттыңыз`) and verbal nouns for buttons and
  admin items (`Шығу`, `Бәсті қайталау`); `«»` quotes, decimal comma.
  Kazakh has no grammatical gender. Nothing attaches to a placeholder:
  suffixes and harmony-dependent particles (`мен/бен/пен`) cannot follow
  an unknown value, so a governing noun carries the case (`{game}
  ойынына`), ranges use an en dash (`{min}–{max} аралығында`), and names
  sit after a colon or in a parenthesis. `ұтылу` means to lose, so "won"
  is `ұтып алу`; `шығын` is reserved for loss. `дилер`, Baccarat `Ойыншы`
  / `Банкир`, `Барын тігу`, `Ұтысты алу`; slots run `тізбек` vs PvE streak
  `серия`; vines `шырмауық`.
- `ka_GE`: standard literary Georgian in Mkhedruli (no Mtavruli
  capitals, which the Minecraft font may not render), polite plural `თქვენ`
  forms for instructions (`დააწკაპუნეთ`, `აირჩიეთ`) and verbal nouns for
  buttons (`გასვლა`, `ფსონის გამეორება`); `„“` quotes, decimal comma; no
  grammatical gender. The 2pl aorist is spelled like the polite imperative
  (`მოიგეთ` = "you won" / "win!"), so reports of what the player did use a
  label, passive or state form (`გამარჯვება!`, `სკამი დატოვებულია`,
  `თქვენი კარტი: {rank}`). Placeholders sit only in nominative slots: a
  real noun takes the dative or genitive and the value follows a colon
  (`მიაღწევს მიზანს: {amount}`), ranges use an en dash. `დილერი`, Baccarat
  `მოთამაშე` / `ბანკირი`, `მოგების აღება`; slots run `მიმდევრობა` vs PvE
  streak `სერია`; vines `ლიანა` (never `ვაზი`, the grapevine).
- `cy_GB`: standard modern Welsh, formal `chi` with `-wch` imperatives
  (`Cliciwch`, `Dewiswch`, `Teipiwch`) and verb-nouns for buttons (`Gadael`,
  `Ailadrodd bet`); `“ ”` quotes, decimal point (UK style). Initial mutations are
  written in full, including soft mutation after `neu` (`neu leihewch`, `neu
  deipiwch`). A placeholder cannot mutate, so no mutating word precedes a
  non-numeric placeholder: names and games sit after a colon or in
  parentheses (`Croeso i'r gêm: {game}`, `Nifer rhagosodedig newydd
  ({setting}):`); digits and typed keywords are safe. `ei` marks his / her,
  so it never refers to a player, only to things. `deliwr`, Baccarat
  `Chwaraewr` / `Banciwr`, `Casglu enillion`; RTP `dychweliad`, never
  `ad-dalu` (refund); slots run `rhediad` vs PvE streak `cyfres`; vines
  `planhigion dringo`, never `gwinwydd`.
- `bs_BA`: standard ijekavian Bosnian in Latin script, informal `ti`
  like the hr_HR / sr_RS siblings, `„“` quotes, decimal comma; Bosnian UI
  vocabulary (`meni`, `dugme`, `postavke`, `sačuvati`, `server`, `tajmer`,
  `sto`, `sprat`, `kolona`, `makaze`, `procenat`, `vjerovatnoća`,
  `komanda`, `tačno`), never Croatian-only or ekavian forms. Gender-neutral
  toward the player: outcomes are nouns, present tense or passive
  (`Pobjeda!`, `Već sjediš.`, `runda je izgubljena`); welcomes use the
  plural `Dobro došli`. Number placeholders stay out of 1 / 2-4 / 5+
  agreement (colon labels, also for the profile-name length).
  `occupations.*` are genitive and `dragon-settings.columns|vines|floors`
  genitive plural. `diler`; Baccarat `Igrač` / `Bankar`; stake `ulog`, a
  placed bet `opklada`; ace plural `asovi`; slots run `niz` vs PvE streak
  `serija`; `džekpot`.
- `hy_AM`: standard Eastern Armenian (reformed orthography), polite plural
  `Դուք` forms for instructions (`Սեղմեք`, `Ընտրեք`) and infinitives for
  buttons (`Ելք` aside, `Կրկնել խաղադրույքը`); `«»` quotes, decimal comma;
  Armenian punctuation: `։` ends every sentence (questions too), `՞` sits on
  the questioned word, `՝` introduces a label value. No grammatical gender.
  Placeholders take no case ending or article: they follow `՝`, sit in
  parentheses, or precede the noun that carries the ending (`{game} խաղին`,
  `«{name}» անունով`); the article after our own words follows the next
  sound (`շահումն ավտոմատ`). `դիլեր`, Baccarat `Խաղացող` / `Բանկիր`,
  `Ստանալ շահումը`; slot "return" is `վճարում`, RTP `Խաղացողին վերադարձի
  տոկոս`; slots run `հաջորդականություն` vs PvE streak `սերիա`; vines
  `լիանաներ`; native court cards `Զինվոր` / `Թագուհի` / `Թագավոր`.
- `uz_UZ`: standard literary Uzbek in the official Latin alphabet, with
  `oʻ` / `gʻ` written with U+02BB and the tutuq belgisi with U+02BC (never
  ASCII apostrophes); polite `Siz` for instructions (`Bosing`, `Tanlang`,
  `Yozing`) and verbal nouns for buttons; `«»` quotes, decimal comma. No
  grammatical gender. Nothing attaches to a placeholder: a governing noun
  or postposition carries the case (`{game} oʻyiniga`, `{amount} uchun`,
  `{setting} sonining`), numbers take the separate counter `ta`, ranges use
  an en dash, and a digit ordinal keeps its hyphen (`{index}-fishka`);
  suffixes are never written apart from their word (`Vault plaginidan`).
  `diler`, Baccarat `Oʻyinchi` / `Bankir`, `stavka`, `Yutuqni olish`;
  slots run `ketma-ketlik` vs PvE streak `seriya`; vines `chirmoviqlar`;
  suits `yurak` / `gʻisht` / `chillak` / `qargʻa`.
- `sw_KE`: standard Kiswahili sanifu as used in Kenyan software, with
  plain imperatives for instructions (`Bofya`, `Chagua`, `Andika`), verbal
  nouns for toggles, `“ ”` quotes and a decimal point (`2.5%`, `0.95:1`).
  No grammatical gender and no gendered vocatives. Noun-class agreement
  never depends on a placeholder: the governing noun carries the concord
  (`Kiasi cha {currency} hakitoshi`, `Zamu ya {player}`), and counts use
  labels or noun + digit (`reeli {columns}`). `mgawaji`, Baccarat
  `Mchezaji` / `Benki`, `dau` / `madau`, `Chukua ushindi`, `chungu` for
  the pot; slots run `msururu` vs PvE streak `mfululizo`; vines
  `mitambaa`; `Ruleti`; suits `kopa` / `uru` / `karanga` / `shupaza`.
- `ga_IE`: standard Irish (An Caighdeán Oifigiúil), singular `tú` with
  plain imperatives (`Cliceáil`, `Roghnaigh`, `Clóscríobh`), `“ ”` quotes
  and a decimal point. Initial mutations follow the Caighdeán (eclipsis
  after `leis an` / `chuig an` / `ar an`, lenition after `do`, `sa`, `aon`),
  but a placeholder can never mutate, so no mutating word or numeral rule
  ever governs one: colon labels (`Seal: {player}`, `Geall: {amount}`) and
  nouns whose initial never shows a mutation (`{n} líne`, `{n} ró`, `{n}
  ríl`). `déileálaí`, Baccarat `Imreoir` / `Baincéir`, `geall` / `geallta`,
  `Bailigh an t-airgead`, `airgead buaite`; slots run `seicheamh` vs PvE
  streak `sraith`; vines `féithleoga`; RTP `ráta íocaíochta` (never
  `aisíoc`, the refund word); suits `hartaí` / `muileata` / `triuf` /
  `spéireata`.
- `mn_MN`: standard Khalkha Mongolian in Cyrillic, polite `Та` with
  polite imperatives (`дарна уу`, `бичнэ үү`, `сонгоно уу`) and verbal
  nouns for buttons (`Гарах`, `Эргүүлэх`), `«»` quotes, decimal comma
  (`0,95:1`, `2,5%`). No grammatical gender. Case endings follow vowel
  harmony and the stem's last sound, so none is ever attached to a
  placeholder: colon labels (`Ээлж: {player}`), a governing noun or
  postposition (`{game} болох`, `{columns} барабанд`), en-dash ranges, and
  only the invariant digit marker `-р` (`{index}-р`). `дилер`, Baccarat
  `Тоглогч` / `Банкир`, `бооцоо`, `Хожлоо авах`, `сан` for the pot; slots
  run `дараалал` vs PvE streak `цуврал`, auto-spin batch `багц`; vines
  `ороонго`; RTP `тоглогчид олгох төлбөрийн хувь`, kept apart from the
  refund `буцаан олгох`; cards Боол / Хатан / Ноён / Тамга.
- `bn_BD`: standard Bangladeshi Bengali, formal `আপনি` with `-উন`
  imperatives (`ক্লিক করুন`, `বেছে নিন`, `লিখুন`) and honorific agreement
  for players (not for the dealer), sentence-final danda `।`, ASCII digits,
  decimal point, `“ ”` quotes. No grammatical gender. No case ending or
  classifier is ever attached to a placeholder: colon or parenthesised
  labels, or a separate following word (`{rounds} রাউন্ড`, `{spins} বার`).
  `ডিলার`, Baccarat `খেলোয়াড়` / `ব্যাংকার`, `বাজি`, `জেতা অর্থ তুলুন`,
  `পট`; slots run `ক্রম` vs PvE streak `টানা জয়`, auto-spin batch `দফা`;
  vines `লতা`; RTP `খেলোয়াড়কে প্রদানের হার`, kept apart from the refund
  `ফেরত`; overflow drop `কাছে মাটিতে ফেলুন` (never discard); traditional
  card names (গোলাম / বিবি / সাহেব / টেক্কা; হরতন / রুইতন / চিড়িতন /
  ইস্কাপন).
- `ta_IN`: standard written Tamil as used in Tamil Nadu software, polite
  `-ங்கள்` instructions in lore and messages and plain imperative stems on
  short buttons, ASCII digits, decimal point, `“ ”` quotes. No gendered
  forms for the player. No case suffix is ever attached to a placeholder:
  colon labels, `என்ற` constructions and a separate following word
  (`{rounds} சுற்றுகள்`). Sandhi doubling after an infinitive is written
  before `கிளிக்`, `போதுமான` and native hard-initial words (`தேர்ந்தெடுக்கக்
  கிளிக் செய்யுங்கள்`). `டீலர்`, Baccarat `வீரர்` / `வங்கியாளர்`,
  `பந்தயம்`, `வெற்றித் தொகை`, `பாட்`; slots run `வரிசை` vs PvE streak
  `தொடர் வெற்றி`, row `நிரை`, auto-spin batch `தொகுப்பு`; vines
  `படர்கொடிகள்`; RTP `வீரருக்கான செலுத்துகை விகிதம்`, kept apart from the
  refund `திருப்பித் தரப்பட்டது`; OFF `முடக்கத்தில்`; Tamil card names
  (ஜாக்கி / ராணி / ராஜா / ஏஸ்; ஆட்டின் / டைமன் / கிளாவர் / இஸ்பேடு).
- `nn_NO`: Norwegian Nynorsk (current official norm), informal `du`
  with plain imperatives (`Klikk`, `Vel`, `Skriv`), « » quotes, decimal
  comma (`0,95:1`, `2,5 %`), a space before `...`. Nynorsk forms throughout,
  never Bokmål (`ikkje`, `berre`, `frå`, `allereie`, `høgd`, `storleik`),
  prepositional genitives instead of s-genitives (`fordelen til huset`,
  `turen til {player}`), pronouns by grammatical gender (innsats → han,
  utbetaling / forsikring → ho), and neuter agreement with `spinn` /
  `autospinn` (`aktivt`). `dealer`, Baccarat `Spelar` / `Bank`, `innsats`,
  `Ta ut`, `pott`; slots run `serie` vs PvE streak `rekkje`, auto-spin batch
  `omgang`; vines `klatreplantar` (plante is masculine); RTP
  `tilbakebetaling til spelaren`, kept apart from `refundert`.
- `eo_UY`: Esperanto (Minecraft's locale code), standard Fundamento
  grammar, `vi` with `-u` volitive imperatives (`Klaku`, `Elektu`,
  `Tajpu`), “ ” quotes, decimal comma (`0,95:1`, `2,5%`). A placeholder can
  never carry the accusative `-n` or plural `-j`, so values put it after a
  colon label (`Gajno: {amount}`), after a preposition (`de {player}`,
  `al {game}`) or before a separate noun (`{spins} turnojn`). `krupiero`,
  Baccarat `Ludanto` / `Bankisto`, `veto`, `Ĉion veti`, `Reveti`,
  `Enkasigi`, `poto`; slots run `sinsekvo` vs PvE streak `serio` /
  `venkoserio`, auto-spin batch `aro`; vines `lianoj`; RTP `elpaga procento`,
  kept apart from the refund verb `repagi`.

Do not mix registers inside one catalog. A deliberate register change is a
full-catalog review, not an incidental edit.

- `tt_RU`: literary Tatar (Cyrillic). Address and form:
  - polite `Сез` with `-ыгыз/-егез` imperatives; verbal-noun button labels;
  - placeholders never take case suffixes (governing noun or colon label);
  - clicks spelled out (`сул/уң төймә белән басыгыз`), never ЛКМ/ПКМ;
  - decimal comma.

  Terms:
  - `пункт` = menu option, `вариант` = mob variant; default `килешү буенча`;
  - slots run `тезмә` vs PvE `серия`.
- `ba_RU`: literary Bashkir (`ә ө ү ң һ ҡ ғ ҙ ҫ`). Address and form:
  - polite `Һеҙ` (`-ығыҙ/-егеҙ`); unsuffixed placeholders;
  - clicks spelled out (`һул/уң төймә`); decimal comma.

  Terms:
  - `cards.name` = `{rank} ({suit})`; default `килешеү буйынса`;
  - run `теҙмә` vs `серия`.
- `ky_KG`: literary Kyrgyz (no Kazakh letters). Address and form:
  - polite `Сиз` (`-ңыз`); unsuffixed placeholders;
  - clicks spelled out (`сол/оң баскыч`); decimal comma.

  Terms:
  - toggle state `КҮЙҮК/ӨЧҮК`, but setting values `Күйгүзүлгөн/Өчүрүлгөн`;
  - run `тизмек` vs `серия`.
- `cv_CU`: modern literary Chuvash, Cyrillic `ӑ ӗ ҫ ӳ`. Address and form:
  - check for Latin look-alikes;
  - polite `Эсир`; labels as `-асси/-ни` action nouns;
  - unsuffixed placeholders; decimal comma; « ».

  Terms:
  - default `яланхи`; run `ярӑм` vs `сери`.
  - Minecraft's region code `cv_CU` is kept for client auto-detect.
- `mt_MT`: standard Maltese. Address and form:
  - informal 2sg imperatives (`Ikklikkja`, `Ikteb`);
  - no gendered predicates on the player;
  - placeholders behind a governing noun or colon label;
  - decimal point.

  Terms:
  - established loans kept (`dealer`, `All-in`, `Slots`, `Mines`);
  - `cards.name` = `{rank} ta' {suit}`; run `sekwenza` vs `serje ta' rebħ`.

  System failures are impersonal (`ma setax jiġi …`), never `Fallejt`
  ("you failed").
- `gd_GB`: Scottish Gaelic (GOC grave accents). Address and form:
  - informal `thu`;
  - no mutating word directly before a placeholder (colon labels,
    parentheses, invariant prepositions); counts as labels;
  - decimal point; “ ”.

  Terms:
  - `cards.name` = `{rank} ({suit})`;
  - run `ruith` vs row `sreath` vs streak `sreath bhuannachdan`.
- `kw_GB`: Standard Written Form Cornish. Address and form:
  - polite plural `hwi` (`-ewgh` imperatives, `agas`);
  - participle-based reports; no mutating word before a placeholder;
  - decimal point; “ ”.

  Terms:
  - "no X" is `Nyns eus X vyth` / `heb X`, never a bare `X vyth`;
  - run `resek` vs `kevres gwayn`.
- `br_FR`: peurunvan Breton. Address and form:
  - polite `c'hwi` (`-it` imperatives);
  - no article or mutating word before a placeholder;
  - decimal comma; « ».

  Terms:
  - RPS throw `taoladenn` kept apart from table `taol`;
  - run `steudad` vs `heuliad gounidoù`.

  A passive `gant X` means "by X". Do not use it for the dealer whose
  settings changed.
- `lb_LU`: Luxembourgish 2019 orthography with the n-rule. Address and form:
  - informal `du`; capitalised nouns;
  - no article before a placeholder; decimal comma; „“.

  Terms:
  - `sécher` = safe (not `séier`); row `Zeil`;
  - run `Sequenz` vs `Serie`.
- `fo_FO`: written Faroese. Address and form:
  - informal `tú` imperatives (`Trýst`, `Vel`, `Skriva`);
  - placeholders only after colon labels or parentheses;
  - gender-neutral toward the player (welcome = `Góða hugnan!`, not
    `vælkomin`);
  - decimal comma; „“.

  Terms: row `rað`, run `keta`, streak `vinningsfylgi`.
- `fy_NL`: West Frisian (current spelling; accents kept on capitals
  `Û Ô Ú`). Address and form:
  - polite `jo`; gender-neutral generics; decimal comma; „”.
  - Dutch-interference checks: `loftsklik`, `jild`, `net`, `gjin`,
    `besykje`.

  Terms: row `rige`, run `searje`, streak `winreeks`; `ûnbeheind`
  everywhere.
- `nds_DE`: Northern Low Saxon, Sass-based spelling. Address and form:
  - informal `du`; capitalised nouns; decimal comma; „“.

  Terms:
  - "reached" = `ankamen` (never `rekent` = calculated);
  - row `Reeg`, run `Keed`, streak `Winnserie`.
- `li_LI`: general Limburgish in Veldeke-style spelling (Dutch `ij` →
  `ie`). Address and form:
  - informal `doe`; decimal comma; „”.

  Terms:
  - Mines = `Miene`; row `rie`, run `serie`, streak `winreeks`;
  - refund `trökbetaold`, kept apart from the Slots return.
- `oc_FR`: Occitan, classical norm, Languedocien. Address and form:
  - 2pl `vos` imperatives; gender-neutral address;
  - no article or elidable word before a placeholder; decimal comma; « ».

  Terms: row `rengada`, run `seguida`, streak `seria de victòrias`.
- `ast_ES`: ALLA standard Asturian. Address and form:
  - informal 2sg; Asturian simple preterite (`Ganasti` / `Perdisti`);
  - gender-neutral; no article before a placeholder;
  - decimal comma; « » ¡ ¿.

  Terms:
  - row `fila`, run `riestra`, streak `racha`;
  - `Nenguna` (admin.none) vs `Res` (mob-settings.none) is deliberate.
- `vec_IT`: Venetian central koiné, simplified GVU-style spelling without
  `ƚ`. Address and form:
  - informal 2sg with subject clitics; gender-neutral;
  - no article before a placeholder; decimal comma; « ».

  Terms:
  - Venetian `-al`, not Italian `-ale`; timer `cronometro`;
  - row `riga`, run `sequensa`, streak `serie`.
- `szl`: Silesian in the Ślabikŏrzowy szrajbōnek. Address and form:
  - informal 2sg; gender-neutral (no player-directed past tense);
  - colon labels; decimal comma; „ ”.
  - Feminine accusative: adjective `-õ` + noun `-ã`.

  Terms:
  - turn `kolej` (not `kolejka` = queue); avoid `podwiela` for "before";
  - row `rzōnd`, run `ciōng`, streak `seryjŏ`.
- `yo_NG`: standard Yoruba with full tone marks and subdots, NFC. Address
  and form:
  - 2sg `o`; gender-neutral pronouns;
  - decimal point (the parser accepts `2.5%`); “ ”.

  Terms:
  - click `tẹ̀` (low tone); refuse `kọ̀` (not `kọ` = write);
  - turn `ìgbà` vs session `àsìkò eré`;
  - row `ọ̀wọ́`, run `ìsopọ̀`, streak `ìtẹ̀léra ìborí`.
- `ig_NG`: Standard Igbo, Ọnwụ orthography with dotted vowels and no tone
  marks. Address and form:
  - 2sg `ị/i`; gender-neutral; decimal point; “ ”.
  - The impersonal subject `E/A` is a separate word before perfect verbs;
    the joined form is a negative imperative.

  Terms:
  - Baccarat odds labels are nouns (`Mmeri …`), not past tense;
  - row `ahịrị`, run `njikọ`, streak `usoro mmeri`.
- `so_SO`: Standard Somali (1972 Latin orthography). Address and form:
  - 2sg; generic third-person player references pluralised or impersonal
    (no masculine default);
  - decimal point; “ ”.

  Terms:
  - move a thing = `guuri` (not `guur`); never `guddi` (committee) for a
    board;
  - row `saf`, run `silsilad`, streak `guulo isku xigta`.
- `lo_LA`: Standard Lao (Vientiane). Address and form:
  - polite neutral `ທ່ານ`; clause spacing;
  - **no sentence-final full stop** (Lao convention, so most values lack
    final punctuation by design);
  - no Lao letter directly after a placeholder; decimal point; “ ”.

  Terms: row `ແຖວ`, run `ລຽນຕິດ`, streak `ການຊະນະຕິດຕໍ່ກັນ`.
- `kn_IN`: standard written Kannada (software register, established loans).
  Address and form:
  - polite `ನೀವು`; generic player plural;
  - no Kannada letter directly after a placeholder;
  - ZWNJ only where standard (loan + suffix, e.g. `ಡೀಲರ್‌ಗೆ`), so it is
    not an invisible-character defect;
  - decimal point; “ ”.

  Terms:
  - Baccarat side labels as nouns;
  - row `ಸಾಲು`, run `ಸರಣಿ`, streak `ಸತತ ಗೆಲುವು`.
- `haw_US`: modern standard Hawaiian. Address and form:
  - ʻokina is U+02BB, never an apostrophe or ‘; kahakō; NFC;
  - 2sg `ʻoe`, a/o-class possessives; gender-neutral; decimal point; “ ”.

  Terms:
  - win `eo` / lose `pio`; chance `pākēneka` (not `manawa`);
  - row `lālani`, run `kaʻina`, streak `lanakila hoʻomau`.
- `se_NO`: Northern Sámi standard orthography, NFC. Address and form:
  - 2sg `don`; passive `-juvvo-` status messages;
  - no case ending on a placeholder; decimal comma; « ».

  Terms:
  - "cost" must not use `máksit` (pay); server `bálvá`, menu `fállu`,
    click `coahkkal`;
  - row `ráidu`, run `joavku`, streak `vuoitoráidu`.
- `la_LA`: classical-based Latin with Vicipaedia-style coinages and no
  macrons. Address and form:
  - 2sg imperatives; no participle agreeing with the player;
  - Arabic digits for game numbers; decimal comma; « ».

  Terms:
  - refund button `Pignora recipe` (not `Redde`); "nearby" `iuxta te`
    (`prope` + verb = "almost");
  - row `ordo`, run `series`, streak `victoriae continuae`.

### Right-to-left locales (ar_SA, fa_IR, he_IL, yi_DE)

Minecraft's client bidi-reorders and Arabic-shapes every line itself (see
`benchmarks/RTL-INVESTIGATION.md`). `LocalizationCli` enforces the rules
below for RTL locales (`RtlRules`):

- **Each line must start with an RTL word.** The client takes a line's
  direction from its first strong character, and placeholders count as
  left-to-right (they are often player/dealer names). Put a word before a
  leading `{placeholder}`, `Vault` or `/ncc`; never reorder Class A tokens.
- **No bidi controls** (RLM/LRM/ALM, isolates, embeddings, ZWJ) in any
  catalog: Minecraft draws them as visible boxes. ZWNJ is allowed (zero
  width; Persian needs it).
- **No combining diacritics in ar/fa/he** (harakat, niqqud): Minecraft's
  font has no mark positioning. Yiddish writes pointed letters as
  Alphabetic Presentation Forms (U+FB1D–FB4F), which is NFC-unstable by
  design.
- In Hebrew, a hyphen before `1` reads as the `-1` sentinel (Java `\w` is
  ASCII-only): write `מ־1` with a maqaf, not `מ-1`.
- Write a signed amount as English does (`-{amount}`, `+{amount}`). At run time
  `RightToLeftSigns` moves a sign that follows RTL text to just after its
  number (`5- emeralds`), which the client's bidi pass draws as `-5`; a sign
  before the number would be drawn on its far side (`emeralds 5-`).

Voices: `ar_SA` Modern Standard Arabic, masculine generic imperatives;
`fa_IR` Iranian Persian, formal `شما`; `he_IL` gender-neutral infinitive
or impersonal UI (`לחיצה ל…`, `יש ל…`); `yi_DE` YIVO spelling, `דו`.
Terms: dealer `الموزع` / `دیلر` / `דילר` / `דילער`; banker `المصرف` /
`بانکدار` / `בנקאי` / `באַנקיר`; vines `النباتات المتسلقة` / `پیچک` /
`מטפסים` / `ליאַנעס`; Slots run vs PvE streak: ar `تتابع`/`سلسلة`, fa
`توالی`/`زنجیره`, he `רצף` (both), yi `קײט`/`סעריע`.

## I. Consistency lookup for targeted work

Reading physically nearby YAML entries is not sufficient — real defects in
this catalog have come from the *same* English concept being translated two
different ways in *different, non-adjacent* sections (e.g. a term correct
in the game-table strings but wrong in the admin menu or the commands
section, dozens of lines away).

For a targeted refinement or delta translation, before finalizing a
translated value, search the **entire target catalog** — not just nearby
lines — for:

- The same English concept elsewhere (`rg -i "dealer" src/main/resources/lang/de_DE.yml`
  to check every existing rendering of a glossary term you're about to
  reuse or introduce).
- Related established translations (`rg -n "crupiê" src/main/resources/lang/pt_BR.yml`
  to confirm you're not about to introduce a second, inconsistent term for
  the same role).
- Glossary-pinned terminology (§H) — confirm the pin, not a plausible
  synonym, is what's actually used.
- Repeated UI concepts (e.g. every settings-prompt key that says "in chat"
  in English — confirm all of them keep it, not just the one you're
  editing).

Physical adjacency in the YAML file does not count as sufficient consistency
review on its own.

## J. Numeric preservation

Not all numbers are the same kind of "must preserve exactly." Split by
category:

### Parser literals

Must remain byte-exact — these are read by code, not by a human:

- `-1` (the unlimited sentinel)
- Any other command/input syntax numeral a player must type verbatim

### Game quantities / odds / exact semantic numbers

Must preserve exact meaning and association with what they quantify, but
locale punctuation (decimal comma vs. decimal point, digit grouping) is
acceptable **only** where the value is display prose, not something parsed
by code. Examples: percentages, multipliers, odds (`11:1`), hand/chain
counts. Verify in Java whether a given numeric display value is ever parsed
back from that same string before assuming punctuation is free to localize.

### Ordinary prose numerals

May move grammatically as long as their meaning and association with the
right noun/quantity remain intact. Do not enforce positional identity with
the English word order when the target language's grammar requires
reordering a numeral relative to its noun.

## K. Source/runtime defect escape hatch

Localization must not paper over a Java or template composition defect by
inventing an increasingly strained translation-only workaround. If you
discover that:

- Java inserts an already-complete localized sentence into another
  sentence's template placeholder (producing a doubled/grammatically broken
  result in every language, regardless of translation quality);
- a placeholder receives the wrong semantic object for the sentence it sits
  in;
- localization composition duplicates grammar (e.g. two full sentences
  concatenated where only one was intended);
- the English source/template structure is intrinsically untranslatable
  because of a code defect, not a wording choice;

then:

1. Flag the affected key and Java call site to the developer instead of
   inventing a locale-specific wording hack to hide the bug.
2. Do not fabricate a workaround that happens to look less broken in one
   language than in others — that hides the underlying defect rather than
   fixing it.
3. Keep the translation faithful to the intended atomic meaning of the
   fragment you *can* control, where possible.
4. Separate this class of finding from ordinary translation-quality
   findings in any review report — it is a source/runtime bug, not a
   candidate defect, and should not be scored against any translation
   candidate.

**Verified example:** `dragon-settings.updated-detailed` and
`blackjack-settings.updated-detailed` are shared VERBOSE-mode templates
(`{setting} to {value}.` / `{setting} to: &e{value}&a.`) whose Java call
sites substitute an *already-complete, already-localized* sentence (e.g.
the rendered `dragon-settings.floors-updated`, "Dragon Descent floors
updated.") into the `{setting}` placeholder. The result reads as a doubled,
grammatically broken sentence in every locale no matter how the template
itself is translated (e.g. "...actualizado. a: PvP."). No candidate
translation can fix this through wording alone; it needs a Java/template
fix (stop composing a full sentence into another sentence's placeholder).
Treat any future instance of this same pattern the same way: as a
source-defect report, not a translation-quality finding.

## L. Review severity and promotion gates

Classify concrete findings using this priority order — higher tiers block
promotion regardless of how many lower-tier advantages a candidate has
elsewhere:

### Tier 0 — structural/runtime

- Invalid YAML
- Missing/extra key
- Damaged placeholder
- Formatting/interleaving defect (§E)
- Protected literal (Class B) alteration
- Executable command/parser (Class A) alteration
- Machine-readable value corruption

A key with a Tier 0 defect cannot be promoted until corrected.

### Tier 1 — semantic

- Wrong actor/recipient
- Wrong action
- Wrong game mechanic
- Wrong timing/tense (§C)
- Negation reversal
- Wrong quantity/odds/payout
- A dropped actionable clause (§G)
- Source-language residue that changes or obscures meaning (§F)
- Materially wrong regional interpretation (locale variant)

A key with a Tier 1 defect cannot be promoted until corrected.

### Tier 2 — terminology/consistency

- Glossary conflict (§H)
- Mixed register
- Recurring term inconsistency
- Gameplay/admin terminology drift (the same concept translated two
  different ways in different sections)

### Tier 3 — naturalness/polish

- Awkward but correct wording
- Punctuation, capitalization, verbosity
- Lost humor/tone where the source was intentionally playful

**A lower-tier advantage never compensates for a higher-tier defect.** Do
not select a whole-catalog "winner" purely by counting stylistic (Tier 3)
wins — a candidate with one Tier 1 rule error is not made superior by many
Tier 3 wins elsewhere. See `REVIEW_PROTOCOL.md` for how this hierarchy
drives multi-candidate adjudication and per-locale outcomes.

## M. Proportional independent review

Review requirements scale with the operation type (§A) — do not require
heavyweight review for trivial maintenance, and do not skip it for
higher-risk operations.

### Routine approved English delta

Require:

- Mechanical validation of the full catalogs (`localizationCheck`).
- Self-review of the changed keys (§E, §F).
- Java inspection for any key touching semantic-context concepts (§C).

A second independent reviewer is not required for every trivial maintenance
change.

### Targeted refinement

Require:

- Mechanical validation.
- Independent review of **every** changed key (not a sample).
- Java inspection for any high-risk semantic concept touched.

### New locale / full benchmark

Require:

- Full structural validation.
- Protected-token validation (§D, §E).
- Source-language residue scan (§F).
- Terminology consistency checks (§H, §I).
- Exhaustive review of every Tier 0/Tier 1 finding (never a sample of
  those, even if the rest of the review is sampled).
- Blind or independent adjudication for meaningful candidate disagreements
  — see `REVIEW_PROTOCOL.md`.
- Native review where a candidate disagreement remains materially semantic
  after independent adjudication, or where every candidate is questionable
  on the same key.

### Promotion

Require:

- Exhaustive review of every key actually being promoted (not the whole
  candidate if only some keys are promoted).
- Successful validation of the final *merged* result — validating the
  candidate in isolation is not sufficient once it's merged with production
  and/or another candidate.

## N. Candidate immutability and provenance

Once a benchmark candidate has been frozen (its manifest records a hash) and
reviewed, do not modify it in place. Follow-up work creates a new run/version
or a targeted-refinement candidate instead — this keeps every review
traceable to an exact, unchanging set of bytes.

Each benchmark run should preserve enough metadata to be reproducible, where
practical:

- Run ID
- Date
- Operation type (§A)
- English source path/hash
- Production baseline hashes
- Candidate file hashes
- Provider/model provenance
- Prompt/protocol version
- Locale
- Exact scope/allowlist (for a targeted refinement)
- Validation result
- Review result

Provider/model provenance should be preserved for auditability (it's part
of the run's metadata), but candidate identity must be hidden from any
blind linguistic adjudication step — see `REVIEW_PROTOCOL.md`'s blind
labeling rules. Use neutral reviewer-facing labels (e.g. "Candidate A" /
"Candidate B"), never a label that reveals or hints at provenance, during
blind review.

## O. Stale-baseline guard

Before promoting any previously-reviewed key:

1. Verify the current production value still matches the production
   baseline that was recorded when that candidate/key was reviewed.
2. Verify the current English source still matches the English source
   snapshot the candidate was generated/reviewed against.
3. If either changed since the review, mark the key **stale** and require
   re-review before promoting it — do not blindly apply an old reviewed
   patch onto a baseline that has since moved.

This matters most for a targeted refinement or hybrid promotion that sits
between review and promotion for any length of time, or where production
receives an unrelated approved-delta edit in the meantime.

## P. Hybrid promotion

Per-key hybrid promotion is explicitly supported and often the right
outcome — do not force a whole-file "winner" when the evidence supports a
mix. A production locale catalog may validly be composed, key by key, from:

- Existing production values
- Candidate A values
- Candidate B values
- Manually reviewed overrides

Promotion records should preserve key-level provenance where practical (which
source each promoted key came from), so a later stale-baseline check or audit
can trace any given production value back to the review that approved it.
See `REVIEW_PROTOCOL.md` for the full hybrid-selection and promotion-record
process.

## Commands

Validate without network access:

```powershell
.\gradlew.bat localizationCheck
```

For multi-candidate comparison, blind review, and promotion mechanics, see
`REVIEW_PROTOCOL.md`. Generated candidates and review artifacts stay in the
Git-ignored `tools/localization/benchmarks/` directory. Routine maintenance
should operate on the exact changed keys rather than invoking a full rewrite.
