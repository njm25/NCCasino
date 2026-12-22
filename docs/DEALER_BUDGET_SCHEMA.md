# Dealer budget: stored schema and recovery

Phase 2 of `BOUNDED_LIABILITY_DESIGN.md`. This document is the reference for
what NCCasino stores about a limited dealer's money, why it is stored that
way, and what happens when a file is damaged, hand-edited, or written by an
older version.

## Two files, two meanings

Dealer economics are deliberately split from dealer configuration.

| Where | What it holds | Who writes it |
| --- | --- | --- |
| `config.yml` → `dealers.<name>.budget` | Risk *policy*: mode, underwriting baseline, guaranteed rounds, refill settings | An administrator |
| `data/dealer-budgets.yml` | *Money*: live balance, active reservations, escrowed stakes, refill clock | NCCasino |

Editing policy never moves a balance, and a balance change never rewrites
configuration. NCCasino does not rewrite `config.yml` because a value in it is
invalid — it reports the problem and fails closed for that dealer instead.

## Configuration

```yaml
dealers:
  highroller:
    budget:
      mode: UNLIMITED              # UNLIMITED | LIMITED
      underwriting-baseline: 5000  # LIMITED only
      guaranteed-worst-case-rounds: 1
      refill-mode: NONE            # NONE | ADD | RESET
      refill-amount: 100           # ADD
      refill-period: 1h            # ADD, RESET
      refill-cap: 10000            # ADD, optional
      reset-target: 5000           # RESET
```

An absent `budget:` block means `UNLIMITED` with no refill, which is exactly
pre-Phase-2 behavior. Every existing dealer therefore keeps working unchanged
until an administrator opts it in.

### Validation

Invalid values are reported once per dealer per session with the exact
configuration path, and never damage stored balances:

- An unreadable `mode` falls back to `UNLIMITED`.
- A `LIMITED` dealer with no usable `underwriting-baseline` is **unusable**: it
  refuses every commitment with `CONFIGURATION_INVALID` rather than
  underwriting real money on a guessed baseline.
- `guaranteed-worst-case-rounds` below 1, non-numeric, or absent falls back to
  1; an implausibly large value clamps to `Integer.MAX_VALUE`.
- An unusable `refill-amount` or `reset-target` disables that refill; it never
  wipes or reduces a funded dealer.
- A `refill-period` shorter than 60s clamps to 60s.

## The escrow model (version 3)

A bet that is not finished is not part of the dealer's budget.

- **Placing a bet.** The stake is held aside in *escrow*. It is still the
  player's money and is never counted in `live-balance`. The dealer reserves
  that bet's own largest possible **net** win (payout minus stake) from its
  *own* unreserved money: `live-balance - reserved`. There is no credit for
  this stake, for another player's stake, or for a hedge (Red and Black, Player
  and Banker are each reserved in full). If the dealer's own money cannot cover
  the net win, the bet is refused before anything is taken.
- **Undo, refund, teardown refund, disconnect refund.** The stake leaves
  escrow back to the player and that bet's reservation is released. This never
  touches the dealer's own money, so the budget can never refuse it for
  funding. The only way it can fail is a failed write of the budget file; an
  Undo then leaves the bet on the table and tells the player (nothing is handed
  back that the books do not record). A refund through `settle`/`refund` that
  fails to write is held in memory and retried before the dealer accepts any
  new bet.
- **Settlement.** With `S` the escrowed stake, `R` the reservation and `P` the
  gross payout:
  - `P <= S` (loss, push, partial return): the player gets `P` out of escrow,
    the rest (`S - P`) moves into `live-balance`.
  - `P > S` (win): the player gets `S` back from escrow plus the net win
    `P - S` debited from `live-balance`: first from `R`, then, for anything
    beyond `R`, from the dealer's free money (`live-balance` minus every
    *other* reservation). Only what free money cannot cover is recorded as a
    **shortfall** (below), so the books stay exact; the player is still paid
    in full. Another bet's reservation is never touched.

The invariant is unchanged and now simpler to keep: `reserved <= live-balance`,
and the escrow total is exactly the sum of the stakes of the bets that are
still open.

### Each game's net-win figure

Games still describe a commitment as an `Exposure(stake, gross ceiling)` and
settle with the gross payout; the store derives the net part.

| Game | Reservation (net win) | Notes |
| --- | --- | --- |
| Roulette | Sum over the player's bets of each bet's own best net win, priced alone against all 37 pockets: straight-up 35x, dozen/row 2x, even-money 1x | Hedges are not netted. Undo lowers it by exactly the undone bet's share. One reservation per player table. |
| Baccarat | Sum over options of each option's own best net win: Player 1x, Banker 0.95x, Tie 8x, each pair 11x | A Tie returns Player/Banker stakes (net 0). Item mode rounds the gross ceiling up to a whole item. |
| Blackjack opening hand | 1.5x the hand's stake | A natural pays 3:2. |
| Blackjack split hand | 1.5x, or 1x when a split 21 is not a blackjack | Own reservation per split, id with an attempt counter. |
| Blackjack double | 1x the extra stake | Own reservation per double, id with an attempt counter. A doubled hand cannot be a natural. Its payout is split between the hand's and the double's reservations by stake, and both settle in one store transaction. The max-loss-per-round tier is judged on the whole doubled hand (2x the doubled wager, net), not on the double alone. |
| Blackjack insurance | 2x the insurance stake | Own reservation, id with an attempt counter. |
| Mines | Next cash-out value minus the stake | Grows tile by tile with no new stake. The cash-out value is rounded **up** to 6 decimals from the same doubles the game pays with (`ProgressiveLiability.payoutCeiling`), so it always covers the payout. |
| Dragon Descent | Next floor's pot minus the stake | Grows floor by floor. Rounded up like Mines, covering both the Vault (`bd x bd`) and the double (`totalBet * multiplier`) cash-out. |
| Coin Flip, Rock Paper Scissors | Next round's pot minus the original stake | Grows round by round. |
| Slots | Top possible payout of the spin minus the spin's total bet | One reservation per spin attempt. |

A pending payout, a progressive pot already won, and any delivery retry do not
touch the budget again: settlement happens once, when the result is awarded.

## `data/dealer-budgets.yml`

```yaml
version: 3
dealers:
  highroller:
    live-balance: "1000.000000"
    refill-boundary: 1735689600
    baseline-initialized: 1735689600
    reservations:
    - id: "highroller|<player-uuid>|spin-7"
      player: "<player-uuid>"
      game: "Slots"
      amount: "225.000000"          # the bet's largest net win
      escrowed-stake: "25.000000"   # the player's stake, held aside
      applied-operations:
      - "session-7-operation-1"
      - "session-7-reduce-2"
      settlement-payout: "125.000000" # only while an awarded result awaits settlement
      created: 1735689600
      currency-mode: STANDARD
      currency-material: EMERALD
      currency-name: "Casino Token"
    settled:
    - id: "highroller|<player-uuid>|spin-6"
      settled-at: 1735689650
    shortfalls:
    - reservation-id: "highroller|<player-uuid>|spin-9"
      amount: "499.000000"
      recorded-at: 1735689700
```

`settled` is the bounded tombstone list (see Idempotency, below): commitment
ids that have already been settled and must never be recreated as a fresh
reservation. `shortfalls` is new in version 2 (see below). A version-1 file
(no `settled`/`shortfalls` keys) loads unchanged, with both lists starting
empty -- both additions are purely additive and never invalidate an older
file.

### Migration from version 1 or 2

Every reservation in a version 1 or 2 file was made under the old rule: its
stake was credited into `live-balance` when the bet was placed, and its
`amount` is the gross payout ceiling. On load each one is marked **legacy** and
keeps exactly that meaning until it settles (settlement debits the whole
payout, bounded so other reservations stay covered; a reduction takes the
returned stake back out of `live-balance`, never more than its
`credited-stake`; it cannot be grown). It carries no escrow. Every new bet uses
escrow. The first write after loading saves `version: 3`; a legacy row is
written as:

```yaml
    - id: "highroller|<player-uuid>|spin-6"
      amount: "250.000000"          # gross, old meaning
      legacy: true
      credited-stake: "25.000000"
```

A file with no open reservations simply upgrades: nothing in it changes
meaning. In practice a legacy reservation only exists after a crash (a clean
stop settles every round), and the startup sweep closes it before any game
opens (see Recovery), with its old meaning. Each step is restart-safe: until
the first version-3 write lands, the file is still a valid version-2 file and
is migrated again on the next start.

A version-3 escrow row without a readable `escrowed-stake` (a hand edit) loads
with escrow 0 and a warning; its reservation is still honored.

### Downgrade risk

An older NCCasino jar reading a version-3 file does not know `escrowed-stake`
or `legacy`. It treats every open reservation as old-rule: at its startup it
closes them, releasing one without a recorded result with nothing paid (the
escrowed stake is then in neither the player's nor the dealer's books) and
debiting the whole recorded payout for one with a result (the stake part is
then debited from the dealer although it was never in its balance). Both
errors understate the dealer, never overstate it, and it rewrites the file as
version 2 without the escrow fields. Balances, tombstones and shortfalls are
read correctly. **Downgrade only after a clean stop**: with no open
reservations a version-3 file means exactly the same thing to an older jar.

### Why amounts are strings

Every monetary value is a plain decimal string, not a YAML number. A YAML
number round-trips through a binary `double`, which is precisely the
representation this system exists to avoid: repeated credit and debit of
`double` balances drifts, and a dealer eventually holds `999.9999999999999`
and refuses a payout it can obviously afford. Values are held as `BigDecimal`
at scale 6 (`Money.SCALE`) and written with `toPlainString()`, so no exponent
notation reaches the file.

### Why reservations are a list

Reservation ids contain `|` and may contain `.`, both of which a Bukkit
configuration path would split. Storing them as a list avoids escaping
entirely.

Each active reservation also carries its `escrowed-stake` (or, for a legacy
one, `legacy: true` and its `credited-stake`) and the `applied-operations`
identities already used to grow or reduce it. These fields make partial
rollback and adjustment replay-safe across reloads. They leave the file with
the reservation when it settles.

`settlement-payout` is a two-phase recovery marker. It is absent during an
ordinary open wager. Once a result is awarded, the exact payout is persisted
there before the balance debit/removal write. If that second write fails or
the process stops between writes, the reservation and known result both
survive; the service retries them before accepting new exposure. A mismatched
retry amount is refused rather than replacing the first awarded result.

If even the marker's first write fails, `DealerBudgetService` retains the
reservation and exact payout in a server-lifetime fallback and retries it
before that dealer accepts another wager. This covers game/session teardown
while the server remains alive. No design can make an unwritable disk
crash-proof: if the process also dies before any first write succeeds, only
the still-present reservation survives and an administrator must reconcile
it as stale.

### `baseline-initialized` is not `refill-boundary`

These are deliberately two separate fields, gating two unrelated things.

`baseline-initialized` answers exactly one question: *has this LIMITED
dealer's one-time underwriting-baseline seed ever been applied?* Nothing
else sets it, and nothing else reads it. `refill-boundary` (below) answers a
different question -- *what is the last ADD/RESET period this dealer has
been credited for?* -- and can become positive from ordinary refill activity
that has nothing to do with the baseline seed.

Earlier code used `refill-boundary > 0` as a stand-in for "already seeded,"
reasoning that `ensureInitialFunding` itself sets the boundary at seed time.
That reasoning breaks on migration: a `dealer-budgets.yml` written before
`ensureInitialFunding` existed (or a file from a dealer that was manually
funded and then refilled) can have a positive `refill-boundary` while never
having received the baseline floor. Under the old conflated check, such a
dealer would be permanently, silently denied its one-time seed. A file
without a `baseline-initialized` key loads it as `0` ("never seeded")
regardless of what `refill-boundary` says, and `ensureInitialFunding` re-runs
against it exactly once. Because it only ever raises the balance with
`max(liveBalance, baseline)`, applying it to an already-healthy dealer during
migration is a safe no-op, never a double-mint; applying it to a dealer that
happens to be under baseline gives it the one-time floor the design always
intended it to have. Once applied (during migration or otherwise), the
marker is set and blocks every future call, exactly as before.

Seeding still starts the refill clock (`refill-boundary`) the first time it
runs -- but only when that clock has genuinely never been touched
(`<= 0`). An already-running ADD/RESET clock picked up during migration is
never reset back to "now", which would otherwise discard legitimately
accrued refill periods.

### `refill-boundary`

Epoch seconds of the last *applied* ADD/RESET refill period. It advances by
whole periods only, never to "now". Two consequences:

- A restart cannot re-apply a period that was already applied.
- Frequent access cannot drift the schedule forward and starve a refill. A
  dealer touched at 59 minutes past every hour still refills hourly.

`0` means the clock has never started; the next access starts it and grants
nothing, so a newly created dealer is not handed back-dated refills. A dealer
whose `refill-mode` is `NONE` has no running clock: its next bet sets the value
back to `0`, so a refill turned on later starts then and is not paid for the
time before.

## The invariant

One line, from which everything else follows:

> `reservedTotal <= liveBalance`, and both are non-negative.

No double payment, no negative dealer, and no reservation leak are not
separate mechanisms — they are consequences of maintaining this on every
operation, including operations that fail partway.

### Settling one commitment never weakens another's backing

`settle` never debits more than what is left of `liveBalance` once every
*other* still-active reservation is left fully covered: the settled bet's own
reservation plus the dealer's free money. Concretely, if a dealer holds 500
live with reservation A at 300 and reservation B at 200 (no stakes), and A is
settled for a (buggy, oversized) payout of 999, at most 300 is paid out of the
dealer's economy: B's 200 remains fully backed afterward, live balance ends at
200, and the invariant above holds throughout. The player is still paid the
full 999 by the game/delivery layer regardless — `Settlement.paid()` is never
reduced — but 699 of that payout had no backing. That gap is recorded as a
**shortfall** (see below) rather than silently absorbed by starving another
player's reservation.

A payout beyond the bet's own reservation is first taken from the dealer's
free money when there is some (10c review fix; the first 10c cut capped the
debit at `R` and recorded the rest as a shortfall even with free money,
leaving `live-balance` too high). So a shortfall now always means the dealer
really did not hold the money, and `live-balance` always falls by exactly what
the dealer paid. The settlement still reports `exposureViolation` and logs it,
because a payout beyond the reservation means a game's exposure figure is
wrong. A legacy reservation keeps its old bound: the whole payout, up to what
the other reservations leave.

## Shortfalls

A shortfall record (`Settlement.insolvent() == true`) means a settlement's
full payout could not be covered without consuming money already promised to
another active reservation. It is written to the `shortfalls` list, keyed by
the settled reservation id, in the same persisted mutation as the settlement
itself, so it can never be lost or recorded without the settlement that
caused it.

Unlike the `settled` tombstone list, `shortfalls` is **never bounded and
never evicts** an unresolved record: a shortfall is unresolved economic debt,
and a bounded, oldest-evicted-first cap (appropriate for tombstones, which
exist purely as replay guards and accumulate on every ordinary settlement)
would silently destroy the exact information an administrator needs to
reconcile the dealer's books. Since a reservation id is tombstoned the
instant it settles and can never be recreated, at most one shortfall can ever
exist per id, so unbounded growth here tracks real, rare anomalies rather
than routine traffic.

A shortfall is cleared only by an explicit `DealerBudgetStore#resolveShortfall`
call once an administrator has actually restored the missing backing (e.g.
via a manual deposit) — never automatically, and never merely because time
has passed. Like `staleReservations`, this is a durable, honest signal for an
administrator to act on, never something the system resolves on its own or
hides by reporting the dealer's books as healthy when they are not.
`resolveShortfall` is idempotent (resolving an already-resolved or
never-recorded id is a harmless no-op) and persists atomically: if the write
fails, the shortfall record is restored exactly as it was, so a caller can
never believe a shortfall is resolved when it is not durably so.

## Durability

Writes go to `dealer-budgets.yml.tmp` and are then moved over the target with
`ATOMIC_MOVE` (falling back to a plain replace only where the filesystem
refuses one). A crash mid-write leaves the previous complete file rather than
a truncated one.

Every mutation persists **before** it is reported successful. If the write
fails, the in-memory state is rolled back to its exact prior value, so a
caller can never act on a reservation that is not on disk. A failed final
settlement write leaves both the reservation and its durable
`settlement-payout` intent held and is logged for reconciliation — never
reported as a completed ledger settlement. The exact awarded result is
therefore recoverable after a restart rather than existing only in a game's
temporary state.

Commitments that belong to one result (a Blackjack hand and its Double Down)
settle together through `DealerBudgetStore#settleTogether`: one write records
every `settlement-payout` intent at once, one write moves the money for all of
them. A crash between the two leaves every one with its recorded result, and
the startup sweep completes them all; a crash before the first leaves none
recorded. A settlement whose final write failed is held in memory and retried
before the dealer's next admission, all of a dealer's held results in one
`settleTogether` call, so a pair is retried as a pair.

Portfolio undo and failed-debit rollback use one `reduceReservation`
mutation. It takes only the returned stake out of escrow, replaces the
reservation with the net win still legitimately wagered, and preserves the
original commitment identity. It never touches `live-balance`, so it is never
refused for funding. The old release-then-reopen sequence is forbidden:
failure between those two writes could leave real remaining bets with no
reservation. The games release the budget *before* handing an undone stake
back: if that write fails, the bet stays where it was.

An undo of *every* bet (Baccarat Undo All) releases exactly what the
commitment holds in escrow (`DealerBudgetService#heldStake`), not `Money.of`
of the table's total: escrow is the sum of each bet's own stake cut to 6
decimals, which can be a few millionths below the table's figure, and asking
to release more than is escrowed is refused. The player still gets the
table's whole figure back, exactly as Undo All always paid it.

## Idempotency

A reservation's `id` is derived from the commitment's identity
(`Reservation.forCommitment`), not generated per attempt. Everything that
makes the system safe against duplicate money follows from that:

- `escrowAndReserve` with an existing id returns the existing reservation and
  escrows the stake **once**.
- Every explicit increase/reduction operation id is stored with the active
  reservation. Replaying an older operation after a newer one, including
  after a restart, moves neither stake nor exposure.
- `settle` removes the reservation as part of settling, so a replayed
  settlement finds nothing and reports `ALREADY_SETTLED` — a success that
  moves no money.

That is what makes a reconnect, a duplicated Bukkit event, a retried payout
delivery, or a shutdown replay safe. A caller that generates a fresh `UUID`
per *attempt* rather than per *commitment* defeats it entirely.

## Recovery

| Situation | Behavior |
| --- | --- |
| File absent | No economic state exists yet. A LIMITED dealer receives its one-time configured baseline seed on first access; an UNLIMITED dealer records nothing. |
| Unreadable `live-balance` | Treated as 0 and logged; reservations are still honored. |
| Malformed individual reservation | Skipped with a warning; the rest of the file loads. |
| `reservedTotal > liveBalance` | **The reservations win.** The balance is raised to cover them and the discrepancy is logged. |

The last row is the important one. Reservations are promises already made to
real players, so they are never deleted to satisfy an accounting check. A
temporarily over-funded dealer is a far better failure than a cancelled
payout, and silently deleting economically meaningful state is forbidden
outright by the design.

While the server runs, stale reservations (`staleReservations`) are
**reported**, never auto-released. Releasing a live promise is an operator
decision.

At startup it is different. Every reservation id carries the random id of
the game session that made it, so a reservation still in the file when the
plugin starts belongs to a session that is gone (the server crashed or was
killed mid-round); nothing can ever settle it, and it would lock its worst
case out of the dealer for good. NCCasino closes each one before any game
opens and logs it: one with a recorded settlement intent is completed at
that amount, any other is released with nothing paid, so its stake stays
with the dealer (an escrowed stake moves into `live-balance`; a legacy one is
already there). This is the same outcome as before the escrow model; giving
such a stake back to the player is the separate crash-recovery item (BR1/BR2),
not part of this change. A clean stop or `/reload` settles every round first, so
this only happens after a crash.

## RESET and active reservations

The reset target is the dealer's **total live balance**, not its free balance.

A dealer with 900 reserved and a target of 1000 ends a reset with 1000 live
and 100 free — not 1900. A reset also never drops the balance below what is
already reserved: with 4200 reserved and a target of 1000, the balance is held
at 4200 and no promise is invalidated.

The alternative reading (target as *free* balance) was rejected: it would let
a player holding a large open commitment time a reset to mint the house extra
funding.

## Unlimited dealers

`UNLIMITED` is not modelled as a very large balance. A fake enormous number
would still pay the cost of every reservation, settlement and disk write, and
would eventually overflow or drift. Instead every entry point checks the mode
first and returns immediately, so an unlimited dealer costs one string read
per call and touches no economic state at all.

## Slots variance backend

`dealers.<name>.slots-variance` selects one of `STEADY`, `LOW`, `BALANCED`
(default), `HIGH`, `HIGH_ROLLER` (`SlotsVariance`). House edge and variance
are independent: variance redistributes *how* the configured return-to-player
arrives (frequent smaller payouts vs. rarer larger ones); it never changes the
configured edge itself.

Each level fixes two things:

- **Sampling weights** (`SlotsVariance.weights()`) — the actual per-reel
  symbol frequencies, consumed by `SlotsSpinGenerator` for every committed
  spin. This is what makes hit frequency real: a rarer-hitting level really
  samples blanks more often, it does not just display a paytable that claims
  it does.
- **Length base** (`SlotsVariance.lengthBase()`) — how much more valuable
  each additional matched reel is. Raising it concentrates payout into
  full-width runs.

`SlotsPaytable.forConfig(columns, houseEdge, variance)` renormalizes whatever
raw shape those two parameters produce back down to exactly
`1 - houseEdge`, for any variance and any supported width — this is the same
renormalization step the original fixed-shape paytable always used, so RTP
preservation is structural, not level-specific. `SlotsVariance.BALANCED`
reuses `SlotsSymbol`'s own historical weights and the original length base of
6.0, so it reproduces the machine's pre-variance behavior exactly; every
2-argument `SlotsPaytable`/`SlotsSpinGenerator` overload defaults to it.

An unrecognized `slots-variance` value falls back to `BALANCED` with a logged
warning and never rewrites the stored config value.

**Not done in this pass:** no Slots GUI shows variance, a preview, or a
per-level comparison — `SlotsVarianceStats` exists as ready-to-render data for
that, but adding it to `SlotsInventory` or the admin settings menu is a GUI
change requiring separate approval per the design's GUI-approval rule.

## Blackjack: one reservation per hand, not per portfolio

Blackjack differs from Roulette/Baccarat (one portfolio reservation) and
Mines/Dragon Descent/the chain games (one reservation for the whole session):
a seat can hold several simultaneously-open hands after a split, each with
its own independent card sequence and its own independent settlement. So
Blackjack reserves **one commitment per `BlackjackHand.getHandId()`**, one per
Double Down, plus a separate one for insurance (a side bet independent of the
hand outcome). Split, double and insurance ids carry an attempt counter: an
attempt whose debit fails is refunded and its id tombstoned, so a retry needs
a new id (BJ4), and a hand that splits again after a resplit gets a new one
too (BJ1).

- **Opening wager**: reserved while chips are still being added, keyed by the
  player (no hand exists yet) — moved onto the hand's own id the instant
  `ensureActiveHand` creates it (`BlackjackInventory.claimPendingOpeningCommitment`).
- **Split**: opens a brand-new reservation for the sibling hand
  (`BlackjackLiability.splitHand`), keyed by the parent hand id plus an
  attempt counter — never grows the hand it split from, which keeps its own
  reservation exactly as it was.
- **Double**: opens the double's own reservation for the extra stake
  (`BlackjackLiability.doubleIncrease`, net 1x — a doubled hand can never be a
  natural). The hand's reservation is untouched. The max-loss-per-round tier
  is judged on the whole doubled hand (`BlackjackLiability.doubledHand`, net
  2x the original wager), exactly as before the double had its own
  reservation, so a double the old code refused is refused again; the funding
  check is on the double's own 1x. At settlement the hand's gross payout is
  split by stake (`BlackjackInventory.doublePayoutShare`) and the hand and its
  double settle in one store transaction (`settleTogether`, above). A double
  whose debit fails is released with its stake returned from escrow.
- **Insurance**: its own reservation, independent of the hand — a hand and its
  insurance can both pay in the same round.
- **Settlement**: exactly one call per hand, in `settleHandOutcome`, using
  `hand.getWager() * outcome.getMultiplier()` — this single expression is
  correct for all five outcomes (2.5x blackjack, 2x win, 1x push, 0x
  loss/bust) because `BlackjackOutcome`'s multipliers already encode exactly
  that. A doubled hand's figure is shared with its double's reservation as
  described above. Insurance settles separately in `payInsuranceWinners`/
  `forfeitInsuranceStakes`.
- **Abandonment** (kick, voluntary leave, disconnect-refund, shoe-exhaustion
  abort): every open hand, double and insurance reservation for the affected seat(s)
  releases through one shared helper, `releaseAllBudgetCommitments` — paying
  each its own real stake back on a refund, or nothing on a forfeit. A
  disconnect that can still ride to a real result (`RIDE_TO_RESULT`) touches
  nothing; the round resolves normally into `settleHandOutcome` on schedule.
